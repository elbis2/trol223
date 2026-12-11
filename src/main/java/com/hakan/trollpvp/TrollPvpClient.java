package com.hakan.trollpvp;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Predicate;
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
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import org.lwjgl.glfw.GLFW;

public class TrollPvpClient implements ClientModInitializer {
    // AYARLAR (20 tick = 1 saniye). Kalkanin korumaya baslamasi 5 tick surer.
    private static final int RAISE_AT = 16;     // patlamaya bu kadar kala kalkan kalkar (MP gecikmesine uyumlu)
    private static final int HOLD_WINDOW = 22; // siradaki TNT bu kadar yakinsa kalkan inmez
    private static final double RANGE = 10.0;  // blok
    private static final int TAP_TICKS = 1;
    private static final int AXE_SLOT = 1;     // 2. slot
    private static final int SHIELD_SLOT = 2;  // 3. slot

    private enum Tap { W, S, KAPALI }

    private boolean autoShield = true;
    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;

    private final Map<Integer, Integer> localTntFuse = new HashMap<>();
    private boolean shieldByMod;
    private int shieldEquipWaitTicks;
    private int previousSlot = -1;
    private int lowerDelay;
    private int tapTicks;
    private boolean tapActive;
    private int axeCooldown;
    private int axeReturnSlot = -1;
    private int axeReturnTicks;
    private int axeUsedSlot = -1;
    private int shieldSlot = -1;
    private boolean yielded;

    @Override
    public void onInitializeClient() {
        KeyBinding shieldKey = key("Kalkan Modu", GLFW.GLFW_KEY_K);
        KeyBinding axeKey = key("Balta Modu", GLFW.GLFW_KEY_J);
        KeyBinding tapKey = key("Hareket Modu", GLFW.GLFW_KEY_N);

        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            ClientPlayerEntity player = mc.player;
            if (player == null || mc.world == null || mc.interactionManager == null || !player.isAlive()) {
                reset();
                return;
            }
            while (shieldKey.wasPressed()) {
                autoShield = !autoShield;
            }
            while (axeKey.wasPressed()) {
                autoAxe = !autoAxe;
            }
            while (tapKey.wasPressed()) {
                tapMode = Tap.values()[(tapMode.ordinal() + 1) % Tap.values().length];
            }

            tickTap(mc, player);
            tickShield(mc, player);
            tickAxe(mc, player);
        });

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (world.isClient() && player == mc.player && tapMode != Tap.KAPALI
                    && entity instanceof LivingEntity && player.isSprinting()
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

    private void reset() {
        localTntFuse.clear();
        shieldByMod = false;
        shieldEquipWaitTicks = 0;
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
        if (mc.options.forwardKey.isPressed() && !mc.options.sneakKey.isPressed()
                && !player.isUsingItem() && !player.horizontalCollision
                && player.getHungerManager().getFoodLevel() > 6) {
            player.setSprinting(true);
        }
    }

    private int computeNearestFuse(MinecraftClient mc, ClientPlayerEntity player) {
        Map<Integer, TntEntity> active = new HashMap<>();
        for (TntEntity tnt : mc.world.getEntitiesByClass(TntEntity.class,
                player.getBoundingBox().expand(RANGE), t -> t.isAlive())) {
            if (player.squaredDistanceTo(tnt) <= RANGE * RANGE) {
                active.put(tnt.getId(), tnt);
            }
        }

        Iterator<Map.Entry<Integer, Integer>> it = localTntFuse.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Integer> entry = it.next();
            TntEntity tnt = active.get(entry.getKey());
            if (tnt == null) {
                it.remove();
            } else {
                int nextLocal = Math.max(0, entry.getValue() - 1);
                int serverFuse = Math.max(0, tnt.getFuse());
                int effective = serverFuse > 0 ? Math.min(nextLocal, serverFuse) : nextLocal;
                entry.setValue(effective);
            }
        }

        for (Map.Entry<Integer, TntEntity> entry : active.entrySet()) {
            if (!localTntFuse.containsKey(entry.getKey())) {
                int initialFuse = Math.max(0, entry.getValue().getFuse());
                localTntFuse.put(entry.getKey(), initialFuse > 0 ? initialFuse : 80);
            }
        }

        int minFuse = Integer.MAX_VALUE;
        for (int f : localTntFuse.values()) {
            minFuse = Math.min(minFuse, f);
        }
        return minFuse;
    }

    private void tickShield(MinecraftClient mc, ClientPlayerEntity player) {
        int fuse = Integer.MAX_VALUE;
        if (autoShield && mc.currentScreen == null) {
            fuse = computeNearestFuse(mc, player);
        } else {
            localTntFuse.clear();
        }

        if (fuse == Integer.MAX_VALUE || fuse > HOLD_WINDOW) {
            yielded = false;
        }

        if (!shieldByMod) {
            if (yielded || fuse > RAISE_AT || shieldUp(player)) return;
            finishAxe(player);
            shieldByMod = raiseShield(mc, player);
            lowerDelay = 3;
        } else if (shieldSlot >= 0 && shieldEquipWaitTicks == 0
                && player.getInventory().getSelectedSlot() != shieldSlot) {
            yielded = true;
            previousSlot = -1;
            lowerShield(mc, player);
        } else if (fuse <= HOLD_WINDOW) {
            lowerDelay = 3;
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
            shieldSlot = slot;
            shieldEquipWaitTicks = 1;
            return true;
        }

        shieldSlot = slot;
        if (shieldEquipWaitTicks > 0) {
            shieldEquipWaitTicks--;
        }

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
        shieldSlot = -1;
        shieldEquipWaitTicks = 0;
        shieldByMod = false;
    }

    private static void setUse(MinecraftClient mc, boolean down) {
        KeyBinding use = mc.options.useKey;
        if (use.isPressed() != down) use.setPressed(down);
    }

    private static int findSlot(ClientPlayerEntity player, int preferred, Predicate<ItemStack> match) {
        if (match.test(player.getInventory().getStack(preferred))) return preferred;
        for (int i = 0; i < 9; i++) {
            if (match.test(player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private void finishAxe(ClientPlayerEntity player) {
        if (axeReturnSlot >= 0 && player.getInventory().getSelectedSlot() == axeUsedSlot) {
            player.getInventory().setSelectedSlot(axeReturnSlot);
        }
        axeReturnSlot = -1;
        axeReturnTicks = 0;
    }

    private void tickAxe(MinecraftClient mc, ClientPlayerEntity player) {
        if (axeReturnTicks > 0) {
            axeReturnTicks--;
            if (axeReturnTicks == 0) finishAxe(player);
        }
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
