package org.ja4.trainmod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import org.jspecify.annotations.Nullable;

final class TrackWork {
    static final int BORE_CUT_WIDTH = 3;
    static final int BORE_CUT_HEIGHT = 4;
    private static final int RAILS_PER_BATCH = TrackMaterials.railsFor(TrackGeometry.Kind.STRAIGHT);
    private static final int GUARD_RAILS = TrackMaterials.railsFor(TrackGeometry.Kind.BRIDGE_STRAIGHT) - RAILS_PER_BATCH;
    static final int BALLAST_DEPTH = 4;
    static final int BALLAST_PORTIONS = 8;

    private TrackWork() {}

    record Issue(String key, Object[] details, @Nullable BlockPos site) {
        Issue(String key, Object... details) { this(key, details, null); }

        Component message() { return Component.translatable("message.trainmod." + key, details); }
    }

    static Issue at(String key, BlockPos pos, Object... reason) {
        Object[] details = new Object[reason.length + 1];
        details[0] = pos.toShortString();
        System.arraycopy(reason, 0, details, 1, reason.length);
        return new Issue(key, details, pos);
    }

    static Issue extendIfNeeded(ServerLevel level, ServerPlayer driver, TrainVehicle bore,
                                 RailNetwork.Position position, double travel, List<TrainVehicle> trailing) {
        Vec3 start = position.point();
        Vec3 facing = position.tangent();
        boolean diagonal = Math.abs(facing.x * facing.z) > 0.1;
        double nose = bore.kind.length / 2.0 + (diagonal ? 0.70 : 0.24);
        if (!level.getEntitiesOfClass(BufferStop.Mounted.class, AABB.ofSize(start, 8, 3, 8), stop -> {
            Vec3 offset = stop.position().subtract(start);
            double ahead = offset.dot(facing);
            return ahead >= 0 && ahead <= nose + travel && offset.subtract(facing.scale(ahead)).lengthSqr() < 0.36;
        }).isEmpty()) {
            return new Issue("buffer_reached");
        }
        double remaining = nose + travel;
        var heading = facing;
        var blockedTrack = new LinkedHashSet<BlockPos>();
        var tail = RailNetwork.advance(level, position, -bore.kind.length / 2);
        if (tail != null && tail.rail().levelStraight() && tail.tangent().dot(heading) > 0.999) {
            int dx = (int) Math.round(heading.x), dz = (int) Math.round(heading.z);
            var cell = tail.trackCell();
            if (cell != null && sliceNeedsCut(level, cell, dx, dz)) blockedTrack.add(cell);
            RailNetwork.crossesNewCell(level, tail, bore.kind.length / 2, passed -> {
                if (sliceNeedsCut(level, passed, dx, dz)) blockedTrack.add(passed);
                return false;
            });
        }
        while (true) {
            var rail = position.rail();
            boolean end = position.forward() > 0;
            double distance = end ? rail.path().length - position.distance() : position.distance();
            Vec3 exit = rail.path().tangent(end ? rail.path().length : 0).scale(position.forward());
            double lookAhead = position.distance() + position.forward() * Math.min(remaining, distance);
            if (rail.blocks(position.distance(), lookAhead)) return new Issue("buffer_reached");
            if (rail.levelStraight() && exit.dot(heading) > 0.999) {
                collectBlockedTrack(level, position, lookAhead, blockedTrack);
            } else if (!rail.levelStraight()) {
                var issue = CurvedTrackPlans.clearExisting(level, driver, bore, position, lookAhead, trailing);
                if (issue != null) return issue;
            }
            if (distance > remaining) return clearTrack(level, driver, bore, heading, blockedTrack, trailing);
            remaining -= distance;
            RailNetwork.Position connected = RailNetwork.next(level, rail, end);
            if (connected == null) {
                if (!rail.open(end)) return new Issue("bore_heading");
                var plan = CurvedTrackPlans.connected(level, rail, end);
                if (plan != null) {
                    var issue = clearTrack(level, driver, bore, heading, blockedTrack, trailing);
                    return issue != null ? issue : CurvedTrackPlans.build(level, driver, bore, plan, trailing);
                }
                // A finished curve or grade can feed the next cut at its level exit.
                if (exit.dot(heading) < 0.999 || Math.abs(rail.end(end).y - start.y) > 0.001) {
                    var issue = clearTrack(level, driver, bore, heading, blockedTrack, trailing);
                    if (issue != null) return issue;
                    blockedTrack.clear();
                }
                heading = exit;
                if (Math.abs(heading.y) > 1e-5 || Math.abs(heading.x) > 1e-5 && Math.abs(heading.z) > 1e-5
                    && Math.abs(Math.abs(heading.x) - Math.abs(heading.z)) > 1e-5) return new Issue("bore_heading");
                return cutAhead(level, driver, bore, rail, end, heading, remaining, nose, blockedTrack, trailing);
            }
            if (connected.tangent().dot(heading) < 0.999 || Math.abs(connected.point().y - start.y) > 0.001) {
                var issue = clearTrack(level, driver, bore, heading, blockedTrack, trailing);
                if (issue != null) return issue;
                heading = connected.tangent();
                blockedTrack.clear();
            }
            position = connected;
        }
    }

    private static void collectBlockedTrack(ServerLevel level, RailNetwork.Position position, double to, Set<BlockPos> centers) {
        int dx = (int) Math.round(position.tangent().x), dz = (int) Math.round(position.tangent().z);
        var first = position.trackCell();
        if (first != null && sliceNeedsCut(level, first, dx, dz)) centers.add(first);
        position.rail().crosses(position.distance(), to, cell -> {
            if (sliceNeedsCut(level, cell, dx, dz)) centers.add(cell);
            return false;
        });
    }

    private static boolean sliceNeedsCut(ServerLevel level, BlockPos center, int dx, int dz) {
        return slice(center, dx, dz).stream().anyMatch(base -> {
            if (BoreLining.roofLava(level, base.above(BORE_CUT_HEIGHT))) return true;
            for (int y = 0; y < BORE_CUT_HEIGHT; y++) {
                if (needsExistingCut(level, base.above(y))) return true;
            }
            return false;
        });
    }

    static boolean needsExistingCut(ServerLevel level, BlockPos cell) {
        if (!level.isInWorldBounds(cell) || !level.isLoaded(cell)) return false;
        if (BoreLining.hazard(level, cell)) return true;
        var state = level.getBlockState(cell);
        return !state.isAir() && !installedRailwork(level, cell, state) && !state.getCollisionShape(level, cell).isEmpty();
    }

