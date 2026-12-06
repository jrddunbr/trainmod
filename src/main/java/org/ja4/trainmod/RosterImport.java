package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import org.slf4j.Logger;

final class RosterImport {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Pattern REGION_NAME = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private RosterImport() {}

    static void importWorld(ServerAboutToStartEvent event) {
        var server = event.getServer();
        var roster = RosterData.get(server);
        if (roster.imported()) return;
        var defaults = ServerConfig.railroad();
        Path world = server.getWorldPath(LevelResource.ROOT);
        boolean complete = true;
        for (var stem : server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM).listElementIds().toList()) {
            var dimension = ResourceKey.create(Registries.DIMENSION, stem.identifier());
            Path directory = DimensionType.getStorageFolder(dimension, world).resolve("entities");
            var info = new RegionStorageInfo(server.getWorldData().getLevelName(), dimension, "entities");
            try {
                readDirectory(directory, info, (tag, kind) -> tag.read("UUID", UUIDUtil.CODEC).ifPresent(id -> {
                    var saved = tag.read("RailcarIdentity", RailcarIdentity.CODEC);
                    var old = roster.car(id);
                    var identity = saved.orElseGet(() -> old != null ? old.identity() : RailcarNumbering.assign(server, defaults));
                    roster.put(id, new RosterData.Car(kind, identity));
                }));
            } catch (IOException | RuntimeException exception) {
                LOGGER.warn("Could not read railcars from {}", directory, exception);
                complete = false;
            }
        }
        if (complete) roster.finishImport();
    }

    static void readDirectory(Path directory, RegionStorageInfo info, BiConsumer<CompoundTag, String> visitor) throws IOException {
        if (!Files.isDirectory(directory)) return;
        try (var files = Files.newDirectoryStream(directory, "r.*.*.mca")) {
            for (var file : files) {
                var name = REGION_NAME.matcher(file.getFileName().toString());
                if (!name.matches() || !Files.isRegularFile(file)) continue;
                int x = Integer.parseInt(name.group(1)) * 32;
                int z = Integer.parseInt(name.group(2)) * 32;
                try (var region = new RegionFile(info, file, directory, false)) {
                    for (int dx = 0; dx < 32; dx++) {
                        for (int dz = 0; dz < 32; dz++) {
                            var chunk = new ChunkPos(x + dx, z + dz);
                            if (!region.hasChunk(chunk)) continue;
                            try (var input = region.getChunkDataInputStream(chunk)) {
                                if (input != null) readEntities(NbtIo.read(input), "Entities", visitor);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void readEntities(CompoundTag parent, String key, BiConsumer<CompoundTag, String> visitor) {
        for (var value : parent.getListOrEmpty(key)) {
            if (!(value instanceof CompoundTag tag)) continue;
            String type = tag.getStringOr("id", "");
            if (type.startsWith(Trainmod.ID + ":")) {
                for (var kind : TrainVehicle.Kind.BUILT_INS) {
                    if (type.equals(Trainmod.ID + ":" + kind.id())) {
                        visitor.accept(tag, kind.id());
                        break;
                    }
                }
            }
            readEntities(tag, "Passengers", visitor);
        }
    }
}
