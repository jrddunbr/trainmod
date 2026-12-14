package org.ja4.trainmod;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

final class RailwayTextures {
    enum Palette {
        WORKSHOP("Workshop", "Warm steel, oiled ties, and signal brass",
            0x28292c, 0x555a5e, 0x8f9799, 0xd9dccf, 0x423028, 0x6e4a37, 0xa77853,
            0x6c492c, 0xbe8239, 0xf4d38c, 0x344c54, 0x537785, 0x83a4a7, 0x843e37, 0xa6a094),
        FOUNDRY("Foundry", "Blackened iron, dark oak, and copper",
            0x272223, 0x554b48, 0x8b8078, 0xded1b9, 0x3b2826, 0x634134, 0x996b4e,
            0x6e3a2c, 0xbb6a43, 0xf2bb84, 0x464835, 0x6b7151, 0xa2a77e, 0x914639, 0xa09887),
        MAINLINE("Mainline", "Blue-gray steel, cedar ties, and safety yellow",
            0x232c38, 0x43566a, 0x7795a5, 0xd4e6e7, 0x433228, 0x77513b, 0xb58962,
            0x765027, 0xd5a538, 0xffe7a0, 0x263f62, 0x426d9a, 0x84b7d8, 0x914743, 0xabb5ba);

        final String title;
        final String description;
        final int ink, iron, steel, silver, creosote, wood, grain, bronze, brass, cream, darkEnamel, enamel, lightEnamel, red, concrete;

        Palette(String title, String description, int ink, int iron, int steel, int silver,
                int creosote, int wood, int grain, int bronze, int brass, int cream,
                int darkEnamel, int enamel, int lightEnamel, int red, int concrete) {
            this.title = title;
            this.description = description;
            this.ink = ink;
            this.iron = iron;
            this.steel = steel;
            this.silver = silver;
            this.creosote = creosote;
            this.wood = wood;
            this.grain = grain;
            this.bronze = bronze;
            this.brass = brass;
            this.cream = cream;
            this.darkEnamel = darkEnamel;
            this.enamel = enamel;
            this.lightEnamel = lightEnamel;
            this.red = red;
            this.concrete = concrete;
        }
    }

    record Texture(String label, BufferedImage image) {}

    private final Palette colors;
    private final Map<String, Texture> textures = new LinkedHashMap<>();

    private RailwayTextures(Palette colors) { this.colors = colors; }

    static Map<String, Texture> create(Palette colors) {
        var art = new RailwayTextures(colors);
        for (var kind : TrackGeometry.Kind.KITS) {
            art.add("item/" + kind.id() + "_rail", trackLabel(kind), art.track(kind));
        }
        art.blueprint(HelixBlueprint.UP, "Up CCW", false, false);
        art.blueprint(HelixBlueprint.UP_CLOCKWISE, "Up CW", false, true);
        art.blueprint(HelixBlueprint.DOWN, "Down CW", true, true);
        art.blueprint(HelixBlueprint.DOWN_COUNTERCLOCKWISE, "Down CCW", true, false);
        art.tools();
        art.surfaces();
        return art.textures;
    }

    private void add(String path, String label, BufferedImage image) {
        textures.put(path, new Texture(label, image));
    }

    private static String trackLabel(TrackGeometry.Kind kind) {
        return switch (kind) {
            case STRAIGHT -> "Straight 1";
            case BRIDGE_STRAIGHT -> "Bridge rail";
            case CROSSOVER_90 -> "Diamond 90°";
            case CROSSOVER_45 -> "Diamond 45°";
            case TURNOUT_PARALLEL -> "Parallel";
            case TURNOUT_PARALLEL_LONG -> "Parallel long";
            case TURNOUT_45, TURNOUT_45_COMPACT, TURNOUT_45_MEDIUM, TURNOUT_45_LARGE ->
                "Turnout " + trackMark(kind);
            case CURVE_SMALL, CURVE_MEDIUM, CURVE_LARGE -> "Curve " + trackMark(kind);
            case CURVE_MEDIUM_GRADE, CURVE_LARGE_GRADE -> "Rising " + trackMark(kind);
            case STRAIGHT_3, STRAIGHT_6, STRAIGHT_8, STRAIGHT_12 -> "Straight " + trackMark(kind);
            default -> kind.title.replace(" Turnout", "").replace(" Crossover", "").replace("1:", "");
        };
    }

