package org.ja4.trainmod.api;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/** Posted to the NeoForge game bus on the server before a requested automatic alignment can change. */
public final class AutomaticPointThrowEvent extends Event implements ICancellableEvent {
    public enum Source { AUTOMATIC_DISPATCH, INTERLOCK, REDSTONE }

    private final ServerLevel level;
    private final BlockPos turnout;
    private final Optional<BlockPos> motor;
    private final Optional<Identifier> motorType;
    private final boolean reverse;
    private final Source source;

    public AutomaticPointThrowEvent(ServerLevel level, BlockPos turnout, Optional<BlockPos> motor,
                                    Optional<Identifier> motorType, boolean reverse, Source source) {
        this.level = level;
        this.turnout = turnout.immutable();
        this.motor = motor.map(BlockPos::immutable);
        this.motorType = motorType;
        this.reverse = reverse;
        this.source = source;
    }

    public ServerLevel level() { return level; }
    public BlockPos turnout() { return turnout; }
    public Optional<BlockPos> motor() { return motor; }
    public Optional<Identifier> motorType() { return motorType; }
    public boolean reverse() { return reverse; }
    public Source source() { return source; }
}
