package fr.hardel.leafs.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

public final class StructureStartsTest {
    private static final int POSITIONS = 16;
    private static final int COPIES = 4;

    @GameTest(maxTicks = HangGuard.TICKS)
    public void everyStructureStartsAlikeAloneAndInParallel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CompletableFuture<List<String>> differing = CompletableFuture.supplyAsync(() -> differing(level));
        helper.succeedWhen(() -> {
            helper.assertTrue(differing.isDone(), "the starts are still generating");
            helper.assertTrue(differing.join().isEmpty(), "starts generated in parallel match the ones generated alone, except %s".formatted(differing.join()));
        });
    }

    private static List<String> differing(ServerLevel level) {
        List<String> differing = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(12)) {
            level.registryAccess().lookupOrThrow(Registries.STRUCTURE).listElements().forEach(structure -> {
                List<Optional<CompoundTag>> alone = IntStream.range(0, POSITIONS).mapToObj(index -> start(level, structure, index)).toList();
                List<CompletableFuture<Boolean>> together = IntStream.range(0, POSITIONS * COPIES)
                    .mapToObj(index -> CompletableFuture.supplyAsync(() -> start(level, structure, index % POSITIONS).equals(alone.get(index % POSITIONS)), pool))
                    .toList();
                if (!together.stream().allMatch(CompletableFuture::join)) {
                    differing.add(structure.key().identifier().toString());
                }
            });
        }

        return differing;
    }

    @GameTest
    public void aStartReportedByAGenerationThreadReachesTheStructureCheckAtOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkGeneratorStructureState state = level.getChunkSource().getGeneratorState();
        ValidStart found = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).listElements()
            .filter(structure -> !state.getPlacementsForStructure(structure).isEmpty())
            .flatMap(structure -> IntStream.range(0, POSITIONS).mapToObj(index -> new ValidStart(structure, generated(level, structure, index))))
            .filter(candidate -> candidate.start() != null)
            .findFirst()
            .orElseThrow();
        ProtoChunk chunk = new ProtoChunk(found.start().getChunkPos(), UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
        chunk.setStartForStructure(found.structure().value(), found.start());
        CompletableFuture.runAsync(() -> level.onStructureStartsAvailable(chunk)).join();
        StructureCheckResult result = level.structureManager().checkStructurePresence(chunk.getPos(), found.structure().value(),
            state.getPlacementsForStructure(found.structure()).getFirst(), false);
        helper.assertTrue(result == StructureCheckResult.START_PRESENT, "the start a generation thread reports is checked without waiting for the server thread, got %s".formatted(result));
        helper.succeed();
    }

    private record ValidStart(Holder<Structure> structure, StructureStart start) {}

    private static Optional<CompoundTag> start(ServerLevel level, Holder<Structure> structure, int index) {
        return Optional.ofNullable(generated(level, structure, index)).map(start -> start.createTag(StructurePieceSerializationContext.fromLevel(level), start.getChunkPos()));
    }

    private static @Nullable StructureStart generated(ServerLevel level, Holder<Structure> structure, int index) {
        ChunkPos pos = new ChunkPos(1000 + index * 37, -700 + index * 53);
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        ChunkGeneratorStructureState state = level.getChunkSource().getGeneratorState();
        return structure.value().generate(structure, level.dimension(), level.registryAccess(), generator, generator.getBiomeSource(),
            state.randomState().createClimateSampler(SamplerContext.builder().enableCaches().build()), state.randomState(), level.getStructureTemplateManager(),
            state.getLevelSeed(), pos, level, _ -> true);
    }
}
