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
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.EntityHitResult;
import org.lwjgl.glfw.GLFW;

public class TrollPvpClient implements ClientModInitializer {

    // ==================== AYARLAR ====================
    private static final int TAP_TICKS = 2;          // W/S tap süresi (çok temiz)

    private enum Tap { W, S, KAPALI }

    private boolean shieldWarning = true;
    private Tap tapMode = Tap.W;

    // Tap
    private int tapTicks = 0;
    private boolean tapActive = false;

    // Kalkan uyarısı
    private boolean warningShown = false;

    @Override
    public void onInitializeClient() {
        KeyBinding warnKey = key("Troll: Kalkan Uyarısı", GLFW.GLFW_KEY_J);
        KeyBinding tapKey = key("Troll: W-Tap / S-Tap", GLFW.GLFW_KEY_N);

        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            ClientPlayerEntity player = mc.player;
            if (player == null || mc.world == null || !player.isAlive()) {
                reset();
                return;
            }

            // Tuşlar
            while (warnKey.wasPressed()) {
                shieldWarning = !shieldWarning;
                warningShown = false;
                say(player, "Kalkan uyarısı: " + (shieldWarning ? "§aAÇIK" : "§cKAPALI"));
            }
            while (tapKey.wasPressed()) {
                tapMode = Tap.values()[(tapMode.ordinal() + 1) % Tap.values().length];
                say(player, "Tap modu: §e" + tapMode);
            }

            tickTap(mc);
            tickShieldWarning(mc, player);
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
        warningShown = false;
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

    // ==================== KALKAN UYARISI (vuruşu sen yaparsın) ====================
    private void tickShieldWarning(MinecraftClient mc, ClientPlayerEntity player) {
        boolean blocking = shieldWarning
                && mc.currentScreen == null
                && mc.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() instanceof PlayerEntity target
                && target.isAlive()
                && target.isBlocking();

        if (blocking) {
            say(player, "§c§lKALKAN! §fBaltaya geç (2)");
            warningShown = true;
        } else if (warningShown) {
            player.sendMessage(Text.empty(), true);
            warningShown = false;
        }
    }
}
