package com.example.autoshield; // kendi paket adına göre düzelt

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import org.lwjgl.glfw.GLFW;

public class AutoShieldClient implements ClientModInitializer {

    // ==================== AYARLAR ====================
    private static final int RAISE_AT = 5;        // fuse ≤ 5 → kalkan kaldır (ucu ucuna)
    private static final int HOLD_AFTER = 6;      // kalkan indirdikten sonra bu kadar tick beklemeden tekrar bak
    private static final double RANGE = 10.0;
    private static final int TAP_TICKS = 3;

    private enum Tap { W, S, KAPALI }

    private boolean autoShield = true;
    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;

    private boolean shieldByMod = false;
    private int previousSlot = -1;
    private int shieldHoldTicks = 0;     // kalkanı ne kadar tutacağız
    private int noTntTicks = 0;          // TNT yokken sayaç

    private int tapTicks = 0;
    private boolean tapActive = false;

    private int axeCooldown = 0;
    private int axeReturnSlot = -1;
    private int axeReturnTicks = 0;

    @Override
    public void onInitializeClient() {
        KeyBinding shieldKey = key("Troll: Otomatik Kalkan", GLFW.GLFW_KEY_K);
        KeyBinding axeKey = key("Troll: Otomatik Balta", GLFW.GLFW_KEY_J);
        KeyBinding tapKey = key("Troll: W-Tap / S-Tap", GLFW.GLFW_KEY_N);

        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            ClientPlayerEntity player = mc.player;
            if (player == null || mc.world == null || mc.interactionManager == null || !player.isAlive()) {
                reset();
                return;
            }

            while (shieldKey.wasPressed()) {
                autoShield = !autoShield;
                say(player, "Otomatik kalkan: " + (autoShield ? "§aAÇIK" : "§cKAPALI"));
            }
            while (axeKey.wasPressed()) {
                autoAxe = !autoAxe;
                say(player, "Otomatik balta: " + (autoAxe ? "§aAÇIK" : "§cKAPALI"));
            }
            while (tapKey.wasPressed()) {
                tapMode = Tap.values()[(tapMode.ordinal() + 1) % Tap.values().length];
                say(player, "Tap modu: §e" + tapMode);
            }

            tickTap(mc);
            tickShield(mc, player);
            tickAxe(mc, player);
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (world.isClient() && player == mc.player && tapMode != Tap.KAPALI
                    && entity instanceof LivingEntity
                    && player.isSprinting()
                    && mc.options.forwardKey.isPressed()) {
                tapTicks = TAP_TICKS;
            }
            return ActionResult.PASS;
        });
    }

    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyBinding(name, InputUtil.Type.KEYSYM, code, KeyBinding.Category.MISC));
    }

    private static void say(ClientPlayerEntity player, String message) {
        player.sendMessage(Text.literal("§8[§bTroll§8] §f" + message), true);
    }

    private void reset() {
        shieldByMod = false;
        previousSlot = -1;
        shieldHoldTicks = 0;
        noTntTicks = 0;
        tapTicks = 0;
        tapActive = false;
        axeCooldown = 0;
        axeReturnSlot = -1;
        axeReturnTicks = 0;
    }

    // ==================== W / S TAP ====================
    private void tickTap(MinecraftClient mc) {
        if (tapTicks > 0 && mc.currentScreen == null) {
            tapTicks--;
            tapActive = true;
            mc.options.forwardKey.setPressed(false);
            if (tapMode == Tap.S) {
                mc.options.backKey.setPressed(true);
            }
        } else if (tapActive) {
            tapActive = false;
            if (mc.currentScreen == null) {
                KeyBinding.updatePressedStates();
            }
        }
    }

    // ==================== KALKAN (çoklu TNT düzeltmesi) ====================
    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        if (!autoShield || mc.currentScreen != null) {
            if (shieldByMod) lowerShield(mc, player);
            return;
        }

        int minFuse = Integer.MAX_VALUE;
        int tntCount = 0;

        for (TntEntity tnt : mc.world.getEntitiesByClass(TntEntity.class,
                player.getBoundingBox().expand(RANGE), t -> true)) {
            if (player.squaredDistanceTo(tnt) <= RANGE * RANGE) {
                minFuse = Math.min(minFuse, tnt.getFuse());
                tntCount++;
            }
        }

        // TNT var mı?
        if (tntCount > 0) {
            noTntTicks = 0;

            // Kritik seviyeye geldiyse kalkan kaldır / tut
            if (minFuse <= RAISE_AT) {
                if (!shieldByMod) {
                    cancelAxeReturn(player);
                    shieldByMod = raiseShield(mc, player);
                } else {
                    raiseShield(mc, player); // basılı tut
                }
                shieldHoldTicks = 8; // bir süre daha tut
            }
            // Henüz kritik değil ama kalkan açıksa ve yakınsa tutmaya devam et
            else if (shieldByMod && minFuse <= 12) {
                raiseShield(mc, player);
                shieldHoldTicks = 6;
            }
        } else {
            // Hiç TNT yok
            noTntTicks++;
        }

        // Kalkan açıksa ve artık tutma süresi bittiyse indir
        if (shieldByMod) {
            if (shieldHoldTicks > 0) {
                shieldHoldTicks--;
                raiseShield(mc, player);
            } else if (noTntTicks >= 2) { // 2 tick TNT yoksa indir
                lowerShield(mc, player);
            }
        }
    }

    private void lowerShield(MinecraftClient mc, ClientPlayerEntity player) {
        mc.options.useKey.setPressed(false);
        if (player.isUsingItem()) {
            mc.interactionManager.stopUsingItem(player);
        }
        if (previousSlot >= 0) {
            player.getInventory().setSelectedSlot(previousSlot);
            previousSlot = -1;
        }
        shieldByMod = false;
        shieldHoldTicks = 0;
    }

    private static boolean shieldUp(ClientPlayerEntity player) {
        return player.isUsingItem() && player.getActiveItem().isOf(Items.SHIELD);
    }

    private boolean raiseShield(MinecraftClient mc, ClientPlayerEntity player) {
        boolean offhand = player.getOffHandStack().isOf(Items.SHIELD);
        int slot = offhand ? -1 : findShield(player);
        if (!offhand && slot < 0) return false;

        ItemStack shieldStack = offhand ? player.getOffHandStack() : player.getInventory().getStack(slot);

        if (player.getItemCooldownManager().isCoolingDown(shieldStack)) {
            mc.options.useKey.setPressed(false);
            return false;
        }

        if (!offhand && player.getInventory().getSelectedSlot() != slot) {
            if (previousSlot < 0) previousSlot = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(slot);
        }

        if (!shieldUp(player)) {
            if (player.isUsingItem()) {
                mc.interactionManager.stopUsingItem(player);
            }
            mc.interactionManager.interactItem(player, offhand ? Hand.OFF_HAND : Hand.MAIN_HAND);
        }

        mc.options.useKey.setPressed(true);
        return true;
    }

    private static int findShield(ClientPlayerEntity player) {
        // 3. slot (index 2) öncelikli
        if (player.getInventory().getStack(2).isOf(Items.SHIELD)) return 2;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.SHIELD)) return i;
        }
        return -1;
    }

    // ==================== OTOMATİK BALTA ====================
    private void tickAxe(MinecraftClient mc, ClientPlayerEntity player) {
        if (axeReturnTicks > 0) {
            if (--axeReturnTicks == 0) {
                cancelAxeReturn(player);
            }
        }

        if (axeCooldown > 0) {
            axeCooldown--;
            return;
        }

        if (!autoAxe || shieldByMod || player.isUsingItem() || mc.currentScreen != null) return;

        if (!(mc.crosshairTarget instanceof EntityHitResult hit)) return;
        if (!(hit.getEntity() instanceof PlayerEntity target)) return;
        if (!target.isAlive() || !target.isBlocking()) return;

        int axeSlot = findAxe(player);
        if (axeSlot < 0) return;

        int current = player.getInventory().getSelectedSlot();
        if (current != axeSlot) {
            axeReturnSlot = current;
            axeReturnTicks = 6;
            player.getInventory().setSelectedSlot(axeSlot);
        }

        mc.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        axeCooldown = 10;
    }

    private void cancelAxeReturn(ClientPlayerEntity player) {
        if (axeReturnSlot >= 0) {
            player.getInventory().setSelectedSlot(axeReturnSlot);
            axeReturnSlot = -1;
        }
        axeReturnTicks = 0;
    }

    private static int findAxe(ClientPlayerEntity player) {
        // 2. slot (index 1) öncelikli
        if (player.getInventory().getStack(1).isIn(ItemTags.AXES)) return 1;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }
}
