package fr.hardel.leafs.mixin.fabric;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import fr.hardel.leafs.thread.SharedStateMonitor;
import net.fabricmc.fabric.impl.lookup.block.BlockApiCacheImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ServerLevel.class, priority = 1100)
public abstract class FabricApiLookupCacheShim {

    @WrapMethod(method = "fabric_registerCache", remap = false)
    private void leafs$lockedRegister(BlockPos pos, BlockApiCacheImpl<?, ?> cache, Operation<Void> original) {
        SharedStateMonitor.run(this, () -> original.call(pos, cache));
    }

    @WrapMethod(method = "fabric_invalidateCache", remap = false)
    private void leafs$lockedInvalidate(BlockPos pos, Operation<Void> original) {
        SharedStateMonitor.run(this, () -> original.call(pos));
    }
}
