package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.jspecify.annotations.Nullable;

final class RosterData extends SavedData {
    record Car(String kind, RailcarIdentity identity) {
        static final Codec<Car> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.string(1, 64).fieldOf("kind").forGetter(Car::kind),
            RailcarIdentity.CODEC.fieldOf("identity").forGetter(Car::identity)
        ).apply(instance, Car::new));
        static final StreamCodec<ByteBuf, Car> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(64), Car::kind, RailcarIdentity.STREAM_CODEC, Car::identity, Car::new);
    }

    record Railroad(String mark, String name) {
        static final StreamCodec<ByteBuf, Railroad> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH), Railroad::mark,
            ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NAME_LENGTH), Railroad::name, Railroad::new);

        Component label() { return Component.literal(mark + " · " + name); }
    }

    enum RailroadRemoval { REMOVED, IN_USE, MISSING }

    private static final SavedDataType<RosterData> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "roster"),
        () -> {
            var defaults = ServerConfig.railroad();
            return new RosterData(Map.of(), Map.of(defaults.reportingMark(), defaults.name()), false);
        },
        RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, Car.CODEC).fieldOf("cars").forGetter(data -> data.cars),
            Codec.unboundedMap(Codec.string(1, RailroadSettings.MAX_MARK_LENGTH),
                Codec.string(1, RailroadSettings.MAX_NAME_LENGTH)).fieldOf("railroads").forGetter(data -> data.railroads),
            Codec.BOOL.optionalFieldOf("imported", false).forGetter(data -> data.imported)
        ).apply(instance, RosterData::new)));

    private static final Comparator<Car> BY_MARK = Comparator.comparing(car -> car.identity().reportingMark());
    private static final Comparator<Car> BY_RAILROAD = Comparator.comparing(
        (Car car) -> car.identity().railroadName(), String.CASE_INSENSITIVE_ORDER).thenComparing(BY_MARK);
    private static final Comparator<Car> BY_TYPE = Comparator.comparing(Car::kind);
    private static final Comparator<Car> BY_NUMBER = Comparator.comparingInt((Car car) -> car.identity().carNumber().length())
        .thenComparing(car -> car.identity().carNumber());

    private final Map<UUID, Car> cars;
    private final Map<String, String> railroads;
    private final Map<Boolean, List<Car>> sortedCars = new HashMap<>();
    private boolean imported;

    private RosterData(Map<UUID, Car> cars, Map<String, String> railroads, boolean imported) {
        this.cars = new HashMap<>(cars);
        this.railroads = new HashMap<>(railroads);
        this.imported = imported;
    }

    static RosterData get(MinecraftServer server) {
        return server.getDataStorage().computeIfAbsent(TYPE);
    }

    static void vehicleJoined(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof TrainVehicle car) || !(event.getLevel() instanceof ServerLevel level)) return;
        var data = get(level.getServer());
        if (car.railcarIdentity().isEmpty()) {
            Car saved = data.cars.get(car.getUUID());
            car.setRailcarIdentity(saved != null ? saved.identity() : RailcarNumbering.assign(level, ServerConfig.railroad()));
        }
        data.record(car);
    }

    void record(TrainVehicle car) {
        car.railcarIdentity().ifPresent(identity -> put(car.getUUID(), new Car(car.rosterKind(), identity)));
    }

    void put(UUID id, Car car) {
        if (!car.equals(cars.put(id, car))) {
            sortedCars.clear();
            setDirty();
        }
    }

    void remove(UUID id) {
        if (cars.remove(id) != null) {
            sortedCars.clear();
            setDirty();
        }
    }

    boolean imported() { return imported; }

    void finishImport() {
        imported = true;
        setDirty();
    }

    @Nullable Car car(UUID id) { return cars.get(id); }

    List<Car> cars(boolean byRailroad) {
        return sortedCars.computeIfAbsent(byRailroad, sort -> {
            var order = sort ? BY_RAILROAD.thenComparing(BY_TYPE) : BY_TYPE.thenComparing(BY_RAILROAD);
            return cars.values().stream().sorted(order.thenComparing(BY_NUMBER)).toList();
        });
    }

    List<Railroad> railroads() {
        return railroads.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> new Railroad(entry.getKey(), entry.getValue())).toList();
    }

    @Nullable String railroadName(String mark) { return railroads.get(mark); }

    boolean saveRailroad(String original, String mark, String name) {
        if (!RailroadSettings.validMark(mark) || !RailroadSettings.validName(name)) return false;
        String normalized = mark.toUpperCase(Locale.ROOT);
        if ((!original.isEmpty() && !railroads.containsKey(original))
            || (!normalized.equals(original) && railroads.containsKey(normalized))) return false;
        if (!normalized.equals(original) && railroadInUse(original)) return false;
        if (!original.isEmpty()) railroads.remove(original);
        railroads.put(normalized, name.strip());
        setDirty();
        return true;
    }

    boolean railroadInUse(String mark) {
        return !mark.isEmpty() && cars.values().stream().anyMatch(car -> car.identity().reportingMark().equals(mark));
    }

    RailroadRemoval removeRailroad(String mark) {
        if (!railroads.containsKey(mark)) return RailroadRemoval.MISSING;
        if (railroadInUse(mark)) return RailroadRemoval.IN_USE;
        railroads.remove(mark);
        setDirty();
        return RailroadRemoval.REMOVED;
    }
}