    static boolean installedRailwork(ServerLevel level, BlockPos cell, BlockState state) {
        return RailNetwork.isRail(state) || RailNetwork.isRail(level.getBlockState(cell.above()))
            || BridgeBlock.supportsRail(state) || state.getBlock() instanceof UnderdeckTruss
            || state.getBlock() instanceof CrossingDeck || state.getBlock() instanceof Turntable
            || state.is(Trainmod.BALLAST.get());
    }

    private static Issue cutAhead(ServerLevel level, ServerPlayer driver, TrainVehicle bore, RailNetwork.Rail approach,
                                  boolean end, Vec3 heading, double remaining, double nose, Set<BlockPos> blockedTrack,
                                  List<TrainVehicle> trailing) {
        Vec3 port = approach.end(end);
        BlockPos next = BlockPos.containing(port.add(heading.scale(0.15)));
        if (!level.isLoaded(next)) return at("bore_unloaded", next);
        if (TrackBlock.broken(level.getBlockState(next)) || level.getBlockState(next).is(Trainmod.BUFFER_STOP.get())) {
            return new Issue("buffer_reached");
        }
        if (RailNetwork.isRail(level.getBlockState(next)) || Turntable.occupiesTrackCell(level, next)) {
            return at("bore_misaligned", next);
        }
        int dx = (int) Math.round(heading.x), dz = (int) Math.round(heading.z);
        double spacing = dx != 0 && dz != 0 ? Math.sqrt(2) : 1;
        int faces = 1 + (int) Math.floor(remaining / spacing);
        // Feed the rail under the machine. On curves and grades, establish the join before the bore reaches the port.
        double feedOffset = approach.levelStraight() ? TrackGeometry.origin(next).subtract(port).dot(heading) : 0;
        boolean lay = feedOffset + nose - remaining <= 0.32;
        var centers = new LinkedHashSet<>(blockedTrack);
        for (int face = 0; face < faces; face++) {
            BlockPos center = next.offset(face * dx, 0, face * dz);
            if (face > 0 && RailNetwork.isRail(level.getBlockState(center))) break;
            centers.add(center);
        }
        Set<BlockPos> existing = new HashSet<>(blockedTrack);
        existing.addAll(approach.cells());
        return excavate(level, driver, bore, next, heading, centers, existing, lay, trailing);
    }

    private static Issue clearTrack(ServerLevel level, ServerPlayer driver, TrainVehicle bore, Vec3 heading,
                                   Set<BlockPos> blockedTrack, List<TrainVehicle> trailing) {
        if (blockedTrack.isEmpty()) return null;
        return excavate(level, driver, bore, blockedTrack.iterator().next(), heading, blockedTrack, blockedTrack, false, trailing);
    }

    private static Issue excavate(ServerLevel level, ServerPlayer driver, TrainVehicle bore, BlockPos next,
                                  Vec3 heading, Set<BlockPos> centers, Set<BlockPos> existingRails,
                                  boolean lay, List<TrainVehicle> trailing) {
        int dx = (int) Math.round(heading.x), dz = (int) Math.round(heading.z);
        int rotation = RailwayBlocks.Ballast.heading((float) Math.toDegrees(Math.atan2(-heading.x, heading.z)));
        BlockState existingRoadbed = level.getBlockState(next.below());
        boolean needsStone = lay && (existingRoadbed.is(Culvert.STREAMS) || clearableVegetation(existingRoadbed)
            || !TrackBlock.supported(level, next));
        boolean bridge = bridgeFoundation(existingRoadbed);
        var trackKind = bridge ? TrackGeometry.Kind.BRIDGE_STRAIGHT : TrackGeometry.Kind.UNBALLASTED_STRAIGHT;
        List<SimpleContainer> gondolas = trailing.stream().map(car -> car.cargo).toList();
        var inventory = new WorkCargo();
        boolean usesSupplies = !driver.hasInfiniteMaterials();
        int trackBlocks = lay && usesSupplies ? 1 : 0;
        var supplyCargo = bore.boreSupplyCargo(level, gondolas);
        if (trackBlocks > 0) {
            var issue = stageBoreTrack(bore, supplyCargo, inventory, trackBlocks, bridge ? GUARD_RAILS : 0);
            if (issue != null) return issue;
            if (needsStone && !inventory.supply(bore.supplies, TrainVehicle.STONE_SUPPLY, supplyCargo, Items.COBBLESTONE, 1)) {
                return new Issue("bore_need_stone");
            }
        }
        Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
        if (needsStone) changes.put(next.below(), Blocks.COBBLESTONE.defaultBlockState());
        Set<BlockPos> cut = new LinkedHashSet<>();
        Set<BlockPos> protectedFloors = new HashSet<>();
        for (BlockPos rail : existingRails) protectedFloors.add(rail.below());
        protectedFloors.add(next.below());
        Map<BlockPos, Integer> wet = new LinkedHashMap<>();
        Set<BlockPos> continuation = new HashSet<>();
        Set<BlockPos> railFloors = new HashSet<>();
        for (BlockPos center : centers) {
            List<BlockPos> face = slice(center, dx, dz);
            var clearance = new ArrayList<BlockPos>(face.size() * BORE_CUT_HEIGHT);
            for (BlockPos base : face) {
                for (int height = 0; height < BORE_CUT_HEIGHT; height++) clearance.add(base.above(height));
            }
            for (BlockPos cell : clearance) {
                if (!level.isInWorldBounds(cell)) return at("bore_world_limit", cell);
                if (!level.isLoaded(cell)) return at("bore_unloaded", cell);
                var old = level.getBlockState(cell);
                boolean retain = existingRails.contains(cell) || protectedFloors.contains(cell)
                    || existingRails.contains(center) && installedRailwork(level, cell, old);
                if (retain) {
                    protectedFloors.add(cell);
                    cut.remove(cell);
                    changes.put(cell, old);
                } else {
                    cut.add(cell);
                    changes.put(cell, Blocks.AIR.defaultBlockState());
                }
            }
            for (int offset = -2; offset <= 2; offset++) {
                var ahead = center.offset(offset * dx, 0, offset * dz);
                for (BlockPos base : slice(ahead, dx, dz)) {
                    for (int height = 0; height < BORE_CUT_HEIGHT; height++) continuation.add(base.above(height));
                }
            }
            if (clearance.stream().noneMatch(cell -> BoreLining.wet(level, cell))) continue;
            railFloors.add(center.below());
            int row = dx == 0 ? center.getZ() : center.getX();
            for (BlockPos cell : clearance) wet.putIfAbsent(cell, row);
        }
        if (lay) changes.put(next, Trainmod.TRACK.get(trackKind).get().segment(rotation, true, 0));
        var lining = BoreLining.seal(level, cut, wet, continuation, railFloors, changes);
        if (usesSupplies) {
            var issue = BoreLining.supply(bore, supplyCargo, inventory, lining, changes);
            if (issue != null) return issue;
        }
        List<SimpleContainer> cargo = new ArrayList<>(gondolas);
        cargo.add(bore.cargo);
        cargo.add(bore.overflow);
        return finishExcavation(level, driver, bore, next, cut, changes, inventory, cargo, protectedFloors, trackBlocks);
    }

