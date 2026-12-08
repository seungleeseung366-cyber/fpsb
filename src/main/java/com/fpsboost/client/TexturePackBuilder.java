package com.fpsboost.client;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds a resource pack (resourcepacks/FPSBoost-LowRes.zip) with downscaled vanilla textures.
 * Smaller textures = less VRAM and a smaller atlas, which helps weak GPUs and phones.
 */
public final class TexturePackBuilder {
    public static volatile String status = "Belum dibuat";
    public static volatile boolean running = false;

    private TexturePackBuilder() { }

    public static void generate(MinecraftClient client, int factor, boolean blocks, boolean items, boolean entities) {
        if (running) return;
        running = true;
        status = "Memproses...";
        ResourceManager rm = client.getResourceManager();
        Thread t = new Thread(() -> {
            try {
                int n = build(rm, factor, blocks, items, entities);
                status = "Selesai: " + n + " tekstur";
            } catch (Throwable e) {
                status = "Gagal: " + e.getMessage();
            } finally {
                running = false;
            }
        }, "fpsboost-texture");
        t.setDaemon(true);
        t.start();
    }

    private static int build(ResourceManager rm, int f, boolean blocks, boolean items, boolean entities) throws Exception {
        List<String> dirs = new ArrayList<>();
        if (blocks) dirs.add("textures/block");
        if (items) dirs.add("textures/item");
        if (entities) dirs.add("textures/entity");

        Path outDir = FabricLoader.getInstance().getGameDir().resolve("resourcepacks");
        Files.createDirectories(outDir);
        Path zip = outDir.resolve("FPSBoost-LowRes.zip");
        int count = 0;

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry("pack.mcmeta"));
            zos.write("{\"pack\":{\"pack_format\":75,\"description\":\"FPS Boost low-res textures\"}}"
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            for (String dir : dirs) {
                Map<Identifier, Resource> found = rm.findResources(dir,
                        id -> id.getNamespace().equals("minecraft") && id.getPath().endsWith(".png"));
                for (Map.Entry<Identifier, Resource> en : found.entrySet()) {
                    Identifier id = en.getKey();
                    String path = id.getPath();
                    if (path.contains("player") || path.contains("/steve") || path.contains("/alex")) continue;

                    // Skip animations that declare an explicit frame size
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
                    if (img.getWidth() % f != 0 || img.getHeight() % f != 0 || img.getWidth() / f < 2) continue;

                    BufferedImage small = downscale(img, f);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    ImageIO.write(small, "png", bos);

                    zos.putNextEntry(new ZipEntry("assets/minecraft/" + path));
                    zos.write(bos.toByteArray());
                    zos.closeEntry();

                    if (meta.isPresent()) { // keep animation timing
                        zos.putNextEntry(new ZipEntry("assets/minecraft/" + path + ".mcmeta"));
                        try (InputStream in = meta.get().getInputStream()) {
                            zos.write(in.readAllBytes());
                        }
                        zos.closeEntry();
                    }
                    count++;
                }
            }
        }
        return count;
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
