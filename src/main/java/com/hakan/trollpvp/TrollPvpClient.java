package com.hakan.trollpvp;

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

public class TrollPvpClient implements ClientModInitializer {

    // ==================== AYARLAR ====================
    private static final int TAP_TICKS = 2;          // W/S tap süresi (çok temiz)
    private static final int AXE_RETURN_TICKS = 5;   // balta kullandıktan sonra eski slota dönüş
    private static final int AXE_COOLDOWN = 8;
    private static final int RAISE_AT = 5;           // kalkan (basit versiyon)
    private static final double RANGE = 9.5;

    private enum Tap { W, S, KAPALI }

    private boolean autoShield = true;
    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;

    // Tap
    private int tapTicks = 0;
    private boolean tapActive = false;

    // Balta
    private int axeCooldown = 0;
    private int axeReturnSlot = -1;
    private int axeReturnTicks = 0;

    // Kalkan
    private boolean shieldByMod = false;
    private int previousSlot = -1;
    private int shieldTimer = 0;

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

            // Tuşlar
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
            tickAxe(mc, player);
            tickShield(mc, player);
        });

        // Her vuruşta W/S Tap tetikle
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (world.isClient()
                    && player == mc.player
                    && tapMode != Tap.KAPALI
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

    private static void say(ClientPlayerEntity player, String msg) {
        player.sendMessage(Text.literal("§8[§bTroll§8] §f" + msg), true);
    }

    private void reset() {
        tapTicks = 0;
        tapActive = false;
        axeCooldown = 0;
        axeReturnSlot = -1;
        axeReturnTicks = 0;
        shieldByMod = false;
        previousSlot = -1;
        shieldTimer = 0;
    }

    // ==================== MUHTEŞEM W / S TAP ====================
    private void tickTap(MinecraftClient mc) {
        if (tapTicks > 0 && mc.currentScreen == null) {
            tapTicks--;
            tapActive = true;

            // Forward'ı kes
            mc.options.forwardKey.setPressed(false);

            // S-Tap ise geri bas
            if (tapMode == Tap.S) {
                mc.options.backKey.setPressed(true);
            }
        } else if (tapActive) {
            tapActive = false;
            if (mc.currentScreen == null) {
                // Tuşları gerçek haline geri döndür (çok önemli)
                KeyBinding.updatePressedStates();
            }
        }
    }

    // ==================== PROFESYONEL OTOMATİK BALTA ====================
    private void tickAxe(MinecraftClient mc, ClientPlayerEntity player) {
        // Eski slota dönüş
        if (axeReturnTicks > 0) {
            if (--axeReturnTicks == 0) {
                if (axeReturnSlot >= 0) {
                    player.getInventory().setSelectedSlot(axeReturnSlot);
                    axeReturnSlot = -1;
                }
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

        // Balta slotunu bul (önce 2. slot)
        int axeSlot = findAxe(player);
        if (axeSlot < 0) return;

        int currentSlot = player.getInventory().getSelectedSlot();

        // Slot değiştir
        if (currentSlot != axeSlot) {
            axeReturnSlot = currentSlot;
            axeReturnTicks = AXE_RETURN_TICKS;
            player.getInventory().setSelectedSlot(axeSlot);
        }

        // Vur
        mc.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        axeCooldown = AXE_COOLDOWN;
    }

    private static int findAxe(ClientPlayerEntity player) {
        // 2. slot (index 1) öncelikli
        if (player.getInventory().getStack(1).isIn(ItemTags.AXES)) return 1;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }

    // ==================== BASİT KALKAN (TNT) ====================
    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        if (!autoShield || mc.currentScreen != null) {
            if (shieldByMod) lowerShield(mc, player);
            return;
        }

        int minFuse = Integer.MAX_VALUE;
        for (TntEntity tnt : mc.world.getEntitiesByClass(TntEntity.class,
                player.getBoundingBox().expand(RANGE), t -> true)) {
            if (player.squaredDistanceTo(tnt) <= RANGE * RANGE) {
                minFuse = Math.min(minFuse, tnt.getFuse());
            }
        }

        if (!shieldByMod) {
            if (minFuse <= RAISE_AT) {
                if (raiseShield(mc, player)) {
                    shieldByMod = true;
                    shieldTimer = 4; // kısa tut
                }
            }
        } else {
            if (shieldTimer > 0) {
                shieldTimer--;
                raiseShield(mc, player);
            } else {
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
        shieldTimer = 0;
    }

    private boolean raiseShield(MinecraftClient mc, ClientPlayerEntity player) {
        boolean offhand = player.getOffHandStack().isOf(Items.SHIELD);
        int slot = offhand ? -1 : findShield(player);
        if (!offhand && slot < 0) return false;

        ItemStack stack = offhand ? player.getOffHandStack() : player.getInventory().getStack(slot);
        if (player.getItemCooldownManager().isCoolingDown(stack)) {
            mc.options.useKey.setPressed(false);
            return false;
        }

        if (!offhand && player.getInventory().getSelectedSlot() != slot) {
            if (previousSlot < 0) previousSlot = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(slot);
        }

        if (!(player.isUsingItem() && player.getActiveItem().isOf(Items.SHIELD))) {
            if (player.isUsingItem()) mc.interactionManager.stopUsingItem(player);
            mc.interactionManager.interactItem(player, offhand ? Hand.OFF_HAND : Hand.MAIN_HAND);
        }

        mc.options.useKey.setPressed(true);
        return true;
    }

    private static int findShield(ClientPlayerEntity player) {
        if (player.getInventory().getStack(2).isOf(Items.SHIELD)) return 2;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.SHIELD)) return i;
        }
        return -1;
    }
}
