package com.fpsboost.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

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

    // ------------------------------------------------------------------ jump reset tracker

    private static int prevHurt = 0;
    private static int sinceHit = -1;           // ticks since we were hit on the ground, -1 = no open window
    public static int jrSuccess = 0, jrTotal = 0;
    private static String jrText = "";
    private static boolean jrOk = false;
    private static long jrShownAt = 0;

    /** Per client tick. A jump reset = pressing jump right as you get hit while standing on the ground. */
    public static void tickJumpReset(MinecraftClient mc) {
        if (mc.player == null) { prevHurt = 0; sinceHit = -1; return; }
        int h = mc.player.hurtTime;
        boolean jumpHeld = mc.options.jumpKey.isPressed();

        if (h > prevHurt && mc.player.isOnGround()) {
            sinceHit = 0;
            jrTotal++;
        } else if (sinceHit >= 0) {
            sinceHit++;
        }
        prevHurt = h;

        if (sinceHit >= 0) {
            if (jumpHeld && mc.player.isOnGround() || (jumpHeld && sinceHit == 0)) {
                jrSuccess++;
                jrOk = true;
                jrText = "Jump Reset  " + (sinceHit * 50) + " ms";
                jrShownAt = System.currentTimeMillis();
                sinceHit = -1;
            } else if (sinceHit > 3) {
                jrOk = false;
                jrText = "Jump Reset gagal";
                jrShownAt = System.currentTimeMillis();
                sinceHit = -1;
            }
        }
    }

    public static void drawJumpReset(DrawContext ctx, MinecraftClient mc) {
        if (System.currentTimeMillis() - jrShownAt > 1500 || jrText.isEmpty()) return;
        int w = mc.textRenderer.getWidth(jrText);
        int cx = mc.getWindow().getScaledWidth() / 2;
        int cy = mc.getWindow().getScaledHeight() / 2 + 44;
        ctx.fill(cx - w / 2 - 5, cy - 3, cx + w / 2 + 5, cy + 11, 0x99101015);
        ctx.drawTextWithShadow(mc.textRenderer, jrText, cx - w / 2, cy, jrOk ? 0xFF4FD16B : 0xFFE0524F);
    }

    // ------------------------------------------------------------------ range player detector

    /** Lists players in range that you can actually see (line of sight), nearest first. */
    public static void drawDetector(DrawContext ctx, MinecraftClient mc, int range) {
        if (mc.player == null || mc.world == null) return;
        List<PlayerEntity> list = new ArrayList<>();
        for (var p : mc.world.getPlayers()) {
            if (p == mc.player || p.isSpectator()) continue;
            if (mc.player.distanceTo(p) <= range && mc.player.canSee(p)) list.add(p);
        }
        list.sort(Comparator.comparingDouble(p -> mc.player.distanceTo(p)));

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        lines.add("Players " + list.size() + " (" + range + "m)");
        colors.add(0xFF4F8CFF);
        int shown = Math.min(5, list.size());
        for (int i = 0; i < shown; i++) {
            PlayerEntity p = list.get(i);
            float d = mc.player.distanceTo(p);
            lines.add(p.getName().getString() + "  " + String.format("%.1fm", d));
            colors.add(d <= 4 ? 0xFFE0524F : d <= 8 ? 0xFFF2C94C : 0xFFFFFFFF);
        }

        int w = 0;
        for (String l : lines) w = Math.max(w, mc.textRenderer.getWidth(l));
        int x = mc.getWindow().getScaledWidth() - w - 12;
        int y = 6;
        int h = lines.size() * 11 + 2;
        ctx.fill(x - 4, y - 2, x + w + 6, y - 2 + h + 2, 0x99101015);
        ctx.fill(x + w + 4, y - 2, x + w + 6, y - 2 + h + 2, 0xFF4F8CFF);
        for (int i = 0; i < lines.size(); i++) {
            ctx.drawTextWithShadow(mc.textRenderer, lines.get(i), x, y + i * 11, colors.get(i));
        }
    }
}
