package org.ja4.trainmod;

import io.netty.buffer.ByteBuf;
import io.netty.util.AttributeKey;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

record RailroadPreferences(boolean useServerDefaults, RailroadSettings railroad) implements CustomPacketPayload {
    static final Type<RailroadPreferences> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "railroad_preferences"));
    private static final AttributeKey<RailroadPreferences> PREFERENCES = AttributeKey.valueOf(TYPE.id().toString());

    private static final StreamCodec<ByteBuf, RailroadSettings> SETTINGS_CODEC = StreamCodec.composite(
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NAME_LENGTH), RailroadSettings::name,
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH), RailroadSettings::reportingMark,
        ByteBufCodecs.VAR_INT, RailroadSettings::numberDigits, RailroadSettings::new);
    private static final StreamCodec<ByteBuf, RailroadPreferences> STREAM_CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, RailroadPreferences::useServerDefaults, SETTINGS_CODEC, RailroadPreferences::railroad,
        RailroadPreferences::new);

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, STREAM_CODEC, (packet, context) -> {
            var railroad = packet.railroad;
            if (RailroadSettings.validName(railroad.name()) && RailroadSettings.validMark(railroad.reportingMark())
                && RailroadSettings.validNumberDigits(railroad.numberDigits())) {
                context.connection().channel().attr(PREFERENCES).set(packet);
            }
        });
    }

    static @Nullable RailroadSettings forPlayer(@Nullable Player player) {
        if (!(player instanceof ServerPlayer serverPlayer) || serverPlayer.connection == null) return ServerConfig.railroad();
        var channel = serverPlayer.connection.getConnection().channel();
        if (channel == null) return ServerConfig.railroad();
        var preferences = channel.attr(PREFERENCES).get();
        if (preferences == null) return null;
        return preferences.useServerDefaults ? ServerConfig.railroad() : preferences.railroad;
    }

    @Override
    public Type<RailroadPreferences> type() { return TYPE; }
}
