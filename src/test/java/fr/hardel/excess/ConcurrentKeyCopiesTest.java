package fr.hardel.excess;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Collection;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentKeyCopiesTest {
    private static final int KEYS = 64;

    static Stream<LongSet> longSets() {
        return Stream.of(filled(new ConcurrentLongSet()), filled(new ConcurrentOrderedLongSet(42)));
    }

    static Stream<Collection<?>> views() {
        return Stream.of(filled(new ConcurrentLongSet()), filledMap().keySet(), filledMap().values());
    }

    private static ConcurrentLong2ObjectMap<String> filledMap() {
        ConcurrentLong2ObjectMap<String> map = new ConcurrentLong2ObjectMap<>();
        for (long key = 1; key <= KEYS; key++) {
            map.put(key, "v");
        }

        return map;
    }

    private static LongSet filled(LongSet set) {
        for (long key = 1; key <= KEYS; key++) {
            set.add(key);
        }

        return set;
    }

    @ParameterizedTest
    @MethodSource("longSets")
    void aCopyHoldsOnlyItsElementsWhileAnotherThreadRemoves(LongSet set) throws InterruptedException {
        AtomicBoolean copying = new AtomicBoolean(true);
        Thread churn = Thread.ofPlatform().daemon().start(() -> {
            while (copying.get()) {
                set.remove(1L);
                set.add(1L);
            }
        });

        int corrupted = 0;
        try {
            for (int round = 0; round < 10_000; round++) {
                if (Stream.of(set.toLongArray(), set.toArray(new long[0]), set.longStream().toArray()).anyMatch(copy -> LongArrayList.wrap(copy).contains(0L))) {
                    corrupted++;
                }
            }
        } finally {
            copying.set(false);
            churn.join();
        }

        assertEquals(0, corrupted, "copies holding a key that was never added");
    }

    @ParameterizedTest
    @MethodSource("views")
    void aStreamSurvivesARemovalDuringItsTraversal(Collection<?> view) {
        Object[] seen = view.stream().peek(_ -> view.clear()).toArray();

        assertTrue(seen.length > 0 && seen.length < KEYS, "the traversal saw %d elements after the clear".formatted(seen.length));
    }

    @Test
    void valuesStreamSurvivesGrowthDuringTraversal() {
        ConcurrentLong2ObjectMap<String> map = filledMap();
        long[] next = {KEYS + 1};
        Object[] seen = map.values().stream().peek(_ -> map.put(next[0]++, "grown")).toArray();

        assertTrue(seen.length >= KEYS, "the traversal lost entries while growing (%d)".formatted(seen.length));
    }
}