    static @Nullable Issue stageBoreTrack(TrainVehicle bore, List<SimpleContainer> cargo, WorkCargo inventory,
                                          int blocks, int guardRails) {
        int batches = Math.ceilDiv(blocks - bore.boreTrackCredit(), TrackMaterials.STRAIGHT_YIELD);
        int rails = batches * RAILS_PER_BATCH + guardRails;
        if (!inventory.supply(bore.supplies, TrainVehicle.RAIL_SUPPLY, cargo, Trainmod.RAIL.get(), rails)) {
            return new Issue("bore_need_rail", rails);
        }
        if (!inventory.supply(bore.supplies, TrainVehicle.TIE_SUPPLY, cargo, Trainmod.TIE_BUNDLE.get(), batches)) {
            return new Issue("bore_need_ties");
        }
        return null;
    }

    static Issue finishExcavation(ServerLevel level, ServerPlayer driver, TrainVehicle bore, BlockPos next,
                                  Set<BlockPos> cut, Map<BlockPos, BlockState> changes, WorkCargo inventory,
                                  List<SimpleContainer> cargo, Set<BlockPos> protectedFloors, int trackBlocks) {
        for (BlockPos cell : List.copyOf(changes.keySet())) {
            if (!level.isInWorldBounds(cell)) return at("bore_world_limit", cell);
            if (!level.isLoaded(cell)) return at("bore_unloaded", cell);
            clearVegetation(level, cell, changes);
        }
        var logs = new LinkedHashSet<BlockPos>();
        var cutLogs = changes.entrySet().stream()
            .filter(entry -> level.getBlockState(entry.getKey()) != entry.getValue() && ConnectedLogs.isLog(level, entry.getKey()))
            .map(Map.Entry::getKey).toList();
        BlockPos foundation = next.below();
        if (!ConnectedLogs.follow(level, cutLogs, pos -> !protectedFloors.contains(pos), logs)) {
            return at("bore_too_many_logs", next);
        }
        logs.forEach(pos -> changes.putIfAbsent(pos, Blocks.AIR.defaultBlockState()));
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        changes.entrySet().removeIf(entry -> level.getBlockState(entry.getKey()) == entry.getValue());
        if (changes.isEmpty()) return null;
        for (var entry : changes.entrySet()) {
            BlockPos cell = entry.getKey();
            if (!level.isInWorldBounds(cell)) return at("bore_world_limit", cell);
            if (!level.isLoaded(cell)) return at("bore_unloaded", cell);
            if (!level.mayInteract(driver, cell) || driver.blockActionRestricted(level, cell, driver.gameMode())) {
                return at("bore_protected", cell);
            }
            BlockState old = level.getBlockState(cell);
            if ((!entry.getValue().isAir() && !cell.equals(foundation)) || cut.contains(cell) && !openFluid(old)) {
                Issue obstruction = faceObstruction(level, driver, bore, cell);
                if (obstruction != null) return obstruction;
            }
            if (old.isAir() || openFluid(old) && !clearableVegetation(old)) continue;
            if (TrackBlock.broken(old) || old.is(Trainmod.BUFFER_STOP.get())) return new Issue("buffer_reached");
            if (RailNetwork.isRail(old) || logs.contains(cell) && ConnectedLogs.supportsTrack(level, cell)) {
                return at("bore_track_in_cut", cell);
            }
            boolean stream = old.is(Culvert.STREAMS);
            if ((old.hasBlockEntity() && !Culvert.streamBlockEntity(old))
                || old.getBlock() instanceof CargoStation) {
                return at("bore_block_entity", cell, old.getBlock().getName());
            }
            if (old.getDestroySpeed(level, cell) < 0) return at("bore_unbreakable", cell, old.getBlock().getName());
            if (!mayBreak(level, driver, cell, old)) return at("bore_protected", cell);
            if (stream || clearableVegetation(old)) continue;
            for (ItemStack drop : Block.getDrops(old, level, cell, null, driver, logs.contains(cell) ? axe : pickaxe)) {
                if (!inventory.collect(cargo, drop)) return at("bore_full", next, drop.getHoverName());
            }
        }
        if (!apply(level, driver, changes, level.getBlockState(foundation))) return at("bore_place_denied", next);
        inventory.commit();
        bore.spendBoreTrackCredit(trackBlocks);
        bore.markBoreCut();
        return null;
    }

    private static Issue faceObstruction(ServerLevel level, ServerPlayer driver, TrainVehicle bore, BlockPos cell) {
        AABB box = new AABB(cell);
        var players = level.getEntitiesOfClass(ServerPlayer.class, box, player -> player != driver && !player.isSpectator());
        if (!players.isEmpty()) return at("bore_entity", cell, players.getFirst().getDisplayName());
        var cars = level.getEntitiesOfClass(TrainVehicle.class, box, car -> car != bore);
        if (!cars.isEmpty()) return at("bore_entity", cell, cars.getFirst().getDisplayName());
        var carts = level.getEntitiesOfClass(AbstractMinecart.class, box);
        if (!carts.isEmpty()) return at("bore_entity", cell, carts.getFirst().getDisplayName());
        return level.getEntitiesOfClass(BufferStop.Mounted.class, box).isEmpty() ? null : new Issue("buffer_reached");
    }

