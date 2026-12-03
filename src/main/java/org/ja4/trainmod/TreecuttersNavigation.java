package org.ja4.trainmod;

import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;

final class TreecuttersNavigation extends GroundPathNavigation {
    TreecuttersNavigation(Mob worker, Level level) {
        super(worker, level);
    }

    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        nodeEvaluator = new RailcarNodeEvaluator();
        return new PathFinder(nodeEvaluator, maxVisitedNodes);
    }

    private static final class RailcarNodeEvaluator extends WalkNodeEvaluator {
        private List<AABB> railcars = List.of();

        @Override
        public void prepare(PathNavigationRegion region, Mob worker) {
            super.prepare(region, worker);
            double range = worker.getAttributeValue(Attributes.FOLLOW_RANGE);
            railcars = worker.level().getEntitiesOfClass(TrainVehicle.class, worker.getBoundingBox().inflate(range),
                TrainVehicle::isAlive).stream().map(Entity::getBoundingBox).toList();
        }

        @Override
        public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob worker) {
            double halfWidth = worker.getBbWidth() / 2.0;
            double centerX = x + 0.5, centerZ = z + 0.5;
            for (AABB car : railcars) {
                if (car.intersects(centerX - halfWidth, y, centerZ - halfWidth,
                    centerX + halfWidth, y + worker.getBbHeight(), centerZ + halfWidth)) return PathType.BLOCKED;
            }
            return super.getPathTypeOfMob(context, x, y, z, worker);
        }

        @Override
        public void done() {
            railcars = List.of();
            super.done();
        }
    }
}
