package fr.hardel.leafs.mixin.server.level;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.TickingManager;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets = "net.minecraft.server.level.ServerChunkCache$MainThreadExecutor")
public abstract class ChunkMainThreadExecutorMixin implements LevelBoundAccess {
    @Unique
    private ServerLevel leafs$level;

    @Override
    public void leafs$bindLevel(ServerLevel level) {
        leafs$level = level;
    }

    @WrapMethod(method = "pollTask")
    private boolean leafs$pumpWithTheOwnedInboxes(Operation<Boolean> original) {
        if (original.call()) {
            return true;
        }

        if (TickingManager.of(leafs$level.getServer()).halted()) {
            return LevelRegions.of(leafs$level).drainInboxes() > 0;
        }

        RegionBorrow borrow = RegionBorrow.current();
        return borrow != null && borrow.pollInboxes();
    }
}