    private static String trackMark(TrackGeometry.Kind kind) {
        return switch (kind) {
            case STRAIGHT -> "1";
            case STRAIGHT_3 -> "3";
            case STRAIGHT_6, GRADE_6 -> "6";
            case STRAIGHT_8, GRADE_8 -> "8";
            case STRAIGHT_12 -> "12";
            case BRIDGE_STRAIGHT -> "B";
            case CURVE_SMALL, TURNOUT_45, WYE, TURNOUT_PARALLEL, SCISSORS -> "S";
            case CURVE_MEDIUM, CURVE_MEDIUM_GRADE, TURNOUT_45_MEDIUM, WYE_MEDIUM, SCISSORS_MEDIUM -> "M";
            case CURVE_LARGE, CURVE_LARGE_GRADE, TURNOUT_45_LARGE, TURNOUT_PARALLEL_LONG, SCISSORS_LONG -> "L";
            case TURNOUT_45_COMPACT -> "C";
            default -> "";
        };
    }

    private BufferedImage track(TrackGeometry.Kind kind) {
        var image = icon();
        var pen = image.createGraphics();
        var routes = kind.shape(kind.rotation(0), true).routes();
        var points = routes.stream().flatMap(route -> route.points().stream()).toList();
        var xRange = points.stream().mapToDouble(point -> point.x).summaryStatistics();
        var zRange = points.stream().mapToDouble(point -> point.z).summaryStatistics();
        double scaleX = Math.min(6, 9.0 / (xRange.getMax() - xRange.getMin()));
        double scaleY = 10.0 / (zRange.getMax() - zRange.getMin());
        double centerX = (xRange.getMin() + xRange.getMax()) / 2;
        double startX = kind.flexibleStraight() || kind == TrackGeometry.Kind.GRADE_6 || kind == TrackGeometry.Kind.GRADE_8 ? 5 : 7.5;
        double topZ = zRange.getMax();

        for (var route : routes) {
            for (int tie = 0; tie < 5; tie++) {
                double distance = route.length * (0.05 + tie * 0.225);
                var point = route.point(distance);
                var normal = projectedNormal(route.tangent(distance), scaleX, scaleY);
                double x = startX + (point.x - centerX) * scaleX;
                double y = 2 + (topZ - point.z) * scaleY;
                double halfTie = kind == TrackGeometry.Kind.BRIDGE_STRAIGHT ? 3.5 : 2.65;
                int x1 = (int) Math.round(x - normal.x * halfTie);
                int x2 = (int) Math.round(x + normal.x * halfTie);
                int y1 = (int) Math.round(y - normal.z * halfTie);
                int y2 = (int) Math.round(y + normal.z * halfTie);
                line(pen, colors.creosote, x1, y1 + 1, x2, y2 + 1);
                line(pen, colors.grain, x1, y1, x2, y2);
            }
        }
        var rails = new java.util.ArrayList<Path2D>();
        for (var route : routes) {
            var offsets = kind == TrackGeometry.Kind.BRIDGE_STRAIGHT ? new double[]{-2, 0, 2} : new double[]{-1.25, 1.25};
            for (double offset : offsets) {
                var rail = new Path2D.Double();
                // Sample the route by distance so long straight segments and curves receive the same treatment.
                for (int step = 0; step <= 32; step++) {
                    double distance = route.length * step / 32;
                    var point = route.point(distance);
                    var normal = projectedNormal(route.tangent(distance), scaleX, scaleY);
                    double x = startX + (point.x - centerX) * scaleX + normal.x * offset;
                    double y = 2 + (topZ - point.z) * scaleY + normal.z * offset;
                    if (step == 0) rail.moveTo(x, y);
                    else rail.lineTo(x, y);
                }
                rails.add(rail);
            }
        }
        pen.setColor(new Color(colors.ink));
        pen.setStroke(new BasicStroke(2.3f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_ROUND));
        rails.forEach(pen::draw);
        pen.setColor(new Color(colors.silver));
        pen.setStroke(new BasicStroke(1, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_ROUND));
        rails.forEach(pen::draw);
        if (kind.grade()) {
            line(pen, colors.brass, 1, 5, 1, 1);
            dot(pen, colors.brass, 0, 2);
            dot(pen, colors.brass, 2, 2);
        }
        var mark = trackMark(kind);
        if (!mark.isEmpty()) stamp(pen, mark);
        pen.dispose();
        return image;
    }

