package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

record RailcarIdentity(String railroadName, String reportingMark, String carNumber) {
    static final Codec<RailcarIdentity> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.string(1, RailroadSettings.MAX_NAME_LENGTH).fieldOf("railroad_name").forGetter(RailcarIdentity::railroadName),
        Codec.string(1, RailroadSettings.MAX_MARK_LENGTH).fieldOf("reporting_mark").forGetter(RailcarIdentity::reportingMark),
        Codec.string(1, RailroadSettings.MAX_NUMBER_DIGITS).fieldOf("car_number").forGetter(RailcarIdentity::carNumber)
    ).apply(instance, RailcarIdentity::new));

    static final StreamCodec<ByteBuf, RailcarIdentity> STREAM_CODEC = StreamCodec.composite(
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NAME_LENGTH), RailcarIdentity::railroadName,
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH), RailcarIdentity::reportingMark,
        ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NUMBER_DIGITS), RailcarIdentity::carNumber,
        RailcarIdentity::new);

    MutableComponent label() {
        return Component.literal(reportingMark + " " + carNumber);
    }
}
