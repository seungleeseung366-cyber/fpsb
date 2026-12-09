package com.fpsboost.client;

import com.fpsboost.config.FpsConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds resource packs with downscaled vanilla textures.
 * Profiles: FPS (everything lower), CPVP and SwordPvP (important PvP textures stay full resolution),
 * Custom (your own toggles). Each profile writes its own zip in the resourcepacks folder.
 */
public final class TexturePackBuilder {
    public static volatile String status = "Belum dibuat";
    public static volatile boolean running = false;

    private static final String[] NAMES = {"FPS", "CPVP", "SwordPvP", "Custom"};

    /** Textures whose path contains one of these stay at full resolution (left out of the pack). */
    private static final String[][] KEEP = {
            {},
            {"obsidian", "end_crystal", "respawn_anchor", "glowstone", "totem", "golden_apple",
                    "ender_pearl", "potion", "experience_bottle", "tnt"},
            {"_sword.png", "_axe.png", "shield", "equipment", "totem", "golden_apple",
                    "ender_pearl", "potion", "/bow", "crossbow", "trident", "/mace"},
            {}
    };

    private static final String[] FIRE = {
            "textures/block/fire_0.png", "textures/block/fire_1.png",
            "textures/block/soul_fire_0.png", "textures/block/soul_fire_1.png"};

    private TexturePackBuilder() { }

    public static String profileName(int i) { return NAMES[Math.floorMod(i, NAMES.length)]; }

    /** Selecting FPS / CPVP / SwordPvP loads a sensible preset; Custom keeps your toggles. */
    public static void applyPreset(FpsConfig cfg) {
        if (cfg.texProfile < 3) {
            cfg.texBlocks = true;
            cfg.texItems = true;
            cfg.texEntities = true;
            cfg.texFactor = 2;
            cfg.texLowFire = true;
            cfg.texNoCrystalFx = (cfg.texProfile == 1);   // CPVP: no crystal explosion particles
        }
    }

    public static void generate(MinecraftClient client, FpsConfig cfg) {
        if (running) return;
        running = true;
        status = "Memproses...";
        ResourceManager rm = client.getResourceManager();
        final int profile = Math.floorMod(cfg.texProfile, NAMES.length);
        final int factor = cfg.texFactor;
        final boolean b = cfg.texBlocks, i = cfg.texItems, e = cfg.texEntities, fire = cfg.texLowFire, fx = cfg.texNoCrystalFx;
        Thread t = new Thread(() -> {
            try {
                int n = build(rm, profile, factor, b, i, e, fire, fx);
                status = "Selesai: " + n + " tekstur (FPSBoost-" + NAMES[profile] + ".zip)";
            } catch (Throwable ex) {
                status = "Gagal: " + ex.getMessage();
            } finally {
                running = false;
            }
        }, "fpsboost-texture");
        t.setDaemon(true);
        t.start();
    }