    private static Vec3 projectedNormal(Vec3 tangent, double scaleX, double scaleY) {
        return new Vec3(tangent.z * scaleY, 0, tangent.x * scaleX).normalize();
    }

    private void stamp(Graphics2D pen, String mark) {
        int start = 15 - mark.length() * 4;
        rect(pen, colors.ink, start - 1, 9, 16 - start, 7);
        rect(pen, colors.bronze, start, 10, 15 - start, 5);
        for (int i = 0; i < mark.length(); i++) {
            String glyph = switch (mark.charAt(i)) {
                case '1' -> ".#..##..#..#.###";
                case '2' -> "###..#####..###";
                case '3' -> "###..####..####";
                case '6' -> "####..####.####";
                case '8' -> "####.#####.####";
                case 'B' -> "##.#.###.#.###.";
                case 'C' -> "####..#..#..###";
                case 'L' -> "#..#..#..#..###";
                case 'M' -> "#.#####.#.#.#.#";
                case 'S' -> "####..###..####";
                default -> throw new IllegalArgumentException(mark);
            };
            for (int pixel = 0; pixel < glyph.length(); pixel++) {
                if (glyph.charAt(pixel) == '#') dot(pen, colors.cream, start + 4 * i + pixel % 3, 10 + pixel / 3);
            }
        }
    }

    private void blueprint(String id, String label, boolean down, boolean clockwise) {
        var image = icon();
        var pen = image.createGraphics();
        rect(pen, colors.ink, 1, 2, 14, 12);
        rect(pen, colors.darkEnamel, 2, 3, 12, 10);
        rect(pen, colors.enamel, 3, 3, 10, 9);
        line(pen, colors.lightEnamel, 3, 3, 12, 3);
        line(pen, colors.lightEnamel, 3, 4, 3, 10);
        pen.setColor(new Color(colors.silver));
        pen.drawOval(4, 6, 6, 4);
        int arrow = clockwise ? 9 : 5;
        dot(pen, colors.brass, arrow, 5);
        dot(pen, colors.brass, arrow + (clockwise ? -1 : 1), 5);
        dot(pen, colors.brass, arrow, 6);
        int tip = down ? 10 : 5;
        line(pen, colors.cream, 12, 15 - tip, 12, tip);
        dot(pen, colors.cream, 11, tip + (down ? -1 : 1));
        dot(pen, colors.cream, 13, tip + (down ? -1 : 1));
        pen.dispose();
        add("item/" + id, label, image);
    }

