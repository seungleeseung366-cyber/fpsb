package com.fpsboost.client;

import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Shader companion. Works on the shaderpacks folder only (no Iris API needed):
 *  - Lite / Ultra Lite: writes lower-cost option values into the pack's options file (shaderpacks/<pack>.txt),
 *    with a backup so it can be restored.
 *  - Slim copy: makes <pack>-Slim.zip without docs/previews. The original is never touched.
 */
public final class ShaderLite {
    public static volatile String status = "";
    public static volatile boolean running = false;

    private static final String NONE_MARK = "#fpsboost-none";

    private static final Pattern DEFINE = Pattern.compile(
            "^\\s*(//)?\\s*#\\s*define\\s+([A-Za-z0-9_]+)(?:\\s+([^\\s/]+))?\\s*(?://\\s*\\[(.*?)\\])?");

    private static final String[] BOOL_LITE = {
            "MOTION_BLUR", "MOTIONBLUR", "DOF", "DEPTH_OF_FIELD", "FILM_GRAIN", "FILMGRAIN",
            "CHROMATIC", "LENS_FLARE", "LENSFLARE"};
    private static final String[] BOOL_ULTRA = {
            "VOLUMETRIC", "GODRAY", "GOD_RAY", "SSAO", "SSR", "REFLECTION", "RAYTRACE"};
    private static final String[] NUM_KEYS = {
            "SHADOW_RES", "SHADOWRES", "SHADOWMAPRESOLUTION", "SHADOW_MAP", "SHADOW_DISTANCE", "SHADOWDISTANCE",
            "SAMPLES", "SAMPLE_COUNT"};

    private ShaderLite() { }

    private static Path packsDir() {
        return FabricLoader.getInstance().getGameDir().resolve("shaderpacks");
    }

