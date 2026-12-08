package com.fpsboost.client;

import com.fpsboost.config.FpsConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Local music player with synced lyrics.
 * Drop song.ogg (+ song.lrc with the same name) into  <game folder>/fpsboost/music/.
 * Decodes OGG with the STB Vorbis that ships with Minecraft and plays through OpenAL.
 * Lyrics are drawn in a small cloud at the top of the screen.
 */
public final class MusicPlayer {
    public static volatile String status = "";

    private static final class Decoded {
        ShortBuffer pcm;
        int channels, rate;
        String name;
    }

    private static final class Line {
        final long ms;
        final String text;
        Line(long ms, String text) { this.ms = ms; this.text = text; }
    }

    private static volatile Decoded pending;
    private static volatile boolean loading = false;
    private static volatile List<Line> lyrics = List.of();

    private static int source = 0, buffer = 0;
    private static String playingName = "";
    private static boolean paused = false;

    private static final Pattern STAMP = Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]");

    private MusicPlayer() { }

    public static Path dir() {
        return FabricLoader.getInstance().getGameDir().resolve("fpsboost").resolve("music");
    }

    public static void init() {
        try { Files.createDirectories(dir()); } catch (Exception ignored) { }
    }

    public static List<String> listTracks() {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir())) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.toLowerCase().endsWith(".ogg")) out.add(n);
            });
        } catch (Exception ignored) { }
        Collections.sort(out);
        return out;
    }

    // ------------------------------------------------------------------ controls

    public static void togglePlay(String name) {
        try {
            if (source != 0) {
                int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
                if (state == AL10.AL_PLAYING) {
                    AL10.alSourcePause(source);
                    paused = true;
                    status = "Jeda: " + playingName;
                    return;
                }
                if (state == AL10.AL_PAUSED) {
                    AL10.alSourcePlay(source);
                    paused = false;
                    status = "Memutar: " + playingName;
                    return;
                }
            }
        } catch (Throwable ignored) { }
        play(name);
    }

    public static void play(String name) {
        if (name == null || name.isEmpty()) { status = "Belum ada lagu di folder fpsboost/music"; return; }
        if (loading) return;
        Path file = dir().resolve(name);
        if (!Files.isRegularFile(file)) { status = "File tidak ditemukan"; return; }
        stop();
        loading = true;
        status = "Memuat " + name + "...";

        Thread t = new Thread(() -> {
            ByteBuffer mem = null;
            try {
                byte[] data = Files.readAllBytes(file);
                mem = MemoryUtil.memAlloc(data.length);
                mem.put(data).flip();
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    IntBuffer ch = stack.mallocInt(1);
                    IntBuffer sr = stack.mallocInt(1);
                    ShortBuffer pcm = STBVorbis.stb_vorbis_decode_memory(mem, ch, sr);
                    if (pcm == null) {
                        status = "Gagal membaca OGG (pastikan format Vorbis)";
                    } else {
                        Decoded d = new Decoded();
                        d.pcm = pcm;
                        d.channels = ch.get(0);
                        d.rate = sr.get(0);
                        d.name = name;
                        pending = d;
                    }
                }
            } catch (Throwable e) {
                status = "Gagal: " + e.getMessage();
            } finally {
                if (mem != null) MemoryUtil.memFree(mem);
                loading = false;
            }
        }, "fpsboost-music-decode");
        t.setDaemon(true);
        t.start();
    }

    public static void stop() {
        pending = null;
        cleanup();
        paused = false;
        lyrics = List.of();
        playingName = "";
        if (!loading) status = "Berhenti";
    }

    public static void next() {
        List<String> tracks = listTracks();
        if (tracks.isEmpty()) return;
        int i = tracks.indexOf(playingName);
        play(tracks.get((i + 1) % tracks.size()));
    }

    private static void cleanup() {
        try {
            if (source != 0) {
                AL10.alSourceStop(source);
                AL10.alDeleteSources(source);
            }
            if (buffer != 0) AL10.alDeleteBuffers(buffer);
        } catch (Throwable ignored) { }
        source = 0;
        buffer = 0;
    }

    // ------------------------------------------------------------------ per tick (render thread)

    public static void tick(MinecraftClient client) {
        Decoded d = pending;
        if (d != null) {
            pending = null;
            startPlayback(d);
        }
        if (source == 0) return;
        try {
            FpsConfig cfg = FpsConfig.get();
            AL10.alSourcef(source, AL10.AL_GAIN, Math.max(0, Math.min(100, cfg.musicVolume)) / 100f);
            int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
            if (state == AL10.AL_STOPPED && !paused) {
                String finished = playingName;
                cleanup();
                lyrics = List.of();
                if (cfg.musicLoop) {
                    List<String> tracks = listTracks();
                    if (tracks.size() <= 1) play(finished); else next();
                } else {
                    status = "Selesai";
                }
            }
        } catch (Throwable e) {
            status = "Audio tidak tersedia: " + e.getMessage();
            source = 0;
        }
    }

    private static void startPlayback(Decoded d) {
        try {
            cleanup();
            buffer = AL10.alGenBuffers();
            int format = d.channels == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16;
            AL10.alBufferData(buffer, format, d.pcm, d.rate);
            MemoryUtil.memFree(d.pcm);

            source = AL10.alGenSources();
            AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
            AL10.alSourcef(source, AL10.AL_GAIN, FpsConfig.get().musicVolume / 100f);
            AL10.alSourcePlay(source);

            playingName = d.name;
            paused = false;
            lyrics = loadLyrics(d.name);
            status = "Memutar: " + d.name + (lyrics.isEmpty() ? " (tanpa lirik)" : "");
        } catch (Throwable e) {
            status = "Audio tidak tersedia: " + e.getMessage();
            source = 0;
        }
    }

    // ------------------------------------------------------------------ lyrics (.lrc)

    private static List<Line> loadLyrics(String trackName) {
        String base = trackName.substring(0, trackName.length() - 4);
        Path lrc = dir().resolve(base + ".lrc");
        if (!Files.isRegularFile(lrc)) lrc = dir().resolve(base + ".LRC");
        List<Line> out = new ArrayList<>();
        if (!Files.isRegularFile(lrc)) return out;
        try {
            for (String line : Files.readAllLines(lrc)) {
                Matcher m = STAMP.matcher(line);
                List<Long> stamps = new ArrayList<>();
                int end = 0;
                while (m.find()) {
                    long min = Long.parseLong(m.group(1));
                    long sec = Long.parseLong(m.group(2));
                    String frac = m.group(3);
                    long ms = 0;
                    if (frac != null) {
                        ms = Long.parseLong(frac);
                        if (frac.length() == 2) ms *= 10;
                        else if (frac.length() == 1) ms *= 100;
                        else if (frac.length() > 3) ms = Long.parseLong(frac.substring(0, 3));
                    }
                    stamps.add(min * 60_000 + sec * 1000 + ms);
                    end = m.end();
                }
                if (stamps.isEmpty()) continue;
                String text = line.substring(end).trim();
                for (long ms : stamps) out.add(new Line(ms, text));
            }
        } catch (Exception ignored) { }
        out.sort((a, b) -> Long.compare(a.ms, b.ms));
        return out;
    }

    // ------------------------------------------------------------------ cloud lyric overlay

    public static void drawLyrics(DrawContext ctx, MinecraftClient mc) {
        if (!FpsConfig.get().lyricsEnabled || source == 0) return;
        List<Line> ls = lyrics;
        if (ls.isEmpty()) return;

        long nowMs;
        try {
            nowMs = (long) (AL10.alGetSourcef(source, AL11.AL_SEC_OFFSET) * 1000f);
        } catch (Throwable e) {
            return;
        }

        int idx = -1;
        for (int i = 0; i < ls.size(); i++) {
            if (ls.get(i).ms <= nowMs) idx = i; else break;
        }
        if (idx < 0) return;
        String current = ls.get(idx).text;
        String nextText = idx + 1 < ls.size() ? ls.get(idx + 1).text : "";
        if (current.isEmpty() && nextText.isEmpty()) return;

        var tr = mc.textRenderer;
        int w = Math.max(tr.getWidth(current), tr.getWidth(nextText)) + 24;
        boolean two = !nextText.isEmpty();
        int h = two ? 28 : 16;
        int cx = mc.getWindow().getScaledWidth() / 2;
        int sway = (int) (Math.sin(System.currentTimeMillis() / 900.0) * 3);
        int x0 = cx - w / 2 + sway, x1 = x0 + w, y = 24;

        int cloud = 0xCCEEF4FF;
        // bumps on top
        ctx.fill(x0 + 8, y - 4, x0 + 26, y, cloud);
        ctx.fill(x0 + w / 2 - 12, y - 7, x0 + w / 2 + 12, y, cloud);
        ctx.fill(x1 - 26, y - 4, x1 - 8, y, cloud);
        // body
        ctx.fill(x0, y, x1, y + h, cloud);
        ctx.fill(x0 - 2, y + 3, x0, y + h - 3, cloud);
        ctx.fill(x1, y + 3, x1 + 2, y + h - 3, cloud);

        ctx.drawText(tr, current, cx + sway - tr.getWidth(current) / 2, y + 4, 0xFF2A3350, false);
        if (two) {
            ctx.drawText(tr, nextText, cx + sway - tr.getWidth(nextText) / 2, y + 16, 0xFF7C86A6, false);
        }
    }
}