    private void tools() {
        int pavement = colors.concrete;
        sprite("crossing_ramp", "Crossing ramp", Map.of('o', colors.ink, 'p', pavement, 'h', shade(pavement, 45),
            'm', shade(pavement, 17), 's', shade(pavement, -60), 'v', shade(pavement, -32), 'a', colors.bronze),
            "................", "................", ".......o........", ".....ooho.......",
            "...oohhppo......", "..ohhppmppo.....", ".ohppaaapppo....", ".ospmaapppmpo...",
            ".ossmapappmppo..", ".osssmmpappppo..", ".osvssmppampo...", ".oosvssmppoo....",
            "...oooosmoo.....", ".......oo.......");
        var metal = Map.of('d', colors.ink, 's', colors.steel, 'h', colors.silver, 'a', colors.brass);
        sprite("tape_measure", "Tape measure", Map.of('d', colors.ink, 'y', colors.brass, 'h', colors.cream,
            's', colors.silver, 't', colors.iron),
            "................", "................", "..ddddddd.......", ".dyyyyyyyd......",
            ".dyhhyyyyd......", ".dyhddddyd......", ".dyhdssddd......", ".dyyddddyd......",
            ".dyyyyyyyddddddd", ".dyyyyyyydststsd", "..ddddddddhhhhhd", ".........ddddddd");
        sprite("battery_pack", "Battery pack", Map.of('o', colors.ink, 'h', colors.cream, 's', colors.enamel,
            'a', colors.lightEnamel, 'b', colors.darkEnamel),
            "................", "................", ".....hh..hh.....", ".....ss..ss.....",
            "...oooooooooo...", "..oahhhhhhhbbo..", "..oassssassbbo..", "..oasssaassbbo..",
            "..oassahassbbo..", "..oasshhasabbo..", "..oasahassabbo..", "..oassassssbbo..",
            "..oabbbbbbbbbo..", "...oooooooooo...");
        sprite("track_builder", "Track builder", metal,
            "................", "..........dd....", ".........dssdd..", "........dshsd...",
            ".......dshsd....", "......dshsd.....", ".....dshsd......", "....dshsd.......",
            "...dashd........", "..dahas.........", ".dahad..........", ".dadd...........",
            "..dd............");
        sprite("coupler", "Coupler tool", metal,
            "................", "................", "..........ddd...", ".........dsshd..",
            ".........sh..d..", ".........sh..d..", "........dsshd...", "......dsshd.....",
            ".....dshd.......", "...dashd........", "..dahd..........", "..dad...........",
            "...d............");
        sprite("rail", "Extruded rail", metal,
            "................", "............hh..", "..........hhhs..", ".........hhssd..",
            "........hsssd...", ".......hsssd....", "......hsssd.....", ".....hsssd......",
            "....hsssd.......", "...hsssd........", "..hsssd.........", ".hsssd..........",
            ".sssd...........", ".ddsd...........", "..dd............");
        sprite("track_scrap", "Track scrap", metal,
            "................", "................", "..ss............", "..dhd..hh.......",
            "...ds.shsd......", "..ddshsssd......", "..hdshsdd..h....", "...dssdd..hsd...",
            "...sddd..hsd....", "....dd..hsdd....", "......dhsdd.....", "....shsdd.......",
            "...dssdd........", "....ddd.........");
        sprite("ballast_bag", "Ballast bag", Map.of('o', colors.creosote, 'h', colors.cream, 't', colors.bronze,
            'a', colors.brass, 's', colors.grain, 'b', colors.iron, 'r', colors.silver),
            "................", "................", ".....ossso......", "......oho.......",
            "......oto.......", ".....othto......", "....ohhtsso.....", "...oahhtsaso....",
            "...oahasssso....", "...oaaobboso....", "...oatbrbsso....", "...osatbssso....",
            "....ossssso.....", ".....ooooo......");
        var ties = icon();
        var pen = ties.createGraphics();
        for (int i = 0; i < 4; i++) {
            int x = 2 + i, y = 10 - 2 * i;
            rect(pen, colors.creosote, x, y, 10, 4);
            rect(pen, colors.wood, x + 1, y + 1, 9, 2);
            line(pen, colors.grain, x + 1, y, x + 8, y);
        }
        line(pen, colors.bronze, 5, 13, 8, 4);
        line(pen, colors.cream, 6, 12, 9, 4);
        line(pen, colors.cream, 10, 12, 13, 4);
        pen.dispose();
        add("item/tie_bundle", "Tie bundle", ties);
        ticket("passenger_ticket", "Passenger ticket", colors.red, colors.cream);
        ticket("golden_ticket", "Golden ticket", colors.bronze, colors.brass);
        book("timetable", "Timetable", colors.enamel, colors.lightEnamel, false);
        book("freight_schedule", "Freight schedule", colors.wood, colors.grain, false);
        book("roster", "Railroad roster", colors.red, shade(colors.red, 34), true);
        for (int frame = 0; frame < 64; frame++) {
            add(String.format(java.util.Locale.ROOT, "item/railroad_watch_%02d", frame),
                frame == 0 ? "Railroad watch" : "", watch(frame));
        }
    }

