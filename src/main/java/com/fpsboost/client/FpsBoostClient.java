package com.fpsboost.client;

import com.fpsboost.config.FpsConfig;
import com.fpsboost.ui.FpsBoostScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.entity.player.PlayerEntity;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class FpsBoostClient implements ClientModInitializer {
    public static final String MOD_ID = "fpsboost";
    private static KeyBinding openKey;
    private static KeyBinding zoomKey;

    private static boolean zooming = false;
    private static int savedFov = 70;

    @Override
    public void onInitializeClient() {
        FpsConfig.load();
        MusicPlayer.init();

        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.fpsboost.open", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyBinding.Category.MISC));
        zoomKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.fpsboost.zoom", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_C, KeyBinding.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Optimizer.tick(client);
            Optimizer.guardTick(client);
            MusicPlayer.tick(client);
            PvpHud.tickJumpReset(client);
            zoomTick(client);
            while (openKey.wasPressed()) {
                client.setScreen(new FpsBoostScreen(client.currentScreen));
            }
        });

        ClientTickEvents.START_CLIENT_TICK.register(new ClientTickEvents.StartTick() {
            private boolean done = false;
            @Override
            public void onStartTick(MinecraftClient client) {
                if (!done && client.options != null) {
                    done = true;
                    Optimizer.applyAll(client);
                }
            }
        });

        // /fpsboost  -> works without a keyboard (touch launchers)
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("fpsboost").executes(ctx -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    mc.send(() -> mc.setScreen(new FpsBoostScreen(mc.currentScreen)));
                    return 1;
                })));

        // Combat crosshair: red square while aiming at another player (replaces the vanilla crosshair then)
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, previous -> (context, tickCounter) -> {
            FpsConfig cfg = FpsConfig.get();
            MinecraftClient mc = MinecraftClient.getInstance();
            if (cfg.combatCrosshair && mc.player != null
                    && mc.targetedEntity instanceof PlayerEntity target && target != mc.player) {
                int cx = mc.getWindow().getScaledWidth() / 2;
                int cy = mc.getWindow().getScaledHeight() / 2;
                int s = 6;
                int red = 0xFFFF3B3B;
                context.fill(cx - s, cy - s, cx + s + 1, cy - s + 1, red);
                context.fill(cx - s, cy + s, cx + s + 1, cy + s + 1, red);
                context.fill(cx - s, cy - s, cx - s + 1, cy + s + 1, red);
                context.fill(cx + s, cy - s, cx + s + 1, cy + s + 1, red);
                context.fill(cx - 1, cy - 1, cx + 2, cy + 2, red);
            } else {
                previous.render(context, tickCounter);
            }
        });

        // Combo counter: count our own attacks on living entities
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient() && entity instanceof LivingEntity) PvpHud.onAttack();
            return ActionResult.PASS;
        });

        // Overlay: FPS / coordinates / ping / PvP info
        HudElementRegistry.addLast(Identifier.of(MOD_ID, "overlay"), (context, tickCounter) -> {
            FpsConfig cfg = FpsConfig.get();
            MinecraftClient mc = MinecraftClient.getInstance();
            PvpHud.pollClicks(mc);
            PvpHud.tickCombo(mc);
            if (mc.options.hudHidden) return;

            List<String> lines = new ArrayList<>();
            if (cfg.showFpsHud) lines.add(mc.getCurrentFps() + " FPS");
            if (cfg.showCoords && mc.player != null) {
                lines.add(String.format("XYZ %.0f %.0f %.0f", mc.player.getX(), mc.player.getY(), mc.player.getZ()));
            }
            if (cfg.showPing && mc.player != null && mc.getNetworkHandler() != null && !mc.isInSingleplayer()) {
                var entry = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
                if (entry != null) lines.add(entry.getLatency() + " ms");
            }
            if (cfg.showCps) lines.add("CPS " + PvpHud.leftCps() + " | " + PvpHud.rightCps());
            if (cfg.showCombo) lines.add("Combo " + PvpHud.combo);
            if (cfg.showJumpReset) lines.add("JR " + PvpHud.jrSuccess + "/" + PvpHud.jrTotal);
            if (cfg.showTarget) PvpHud.drawTarget(context, mc);
            if (cfg.showJumpReset) PvpHud.drawJumpReset(context, mc);
            if (cfg.showDetector) PvpHud.drawDetector(context, mc, cfg.detectorRange);
            MusicPlayer.drawLyrics(context, mc);
            if (lines.isEmpty()) return;

            int w = 0;
            for (String l : lines) w = Math.max(w, mc.textRenderer.getWidth(l));
            int h = lines.size() * 11 + 2;
            context.fill(4, 4, 4 + w + 10, 4 + h, 0x99101015);
            context.fill(4, 4, 6, 4 + h, 0xFF4F8CFF);
            int y = 6;
            for (String l : lines) {
                context.drawTextWithShadow(mc.textRenderer, l, 10, y, 0xFFFFFFFF);
                y += 11;
            }
        });
    }

    /** Hold-to-zoom by temporarily lowering the FOV option (no mixin needed). */
    private static void zoomTick(MinecraftClient client) {
        if (client.options == null) return;
        FpsConfig cfg = FpsConfig.get();
        boolean want = cfg.zoomEnabled && client.currentScreen == null && zoomKey.isPressed();

        if (want && !zooming) {
            savedFov = client.options.getFov().getValue();
            zooming = true;
        }
        if (want) {
            client.options.getFov().setValue(cfg.zoomFov);
        } else if (zooming) {
            client.options.getFov().setValue(savedFov);
            zooming = false;
        }
    }
}
