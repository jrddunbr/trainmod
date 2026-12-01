package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

final class RailcarNumbering extends SavedData {
    private static final SavedDataType<RailcarNumbering> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "railcar_numbering"),
        () -> new RailcarNumbering(Map.of()),
        Codec.unboundedMap(Codec.STRING, Codec.INT).xmap(RailcarNumbering::new, numbering -> numbering.nextNumbers));

    private final Map<String, Integer> nextNumbers;

    private RailcarNumbering(Map<String, Integer> nextNumbers) {
        this.nextNumbers = new HashMap<>(nextNumbers);
    }

    static RailcarIdentity assign(ServerLevel level, RailroadSettings railroad) {
        return assign(level.getServer(), railroad);
    }

    static RailcarIdentity assign(MinecraftServer server, RailroadSettings railroad) {
        return server.getDataStorage().computeIfAbsent(TYPE).next(railroad);
    }

    private RailcarIdentity next(RailroadSettings railroad) {
        int digits = railroad.numberDigits();
        String key = railroad.reportingMark() + "/" + digits;
        int capacity = (int) Math.pow(10, digits);
        int number = nextNumbers.getOrDefault(key, 1);
        nextNumbers.put(key, (number + 1) % capacity);
        setDirty();
        return new RailcarIdentity(railroad.name(), railroad.reportingMark(),
            String.format(Locale.ROOT, "%0" + digits + "d", number));
    }
}
