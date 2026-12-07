package org.ja4.trainmod;

import io.netty.buffer.ByteBuf;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

record DetectorAnnouncement(BlockPos pos, String mark, int milepost, TrackName track, int axles,
                            List<AxleRange> highLoads, boolean tooSlow, Ending ending) implements CustomPacketPayload {
    enum TrackKind { NONE, TRACK, MAIN }

    enum Ending {
        END_OF_TRANSMISSION("end_of_transmission"), DETECTOR_OUT("detector", "out"), NONE();

        static final StreamCodec<ByteBuf, Ending> CODEC = ByteBufCodecs.VAR_INT.map(Ending::byId, Ending::ordinal);
        private static final Ending[] OPTIONS = values();
        private final List<String> clips;

        Ending(String... clips) { this.clips = List.of(clips); }

        static Ending byId(int id) { return id >= 0 && id < OPTIONS.length ? OPTIONS[id] : END_OF_TRANSMISSION; }

        Ending next() { return OPTIONS[(ordinal() + 1) % OPTIONS.length]; }
    }

    record TrackName(TrackKind kind, int number) {
        static final TrackName NONE = new TrackName(TrackKind.NONE, 0);
        static final StreamCodec<ByteBuf, TrackName> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, value -> value.kind().ordinal(), ByteBufCodecs.VAR_INT, TrackName::number, TrackName::of);

        static TrackName of(int kind, int number) {
            return kind >= 1 && kind <= 2 && number >= 0 ? new TrackName(TrackKind.values()[kind], number) : NONE;
        }
    }

    record AxleRange(int first, int last) {
        static final StreamCodec<ByteBuf, AxleRange> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, AxleRange::first, ByteBufCodecs.VAR_INT, AxleRange::last, AxleRange::new);
    }

    static final double RANGE = 128;
    static final Type<DetectorAnnouncement> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "detector_announcement"));
    private static final StreamCodec<ByteBuf, DetectorAnnouncement> CODEC = StreamCodec.composite(
        BlockPos.STREAM_CODEC, DetectorAnnouncement::pos,
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH), DetectorAnnouncement::mark,
        ByteBufCodecs.VAR_INT, DetectorAnnouncement::milepost,
        TrackName.CODEC, DetectorAnnouncement::track, ByteBufCodecs.VAR_INT, DetectorAnnouncement::axles,
        AxleRange.CODEC.apply(ByteBufCodecs.list(24)), DetectorAnnouncement::highLoads,
        ByteBufCodecs.BOOL, DetectorAnnouncement::tooSlow, Ending.CODEC, DetectorAnnouncement::ending, DetectorAnnouncement::new);

    @Override
    public Type<DetectorAnnouncement> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("4").playToClient(TYPE, CODEC);
    }

    static void stop(ServerLevel level, BlockPos pos) {
        new DetectorAnnouncement(pos, "", 0, TrackName.NONE, 0, List.of(), false, Ending.NONE).broadcast(level);
    }

    void broadcast(ServerLevel level) {
        var origin = Vec3.atCenterOf(pos);
        for (var player : level.players()) {
            if (player.distanceToSqr(origin) <= RANGE * RANGE && NetworkRegistry.hasChannel(player.connection, TYPE.id())) {
                PacketDistributor.sendToPlayer(player, this);
            }
        }
    }

    boolean stopped() { return axles == 0 && !tooSlow && highLoads.isEmpty(); }

    List<String> clips() {
        if (stopped()) return List.of();
        var result = new ArrayList<String>();
        if (!highLoads.isEmpty()) {
            result.add("alarm_tone");
            var identification = new ArrayList<String>();
            identify(identification);
            identification.add("detector");
            identification.add("alarm");
            result.addAll(identification);
            result.addAll(identification);
            for (var range : highLoads) {
                result.addAll(List.of("high", "load", "from", "axle"));
                digits(result, Integer.toString(range.first()));
                result.addAll(List.of("to", "axle"));
                digits(result, Integer.toString(range.last()));
            }
            result.addAll(ending.clips);
            return List.copyOf(result);
        }
        result.add("entrance_tone");
        if (!RailroadSettings.validMark(mark)) result.add("detector");
        identify(result);
        if (tooSlow) {
            result.add("train_too_slow");
        } else {
            result.addAll(List.of("no_defects", "total_axle", "count"));
            digits(result, Integer.toString(axles));
        }
        result.addAll(ending.clips);
        return List.copyOf(result);
    }

    private void identify(List<String> result) {
        if (RailroadSettings.validMark(mark)) {
            mark.toLowerCase(java.util.Locale.ROOT).chars().forEach(letter -> result.add("letters/" + (char) letter));
        }
        result.add("milepost");
        digits(result, formatMilepost(milepost));
        if (track.kind() != TrackKind.NONE) {
            result.add(track.kind() == TrackKind.TRACK ? "track" : "main");
            digits(result, Integer.toString(track.number()));
        }
    }

    private static void digits(List<String> result, String number) {
        number.chars().forEach(digit -> result.add(digit == '.' ? "point" : Character.toString(digit)));
    }

    static String formatMilepost(int value) {
        return BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString();
    }
}
