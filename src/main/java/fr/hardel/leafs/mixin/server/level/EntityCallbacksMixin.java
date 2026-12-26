package fr.hardel.leafs.mixin.server.level;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.leafs.tick.RegionWorldData;
import fr.hardel.leafs.tick.WorldTickContext;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;

@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks")
public abstract class EntityCallbacksMixin {

    @WrapOperation(method = "onTickingStart(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;add(Lnet/minecraft/world/entity/Entity;)V"))
    private void leafs$intoTheRegionList(EntityTickList instance, Entity entity, Operation<Void> original) {
        RegionWorldData ticking = WorldTickContext.activeFor(entity.level());
        if (ticking != null) {
            ticking.entities().add(entity);
        }
    }

    @WrapOperation(method = "onTickingEnd(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;remove(Lnet/minecraft/world/entity/Entity;)V"))
    private void leafs$noLevelTickListRemoval(EntityTickList instance, Entity entity, Operation<Void> original) {
    }

    @WrapOperation(method = "onTrackingStart(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE", target = "Ljava/util/Set;add(Ljava/lang/Object;)Z"))
    private boolean leafs$noLevelMobSet(Set<Mob> instance, Object mob, Operation<Boolean> original) {
        return true;
    }

    @WrapOperation(method = "onTrackingEnd(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE", target = "Ljava/util/Set;remove(Ljava/lang/Object;)Z"))
    private boolean leafs$noLevelMobSetRemoval(Set<Mob> instance, Object mob, Operation<Boolean> original) {
        return true;
    }
}
