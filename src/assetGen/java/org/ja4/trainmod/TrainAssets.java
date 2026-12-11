package org.ja4.trainmod;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

public final class TrainAssets {
    private static final Gson JSON = new Gson();
    private static final String STATION_CONCRETE = "trainmod:" + StationGeometry.CONCRETE_TEXTURE;
    private static final List<String> FACES = List.of("north", "south", "west", "east", "up", "down");
    private final Path root;
    private final Set<Integer> paint = new HashSet<>();

    private TrainAssets(Path root) { this.root = root; }

    public static void main(String[] args) throws IOException {
        TrainAssets assets = new TrainAssets(Path.of(args[0]));
        assets.rails();
        assets.railwayBlocks();
        assets.roadCrossings();
        assets.infrastructure();
        assets.vehicles();
        assets.station();
        assets.steamSupply();
        assets.trafficEquipment();
        assets.tracksideBoards();
        assets.festive();
        assets.tools();
        assets.rosterItems();
        assets.recipes();
    }

    private void rails() throws IOException {
        texture("block/creosote", 0x604435, 16);
        texture("block/steel_head", 0xa4a6a5, 16);
        texture("block/steel_web", 0x524948, 16);
        write("assets/trainmod/blockstates/cargo_station_rail.json", Map.of("variants",
            Map.of("", Map.of("type", "trainmod:procedural_track"))));
        for (TrackGeometry.Kind kind : TrackGeometry.Kind.values()) {
            String id = kind.id() + "_rail";
            write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants",
                Map.of("", Map.of("type", "trainmod:procedural_track"))));
            if (kind.hasKit()) trackItem(kind, id);
            trackLoot(id, switch (kind) {
                case DIAGONAL -> "straight_rail";
                case UNBALLASTED_STRAIGHT -> "straight_rail";
                default -> id;
            });
        }
    }

    private void obj(String name, ObjMesh mesh, Map<String, String> textures, boolean inventory) throws IOException {
        String path = "models/block/" + name;
        writeText("assets/trainmod/" + path + ".obj", mesh.contents());
        var settings = new HashMap<String, Object>(Map.of("loader", "neoforge:obj",
            "model", "trainmod:" + path + ".obj", "textures", textures,
            "ambientocclusion", false, "automatic_culling", false, "flip_v", true, "emissive_ambient", false,
            "shade_quads", mesh.shadeQuads()));
        if (inventory) {
            settings.put("parent", "minecraft:block/block");
            settings.put("display", Map.of("gui", Map.of("rotation", vector(27, 150, 0),
                "translation", vector(0, -2.5, 0), "scale", vector(0.47, 0.47, 0.47))));
        }
        write("assets/trainmod/" + path + ".json", settings);
    }

    private void trackItem(TrackGeometry.Kind kind, String id) throws IOException {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        var routes = kind.shape(kind.rotation(0), true).routes();
        double maxX = routes.stream().flatMap(path -> path.points().stream()).mapToDouble(point -> Math.abs(point.x)).max().orElse(1);
        double scale = Math.min(3.0, 6.0 / Math.max(1, maxX));
        double far = routes.stream().flatMap(path -> path.points().stream()).mapToDouble(point -> point.z).max().orElse(1);
        double near = routes.stream().flatMap(path -> path.points().stream()).mapToDouble(point -> point.z).min().orElse(0);
        for (int layer = 1; layer < 3; layer++) {
            graphics.setColor(new java.awt.Color(new int[]{0x777168, 0x664938, 0xbfc0b8}[layer]));
            graphics.setStroke(new java.awt.BasicStroke(layer == 0 ? 5 : layer == 1 ? 4 : 1));
            for (TrackGeometry.Path path : routes) {
                for (int rail = layer == 2 ? -1 : 0; rail <= (layer == 2 ? 1 : 0); rail += layer == 2 ? 2 : 1) {
                    java.awt.geom.Path2D line = new java.awt.geom.Path2D.Double();
                    for (int i = 0; i < path.points().size(); i++) {
                        var p = path.points().get(i);
                        double x = 7.5 + p.x * scale + rail * 1.35;
                        double y = 13 - 10.5 * (p.z - near) / (far - near);
                        if (i == 0) line.moveTo(x, y);
                        else line.lineTo(x, y);
                    }
                    graphics.draw(line);
                }
            }
        }
        graphics.dispose();
        generatedItem(id, image);
    }

    private void trackLoot(String id, String item) throws IOException {
        write("data/trainmod/loot_table/blocks/" + id + ".json", Map.of("type", "minecraft:block", "pools",
            List.of(Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion"),
                Map.of("condition", "minecraft:block_state_property", "block", "trainmod:" + id, "properties", Map.of("segment", "0")),
                Map.of("condition", "minecraft:inverted", "term", Map.of("condition", "minecraft:block_state_property",
                    "block", "trainmod:" + id, "properties", Map.of("condition", "broken")))),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:" + item))))));
    }

    private void roadCrossings() throws IOException {
        String flat = "crossing_flat", ramp = "crossing_ramp", gate = "crossing_gate";
        var concrete = Map.of("concrete", STATION_CONCRETE, "particle", STATION_CONCRETE);
        model(flat, concrete, List.of(cube(0, 0, 0, 16, CrossingDeck.HEIGHT, 16, "concrete")));
        write("assets/trainmod/blockstates/" + flat + ".json", Map.of("variants", Map.of("", ref(flat))));
        item(flat, "block/" + flat);

        var wedge = new ObjMesh(BlockPos.ZERO, true, ramp);
        CrossingDeck.rampFaces((a, b, c, d) -> wedge.face("concrete", a, b, c, d));
        writeText("assets/trainmod/models/block/" + ramp + ".mtl", "newmtl concrete\nKd 1 1 1\nmap_Kd #concrete\n");
        obj(ramp, wedge, concrete, false);
        write("assets/trainmod/blockstates/" + ramp + ".json", Map.of("variants", stationFacing(ramp, "")));
        item(ramp, "block/" + ramp);

        model(gate, Map.of("metal", "trainmod:block/cast_iron", "particle", "trainmod:block/cast_iron"),
            List.of(cube(5, 0, 5, 11, 2, 11, "metal")));
        write("assets/trainmod/blockstates/" + gate + ".json", Map.of("variants", Map.of("", ref(gate))));
        generatedItem(gate, toolPixels(List.of(
            "..........rw....", "...w...w..ww....", "....w.w...rw....", ".....w....ww....",
            "....w.w...rw....", "...w.g.w..ww....", ".....g....rw....", "..k..g..k.ww....",
            ".krkkgkkrkrw....", "..k..g..k.ww....", ".....g...krw....", ".....ggkkk......",
            ".....g..........", ".....g..........", "....ggg.........", "...kkkkk........"),
            Map.of('w', 0xfff5f3e9, 'r', 0xffca3032, 'k', 0xff25282d, 'g', 0xff9aa3ab)));
        for (String id : List.of(flat, ramp, gate)) loot(id, "trainmod:" + id);
        recipe(flat, 6, List.of("CCC"), Map.of("C", "gray_concrete"));
        recipe(ramp, 4, List.of("C ", "CC"), Map.of("C", "gray_concrete"));
        recipe(gate, 1, List.of("WRW", "IBI", " I "), Map.of("W", "white_concrete", "R", "redstone",
            "I", "iron_ingot", "B", "bell"));
    }

    private void railwayBlocks() throws IOException {
        model("ballast_surface", Map.of("particle", "minecraft:block/gravel"), List.of());
        write("assets/trainmod/blockstates/ballast.json", Map.of("variants", Map.of("", Map.of(
            "type", "trainmod:adjacent_ballast", "foundation", true, "separate", ref("ballast_surface")))));
        model("ballast_item", Map.of("rock", "minecraft:block/gravel", "particle", "minecraft:block/gravel"),
            List.of(ballastItemBox(0, 0, 16, 5), ballastItemBox(2, 5, 14, 10), ballastItemBox(4, 10, 12, 15)));
        item("ballast", "block/ballast_item");
        loot("ballast", "trainmod:ballast");
        texture("block/nether_ballast", 0x773f3d, 16);
        model("nether_ballast_item", Map.of("rock", "trainmod:block/nether_ballast", "particle", "trainmod:block/nether_ballast"),
            List.of(ballastItemBox(0, 0, 16, 5), ballastItemBox(2, 5, 14, 10), ballastItemBox(4, 10, 12, 15)));
        item("nether_ballast", "block/nether_ballast_item");
        generatedItem("ballast_bag", toolPixels(List.of(
            "................", "................", ".....ossso......", "......oho.......",
            "......oto.......", ".....othto......", "....ohhtsso.....", "...oahhtsaso....",
            "...oahasssso....", "...oaaobboso....", "...oatbrbsso....", "...osatbssso....",
            "....ossssso.....", ".....ooooo......", "................", "................"),
            Map.of('o', 0xff463728, 'h', 0xffd8ba89, 't', 0xffae8a5d, 'a', 0xffbd9d70,
                's', 0xff866445, 'b', 0xff575454, 'r', 0xffa3a09a)));

        texture("block/cast_iron", 0x343840, 16);
        texture("block/white_enamel", 0xe3dcc5, 16);
        texture("block/red_enamel", 0xbe2f2b, 16);
        model("signal_retired", Map.of("metal", "trainmod:block/cast_iron", "glass", "trainmod:block/red_enamel",
            "particle", "trainmod:block/cast_iron"), List.of(cube(3, 0, 3, 13, 2, 13, "metal"),
                cube(7, 2, 7, 9, 13, 9, "metal"), cube(4.5, 9, 5.5, 11.5, 16, 10.5, "metal"),
                cube(6, 10.5, 5.1, 10, 14.5, 5.5, "glass"), cube(6, 10.5, 10.5, 10, 14.5, 10.9, "glass")));
        Map<String, Object> signalStates = new HashMap<>();
        List<String> facing = List.of("north", "east", "south", "west");
        for (int i = 0; i < 4; i++) {
            signalStates.put("facing=" + facing.get(i), Map.of("model", "trainmod:block/signal_retired", "y", i * 90));
        }
        write("assets/trainmod/blockstates/signal.json", Map.of("variants", signalStates));
        switchStands();
        bufferStops();
        railExtruder();
        turntable();
        intermodal();
        railPower();
        cargoStations();
        item("switch_stand", "block/switch_stand_straight");
        item("signal", "block/signal_retired");
        loot("switch_stand", "trainmod:switch_stand");
        loot("signal", "trainmod:signal");
    }

    private static Map<String, Object> ballastItemBox(double left, double bottom, double right, double top) {
        var box = cube(left, bottom, 0, right, top, 16, "rock");
        var faces = new HashMap<String, Object>();
        FACES.forEach(side -> faces.put(side, cubeUv("#rock", 16, 16)));
        box.put("faces", faces);
        return box;
    }

    private void railExtruder() throws IOException {
        solidModel("rail_extruder", Map.of("frame", "trainmod:block/cast_iron", "casing", "minecraft:block/iron_block",
                "roller", "minecraft:block/copper_block", "rail", "trainmod:block/steel_head", "particle", "trainmod:block/cast_iron"),
            List.of(cube(0, 0, 0, 16, 12, 16, "frame"), cube(1, 4, 0, 15, 10, 1, "casing"),
                cube(0, 12, 0, 3, 16, 16, "casing"), cube(13, 12, 0, 16, 16, 16, "casing"),
                cube(3, 12, 3, 13, 15, 6, "roller"), cube(3, 12, 10, 13, 15, 13, "roller"),
                cube(6, 6, 0, 10, 8, 0.5, "rail")));
        write("assets/trainmod/blockstates/rail_extruder.json", Map.of("variants", Map.of("", ref("rail_extruder"))));
        item("rail_extruder", "block/rail_extruder");
        loot("rail_extruder", "trainmod:rail_extruder");
        write("data/minecraft/tags/block/mineable/pickaxe.json", Map.of("values", List.of("trainmod:rail_extruder",
            "trainmod:fuel_generator", "trainmod:transformer_bank", "trainmod:transmission_extension", "trainmod:bore_bulkhead",
            "trainmod:station_platform", "trainmod:station_platform_edge", "trainmod:stone_station_platform",
            "trainmod:stone_station_platform_edge", "trainmod:station_lamp", "trainmod:turntable", "trainmod:decapost",
            "trainmod:crossing_ramp", "trainmod:crossing_flat", "trainmod:crossing_gate")));
    }

    private void turntable() throws IOException {
        var textures = Map.of("floor", "minecraft:block/stone_bricks", "steel", "trainmod:block/cast_iron",
            "wood", "minecraft:block/dark_oak_planks", "gravel", "minecraft:block/gravel", "particle", "minecraft:block/stone_bricks");
        Map<String, Object> states = new LinkedHashMap<>();
        for (int part : Turntable.PART.getPossibleValues()) {
            var floor = new ArrayList<Map<String, Object>>();
            floor.add(cube(0, 0, 0, 16, 3, 16, "floor"));
            addTurntableGravel(part, floor);
            // Vanilla's implicit UVs project from block coordinates so every cut shares the same tile.
            write("assets/trainmod/models/block/turntable_floor_" + part + ".json",
                Map.of("parent", "minecraft:block/block", "ambientocclusion", false, "textures", textures, "elements", floor));
            states.put("part=" + part, ref("turntable_floor_" + part));
        }
        model("turntable_kit", textures, List.of(cube(1, 0, 1, 15, 2, 15, "floor"),
            cube(0, 2, 4, 1.5, 5, 12, "floor"), cube(14.5, 2, 4, 16, 5, 12, "floor"),
            cube(4, 2, 0, 12, 5, 1.5, "floor"), cube(4, 2, 14.5, 12, 5, 16, "floor"),
            cube(5.5, 3, 0, 10.5, 5.5, 16, "wood"), cube(6, 5.5, 0, 7, 6, 16, "steel"),
            cube(9, 5.5, 0, 10, 6, 16, "steel")));
        write("assets/trainmod/blockstates/turntable.json", Map.of("variants", states));
        item("turntable", "block/turntable_kit");
    }

    private static void addTurntableGravel(int part, List<Map<String, Object>> floor) {
        int grid = Turntable.RIM_GRID;
        var remaining = new boolean[grid][grid];
        for (int z = 0; z < grid; z++) {
            for (int x = 0; x < grid; x++) remaining[z][x] = Turntable.gravel(part, x, z);
        }
        for (int z = 0; z < grid; z++) {
            for (int x = 0; x < grid; x++) {
                if (!remaining[z][x]) continue;
                int endX = x + 1;
                while (endX < grid && remaining[z][endX]) endX++;
                int endZ = z + 1;
                while (endZ < grid && gravelSpan(remaining[endZ], x, endX)) endZ++;
                for (int row = z; row < endZ; row++) java.util.Arrays.fill(remaining[row], x, endX, false);
                double step = 16.0 / grid;
                floor.add(cube(x * step, 3, z * step, endX * step, 16, endZ * step, "gravel"));
            }
        }
    }

    private static boolean gravelSpan(boolean[] row, int start, int end) {
        for (int x = start; x < end; x++) if (!row[x]) return false;
        return true;
    }

    private void intermodal() throws IOException {
        var directions = List.of("north", "east", "south", "west");
        for (int length : new int[]{2, 4}) {
            String id = length == 2 ? "container_20" : "container_40";
            Map<String, Object> variants = new LinkedHashMap<>();
            for (int part = 0; part <= 3; part++) {
                var boxes = new ArrayList<Map<String, Object>>();
                Map<String, String> textures = new LinkedHashMap<>();
                for (var face : VehicleModels.visibleFaces(ContainerGeometry.cubes(length, Math.min(part, length - 1)))) {
                    var box = face.bounds();
                    String key = Integer.toHexString(face.tint());
                    if (paint.add(face.tint())) texture("block/paint/" + key, face.tint(), 16);
                    textures.put(key, "trainmod:block/paint/" + key);
                    boxes.add(Map.of("from", List.of(box.x(), box.y(), box.z()),
                        "to", List.of(box.x() + box.width(), box.y() + box.height(), box.z() + box.length()),
                        "faces", Map.of(face.direction().getName(), Map.of("texture", "#" + key))));
                }
                textures.put("particle", textures.values().iterator().next());
                model(id + "_" + part, textures, boxes);
                for (int dir = 0; dir < directions.size(); dir++) {
                    variants.put("facing=" + directions.get(dir) + ",part=" + part,
                        Map.of("model", "trainmod:block/" + id + "_" + part, "y", (dir * 90 + 180) % 360));
                }
            }
            write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants", variants));
            item(id, "block/" + id + "_0");
        }

        var materials = Map.of("steel", "trainmod:block/cast_iron", "yellow", "minecraft:block/yellow_concrete",
            "red", "trainmod:block/red_enamel", "particle", "trainmod:block/cast_iron");
        var post = List.of(cube(3, 0, 3, 13, 2, 13, "steel"), cube(4, 2, 4, 12, 15, 12, "yellow"),
            cube(3, 15, 3, 13, 16, 13, "steel"));
        var beam = List.of(cube(0, 0, 4, 16, 2, 12, "steel"), cube(0, 2, 6, 16, 9, 10, "yellow"),
            cube(0, 9, 4, 16, 12, 12, "steel"));
        var joint = new ArrayList<>(post);
        joint.addAll(beam);
        model("container_crane_post", materials, post);
        model("container_crane_beam", materials, beam);
        solidModel("container_crane_joint", materials, joint);
        Map<String, Object> craneStates = new LinkedHashMap<>();
        for (int part = 0; part < ContainerCrane.PARTS.size(); part++) {
            var geometry = ContainerCrane.PARTS.get(part);
            String model = geometry.beam() ? geometry.end() ? "joint" : "beam" : "post";
            for (int dir = 0; dir < directions.size(); dir++) {
                craneStates.put("facing=" + directions.get(dir) + ",part=" + part,
                    Map.of("model", "trainmod:block/container_crane_" + model, "y", dir * 90));
            }
        }
        write("assets/trainmod/blockstates/container_crane.json", Map.of("variants", craneStates));
        item("container_crane", "block/container_crane_joint");
        model("crane_control", materials, List.of(cube(4, 0, 5, 12, 2, 11, "steel"),
            cube(5, 2, 6, 11, 13, 10, "yellow"), cube(7, 12, 7, 9, 15, 9, "steel"),
            cube(6, 8, 4.9, 8, 10, 6, "red"), cube(9, 8, 4.9, 10, 10, 6, "steel")));
        item("crane_control", "block/crane_control");
        model("defect_detector", materials, List.of(cube(2, 0, 2, 14, 2, 14, "steel"),
            cube(3, 2, 3, 13, 9, 13, "yellow"), cube(2, 9, 2, 14, 10, 14, "steel"),
            cube(5, 4, 2.7, 7, 6, 3.1, "red"), cube(8, 4, 2.7, 11, 6, 3.1, "steel")));
        write("assets/trainmod/blockstates/defect_detector.json", Map.of("variants", Map.of("", ref("defect_detector"))));
        item("defect_detector", "block/defect_detector");
        loot("defect_detector", "trainmod:defect_detector");
    }

    private void cargoStations() throws IOException {
        helixIcon(HelixBlueprint.UP, false, false);
        helixIcon(HelixBlueprint.DOWN, true, true);
        helixIcon(HelixBlueprint.UP_CLOCKWISE, false, true);
        helixIcon(HelixBlueprint.DOWN_COUNTERCLOCKWISE, true, false);
        texture("block/cargo_safety_yellow", 0xc9912e, 16);
        var metal = Map.of("frame", "trainmod:block/cast_iron", "steel", "minecraft:block/iron_block",
            "trim", "trainmod:block/cargo_safety_yellow", "hose", "minecraft:block/weathered_copper",
            "vent", "minecraft:block/blast_furnace_front", "particle", "trainmod:block/cast_iron");
        solidModel("cargo_support", metal, List.of(cube(0, 0, 0, 16, 16, 16, "frame"),
            cube(0, 12, 0, 16, 16, 16, "steel")));
        model("cargo_column", metal, List.of(cube(2, 0, 2, 14, 2, 14, "frame"),
            cube(4, 2, 4, 12, 14, 12, "trim"), cube(2, 14, 2, 14, 16, 14, "frame")));
        solidModel("cargo_rotary_roller", metal, List.of(cube(1, 0, 1, 15, 5, 15, "frame"),
            cube(2, 5, 3, 14, 11, 13, "trim"), cube(3, 10, 5, 13, 14, 11, "steel"),
            cube(5, 11, 2, 11, 13, 14, "frame")));
        model("cargo_hidden_frame", metal, List.of());
        cargoGantry();
        String[] facings = {"north", "east", "south", "west"};
        for (var kind : CargoStation.Kind.values()) {
            var body = new ArrayList<Map<String, Object>>();
            body.add(cube(0, 0, 0, 16, 4, 16, "frame"));
            body.add(cube(1, 4, 1, 15, 14, 15, "steel"));
            body.add(cube(1, 11, 0.8, 15, 13.5, 15.2, "trim"));
            body.add(cube(4, 5, 0.5, 12, 11, 1, "vent"));
            if (kind == CargoStation.Kind.ROTARY_UNLOADER) {
                for (int side : new int[]{0, 13}) {
                    body.add(cube(side, 14, 0, side + 3, 22, 16, "trim"));
                    body.add(cube(0, 14, side, 16, 22, side + 3, "trim"));
                }
                body.add(cube(4, 14, 4, 12, 16, 12, "frame"));
            } else if (kind == CargoStation.Kind.GONDOLA_LOADER) {
                body.add(cube(4, -4, 4, 12, 4, 12, "trim"));
                body.add(cube(6, -8, 6, 10, -4, 10, "frame"));
            }
            if (kind.dock()) {
                var finish = kind == CargoStation.Kind.WOOD_LOADING_DOCK
                    ? "trainmod:block/station_stained_wood" : "trainmod:block/station_cut_stone";
                cubeAll(kind.id(), finish);
                model(kind.id() + "_mounted", Map.of("face", finish, "particle", finish),
                    List.of(cube(0, StationGeometry.SLAB_HEIGHT - 16, 0, 16, 0, 16, "face"),
                        cube(0, 0, 0, 16, 16, 16, "face")));
            } else if (kind.fluid) {
                cubeAll(kind.id(), kind.loading ? "minecraft:block/exposed_copper" : "minecraft:block/weathered_copper");
            } else if (kind == CargoStation.Kind.ROTARY_UNLOADER) {
                solidModel(kind.id(), metal, body);
            } else {
                model(kind.id(), metal, body);
            }
            if (kind.side()) cargoCrate(kind.id() + "_crate", kind.loading ? 0x3a6172 : 0x884236);
            if (kind.fluid) cargoFluidTank(kind.id() + "_tank", kind.loading ? "exposed_copper" : "weathered_copper");
            var states = new HashMap<String, Object>();
            for (boolean modern : new boolean[]{false, true}) {
                for (boolean transfer : new boolean[]{false, true}) {
                    for (int part : CargoStation.PART.getPossibleValues()) {
                        String model = cargoModel(kind, modern, transfer, part);
                        for (int i = 0; i < facings.length; i++) {
                            states.put("facing=" + facings[i] + ",modern=" + modern + ",part=" + part + ",transfer=" + transfer,
                                directionRef(model, i * 90));
                        }
                    }
                }
            }
            write("assets/trainmod/blockstates/" + kind.id() + ".json", Map.of("variants", states));
            String itemModel = kind == CargoStation.Kind.GONDOLA_LOADER ? "cargo_gantry_hopper" : cargoModel(kind, false, true, 0);
            item(kind.id(), "block/" + itemModel);
        }
        crewSkin("worker", 0xcd661e, 0x343f51, 0xe8b541, 0xbc8964);
        crewSkin("conductor", 0x334663, 0x26364f, 0x273343, 0xe0ad89);
    }

    private void helixIcon(String id, boolean down, boolean clockwise) throws IOException {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var pen = image.createGraphics();
        paint(pen, 0xff16344d, 1, 2, 14, 12);
        paint(pen, 0xff286797, 2, 3, 12, 10);
        if (clockwise) {
            pen.translate(16, 0);
            pen.scale(-1, 1);
        }
        pen.setColor(new java.awt.Color(0xffa7d4e5, true));
        pen.drawOval(3, 5, 7, 5);
        int tip = down ? 10 : 5;
        int tail = down ? 5 : 10;
        int shoulder = down ? 8 : 7;
        pen.drawLine(11, tail, 11, tip);
        pen.drawLine(11, tip, 9, shoulder);
        pen.drawLine(11, tip, 13, shoulder);
        pen.dispose();
        generatedItem(id, image);
    }

    private void cubeAll(String id, String texture) throws IOException {
        write("assets/trainmod/models/block/" + id + ".json",
            Map.of("parent", "minecraft:block/cube_all", "textures", Map.of("all", texture)));
    }

    private static String cargoModel(CargoStation.Kind kind, boolean modern, boolean transfer, int part) {
        if (transfer && part == 0 && kind.side()) return kind.id() + "_crate";
        if (part == 0 && kind.fluid) return kind.id() + "_tank";
        if (kind.dock()) return kind.id() + (modern ? "_mounted" : "");
        if (part >= kind.baseStart(modern)) return "cargo_support";
        if (kind == CargoStation.Kind.GONDOLA_LOADER && modern) {
            return switch (part) {
                case 0 -> "cargo_gantry_hopper";
                case 1, 2 -> "cargo_gantry_foot";
                case 3, 4, 5, 6 -> "cargo_gantry_post";
                case 7, 8 -> "cargo_gantry_end";
                default -> "cargo_gantry_beam";
            };
        }
        if (part == 0) return kind.id();
        if (kind == CargoStation.Kind.ROTARY_UNLOADER) return "cargo_rotary_roller";
        return kind.fluid ? part == 1 ? "cargo_column" : "cargo_hidden_frame" : "cargo_column";
    }

    private void cargoCrate(String id, int color) throws IOException {
        for (String face : List.of("side", "door", "roof")) {
            var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
            var pen = image.createGraphics();
            paint(pen, 0xff22292b, 0, 0, 32, 32);
            paint(pen, 0xff000000 | color, 2, 2, 28, 28);
            for (int x = 3; x < 30; x += 4) {
                paint(pen, shade(color, 18), x, 2, 1, 28);
                paint(pen, shade(color, -17), x + 2, 2, 1, 28);
            }
            paint(pen, shade(color, -25), 0, 0, 32, 2);
            paint(pen, shade(color, -30), 0, 30, 32, 2);
            if (face.equals("door")) {
                paint(pen, shade(color, -32), 15, 2, 2, 28);
                for (int x : new int[]{11, 20}) {
                    paint(pen, 0xffa3a7a2, x, 4, 1, 24);
                    paint(pen, 0xffbbbcae, x - 1, 18, 3, 2);
                }
                paint(pen, 0xffe3dcc5, 4, 6, 6, 2);
                paint(pen, 0xffe3dcc5, 4, 9, 4, 1);
            }
            for (int x : new int[]{0, 29}) for (int y : new int[]{0, 29}) {
                paint(pen, 0xff6c6d63, x, y, 3, 3);
                paint(pen, 0xff292d2e, x + 1, y + 1, 1, 1);
            }
            pen.dispose();
            saveImage("block/" + id + "_" + face, image);
        }
        String base = "trainmod:block/" + id;
        write("assets/trainmod/models/block/" + id + ".json", Map.of("parent", "minecraft:block/cube", "textures", Map.of(
            "particle", base + "_side", "north", base + "_door", "south", base + "_side", "west", base + "_side",
            "east", base + "_side", "up", base + "_roof", "down", base + "_roof")));
    }

    private static int shade(int color, int delta) {
        return 0xff000000 | Math.clamp((color >> 16 & 255) + delta, 0, 255) << 16
            | Math.clamp((color >> 8 & 255) + delta, 0, 255) << 8 | Math.clamp((color & 255) + delta, 0, 255);
    }

    private void cargoFluidTank(String id, String metal) throws IOException {
        var textures = Map.of("tank", "minecraft:block/" + metal, "frame", "trainmod:block/cast_iron",
            "collar", "minecraft:block/iron_block", "hose", "minecraft:block/black_concrete", "particle", "minecraft:block/" + metal);
        var parts = new ArrayList<Map<String, Object>>();
        parts.add(cube(1.5, 0, 1, 14.5, 2, 15, "frame"));
        for (int band = -6; band < 6; band++) {
            double width = Math.sqrt(36 - (band + 0.5) * (band + 0.5));
            double y = 8.5 + band;
            parts.add(cube(8 - width, y, 2.5, 8 + width, y + 1, 13.5, "tank"));
            parts.add(cube(8 - width * 0.84, y + 0.15, 1.5, 8 + width * 0.84, y + 0.85, 14.5, "tank"));
        }
        parts.add(cube(6, 14, 6, 10, 15.5, 10, "frame"));
        parts.add(cube(13, 4, 6.3, 16, 8, 9.7, "collar"));
        parts.add(cube(15.6, 4.5, 6.8, 16.25, 7.5, 9.2, "frame"));
        // The hose hangs against the south end cap, within the width of the tank.
        parts.add(cube(5.6, 8.9, 13.5, 10.4, 10.3, 15.3, "collar"));
        parts.add(cube(7.3, 8.1, 14.4, 8.7, 9.6, 16, "frame"));
        parts.add(cube(6.2, 7.5, 14.3, 7.4, 10.7, 15.4, "hose"));
        parts.add(cube(5.2, 5.6, 14.3, 6.4, 9.2, 15.4, "hose"));
        parts.add(cube(5.8, 4.4, 14.3, 7.1, 6.2, 15.4, "hose"));
        parts.add(cube(6.7, 3.9, 14.3, 9.2, 5.1, 15.4, "hose"));
        parts.add(cube(8.8, 4.4, 14.3, 10.1, 6.2, 15.4, "hose"));
        parts.add(cube(9.6, 5.5, 14.3, 10.8, 9, 15.4, "hose"));
        parts.add(cube(8.8, 7.6, 14.3, 10, 10.7, 15.4, "hose"));
        parts.add(cube(8.9, 8, 14, 10.2, 9.1, 15.7, "collar"));
        solidModel(id, textures, parts);
    }

    private void cargoGantry() throws IOException {
        var materials = Map.of("metal", "trainmod:block/catenary_steel", "particle", "trainmod:block/catenary_steel",
            "concrete", "minecraft:block/light_gray_concrete", "hopper", "trainmod:block/cast_iron");
        var foot = new ArrayList<Map<String, Object>>();
        var post = new ArrayList<Map<String, Object>>();
        for (var box : CatenaryTower.Mast.BOXES) {
            foot.add(cube(8 + box.x(), 4, 8 + box.z(), 8 + box.x() + box.width(), 16, 8 + box.z() + box.length(), "metal"));
            post.add(cube(8 + box.x(), 0, 8 + box.z(), 8 + box.x() + box.width(), 16, 8 + box.z() + box.length(), "metal"));
        }
        foot.add(cube(4.5, 0, 4.5, 11.5, 4, 11.5, "concrete"));
        model("cargo_gantry_foot", materials, foot);
        model("cargo_gantry_post", materials, post);
        var beam = List.of(cube(0, 8, 6.15, 16, 8.55, 9.85, "metal"), cube(0, 10.55, 6.15, 16, 11.1, 9.85, "metal"),
            cube(0, 8.55, 7.58, 16, 10.55, 8.42, "metal"));
        model("cargo_gantry_beam", materials, beam);
        var top = new ArrayList<>(beam);
        top.addAll(post);
        model("cargo_gantry_end", materials, top);
        var hopper = new ArrayList<>(beam);
        hopper.add(cube(1, 9, 1, 15, 16, 15, "hopper"));
        hopper.add(cube(3, 7, 3, 13, 9, 13, "hopper"));
        hopper.add(cube(5, 5, 5, 11, 7, 11, "hopper"));
        hopper.add(cube(6, 0, 6, 10, 5, 10, "hopper"));
        model("cargo_gantry_hopper", materials, hopper);
    }

    private void crewSkin(String role, int jacket, int pants, int cap, int skin) throws IOException {
        var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        var pixels = image.createGraphics();
        paint(pixels, skin, 0, 0, 32, 16);
        paint(pixels, cap, 0, 0, 32, 11);
        paint(pixels, 0x303032, 8, 10, 8, 1);
        paint(pixels, 0xf5eadf, 9, 12, 2, 1);
        paint(pixels, 0xf5eadf, 13, 12, 2, 1);
        paint(pixels, 0x3b3635, 10, 12, 1, 1);
        paint(pixels, 0x3b3635, 13, 12, 1, 1);
        paint(pixels, 0x8e5c4a, 11, 14, 2, 1);
        paint(pixels, 0xdab16c, 11, 9, 2, 1);
        paint(pixels, jacket, 16, 16, 24, 16);
        paint(pixels, jacket, 40, 16, 16, 16);
        paint(pixels, skin, 40, 29, 16, 3);
        paint(pixels, pants, 0, 16, 16, 16);
        paint(pixels, 0x343235, 0, 29, 16, 3);
        paint(pixels, 0x272c34, 27, 21, 2, 10);
        if ("worker".equals(role)) {
            paint(pixels, 0xf3c554, 16, 26, 24, 2);
            paint(pixels, 0xf3c554, 40, 25, 16, 1);
        } else {
            paint(pixels, 0xdab16c, 25, 23, 2, 1);
            for (int y = 24; y < 31; y += 3) paint(pixels, 0xdab16c, 28, y, 1, 1);
        }
        pixels.dispose();
        saveImage("entity/" + role, image);
    }

    private static void paint(java.awt.Graphics2D pixels, int rgb, int x, int y, int width, int height) {
        pixels.setColor(new java.awt.Color(rgb));
        pixels.fillRect(x, y, width, height);
    }

    private void railPower() throws IOException {
        var metal = Map.of("frame", "trainmod:block/cast_iron", "steel", "minecraft:block/iron_block",
            "copper", "minecraft:block/copper_block", "ceramic", "minecraft:block/smooth_stone",
            "vent", "minecraft:block/blast_furnace_front", "particle", "trainmod:block/cast_iron");
        model("fuel_generator", metal, List.of(cube(0, 0, 0, 16, 5, 16, "frame"),
            cube(0, 5, 0, 16, 16, 16, "steel"), cube(1, 4, -0.5, 15, 14, 0, "vent"),
            cube(4, 15, 4, 12, 16, 13, "copper")));
        write("assets/trainmod/blockstates/fuel_generator.json", Map.of("variants", Map.of("", ref("fuel_generator"))));
        item("fuel_generator", "block/fuel_generator");
        loot("fuel_generator", "trainmod:fuel_generator");

        Map<String, Object> bank = new LinkedHashMap<>();
        for (int part = 0; part < 12; part++) {
            String name = "transformer_bank_" + part;
            boolean front = (part & 2) == 0;
            var parts = new ArrayList<Map<String, Object>>();
            switch (part >> 2) {
                case 0 -> {
                    parts.add(cube(0, 0, 0, 16, 4, 16, "ceramic"));
                    parts.add(cube(2, 4, 2, 14, 16, 14, "frame"));
                    parts.add(cube(1, 7, 1, 15, 10, 15, "steel"));
                }
                case 1 -> {
                    parts.add(cube(2, 0, 2, 14, 16, 14, "frame"));
                    for (int y : new int[]{2, 5, 8, 11}) parts.add(cube(1, y, 1, 15, y + 1.5, 15, "steel"));
                    if (part == 4) {
                        parts.add(cube(1, 3, 3, 4, 14, 13, "frame"));
                        parts.add(cube(1, 4, 4, 2, 13, 12, "steel"));
                    }
                    if (!front) parts.add(cube(5, 4, 14, 11, 12, 16, "copper"));
                }
                case 2 -> {
                    parts.add(cube(1, 0, 1, 15, 3, 15, "steel"));
                    parts.add(cube(6, 3, front ? 2 : 8, 10, front ? 14.5 : 15, front ? 6 : 12, "copper"));
                    for (int y : new int[]{4, 7, 10}) {
                        parts.add(cube(4, y, front ? 0 : 6, 12, y + 1.7, front ? 8 : 14, "ceramic"));
                    }
                }
            }
            solidModel(name, metal, parts);
            for (var facing : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                bank.put("facing=" + facing.getName() + ",part=" + part,
                    directionRef(name, 90 * ((facing.get2DDataValue() + 2) % 4)));
            }
        }
        write("assets/trainmod/blockstates/transformer_bank.json", Map.of("variants", bank));
        solidModel("transformer_bank", metal, List.of(cube(1, 0, 1, 15, 2, 15, "ceramic"),
            cube(2, 2, 2, 14, 11, 14, "frame"), cube(1.5, 4, 1.5, 14.5, 5, 14.5, "steel"),
            cube(1.5, 8, 1.5, 14.5, 9, 14.5, "steel"), cube(2, 11, 2, 5, 15, 5, "copper"),
            cube(11, 11, 2, 14, 15, 5, "copper"), cube(2, 11, 11, 5, 14, 14, "ceramic"),
            cube(11, 11, 11, 14, 14, 14, "ceramic")));
        item("transformer_bank", "block/transformer_bank");
        loot("transformer_bank", "trainmod:transformer_bank");

        String extension = "transmission_extension";
        var poleMaterials = Map.of("metal", "trainmod:block/catenary_steel", "ceramic", "trainmod:block/catenary_insulator",
            "copper", "minecraft:block/copper_block", "particle", "trainmod:block/catenary_steel");
        var base = new ArrayList<>(transmissionBeam(-8, 16));
        base.add(cube(5.5, 0, 5.5, 10.5, 2, 10.5, "metal"));
        model(extension + "_base", poleMaterials, base);
        model(extension + "_shaft", poleMaterials, transmissionBeam(0, 16));
        var top = new ArrayList<>(transmissionBeam(0, 4));
        top.add(cube(6.9, 4, 6.9, 9.1, 8.5, 9.1, "ceramic"));
        for (double y : new double[]{4, 5.5, 7}) top.add(cube(6, y, 6, 10, y + 0.7, 10, "ceramic"));
        top.add(cube(7.2, 8.5, 7.2, 8.8, 9, 8.8, "copper"));
        model(extension + "_top", poleMaterials, top);
        Map<String, Object> extensionStates = new LinkedHashMap<>();
        for (int part = 0; part <= TransmissionExtension.LEGACY_TOP; part++) {
            extensionStates.put("part=" + part, ref(extension + (part == 0 ? "_base"
                : part == TransmissionExtension.TOP || part == TransmissionExtension.LEGACY_TOP ? "_top" : "_shaft")));
        }
        write("assets/trainmod/blockstates/" + extension + ".json", Map.of("variants", extensionStates));
        item(extension, "block/" + extension + "_top");
        loot(extension, "trainmod:" + extension);
    }

    private static List<Map<String, Object>> transmissionBeam(double bottom, double top) {
        return List.of(cube(6.15, bottom, 6.45, 9.85, top, 7, "metal"),
            cube(7.58, bottom, 7, 8.42, top, 9, "metal"),
            cube(6.15, bottom, 9, 9.85, top, 9.55, "metal"));
    }

    private void infrastructure() throws IOException {
        signalCabin();
        bridgeModels();
        catenaryTowers();
        for (String id : List.of("wood_trestle", "steel_girder", "stone_arch", "catenary_single",
            "catenary_double", "catenary_gantry")) {
            item(id, "block/" + id);
            loot(id, "trainmod:" + id);
        }
        item("wide_steel_girder", "item/wide_steel_girder");
        write("assets/trainmod/models/item/wide_steel_girder.json", Map.of("parent", "trainmod:block/wide_steel_girder",
            "display", Map.of("gui", Map.of("rotation", vector(30, 225, 0), "scale", vector(0.34, 0.34, 0.34)),
                "fixed", Map.of("scale", vector(0.31, 0.31, 0.31)))));
        write("data/trainmod/loot_table/blocks/wide_steel_girder.json", Map.of("type", "minecraft:block", "pools", List.of(
            Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion"),
                Map.of("condition", "minecraft:block_state_property", "block", "trainmod:wide_steel_girder",
                    "properties", Map.of("part", "1"))),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:wide_steel_girder"))))));
        write("data/trainmod/loot_table/blocks/underdeck_truss.json", Map.of("type", "minecraft:block", "pools", List.of(
            Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion"),
                Map.of("condition", "minecraft:block_state_property", "block", "trainmod:underdeck_truss",
                    "properties", Map.of("part", "1", "upper", "true"))),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:steel_girder"))))));
    }

    private void signalCabin() throws IOException {
        Map<String, Object> states = new HashMap<>();
        Map<String, String> textures = Map.of("panel", "trainmod:block/signal_cabin_panel",
            "door", "trainmod:block/signal_cabin_door", "roof", "trainmod:block/signal_cabin_roof",
            "trim", "trainmod:block/signal_cabin_trim", "hardware", "trainmod:block/signal_cabin_hardware",
            "lock", "trainmod:block/signal_cabin_lock", "particle", "trainmod:block/signal_cabin_panel");
        StringBuilder materials = new StringBuilder();
        for (String key : List.of("panel", "door", "roof", "trim", "hardware", "lock")) {
            materials.append("newmtl ").append(key).append("\nKd 1 1 1\nmap_Kd #").append(key).append("\n");
        }
        writeText("assets/trainmod/models/block/signal_cabin.mtl", materials.toString());
        texture("block/signal_cabin_panel", 0x878e92, 16);
        texture("block/signal_cabin_door", 0x717a7f, 16);
        texture("block/signal_cabin_roof", 0x5c6468, 16);
        texture("block/signal_cabin_trim", 0x51585d, 16);
        texture("block/signal_cabin_hardware", 0x383f44, 16);
        texture("block/signal_cabin_lock", 0xa79053, 16);
        for (String half : List.of("lower", "upper")) {
            boolean upper = half.equals("upper");
            for (String hinge : List.of("left", "right")) {
                for (boolean open : new boolean[]{false, true}) {
                    String name = "signal_cabin_" + half + "_" + hinge + (open ? "_open" : "_closed");
                    obj(name, SignalCabinMesh.create(!upper, upper, open, hinge.equals("right")), textures, false);
                    for (var facing : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        String variant = "facing=" + facing.getName() + ",half=" + half + ",hinge=" + hinge + ",open=" + open;
                        states.put(variant, directionRef(name, 90 * facing.get2DDataValue()));
                    }
                }
            }
        }
        write("assets/trainmod/blockstates/signal_cabin.json", Map.of("variants", states));
        obj("signal_cabin", SignalCabinMesh.create(true, true, false, true), textures, true);
        item("signal_cabin", "block/signal_cabin");
        write("data/trainmod/loot_table/blocks/signal_cabin.json", Map.of("type", "minecraft:block", "pools", List.of(
            Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion"),
                Map.of("condition", "minecraft:block_state_property", "block", "trainmod:signal_cabin",
                    "properties", Map.of("half", "lower"))),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:signal_cabin"))))));
    }

    private void bridgeModels() throws IOException {
        var timber = Map.of("wood", "trainmod:block/creosote", "deck", "minecraft:block/spruce_planks",
            "particle", "minecraft:block/spruce_planks");
        var trestleZ = new HashMap<String, Object>();
        var trestleX = new HashMap<String, Object>();
        for (int depth = 0; depth < TrestleGeometry.HEIGHT; depth++) {
            String id = depth == 0 ? "wood_trestle" : "wood_trestle_" + depth;
            var parts = new ArrayList<Map<String, Object>>();
            double top = TrestleGeometry.offset(depth);
            double bottom = TrestleGeometry.offset(depth + 1);
            double center = (top + bottom) / 2;
            double angle = Math.toDegrees(Math.atan2(bottom - top, 16));
            double halfLength = Math.hypot(bottom - top, 16) / 2;
            for (int side : new int[]{-1, 1}) {
                double x = 8 + side * center;
                for (int z : new int[]{3, 13}) {
                    double halfWidth = TrestleGeometry.LEG_HALF_WIDTH;
                    var leg = cube(x - halfWidth, 8 - halfLength, z - 1, x + halfWidth, 8 + halfLength, z + 1, "wood");
                    leg.put("rotation", Map.of("origin", vector(x, 8, z), "z", round(side * angle)));
                    parts.add(leg);
                }
                parts.add(cube(x - 0.65, 6, 3, x + 0.65, 7.35, 13, "wood"));
            }
            if (depth == 0) parts.add(cube(0, 13, 0, 16, 16, 16, "deck"));
            model(id, timber, parts);
            String key = depth == 0 ? "base" : "depth_" + depth;
            trestleZ.put(key, ref(id));
            trestleX.put(key, directionRef(id, 90));
        }
        write("assets/trainmod/blockstates/wood_trestle.json", Map.of("variants",
            Map.of("axis=z", bridgeVariant(trestleZ), "axis=x", bridgeVariant(trestleX))));

        var steel = Map.of("metal", "trainmod:block/steel_web", "flange", "trainmod:block/steel_web",
            "particle", "trainmod:block/steel_web");
        var girders = new ArrayList<Map<String, Object>>();
        var foundations = new ArrayList<Map<String, Object>>();
        var columns = new ArrayList<Map<String, Object>>();
        for (int x : new int[]{2, 12}) {
            girders.add(cube(x - 1, 8, 0, x + 3, 9.5, 16, "flange"));
            girders.add(cube(x, 9.5, 0, x + 2, 14.5, 16, "metal"));
            girders.add(cube(x - 1, 14.5, 0, x + 3, 16, 16, "flange"));
            foundations.add(cube(x - 1, 0, 5, x + 3, 1.5, 11, "flange"));
            foundations.add(cube(x, 1.5, 6, x + 2, 8, 10, "metal"));
            columns.add(cube(x - 1, 0, 5, x + 3, 16, 6, "metal"));
            columns.add(cube(x - 1, 0, 10, x + 3, 16, 11, "metal"));
            columns.add(cube(x + 0.5, 0, 6, x + 1.5, 16, 10, "metal"));
        }
        girders.add(cube(3, 10.5, 3, 13, 12, 4.75, "metal"));
        girders.add(cube(3, 10.5, 11.25, 13, 12, 13, "metal"));
        girders.add(rotated(1.3, 11.4, 7.1, 14.7, 12.5, 8.9, "metal", 8, 12, 8, 45, 0));
        girders.add(rotated(1.3, 11.7, 7.1, 14.7, 12.8, 8.9, "metal", 8, 12, 8, -45, 0));
        model("steel_girder", steel, girders);
        model("steel_girder_foot", steel, foundations);
        model("steel_girder_column", steel, columns);
        model("steel_girder_side", steel, List.of(cube(13, 10, 3, 16, 12.5, 4.75, "metal"),
            cube(13, 10, 11.25, 16, 12.5, 13, "metal")));
        write("assets/trainmod/blockstates/steel_girder.json", Map.of("variants", Map.of(
            "axis=z", bridgeVariant(Map.of("base", ref("steel_girder"), "foot", ref("steel_girder_foot"), "column", ref("steel_girder_column"),
                "east", ref("steel_girder_side"), "west", directionRef("steel_girder_side", 180))),
            "axis=x", bridgeVariant(Map.of("base", directionRef("steel_girder", 90), "foot", directionRef("steel_girder_foot", 90), "column", directionRef("steel_girder_column", 90),
                "south", directionRef("steel_girder_side", 90), "north", directionRef("steel_girder_side", 270))))));
        wideGirderModels(steel);
        underdeckTrussModels(steel);

        var stone = Map.of("stone", "minecraft:block/stone_bricks", "particle", "minecraft:block/stone_bricks");
        model("stone_arch", stone, List.of(cube(0, 11, 0, 16, 16, 16, "stone")));
        model("stone_arch_column", stone, List.of(cube(0, 0, 0, 16, 16, 16, "stone")));
        Map<String, Object> stones = new HashMap<>();
        stones.put("base", ref("stone_arch"));
        stones.put("column", ref("stone_arch_column"));
        for (int i = 1; i <= 4; i++) {
            model("stone_arch_" + i, stone, List.of(cube(0, -12 + (i - 1) * 5, 0, 16, 11, 16, "stone")));
            stones.put("arch_" + i, ref("stone_arch_" + i));
        }
        write("assets/trainmod/blockstates/stone_arch.json", Map.of("variants", Map.of("", bridgeVariant(stones))));
    }

    private void wideGirderModels(Map<String, String> steel) throws IOException {
        var textures = new HashMap<>(steel);
        textures.put("tie", "trainmod:block/creosote");
        model("wide_steel_girder_empty", steel, List.of());
        var states = new HashMap<String, Object>();
        var inventory = new ArrayList<Map<String, Object>>();
        for (int part = 0; part < 3; part++) {
            String name = "wide_steel_girder_" + part;
            String foot = "wide_steel_girder_empty";
            String column = "wide_steel_girder_empty";
            if (part != WideGirder.CENTER) {
                foot = name + "_foot";
                column = name + "_column";
                model(foot, steel, wideGirderSupport(part, WideGirder.GIRDER_DEPTH));
                model(column, steel, wideGirderSupport(part, 16));
            }
            model(name, textures, wideGirderSection(part, 0));
            inventory.addAll(wideGirderSection(part, 16 * (part - WideGirder.CENTER)));
            states.put("axis=z,part=" + part, bridgeVariant(Map.of("base", ref(name), "foot", ref(foot), "column", ref(column))));
            states.put("axis=x,part=" + part, bridgeVariant(Map.of("base", directionRef(name, 90),
                "foot", directionRef(foot, 90), "column", directionRef(column, 90))));
        }
        model("wide_steel_girder", textures, inventory);
        write("assets/trainmod/blockstates/wide_steel_girder.json", Map.of("variants", states));
    }

    private void underdeckTrussModels(Map<String, String> steel) throws IOException {
        var states = new HashMap<String, Object>();
        for (int part = 0; part < 3; part++) for (boolean upper : new boolean[]{true, false}) {
            int y = upper ? 16 - UnderdeckTruss.CHORD_THICKNESS : 0;
            int top = y + UnderdeckTruss.CHORD_THICKNESS;
            for (int diagonal = 0; diagonal < 3; diagonal++) {
                var boxes = new ArrayList<Map<String, Object>>();
                boxes.add(cube(0, y, 0, 16, top, UnderdeckTruss.BEAM_WIDTH, "flange"));
                if (part != WideGirder.CENTER) {
                    int x = UnderdeckTruss.outerBeam(part);
                    boxes.add(cube(x, y, 0, x + UnderdeckTruss.BEAM_WIDTH, top, 16, "flange"));
                    if (diagonal != UnderdeckTruss.NO_DIAGONAL) {
                        double reach = Math.sqrt(128);
                        boxes.add(rotated(x + 0.75, 7, 8 - reach, x + UnderdeckTruss.BEAM_WIDTH - 0.75, 9, 8 + reach,
                            "metal", x, 8, 8, 0, diagonal == UnderdeckTruss.RISING ? -45 : 45));
                    }
                }
                String name = "underdeck_truss_" + part + "_" + (upper ? "upper" : "lower") + "_" + diagonal;
                String variant = ",part=" + part + ",upper=" + upper + ",diagonal=" + diagonal;
                model(name, steel, boxes);
                states.put("axis=z" + variant, ref(name));
                states.put("axis=x" + variant, directionRef(name, 90));
            }
        }
        write("assets/trainmod/blockstates/underdeck_truss.json", Map.of("variants", states));
    }

    private static List<Map<String, Object>> wideGirderSupport(int part, int height) {
        int edge = part == 0 ? WideGirder.WEST_EDGE : WideGirder.EAST_EDGE;
        return List.of(cube(edge, 0, 5, edge + 4, height, 6, "flange"),
            cube(edge, 0, 10, edge + 4, height, 11, "flange"),
            cube(edge + 1.5, 0, 6, edge + 2.5, height, 10, "metal"));
    }

    private static List<Map<String, Object>> wideGirderSection(int part, int shift) {
        var parts = new ArrayList<Map<String, Object>>();
        double left = shift + (part == 0 ? 2 : 0);
        double right = shift + (part == 2 ? 14 : 16);
        double tieHalfWidth = 2;
        double tieBottom = 16 - 2 * tieHalfWidth;
        double spanOffset = 16 * (part - WideGirder.CENTER) - shift;
        if (part != WideGirder.CENTER) {
            double edge = shift + (part == 0 ? WideGirder.WEST_EDGE : WideGirder.EAST_EDGE);
            parts.add(cube(edge, WideGirder.GIRDER_DEPTH, 0, edge + 4, 9.5, 16, "flange"));
            parts.add(cube(edge + 1, 9.5, 0, edge + 3, 14.5, 16, "metal"));
            parts.add(cube(edge, 14.5, 0, edge + 4, 16, 16, "flange"));
        }
        for (int tie = 0; tie < 3; tie++) {
            double z = (tie + 0.5) * 16 / 3;
            parts.add(cube(left, tieBottom - 1.5, z - 0.65, right, tieBottom, z + 0.65, "metal"));
            addDeckTie(parts, left + (part == 0 ? 2 : 0), right - (part == 2 ? 2 : 0),
                spanOffset, tieBottom, z - tieHalfWidth, z + tieHalfWidth);
        }
        // Split each diagonal brace at the block boundaries so it follows the complete deck.
        double middle = (left + right) / 2;
        double braceHalfWidth = 0.55;
        double slopeMagnitude = (16 - 2 * braceHalfWidth) / 44;
        double halfLength = (right - left) * Math.hypot(1, slopeMagnitude) / 2;
        double angle = Math.toDegrees(Math.atan(slopeMagnitude));
        for (int slope : new int[]{-1, 1}) {
            double z = 8 + slope * (middle + spanOffset - 8) * slopeMagnitude;
            double height = tieBottom - 0.9 + slope * 0.18;
            double braceStart = middle - halfLength + (part == 0 ? 0 : 0.015);
            double braceEnd = middle + halfLength - (part == 2 ? 0 : 0.015);
            parts.add(rotated(braceStart, height - 0.6, z - braceHalfWidth,
                braceEnd, height + 0.6, z + braceHalfWidth, "metal", middle, height, z, -slope * angle, 0));
        }
        return parts;
    }

    private static void addDeckTie(List<Map<String, Object>> parts, double left, double right, double spanOffset,
                                   double bottom, double z1, double z2) {
        double size = round(z2 - z1);
        for (double x = left; x < right;) {
            // Rail ties tile once per block along the grain, with a shallow strip across the end.
            double along = x + spanOffset + 12;
            double start = along % 16;
            double end = Math.min(right, x + 16 - start);
            double uvEnd = start + end - x;
            var tie = cube(x, bottom, z1, end, 16, z2, "tie");
            var faces = new HashMap<String, Object>();
            var top = Map.of("texture", "#tie", "uv", List.of(start, 0, uvEnd, size));
            faces.put("up", top);
            faces.put("down", top);
            var sideUv = List.of(0, start, size, uvEnd);
            faces.put("north", Map.of("texture", "#tie", "uv", sideUv, "rotation", 90));
            faces.put("south", Map.of("texture", "#tie", "uv", sideUv, "rotation", 270));
            var endGrain = Map.of("texture", "#tie", "uv", List.of(0, 0, size, size));
            if (along == 0) faces.put("west", endGrain);
            if (end + spanOffset == 28) faces.put("east", endGrain);
            tie.put("faces", faces);
            parts.add(tie);
            x = end;
        }
    }

    private static Map<String, Object> directionRef(String model, int rotation) {
        return Map.of("model", "trainmod:block/" + model, "y", rotation);
    }

    private static Map<String, Object> bridgeVariant(Map<String, ?> models) {
        return Map.of("type", "trainmod:bridge", "models", models);
    }

    private void catenaryTowers() throws IOException {
        texture("block/catenary_steel", CatenaryTower.STEEL_COLOR, 16);
        texture("block/catenary_insulator", CatenaryTower.INSULATOR_COLOR, 16);
        var steel = Map.of("metal", "trainmod:block/catenary_steel", "plate", "trainmod:block/catenary_insulator",
            "concrete", "minecraft:block/light_gray_concrete", "particle", "minecraft:block/light_gray_concrete");
        for (String id : List.of("catenary_single", "catenary_double", "catenary_gantry")) {
            boolean gantry = id.endsWith("gantry");
            model(id + "_base", steel, gantry ? List.of(cube(6.25, 7, 6.25, 9.75, 9, 9.75, "metal"))
                : List.of());
            write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants", Map.of("", ref(id + "_base"))));
            var kit = new ArrayList<Map<String, Object>>();
            if (gantry) {
                kit.add(cube(1, 5, 6, 15, 7.5, 10, "metal"));
                kit.add(cube(6.5, 2.5, 6.5, 9.5, 5, 9.5, "plate"));
            } else {
                kit.add(cube(2, 0, 5, 7, 2.6, 11, "concrete"));
                addTowerPost(kit, 4.5, 2.6, 22);
                kit.add(cube(3.5, 20, 7, 14, 22, 9, "metal"));
                kit.add(cube(11, 17, 6.5, 13, 20, 9.5, "plate"));
                if (id.endsWith("double")) {
                    kit.add(cube(11, 0, 5, 16, 2.6, 11, "concrete"));
                    addTowerPost(kit, 13.5, 2.6, 20);
                }
            }
            model(id, steel, kit);
        }
    }

    private static void addTowerPost(List<Map<String, Object>> parts, double x, double bottom, double top) {
        parts.add(cube(x - 1, bottom, 7, x + 1, top, 7.4, "metal"));
        parts.add(cube(x - 1, bottom, 8.6, x + 1, top, 9, "metal"));
        parts.add(cube(x - 0.24, bottom, 7.4, x + 0.24, top, 8.6, "metal"));
    }

    private void bufferStops() throws IOException {
        Map<String, String> materials = Map.of("metal", "trainmod:block/cast_iron",
            "timber", "trainmod:block/creosote", "red", "trainmod:block/red_enamel",
            "white", "trainmod:block/white_enamel", "particle", "trainmod:block/cast_iron");
        Map<String, Object> states = new HashMap<>();
        for (boolean diagonal : new boolean[]{false, true}) {
            String name = diagonal ? "buffer_stop_diagonal" : "buffer_stop";
            double front = diagonal ? BufferStop.DIAGONAL_FACE : BufferStop.CARDINAL_FACE;
            double yaw = diagonal ? 45 : 0;
            double bottom = BufferStop.BLOCK_BEAM_BOTTOM;
            double top = BufferStop.BLOCK_BEAM_TOP;
            List<Map<String, Object>> boxes = new ArrayList<>();
            for (int side : new int[]{3, 10}) {
                boxes.add(bufferPart(side - 0.5, 0, 2, side + 3.5, 2, front - 1.5, "timber", yaw));
                for (int step = 0; step < 3; step++) {
                    double z = front - 11.75 + step * 2;
                    boxes.add(bufferPart(side, 2.05, z, side + 3, 4 + step * 1.25, z + 2,
                        "metal", yaw));
                }
                boxes.add(bufferPart(side, 2.05, front - 5.75, side + 3, bottom + 1, front - 3,
                    "metal", yaw));
            }
            boxes.add(bufferPart(1.85, bottom, front - 3, 14.15, top, front - 0.65, "red", yaw));
            boxes.add(bufferPart(6, bottom + 0.5, front - 0.64, 10, top - 0.5, front - 0.43, "white", yaw));
            for (int pad : new int[]{3, 10}) {
                boxes.add(bufferPart(pad, bottom + 0.25, front - 0.64, pad + 3, top - 0.25, front, "metal", yaw));
            }
            model(name, materials, boxes);
        }
        for (int rotation = 0; rotation < 16; rotation++) {
            int snapped = ((rotation + 1) & 15) / 2 * 2;
            boolean diagonal = snapped % 4 == 2;
            int quarter = diagonal ? ((snapped + 2) & 15) / 4 : snapped / 4;
            states.put("rotation=" + rotation, Map.of("model",
                "trainmod:block/buffer_stop" + (diagonal ? "_diagonal" : ""), "y", quarter * 90));
        }
        write("assets/trainmod/blockstates/buffer_stop.json", Map.of("variants", states));
        item("buffer_stop", "block/buffer_stop");
        loot("buffer_stop", "trainmod:buffer_stop");
    }

    private static Map<String, Object> bufferPart(double x1, double y1, double z1, double x2, double y2,
                                                    double z2, String material, double yaw) {
        return yaw == 0 ? cube(x1, y1, z1, x2, y2, z2, material)
            : rotated(x1, y1, z1, x2, y2, z2, material, 8, 8, 8, yaw, 0);
    }

    private void switchStands() throws IOException {
        var textures = Map.of("metal", "trainmod:block/cast_iron", "white", "trainmod:block/white_enamel",
            "red", "trainmod:block/red_enamel", "particle", "trainmod:block/cast_iron");
        var base = SwitchStandModel.base();
        var preview = new ArrayList<>(base);
        preview.addAll(SwitchStandModel.head());
        model("switch_stand_base", textures, base.stream().map(TrainAssets::standBox).toList());
        model("switch_stand_diagonal_base", textures, base.stream().map(part -> {
            var box = standBox(part);
            box.put("rotation", Map.of("origin", vector(8, 8, 8), "y", SwitchStandModel.DIAGONAL_YAW));
            return box;
        }).toList());
        model("switch_stand_straight", textures, preview.stream().map(TrainAssets::standBox).toList());
        Map<String, Object> states = new HashMap<>();
        List<String> facings = List.of("south", "west", "north", "east");
        for (int i = 0; i < facings.size(); i++) {
            String facing = "facing=" + facings.get(i);
            states.put(facing + ",diagonal=false", Map.of("model", "trainmod:block/switch_stand_base", "y", i * 90));
            states.put(facing + ",diagonal=true", Map.of("model", "trainmod:block/switch_stand_diagonal_base", "y", i * 90));
        }
        write("assets/trainmod/blockstates/switch_stand.json", Map.of("variants", states));
    }

    private static Map<String, Object> standBox(VehicleModels.Box part) {
        String paint = switch (part.color()) {
            case SwitchStandModel.WHITE -> "white";
            case SwitchStandModel.RED -> "red";
            default -> "metal";
        };
        return cube(part.x() + 8, part.y(), part.z() + 8, part.x() + part.width() + 8,
            part.y() + part.height(), part.z() + part.length() + 8, paint);
    }

    private void vehicles() throws IOException {
        Set<String> panelTextures = new HashSet<>();
        for (TrainVehicle.Kind kind : TrainVehicle.Kind.BUILT_INS) {
            if (kind == TrainVehicle.Kind.MODEL_60) continue;
            List<Map<String, Object>> boxes = new ArrayList<>();
            Map<String, String> textures = new HashMap<>();
            float scale = 0.43f;
            var model = new ArrayList<>(VehicleModels.forKind(kind));
            if (kind == TrainVehicle.Kind.STEAM_LOCOMOTIVE) model.addAll(VehicleModels.posedSteamGear(kind));
            if (kind == TrainVehicle.Kind.TUNNEL_BORE) {
                model.addAll(BoreCutter.stowedBoxes());
                model.addAll(VehicleModels.boreRoadGear());
            }
            if (kind == TrainVehicle.Kind.LOCOMOTIVE) {
                model.addAll(VehicleModels.headlight(kind, -1, false));
                model.addAll(VehicleModels.headlight(kind, 1, false));
            }
            if (kind == TrainVehicle.Kind.BOXCAR) {
                model.addAll(VehicleModels.doors(kind, true));
                model.addAll(VehicleModels.doors(kind, false));
            }
            addVehicleFaces(model, panelTextures, textures, boxes, scale, 0);
            if (kind == TrainVehicle.Kind.CATENARY_CAR) {
                var pivot = VehicleModels.craneLeverPivot(kind).scale(16 * scale).add(8, 0, 8);
                for (var part : VehicleModels.craneLeverHandle()) {
                    String key = Integer.toHexString(part.color());
                    if (paint.add(part.color())) texture("block/paint/" + key, part.color(), 16);
                    textures.put(key, "trainmod:block/paint/" + key);
                    double x = pivot.x + part.x() * scale;
                    double y = pivot.y + part.y() * scale;
                    double z = pivot.z + part.z() * scale;
                    var handle = cube(x, y, z, x + part.width() * scale, y + part.height() * scale,
                        z + part.length() * scale, key);
                    handle.put("rotation", Map.of("origin", vector(pivot.x, pivot.y, pivot.z),
                        "z", VehicleModels.craneLeverAngle(false)));
                    boxes.add(handle);
                }
            }
            textures.put("particle", textures.values().iterator().next());
            write("assets/trainmod/models/item/" + kind.id() + ".json",
                Map.of("parent", "minecraft:block/block", "textures", textures, "elements", boxes));
            item(kind.id(), "item/" + kind.id());
        }
        var boxcar = TrainVehicle.Kind.BOXCAR;
        var body = new ArrayList<>(VehicleModels.withBrakeMount(boxcar));
        body.removeAll(VehicleModels.customCouplers(boxcar.width, boxcar.length));
        body.addAll(VehicleModels.doors(boxcar, true));
        body.addAll(VehicleModels.doors(boxcar, false));
        List<Map<String, Object>> bodyFaces = new ArrayList<>();
        Map<String, String> bodyTextures = new HashMap<>();
        addVehicleFaces(body, panelTextures, bodyTextures, bodyFaces, 1, 8);
        bodyTextures.put("particle", bodyTextures.values().iterator().next());
        write("assets/trainmod/models/item/boxcar_body.json",
            Map.of("parent", "minecraft:block/block", "textures", bodyTextures, "elements", bodyFaces));
        item("boxcar_body", "item/boxcar_body");
        texture("entity/paint", 0xf8f8f8, 128);
        vehiclePaintAtlas();
    }

    private void addVehicleFaces(List<VehicleModels.Box> model, Set<String> panelTextures,
                                 Map<String, String> textures, List<Map<String, Object>> boxes,
                                 float scale, float baseY) throws IOException {
        for (var face : VehicleModels.visibleFaces(model)) {
            var box = face.bounds();
            int color = face.tint();
            String key = Integer.toHexString(color);
            var panel = face.panel();
            Map<String, Object> faceModel = new HashMap<>();
            if (panel == null) {
                if (paint.add(color)) texture("block/paint/" + key, color, 16);
            } else {
                var pattern = VehiclePaint.Pattern.of(face.source());
                var region = VehiclePaint.REGIONS.get(pattern);
                key += "_" + panel.name().toLowerCase(Locale.ROOT) + "_" + region.x() + "_" + region.y();
                if (panelTextures.add(key)) vehiclePanelTexture(key, pattern, color);
                float u0 = pattern.itemU(face.panelU(box.x(), box.z()));
                float u1 = pattern.itemU(face.panelU(box.x() + box.width(), box.z() + box.length()));
                float v0 = pattern.itemV(face.panelV(box.y(), box.z()));
                float v1 = pattern.itemV(face.panelV(box.y() + box.height(), box.z() + box.length()));
                faceModel.put("uv", List.of(Math.min(u0, u1), Math.min(v0, v1), Math.max(u0, u1), Math.max(v0, v1)));
            }
            textures.put(key, "trainmod:block/paint/" + key);
            faceModel.put("texture", "#" + key);
            double x = box.x() * scale + 8;
            double y = box.y() * scale + baseY;
            double z = box.z() * scale + 8;
            boxes.add(Map.of("from", List.of(x, y, z),
                "to", List.of(x + box.width() * scale, y + box.height() * scale, z + box.length() * scale),
                "faces", Map.of(face.direction().getName(), faceModel)));
        }
    }

    private void vehiclePanelTexture(String key, VehiclePaint.Pattern pattern, int color) throws IOException {
        int width = pattern.itemWidth(), height = pattern.itemHeight(), padding = VehiclePaint.PADDING;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int paint = panelPixel(pattern, x - padding, y - padding);
                image.setRGB(x, y, 0xff000000 | (color >> 16) * ((paint >> 16) & 255) / 255 << 16
                    | ((color >> 8) & 255) * ((paint >> 8) & 255) / 255 << 8 | (color & 255) * (paint & 255) / 255);
            }
        }
        saveImage("block/paint/" + key, image);
    }

    private void vehiclePaintAtlas() throws IOException {
        int width = VehiclePaint.ATLAS_WIDTH, height = VehiclePaint.ATLAS_HEIGHT, padding = VehiclePaint.PADDING;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < 128; x++) image.setRGB(x, y, grey(248 + paintNoise(x, y)));
        }
        for (var entry : VehiclePaint.REGIONS.entrySet()) {
            var pattern = entry.getKey();
            var region = entry.getValue();
            // Repeat edge pixels in the gaps between panels for texture filtering.
            for (int y = -padding; y < pattern.pixelHeight() + padding; y++) {
                for (int x = -padding; x < pattern.pixelWidth() + padding; x++) {
                    image.setRGB(region.x() + x, region.y() + y, panelPixel(pattern, x, y));
                }
            }
        }
        saveImage("entity/vehicle_paint", image);
    }

    private static int panelPixel(VehiclePaint.Pattern pattern, int x, int y) {
        x = Math.clamp(x, 0, pattern.pixelWidth() - 1);
        y = Math.clamp(y, 0, pattern.pixelHeight() - 1);
        double u = Math.min(1, (x + 0.5) / (pattern.width() * VehiclePaint.TEXELS_PER_UNIT));
        double v = Math.min(1, (y + 0.5) / (pattern.height() * VehiclePaint.TEXELS_PER_UNIT));
        int noise = paintNoise(x, y);
        int paint = switch (pattern.panel()) {
            case FLAT_SILL -> 241 + rib(u * 36, 1.0, 5, 15, 24, 33) - (v < 0.10 || v > 0.84 ? 16 : 0);
            case GONDOLA_WALL -> 239 + rib(u * 36, 0.48, 3.45, 8.45, 13.45, 18.45, 23.45, 28.45, 33.45);
            case BOXCAR_WALL -> 232 + rib(u * 11, 0.38, 1.55, 6.25) - (v < 0.08 || v > 0.92 ? 16 : 0);
            case BOXCAR_DOOR -> 241 + rib(u * 11.9, 0.24, 1, 3, 5, 7, 9, 11) - (v < 0.08 || v > 0.91 ? 22 : 0);
            case DIESEL_VENTS -> v > 0.19 && v < 0.72 ? 238 + rib(u * 13, 0.34, 1.28, 3.28, 5.28, 7.28, 9.28) * 2 : 248;
            case DECK -> {
                double plank = v * 12;
                yield (plank % 1 < 0.13 ? 148 : (int) plank % 2 == 0 ? 248 : 222)
                    + 2 * Math.floorMod(x / 8 ^ y * 11, 7) - 6;
            }
            case TENDER_COAL -> 112 + Math.floorMod(x / 4 * 17 ^ y / 2 * 41, 112) + 4 * noise;
            case TENDER_SIDE -> v > 0.55 && v < 0.97 ? 242 : 194;
            case TANK_SIDE, TANK_TOP -> tankPaint(pattern.panel(), u, v, y);
        };
        return pattern.panel().fullColor() ? 0xff000000 | paint : grey(Math.clamp(paint + noise, 0, 255));
    }

    private static int tankPaint(VehicleModels.Panel panel, double u, double v, int row) {
        if (panel == VehicleModels.Panel.TANK_TOP) {
            if (u > 0.39 && u < 0.61 && v > 0.43 && v < 0.57) {
                return u > 0.43 && u < 0.57 && v > 0.45 && v < 0.55 ? 0x494c50 : 0x222427;
            }
            if (v < 0.04 || v > 0.96) return 0x242629;
            return 0x303235;
        }
        if (u < 0.035 || u > 0.965) return 0x1b1d20;
        if (u < 0.05 || u > 0.95) return 0x47494c;
        if (u > 0.73 && u < 0.82 && (u < 0.75 || u > 0.80 || row % 4 == 1)) return 0x64676a;
        if (u > 0.62 && u < 0.67 && v > 0.56 && v < 0.72) return 0xa49a79;
        if (v > 0.82 && (u > 0.09 && u < 0.13 || u > 0.86 && u < 0.90)) return 0xb69547;
        return v > 0.84 ? 0x202225 : 0x282a2d;
    }

    private static int rib(double along, double halfWidth, double... centers) {
        for (double center : centers) {
            double offset = (along - center) / halfWidth;
            if (Math.abs(offset) <= 1) return offset < -0.46 ? 16 : offset > 0.30 ? -74 : -22;
        }
        return 0;
    }

    private static int grey(int shade) {
        return 0xff000000 | shade << 16 | shade << 8 | shade;
    }

    private static int paintNoise(int x, int y) {
        return Math.floorMod(x * 23 ^ y * 59 ^ (x / 3 + y / 3) * 17, 11) - 5;
    }

    private void tools() throws IOException {
        generatedItem("tape_measure", toolPixels(List.of(
            "................", "................", "..ddddddd.......", ".dyyyyyyyd......",
            ".dyhhyyyyd......", ".dyhddddyd......", ".dyhdssddd......", ".dyyddddyd......",
            ".dyyyyyyyddddddd", ".dyyyyyyydststsd", "..ddddddddhhhhhd", ".........ddddddd",
            "................", "................", "................", "................"),
            Map.of('d', 0xff343945, 'y', 0xffc28a26, 'h', 0xfff5d988, 's', 0xffc6c7c2, 't', 0xff787b76)));
        generatedItem("battery_pack", toolPixels(List.of(
            "................", "................", ".....hh..hh.....", ".....ss..ss.....",
            "...oooooooooo...", "..oahhhhhhhbbo..", "..oassssassbbo..", "..oasssaassbbo..",
            "..oassahassbbo..", "..oasshhasabbo..", "..oasahassabbo..", "..oassassssbbo..",
            "..oabbbbbbbbbo..", "...oooooooooo...", "................", "................"),
            Map.of('o', 0xff28323a, 'h', 0xffe6b276, 's', 0xff486575, 'a', 0xff7495a4, 'b', 0xff384c5a)));
        tool("track_builder", List.of("................", "..........dd....", ".........dssdd..", "........dshsd...",
            ".......dshsd....", "......dshsd.....", ".....dshsd......", "....dshsd.......",
            "...dshsd........", "..dshsd.........", ".dshsd..........", ".dsdd...........",
            "..dd............", "................", "................", "................"));
        tool("coupler", List.of("................", "................", "..........ddd...",
            ".........dsshd..", ".........sh..d..", ".........sh..d..", "........dsshd...",
            "......dsshd.....", ".....dshd.......", "...dsshd........", "..dshd..........", "..dsd...........",
            "...d............", "................", "................", "................"));
        tool("rail", List.of("................", "............hh..", "..........hhhs..", ".........hhssd..",
            "........hsssd...", ".......hsssd....", "......hsssd.....", ".....hsssd......",
            "....hsssd.......", "...hsssd........", "..hsssd.........", ".hsssd..........",
            ".sssd...........", ".ddsd...........", "..dd............", "................"));
        BufferedImage ties = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var graphics = ties.createGraphics();
        for (int i = 0; i < 4; i++) {
            int x = 2 + i, y = 10 - 3 * i;
            graphics.setColor(new java.awt.Color(0x473226));
            graphics.fillRect(x, y, 10, 4);
            graphics.setColor(new java.awt.Color(0x906345));
            graphics.fillRect(x + 1, y, 9, 2);
        }
        graphics.setColor(new java.awt.Color(0xc2b599));
        graphics.drawLine(5, 12, 8, 1);
        graphics.drawLine(9, 12, 12, 1);
        graphics.dispose();
        generatedItem("tie_bundle", ties);
        tool("track_scrap", List.of("................", "................", "..ss............", "..dhd..hh.......",
            "...ds.shsd......", "..ddshsssd......", "..hdshsdd..h....", "...dssdd..hsd...",
            "...sddd..hsd....", "....dd..hsdd....", "......dhsdd.....", "....shsdd.......",
            "...dssdd........", "....ddd.........", "................", "................"));
    }

    private void tool(String id, List<String> pixels) throws IOException {
        generatedItem(id, toolPixels(pixels));
    }

    private static BufferedImage toolPixels(List<String> pixels) {
        return toolPixels(pixels, Map.of('d', 0xff393743, 's', 0xff8a8e96, 'h', 0xffddd7bd));
    }

    private static BufferedImage toolPixels(List<String> pixels, Map<Character, Integer> colors) {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                image.setRGB(x, y, colors.getOrDefault(pixels.get(y).charAt(x), 0));
            }
        }
        return image;
    }

    private void generatedItem(String id, BufferedImage image) throws IOException {
        generatedItemModel(id, image);
        item(id, "item/" + id);
    }

    private void trafficEquipment() throws IOException {
        for (var entry : Map.of("lamp_stop", 0xf34a3a, "lamp_approach", 0xffcf46, "lamp_clear", 0x60ec81,
                "lamp_dark", 0x28292b, "ctc_panel", 0x203f43).entrySet())
            texture("block/" + entry.getKey(), entry.getValue(), 16);
        var textures = Map.of("iron", "trainmod:block/cast_iron", "particle", "trainmod:block/cast_iron",
            "panel", "trainmod:block/ctc_panel", "silver", "minecraft:block/iron_block", "dark", "trainmod:block/lamp_dark",
            "red", "trainmod:block/lamp_stop", "yellow", "trainmod:block/lamp_approach", "green", "trainmod:block/lamp_clear");
        texture("block/ctc_enamel", 0x819084, 16);
        texture("block/ctc_trim", 0x586860, 16);
        var consoleTextures = new HashMap<>(textures);
        consoleTextures.put("enamel", "trainmod:block/ctc_enamel");
        consoleTextures.put("trim", "trainmod:block/ctc_trim");
        consoleTextures.put("particle", "trainmod:block/ctc_enamel");
        var console = new ArrayList<>(List.of(cube(1, 0, 3, 15, 1.5, 15, "trim"),
            cube(2.5, 1.5, 5, 13.5, 8, 14, "enamel"), cube(0.5, 7.5, 2, 15.5, 9, 15, "trim"),
            cube(1, 9, 6, 15, 15.8, 14, "enamel"), cube(1.6, 10, 5.82, 14.4, 15.2, 6, "panel"),
            cube(1.8, 14.65, 5.72, 14.2, 14.85, 5.83, "silver"),
            cube(2.2, 12.9, 5.61, 13.8, 13.1, 5.83, "silver"), cube(5, 11.8, 5.61, 11.5, 12, 5.83, "silver")));
        for (double x : new double[]{3.3, 6.4, 9.6, 12.7}) {
            console.add(cube(x - 0.45, 8.94, 3, x + 0.45, 9.25, 4, "dark"));
            console.add(cube(x - 0.15, 9.24, 3.33, x + 0.15, 10.02, 3.66, "silver"));
            console.add(cube(x - 0.3, 9.92, 3.11, x + 0.3, 10.21, 3.89, "dark"));
            console.add(cube(x - 0.19, 13.25, 5.48, x + 0.19, 13.66, 5.81, x < 8 ? "yellow" : "green"));
        }
        model("ctc_board", consoleTextures, console);
        write("assets/trainmod/blockstates/ctc_board.json",
            Map.of("variants", stationFacing("ctc_board", "")));
        item("ctc_board", "block/ctc_board");
        loot("ctc_board", "trainmod:ctc_board");
        trafficSignal("searchlight_signal", false, textures);
        trafficSignal("color_position_signal", true, textures);
        write("assets/trainmod/items/freight_schedule.json", Map.of("model",
            Map.of("type", "minecraft:model", "model", "minecraft:item/writable_book")));
        write("assets/trainmod/items/timetable.json", Map.of("model",
            Map.of("type", "minecraft:model", "model", "minecraft:item/writable_book")));
        model("ctc_config_terminal", textures, List.of(cube(3, 1, 6, 13, 13, 10, "iron"),
            cube(4.3, 6, 5.8, 11.7, 11.5, 6, "panel"), cube(5, 3, 5.7, 7, 4.3, 6, "yellow"),
            cube(9, 3, 5.7, 11, 4.3, 6, "green"), cube(10, 13, 7, 11, 16, 8, "silver")));
        item("ctc_config_terminal", "block/ctc_config_terminal");
    }

    private void trafficSignal(String id, boolean position, Map<String, String> textures) throws IOException {
        List<String> colors = List.of("dark", "red", "yellow", "green");
        List<String> directions = List.of("north", "east", "south", "west");
        List<Map<String, Object>> parts = new ArrayList<>();
        for (String mount : List.of("compact", "hanging", "tall")) {
            boolean hanging = mount.equals("hanging"), tall = mount.equals("tall");
            var base = hanging ? List.of(cube(7.3, 9, 7.3, 8.7, 16, 8.7, "silver"),
                cube(5.5, 14, 5.5, 10.5, 16, 10.5, "iron"))
                : List.of(cube(7.3, 1, 7.3, 8.7, tall ? 16 : 12, 8.7, "silver"), cube(5.5, 0, 5.5, 10.5, 1.6, 10.5, "iron"));
            var state = Map.of("hanging", "" + hanging, "tall", "" + tall);
            String mast = id + "_mount_" + mount;
            model(mast, textures, base);
            parts.add(Map.of("when", signalState(state, "segment", "0"), "apply", ref(mast)));
            if (tall) {
                model(mast + "_middle", textures, List.of(cube(7.3, 0, 7.3, 8.7, 16, 8.7, "silver")));
                model(mast + "_top", textures, List.of(cube(7.3, 0, 7.3, 8.7, 12, 8.7, "silver")));
                parts.add(Map.of("when", signalState(state, "segment", "1"), "apply", ref(mast + "_middle")));
                parts.add(Map.of("when", signalState(state, "segment", "2"), "apply", ref(mast + "_top")));
            }
            double center = hanging ? 6 : 11.4;
            double panel = hanging ? 12.4 : 2.1;
            for (int lamp = 0; lamp < 4; lamp++) {
                var boxes = new ArrayList<Map<String, Object>>();
                double radius = position ? 4.1 : 2.9;
                boxes.add(cube(8 - radius + 1.05, center - radius, 5.8, 8 + radius - 1.05, center + radius, 8.5, "iron"));
                boxes.add(cube(8 - radius, center - radius + 1.05, 5.8, 8 + radius, center + radius - 1.05, 8.5, "iron"));
                if (position) {
                    for (int row : new int[]{1, 2, 3}) for (int side : new int[]{-1, 1}) {
                        double x = 8 + (row == 1 ? 2.55 * side : row == 2 ? 1.85 * side : 0);
                        double y = center + (row == 1 ? 0 : row == 2 ? 1.85 : 2.55) * side;
                        boxes.add(signalLens(x - 0.68, y - 0.68, 5.65, x + 0.68, y + 0.68, 5.81,
                            row == lamp ? colors.get(lamp) : "dark"));
                    }
                } else {
                    boxes.add(cube(6.1, center + 0.65, 4.5, 9.9, center + 2.1, 6.05, "iron"));
                    boxes.add(signalLens(6.85, center - 1.15, 5.58, 9.15, center + 1.15, 5.81, colors.get(lamp)));
                }
                directionalSignalModel(parts, id + "_head_" + mount + "_" + lamp, textures, boxes, directions,
                    signalState(state, "segment", tall ? "2" : "0", "lamp", "" + lamp));
            }
            for (int paired = 0; paired < 3; paired++) {
                var boxes = List.of(cube(5.8, panel, 6.3, 10.2, panel + 2, 9.1, "iron"),
                    cube(7.65, panel + 0.5, 6.12, 8.35, panel + 1.2, 6.32,
                        paired == 0 ? "yellow" : paired == 1 ? "green" : "red"));
                directionalSignalModel(parts, id + "_pair_" + mount + "_" + paired, textures, boxes, directions,
                    signalState(state, "segment", "0", "pair", "" + paired));
            }
            for (int diagonal = 0; diagonal < 2; diagonal++) {
                String antenna = id + "_antenna_" + mount + "_" + diagonal;
                List<Map<String, Object>> wire = List.of(cube(7.88, panel + 2.05, 4.9, 8.12, panel + 2.3, 9.65, "silver"),
                    cube(6.75, panel + 2.07, 5.35, 9.25, panel + 2.28, 5.55, "silver"),
                    cube(6.18, panel + 2.07, 6.68, 9.82, panel + 2.28, 6.88, "silver"),
                    cube(5.78, panel + 2.07, 8.35, 10.22, panel + 2.28, 8.55, "silver"));
                if (diagonal != 0) wire.forEach(element -> element.put("rotation", Map.of("origin", vector(8, 8, 8), "y", 45)));
                model(antenna, textures, wire);
                for (int quarter = 0; quarter < 4; quarter++) parts.add(Map.of(
                    "when", signalState(state, "segment", "0", "antenna", "" + (quarter * 2 + diagonal)),
                    "apply", Map.of("model", "trainmod:block/" + antenna, "y", quarter * 90)));
            }
        }
        write("assets/trainmod/blockstates/" + id + ".json", Map.of("multipart", parts));
        item(id, "block/" + id + "_head_compact_1");
        loot(id, "trainmod:" + id);
    }

    private static Map<String, Object> signalLens(double x1, double y1, double z1,
            double x2, double y2, double z2, String texture) {
        var geometry = cube(x1, y1, z1, x2, y2, z2, texture);
        if (!texture.equals("dark")) geometry.put("light_emission", 15);
        return geometry;
    }

    private void directionalSignalModel(List<Map<String, Object>> parts, String name, Map<String, String> textures,
                                        List<Map<String, Object>> boxes, List<String> directions, Map<String, String> state)
        throws IOException {
        model(name, textures, boxes);
        boxes.forEach(box -> box.put("rotation", Map.of("origin", vector(8, 8, 8), "y", -45)));
        model(name + "_diagonal", textures, boxes);
        for (int facing = 0; facing < 4; facing++) for (boolean diagonal : new boolean[]{false, true}) {
            parts.add(Map.of("when", signalState(state, "facing", directions.get(facing), "diagonal", "" + diagonal),
                "apply", Map.of("model", "trainmod:block/" + name + (diagonal ? "_diagonal" : ""), "y", facing * 90)));
        }
    }

    private static Map<String, String> signalState(Map<String, String> base, String... properties) {
        var result = new HashMap<>(base);
        for (int i = 0; i < properties.length; i += 2) result.put(properties[i], properties[i + 1]);
        return result;
    }

    private void steamSupply() throws IOException {
        saveImage("block/water_tower_low", staveTexture(1));
        saveImage("block/water_tower_mid", staveTexture(8));
        saveImage("block/water_tower_high", staveTexture(13));
        saveImage("block/steam_treated_wood", staveTexture(-1));
        cubeAll("water_tower_lower", "trainmod:block/water_tower_low");
        cubeAll("water_tower_middle", "trainmod:block/water_tower_mid");
        model("water_tower_upper", Map.of("wood", "trainmod:block/water_tower_high",
                "lid", "trainmod:block/steam_treated_wood", "particle", "trainmod:block/water_tower_high"),
            List.of(steamCrate("wood", "lid")));
        var timber = Map.of("wood", "trainmod:block/steam_treated_wood", "coal", "minecraft:block/coal_block",
            "iron", "trainmod:block/cast_iron", "particle", "trainmod:block/steam_treated_wood");
        model("water_tower_post", timber, List.of(cube(4, 0, 4, 12, 16, 12, "wood")));
        model("coal_bunker_back", timber, List.of(cube(0, 0, 0, 16, 16, 16, "wood")));
        model("coal_bunker_front", timber, List.of(steamCrate("wood", "coal")));
        var slope = new ArrayList<Map<String, Object>>();
        for (int step = 0; step < 4; step++) {
            double height = new int[]{2, 5, 8, 12}[step];
            slope.add(cube(0, 0, step * 4, 16, height, step * 4 + 4, "coal"));
        }
        slope.add(cube(0, 0, 15, 16, 16, 16, "wood"));
        model("coal_bunker_slope", timber, slope);
        var models = Map.of(
            SteamSupplyStation.Surface.TANK_BOTTOM, "water_tower_lower", SteamSupplyStation.Surface.TANK_MIDDLE, "water_tower_middle",
            SteamSupplyStation.Surface.TANK_TOP, "water_tower_upper", SteamSupplyStation.Surface.POST, "water_tower_post",
            SteamSupplyStation.Surface.BUNKER_BACK, "coal_bunker_back", SteamSupplyStation.Surface.BUNKER_FRONT, "coal_bunker_front",
            SteamSupplyStation.Surface.BUNKER_UPPER, "coal_bunker_slope");
        var directions = List.of("north", "east", "south", "west");
        for (var kind : SteamSupplyStation.Kind.values()) {
            var variants = new LinkedHashMap<String, Object>();
            for (int part = 0; part < SteamSupplyStation.Kind.WATER_TOWER.parts.size(); part++) {
                var model = models.get(kind.parts.get(Math.min(part, kind.parts.size() - 1)).surface());
                for (int i = 0; i < directions.size(); i++) {
                    variants.put("facing=" + directions.get(i) + ",part=" + part, directionRef(model, i * 90));
                }
            }
            write("assets/trainmod/blockstates/" + kind.id + ".json", Map.of("variants", variants));
            write("data/trainmod/loot_table/blocks/" + kind.id + ".json", Map.of("type", "minecraft:block", "pools", List.of(Map.of(
                "rolls", 1, "condition", Map.of("type", "minecraft:all_of", "terms", List.of(Map.of("type", "minecraft:survives_explosion"),
                    Map.of("type", "minecraft:match_block", "blocks", "trainmod:" + kind.id, "state", Map.of("part", "0")))),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:" + kind.id))))));
            steamSupplyItem(kind);
        }
    }

    private static Map<String, Object> steamCrate(String sides, String top) {
        var element = cube(0, 0, 0, 16, 16, 16, sides);
        var faces = new HashMap<String, Object>();
        for (var face : FACES) faces.put(face, Map.of("texture", "#" + (face.equals("up") ? top : sides)));
        element.put("faces", faces);
        return element;
    }

    private static BufferedImage staveTexture(int band) {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var grain = new java.util.Random(114);
        for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) {
            int variation = grain.nextInt(11) - 5 + new int[]{-5, 7, 0, -4}[x / 4];
            if (x % 4 == 0) variation -= 16;
            if (x % 4 == 1) variation += 7;
            int color = (111 + variation) << 16 | (67 + variation) << 8 | (44 + variation);
            if (band >= 0 && y >= band && y < band + 3) {
                color = y == band + 2 ? 0x30363a : y == band && x % 4 == 2 ? 0x969794 : 0x575c5d;
            }
            image.setRGB(x, y, 0xff000000 | color);
        }
        return image;
    }

    private void steamSupplyItem(SteamSupplyStation.Kind kind) throws IOException {
        var icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var pixels = icon.createGraphics();
        if (kind == SteamSupplyStation.Kind.WATER_TOWER) {
            paint(pixels, 0xff75422e, 3, 2, 10, 8);
            paint(pixels, 0xffb47953, 4, 2, 8, 2);
            paint(pixels, 0xff6b7479, 3, 4, 10, 1);
            paint(pixels, 0xff4b5257, 3, 8, 10, 1);
            paint(pixels, 0xff965b39, 4, 10, 2, 5);
            paint(pixels, 0xff75422e, 10, 10, 2, 5);
            paint(pixels, 0xff889195, 12, 8, 3, 1);
            paint(pixels, 0xff889195, 14, 9, 1, 2);
        } else {
            paint(pixels, 0xff75422e, 2, 4, 12, 10);
            paint(pixels, 0xffa66643, 2, 4, 12, 2);
            paint(pixels, 0xff29282a, 4, 6, 8, 5);
            paint(pixels, 0xff48464a, 5, 6, 2, 3);
            paint(pixels, 0xff57545a, 9, 8, 2, 2);
            paint(pixels, 0xffa76944, 2, 11, 12, 1);
        }
        pixels.dispose();
        generatedItem(kind.id, icon);
    }

    private void station() throws IOException {
        texture("block/station_cream", 0xe8d5a5, 16);
        texture("block/station_maroon", 0x713739, 16);
        texture("block/station_iron", 0x334440, 16);
        texture("block/station_lantern_glass", 0xffd380, 16);
        texture("block/station_orange", 0xee7a22, 16);
        saveImage(StationGeometry.CONCRETE_TEXTURE, concreteTexture());
        var pavement = Map.of("concrete", STATION_CONCRETE, "stripe", "trainmod:block/station_orange",
            "particle", STATION_CONCRETE);
        int slab = StationGeometry.SLAB_HEIGHT;
        model("station_platform", pavement, List.of(cube(0, 0, 0, 16, slab, 16, "concrete")));
        platformEdge("station_platform_edge", STATION_CONCRETE);
        var woodwork = Map.of("wood", "minecraft:block/spruce_planks", "iron", "trainmod:block/station_iron",
            "maroon", "trainmod:block/station_maroon", "cream", "trainmod:block/station_cream",
            "glass", "trainmod:block/station_lantern_glass", "particle", "minecraft:block/spruce_planks");
        stationBlock("station_platform", Map.of("", ref("station_platform")));
        texture("block/decapost_stone", 0xebe9e2, 16);
        var decapostStone = Map.of("stone", "trainmod:block/decapost_stone", "particle", "trainmod:block/decapost_stone");
        model("decapost", decapostStone,
            List.of(cube(8 - Decapost.HALF_WIDTH, 0, 8 - Decapost.HALF_DEPTH,
                8 + Decapost.HALF_WIDTH, 16, 8 + Decapost.HALF_DEPTH, "stone")));
        model("decapost_diagonal", decapostStone,
            List.of(rotated(8 - Decapost.HALF_WIDTH, 0, 8 - Decapost.HALF_DEPTH,
                8 + Decapost.HALF_WIDTH, 16, 8 + Decapost.HALF_DEPTH, "stone", 8, 8, 8, -45, 0)));
        stationBlock("decapost", Map.of(
            "axis=z,diagonal=false", ref("decapost"), "axis=x,diagonal=false", Map.of("model", "trainmod:block/decapost", "y", 90),
            "axis=z,diagonal=true", ref("decapost_diagonal"),
            "axis=x,diagonal=true", Map.of("model", "trainmod:block/decapost_diagonal", "y", 90)));
        saveImage("block/station_stained_wood", platformFinish(true));
        saveImage("block/station_cut_stone", platformFinish(false));
        for (var finish : Map.of("dark_wood_station_platform", "station_stained_wood", "stone_station_platform", "station_cut_stone").entrySet()) {
            var texture = "trainmod:block/" + finish.getValue();
            model(finish.getKey(), Map.of("surface", texture, "particle", texture), List.of(cube(0, 0, 0, 16, slab, 16, "surface")));
            stationBlock(finish.getKey(), Map.of("", ref(finish.getKey())));
            platformEdge(finish.getKey() + "_edge", texture);
        }
        stationBench(woodwork);
        stationLamp(woodwork);
        stationSign(woodwork);
        trackLocationSign(woodwork);
        stationBooth(woodwork);
        stationTicket("passenger_ticket", 0x733c34, 0xffdb94, 0x93452f);
        stationTicket("golden_ticket", 0x99510e, 0xffff61, 0x9e4b12);
        write("data/minecraft/tags/block/mineable/axe.json",
            Map.of("values", List.of("trainmod:station_sign", "trainmod:interlocking_sign", "trainmod:track_location_sign",
                "trainmod:station_bench", "trainmod:ticket_booth", "trainmod:dark_wood_station_platform",
                "trainmod:dark_wood_station_platform_edge")));
    }

    private void platformEdge(String id, String finish) throws IOException {
        int slab = StationGeometry.SLAB_HEIGHT;
        model(id, Map.of("surface", finish, "stripe", "trainmod:block/station_orange", "particle", finish), List.of(
            cube(0, StationGeometry.EDGE_UNDERSIDE, 0, 16, slab - 1.25, 16, "surface"),
            cube(0, slab - 1.25, 2.25, 16, slab, 16, "surface"),
            cube(0, slab - 1.25, 0, 16, slab, 2.25, "stripe")));
        stationBlock(id, stationFacing(id, ""));
    }

    private static BufferedImage platformFinish(boolean wood) {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        var grain = new java.util.Random(wood ? 280 : 913);
        int[] boardColors = {0xb37e53, 0xba885d, 0xac774e, 0xb78357};
        int[] boardJoints = {0, 19, 8, 26};
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                int amount = grain.nextInt(7) - 3;
                if (wood) {
                    int row = y / 8;
                    int joint = (x - boardJoints[row] + 32) % 32;
                    double wave = y * Math.PI / 4 + 0.5 * Math.sin(x * Math.PI / 16);
                    amount += (int) Math.round(4 * Math.cos(wave) + 3 * Math.sin(3 * wave));
                    if (y % 8 == 0 || joint == 0) amount -= 31;
                    else if (y % 8 == 1 || joint == 1) amount += 9;
                    image.setRGB(x, y, shade(boardColors[row], amount));
                } else {
                    amount += (int) Math.round(2 * Math.sin(x * Math.PI / 16) * Math.cos(y * Math.PI / 16));
                    if (x == 0 || y == 0) amount -= 4;
                    image.setRGB(x, y, shade(0xa5a39b, amount));
                }
            }
        }
        return image;
    }

    private static BufferedImage concreteTexture() {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        var speckles = new java.util.Random(458);
        for (int z = 0; z < 32; z++) {
            for (int x = 0; x < 32; x++) {
                int grade = 166 + speckles.nextInt(11) - 5;
                int grain = speckles.nextInt(16);
                if (grain == 0) grade -= 18;
                if (grain == 15) grade += 13;
                if (x == 0 || z == 0) grade -= 9;
                image.setRGB(x, z, 0xff000000 | grade << 16 | (grade - 1) << 8 | (grade - 4));
            }
        }
        return image;
    }

    private void stationBlock(String id, Map<String, ?> variants) throws IOException {
        write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants", variants));
        item(id, "block/" + id);
        loot(id, "trainmod:" + id);
    }

    private static Map<String, Object> stationFacing(String model, String properties) {
        var variants = new LinkedHashMap<String, Object>();
        var directions = List.of("north", "east", "south", "west");
        for (int i = 0; i < directions.size(); i++) {
            variants.put(properties + "facing=" + directions.get(i), Map.of("model", "trainmod:block/" + model, "y", 90 * i));
        }
        return variants;
    }

    private void stationBench(Map<String, String> textures) throws IOException {
        var variants = new LinkedHashMap<String, Object>();
        for (boolean low : new boolean[]{false, true}) {
            double y = low ? -8 : 0;
            for (int joins = 0; joins < 4; joins++) {
                boolean left = (joins & 1) != 0, right = (joins & 2) != 0;
                double x0 = left ? 0 : 1, x1 = right ? 16 : 15;
                double leftLeg = left ? 0 : 2, rightLeg = right ? 15.25 : 12.5;
                double seat = StationGeometry.BENCH_HEIGHT;
                String model = joins == 0 && !low ? "station_bench" : "station_bench_" + (low ? "low_" : "") + joins;
                model(model, textures, List.of(
                    cube(leftLeg, y, 5, leftLeg + (left ? 0.75 : 1.5), y + 5, 13, "iron"),
                    cube(rightLeg, y, 5, rightLeg + (right ? 0.75 : 1.5), y + 5, 13, "iron"),
                    cube(x0, y + 5, 3.5, x1, y + seat, 7.9, "wood"),
                    cube(x0, y + 5, 8.35, x1, y + seat, 13.5, "wood"),
                    cube(leftLeg, y + seat, 12, leftLeg + 0.75, y + 14, 13.5, "iron"),
                    cube(rightLeg, y + seat, 12, rightLeg + 0.75, y + 14, 13.5, "iron"),
                    cube(x0, y + 8, 11.8, x1, y + 10.1, 13.5, "wood"),
                    cube(x0, y + 10.75, 11.8, x1, y + 13.6, 13.5, "wood")));
                variants.putAll(stationFacing(model, "low=" + low + ",left=" + left + ",right=" + right + ","));
            }
        }
        stationBlock("station_bench", variants);
    }

    private void stationLamp(Map<String, String> textures) throws IOException {
        String id = "station_lamp";
        writeText("assets/trainmod/models/block/station_lamp.mtl", "newmtl iron\nKd 1 1 1\nmap_Kd #iron\n"
            + "newmtl glass\nKd 1 1 1\nmap_Kd #glass\n");
        var variants = new LinkedHashMap<String, Object>();
        double post = StationGeometry.LAMP_POST_Z;
        String shaft = id + "_shaft";
        model(shaft, textures, List.of(cube(7.2, 0, post - 0.8, 8.8, 16, post + 0.8, "iron")));
        for (boolean low : new boolean[]{false, true}) {
            String suffix = low ? "_low" : "";
            double y = low ? -8 : 0;
            String base = id + "_base" + suffix, head = id + "_head" + suffix;
            model(base, textures, List.of(cube(5.4, y, post - 2.2, 10.6, y + 2.4, 16, "iron"),
                cube(6.65, y + 2.4, post - 1.35, 9.35, 16, post + 1.35, "iron")));
            obj(head, StationLampMesh.create(low, false), textures, false);
            for (int part = 0; part < StationGeometry.LAMP_PARTS; part++) {
                String model = switch (part) { case 0 -> base; case 3 -> head; default -> shaft; };
                variants.putAll(stationFacing(model, "part=" + part + ",low=" + low + ","));
            }
        }
        write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants", variants));
        obj(id + "_item", StationLampMesh.create(false, true), textures, true);
        item(id, "block/" + id + "_item");
        stationBaseLoot(id, Map.of("part", "0"));
    }

    private void stationSign(Map<String, String> textures) throws IOException {
        var variants = new LinkedHashMap<String, Object>();
        for (boolean low : new boolean[]{false, true}) {
            for (int i = 0; i < 4; i++) {
                double base = low ? -8 : 0;
                var boxes = List.of(cube(1.1, base, 7.05, 2.9, 10, 8.95, "iron"),
                    cube(13.1, base, 7.05, 14.9, 10, 8.95, "iron"),
                    cube(-4, 9.3, 7.42, 20, 17.5, 8.58, "cream"),
                    cube(-3.65, 9.65, 7.37, 19.65, 17.15, 8.63, "maroon"));
                if (i != 0) {
                    for (var box : boxes) box.put("rotation", Map.of("origin", vector(8, 0, 8), "y", -22.5 * i));
                }
                String name = i == 0 && !low ? "station_sign" : "station_sign_" + (low ? "low_" : "") + i;
                model(name, textures, boxes);
                for (int quadrant = 0; quadrant < 4; quadrant++) {
                    variants.put("low=" + low + ",rotation=" + (i + 4 * quadrant),
                        Map.of("model", "trainmod:block/" + name, "y", 90 * quadrant));
                }
            }
        }
        stationBlock("station_sign", variants);
        write("assets/trainmod/blockstates/interlocking_sign.json", Map.of("variants", variants));
        item("interlocking_sign", "block/station_sign");
        loot("interlocking_sign", "trainmod:interlocking_sign");
    }

    private void tracksideBoards() throws IOException {
        blueProtectionBoard();
        whistleStone();
    }

    private void trackLocationSign(Map<String, String> textures) throws IOException {
        String id = "track_location_sign";
        var variants = new LinkedHashMap<String, Object>();
        for (boolean low : new boolean[]{false, true}) {
            for (int i = 0; i < 4; i++) {
                var boxes = List.of(cube(7.25, low ? -8 : 0, 7.25, 8.75, 11, 8.75, "iron"),
                    cube(2, 10, 7.42, 14, 15, 8.58, "cream"),
                    cube(2.3, 10.3, 7.36, 13.7, 14.7, 8.64, "iron"));
                if (i != 0) {
                    for (var box : boxes) box.put("rotation", Map.of("origin", vector(8, 0, 8), "y", -22.5 * i));
                }
                String name = i == 0 && !low ? id : id + "_" + (low ? "low_" : "") + i;
                model(name, textures, boxes);
                for (int quadrant = 0; quadrant < 4; quadrant++) {
                    variants.put("low=" + low + ",rotation=" + (i + 4 * quadrant),
                        Map.of("model", "trainmod:block/" + name, "y", 90 * quadrant));
                }
            }
        }
        stationBlock(id, variants);
    }

    private void blueProtectionBoard() throws IOException {
        String id = "blue_sign";
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            boolean edge = x == 0 || x == 15 || y == 0 || y == 15;
            image.setRGB(x, y, edge ? 0xffa6ccf5 : 0xff2452a3);
        }
        saveImage("block/" + id, image);
        var plate = cube(7.3, 6, 3, 8.7, 15, 13, "steel");
        var faces = new HashMap<String, Object>();
        for (String side : FACES) faces.put(side, side.equals("east") || side.equals("west")
            ? Map.of("texture", "#plate", "uv", List.of(0, 0, 16, 16)) : Map.of("texture", "#steel"));
        plate.put("faces", faces);
        model(id, Map.of("plate", "trainmod:block/" + id, "steel", "trainmod:block/steel_web",
            "particle", "trainmod:block/" + id), List.of(cube(7.25, 0, 7.25, 8.75, 10, 8.75, "steel"), plate));
        stationBlock(id, stationFacing(id, ""));
    }

    private void whistleStone() throws IOException {
        String id = "whistle_board";
        var image = concreteTexture();
        var glyph = List.of("11000000011", "11000000011", "01000100010", "01101110110",
            "00111011100", "00110001100", "00110001100");
        for (int y = 0; y < glyph.size(); y++) for (int x = 0; x < glyph.get(y).length(); x++) {
            if (glyph.get(y).charAt(x) == '0') continue;
            for (int dy = 0; dy < 2; dy++) for (int dx = 0; dx < 2; dx++) {
                int u = 5 + 2 * x + dx, v = 6 + 2 * y + dy;
                int shade = (image.getRGB(u, v) & 255) / 4;
                image.setRGB(u, v, 0xff000000 | shade << 16 | shade << 8 | shade);
            }
        }
        saveImage("block/" + id, image);
        var stone = cube(5, 0, 2, 11, 15, 14, "concrete");
        var faces = new HashMap<String, Object>();
        for (String side : FACES) faces.put(side, side.equals("east") || side.equals("west")
            ? Map.of("texture", "#lettered", "uv", List.of(0, 0, 16, 16)) : Map.of("texture", "#concrete"));
        stone.put("faces", faces);
        model(id, Map.of("lettered", "trainmod:block/" + id, "concrete", STATION_CONCRETE,
            "particle", STATION_CONCRETE), List.of(stone));
        stationBlock(id, stationFacing(id, ""));
    }

    private void stationBooth(Map<String, String> textures) throws IOException {
        var lower = List.of(cube(1, 0, 2, 15, 14.5, 15, "wood"), cube(0.75, 0, 1.65, 15.25, 1.45, 15.3, "maroon"),
            cube(1.35, 3, 1.65, 14.65, 12.5, 2, "maroon"), cube(2.2, 3.8, 1.55, 13.8, 11.7, 1.65, "wood"),
            cube(0.5, 14.5, 0.5, 15.5, 16, 15.5, "iron"));
        var upper = List.of(cube(1, 0, 2, 3, 12, 15, "maroon"), cube(13, 0, 2, 15, 12, 15, "maroon"),
            cube(3, 0, 13.5, 13, 12, 15, "wood"), cube(3, 7, 2.1, 13, 12, 3.15, "maroon"),
            cube(4, 8, 1.95, 12, 11, 2.1, "cream"), cube(5.5, 9, 1.85, 10.5, 10, 1.95, "maroon"),
            cube(0, 12, 0, 16, 14, 16, "iron"), cube(1.1, 14, 1.1, 14.9, 16, 14.9, "iron"));
        model("ticket_booth_lower", textures, lower);
        var onSlab = new ArrayList<>(lower);
        onSlab.add(cube(1, -8, 2, 15, 0, 15, "wood"));
        model("ticket_booth_lower_low", textures, onSlab);
        model("ticket_booth_upper", textures, upper);
        var variants = stationFacing("ticket_booth_lower", "half=lower,low=false,");
        variants.putAll(stationFacing("ticket_booth_lower_low", "half=lower,low=true,"));
        variants.putAll(stationFacing("ticket_booth_upper", "half=upper,"));
        write("assets/trainmod/blockstates/ticket_booth.json", Map.of("variants", variants));
        var itemBoxes = new ArrayList<>(lower);
        for (var box : upper) {
            var from = coordinates(box.get("from"));
            var to = coordinates(box.get("to"));
            var itemBox = new HashMap<>(box);
            itemBox.put("from", vector(from[0], from[1] + 16, from[2]));
            itemBox.put("to", vector(to[0], to[1] + 16, to[2]));
            itemBoxes.add(itemBox);
        }
        model("ticket_booth_item", textures, itemBoxes);
        item("ticket_booth", "block/ticket_booth_item");
        stationBaseLoot("ticket_booth", Map.of("half", "lower"));
    }

    private void stationBaseLoot(String id, Map<String, String> properties) throws IOException {
        write("data/trainmod/loot_table/blocks/" + id + ".json", Map.of("type", "minecraft:block", "pools",
            List.of(Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion"),
                Map.of("condition", "minecraft:block_state_property", "block", "trainmod:" + id, "properties", properties)),
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:" + id))))));
    }

    private void stationTicket(String id, int border, int paper, int ink) throws IOException {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var pen = image.createGraphics();
        pen.setColor(new java.awt.Color(border));
        pen.fillRect(1, 4, 14, 8);
        pen.setColor(new java.awt.Color(paper));
        pen.fillRect(2, 5, 12, 6);
        pen.setColor(new java.awt.Color(ink));
        pen.fillRect(3, 6, 2, 4);
        pen.fillRect(7, 6, 6, 1);
        pen.fillRect(7, 8, 4, 1);
        pen.dispose();
        image.setRGB(1, 7, 0);
        image.setRGB(14, 7, 0);
        generatedItem(id, image);
    }

    private void generatedItemModel(String id, BufferedImage image) throws IOException {
        saveImage("item/" + id, image);
        write("assets/trainmod/models/item/" + id + ".json",
            Map.of("parent", "minecraft:item/generated", "textures", Map.of("layer0", "trainmod:item/" + id)));
    }

    private void rosterItems() throws IOException {
        var ledger = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var pen = ledger.createGraphics();
        pen.setColor(new java.awt.Color(0x362820));
        pen.fillRect(2, 1, 12, 14);
        pen.setColor(new java.awt.Color(0x804724));
        pen.fillRect(3, 2, 10, 12);
        pen.setColor(new java.awt.Color(0xbd843e));
        pen.fillRect(4, 2, 1, 12);
        pen.setColor(new java.awt.Color(0xe9ce92));
        pen.fillRect(6, 4, 6, 7);
        pen.setColor(new java.awt.Color(0x775134));
        for (int y = 5; y <= 9; y += 2) pen.fillRect(7, y, 4, 1);
        pen.setColor(new java.awt.Color(0xffbb47));
        pen.fillRect(12, 7, 2, 2);
        pen.dispose();
        generatedItem("roster", ledger);

        var entries = new ArrayList<Map<String, Object>>();
        for (int frame = 0; frame < 64; frame++) {
            String id = String.format(Locale.ROOT, "railroad_watch_%02d", frame);
            generatedItemModel(id, watchFrame(frame));
            entries.add(Map.of("threshold", Math.max(0, frame - 0.5),
                "model", Map.of("type", "minecraft:model", "model", "trainmod:item/" + id)));
        }
        var time = Map.of("type", "minecraft:range_dispatch", "property", "minecraft:time", "scale", 64, "entries", entries);
        var daytime = new HashMap<String, Object>(time);
        daytime.put("source", "daytime");
        var random = new HashMap<String, Object>(time);
        random.put("source", "random");
        write("assets/trainmod/items/railroad_watch.json", Map.of("model", Map.of(
            "type", "minecraft:select", "property", "minecraft:context_dimension",
            "cases", List.of(Map.of("when", "minecraft:overworld", "model", daytime)), "fallback", random)));
    }

    private static BufferedImage watchFrame(int frame) {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        double angle = frame * Math.TAU / 64;
        int sunX = 8 + (int) Math.round(3.5 * Math.sin(angle));
        int sunY = 9 - (int) Math.round(3.5 * Math.cos(angle));
        int moonX = 16 - sunX;
        int moonY = 18 - sunY;
        for (int y = 3; y < 16; y++) {
            for (int x = 2; x < 15; x++) {
                int distance = (x - 8) * (x - 8) + (y - 9) * (y - 9);
                if (distance > 41) continue;
                int color = 0xff503019;
                if (distance <= 35) color = x + y < 18 ? 0xffffd075 : 0xffaa672d;
                if (distance <= 23) color = y < 9 ? (y < 7 ? 0xff286187 : 0xff5695ae) : 0xff17283d;
                if (distance <= 23 && Math.abs(x - sunX) + Math.abs(y - sunY) <= 1) color = 0xffffdd64;
                if (distance <= 23 && x == moonX && Math.abs(y - moonY) <= 1) color = 0xffdce5e8;
                image.setRGB(x, y, color);
            }
        }
        for (int x = 7; x <= 9; x++) {
            image.setRGB(x, 1, 0xff503019);
            image.setRGB(x, 2, 0xffd49249);
            image.setRGB(x, 3, 0xffeab357);
        }
        return image;
    }

    private void recipes() throws IOException {
        shapeless("trolley", 1, "trainmod:open_passenger_car", "minecraft:copper_block", "minecraft:redstone", "minecraft:lever");
        shapeless("freight_schedule", 1, "minecraft:book", "minecraft:paper", "minecraft:compass");
        shapeless("timetable", 1, "minecraft:book", "minecraft:paper", "minecraft:ink_sac");
        shapeless("interlocking_sign", 1, "trainmod:station_sign", "minecraft:iron_nugget");
        shapeless("track_location_sign", 1, "minecraft:birch_sign", "minecraft:iron_nugget");
        recipe("water_tower", 1, List.of("IPI", "PBP", "F F"), Map.of("I", "iron_ingot", "P", "spruce_planks",
            "B", "bucket", "F", "spruce_fence"));
        recipe("coal_bunker", 1, List.of("P P", "PCP", "PPP"), Map.of("P", "spruce_planks", "C", "chest"));
        shapeless("blue_sign", 1, "minecraft:iron_ingot", "minecraft:stick", "minecraft:blue_dye");
        shapeless("whistle_board", 1, "minecraft:iron_ingot", "minecraft:stick", "minecraft:white_dye");
        shapeless("ctc_board", 1, "minecraft:iron_block", "minecraft:redstone", "minecraft:glass_pane", "minecraft:lever");
        shapeless("ctc_config_terminal", 1, "minecraft:copper_ingot", "minecraft:iron_ingot", "minecraft:redstone", "minecraft:compass");
        shapeless("searchlight_signal", 1, "minecraft:iron_ingot", "minecraft:copper_ingot", "minecraft:redstone_torch", "minecraft:glass_pane");
        shapeless("color_position_signal", 1, "trainmod:searchlight_signal", "minecraft:iron_ingot", "minecraft:glass_pane");

        recipe("railroad_watch", 1, List.of(" G ", "GRG", " G "), Map.of("R", "redstone", "G", "gold_nugget"));
        shapeless("roster", 1, "minecraft:writable_book", "trainmod:railroad_watch");
        shapeless("ballast", 1, "minecraft:gravel");
        shapeless("present", 1, "minecraft:paper", "minecraft:red_wool", "minecraft:gold_nugget");
        shapeless("christmas_tree", 1, "minecraft:spruce_sapling", "minecraft:spruce_leaves", "minecraft:red_dye", "minecraft:gold_nugget");
        recipe("sleigh", 1, List.of("R R", "PPP", "I I"), Map.of("R", "red_wool", "P", "#minecraft:planks", "I", "iron_ingot"));
        shapeless("wreath", 1, "minecraft:spruce_leaves", "minecraft:red_dye", "minecraft:string");
        shapeless("wreath_crate", 1, "trainmod:wreath", "trainmod:wreath", "trainmod:wreath", "trainmod:wreath",
            "minecraft:spruce_planks");
        shapeless("unpack_wreath_crate", "wreath", 4, "trainmod:wreath_crate");
        stonecutting("gravel", "minecraft:gravel", 1, "minecraft:cobblestone");
        stonecutting("ballast", 1, "minecraft:gravel");
        stonecutting("nether_ballast", 2, "minecraft:netherrack");
        write("data/trainmod/tags/item/diesel_buckets.json", Map.of("values",
            List.of(Map.of("id", "#" + VehicleFuel.EXTERNAL_DIESEL.location(), "required", false), "trainmod:diesel_bucket")));
        write("data/trainmod/recipe/diesel_bucket.json", Map.of("type", "trainmod:diesel",
            "neoforge:conditions", List.of(Map.of("type", "neoforge:tag_empty",
                "tag", VehicleFuel.EXTERNAL_DIESEL.location().toString()))));
        write("assets/trainmod/models/item/diesel_bucket.json", Map.of("parent", "minecraft:item/generated",
            "textures", Map.of("layer0", "minecraft:item/bucket", "layer1", "trainmod:item/diesel")));
        saveImage("item/diesel", toolPixels(List.of("................", "................", "................", "................",
            "................", "...dddddddddd...", "....dsssssdd....", ".....ddddd......",
            "................", "................", "................", "................",
            "................", "................", "................", "................")));
        item("diesel_bucket", "item/diesel_bucket");
        recipe("rail_extruder", 1, List.of("PFP", "CRC", "III"), Map.of("P", "piston", "F", "furnace",
            "C", "copper_ingot", "R", "redstone", "I", "iron_ingot"));
        recipe("tie_bundle", 2, List.of("P ", " P"), Map.of("P", "#minecraft:planks"));
        stonecutting("tie_bundle", 1, "#minecraft:planks");
        trackRecipes();
        write("data/trainmod/recipe/recycle_track.json", Map.of("type", "trainmod:recycle_track"));
        unlockRecipe("recycle_track", "trainmod:track_scrap");
        recipe("buffer_stop", 1, List.of("IRI", "P P", "PPP"),
            Map.of("I", "iron_ingot", "R", "red_dye", "P", "spruce_planks"));
        recipe("coupler", 1, List.of(" II", " CI", "S  "), Map.of("I", "iron_ingot", "C", "iron_chain", "S", "stick"));
        recipe("switch_stand", 1, List.of(" T ", " L ", " I "), Map.of("T", "redstone_torch", "L", "lever", "I", "iron_ingot"));
        recipe("signal_cabin", 1, List.of("III", "IDI", "III"), Map.of("I", "iron_ingot", "D", "iron_door"));
        recipe("steel_girder", 4, List.of("III", " I ", "III"), Map.of("I", "iron_ingot"));
        recipe("wide_steel_girder", 1, List.of(" T ", "G G"), Map.of("T", "trainmod:tie_bundle", "G", "trainmod:steel_girder"));
        recipe("fuel_generator", 1, List.of("IRI", "CFC", "III"),
            Map.of("I", "iron_ingot", "R", "redstone", "C", "copper_ingot", "F", "furnace"));
        recipe("battery_pack", 1, List.of("ICI", "CRC", "ICI"),
            Map.of("I", "iron_ingot", "C", "copper_ingot", "R", "redstone_block"));
        recipe("transformer_bank", 1, List.of("ICI", "CRC", "SSS"),
            Map.of("I", "iron_block", "C", "copper_ingot", "R", "redstone_block", "S", "smooth_stone"));
        recipe("transmission_extension", 1, List.of("CIC", " I ", " I "),
            Map.of("C", "copper_ingot", "I", "iron_ingot"));
        recipe("catenary_single", 2, List.of("IIC", "I  ", "I  "), Map.of("I", "iron_ingot", "C", "copper_ingot"));
        recipe("catenary_double", 2, List.of("CIC", "I I", "I I"), Map.of("I", "iron_ingot", "C", "copper_ingot"));
        recipe("catenary_gantry", 4, List.of("III", " C "), Map.of("I", "iron_ingot", "C", "copper_ingot"));
        recipe("steam_locomotive", 1, List.of(" BF", "IBI", "MMM"),
            Map.of("B", "iron_block", "F", "furnace", "I", "iron_ingot", "M", "minecart"));
        recipe("model_60", 1, List.of(" P ", "IBF", "MMM"),
            Map.of("P", "spruce_planks", "B", "iron_block", "F", "furnace", "I", "iron_ingot", "M", "minecart"));
        recipe("tender", 1, List.of("CWC", "IFI"), Map.of("C", "chest", "W", "cauldron", "I", "iron_ingot", "F", "trainmod:flatcar"));
        recipe("model_60_tender", 1, List.of("ITI"), Map.of("I", "iron_ingot", "T", "trainmod:tender"));
        recipe("electric_shunter", 1, List.of(" C ", "IRI", "MMM"),
            Map.of("C", "copper_ingot", "I", "iron_ingot", "R", "redstone_block", "M", "minecart"));
        recipe("prr_p5a", 1, List.of("CGC", "IRI", "MMM"),
            Map.of("C", "copper_block", "G", "glass_pane", "I", "iron_block", "R", "redstone_block", "M", "minecart"));
        recipe("battery_shunter", 1, List.of(" P ", "CRC", "IMI"),
            Map.of("P", "spruce_slab", "C", "copper_ingot", "R", "redstone_block", "I", "iron_ingot", "M", "minecart"));
        recipe("locomotive", 1, List.of(" F ", "IBI", "MMM"), Map.of("F", "furnace", "I", "iron_ingot", "B", "iron_block", "M", "minecart"));
        recipe("flatcar", 1, List.of("PPP", "IMI"), Map.of("P", "spruce_planks", "I", "iron_ingot", "M", "minecart"));
        recipe("long_flatcar", 1, List.of("PPP", "IFI"), Map.of("P", "spruce_planks", "I", "iron_ingot", "F", "trainmod:flatcar"));
        recipe("n6b_caboose", 1, List.of("PPP", "CFS", " L "), Map.of("P", "spruce_planks", "C", "crafting_table",
            "F", "furnace", "S", "stonecutter", "L", "trainmod:flatcar"));
        recipe("open_passenger_car", 1, List.of("SSS", "FPF", " L "), Map.of(
            "S", "spruce_slab", "F", "spruce_fence", "P", "spruce_stairs", "L", "trainmod:long_flatcar"));
        recipe("station_platform", 4, List.of("SWS", "DDD"),
            Map.of("S", "sand", "W", "water_bucket", "D", "dirt"));
        recipe("dark_wood_station_platform", 6, List.of("DDD", " R "), Map.of("D", "dark_oak_planks", "R", "red_dye"));
        stonecutting("stone_station_platform", 2, "minecraft:smooth_stone");
        shapeless("dark_wood_station_platform_edge", 1, "trainmod:dark_wood_station_platform", "orange_dye");
        shapeless("stone_station_platform_edge", 1, "trainmod:stone_station_platform", "orange_dye");
        shapeless("wood_loading_dock", 1, "trainmod:dark_wood_station_platform", "dark_oak_planks", "hopper");
        shapeless("stone_loading_dock", 1, "trainmod:stone_station_platform", "stone_bricks", "hopper");
        shapeless(HelixBlueprint.UP, 1, "paper", "lapis_lazuli", "feather");
        shapeless(HelixBlueprint.DOWN, 1, "paper", "lapis_lazuli", "flint");
        shapeless(HelixBlueprint.UP_CLOCKWISE, 1, "trainmod:" + HelixBlueprint.UP, "ink_sac");
        shapeless(HelixBlueprint.DOWN_COUNTERCLOCKWISE, 1, "trainmod:" + HelixBlueprint.DOWN, "ink_sac");
        shapeless("station_platform_edge", 1, "trainmod:station_platform", "orange_dye");
        recipe("station_sign", 1, List.of("PPP", " S ", " F "), Map.of("P", "birch_planks", "S", "birch_sign", "F", "spruce_fence"));
        recipe("station_bench", 1, List.of("PPP", "SSS", "I I"), Map.of("P", "spruce_planks", "S", "spruce_slab", "I", "iron_nugget"));
        recipe("station_lamp", 1, List.of("L", "I", "B"), Map.of("L", "lantern", "I", "iron_bars", "B", "stone_bricks"));
        recipe("ticket_booth", 1, List.of("SSS", "PGP", "PCP"), Map.of("S", "spruce_slab", "P", "spruce_planks",
            "G", "glass_pane", "C", "crafting_table"));
        recipe("gondola", 1, List.of("P P", "PFP"), Map.of("P", "spruce_planks", "F", "trainmod:flatcar"));
        recipe("well_car", 1, List.of("I I", "IFI"), Map.of("I", "iron_ingot", "F", "trainmod:long_flatcar"));
        recipe("container_20", 1, List.of("III", " C ", "III"), Map.of("I", "iron_ingot", "C", "chest"));
        recipe("container_40", 1, List.of("CC"), Map.of("C", "trainmod:container_20"));
        recipe("container_crane", 1, List.of("III", "IRI", "I I"), Map.of("I", "iron_ingot", "R", "redstone_block"));
        recipe("crane_control", 1, List.of("R", "I", "L"), Map.of("R", "redstone", "I", "iron_ingot", "L", "lever"));
        recipe("defect_detector", 1, List.of("IRI", " L "), Map.of("I", "iron_ingot", "R", "redstone", "L", "lever"));
        recipe("decapost", 2, List.of("R", "S", "S"), Map.of("R", "red_dye", "S", "smooth_stone"));
        shapeless("tape_measure", 1, "iron_ingot", "string", "yellow_dye");
        recipe("boxcar", 1, List.of("PPP", "PCP", " F "), Map.of("P", "spruce_planks", "C", "chest", "F", "trainmod:flatcar"));
        recipe("tank_car", 1, List.of(" I ", "IBI", "M M"), Map.of("I", "iron_ingot", "B", "bucket", "M", "minecart"));
        recipe("turntable", 1, List.of("RSR", "BIB", "BBB"), Map.of("R", "trainmod:straight_rail",
            "S", "trainmod:steel_girder", "I", "iron_block", "B", "stone_bricks"));
        for (var kind : CargoStation.Kind.values()) {
            if (kind.dock()) continue;
            if (kind.side()) {
                recipe(kind.id(), 1, List.of("III", "RHE", "III"), Map.of("I", "iron_nugget", "R", "redstone",
                    "H", "hopper", "E", kind.loading ? "piston" : "dropper"));
                continue;
            }
            String equipment = switch (kind) {
                case ROTARY_UNLOADER -> "sticky_piston";
                case GONDOLA_LOADER -> "hopper";
                case SIDE_LOADER -> "piston";
                case SIDE_UNLOADER -> "dropper";
                case FLUID_LOADER -> "copper_block";
                case FLUID_UNLOADER -> "cauldron";
                case WOOD_LOADING_DOCK, STONE_LOADING_DOCK -> throw new IllegalStateException("Loading docks have material-specific recipes");
            };
            recipe(kind.id(), 1, List.of("IEI", "RCR"), Map.of("I", "iron_ingot", "E", equipment,
                "R", "trainmod:straight_rail", "C", kind.fluid ? "bucket" : "chest"));
        }
        recipe("tunnel_bore", 1, List.of("IBI", "PHP", "MLM"), Map.of("I", "iron_block", "B", "diamond_pickaxe",
            "P", "piston", "H", "hopper", "M", "minecart", "L", "trainmod:locomotive"));
        recipe("ballast_car", 1, List.of(" H ", "PFP"), Map.of("H", "hopper", "P", "piston", "F", "trainmod:flatcar"));
        recipe("bridge_car", 1, List.of("IPI", "BFB"), Map.of("I", "iron_ingot", "P", "piston",
            "B", "stone_bricks", "F", "trainmod:long_flatcar"));
        recipe("treecutters_passenger_car", 1, List.of("PPP", "F F", " C "),
            Map.of("P", "spruce_planks", "F", "spruce_fence", "C", "trainmod:flatcar"));
        recipe("catenary_car", 1, List.of(" I ", "LPC", " F "), Map.of("I", "iron_block", "L", "lever",
            "P", "piston", "C", "chest", "F", "trainmod:flatcar"));
    }

    private void trackRecipes() throws IOException {
        for (var kind : TrackGeometry.Kind.values()) {
            if (!kind.hasKit()) continue;
            String id = kind.id() + "_rail";
            var pattern = TrackMaterials.pattern(kind);
            if (pattern.isEmpty()) shapeless(id, 1, TrackMaterials.ingredients(kind).toArray(String[]::new));
            else recipe(id, kind == TrackGeometry.Kind.STRAIGHT ? TrackMaterials.STRAIGHT_YIELD : 1, pattern,
                TrackMaterials.symbols(kind));
        }
    }

    private void shapeless(String id, int count, String... ingredients) throws IOException {
        shapeless(id, id, count, ingredients);
    }

    private void shapeless(String id, String result, int count, String... ingredients) throws IOException {
        write("data/trainmod/recipe/" + id + ".json", Map.of("type", "minecraft:crafting_shapeless",
            "ingredients", List.of(ingredients), "result", Map.of("id", "trainmod:" + result, "count", count)));
        unlockRecipe(id, ingredients[0]);
    }

    private void stonecutting(String id, int count, String ingredient) throws IOException {
        stonecutting(id, "trainmod:" + id, count, ingredient);
    }

    private void stonecutting(String id, String result, int count, String ingredient) throws IOException {
        write("data/trainmod/recipe/" + id + "_stonecutter.json", Map.of("type", "minecraft:stonecutting",
            "ingredient", ingredient, "result", Map.of("id", result, "count", count)));
    }

    private void recipe(String id, int count, List<String> pattern, Map<String, String> ingredients) throws IOException {
        Map<String, String> key = new HashMap<>();
        ingredients.forEach((symbol, item) -> key.put(symbol, item.contains(":") ? item : "minecraft:" + item));
        write("data/trainmod/recipe/" + id + ".json", Map.of("type", "minecraft:crafting_shaped",
            "pattern", pattern, "key", key, "result", Map.of("id", "trainmod:" + id, "count", count)));
        String firstSymbol = pattern.getFirst().trim().substring(0, 1);
        unlockRecipe(id, key.get(firstSymbol));
    }

    private void unlockRecipe(String id, String item) throws IOException {
        var ingredient = Map.of("trigger", "minecraft:inventory_changed",
            "conditions", Map.of("items", List.of(Map.of("items", item))));
        var known = Map.of("trigger", "minecraft:recipe_unlocked", "conditions", Map.of("recipes", "trainmod:" + id));
        write("data/trainmod/advancement/recipes/" + id + ".json", Map.of("parent", "minecraft:recipes/root",
            "criteria", Map.of("has_ingredient", ingredient, "has_recipe", known),
            "requirements", List.of(List.of("has_ingredient", "has_recipe")),
            "rewards", Map.of("recipes", List.of("trainmod:" + id))));
    }

    private void loot(String id, String drop) throws IOException {
        write("data/trainmod/loot_table/blocks/" + id + ".json", Map.of("type", "minecraft:block", "pools",
            List.of(Map.of("rolls", 1, "conditions", List.of(Map.of("condition", "minecraft:survives_explosion")),
                "entries", List.of(Map.of("type", "minecraft:item", "name", drop))))));
    }

    private void festive() throws IOException {
        festiveModel("present", FestiveModels.present());
        write("assets/trainmod/blockstates/present.json", Map.of("variants", Map.of("", ref("present"))));
        item("present", "block/present");
        loot("present", "trainmod:present");
        festiveDecoration("sleigh", FestiveModels.sleigh(), "sleigh");
        festiveModel("wreath_item", FestiveModels.wreath());
        festiveDecoration("wreath", FestiveModels.wallWreath(), "wreath_item");
        festiveDecoration("wreath_crate", FestiveModels.wreathCrate(), "wreath_crate");

        var variants = new LinkedHashMap<String, Object>();
        for (int part = 0; part < FestiveModels.TREE_HEIGHT; part++) {
            String model = "christmas_tree_" + part;
            variants.put("part=" + part, ref(model));
            festiveModel(model, FestiveModels.treeSection(part));
        }
        write("assets/trainmod/blockstates/christmas_tree.json", Map.of("variants", variants));
        festiveModel("christmas_tree_item", FestiveModels.standingTree().stream()
            .map(box -> FestiveModels.scale(box, 0.42f, 0, -2, 0)).toList());
        item("christmas_tree", "block/christmas_tree_item");
        var base = Map.of("type", "minecraft:match_block",
            "blocks", "trainmod:christmas_tree", "state", Map.of("part", "0"));
        festiveLoot("christmas_tree", Map.of("type", "minecraft:all_of",
            "terms", List.of(base, Map.of("type", "minecraft:survives_explosion"))));
    }

    private void festiveDecoration(String id, List<VehicleModels.Box> boxes, String itemModel) throws IOException {
        festiveModel(id, boxes);
        var states = new LinkedHashMap<String, Object>();
        var facings = List.of("north", "east", "south", "west");
        for (int i = 0; i < facings.size(); i++) {
            states.put("facing=" + facings.get(i), Map.of("model", "trainmod:block/" + id, "y", i * 90));
        }
        write("assets/trainmod/blockstates/" + id + ".json", Map.of("variants", states));
        item(id, "block/" + itemModel);
        festiveLoot(id, Map.of("type", "minecraft:survives_explosion"));
    }

    private void festiveLoot(String id, Map<String, ?> condition) throws IOException {
        write("data/trainmod/loot_table/blocks/" + id + ".json", Map.of("type", "minecraft:block", "pools",
            List.of(Map.of("rolls", 1, "condition", condition,
                "entries", List.of(Map.of("type", "minecraft:item", "name", "trainmod:" + id))))));
    }

    private void festiveModel(String id, List<VehicleModels.Box> boxes) throws IOException {
        var textures = new LinkedHashMap<String, String>();
        var elements = new ArrayList<Map<String, Object>>();
        for (var face : VehicleModels.visibleFaces(boxes)) {
            var box = face.bounds();
            String color = Integer.toHexString(box.color());
            if (paint.add(box.color())) texture("block/paint/" + color, box.color(), 16);
            textures.put(color, "trainmod:block/paint/" + color);
            elements.add(Map.of("from", vector(box.x() + 8, box.y(), box.z() + 8),
                "to", vector(box.x() + 8 + box.width(), box.y() + box.height(), box.z() + 8 + box.length()),
                "faces", Map.of(face.direction().getName(), Map.of("texture", "#" + color))));
        }
        textures.put("particle", textures.values().iterator().next());
        write("assets/trainmod/models/block/" + id + ".json",
            Map.of("parent", "minecraft:block/block", "ambientocclusion", false, "textures", textures, "elements", elements));
    }

    // These models are unions of unrotated, single-material cuboids.
    private void solidModel(String id, Map<String, String> textures, List<Map<String, Object>> boxes) throws IOException {
        var materials = new ArrayList<String>();
        var volumes = new ArrayList<VehicleModels.Box>();
        for (var box : boxes) {
            var face = (Map<?, ?>) ((Map<?, ?>) box.get("faces")).get("north");
            String material = (String) face.get("texture");
            if (!materials.contains(material)) materials.add(material);
            var from = coordinates(box.get("from"));
            var to = coordinates(box.get("to"));
            volumes.add(new VehicleModels.Box(materials.indexOf(material), (float) from[0], (float) from[1], (float) from[2],
                (float) (to[0] - from[0]), (float) (to[1] - from[1]), (float) (to[2] - from[2])));
        }
        var exterior = new ArrayList<Map<String, Object>>();
        for (var face : VehicleModels.visibleFaces(volumes)) {
            var box = face.bounds();
            exterior.add(Map.of("from", vector(box.x(), box.y(), box.z()),
                "to", vector(box.x() + box.width(), box.y() + box.height(), box.z() + box.length()),
                "faces", Map.of(face.direction().getName(), Map.of("texture", materials.get(face.tint())))));
        }
        model(id, textures, exterior);
    }

    private void model(String id, Map<String, String> textures, List<Map<String, Object>> boxes) throws IOException {
        var elements = new ArrayList<Map<String, Object>>();
        for (var box : boxes) addTiledCuboid(elements, box);
        write("assets/trainmod/models/block/" + id + ".json",
            Map.of("parent", "minecraft:block/block", "ambientocclusion", false, "textures", textures, "elements", elements));
    }

    private void item(String id, String model) throws IOException {
        write("assets/trainmod/items/" + id + ".json",
            Map.of("model", Map.of("type", "minecraft:model", "model", "trainmod:" + model)));
    }

    private static Map<String, Object> ref(String name) {
        return Map.of("model", "trainmod:block/" + name);
    }

    private static Map<String, Object> cube(double x1, double y1, double z1, double x2, double y2, double z2,
                                             String texture) {
        Map<String, Object> faces = new HashMap<>();
        FACES.forEach(side -> faces.put(side, Map.of("texture", "#" + texture)));
        Map<String, Object> result = new HashMap<>();
        result.put("from", vector(x1, y1, z1));
        result.put("to", vector(x2, y2, z2));
        result.put("faces", faces);
        return result;
    }

    private static void addTiledCuboid(List<Map<String, Object>> elements, Map<String, Object> box) {
        var faces = new HashMap<String, Object>();
        var from = coordinates(box.get("from"));
        var to = coordinates(box.get("to"));
        var sides = (Map<?, ?>) box.get("faces");
        for (Direction side : Direction.values()) {
            var face = (Map<?, ?>) sides.get(side.getName());
            if (face == null) continue;
            if (face.containsKey("uv")) {
                faces.put(side.getName(), face);
                continue;
            }
            int axis = side.getAxis().ordinal();
            int u = axis == 0 ? 2 : 0, v = axis == 1 ? 2 : 1;
            double width = to[u] - from[u], height = to[v] - from[v];
            if (width <= 16 && height <= 16) {
                faces.put(side.getName(), cubeUv(face.get("texture"), width, height));
                continue;
            }
            // Keep only the exterior face on each tile so internal cuts never render.
            for (double left = from[u]; left < to[u]; left += 16) {
                for (double bottom = from[v]; bottom < to[v]; bottom += 16) {
                    var min = from.clone();
                    var max = to.clone();
                    min[axis] = max[axis] = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? to[axis] : from[axis];
                    min[u] = left;
                    min[v] = bottom;
                    max[u] = Math.min(left + 16, to[u]);
                    max[v] = Math.min(bottom + 16, to[v]);
                    var tile = new HashMap<>(box);
                    tile.put("from", vector(min[0], min[1], min[2]));
                    tile.put("to", vector(max[0], max[1], max[2]));
                    tile.put("faces", Map.of(side.getName(), cubeUv(face.get("texture"), max[u] - min[u], max[v] - min[v])));
                    elements.add(tile);
                }
            }
        }
        if (!faces.isEmpty()) {
            var result = new HashMap<>(box);
            result.put("faces", faces);
            elements.add(result);
        }
    }

    private static double[] coordinates(Object vertex) {
        var coordinates = (List<?>) vertex;
        return new double[]{((Number) coordinates.get(0)).doubleValue(), ((Number) coordinates.get(1)).doubleValue(),
            ((Number) coordinates.get(2)).doubleValue()};
    }

    private static Map<String, Object> cubeUv(Object texture, double width, double height) {
        return Map.of("texture", texture, "uv", List.of(0, 0, round(width), round(height)));
    }

    private static Map<String, Object> rotated(double x1, double y1, double z1, double x2, double y2, double z2,
                                                String texture, double x, double y, double z, double yaw, double pitch) {
        Map<String, Object> box = cube(x1, y1, z1, x2, y2, z2, texture);
        box.put("rotation", Map.of("origin", vector(x, y, z), "x", round(pitch), "y", round(yaw)));
        return box;
    }

    private static List<Double> vector(double x, double y, double z) { return List.of(round(x), round(y), round(z)); }

    private static double round(double number) { return Math.round(number * 1000) / 1000.0; }

    private void write(String path, Object value) throws IOException {
        writeText(path, JSON.toJson(value) + "\n");
    }

    private void writeText(String path, String text) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private void texture(String path, int color, int size) throws IOException {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int difference = path.equals("block/creosote")
                    ? (y % 4) * 4 - 6 + Math.floorMod(x / 3 * 23 ^ (y % 4) * 59, 7) - 3
                    : path.equals("block/signal_cabin_panel") ? (x % 4 == 0 ? 16 : x % 4 == 3 ? -17 : 0)
                        + Math.floorMod(x * 13 ^ y * 11, 5) - 2
                    : paintNoise(x, y);
                int r = Math.clamp((color >> 16) + difference, 0, 255);
                int g = Math.clamp(((color >> 8) & 255) + difference, 0, 255);
                int b = Math.clamp((color & 255) + difference, 0, 255);
                image.setRGB(x, y, 0xff000000 | r << 16 | g << 8 | b);
            }
        }
        saveImage(path, image);
    }

    private void saveImage(String path, BufferedImage image) throws IOException {
        if ((path.startsWith("block/") || path.startsWith("item/")) && ((image.getWidth() | image.getHeight()) & 15) != 0) {
            throw new IOException("Texture " + path + " needs dimensions divisible by 16 for mip level 4");
        }
        Path file = root.resolve("assets/trainmod/textures/" + path + ".png");
        Files.createDirectories(file.getParent());
        ImageIO.write(image, "png", file.toFile());
    }
}