    private void sprite(String id, String label, Map<Character, Integer> shades, String... rows) {
        var image = icon();
        for (int y = 0; y < rows.length; y++) {
            if (rows[y].length() != 16) throw new IllegalArgumentException(id + " row " + y);
            for (int x = 0; x < 16; x++) {
                char pixel = rows[y].charAt(x);
                if (pixel != '.') image.setRGB(x, y, 0xff000000 | shades.get(pixel));
            }
        }
        add("item/" + id, label, image);
    }

    private void ticket(String id, String label, int border, int paper) {
        var image = icon();
        var pen = image.createGraphics();
        rect(pen, colors.ink, 1, 4, 14, 8);
        rect(pen, border, 2, 5, 12, 6);
        rect(pen, paper, 3, 5, 10, 5);
        rect(pen, colors.cream, 3, 5, 10, 1);
        rect(pen, border, 5, 6, 1, 4);
        line(pen, colors.ink, 7, 7, 11, 7);
        line(pen, colors.ink, 7, 9, 9, 9);
        pen.dispose();
        image.setRGB(1, 7, 0);
        image.setRGB(14, 7, 0);
        add("item/" + id, label, image);
    }

    private void book(String id, String label, int cover, int spine, boolean clasp) {
        var image = icon();
        var pen = image.createGraphics();
        rect(pen, colors.ink, 2, 1, 12, 14);
        rect(pen, cover, 3, 2, 10, 11);
        rect(pen, spine, 3, 2, 2, 11);
        line(pen, colors.cream, 4, 13, 12, 13);
        rect(pen, colors.cream, 6, 4, 5, 5);
        line(pen, colors.bronze, 7, 6, 9, 6);
        line(pen, colors.bronze, 7, 8, 8, 8);
        if (clasp) rect(pen, colors.brass, 11, 8, 3, 2);
        pen.dispose();
        add("item/" + id, label, image);
    }

    private BufferedImage watch(int frame) {
        var image = icon();
        var pen = image.createGraphics();
        rect(pen, colors.ink, 6, 0, 4, 3);
        rect(pen, colors.brass, 7, 1, 2, 1);
        for (int y = 2; y < 16; y++) {
            for (int x = 1; x < 15; x++) {
                double d = Math.hypot(x - 7.5, y - 8.5);
                if (d > 6.8) continue;
                int color = d > 6.0 ? colors.ink : d > 4.9 ? (x + y < 15 ? colors.cream : colors.brass) : colors.darkEnamel;
                image.setRGB(x, y, 0xff000000 | color);
            }
        }
        line(pen, colors.enamel, 4, 10, 11, 10);
        double angle = frame * Math.TAU / 64;
        int x = 8 + (int) Math.round(3.5 * Math.sin(angle));
        int y = 9 - (int) Math.round(3.5 * Math.cos(angle));
        pen.setColor(new Color(colors.cream));
        pen.fill(new Polygon(new int[]{x, x - 1, x, x + 1}, new int[]{y - 2, y, y + 2, y}, 4));
        dot(pen, colors.silver, 8 - (x - 8), 9 - (y - 9));
        pen.dispose();
        return image;
    }

