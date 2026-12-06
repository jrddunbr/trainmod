package org.ja4.trainmod;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

final class DefectDetectorMenu extends AbstractContainerMenu {
    static final int SOUND = 0, DRAGGING = 1, BEARINGS = 2, CLEARANCE = 3;
    static final int LOWER = 4, RAISE = 5, RESET = 6, ENDING = 7;
    static final int RAILROAD_ROWS = 6;
    private static final Pattern MILEPOST = Pattern.compile("[0-9]{1,6}(\\.[0-9]{1,3})?");
    private final DefectDetector.@Nullable Sensors detector;
    private final DataSlot flags = addDataSlot(DataSlot.standalone());
    private final DataSlot milepostLow = addDataSlot(DataSlot.standalone());
    private final DataSlot milepostHigh = addDataSlot(DataSlot.standalone());
    private final DataSlot trackKind = addDataSlot(DataSlot.standalone());
    private final DataSlot trackLow = addDataSlot(DataSlot.standalone());
    private final DataSlot trackHigh = addDataSlot(DataSlot.standalone());
    private final DataSlot ending = addDataSlot(DataSlot.standalone());

    DefectDetectorMenu(int id, Inventory inventory) { this(id, inventory, null); }

    DefectDetectorMenu(int id, Inventory inventory, DefectDetector.@Nullable Sensors detector) {
        super(Trainmod.DEFECT_DETECTOR_MENU.get(), id);
        this.detector = detector;
        updateData();
    }

    boolean enabled(int option) { return (flags.get() & (1 << option)) != 0; }
    int heightSteps() { return flags.get() >> 5; }
    boolean alarm() { return (flags.get() & 16) != 0; }
    int milepost() { return (milepostHigh.get() << 16) | (milepostLow.get() & 0xffff); }

    DetectorAnnouncement.TrackName trackName() {
        return DetectorAnnouncement.TrackName.of(trackKind.get(), (trackHigh.get() << 16) | (trackLow.get() & 0xffff));
    }

    DetectorAnnouncement.Ending ending() { return DetectorAnnouncement.Ending.byId(ending.get()); }

    private void updateData() {
        if (detector == null) return;
        var state = detector.getBlockState();
        int settings = detector.selectedHeightSteps << 5;
        if (!detector.muted) settings |= 1 << SOUND;
        if (state.getValue(DefectDetector.DRAGGING)) settings |= 1 << DRAGGING;
        if (state.getValue(DefectDetector.BEARINGS)) settings |= 1 << BEARINGS;
        if (detector.height() != 0) settings |= 1 << CLEARANCE;
        if (detector.alarmed()) settings |= 16;
        flags.set(settings);
        milepostLow.set((short) detector.milepost);
        milepostHigh.set(detector.milepost >>> 16);
        trackKind.set(detector.trackName.kind().ordinal());
        trackLow.set((short) detector.trackName.number());
        trackHigh.set(detector.trackName.number() >>> 16);
        ending.set(detector.ending.ordinal());
    }

    @Override
    public void broadcastChanges() {
        updateData();
        super.broadcastChanges();
    }

