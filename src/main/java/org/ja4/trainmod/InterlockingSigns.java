package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

final class InterlockingSigns extends SavedData {
    static final int REACH = 32;

    record Marker(UUID id, BlockPos pos, String name) {
        static final Codec<Marker> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Marker::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Marker::pos),
            Codec.STRING.fieldOf("name").forGetter(Marker::name)
        ).apply(i, Marker::new));
    }

    private record Member(BlockPos stand, UUID marker) {
        static final Codec<Member> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("stand").forGetter(Member::stand),
            UUIDUtil.CODEC.fieldOf("marker").forGetter(Member::marker)
        ).apply(i, Member::new));
    }

    private static final SavedDataType<InterlockingSigns> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "interlocking_signs"),
        () -> new InterlockingSigns(List.of(), List.of()),
        RecordCodecBuilder.create(i -> i.group(
            Marker.CODEC.listOf().fieldOf("markers").forGetter(data -> List.copyOf(data.markers.values())),
            Member.CODEC.listOf().fieldOf("members").forGetter(data -> data.members.entrySet().stream()
                .map(entry -> new Member(entry.getKey(), entry.getValue())).toList())
        ).apply(i, InterlockingSigns::new)));

    private final Map<UUID, Marker> markers = new HashMap<>();
    private final Map<BlockPos, UUID> members = new HashMap<>();

    private InterlockingSigns(List<Marker> markers, List<Member> members) {
        markers.forEach(marker -> this.markers.put(marker.id, marker));
        members.forEach(member -> this.members.put(member.stand, member.marker));
    }

    static InterlockingSigns get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    void update(BlockPos pos, UUID id, String name) {
        if (name.isBlank()) {
            removeSign(pos);
            return;
        }
        Marker marker = new Marker(id, pos.immutable(), name);
        if (!marker.equals(markers.put(id, marker))) setDirty();
    }

    void removeSign(BlockPos pos) {
        var marker = markers.values().stream().filter(candidate -> candidate.pos.equals(pos)).findFirst().orElse(null);
        if (marker == null) return;
        markers.remove(marker.id);
        members.values().removeIf(marker.id::equals);
        setDirty();
    }

    void removeStand(BlockPos pos) { if (members.remove(pos) != null) setDirty(); }

    List<Marker> nearby(BlockPos pos) {
        return markers.values().stream().filter(marker -> marker.pos.distSqr(pos) <= REACH * REACH)
            .sorted(Comparator.comparingDouble((Marker marker) -> marker.pos.distSqr(pos)).thenComparing(Marker::pos))
            .toList();
    }

    @Nullable Marker membership(BlockPos stand) {
        UUID id = members.get(stand);
        return id == null ? null : markers.get(id);
    }

    void toggle(BlockPos stand, UUID id) {
        if (id.equals(members.get(stand))) removeStand(stand);
        else if (nearby(stand).stream().anyMatch(marker -> marker.id.equals(id))) {
            members.put(stand.immutable(), id);
            setDirty();
        }
    }
}