    private static List<BlockPos> slice(BlockPos center, int dx, int dz) {
        int halfWidth = BORE_CUT_WIDTH / 2;
        BlockPos low = center.offset(-dz * halfWidth, 0, dx * halfWidth);
        BlockPos high = center.offset(dz * halfWidth, 0, -dx * halfWidth);
        if (dx == 0 || dz == 0) return List.of(low, center, high);
        // Clear the slivers at the diagonal corners, including the shoulders just behind the face.
        return List.of(center, low, high, center.offset(-dx, 0, 0), center.offset(dx, 0, 0),
            center.offset(0, 0, -dz), center.offset(0, 0, dz),
            center.offset(-2 * dx, 0, 0), center.offset(0, 0, -2 * dz));
    }

    static boolean mayBreak(ServerLevel level, ServerPlayer actor, BlockPos pos, BlockState state) {
        return !state.is(Blocks.BEDROCK) && level.mayInteract(actor, pos) && !actor.blockActionRestricted(level, pos, actor.gameMode())
            && !NeoForge.EVENT_BUS.post(new BreakBlockEvent(level, pos, state, actor)).isCanceled();
    }

    static boolean damage(ServerLevel level, @Nullable ServerPlayer driver, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!TrackBlock.unballasted(state)) return false;
        var actor = driver != null ? driver : net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        if (!mayBreak(level, actor, pos, state)) return false;
        if (!level.setBlockAndUpdate(pos, state.setValue(TrackBlock.CONDITION, TrackBlock.Condition.BROKEN))) return false;
        level.levelEvent(2001, pos, Block.getId(state));
        return true;
    }

    static int ballast(ServerLevel level, ServerPlayer driver, BlockPos below, int portions, TrainVehicle.BallastMode mode,
                       List<SimpleContainer> cargo) {
        return ballast(level, driver, below, portions, mode, cargo, true);
    }

    static int ballast(ServerLevel level, ServerPlayer driver, BlockPos below, int portions, TrainVehicle.BallastMode mode,
                       List<SimpleContainer> cargo, boolean uphill) {
        BlockPos above = below.above();
        BlockState state = level.getBlockState(above);
        mode = mode.forLevel(level);
        boolean nether = mode == TrainVehicle.BallastMode.NETHER;
        if (!(state.getBlock() instanceof TrackBlock track) || TrackBlock.broken(state)
            || CargoStation.Track.ballastFree(state)) return 0;
        int crestWidth = mode == TrainVehicle.BallastMode.WIDE ? 1 : 0;
        Set<BlockPos> clearance = mode == TrainVehicle.BallastMode.TRACK_ONLY ? Set.of()
            : FlyoverWork.lowerClearance(level, above, BALLAST_DEPTH + crestWidth + 1);
        FlyoverWork.reclaimSpill(level, driver, above, clearance, cargo);
        if (track.kind == TrackGeometry.Kind.BRIDGE_STRAIGHT || bridgeFoundation(level.getBlockState(below))) return 0;
        var rails = RailNetwork.physicalRailsAt(level, above);
        if (rails.isEmpty()) return 0;
        int used = 0;
        if (portions > 0 && (TrackBlock.unballasted(state) || nether && !TrackBlock.netherBallasted(state))) {
            if (!canWorkAt(level, driver, above)) return 0;
            BlockState finished = track.kind == TrackGeometry.Kind.UNBALLASTED_STRAIGHT
                ? Trainmod.TRACK.get(TrackGeometry.Kind.STRAIGHT).get().segment(
                    state.getValue(TrackBlock.ROTATION), state.getValue(TrackBlock.HAND) == ChestType.LEFT, 0)
                : state;
            finished = finished.setValue(TrackBlock.CONDITION, nether ? TrackBlock.Condition.NETHER_BALLASTED : TrackBlock.Condition.BALLASTED);
            if (!apply(level, driver, Map.of(above, finished), level.getBlockState(below))) return 0;
            used++;
        }
        var shape = track.shape(state);
        BlockPos cell = above.subtract(rails.getFirst().root());
        var headings = ballastHeadings(shape, cell);
        if (headings.stream().anyMatch(heading -> BridgeFlag.find(level, above,
            new BridgeAlignment(Vec3.directionFromRotation(0, heading * 22.5f))) != null)) return used;
        if (mode == TrainVehicle.BallastMode.TRACK_ONLY) return used;
        var flyovers = new LinkedHashSet<FlyoverWork.Site>();
        for (int heading : headings) {
            var along = new BridgeAlignment(Vec3.directionFromRotation(0, heading * 22.5f));
            flyovers.addAll(FlyoverWork.near(level, above, along, crestWidth));
        }
        var passages = List.copyOf(flyovers);
        for (var flyover : passages) FlyoverWork.build(level, driver, flyover, cargo);
        if (nether) {
            if (netherRoadbed(level, driver, below, headings, cargo, passages, clearance) && used == 0) {
                playBallastSound(level, driver, below);
            }
            return used;
        }
        for (int heading : headings) {
            var alignment = new BridgeAlignment(Vec3.directionFromRotation(0, heading * 22.5f));
            var marker = BridgeFlag.culvertMarker(level, above, alignment);
            if (marker == null || !passages.isEmpty() || !clearance.isEmpty()) continue;
            int footing = Culvert.buildFlagged(level, driver, below, alignment, marker, crestWidth,
                (portions - used) / BALLAST_PORTIONS, cargo);
            if (footing < 0) return used;
            used += footing * BALLAST_PORTIONS;
        }
        if (passages.isEmpty() && clearance.isEmpty() && uphill && level.dimension() == Level.OVERWORLD && above.getY() > 63) {
            for (int heading : headings) {
                Vec3 direction = Vec3.directionFromRotation(0, heading * 22.5f);
                UphillEmbankment.build(level, driver, above, (int) Math.round(direction.x),
                    (int) Math.round(direction.z), cargo);
            }
        }
        int blocks = (portions - used) / BALLAST_PORTIONS;
        if (blocks == 0 && !finishedRoadbed(level.getBlockState(below))) return used;
        int placed = 0;
        for (int heading : headings) {
            placed += ballastRoadbed(level, driver, below, heading, crestWidth, blocks - placed, cargo, passages, clearance);
        }
        return used + BALLAST_PORTIONS * placed;
    }

    private static boolean netherRoadbed(ServerLevel level, ServerPlayer actor, BlockPos center, Set<Integer> headings,
                                         List<SimpleContainer> cargo, List<FlyoverWork.Site> passages, Set<BlockPos> clearance) {
        var core = level.getBlockState(center);
        boolean anchored = TrackBlock.supported(level, center) || TrackBlock.supported(level, center.above())
            && !temporaryRoadbed(level, center) && !core.is(Trainmod.BALLAST.get());
        if (!anchored) return false;
        var row = new LinkedHashSet<BlockPos>();
        row.add(center);
        for (int rotation : headings) {
            Vec3 heading = Vec3.directionFromRotation(0, rotation * 22.5f);
            int dx = (int) Math.round(-heading.z), dz = (int) Math.round(heading.x);
            for (int side : new int[]{-1, 1}) row.add(slopeCell(center, dx, dz, side, dx != 0 && dz != 0));
        }
        boolean changed = false;
        for (BlockPos pos : row) {
            if (!canWorkAt(level, actor, pos) || workerInWay(level, pos) || clearance.contains(pos)
                || FlyoverWork.protectedBy(passages, pos)) continue;
            var old = level.getBlockState(pos);
            if (old.is(Blocks.NETHERRACK) || bridgeFoundation(old)
                || !pos.equals(center) && !ballastOpen(level.getBlockState(pos.above()))) continue;
            boolean soil = ballastFloor(old) || old.is(Trainmod.BALLAST.get());
            if (!soil && !ballastOpen(old)) continue;
            var stock = new WorkCargo();
            if (!stock.supply(cargo, Items.NETHERRACK, 1)) break;
            if (layBallast(level, actor, pos, Blocks.NETHERRACK.defaultBlockState(), cargo, soil, stock)) changed = true;
        }
        return changed;
    }

    private static Set<Integer> ballastHeadings(TrackGeometry.Shape shape, BlockPos cell) {
        Set<Integer> headings = new LinkedHashSet<>();
        for (var section : TrackEnds.sections(shape, cell)) {
            var path = shape.routes().get(section.route());
            // Use both sides of a turn when it changes direction inside this block.
            double inset = Math.min(1e-5, (section.end() - section.start()) / 2);
            for (double at : new double[]{section.start() + inset, section.end() - inset}) {
                Vec3 tangent = path.tangent(at);
                int heading = RailwayBlocks.Ballast.heading((float) Math.toDegrees(Math.atan2(-tangent.x, tangent.z)));
                headings.add(heading & 7);
            }
        }
        return headings;
    }

    static void playBallastSound(ServerLevel level, ServerPlayer actor, BlockPos pos) {
        var state = level.getBlockState(pos);
        var soundState = state.is(Blocks.NETHERRACK) || TrackBlock.netherBallasted(state)
            ? Blocks.NETHERRACK.defaultBlockState() : Trainmod.BALLAST.get().defaultBlockState();
        var sound = soundState.getSounds(level, pos, actor);
        sound.placeSound().ifPresent(event -> level.playSound(null, pos, event,
            net.minecraft.sounds.SoundSource.BLOCKS, (sound.volume() + 1) / 2, sound.pitch() * 0.8f));
    }

    private static boolean bridgeFoundation(BlockState state) {
        return BridgeWork.masonry(state) || BridgeBlock.supportsRail(state);
    }

    private static boolean replaceRoadbed(ServerLevel level, ServerPlayer driver, BlockPos pos, BlockState ballast,
                                          List<SimpleContainer> cargo) {
        if (!canWorkAt(level, driver, pos)) return false;
        BlockState old = level.getBlockState(pos);
        boolean replacesSoil = ballastFloor(old);
        boolean convertsBallast = old.is(Trainmod.BALLAST.get()) && Culvert.aboveStreamBed(level, pos);
        if (workerInWay(level, pos)
            || !replacesSoil && !convertsBallast
                && (!ballastOpen(old) || clearableVegetation(level.getBlockState(pos.below())) || !TrackBlock.supported(level, pos))) {
            return false;
        }
        return layBallast(level, driver, pos, ballast, cargo, replacesSoil);
    }

    private static boolean layBallast(ServerLevel level, ServerPlayer actor, BlockPos pos, BlockState ballast,
                                      List<SimpleContainer> cargo, boolean clearSurface) {
        return layBallast(level, actor, pos, ballast, cargo, clearSurface, new WorkCargo());
    }

    private static boolean layBallast(ServerLevel level, ServerPlayer actor, BlockPos pos, BlockState ballast,
                                      List<SimpleContainer> cargo, boolean clearSurface, WorkCargo inventory) {
        if (BridgeFlag.protectsColumn(level, pos)) return false;
        BlockPos floor = pos.below();
        if (level.getBlockState(floor).is(Culvert.STREAM_BEDS)) {
            if (!ballast.is(Trainmod.BALLAST.get())) return false;
            var alignment = new BridgeAlignment(Vec3.directionFromRotation(0, ballast.getValue(TrackBlock.ROTATION) * 22.5f));
            var axis = Culvert.streamAxis(level, floor, alignment.across().getAxis());
            if (axis == null || !inventory.supply(cargo, Trainmod.CULVERT.get(), 1)) return false;
            ballast = Culvert.section(level, pos, axis);
            if (!level.isUnobstructed(ballast, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())) return false;
        } else if (Culvert.clearsBallast(level, pos)) return false;
        if (!clearSurface && level.getBlockState(pos).isAir()) {
            if (!apply(level, actor, Map.of(pos, ballast), level.getBlockState(floor))) return false;
            inventory.commit();
            return true;
        }
        Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
        changes.put(pos, ballast);
        clearVegetation(level, pos, changes);
        if (clearSurface) clearVegetation(level, pos.above(), changes);
        var vegetationDrops = new ArrayList<ItemStack>();
        for (BlockPos cell : changes.keySet()) {
            BlockState old = level.getBlockState(cell);
            if (old.isAir() || openFluid(old) && !clearableVegetation(old)) continue;
            if (!mayBreak(level, actor, cell, old)) return false;
            var drops = Block.getDrops(old, level, cell, null, actor, excavationPickaxe(old));
            if (clearableVegetation(old)) {
                vegetationDrops.addAll(drops);
                continue;
            }
            for (ItemStack drop : drops) {
                if (!inventory.collect(cargo, drop)) return false;
            }
        }
        for (ItemStack drop : vegetationDrops) inventory.insert(cargo, drop);
        if (!apply(level, actor, changes, level.getBlockState(pos.below()))) return false;
        inventory.commit();
        return true;
    }

    static void clearVegetation(ServerLevel level, BlockPos pos, Map<BlockPos, BlockState> changes) {
        BlockState state = level.getBlockState(pos);
        if (!clearableVegetation(state)) return;
        changes.putIfAbsent(pos, state.getFluidState().createLegacyBlock());
        if (state.getBlock() instanceof DoublePlantBlock) {
            DoubleBlockHalf half = state.getValue(DoublePlantBlock.HALF);
            BlockPos other = half == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            BlockState otherState = level.getBlockState(other);
            if (otherState.is(state.getBlock()) && otherState.getValue(DoublePlantBlock.HALF) != half) {
                changes.putIfAbsent(other, otherState.getFluidState().createLegacyBlock());
            }
        }
    }

    static boolean clearableVegetation(BlockState state) {
        var block = state.getBlock();
        if (state.hasBlockEntity() || state.liquid() || state.is(BlockTags.LOGS) || block instanceof TicketBooth) return false;
        return block instanceof VegetationBlock || block instanceof GrowingPlantBlock || block instanceof HugeMushroomBlock
            || state.is(BlockTags.REPLACEABLE_BY_TREES) || state.is(BlockTags.FLOWERS) || state.is(BlockTags.CROPS)
            || state.is(BlockTags.LEAVES) || state.is(BlockTags.WART_BLOCKS) || state.is(BlockTags.CORALS) || state.is(BlockTags.WALL_CORALS)
            || state.is(Blocks.MOSS_CARPET) || state.is(Blocks.BAMBOO) || state.is(Blocks.BAMBOO_SAPLING)
            || state.is(Blocks.SUGAR_CANE) || state.is(Blocks.CACTUS) || state.is(Blocks.COCOA)
            || state.is(Blocks.BIG_DRIPLEAF) || state.is(Blocks.BIG_DRIPLEAF_STEM) || state.is(Blocks.CHORUS_PLANT)
            || state.is(Blocks.MANGROVE_ROOTS) || state.is(Blocks.MUDDY_MANGROVE_ROOTS)
            || state.is(Blocks.RESIN_CLUMP) || state.is(Blocks.SNOW);
    }

    static boolean ballastOpen(BlockState state) {
        return !state.is(Culvert.STREAM_FALLS)
            && (state.isAir() || clearableVegetation(state) || openFluid(state) && state.getFluidState().is(FluidTags.WATER));
    }

    static boolean openFluid(BlockState state) {
        return !state.getFluidState().isEmpty() && (state.liquid() || state.is(Blocks.BUBBLE_COLUMN)
            || clearableVegetation(state));
    }

    static boolean temporaryRoadbed(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        BlockState below = level.getBlockState(pos.below());
        return state.is(Blocks.COBBLESTONE) && (ballastOpen(below) || openFluid(below) || below.is(Trainmod.BALLAST.get()));
    }

    static boolean ballastSoil(BlockState state) {
        if (state.hasBlockEntity() || state.is(Culvert.STREAM_BEDS)) return false;
        return state.is(BlockTags.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.PODZOL) || state.is(Blocks.MYCELIUM)
            || state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.MUD)
            || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.BASE_STONE_NETHER)
            || state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.WARPED_NYLIUM)
            || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE);
    }

    static boolean ballastFloor(BlockState state) {
        return ballastSoil(state) || !state.hasBlockEntity() && state.is(Tags.BlockItems.ORES.block());
    }

    static ItemStack excavationPickaxe(BlockState state) {
        return new ItemStack(state.is(Tags.BlockItems.ORES.block()) ? Items.DIAMOND_PICKAXE : Items.IRON_PICKAXE);
    }

    private static int ballastRoadbed(ServerLevel level, ServerPlayer actor, BlockPos center, int rotation,
                                      int crestWidth, int limit, List<SimpleContainer> cargo, List<FlyoverWork.Site> passages,
                                      Set<BlockPos> clearance) {
        var material = Trainmod.BALLAST.get().defaultBlockState().setValue(TrackBlock.ROTATION, rotation);
        int placed = 0;
        var centerState = level.getBlockState(center);
        if (ballastOpen(centerState) || temporaryRoadbed(level, center) || centerState.is(Trainmod.BALLAST.get())) {
            // A bore may have left a cobblestone pad over a gap. Fill beneath it before adding a crest.
            int depth = ballastFooting(level, center);
            if (depth < 0 && !centerState.is(Trainmod.BALLAST.get())) return 0;
            for (int layer = depth - 1; layer >= 1 && placed < limit; layer--) {
                var pos = center.below(layer);
                var state = level.getBlockState(pos);
                if (finishedRoadbed(state) && !(state.is(Trainmod.BALLAST.get()) && Culvert.aboveStreamBed(level, pos))) continue;
                if (clearance.contains(pos) || FlyoverWork.protectedBy(passages, pos) || !replaceRoadbed(level, actor, pos, material, cargo)) return placed;
                placed += ballastCost(level, pos);
            }
        }
        if (placed < limit && !clearance.contains(center) && !FlyoverWork.protectedBy(passages, center)
            && replaceRoadbed(level, actor, center, material, cargo)) placed += ballastCost(level, center);
        if (!finishedRoadbed(level.getBlockState(center)) || !level.mayInteract(actor, center)) {
            return placed;
        }
        Vec3 heading = Vec3.directionFromRotation(0, rotation * 22.5f);
        int dx = (int) Math.round(-heading.z);
        int dz = (int) Math.round(heading.x);
        boolean diagonal = dx != 0 && dz != 0;
        if (passages.isEmpty() && clearance.isEmpty()) RetainingEmbankment.build(level, actor, center, dx, dz, crestWidth, cargo);
        if (placed == limit) return placed;
        var along = new BridgeAlignment(heading);
        int reach = BALLAST_DEPTH + crestWidth + 1;
        var boundary = new BallastBoundary(center, along, bridgeBoundary(level, center.above(), along.opposite(), reach),
            bridgeBoundary(level, center.above(), along, reach), passages, clearance);
        Set<BlockPos> reached = new HashSet<>();
        reached.add(center);
        var pendingCrest = new ArrayList<BlockPos>(2);
        placed += formCrest(level, actor, center, material, dx, dz, diagonal, crestWidth, boundary, reached,
            pendingCrest, limit - placed, cargo);
        if (placed == limit) return placed;
        // The crest can spill down on any side, including along the track at its ends.
        for (var crest : List.copyOf(reached)) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var edge = crest.relative(side);
                if (boundary.allows(edge) && ballastCanReach(level, actor, edge)) reached.add(edge);
            }
        }
        var layers = new ArrayList<List<BlockPos>>();
        for (int depth = 1; depth <= BALLAST_DEPTH; depth++) {
            layers.add(traceBallastLayer(level, actor, center.below(depth), depth, crestWidth, boundary, reached));
        }

        // Settle from the lowest reachable layer up so each block has something to rest on.
        for (int depth = BALLAST_DEPTH; depth >= 1; depth--) {
            var base = center.below(depth);
            for (BlockPos pos : layers.get(depth - 1)) {
                if (placed == limit) return placed;
                if (placeShoulder(level, actor, pos, material, cargo)) placed += ballastCost(level, pos);
                extendCulvertMouth(level, actor, base, pos, depth + crestWidth, cargo);
            }
        }
        for (BlockPos shoulder : pendingCrest) {
            if (placed == limit) break;
            if (placeShoulder(level, actor, shoulder, material, cargo)) placed += ballastCost(level, shoulder);
        }
        extendCulvertMouth(level, actor, center, center, crestWidth, cargo);
        if (crestWidth > 0) {
            for (int side : new int[]{-1, 1}) {
                for (int step = 1; step <= (diagonal ? 2 : 1); step++) {
                    extendCulvertMouth(level, actor, center, slopeCell(center, dx, dz, step * side, diagonal), crestWidth, cargo);
                }
            }
        }
        return placed;
    }

    private record BallastBoundary(BlockPos center, BridgeAlignment along, int behind, int ahead,
                                   List<FlyoverWork.Site> passages, Set<BlockPos> clearance) {
        boolean allows(BlockPos pos) {
            int offset = (pos.getX() - center.getX()) * along.dx() + (pos.getZ() - center.getZ()) * along.dz();
            return offset > -behind && offset < ahead && !clearance.contains(pos) && !FlyoverWork.protectedBy(passages, pos);
        }
    }

    private static int bridgeBoundary(ServerLevel level, BlockPos track, BridgeAlignment direction, int reach) {
        for (int row = 1; row <= reach; row++) {
            var pos = direction.row(track, row);
            if (!level.isLoaded(pos)) break;
            var state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof TrackBlock rail)) continue;
            if (rail.kind != TrackGeometry.Kind.BRIDGE_STRAIGHT && !BridgeBlock.supportsRail(level.getBlockState(pos.below()))) continue;
            if (direction.matches(rail.shape(state).routes().getFirst().tangent(0))) {
                return row * (direction.diagonal() ? 2 : 1);
            }
        }
        return Integer.MAX_VALUE;
    }

    private static void extendCulvertMouth(ServerLevel level, ServerPlayer actor, BlockPos center, BlockPos pos, int radius,
                                           List<SimpleContainer> cargo) {
        var pipe = level.getBlockState(pos);
        if (!pipe.is(Trainmod.CULVERT.get()) || !level.getBlockState(pos.below()).is(Culvert.STREAM_BEDS)) return;
        for (var side : Direction.Plane.HORIZONTAL) {
            var end = pos.relative(side);
            if (side.getAxis() == pipe.getValue(Culvert.AXIS) && !withinSquare(center, end, radius)) {
                Culvert.extendStreamMouth(level, actor, end, pipe, cargo);
            }
        }
    }

    private static boolean finishedRoadbed(BlockState state) {
        return state.is(Trainmod.BALLAST.get()) || state.is(Trainmod.CULVERT.get());
    }

    private static int ballastCost(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(Trainmod.CULVERT.get()) ? 0 : 1;
    }

    private static int ballastFooting(ServerLevel level, BlockPos center) {
        for (int depth = 1; depth <= BALLAST_DEPTH + 1; depth++) {
            var pos = center.below(depth);
            if (!level.isLoaded(pos) || !level.isInsideBuildHeight(pos)) return -1;
            var state = level.getBlockState(pos);
            if (!state.is(Trainmod.BALLAST.get()) && !ballastOpen(state)) {
                return BridgeBlock.solidTop(level, pos) || BridgeBlock.supportsRail(state) ? depth : -1;
            }
        }
        return -1;
    }

    private static int formCrest(ServerLevel level, ServerPlayer actor, BlockPos center, BlockState material, int dx, int dz,
                                 boolean diagonal, int width, BallastBoundary boundary, Set<BlockPos> reached, List<BlockPos> pending, int limit,
                                 List<SimpleContainer> cargo) {
        int stepsPerBlock = diagonal ? 2 : 1;
        int edge = width * stepsPerBlock;
        int placed = 0;
        for (int side : new int[]{-1, 1}) {
            for (int step = 1; step <= edge; step++) {
                BlockPos pos = slopeCell(center, dx, dz, step * side, diagonal);
                if (!boundary.allows(pos) || !canWorkAt(level, actor, pos) || RailNetwork.isRail(level.getBlockState(pos.above()))) break;
                BlockState state = level.getBlockState(pos);
                BlockState above = level.getBlockState(pos.above());
                boolean open = ballastOpen(state);
                BlockPos outward = slopeCell(center, dx, dz, (step + 1) * side, diagonal);
                if (!open && !finishedRoadbed(state)
                    && (!ballastFloor(state) || !ballastOpen(above)
                        || !level.isLoaded(outward) || retainingWall(level, pos, outward)
                        || diagonal && (step & 1) != 0 && retainingWall(level, pos, pos.offset(dx * side, 0, 0)))) break;
                if (!finishedRoadbed(state) || state.is(Trainmod.BALLAST.get()) && Culvert.aboveStreamBed(level, pos)) {
                    if (placed < limit && replaceRoadbed(level, actor, pos, material, cargo)) placed += ballastCost(level, pos);
                    else if (open) pending.add(pos);
                    else break;
                }
                reached.add(pos);
            }
        }
        return placed;
    }

    private static List<BlockPos> traceBallastLayer(ServerLevel level, ServerPlayer actor, BlockPos center,
                                                     int depth, int crestWidth, BallastBoundary boundary, Set<BlockPos> reached) {
        int radius = depth + crestWidth;
        // A one-block lip can feed the next lower layer without adding to this layer's footprint.
        int reach = radius + (depth < BALLAST_DEPTH ? 1 : 0);
        var pending = new ArrayDeque<BlockPos>();
        var layer = new ArrayList<BlockPos>();
        for (int dz = -reach; dz <= reach; dz++) {
            for (int dx = -reach; dx <= reach; dx++) {
                var pos = center.offset(dx, 0, dz);
                if (reached.contains(pos.above()) && boundary.allows(pos)
                    && ballastCanReach(level, actor, pos) && reached.add(pos)) pending.addLast(pos);
            }
        }
        while (!pending.isEmpty()) {
            var pos = pending.removeFirst();
            if (withinSquare(center, pos, radius)) layer.add(pos);
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = pos.relative(side);
                if (withinSquare(center, next, reach) && boundary.allows(next) && !reached.contains(next) && ballastCanReach(level, actor, next)
                    && reached.add(next)) pending.addLast(next);
            }
        }
        layer.sort(Comparator.comparingInt(pos -> pos.distManhattan(center)));
        return layer;
    }

    private static boolean withinSquare(BlockPos center, BlockPos pos, int radius) {
        return Math.max(Math.abs(pos.getX() - center.getX()), Math.abs(pos.getZ() - center.getZ())) <= radius;
    }

    static BlockPos slopeCell(BlockPos center, int dx, int dz, int step, boolean diagonal) {
        if (!diagonal) return center.offset(step * dx, 0, step * dz);
        // The intermediate cell gives a face-connected path and prevents jumping a blocked diagonal corner.
        int x = (step + Integer.signum(step)) / 2;
        return center.offset(x * dx, 0, (step / 2) * dz);
    }

    static boolean canWorkAt(ServerLevel level, ServerPlayer actor, BlockPos pos) {
        return level.isInsideBuildHeight(pos) && level.isLoaded(pos) && level.mayInteract(actor, pos)
            && !CargoStation.Track.overRotaryPit(level, pos.above());
    }

    private static boolean ballastCanReach(ServerLevel level, ServerPlayer actor, BlockPos pos) {
        if (!canWorkAt(level, actor, pos)) return false;
        BlockState state = level.getBlockState(pos);
        return ballastOpen(state) || finishedRoadbed(state);
    }

    private static boolean retainingWall(ServerLevel level, BlockPos shoulder, BlockPos outward) {
        // A single foundation block can support an exposed shoulder. Preserve a continuous exposed wall face.
        return level.getBlockState(outward).isAir() && level.getBlockState(outward.below()).isAir()
            && level.getBlockState(outward.below(2)).isAir()
            && TrackBlock.supported(level, shoulder) && TrackBlock.supported(level, shoulder.below());
    }

    private static boolean placeShoulder(ServerLevel level, ServerPlayer actor, BlockPos pos, BlockState material,
                                         List<SimpleContainer> cargo) {
        if (!canWorkAt(level, actor, pos)
            || RailNetwork.isRail(level.getBlockState(pos.above())) || workerInWay(level, pos)) return false;
        var state = level.getBlockState(pos);
        if (state.is(Trainmod.BALLAST.get()) && Culvert.aboveStreamBed(level, pos)) {
            return layBallast(level, actor, pos, material, cargo, false);
        }
        if (!ballastOpen(state)) return false;
        BlockState ground = level.getBlockState(pos.below());
        return !clearableVegetation(ground) && ground.isFaceSturdy(level, pos.below(), Direction.UP)
            && level.isUnobstructed(material, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())
            && layBallast(level, actor, pos, material, cargo, false);
    }

    static boolean workerInWay(ServerLevel level, BlockPos pos) {
        return !level.getEntitiesOfClass(TreecuttersWorker.class, new AABB(pos), TreecuttersWorker::isAlive).isEmpty();
    }

    static boolean apply(ServerLevel level, ServerPlayer actor, Map<BlockPos, BlockState> changes, BlockState against) {
        List<BlockSnapshot> snapshots = new ArrayList<>();
        int quiet = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
        for (var entry : changes.entrySet()) {
            BlockPos pos = entry.getKey();
            var old = level.getBlockState(pos);
            if (old == entry.getValue()) {
                continue;
            }
            if (old.is(Blocks.BEDROCK)) {
                rollback(snapshots, quiet);
                return false;
            }
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos, quiet);
            if (!level.setBlock(pos, entry.getValue(), quiet)) {
                rollback(snapshots, quiet);
                return false;
            }
            snapshots.add(snapshot);
        }
        if (snapshots.isEmpty()) {
            return true;
        }
        BlockEvent.EntityPlaceEvent event = snapshots.size() == 1
            ? new BlockEvent.EntityPlaceEvent(snapshots.getFirst(), against, actor)
            : new BlockEvent.EntityMultiPlaceEvent(snapshots, against, actor);
        if (NeoForge.EVENT_BUS.post(event).isCanceled()) {
            rollback(snapshots, quiet);
            return false;
        }
        notifyChanges(level, snapshots);
        return true;
    }

    static boolean removeTrack(ServerLevel level, Map<BlockPos, BlockState> segments) {
        // Remove every segment before notifying neighbors, so callbacks can only claim the kit once.
        for (var entry : segments.entrySet()) {
            if (entry.getValue().is(Blocks.BEDROCK) || level.getBlockState(entry.getKey()) != entry.getValue()) return false;
        }
        List<BlockSnapshot> snapshots = new ArrayList<>();
        int quiet = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
        for (BlockPos pos : segments.keySet()) {
            var snapshot = BlockSnapshot.create(level.dimension(), level, pos, quiet);
            if (!level.setBlock(pos, Blocks.AIR.defaultBlockState(), quiet)) {
                rollback(snapshots, quiet);
                return false;
            }
            snapshots.add(snapshot);
        }
        notifyChanges(level, snapshots);
        return true;
    }

    private static void notifyChanges(ServerLevel level, List<BlockSnapshot> snapshots) {
        for (BlockSnapshot snapshot : snapshots) {
            BlockPos pos = snapshot.getPos();
            BlockState state = level.getBlockState(pos);
            BlockState old = snapshot.getState();
            level.markAndNotifyBlock(pos, level.getChunkAt(pos), old, state, Block.UPDATE_ALL, Block.UPDATE_LIMIT);
            if (state.getBlock() instanceof TrackBlock.Turnout turnout && turnout.panel(state) != null) {
                level.scheduleTick(pos, state.getBlock(), 1);
                RailwayBlocks.Stand.pointsChanged(level, pos);
            } else if (old.getBlock() instanceof TrackBlock.Turnout turnout && turnout.panel(old) != null) {
                RailwayBlocks.Stand.pointsChanged(level, pos);
            }
        }
    }

    private static void rollback(List<BlockSnapshot> snapshots, int flags) {
        for (BlockSnapshot snapshot : snapshots.reversed()) {
            snapshot.restore(flags);
        }
    }
}
