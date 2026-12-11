package com.hakan.trollpvp;

import java.util.function.Predicate;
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
    private static final int TAP_TICKS = 1;
    private static final int AXE_SLOT = 1;     // 2. slot
    private static final int SHIELD_SLOT = 2;  // 3. slot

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
    private int axeUsedSlot = -1;
    private int shieldSlot = -1;
    private boolean yielded; // slotu elle değiştirdin: kalkan karışmaz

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

            tickTap(mc, player);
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
        yielded = false;
    }

    private void tickTap(MinecraftClient mc, ClientPlayerEntity player) {
        if (tapTicks > 0 && mc.currentScreen == null) {
            tapTicks--;
            tapActive = true;
            mc.options.forwardKey.setPressed(false);
            if (tapMode == Tap.S) mc.options.backKey.setPressed(true);
            return;
        }
        if (mc.currentScreen != null) {
            tapActive = false;
            return;
        }
        if (tapActive) {
            tapActive = false;
            KeyBinding.updatePressedStates();
        }
        // Otomatik koşma: W basılıyken Ctrl tutmana gerek yok.
        if (mc.options.forwardKey.isPressed() && !mc.options.sneakKey.isPressed()
                && !player.isUsingItem() && !player.horizontalCollision
                && player.getHungerManager().getFoodLevel() > 6) {
            player.setSprinting(true);
        }
    }

    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        int fuse = Integer.MAX_VALUE;
        if (autoShield && mc.currentScreen == null) {
            // Her yöndeki TNT sayılır, kamera hiç dönmez.
            for (TntEntity tnt : mc.world.getEntitiesByClass(TntEntity.class,
                    player.getBoundingBox().expand(RANGE), t -> true)) {
                if (player.squaredDistanceTo(tnt) <= RANGE * RANGE) {
                    fuse = Math.min(fuse, tnt.getFuse());
                }
            }
        }
        if (fuse > HOLD_WINDOW) yielded = false;

        if (!shieldByMod) {
            if (yielded || fuse > RAISE_AT || shieldUp(player)) return;
            finishAxe(player);
            shieldByMod = raiseShield(mc, player);
            lowerDelay = 2;
        } else if (shieldSlot >= 0 && player.getInventory().getSelectedSlot() != shieldSlot) {
            // Slotu sen değiştirdin: kontrol sende.
            yielded = true;
            previousSlot = -1;
            lowerShield(mc, player);
        } else if (fuse <= HOLD_WINDOW) {
            lowerDelay = 2;
            raiseShield(mc, player);
        } else if (--lowerDelay > 0) {
            raiseShield(mc, player);
        } else {
            lowerShield(mc, player);
        }
    }

    private static boolean shieldUp(ClientPlayerEntity player) {
        return player.isUsingItem() && player.getActiveItem().isOf(Items.SHIELD);
    }

    private boolean raiseShield(MinecraftClient mc, ClientPlayerEntity player) {
        boolean offhand = player.getOffHandStack().isOf(Items.SHIELD);
        int slot = offhand ? -1 : findSlot(player, SHIELD_SLOT, stack -> stack.isOf(Items.SHIELD));
        if (!offhand && slot < 0) return false;

        ItemStack shield = offhand ? player.getOffHandStack() : player.getInventory().getStack(slot);
        if (player.getItemCooldownManager().isCoolingDown(shield)) {
            setUse(mc, false);
            return shieldByMod;
        }
        if (!offhand && player.getInventory().getSelectedSlot() != slot) {
            if (previousSlot < 0) previousSlot = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(slot);
        }
        shieldSlot = slot;
        if (!shieldUp(player)) {
            if (player.isUsingItem()) mc.interactionManager.stopUsingItem(player);
            mc.interactionManager.interactItem(player, offhand ? Hand.OFF_HAND : Hand.MAIN_HAND);
        }
        setUse(mc, true);
        return true;
    }

    private void lowerShield(MinecraftClient mc, ClientPlayerEntity player) {
        setUse(mc, false);
        mc.interactionManager.stopUsingItem(player);
        if (previousSlot >= 0) player.getInventory().setSelectedSlot(previousSlot);
        previousSlot = -1;
        shieldByMod = false;
    }

    // "Basılı Tut" ve "Aç/Kapa" ayarlarının ikisinde de çalışır.
    private static void setUse(MinecraftClient mc, boolean down) {
        KeyBinding use = mc.options.useKey;
        if (use.isPressed() != down) use.setPressed(down);
        if (use.isPressed() != down) use.setPressed(true);
    }

    // Önce tercih edilen slota, sonra diğerlerine bakar.
    private static int findSlot(ClientPlayerEntity player, int preferred, Predicate<ItemStack> match) {
        if (match.test(player.getInventory().getStack(preferred))) return preferred;
        for (int i = 0; i < 9; i++) {
            if (match.test(player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private void finishAxe(ClientPlayerEntity player) {
        // Bu arada slotu sen değiştirdiysen geri almaz.
        if (axeReturnSlot >= 0 && player.getInventory().getSelectedSlot() == axeUsedSlot) {
            player.getInventory().setSelectedSlot(axeReturnSlot);
        }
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

        int axe = findSlot(player, AXE_SLOT, stack -> stack.isIn(ItemTags.AXES));
        if (axe < 0) return;
        int current = player.getInventory().getSelectedSlot();
        if (current != axe) {
            axeReturnSlot = current;
            axeUsedSlot = axe;
            axeReturnTicks = 2;
            player.getInventory().setSelectedSlot(axe);
        }
        mc.interactionManager.attackEntity(player, target);
        player.swingHand(Hand.MAIN_HAND);
        axeCooldown = 5;
    }
}
