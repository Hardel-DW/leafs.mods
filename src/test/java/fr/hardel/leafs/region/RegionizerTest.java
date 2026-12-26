package fr.hardel.leafs.region;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionizerTest {
    private RecordingCallbacks callbacks;
    private Regionizer<Object> regionizer;

    @BeforeEach
    void createRegionizer() {
        callbacks = new RecordingCallbacks();
        regionizer = new Regionizer<>(4, 1, 1, callbacks);
    }

    @Test
    void singleChunkCreatesARegionWithItsBuffer() {
        regionizer.addChunk(0, 0);

        Region<Object> region = regionizer.regionAt(0, 0);
        assertNotNull(region);
        assertEquals(RegionState.READY, region.state());
        assertEquals(9, region.sectionCount());
        assertEquals(1, region.chunkCount());
        assertEquals(9, regionizer.sections.size());
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void negativeCoordinatesUseFlooredSections() {
        regionizer.addChunk(-1, -1);
        regionizer.addChunk(-17, 3);

        assertEquals(1, regionizer.regionsView().size());
        assertSame(regionizer.regionAt(-1, -1), regionizer.regionAt(-17, 3));
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void bridgingChunkMergesTwoReadyRegions() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(80, 0);
        assertNotSame(regionizer.regionAt(0, 0), regionizer.regionAt(80, 0), "distant chunks start apart");

        regionizer.addChunk(40, 0);

        assertEquals(1, regionizer.regionsView().size());
        Region<Object> merged = regionizer.regionAt(40, 0);
        assertSame(merged, regionizer.regionAt(0, 0));
        assertSame(merged, regionizer.regionAt(80, 0));
        assertEquals(3, merged.chunkCount());
        assertEquals(1, callbacks.events.stream().filter(event -> event.startsWith("merge ")).count());
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void mergeIntoATickingRegionIsDeferredUntilItsRelease() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(80, 0);
        Region<Object> left = regionizer.regionAt(0, 0);
        Region<Object> right = regionizer.regionAt(80, 0);
        assertTrue(right.tryMarkTicking());

        regionizer.addChunk(40, 0);

        assertEquals(2, regionizer.regionsView().size());
        assertTrue(right.mergeIntoLater.contains(left));
        assertFalse(left.tryMarkTicking(), "a region expecting a merge must not tick");
        RegionizerAssertions.assertInvariants(regionizer, false);

        right.markNotTicking();

        assertEquals(1, regionizer.regionsView().size());
        assertEquals(RegionState.DEAD, right.state());
        assertSame(left, regionizer.regionAt(80, 0));
        assertTrue(left.tryMarkTicking());
        left.markNotTicking();
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void bridgingWhileEverythingTicksAdoptsIntoATickingRegion() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(80, 0);
        Region<Object> left = regionizer.regionAt(0, 0);
        Region<Object> right = regionizer.regionAt(80, 0);
        assertTrue(left.tryMarkTicking());
        assertTrue(right.tryMarkTicking());

        regionizer.addChunk(40, 0);

        assertEquals(2, regionizer.regionsView().size(), "a ticking neighbour adopts instead of spawning a target");
        Region<Object> target = regionizer.regionAt(40, 0);
        assertTrue(target == left || target == right);
        RegionizerAssertions.assertInvariants(regionizer, false);

        left.markNotTicking();
        right.markNotTicking();

        assertEquals(1, regionizer.regionsView().size());
        Region<Object> survivor = regionizer.regionAt(0, 0);
        assertSame(survivor, regionizer.regionAt(80, 0));
        assertTrue(survivor.tryMarkTicking());
        survivor.markNotTicking();
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void aTickingRegionKeepsItsIdentityWhenItsOwnLoaderReachesANewSection() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        assertTrue(region.tryMarkTicking());

        regionizer.addChunk(20, 0);

        assertEquals(1, regionizer.regionsView().size());
        assertSame(region, regionizer.regionAt(20, 0));

        region.markNotTicking();

        assertSame(region, regionizer.regionAt(0, 0));
        assertSame(region, regionizer.regionAt(20, 0));
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void removingTheLastChunkKillsTheRegionOnRelease() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);

        regionizer.removeChunk(0, 0);

        assertEquals(9, region.deadSectionKeys.size(), "all sections should be dead once the only chunk is gone");
        RegionizerAssertions.assertInvariants(regionizer, true);

        assertTrue(region.tryMarkTicking());
        region.markNotTicking();

        assertEquals(RegionState.DEAD, region.state());
        assertTrue(regionizer.regionsView().isEmpty());
        assertTrue(regionizer.sections.isEmpty());
        assertNull(regionizer.regionAt(0, 0));
    }

    @Test
    void removingTheMiddleOfAChainSplitsTheRegionOnRelease() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(32, 0);
        regionizer.addChunk(64, 0);
        regionizer.addChunk(96, 0);
        assertEquals(1, regionizer.regionsView().size());
        Region<Object> parent = regionizer.regionAt(0, 0);

        regionizer.removeChunk(32, 0);
        regionizer.removeChunk(64, 0);
        assertTrue(parent.tryMarkTicking());
        parent.markNotTicking();

        assertEquals(RegionState.DEAD, parent.state());
        assertEquals(2, regionizer.regionsView().size());
        Region<Object> west = regionizer.regionAt(0, 0);
        Region<Object> east = regionizer.regionAt(96, 0);
        assertNotSame(west, east);
        assertEquals(1, west.chunkCount());
        assertEquals(1, east.chunkCount());
        assertEquals(1, callbacks.events.stream().filter(event -> event.startsWith("split ")).count());
        RegionizerAssertions.assertInvariants(regionizer, true);
    }

    @Test
    void aRegionReadsTheSectionsItTakes() {
        regionizer.addChunk(0, 0);

        assertEquals(9, changedOf(regionizer.regionAt(0, 0)).size());
        assertTrue(changedOf(regionizer.regionAt(0, 0)).isEmpty(), "a section read once is not handed over again");
    }

    @Test
    void aChangedSectionWaitsOnceForItsRegion() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        changedOf(region);

        regionizer.markChanged(3, 3);
        regionizer.markChanged(5, 9);

        assertEquals(List.of(CoordinateKey.pack(0, 0)), changedOf(region));
    }

    @Test
    void aChangeWhereNoRegionStandsIsNotKept() {
        regionizer.markChanged(800, 800);
        regionizer.addChunk(0, 0);
        changedOf(regionizer.regionAt(0, 0));

        regionizer.markChanged(800, 800);

        assertTrue(changedOf(regionizer.regionAt(0, 0)).isEmpty());
    }

    @Test
    void theRegionThatTakesASectionByAMergeReadsIt() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(80, 0);
        Region<Object> left = regionizer.regionAt(0, 0);
        Region<Object> right = regionizer.regionAt(80, 0);
        Set<Long> ofLeft = LongStream.of(left.sectionKeySnapshot()).boxed().collect(Collectors.toSet());
        Set<Long> ofRight = LongStream.of(right.sectionKeySnapshot()).boxed().collect(Collectors.toSet());
        changedOf(left);
        changedOf(right);

        regionizer.addChunk(40, 0);
        Region<Object> survivor = regionizer.regionAt(40, 0);

        assertTrue(changedOf(survivor).containsAll(survivor == left ? ofRight : ofLeft), "the survivor reads every section it took from the other region");
    }

    @Test
    void aThreadThatAsksToHoldARegionGoesBeforeItsNextTick() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        assertTrue(region.tryMarkTicking());

        region.askHold();
        region.markNotTicking();

        assertFalse(region.tryMarkTicking(), "the next tick waits for the thread that asked");
        assertTrue(region.tryHold());
        region.holdAnswered();
        region.markNotTicking();
        assertTrue(region.tryMarkTicking(), "the region ticks again once held and released");
        region.markNotTicking();
    }

    @Test
    void aRefusedStartRunsOnceAsSoonAsTheTickInFlightEnds() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        List<String> starts = new ArrayList<>();
        assertTrue(region.tryMarkTicking());
        region.whenStartable(() -> starts.add("start"));
        assertEquals(List.of(), starts);

        region.markNotTicking();
        assertEquals(List.of("start"), starts);

        assertTrue(region.tryMarkTicking());
        region.markNotTicking();
        assertEquals(List.of("start"), starts, "a start that ran is forgotten");
    }

    @Test
    void aStartAskedAfterTheReleaseRunsAtOnce() {
        regionizer.addChunk(0, 0);
        List<String> starts = new ArrayList<>();
        regionizer.regionAt(0, 0).whenStartable(() -> starts.add("start"));
        assertEquals(List.of("start"), starts);
    }

    @Test
    void aRefusedStartWaitsForTheThreadThatAskedToHold() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        List<String> starts = new ArrayList<>();
        region.askHold();
        region.whenStartable(() -> starts.add("start"));
        assertTrue(region.tryHold());
        region.holdAnswered();
        assertEquals(List.of(), starts, "the region is still held");
        region.markNotTicking();
        assertEquals(List.of("start"), starts);

        region.askHold();
        region.whenStartable(() -> starts.add("given up"));
        region.holdAnswered();
        assertEquals(List.of("start", "given up"), starts, "a hold given up frees the region too");
    }

    @Test
    void aRefusedStartRunsWhenTheMergeItWaitsForEnds() {
        regionizer.addChunk(0, 0);
        regionizer.addChunk(80, 0);
        Region<Object> left = regionizer.regionAt(0, 0);
        Region<Object> right = regionizer.regionAt(80, 0);
        assertTrue(right.tryMarkTicking());
        regionizer.addChunk(40, 0);
        List<String> starts = new ArrayList<>();
        assertFalse(left.tryMarkTicking());
        left.whenStartable(() -> starts.add("start"));
        assertEquals(List.of(), starts);

        right.markNotTicking();

        assertSame(left, regionizer.regionAt(80, 0));
        assertEquals(List.of("start"), starts);
    }

    @Test
    void aStartCallbackRunsOutsideTheWriteLock() {
        regionizer.addChunk(0, 0);
        Region<Object> region = regionizer.regionAt(0, 0);
        assertTrue(region.tryMarkTicking());
        boolean[] reentered = {false};
        region.whenStartable(() -> {
            reentered[0] = region.tryMarkTicking();
            if (reentered[0]) {
                region.markNotTicking();
            }
        });

        region.markNotTicking();
        assertTrue(reentered[0]);
    }

    private static List<Long> changedOf(Region<Object> region) {
        List<Long> sections = new ArrayList<>();
        region.takeChanged(sections::add);
        return sections;
    }
}
