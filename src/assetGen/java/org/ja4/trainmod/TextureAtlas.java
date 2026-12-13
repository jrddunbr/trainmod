package org.ja4.trainmod;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

public final class TextureAtlas {
    private static final int COLUMN_WIDTH = 455;
    private static final int COLUMN_GAP = 22;
    private static final int MARGIN = 24;
    private static final int CELL_HEIGHT = 71;
    private static final int CELL_WIDTH = 88;
    private static final int COLUMNS = 5;
    private static final Color PAPER = new Color(0xfff9ed);
    private static final Color INK = new Color(0x262d2d);

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args[0]);
        Files.createDirectories(output);
        var palettes = RailwayTextures.Palette.values();
        var variants = java.util.Arrays.stream(palettes).map(RailwayTextures::create).toList();
        var version = resourcePackVersion();
        int height = 208 + sectionHeight(group(variants.getFirst(), "rail").size())
            + sectionHeight(group(variants.getFirst(), "item").size())
            + sectionHeight(group(variants.getFirst(), "block").size());
        int width = 2 * MARGIN + palettes.length * COLUMN_WIDTH + (palettes.length - 1) * COLUMN_GAP;
        var atlas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var pen = atlas.createGraphics();
        pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        pen.setColor(new Color(0xede4d3));
        pen.fillRect(0, 0, width, height);
        label(pen, "TRAINMOD", MARGIN, 32, Font.MONOSPACED, Font.BOLD, 14);
        label(pen, "Railway texture atlas", MARGIN, 68, Font.SERIF, Font.BOLD, 34);
        label(pen, "Inventory icons and world materials at enlarged pixel scale", MARGIN, 92, Font.SANS_SERIF, Font.PLAIN, 15);
        for (int i = 0; i < palettes.length; i++) {
            var palette = palettes[i];
            var textures = variants.get(i);
            int x = MARGIN + i * (COLUMN_WIDTH + COLUMN_GAP);
            pen.setColor(PAPER);
            pen.fillRect(x, 114, COLUMN_WIDTH, height - 138);
            pen.setColor(new Color(palette.enamel));
            pen.fillRect(x, 114, COLUMN_WIDTH, 5);
            label(pen, (char) ('A' + i) + " / " + palette.title + (i == 0 ? " · in-game default" : ""),
                x + 16, 143, Font.SERIF, Font.BOLD, 21);
            label(pen, palette.description, x + 16, 163, Font.SANS_SERIF, Font.PLAIN, 13);
            int y = section(pen, "TRACK KITS", group(textures, "rail"), x, 184);
            y = section(pen, "BLUEPRINTS & EQUIPMENT", group(textures, "item"), x, y);
            section(pen, "BLOCK MATERIALS", group(textures, "block"), x, y);
            if (i != 0) writePack(output, palette, textures, version);
        }
        pen.dispose();
        ImageIO.write(atlas, "png", output.resolve("trainmod-texture-atlas.png").toFile());
    }

    private static List<RailwayTextures.Texture> group(Map<String, RailwayTextures.Texture> textures, String group) {
        return textures.entrySet().stream().filter(entry -> !entry.getValue().label().isEmpty())
            .filter(entry -> switch (group) {
                case "rail" -> entry.getKey().endsWith("_rail");
                case "item" -> entry.getKey().startsWith("item/") && !entry.getKey().endsWith("_rail");
                default -> entry.getKey().startsWith("block/");
            }).map(Map.Entry::getValue).toList();
    }

    private static int section(Graphics2D pen, String title, List<RailwayTextures.Texture> textures, int left, int top) {
        label(pen, title, left + 16, top + 14, Font.MONOSPACED, Font.BOLD, 12);
        pen.setColor(new Color(0xccc2ac));
        pen.drawLine(left + 16, top + 20, left + COLUMN_WIDTH - 16, top + 20);
        for (int i = 0; i < textures.size(); i++) {
            var texture = textures.get(i);
            int x = left + 7 + i % COLUMNS * CELL_WIDTH;
            int y = top + 29 + i / COLUMNS * CELL_HEIGHT;
            int center = x + CELL_WIDTH / 2;
            pen.setColor(new Color(0xe9e1d2));
            pen.fillRect(center - 24, y, 48, 48);
            pen.drawImage(texture.image(), center - 24, y, 48, 48, null);
            pen.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            int labelWidth = pen.getFontMetrics().stringWidth(texture.label());
            pen.setColor(INK);
            pen.drawString(texture.label(), center - labelWidth / 2, y + 63);
        }
        return top + sectionHeight(textures.size());
    }

    private static int sectionHeight(int size) {
        return 32 + Math.ceilDiv(size, COLUMNS) * CELL_HEIGHT;
    }

    private static void label(Graphics2D pen, String text, int x, int y, String face, int style, int size) {
        pen.setColor(INK);
        pen.setFont(new Font(face, style, size));
        pen.drawString(text, x, y);
    }

    private static void writePack(Path output, RailwayTextures.Palette palette,
                                  Map<String, RailwayTextures.Texture> textures, List<Integer> version) throws IOException {
        var metadata = Map.of("pack", Map.of("description", "Trainmod textures · " + palette.title,
            "min_format", version, "max_format", version));
        String filename = "trainmod-" + palette.name().toLowerCase(Locale.ROOT) + ".zip";
        try (var zip = new ZipOutputStream(Files.newOutputStream(output.resolve(filename)))) {
            zip.putNextEntry(new ZipEntry("pack.mcmeta"));
            zip.write(new Gson().toJson(metadata).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (var entry : textures.entrySet()) {
                zip.putNextEntry(new ZipEntry("assets/trainmod/textures/" + entry.getKey() + ".png"));
                ImageIO.write(entry.getValue().image(), "png", zip);
                zip.closeEntry();
            }
        }
    }

    private static List<Integer> resourcePackVersion() throws IOException {
        try (var source = TextureAtlas.class.getResourceAsStream("/version.json")) {
            if (source == null) throw new IOException("Missing Minecraft version.json on the asset generator classpath");
            var format = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("pack_version");
            return List.of(format.get("resource_major").getAsInt(), format.get("resource_minor").getAsInt());
        }
    }

    private TextureAtlas() {}
}
