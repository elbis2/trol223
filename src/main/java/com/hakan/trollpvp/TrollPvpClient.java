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
    // Kalkanı çok geç (ucu ucuna) kaldırmak için
    private static final int RAISE_AT = 4;        // fuse ≤ 4 olunca kaldır (çok geç)
    private static final int HOLD_WINDOW = 8;     // bu değere kadar kalkanı tut
    private static final double RANGE = 9.5;
    private static final int TAP_TICKS = 3;       // W-tap süresi (daha iyi his)

    private enum Tap { W, S, KAPALI }

    private boolean autoShield = true;
    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;

    private boolean shieldByMod;
    private int previousSlot = -1;
    private int lowerDelay;
    private int tapTicks;
    private boolean tapActive;

    // Balta için
    private int axeCooldown;
    private int axeReturnSlot = -1;
    private int axeReturnTicks;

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

        // W-Tap / S-Tap tetikleyici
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
        lowerDelay = 0;
        tapTicks = 0;
        tapActive = false;
        axeCooldown = 0;
        axeReturnSlot = -1;
        axeReturnTicks = 0;
    }

    // ==================== W / S TAP (iyileştirilmiş) ====================
    private void tickTap(MinecraftClient mc) {
        if (tapTicks > 0 && mc.currentScreen == null) {
            tapTicks--;
            tapActive = true;

            // Forward'ı kes
            mc.options.forwardKey.setPressed(false);

            if (tapMode == Tap.S) {
                mc.options.backKey.setPressed(true);
            }
        } else if (tapActive) {
            tapActive = false;
            if (mc.currentScreen == null) {
                // Tuşları gerçek duruma geri döndür
                KeyBinding.updatePressedStates();
            }
        }
    }

    // ==================== KALKAN (çoklu TNT düzeltmesi) ====================
    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        int minFuse = Integer.MAX_VALUE;

        if (autoShield && mc.currentScreen == null) {
            for (TntEntity tnt : mc.world.getEntitiesByClass(
                    TntEntity.class,
                    player.getBoundingBox().expand(RANGE),
                    t -> true)) {

                double distSq = player.squaredDistanceTo(tnt);
                if (distSq <= RANGE * RANGE) {
                    minFuse = Math.min(minFuse, tnt.getFuse());
                }
            }
        }

        // Kalkan şu an mod tarafından tutulmuyorsa
        if (!shieldByMod) {
            // Sadece gerçekten son anda kaldır
            if (minFuse > RAISE_AT) return;
            if (shieldUp(player)) return;

            // Balta dönüşünü iptal et (kalkan öncelikli)
            cancelAxeReturn(player);

            shieldByMod = raiseShield(mc, player);
            lowerDelay = 2;
        }
        // Kalkan mod tarafından tutuluyorsa
        else {
            if (minFuse <= HOLD_WINDOW) {
                // Hâlâ kritik TNT var → tutmaya devam et
                lowerDelay = 2;
                raiseShield(mc, player);
            } else if (--lowerDelay > 0) {
                // Kısa süre daha tut
                raiseShield(mc, player);
            } else {
                // Artık kritik TNT yok → indir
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
    }

    private static boolean shieldUp(ClientPlayerEntity player) {
        return player.isUsingItem() && player.getActiveItem().isOf(Items.SHIELD);
    }

    private boolean raiseShield(MinecraftClient mc, ClientPlayerEntity player) {
        boolean offhand = player.getOffHandStack().isOf(Items.SHIELD);
        int slot = offhand ? -1 : findShield(player);

        if (!offhand && slot < 0) return false;

        ItemStack shieldStack = offhand ? player.getOffHandStack() : player.getInventory().getStack(slot);

        // Cooldown varsa kaldırma
        if (player.getItemCooldownManager().isCoolingDown(shieldStack)) {
            mc.options.useKey.setPressed(false);
            return shieldByMod;
        }

        // Slot değiştir (gerekirse)
        if (!offhand && player.getInventory().getSelectedSlot() != slot) {
            if (previousSlot < 0) {
                previousSlot = player.getInventory().getSelectedSlot();
            }
            player.getInventory().setSelectedSlot(slot);
        }

        // Kalkanı aktif et
        if (!shieldUp(player)) {
            if (player.isUsingItem()) {
                mc.interactionManager.stopUsingItem(player);
            }
            mc.interactionManager.interactItem(player, offhand ? Hand.OFF_HAND : Hand.MAIN_HAND);
        }

        mc.options.useKey.setPressed(true);
        return true;
    }

    // 3. slot (index 2) öncelikli
    private static int findShield(ClientPlayerEntity player) {
        if (player.getInventory().getStack(2).isOf(Items.SHIELD)) return 2;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.SHIELD)) return i;
        }
        return -1;
    }

    // ==================== OTOMATİK BALTA (slot değiştirerek) ====================
    private void tickAxe(MinecraftClient mc, ClientPlayerEntity player) {
        // Dönüş sayacı
        if (axeReturnTicks > 0) {
            if (--axeReturnTicks == 0) {
                cancelAxeReturn(player);
            }
        }

        if (axeCooldown > 0) {
            axeCooldown--;
            return;
        }

        if (!autoAxe || shieldByMod || player.isUsingItem() || mc.currentScreen != null) {
            return;
        }

        if (!(mc.crosshairTarget instanceof EntityHitResult hit)) return;
        if (!(hit.getEntity() instanceof PlayerEntity target)) return;
        if (!target.isAlive() || !target.isBlocking()) return;

        // Balta slotunu bul (önce 2. slot = index 1)
        int axeSlot = findAxe(player);
        if (axeSlot < 0) return;

        int currentSlot = player.getInventory().getSelectedSlot();

        // Slot değiştir
        if (currentSlot != axeSlot) {
            axeReturnSlot = currentSlot;
            axeReturnTicks = 5; // biraz daha uzun tut, doğal görünsün
            player.getInventory().setSelectedSlot(axeSlot);
        }

        // Vur
        mc.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        axeCooldown = 9;
    }

    private void cancelAxeReturn(ClientPlayerEntity player) {
        if (axeReturnSlot >= 0) {
            player.getInventory().setSelectedSlot(axeReturnSlot);
            axeReturnSlot = -1;
        }
        axeReturnTicks = 0;
    }

    // Önce 2. slot (index 1), sonra diğerleri
    private static int findAxe(ClientPlayerEntity player) {
        if (player.getInventory().getStack(1).isIn(ItemTags.AXES)) return 1;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }
}
