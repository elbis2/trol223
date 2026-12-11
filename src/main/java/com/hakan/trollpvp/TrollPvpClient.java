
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
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;

import org.lwjgl.glfw.GLFW;

public class TrollPvpClient implements ClientModInitializer {

    private static final int TAP_TICKS = 2;

    private enum Tap { W, S, KAPALI }
    private enum AxeState { IDLE, ATTACKING, WAIT_SHIELD, SWORD }

    private boolean autoAxe = true;
    private Tap tapMode = Tap.W;
    private AxeState axeState = AxeState.IDLE;

    private int tapTicks = 0;
    private boolean tapActive = false;

    private int comboTimer = 0;
    private int targetId = -1;

    @Override
    public void onInitializeClient() {

        KeyBinding axeKey = KeyBindingHelper.registerKeyBinding(
            new KeyBinding(
                "Troll: Otomatik Balta",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_J,
                KeyBinding.Category.MISC
            )
        );

        KeyBinding tapKey = KeyBindingHelper.registerKeyBinding(
            new KeyBinding(
                "Troll: W-Tap / S-Tap",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_N,
                KeyBinding.Category.MISC
            )
        );

        ClientTickEvents.START_CLIENT_TICK.register(mc -> {

            ClientPlayerEntity player = mc.player;

            if (player == null || mc.world == null ||
                mc.interactionManager == null || !player.isAlive()) {
                reset();
                return;
            }

            while (axeKey.wasPressed()) {
                autoAxe = !autoAxe;
                say(player, "Otomatik balta: " +
                    (autoAxe ? "§aAÇIK" : "§cKAPALI"));
            }

            while (tapKey.wasPressed()) {
                tapMode = Tap.values()[
                    (tapMode.ordinal() + 1) % Tap.values().length
                ];
                say(player, "Tap modu: §e" + tapMode);
            }

            tickTap(mc);
            tickAxe(mc, player);
        });

        AttackEntityCallback.EVENT.register(
            (player, world, hand, entity, hit) -> {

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
            }
        );
    }

    private void tickTap(MinecraftClient mc) {

        if (mc.currentScreen != null) return;

        if (tapTicks > 0) {
            tapTicks--;
            tapActive = true;

            mc.options.forwardKey.setPressed(false);

            if (tapMode == Tap.S) {
                mc.options.backKey.setPressed(true);
            }

        } else if (tapActive) {
            tapActive = false;
            mc.options.backKey.setPressed(false);
            KeyBinding.updatePressedStates();
        }
    }

    private void tickAxe(
        MinecraftClient mc,
        ClientPlayerEntity player
    ) {

        if (!autoAxe || mc.currentScreen != null) {
            restoreSword(player);
            return;
        }

        if (comboTimer > 0) comboTimer--;

        if (!(mc.crosshairTarget instanceof EntityHitResult hit)) {
            restoreSword(player);
            return;
        }

        if (!(hit.getEntity() instanceof PlayerEntity target)) {
            restoreSword(player);
            return;
        }

        if (!target.isAlive()) {
            restoreSword(player);
            return;
        }

        if (axeState == AxeState.IDLE) {

            if (!target.isBlocking()) return;

            ItemStack axe = player.getInventory().getStack(1);

            if (!axe.isIn(ItemTags.AXES)) return;

            targetId = target.getId();

            player.getInventory().setSelectedSlot(1);

            axeState = AxeState.ATTACKING;
            comboTimer = 2;
        }

        if (target.getId() != targetId) {
            restoreSword(player);
            return;
        }

        if (axeState == AxeState.ATTACKING) {

            if (comboTimer > 0) return;

            mc.interactionManager.attackEntity(player, target);
            player.swingHand(Hand.MAIN_HAND);

            axeState = AxeState.WAIT_SHIELD;
            comboTimer = 2;
            return;
        }

        if (axeState == AxeState.WAIT_SHIELD) {

            if (target.isBlocking()) return;

            player.getInventory().setSelectedSlot(0);
            axeState = AxeState.SWORD;
            comboTimer = 0;
            return;
        }

        if (axeState == AxeState.SWORD) {
            if (comboTimer > 0) return;

            if (player.getAttackCooldownProgress(0.0f) >= 0.9f) {
                mc.interactionManager.attackEntity(player, target);
                player.swingHand(Hand.MAIN_HAND);
                axeState = AxeState.IDLE;
                targetId = -1;
            }
        }
    }

    private void restoreSword(ClientPlayerEntity player) {
        if (axeState != AxeState.IDLE) {
            player.getInventory().setSelectedSlot(0);
        }

        axeState = AxeState.IDLE;
        targetId = -1;
        comboTimer = 0;
    }

    private void reset() {
        tapTicks = 0;
        tapActive = false;
        comboTimer = 0;
        targetId = -1;
        axeState = AxeState.IDLE;
    }

    private static void say(
        ClientPlayerEntity player,
        String message
    ) {
        player.sendMessage(
            Text.literal("§8[§bTroll§8] §f" + message),
            true
        );
    }
}
