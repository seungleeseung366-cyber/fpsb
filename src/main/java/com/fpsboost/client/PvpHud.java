package com.fpsboost.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;

/** PvP companion: CPS counter, combo counter, target info. Information only. */
public final class PvpHud {
    private static final ArrayDeque<Long> LEFT = new ArrayDeque<>();
    private static final ArrayDeque<Long> RIGHT = new ArrayDeque<>();
    private static boolean leftDown = false, rightDown = false;

    public static int combo = 0;
    private static long lastHit = 0;

    private PvpHud() { }

    /** Called every rendered frame: counts mouse-button presses without consuming game input. */
    public static void pollClicks(MinecraftClient mc) {
        long window = mc.getWindow().getHandle();
        boolean l = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean r = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        long now = System.currentTimeMillis();
        if (mc.currentScreen == null) {
            if (l && !leftDown) LEFT.addLast(now);
            if (r && !rightDown) RIGHT.addLast(now);
        }
        leftDown = l;
        rightDown = r;
        trim(LEFT, now);
        trim(RIGHT, now);
    }

    private static void trim(ArrayDeque<Long> q, long now) {
        while (!q.isEmpty() && now - q.peekFirst() > 1000) q.removeFirst();
    }

    public static int leftCps() { return LEFT.size(); }
    public static int rightCps() { return RIGHT.size(); }

    public static void onAttack() {
        combo++;
        lastHit = System.currentTimeMillis();
    }

    /** Combo resets when we get hurt or stop hitting for 3 seconds (approximation). */
    public static void tickCombo(MinecraftClient mc) {
        if (mc.player != null && mc.player.hurtTime > 0) combo = 0;
        if (System.currentTimeMillis() - lastHit > 3000) combo = 0;
    }

    /** Name, HP and distance of the entity under the crosshair. */
    public static void drawTarget(DrawContext ctx, MinecraftClient mc) {
        Entity e = mc.targetedEntity;
        if (mc.player == null || !(e instanceof LivingEntity le) || e == mc.player) return;

        String text = le.getName().getString()
                + "  " + String.format("%.1f/%.0f", le.getHealth(), le.getMaxHealth())
                + "  " + String.format("%.1fm", mc.player.distanceTo(le));
        int w = mc.textRenderer.getWidth(text);
        int cx = mc.getWindow().getScaledWidth() / 2;
        int cy = mc.getWindow().getScaledHeight() / 2 + 24;
        int x = cx - w / 2;

        ctx.fill(x - 5, cy - 3, x + w + 5, cy + 13, 0x99101015);
        float ratio = Math.max(0f, Math.min(1f, le.getHealth() / Math.max(1f, le.getMaxHealth())));
        ctx.fill(x - 5, cy + 11, x - 5 + (int) ((w + 10) * ratio), cy + 13, ratio > 0.5f ? 0xFF4FD16B : 0xFFE0524F);
        ctx.drawTextWithShadow(mc.textRenderer, text, x, cy, 0xFFFFFFFF);
    }
}
