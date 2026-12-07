package com.fpsboost.client;

import com.fpsboost.config.FpsConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.SimpleOption;

/** Applies settings to vanilla options and throttles frame rate dynamically. */
public final class Optimizer {
    private static int lastCap = -1;

    // Shader guard state
    private static int guardTicks = 0;
    private static int guardCooldown = 0;
    private static int lowCount = 0;
    private static int highCount = 0;
    private static int guardBaseView = -1;

    private Optimizer() { }

    /** Per-tick: choose the frame cap (cheap; only writes when the value changes). */
    public static void tick(MinecraftClient client) {
        if (client.options == null) return;
        FpsConfig cfg = FpsConfig.get();

        int wanted = cfg.maxFps;
        if (cfg.throttleWhenUnfocused && !client.isWindowFocused()) {
            wanted = cfg.unfocusedFps;
        }
        if (wanted != lastCap) {
            client.options.getMaxFps().setValue(wanted);
            lastCap = wanted;
        }
    }

    /** Adaptive guard: lowers view distance when FPS stays under target, restores it when FPS is healthy. */
    public static void guardTick(MinecraftClient client) {
        FpsConfig cfg = FpsConfig.get();
        if (client.options == null) return;
        SimpleOption<Integer> view = client.options.getViewDistance();

        if (!cfg.guardEnabled || client.world == null || !client.isWindowFocused()) {
            // Guard off: give the original distance back
            if (!cfg.guardEnabled && guardBaseView > 0 && view.getValue() < guardBaseView) {
                view.setValue(guardBaseView);
            }
            if (!cfg.guardEnabled) guardBaseView = -1;
            return;
        }

        if (guardBaseView < 0) guardBaseView = view.getValue();
        if (guardCooldown > 0) { guardCooldown--; return; }
        if (++guardTicks < 40) return; // check every ~2 seconds
        guardTicks = 0;

        int fps = client.getCurrentFps();
        int current = view.getValue();

        if (fps < cfg.guardTargetFps * 0.9) {
            highCount = 0;
            if (++lowCount >= 2 && current > cfg.guardMinViewDistance) {
                view.setValue(current - 1);
                lowCount = 0;
                guardCooldown = 200; // wait ~10s after a change (chunk reload)
            }
        } else if (fps > cfg.guardTargetFps * 1.5) {
            lowCount = 0;
            if (++highCount >= 5 && current < guardBaseView) {
                view.setValue(current + 1);
                highCount = 0;
                guardCooldown = 200;
            }
        } else {
            lowCount = 0;
            highCount = 0;
        }
    }

    /** One-shot: push the visual/GPU settings into vanilla options. */
    public static void applyAll(MinecraftClient client) {
        GameOptions o = client.options;
        if (o == null) return;
        FpsConfig cfg = FpsConfig.get();

        o.getEnableVsync().setValue(!cfg.disableVsync);
        setEnum(o.getParticles(), cfg.minimalParticles ? "MINIMAL" : "ALL");
        setEnum(o.getCloudRenderMode(), cfg.noClouds ? "OFF" : "FANCY");
        o.getEntityShadows().setValue(!cfg.noEntityShadows);
        o.getEntityDistanceScaling().setValue(cfg.entityDistancePercent / 100.0);
        o.getBiomeBlendRadius().setValue(cfg.biomeBlend);
        o.getMipmapLevels().setValue(cfg.mipmaps);

        lastCap = -1; // force re-apply of the frame cap
        tick(client);
        o.write();
    }

    /** Set an enum option by constant name, so we don't depend on the enum's package/class name. */
    private static <E extends Enum<E>> void setEnum(SimpleOption<E> option, String name) {
        for (E constant : option.getValue().getDeclaringClass().getEnumConstants()) {
            if (constant.name().equalsIgnoreCase(name)) {
                option.setValue(constant);
                return;
            }
        }
    }
}
