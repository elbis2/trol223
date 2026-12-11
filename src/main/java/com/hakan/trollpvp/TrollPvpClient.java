package com.hakan.trollpvp;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ServerInfo;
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
    // AYARLAR (20 tick = 1 saniye). Kalkanın korumaya başlaması 5 tick sürer.
    private static final int RAISE_AT = 8;     // patlamaya bu kadar kala kalkan kalkar
    private static final int HOLD_WINDOW = 14; // sıradaki TNT bu kadar yakınsa kalkan inmez
    private static final double RANGE = 9.0;   // blok
    private static final int TAP_TICKS = 2;

    private enum Tap { W, S, KAPALI }

    private boolean autoShield = true;
    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;

    private boolean shieldByMod;
    private int previousSlot = -1;
    private int lowerDelay;
    private int tapTicks;
    private boolean tapActive;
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
                say(player, "Otomatik kalkan: " + (autoShield ? "AÇIK" : "KAPALI"));
            }
            while (axeKey.wasPressed()) {
                autoAxe = !autoAxe;
                say(player, "Otomatik balta: " + (autoAxe ? "AÇIK" : "KAPALI"));
            }
            while (tapKey.wasPressed()) {
                tapMode = Tap.values()[(tapMode.ordinal() + 1) % Tap.values().length];
                say(player, "Tap modu: " + tapMode);
            }
            if (!allowed(mc)) return;

            tickTap(mc);
            tickShield(mc, player);
            tickAxe(mc, player);
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (world.isClient() && player == mc.player && allowed(mc) && tapMode != Tap.KAPALI
                    && entity instanceof LivingEntity && player.isSprinting()
                    && mc.options.forwardKey.isPressed()) {
                tapTicks = TAP_TICKS;
            }
            return ActionResult.PASS;
        });
    }

    // Sadece kendi dünyanda ve LAN dünyalarında çalışır.
    private static boolean allowed(MinecraftClient mc) {
        if (mc.getServer() != null) return true;
        ServerInfo info = mc.getCurrentServerEntry();
        return info != null && info.isLocal();
    }

    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyBinding(name, InputUtil.Type.KEYSYM, code, KeyBinding.Category.MISC));
    }

    private static void say(ClientPlayerEntity player, String message) {
        player.sendMessage(Text.literal(message), true);
    }

    private void reset() {
        shieldByMod = false;
        previousSlot = -1;
        axeReturnSlot = -1;
        axeReturnTicks = 0;
        tapTicks = 0;
        tapActive = false;
    }

    private void tickTap(MinecraftClient mc) {
        if (tapTicks > 0 && mc.currentScreen == null) {
            tapTicks--;
            tapActive = true;
            mc.options.forwardKey.setPressed(false);
            if (tapMode == Tap.S) mc.options.backKey.setPressed(true);
        } else if (tapActive) {
            tapActive = false;
            if (mc.currentScreen == null) KeyBinding.updatePressedStates();
        }
    }

    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        int fuse = Integer.MAX_VALUE;
        if (autoShield && mc.currentScreen == null) {
            for (TntEntity tnt : mc.world.getEntitiesByClass(TntEntity.class,
                    player.getBoundingBox().expand(RANGE), t -> true)) {
                if (player.squaredDistanceTo(tnt) <= RANGE * RANGE) {
                    fuse = Math.min(fuse, tnt.getFuse());
                }
            }
        }

        if (!shieldByMod) {
            if (fuse > RAISE_AT || shieldUp(player)) return;
            finishAxe(player);
            shieldByMod = raiseShield(mc, player);
            lowerDelay = 4;
        } else if (fuse <= HOLD_WINDOW) {
            lowerDelay = 4;
            raiseShield(mc, player);
        } else if (--lowerDelay > 0) {
            raiseShield(mc, player);
        } else {
            mc.options.useKey.setPressed(false);
            mc.interactionManager.stopUsingItem(player);
            if (previousSlot >= 0) player.getInventory().setSelectedSlot(previousSlot);
            previousSlot = -1;
            shieldByMod = false;
        }
    }

    private static boolean shieldUp(ClientPlayerEntity player) {
        return player.isUsingItem() && player.getActiveItem().isOf(Items.SHIELD);
    }

    private boolean raiseShield(MinecraftClient mc, ClientPlayerEntity player) {
        boolean offhand = player.getOffHandStack().isOf(Items.SHIELD);
        int slot = offhand ? -1 : findShield(player);
        if (!offhand && slot < 0) return false;

        ItemStack shield = offhand ? player.getOffHandStack() : player.getInventory().getStack(slot);
        if (player.getItemCooldownManager().isCoolingDown(shield)) {
            mc.options.useKey.setPressed(false);
            return shieldByMod;
        }
        if (!offhand && player.getInventory().getSelectedSlot() != slot) {
            if (previousSlot < 0) previousSlot = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(slot);
        }
        if (!shieldUp(player)) {
            if (player.isUsingItem()) mc.interactionManager.stopUsingItem(player);
            mc.interactionManager.interactItem(player, offhand ? Hand.OFF_HAND : Hand.MAIN_HAND);
        }
        mc.options.useKey.setPressed(true);
        return true;
    }

    // Önce 3. slota, sonra diğer slotlara bakar.
    private static int findShield(ClientPlayerEntity player) {
        if (player.getInventory().getStack(2).isOf(Items.SHIELD)) return 2;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.SHIELD)) return i;
        }
        return -1;
    }

    private void finishAxe(ClientPlayerEntity player) {
        if (axeReturnSlot >= 0) player.getInventory().setSelectedSlot(axeReturnSlot);
        axeReturnSlot = -1;
        axeReturnTicks = 0;
    }

    private void tickAxe(MinecraftClient mc, ClientPlayerEntity player) {
        if (axeReturnTicks > 0 && --axeReturnTicks == 0) finishAxe(player);
        if (axeCooldown > 0) {
            axeCooldown--;
            return;
        }
        if (!autoAxe || shieldByMod || player.isUsingItem() || mc.currentScreen != null) return;
        if (!(mc.crosshairTarget instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof PlayerEntity target)
                || !target.isAlive() || !target.isBlocking()) return;

        for (int i = 0; i < 9; i++) {
            if (!player.getInventory().getStack(i).isIn(ItemTags.AXES)) continue;
            int current = player.getInventory().getSelectedSlot();
            if (current != i) {
                axeReturnSlot = current;
                axeReturnTicks = 4;
                player.getInventory().setSelectedSlot(i);
            }
            mc.interactionManager.attackEntity(player, target);
            player.swingHand(Hand.MAIN_HAND);
            axeCooldown = 10;
            return;
        }
    }
}
