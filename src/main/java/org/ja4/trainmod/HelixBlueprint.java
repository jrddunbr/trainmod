package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

final class HelixBlueprint extends Item {
    static final String UP = "ascending_helix_blueprint";
    static final String DOWN = "descending_helix_blueprint";
    static final String UP_CLOCKWISE = "clockwise_ascending_helix_blueprint";
    static final String DOWN_COUNTERCLOCKWISE = "counterclockwise_descending_helix_blueprint";
    private static final TrackGeometry.Kind CURVE = TrackGeometry.Kind.CURVE_MEDIUM_GRADE;
    private static final int CURVE_COUNT = 8;
    private static final int RISE = CURVE_COUNT; // Each rising curve climbs one block.
    private static final int HEADROOM = 3;
    private static final Layout HELIX = layout();
    private final boolean descending;
    private final boolean mirrored;

    HelixBlueprint(Properties properties, boolean descending, boolean clockwise) {
        super(properties);
        this.descending = descending;
        mirrored = clockwise != descending;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("tooltip.trainmod.helix_blueprint", CURVE_COUNT).withStyle(ChatFormatting.GRAY));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
        var level = player.level();
        var clicked = context.getClickedPos();
        var direction = context.getHorizontalDirection();
        var entrance = level.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(context.getClickedFace());
        var existing = findHelix(level, clicked);
        if (existing != null) return extend(level, player, existing);
        var retained = new LinkedHashSet<BlockPos>();
        if (RailNetwork.isRail(level.getBlockState(clicked))) {
            Vec3 heading = Vec3.atLowerCornerOf(direction.getUnitVec3i());
            var port = RailNetwork.exposedPorts(level, clicked).stream()
                .filter(candidate -> horizontal(candidate.outward()).dot(heading) > 0.999)
                .min(Comparator.comparingDouble(candidate -> candidate.point().distanceToSqr(context.getClickLocation())))
                .orElse(null);
            if (port != null && TrackGeometry.origin(port.landing()).subtract(heading.scale(0.5))
                .distanceToSqr(port.point()) <= 1e-6) {
                entrance = port.landing();
                for (var rail : RailNetwork.physicalRailsAt(level, clicked)) {
                    for (var cell : rail.cells()) {
                        retained.add(cell);
                        retained.add(cell.below());
                    }
                }
            }
        }
        Direction uphill = descending ? direction.getOpposite() : direction;
        int quarter = (int) uphill.toYRot() / 90;
        BlockPos lower = descending ? entrance.relative(uphill).below(RISE) : entrance;
        return build(level, player, new Site(lower, quarter, mirrored), retained, Set.of());
    }

    private InteractionResult extend(ServerLevel level, ServerPlayer player, Site site) {
        int step = descending ? -RISE : RISE;
        while (matches(level, site.above(step))) site = site.above(step);
        var retained = new LinkedHashSet<BlockPos>();
        var clearance = new LinkedHashSet<BlockPos>();
        for (var cell : HELIX.clearance()) clearance.add(site.world(cell));
        for (var piece : HELIX.pieces()) {
            for (var cell : piece.shape().cells()) {
                var rail = site.world(piece.root().offset(cell));
                retained.add(rail);
                if (TrackBlock.supported(level, rail)) retained.add(rail.below());
            }
        }
        return build(level, player, site.above(step), retained, clearance);
    }

    private static @Nullable Site findHelix(ServerLevel level, BlockPos clicked) {
        Site found = null;
        int best = Integer.MAX_VALUE;
        int reach = HELIX.searchReach() + 1;
        var railBlock = Trainmod.TRACK.get(CURVE).get();
        for (int x = clicked.getX() - reach; x <= clicked.getX() + reach; x++) {
            for (int z = clicked.getZ() - reach; z <= clicked.getZ() + reach; z++) {
                if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) continue;
                var cursor = new BlockPos.MutableBlockPos(x, clicked.getY(), z);
                for (int dy = -RISE - HEADROOM - 2; dy <= 2; dy++) {
                    var state = level.getBlockState(cursor.setY(clicked.getY() + dy));
                    if (!state.is(railBlock) || railBlock.index(state) != 0 || state.getValue(TrackBlock.DIAGONAL_LOW)) continue;
                    int quarter = state.getValue(TrackBlock.ROTATION) / 4;
                    boolean mirror = state.getValue(TrackBlock.HAND) == net.minecraft.world.level.block.state.properties.ChestType.RIGHT;
                    var site = new Site(cursor.immutable(), quarter, mirror);
                    Vec3 center = Vec3.atLowerCornerOf(site.lower()).add(TrackGeometry.transform(HELIX.center(), quarter, mirror));
                    double dx = clicked.getX() - center.x, dz = clicked.getZ() - center.z;
                    int distance = (int) Math.round(dx * dx + dz * dz);
                    if (distance < best && dx * dx + dz * dz <= HELIX.snapRadius() * HELIX.snapRadius() && matches(level, site)) {
                        found = site;
                        best = distance;
                    }
                }
            }
        }
        return found;
    }

    private static boolean matches(ServerLevel level, Site site) {
        var block = Trainmod.TRACK.get(CURVE).get();
        for (var piece : HELIX.pieces()) {
            var expected = block.segment(site.rotation(piece), piece.left() != site.mirrored(), 0, piece.diagonalLow());
            var cells = piece.shape().cells();
            for (int i = 0; i < cells.size(); i++) {
                var cell = site.world(piece.root().offset(cells.get(i)));
                if (!level.isInWorldBounds(cell) || !level.isLoaded(cell)
                    || !RailNetwork.matches(expected, level.getBlockState(cell), i)) return false;
            }
        }
        return true;
    }

    private InteractionResult build(ServerLevel level, ServerPlayer player, Site site, Set<BlockPos> retained, Set<BlockPos> clearance) {
        var bricks = Blocks.STONE_BRICKS.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        for (var cell : HELIX.shell()) changes.put(site.world(cell), bricks);
        for (var cell : HELIX.interior()) changes.put(site.world(cell), air);
        var railBlock = Trainmod.TRACK.get(CURVE).get();
        for (var piece : HELIX.pieces()) {
            var cells = piece.shape().cells();
            for (int segment = 0; segment < cells.size(); segment++) {
                var rail = site.world(piece.root().offset(cells.get(segment)));
                changes.put(rail.below(), bricks);
                changes.put(rail, railBlock.segment(site.rotation(piece), piece.left() != site.mirrored(), segment, piece.diagonalLow()));
            }
        }

        for (var pos : changes.keySet()) {
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.helix_site", pos.toShortString()));
                return InteractionResult.FAIL;
            }
        }
        int masonry = 0;
        var excavate = new LinkedHashMap<BlockPos, BlockState>();
        var candidates = changes.entrySet().iterator();
        while (candidates.hasNext()) {
            var entry = candidates.next();
            var pos = entry.getKey();
            var target = entry.getValue();
            var old = level.getBlockState(pos);
            if (old == target || old.isAir() && target.isAir() || retained.contains(pos)
                || target == bricks && (clearance.contains(pos) || old.is(Blocks.BEDROCK))) {
                candidates.remove();
                continue;
            }
            if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode())) return InteractionResult.FAIL;
            if (target == bricks) masonry++;
            if (!old.isAir()) excavate.put(pos, old);
        }

        Item curveKit = Trainmod.TRACK_ITEMS.get(CURVE).get();
        var inventory = player.getInventory();
        boolean survival = !player.hasInfiniteMaterials();
        if (survival && (inventory.countItem(curveKit) < CURVE_COUNT || inventory.countItem(Items.STONE_BRICKS) < masonry)) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.helix_materials", CURVE_COUNT, masonry));
            return InteractionResult.FAIL;
        }
        var drops = new LinkedHashMap<ItemResource, Integer>();
        var pick = new ItemStack(Items.DIAMOND_PICKAXE);
        for (var entry : excavate.entrySet()) {
            if (!TrackWork.mayBreak(level, player, entry.getKey(), entry.getValue())) return InteractionResult.FAIL;
        }
        for (var entry : excavate.entrySet()) {
            var pos = entry.getKey();
            var old = entry.getValue();
            var entity = level.getBlockEntity(pos);
            var loot = Block.getDrops(old, level, pos, entity, player, pick);
            for (var stack : loot) collect(drops, stack);
            Container container = entity instanceof Container inventoryBlock ? inventoryBlock
                : entity instanceof CargoStation.Machine machine ? machine.buffer : null;
            if (container != null && loot.stream().noneMatch(HelixBlueprint::carriesContents)) {
                for (int slot = 0; slot < container.getContainerSize(); slot++) collect(drops, container.getItem(slot));
            }
        }
        if (!TrackWork.apply(level, player, changes, level.getBlockState(site.lower().below()))) return InteractionResult.FAIL;
        if (survival) {
            spend(player, curveKit, CURVE_COUNT);
            if (masonry > 0) spend(player, Items.STONE_BRICKS, masonry);
        }
        for (var drop : drops.entrySet()) {
            int remaining = drop.getValue();
            int stackSize = drop.getKey().toStack(1).getMaxStackSize();
            while (remaining > 0) {
                int count = Math.min(remaining, stackSize);
                inventory.placeItemBackInInventory(drop.getKey().toStack(count), Prediction.SERVER_ONLY);
                remaining -= count;
            }
        }
        return InteractionResult.SUCCESS;
    }

    private static boolean carriesContents(ItemStack stack) {
        return stack.has(DataComponents.CONTAINER_LOOT) || stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY)
            .nonEmptyItemCopyStream().findAny().isPresent();
    }

    private static void collect(Map<ItemResource, Integer> drops, ItemStack stack) {
        if (!stack.isEmpty()) drops.merge(ItemResource.of(stack), stack.getCount(), Integer::sum);
    }

    private static void spend(ServerPlayer player, Item item, int count) {
        player.getInventory().clearOrCountMatchingItems(stack -> stack.is(item), false, count, player.inventoryMenu.getCraftSlots());
    }

    private record Site(BlockPos lower, int quarter, boolean mirrored) {
        BlockPos world(BlockPos cell) {
            return lower.offset(BlockPos.containing(TrackGeometry.transform(Vec3.atLowerCornerOf(cell), quarter, mirrored)));
        }

        int rotation(Piece piece) {
            return (quarter * 4 + (mirrored ? -piece.rotation() : piece.rotation())) & 15;
        }

        Site above(int rise) { return new Site(lower.above(rise), quarter, mirrored); }
    }

    private record Piece(BlockPos root, int rotation, boolean left, boolean diagonalLow) {
        TrackGeometry.Shape shape() { return CURVE.shape(rotation, left, true, diagonalLow); }
    }

    private record Layout(List<Piece> pieces, List<BlockPos> shell, List<BlockPos> interior, List<BlockPos> clearance, Vec3 center,
                          int searchReach, double snapRadius) {}

    private static Layout layout() {
        var pieces = new ArrayList<Piece>();
        var cells = new LinkedHashSet<BlockPos>();
        Vec3 start = new Vec3(0, 0, -0.5);
        Vec3 entry = start;
        Vec3 opposite = start;
        for (int segment = 0; segment < CURVE_COUNT; segment++) {
            if (segment == CURVE_COUNT / 2) opposite = entry;
            var piece = nextPiece(entry, segment);
            var shape = piece.shape();
            for (var cell : shape.cells()) {
                if (!cells.add(piece.root().offset(cell))) throw new IllegalStateException("Overlapping helix rails");
            }
            pieces.add(piece);
            entry = Vec3.atLowerCornerOf(piece.root()).add(shape.routes().getFirst().endpoint(true));
        }
        if (entry.distanceToSqr(start.add(0, RISE, 0)) > 1e-6) throw new IllegalStateException("Open helix turn");
        Vec3 center = opposite.add(start).multiply(0.5, 0, 0.5);
        double inner = Double.POSITIVE_INFINITY, outer = 0;
        for (var cell : cells) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    double radius = Math.hypot(cell.getX() + dx - center.x, cell.getZ() + dz - center.z);
                    inner = Math.min(inner, radius);
                    outer = Math.max(outer, radius);
                }
            }
        }
        inner -= 1;
        outer += 1;
        int reach = (int) Math.ceil(outer);
        var clearance = trainClearance(pieces);
        var shell = new LinkedHashSet<BlockPos>();
        var interior = new LinkedHashSet<BlockPos>();
        for (int x = (int) Math.floor(center.x) - reach; x <= center.x + reach; x++) {
            for (int z = (int) Math.floor(center.z) - reach; z <= center.z + reach; z++) {
                if (!inRing(center, inner, outer, x, z)) continue;
                boolean wall = !inRing(center, inner, outer, x - 1, z) || !inRing(center, inner, outer, x + 1, z)
                    || !inRing(center, inner, outer, x, z - 1) || !inRing(center, inner, outer, x, z + 1);
                // At the seam, a column can meet both the upper and lower passages.
                int heights = nearbyHeights(cells, x, z);
                while (heights != 0) {
                    int low = Integer.numberOfTrailingZeros(heights);
                    int high = low;
                    while ((heights & 1 << (high + 1)) != 0) high++;
                    heights &= ~((1 << (high + 1)) - 1);
                    int roof = high + HEADROOM + 1;
                    while (clearance.contains(new BlockPos(x, roof, z))) roof++;
                    for (int y = low - 1; y <= roof; y++) {
                        var pos = new BlockPos(x, y, z);
                        if (wall || y == low - 1 || y == roof) shell.add(pos);
                        else interior.add(pos);
                    }
                }
                if (Math.abs(x) <= 1) {
                    int landing = z < 0 ? 0 : RISE;
                    shell.add(new BlockPos(x, landing - 1, z));
                    for (int y = landing; y <= landing + HEADROOM; y++) interior.add(new BlockPos(x, y, z));
                }
            }
        }
        for (var cell : clearance) {
            if (inRing(center, inner, outer, cell.getX(), cell.getZ())) interior.add(cell);
        }
        shell.removeAll(interior);
        return new Layout(List.copyOf(pieces), List.copyOf(shell), List.copyOf(interior), List.copyOf(clearance),
            center, (int) Math.ceil(center.length() + outer), outer + 2);
    }

    private static Set<BlockPos> trainClearance(List<Piece> pieces) {
        var stock = TrainVehicle.Kind.TUNNEL_BORE;
        var clearance = new LinkedHashSet<BlockPos>();
        double halfWidth = stock.width / 2.0 + 0.15;
        int lengthSteps = (int) Math.ceil(stock.length * 4);
        for (var piece : pieces) {
            var route = piece.shape().routes().getFirst();
            var origin = TrackGeometry.origin(piece.root());
            int pathSteps = (int) Math.ceil(route.length * 8);
            for (int i = 0; i <= pathSteps; i++) {
                double distance = route.length * i / pathSteps;
                var center = origin.add(route.point(distance));
                var tangent = route.tangent(distance);
                for (int j = 0; j <= lengthSteps; j++) {
                    var point = center.add(tangent.scale(stock.length * (j / (double) lengthSteps - 0.5)));
                    var min = BlockPos.containing(point.add(-halfWidth, 0.20, -halfWidth));
                    var max = BlockPos.containing(point.add(halfWidth, stock.height, halfWidth));
                    for (var cell : BlockPos.betweenClosed(min, max)) clearance.add(cell.immutable());
                }
            }
        }
        return clearance;
    }

    private static int nearbyHeights(Set<BlockPos> cells, int x, int z) {
        int nearest = Integer.MAX_VALUE;
        int heights = 0;
        for (var cell : cells) {
            int distance = Math.max(1, Math.max(Math.abs(cell.getX() - x), Math.abs(cell.getZ() - z)));
            if (distance < nearest) {
                nearest = distance;
                heights = 0;
            }
            if (distance == nearest) heights |= 1 << cell.getY();
        }
        return heights;
    }

    private static Piece nextPiece(Vec3 entry, int segment) {
        var from = Vec3.directionFromRotation(0, -45 * segment);
        var to = Vec3.directionFromRotation(0, -45 * (segment + 1));
        boolean diagonalLow = (segment & 1) != 0;
        for (int rotation : CURVE.rotations()) {
            for (boolean left : new boolean[]{false, true}) {
                var path = CURVE.shape(rotation, left, true, diagonalLow).routes().getFirst();
                if (horizontal(path.tangent(0)).dot(from) < 0.999 || horizontal(path.tangent(path.length)).dot(to) < 0.999) continue;
                var base = entry.subtract(path.endpoint(false));
                var root = BlockPos.containing(base.add(0.5, 0.5, 0.5));
                if (Vec3.atLowerCornerOf(root).distanceToSqr(base) < 1e-6) return new Piece(root, rotation, left, diagonalLow);
            }
        }
        throw new IllegalStateException("No medium rising curve fits helix segment " + segment);
    }

    private static boolean inRing(Vec3 center, double inner, double outer, int x, int z) {
        double distance = new Vec3(x, 0, z).distanceToSqr(center);
        return distance >= inner * inner && distance <= outer * outer;
    }

    private static Vec3 horizontal(Vec3 tangent) { return tangent.multiply(1, 0, 1).normalize(); }
}
