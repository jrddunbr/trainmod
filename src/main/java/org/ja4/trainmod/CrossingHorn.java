package org.ja4.trainmod;

import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

final class CrossingHorn {
    private static final int LONG = 32;
    private static final int SHORT = 12;
    private static final int GAP = 8;
    private static final int SECOND = LONG + GAP;
    private static final int THIRD = SECOND + LONG + GAP;
    private static final int LOOKAHEAD_TICKS = THIRD + SHORT + GAP + 20;
    static final int AUDIBLE_RANGE = (int) Math.ceil(P5a.TOP_SPEED * LOOKAHEAD_TICKS) + 16;

    private @Nullable BlockPos approaching;
    private long approachStart;
    private long lastApproach = Long.MIN_VALUE;
    private double approachReach;
    private int approachDirection;
    private boolean onDeck;
    private boolean pauseBeforeEntry;
    private long finalUntil;

    void update(Level level, RailNetwork.Position lead, double travel, double halfLength, long tick) {
        if (travel == 0) return;
        int direction = travel > 0 ? 1 : -1;
        var nose = RailNetwork.advance(level, lead, direction * halfLength);
        if (nose == null) return;

        Predicate<BlockPos> deck = cell -> CrossingDeck.coveredAxis(level, cell, level.getBlockState(cell)) != null;
        boolean entering = RailNetwork.firstCell(level, nose, travel, deck) != null;
        if (entering && !onDeck) finalUntil = tick + LONG;
        onDeck = entering;
        if (onDeck) {
            approaching = null;
            approachReach = 0;
            return;
        }

        // Keep tracking a predicted crossing as the train slows, provided its route still reaches it.
        boolean continuing = approachDirection == direction && lastApproach >= tick - 20;
        double reach = Math.max(Math.abs(travel) * LOOKAHEAD_TICKS, continuing ? approachReach : 0);
        BlockPos next = RailNetwork.firstCell(level, nose, direction * reach, deck);
        if (next == null) {
            approaching = null;
            approachReach = 0;
            return;
        }
        if (!continuing || !Objects.equals(approaching, next)) approachStart = Math.max(tick, finalUntil + GAP);
        approaching = next;
        approachDirection = direction;
        approachReach = reach - Math.abs(travel);
        lastApproach = tick;
        pauseBeforeEntry = RailNetwork.crossesCells(level, nose, travel * GAP, deck);
    }

    boolean sounding(long tick) {
        if (tick < finalUntil) return true;
        if (approaching == null || lastApproach != tick || pauseBeforeEntry) return false;
        long elapsed = tick - approachStart;
        return elapsed >= 0 && elapsed < LONG
            || elapsed >= SECOND && elapsed < SECOND + LONG
            || elapsed >= THIRD && elapsed < THIRD + SHORT;
    }
}
