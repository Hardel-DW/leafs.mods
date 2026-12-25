package fr.hardel.leafs.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypeIds;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

public final class PoiStorageConcurrencyTest {
    private static final int CHUNKS = 64;
    private static final int PASSES = 400;

    /** 2026-09-04: eight regions restarted on Index -1 in the dirty set, a save flushing while a POI write marked. */
    @GameTest(maxTicks = HangGuard.TICKS)
    public void markingAndFlushingFromTwoThreadsKeepsTheDirtySetSound(GameTestHelper helper) {
        PoiManager pois = poiManager(helper.getLevel(), directory("leafs-poi"));
        succeedOnceDone(helper, pois, CompletableFuture.allOf(owner(pois, 0), owner(pois, CHUNKS)));
    }

    /** 2026-09-06: a region searching the exit portal read "no POI" instead of the file, and built a new portal next to the old one. Two readers of one stored section both get it, vanilla lets the second through before the first unpacked and throws. */
    @GameTest(maxTicks = HangGuard.TICKS)
    public void twoThreadsReadingAStoredSectionBothGetIt(GameTestHelper helper) {
        Path directory = directory("leafs-poi-read");
        PoiManager writer = poiManager(helper.getLevel(), directory);
        for (int chunk = 0; chunk < CHUNKS; chunk++) {
            writer.add(new BlockPos(chunk << 4, 64, 0), PoiTypes.ARMORER);
            writer.flush(new ChunkPos(chunk, 0));
        }

        writer.exists(new BlockPos(CHUNKS << 4, 64, 0), _ -> true);
        close(writer);
        PoiManager reader = poiManager(helper.getLevel(), directory);
        succeedOnceDone(helper, reader, CompletableFuture.allOf(reader(reader), reader(reader)));
    }

    private static void succeedOnceDone(GameTestHelper helper, PoiManager pois, CompletableFuture<Void> threads) {
        helper.succeedWhen(() -> {
            helper.assertTrue(threads.isDone(), "the threads are still working");
            threads.join();
            close(pois);
        });
    }

    private static CompletableFuture<Void> owner(PoiManager pois, int firstChunk) {
        return CompletableFuture.runAsync(() -> {
            for (int pass = 0; pass < PASSES; pass++) {
                for (int chunk = firstChunk; chunk < firstChunk + CHUNKS; chunk++) {
                    BlockPos pos = new BlockPos(chunk << 4 | pass & 15, 64, 0);
                    pois.add(pos, PoiTypes.ARMORER);
                    pois.remove(pos);
                    pois.flush(new ChunkPos(chunk, 0));
                }
            }
        });
    }

    private static CompletableFuture<Void> reader(PoiManager pois) {
        return CompletableFuture.runAsync(() -> {
            for (int chunk = 0; chunk < CHUNKS; chunk++) {
                BlockPos pos = new BlockPos(chunk << 4, 64, 0);
                if (!pois.exists(pos, type -> type.is(PoiTypeIds.ARMORER))) {
                    throw new AssertionError("the stored armorer at %s was not read".formatted(pos));
                }
            }
        });
    }

    private static PoiManager poiManager(ServerLevel level, Path directory) {
        return new PoiManager(new RegionStorageInfo("test", level.dimension(), "poi"), directory, DataFixers.getDataFixer(), false, level.registryAccess(), level);
    }

    private static Path directory(String name) {
        try {
            return Files.createTempDirectory(name);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void close(PoiManager pois) {
        try {
            pois.close();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
