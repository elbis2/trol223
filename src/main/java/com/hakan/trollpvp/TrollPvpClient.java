
package com.hakan.trollpvp;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;

import org.lwjgl.glfw.GLFW;

public class TrollPvpClient implements ClientModInitializer {

    private enum TapMode {
        W_TAP,
        S_TAP,
        OFF
    }

    private TapMode mode = TapMode.W_TAP;

    private static final int W_TAP_TICKS = 2;
    private static final int S_TAP_TICKS = 2;

    private int tapTimer = 0;
    private boolean active = false;

    private boolean forwardWasPressed;
    private boolean backWasPressed;

    @Override
    public void onInitializeClient() {

        KeyBinding modeKey = KeyBindingHelper.registerKeyBinding(
            new KeyBinding(
                "Troll: Professional W/S Tap",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_N,
                KeyBinding.Category.MISC
            )
        );

        ClientTickEvents.START_CLIENT_TICK.register(mc -> {

            if (mc.player == null || mc.world == null ||
                mc.currentScreen != null) {
                release(mc);
                return;
            }

            while (modeKey.wasPressed()) {

                mode = TapMode.values()[
                    (mode.ordinal() + 1) % TapMode.values().length
                ];

                mc.player.sendMessage(
                    Text.literal("§8[§bTrollPvP§8] §fMod: §e" + mode),
                    true
                );
            }

            tick(mc);
        });

        AttackEntityCallback.EVENT.register(
            (player, world, hand, entity, hit) -> {

                MinecraftClient mc = MinecraftClient.getInstance();

                if (!world.isClient()
                    || player != mc.player
                    || !(entity instanceof LivingEntity)
                    || !player.isSprinting()
                    || !mc.options.forwardKey.isPressed()
                    || mode == TapMode.OFF
                    || mc.currentScreen != null) {

                    return ActionResult.PASS;
                }

                if (tapTimer <= 0) {

                    forwardWasPressed =
                        mc.options.forwardKey.isPressed();

                    backWasPressed =
                        mc.options.backKey.isPressed();

                    tapTimer = mode == TapMode.W_TAP
                        ? W_TAP_TICKS
                        : S_TAP_TICKS;

                    active = true;
                }

                return ActionResult.PASS;
            }
        );
    }

    private void tick(MinecraftClient mc) {

        if (!active) return;

        if (tapTimer > 0) {

            tapTimer--;

            mc.options.forwardKey.setPressed(false);

            if (mode == TapMode.S_TAP) {
                mc.options.backKey.setPressed(true);
            }

        } else {

            release(mc);
        }
    }

    private void release(MinecraftClient mc) {

        if (active) {

            mc.options.backKey.setPressed(backWasPressed);
            mc.options.forwardKey.setPressed(forwardWasPressed);

            KeyBinding.updatePressedStates();
        }

        active = false;
        tapTimer = 0;
    }
}
