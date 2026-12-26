package fr.hardel.leafs.world;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionWorldData;
import fr.hardel.leafs.tick.WorldTickContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

public final class LevelBlockUpdates {

    private LevelBlockUpdates() {
    }

    public static void onBlockUpdated(ServerLevel level, BlockPos pos, BlockState old, BlockState current) {
        level.getChunkSource().blockChanged(pos);
        RegionWorldData ticking = WorldTickContext.activeFor(level);
        if (ticking == null) {
            ticking = LevelRegions.of(level).worldDataAt(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        }

        if (ticking == null) {
            level.getPathTypeCache().invalidate(pos);
            return;
        }

        ticking.pathTypeCache().invalidate(pos);
        VoxelShape oldShape = old.getCollisionShape(level, pos);
        VoxelShape newShape = current.getCollisionShape(level, pos);
        if (!Shapes.joinIsNotEmpty(oldShape, newShape, BooleanOp.NOT_SAME)) {
            return;
        }

        List<PathNavigation> navigationsToUpdate = new ObjectArrayList<>();
        ticking.entities().forEach(entity -> {
            if (entity instanceof Mob mob && mob.getNavigation().shouldRecomputePath(pos)) {
                navigationsToUpdate.add(mob.getNavigation());
            }
        });

        for (PathNavigation navigation : navigationsToUpdate) {
            navigation.recomputePath();
        }
    }
}