    private void surfaces() {
        tile("creosote", "Creosote ties", 16, colors.wood, (x, y) ->
            (y % 4 == 0 ? -15 : y % 4 == 1 ? 9 : 0) + (grain(x / 4, y) - 3) * 3);
        tile("steel_head", "Rail head", 16, colors.steel, (x, y) ->
            (x % 8 == 2 ? 30 : x % 8 == 3 ? 17 : x % 8 == 7 ? -9 : 0) + grain(x, y / 5) - 3);
        tile("steel_web", "Rail web", 16, colors.iron, (x, y) ->
            (x % 8 == 0 ? -13 : x % 8 == 6 ? 9 : 0) + (grain(x, y / 4) - 3) * 2);
        tile("nether_ballast", "Nether ballast", 16, colors.red, (x, y) -> {
            int stagger = x + (y / 3 % 2) * 2;
            return (grain(stagger / 4, y / 3) - 3) * 7 + (y % 3 == 0 ? 12 : stagger % 4 == 3 ? -13 : 0);
        });
        tile("cast_iron", "Cast iron", 16, colors.iron, (x, y) -> (grain(x / 2, y / 2) - 3) * 3 + grain(x, y) - 3);
        tile("catenary_insulator", "Porcelain", 16, shade(colors.cream, -20), (x, y) ->
            (y % 4 == 0 ? -11 : y % 4 == 1 ? 14 : 0) + grain(x, y) - 3);
        tile("signal_cabin_panel", "Corrugated steel", 16, colors.steel, (x, y) ->
            (x % 4 == 0 ? 19 : x % 4 == 3 ? -21 : 0) + grain(x, y / 4) - 3);
        tile("ctc_enamel", "CTC enamel", 16, colors.enamel, (x, y) -> (grain(x / 3, y / 3) - 3) * 2);
        tile("ctc_trim", "CTC trim", 16, colors.darkEnamel, (x, y) ->
            (y % 8 == 0 ? -11 : y % 8 == 1 ? 10 : 0) + grain(x, y) - 3);
        tile("station_cream", "Booth cream", 16, shade(colors.cream, -8), (x, y) ->
            (y % 8 == 0 ? -20 : y % 8 == 1 ? 10 : 0) + grain(x / 4, y) - 3);
        tile("station_maroon", "Booth maroon", 16, colors.red, (x, y) ->
            (y % 8 == 0 ? -17 : y % 8 == 1 ? 11 : 0) + grain(x / 4, y) - 3);
        tile("station_iron", "Station iron", 16, colors.darkEnamel, (x, y) -> (grain(x / 2, y / 2) - 3) * 3);
        tile("station_orange", "Platform stripe", 16, shade(colors.brass, 8), (x, y) ->
            (y % 8 == 0 ? -16 : y % 8 == 1 ? 12 : 0) + grain(x, y) - 3);
        tile("cargo_safety_yellow", "Gantry paint", 16, colors.brass, (x, y) ->
            (x % 8 == 0 ? -14 : x % 8 == 1 ? 13 : 0) + grain(x, y / 3) - 3);
        tile("station_cut_stone", "Cut stone", 32, colors.concrete, (x, y) ->
            (y % 16 == 0 || (x + y / 16 * 8) % 16 == 0 ? -15 : y % 16 == 1 ? 10 : 0)
                + (grain(x / 4, y / 4) - 3) * 3 + grain(x, y) - 3);
        tile("station_stained_wood", "Stained wood", 32, colors.wood, (x, y) ->
            (y % 8 == 0 || (x + y / 8 * 7) % 32 == 0 ? -23 : y % 8 == 1 ? 13 : 0)
                + (grain(x / 5, y) - 3) * 3 + (y / 8 % 2) * 6);
    }

    private void tile(String id, String label, int size, int base, Grain pattern) {
        add("block/" + id, label, tile(size, base, pattern));
    }

    private static BufferedImage tile(int size, int base, Grain pattern) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) image.setRGB(x, y, 0xff000000 | shade(base, pattern.at(x, y)));
        }
        return image;
    }

    private interface Grain { int at(int x, int y); }

    private static int grain(int x, int y) {
        return Math.floorMod(x * 59 ^ y * 23 ^ (x + y) * 13, 7);
    }

    private static int shade(int rgb, int delta) {
        int r = Math.clamp((rgb >> 16) + delta, 0, 255);
        int g = Math.clamp(((rgb >> 8) & 255) + delta, 0, 255);
        int b = Math.clamp((rgb & 255) + delta, 0, 255);
        return r << 16 | g << 8 | b;
    }

    private static BufferedImage icon() { return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB); }

    private static void rect(Graphics2D pen, int color, int x, int y, int width, int height) {
        pen.setColor(new Color(color));
        pen.fillRect(x, y, width, height);
    }

    private static void dot(Graphics2D pen, int color, int x, int y) { rect(pen, color, x, y, 1, 1); }

    private static void line(Graphics2D pen, int color, int x1, int y1, int x2, int y2) {
        pen.setColor(new Color(color));
        pen.drawLine(x1, y1, x2, y2);
    }
}