    private static int build(ResourceManager rm, int profile, int f,
                             boolean blocks, boolean items, boolean entities, boolean lowFire, boolean noFx) throws Exception {
        List<String> dirs = new ArrayList<>();
        if (blocks) dirs.add("textures/block");
        if (items) dirs.add("textures/item");
        if (entities) dirs.add("textures/entity");
        String[] keep = KEEP[profile];

        Path outDir = FabricLoader.getInstance().getGameDir().resolve("resourcepacks");
        Files.createDirectories(outDir);
        Path zip = outDir.resolve("FPSBoost-" + NAMES[profile] + ".zip");
        Set<String> written = new HashSet<>();
        int count = 0;

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write(("{\"pack\":{\"pack_format\":75,\"description\":\"FPS Boost " + NAMES[profile] + "\"}}")
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            for (String dir : dirs) {
                Map<Identifier, Resource> found = rm.findResources(dir,
                        id -> id.getNamespace().equals("minecraft") && id.getPath().endsWith(".png"));
                for (Map.Entry<Identifier, Resource> en : found.entrySet()) {
                    Identifier id = en.getKey();
                    String path = id.getPath();
                    if (path.contains("player") || path.contains("/steve") || path.contains("/alex")) continue;

                    boolean isFire = lowFire && isFire(path);
                    if (!isFire && matchesKeep(path, keep)) continue;

                    Optional<Resource> meta = rm.getResource(id.withPath(path + ".mcmeta"));
                    if (meta.isPresent()) {
                        try (InputStream in = meta.get().getInputStream()) {
                            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            if (json.contains("\"width\"") || json.contains("\"height\"")) continue;
                        }
                    }

                    BufferedImage img;
                    try (InputStream in = en.getValue().getInputStream()) {
                        img = ImageIO.read(in);
                    }
                    if (img == null) continue;

                    BufferedImage out = null;
                    if (img.getWidth() % f == 0 && img.getHeight() % f == 0 && img.getWidth() / f >= 2) {
                        out = downscale(img, f);
                    } else if (isFire) {
                        out = img;
                    }
                    if (out == null) continue;
                    if (isFire) out = clearTop(out);

                    writePng(zos, path, out);
                    if (meta.isPresent()) writeMeta(zos, path, meta.get());
                    written.add(path);
                    count++;
                }
            }

            // Fire textures also when blocks are off or were skipped above
            if (lowFire) {
                for (String p : FIRE) {
                    if (written.contains(p)) continue;
                    Identifier id = Identifier.of("minecraft", p);
                    Optional<Resource> r = rm.getResource(id);
                    if (r.isEmpty()) continue;
                    BufferedImage img;
                    try (InputStream in = r.get().getInputStream()) {
                        img = ImageIO.read(in);
                    }
                    if (img == null) continue;
                    writePng(zos, p, clearTop(img));
                    Optional<Resource> meta = rm.getResource(id.withPath(p + ".mcmeta"));
                    if (meta.isPresent()) writeMeta(zos, p, meta.get());
                    count++;
                }
            }

            // Crystal FX off: blank the explosion + smoke particle sprites (crystal blasts use them)
            if (noFx) {
                List<String> fx = new ArrayList<>();
                for (int n = 0; n < 16; n++) fx.add("explosion_" + n);
                for (int n = 0; n < 12; n++) fx.add("big_smoke_" + n);
                for (int n = 0; n < 8; n++) fx.add("generic_" + n);
                for (String name : fx) {
                    String p = "textures/particle/" + name + ".png";
                    Optional<Resource> r = rm.getResource(Identifier.of("minecraft", p));
                    if (r.isEmpty()) continue;
                    BufferedImage img;
                    try (InputStream in = r.get().getInputStream()) {
                        img = ImageIO.read(in);
                    }
                    if (img == null) continue;
                    writePng(zos, p, new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB));
                    count++;
                }
            }
        }
        return count;
    }

    private static boolean matchesKeep(String path, String[] keep) {
        for (String k : keep) if (path.contains(k)) return true;
        return false;
    }

    private static boolean isFire(String path) {
        for (String p : FIRE) if (p.equals(path)) return true;
        return false;
    }

    private static void writePng(ZipOutputStream zos, String path, BufferedImage img) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bos);
        zos.putNextEntry(new ZipEntry("assets/minecraft/" + path));
        zos.write(bos.toByteArray());
        zos.closeEntry();
    }

    private static void writeMeta(ZipOutputStream zos, String path, Resource meta) throws Exception {
        zos.putNextEntry(new ZipEntry("assets/minecraft/" + path + ".mcmeta"));
        try (InputStream in = meta.getInputStream()) {
            zos.write(in.readAllBytes());
        }
        zos.closeEntry();
    }

    /** Low fire: make the upper ~55% of every frame transparent so flames stay near the bottom of the screen. */
    private static BufferedImage clearTop(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int frame = Math.max(1, w);
        for (int y = 0; y < h; y++) {
            boolean clear = (y % frame) < frame * 0.55;
            for (int x = 0; x < w; x++) {
                dst.setRGB(x, y, clear ? 0 : src.getRGB(x, y));
            }
        }
        return dst;
    }

    /** Box filter with alpha-weighted averaging so transparent edges don't turn dark. */
    private static BufferedImage downscale(BufferedImage src, int f) {
        int nw = src.getWidth() / f, nh = src.getHeight() / f;
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        int n = f * f;
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                long a = 0, r = 0, g = 0, b = 0;
                for (int dy = 0; dy < f; dy++) {
                    for (int dx = 0; dx < f; dx++) {
                        int p = src.getRGB(x * f + dx, y * f + dy);
                        int pa = (p >>> 24) & 255;
                        a += pa;
                        r += (long) ((p >> 16) & 255) * pa;
                        g += (long) ((p >> 8) & 255) * pa;
                        b += (long) (p & 255) * pa;
                    }
                }
                int out = 0;
                if (a > 0) {
                    out = ((int) (a / n) << 24) | ((int) (r / a) << 16) | ((int) (g / a) << 8) | (int) (b / a);
                }
                dst.setRGB(x, y, out);
            }
        }
        return dst;
    }
}
