package fr.hardel.leafs.mixin.world.level.chunk.storage;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import fr.hardel.leafs.access.LevelChunksBoundAccess;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.storage.PendingWrite;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Mixin(IOWorker.class)
public abstract class IOWorkerMixin implements LevelChunksBoundAccess {
    @Unique
    private @Nullable LevelChunks leafs$chunks;

    @Override
    public void leafs$bindChunks(LevelChunks chunks) {
        leafs$chunks = chunks;
    }

    @WrapMethod(method = "loadAsync")
    private CompletableFuture<Optional<CompoundTag>> leafs$loadWhatIsOnItsWay(ChunkPos pos, Operation<CompletableFuture<Optional<CompoundTag>>> original) {
        PendingWrite pending = leafs$pending(pos);
        return pending == null ? original.call(pos) : leafs$self().submitThrowingTask(() -> Optional.of(pending.read()));
    }

    @WrapMethod(method = "scanChunk")
    private CompletableFuture<Void> leafs$scanWhatIsOnItsWay(ChunkPos pos, StreamTagVisitor visitor, Operation<CompletableFuture<Void>> original) {
        PendingWrite pending = leafs$pending(pos);
        return pending == null ? original.call(pos, visitor) : leafs$self().submitThrowingTask(() -> {
            pending.scan(visitor);
            return null;
        });
    }

    @WrapMethod(method = "synchronize")
    private CompletableFuture<Void> leafs$flushWhatIsOnItsWay(boolean flush, Operation<CompletableFuture<Void>> original) {
        return leafs$chunks == null ? original.call(flush) : leafs$chunks.writes().settled().thenCompose(_ -> original.call(flush));
    }

    @Unique
    private @Nullable PendingWrite leafs$pending(ChunkPos pos) {
        return leafs$chunks == null ? null : leafs$chunks.writes().pending(pos);
    }

    @Unique
    private IOWorker leafs$self() {
        return (IOWorker) (Object) this;
    }
}