    @Override
    public boolean stillValid(Player player) { return detector == null || detector.accessible(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (detector == null || !stillValid(player)) return false;
        var state = detector.getBlockState();
        switch (id) {
            case SOUND -> detector.toggleMute();
            case DRAGGING -> detector.getLevel().setBlockAndUpdate(detector.getBlockPos(), state.cycle(DefectDetector.DRAGGING));
            case BEARINGS -> detector.getLevel().setBlockAndUpdate(detector.getBlockPos(), state.cycle(DefectDetector.BEARINGS));
            case CLEARANCE -> detector.setHeightSteps(detector.height() == 0 ? detector.selectedHeightSteps : 0);
            case LOWER, RAISE -> {
                int height = detector.selectedHeightSteps + (id == RAISE ? 1 : -1);
                if (height < DefectDetector.MIN_HEIGHT_STEPS || height > DefectDetector.MAX_HEIGHT_STEPS) return false;
                detector.selectedHeightSteps = height;
                if (detector.height() != 0) detector.setHeightSteps(height);
            }
            case RESET -> detector.resetAlarm();
            case ENDING -> detector.ending = detector.ending.next();
            default -> { return false; }
        }
        detector.setChanged();
        broadcastChanges();
        return true;
    }

    static int parseMilepost(String value) {
        return MILEPOST.matcher(value).matches() ? new BigDecimal(value).movePointRight(3).intValueExact() : -1;
    }

    boolean setMilepost(Player player, int value) {
        if (detector == null || !stillValid(player) || value < 0 || value > DefectDetector.Sensors.MAX_MILEPOST) return false;
        detector.changeMilepost(value);
        broadcastChanges();
        return true;
    }

    boolean setRailroad(ServerPlayer player, String mark) {
        if (detector == null || !stillValid(player)) return false;
        if (!mark.isEmpty() && (!RailroadSettings.validMark(mark)
            || RosterData.get(player.level().getServer()).railroadName(mark) == null)) return false;
        detector.reportingMark = mark;
        detector.setChanged();
        return true;
    }

    boolean setTrack(Player player, DetectorAnnouncement.TrackName track) {
        if (detector == null || !stillValid(player)) return false;
        detector.trackName = track;
        detector.setChanged();
        broadcastChanges();
        return true;
    }

    private void sendRailroads(ServerPlayer player, int page) {
        var roster = RosterData.get(player.level().getServer());
        var railroads = roster.railroads();
        int last = Math.max(0, (railroads.size() - 1) / RAILROAD_ROWS);
        int index = Math.clamp(page, 0, last);
        int start = index * RAILROAD_ROWS;
        String mark = detector == null ? "" : detector.reportingMark;
        PacketDistributor.sendToPlayer(player, new Railroads(containerId, index, last, mark,
            Optional.ofNullable(roster.railroadName(mark)).orElse(""),
            railroads.subList(start, Math.min(start + RAILROAD_ROWS, railroads.size()))));
    }

    record Railroads(int menu, int page, int last, String mark, String name, List<RosterData.Railroad> rows)
        implements CustomPacketPayload {
        static final Type<Railroads> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "detector_railroads"));
        @Override
        public Type<Railroads> type() { return TYPE; }
    }

    record RailroadChoice(int menu, int page, Optional<String> mark) implements CustomPacketPayload {
        static final Type<RailroadChoice> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "detector_railroad_choice"));
        @Override
        public Type<RailroadChoice> type() { return TYPE; }
    }

    record TrackChoice(int menu, DetectorAnnouncement.TrackName track) implements CustomPacketPayload {
        static final Type<TrackChoice> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "detector_track_choice"));
        @Override
        public Type<TrackChoice> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var mark = ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH);
        event.registrar("1").playToClient(Railroads.TYPE, StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Railroads::menu, ByteBufCodecs.VAR_INT, Railroads::page, ByteBufCodecs.VAR_INT, Railroads::last,
            mark, Railroads::mark, ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NAME_LENGTH), Railroads::name,
            RosterData.Railroad.STREAM_CODEC.apply(ByteBufCodecs.list(RAILROAD_ROWS)), Railroads::rows, Railroads::new))
            .playToServer(RailroadChoice.TYPE, StreamCodec.composite(ByteBufCodecs.VAR_INT, RailroadChoice::menu,
                ByteBufCodecs.VAR_INT, RailroadChoice::page, ByteBufCodecs.optional(mark), RailroadChoice::mark, RailroadChoice::new),
                (choice, context) -> {
                    if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof DefectDetectorMenu menu
                        && menu.containerId == choice.menu() && menu.stillValid(player)) {
                        choice.mark().ifPresent(selected -> menu.setRailroad(player, selected));
                        menu.sendRailroads(player, choice.page());
                    }
                })
            .playToServer(TrackChoice.TYPE, StreamCodec.composite(ByteBufCodecs.VAR_INT, TrackChoice::menu,
                DetectorAnnouncement.TrackName.CODEC, TrackChoice::track, TrackChoice::new), (choice, context) -> {
                    if (context.player().containerMenu instanceof DefectDetectorMenu menu && menu.containerId == choice.menu()) {
                        menu.setTrack(context.player(), choice.track());
                    }
                });
    }

    record Rename(int menu, int value) implements CustomPacketPayload {
        static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "detector_milepost"));

        @Override
        public Type<Rename> type() { return TYPE; }

        static void register(RegisterPayloadHandlersEvent event) {
            event.registrar("1").playToServer(TYPE, StreamCodec.composite(ByteBufCodecs.VAR_INT, Rename::menu,
                ByteBufCodecs.VAR_INT, Rename::value, Rename::new), (update, context) -> {
                    if (context.player().containerMenu instanceof DefectDetectorMenu menu && menu.containerId == update.menu()) {
                        menu.setMilepost(context.player(), update.value());
                    }
                });
        }
    }
}