    public static List<String> listPacks() {
        List<String> out = new ArrayList<>();
        Path dir = packsDir();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.endsWith("-Slim.zip")) { out.add(n); return; }
                if (n.toLowerCase().endsWith(".zip") || Files.isDirectory(p)) out.add(n);
            });
        } catch (Exception ignored) { }
        Collections.sort(out);
        return out;
    }

    // ------------------------------------------------------------------ public actions

    public static void applyLite(String pack, boolean ultra) {
        runAsync(() -> doApply(pack, ultra));
    }

    public static void restore(String pack) {
        runAsync(() -> doRestore(pack));
    }

    public static void slimCopy(String pack) {
        runAsync(() -> doSlim(pack));
    }

    private static void runAsync(ThrowingRunnable r) {
        if (running) return;
        running = true;
        status = "Memproses...";
        Thread t = new Thread(() -> {
            try { r.run(); } catch (Throwable e) { status = "Gagal: " + e.getMessage(); } finally { running = false; }
        }, "fpsboost-shader");
        t.setDaemon(true);
        t.start();
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    // ------------------------------------------------------------------ Lite / Ultra Lite

    private static final class Def {
        String value;              // null = plain on/off toggle
        List<String> choices;      // from the trailing // [a b c] comment, or null
    }

    private static void doApply(String pack, boolean ultra) throws Exception {
        if (pack == null || pack.isEmpty()) { status = "Pilih shaderpack dulu"; return; }
        Path packPath = packsDir().resolve(pack);
        if (!Files.exists(packPath)) { status = "Shaderpack tidak ditemukan"; return; }

        Map<String, Def> defs = scanDefines(packPath);
        Map<String, String> overrides = new LinkedHashMap<>();

        for (Map.Entry<String, Def> e : defs.entrySet()) {
            String name = e.getKey();
            String upper = name.toUpperCase(Locale.ROOT);
            Def d = e.getValue();

            if (d.value == null) {
                if (matches(upper, BOOL_LITE) || (ultra && matches(upper, BOOL_ULTRA))) {
                    overrides.put(name, "false");
                }
            } else if (d.choices != null && matches(upper, NUM_KEYS)) {
                String pick = pickLow(d.choices, ultra);
                if (pick != null) overrides.put(name, pick);
            }
        }

        if (overrides.isEmpty()) { status = "Tidak ada opsi berat yang dikenali di pack ini"; return; }

        Path txt = packsDir().resolve(pack + ".txt");
        Path bak = packsDir().resolve(pack + ".txt.fpsboost.bak");
        if (!Files.exists(bak)) {
            Files.writeString(bak, Files.exists(txt) ? Files.readString(txt) : NONE_MARK);
        }

        LinkedHashMap<String, String> current = new LinkedHashMap<>();
        if (Files.exists(txt)) {
            for (String line : Files.readAllLines(txt)) {
                int i = line.indexOf('=');
                if (i > 0) current.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
            }
        }
        current.putAll(overrides);

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : current.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        Files.writeString(txt, sb.toString());
        status = (ultra ? "Ultra Lite" : "Lite") + ": " + overrides.size() + " opsi diubah. Reload shader.";
    }

    private static boolean matches(String upperName, String[] keys) {
        for (String k : keys) if (upperName.contains(k)) return true;
        return false;
    }

    private static String pickLow(List<String> choices, boolean ultra) {
        List<double[]> nums = new ArrayList<>(); // [value]
        Map<Double, String> text = new HashMap<>();
        for (String c : choices) {
            try {
                double v = Double.parseDouble(c);
                nums.add(new double[]{v});
                text.put(v, c);
            } catch (NumberFormatException ex) {
                return null; // non-numeric list, skip
            }
        }
        if (nums.size() < 2) return null;
        nums.sort(Comparator.comparingDouble(a -> a[0]));
        int idx = ultra ? 0 : (nums.size() - 1) / 3;
        return text.get(nums.get(idx)[0]);
    }

    private static Map<String, Def> scanDefines(Path pack) throws Exception {
        Map<String, Def> defs = new LinkedHashMap<>();
        if (Files.isDirectory(pack)) {
            try (Stream<Path> s = Files.walk(pack)) {
                for (Path p : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (!isShaderSource(n) || Files.size(p) > 600_000) continue;
                    try (InputStream in = Files.newInputStream(p)) { scanStream(in, defs); }
                }
            }
        } else {
            try (ZipFile zf = new ZipFile(pack.toFile())) {
                for (Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                    ZipEntry ze = en.nextElement();
                    String n = ze.getName().toLowerCase(Locale.ROOT);
                    if (ze.isDirectory() || !isShaderSource(n) || ze.getSize() > 600_000) continue;
                    try (InputStream in = zf.getInputStream(ze)) { scanStream(in, defs); }
                }
            }
        }
        return defs;
    }

    private static boolean isShaderSource(String lowerName) {
        return lowerName.endsWith(".glsl") || lowerName.endsWith(".inc") || lowerName.endsWith(".h")
                || lowerName.endsWith(".fsh") || lowerName.endsWith(".vsh") || lowerName.endsWith(".gsh");
    }

    private static void scanStream(InputStream in, Map<String, Def> defs) throws Exception {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.contains("define")) continue;
                Matcher m = DEFINE.matcher(line);
                if (!m.find()) continue;
                String name = m.group(2);
                Def d = defs.get(name);
                if (d == null) {
                    d = new Def();
                    d.value = m.group(3);
                    String list = m.group(4);
                    if (list != null) d.choices = new ArrayList<>(Arrays.asList(list.trim().split("\\s+")));
                    defs.put(name, d);
                }
            }
        }
    }

    // ------------------------------------------------------------------ Restore

    private static void doRestore(String pack) throws Exception {
        if (pack == null || pack.isEmpty()) { status = "Pilih shaderpack dulu"; return; }
        Path txt = packsDir().resolve(pack + ".txt");
        Path bak = packsDir().resolve(pack + ".txt.fpsboost.bak");
        if (!Files.exists(bak)) { status = "Tidak ada backup untuk pack ini"; return; }
        String content = Files.readString(bak);
        if (content.equals(NONE_MARK)) Files.deleteIfExists(txt);
        else Files.writeString(txt, content);
        Files.delete(bak);
        status = "Pengaturan asli dikembalikan. Reload shader.";
    }

    // ------------------------------------------------------------------ Slim copy

    private static void doSlim(String pack) throws Exception {
        if (pack == null || pack.isEmpty()) { status = "Pilih shaderpack dulu"; return; }
        Path src = packsDir().resolve(pack);
        if (!Files.isRegularFile(src) || !pack.toLowerCase().endsWith(".zip")) {
            status = "Slim copy hanya untuk shaderpack .zip";
            return;
        }
        String base = pack.substring(0, pack.length() - 4);
        Path out = packsDir().resolve(base + "-Slim.zip");
        int kept = 0, dropped = 0;

        try (ZipFile zf = new ZipFile(src.toFile());
             ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            for (Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                boolean inShaders = name.startsWith("shaders/");
                boolean junk = lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".psd")
                        || lower.endsWith(".bak") || lower.endsWith(".zip");
                if (!inShaders || junk) { dropped++; continue; }
                zos.putNextEntry(new ZipEntry(name));
                try (InputStream in = zf.getInputStream(ze)) { in.transferTo(zos); }
                zos.closeEntry();
                kept++;
            }
        }
        if (kept == 0) {
            Files.deleteIfExists(out);
            status = "Struktur pack tidak dikenali (tidak ada folder shaders/)";
            return;
        }
        status = "Selesai: " + base + "-Slim.zip (" + dropped + " file dibuang)";
    }
}
