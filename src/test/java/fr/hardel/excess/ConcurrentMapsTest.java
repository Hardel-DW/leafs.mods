package fr.hardel.excess;

import fr.hardel.TestThreads;
import it.unimi.dsi.fastutil.ints.Int2ObjectFunction;
import it.unimi.dsi.fastutil.longs.Long2ObjectFunction;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.shorts.Short2ObjectFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrentMapsTest {
    private static final long[] KEYS = {0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, (7L << 32) | 3L, (-12L << 32) | (45L & 0xFFFFFFFFL)};

    private record Filled(ObjectSet<? extends Map.Entry<?, ?>> entries, Object key, Object value, Object otherValue) {
    }

    static Stream<UnaryOperator<Supplier<Object>>> lookups() {
        ConcurrentInt2ObjectMap<Object> ints = new ConcurrentInt2ObjectMap<>();
        ConcurrentInt2ObjectMap<Object> fastutilInts = new ConcurrentInt2ObjectMap<>();
        ConcurrentLong2ObjectMap<Object> longs = new ConcurrentLong2ObjectMap<>();
        ConcurrentLong2ObjectMap<Object> fastutilLongs = new ConcurrentLong2ObjectMap<>();
        ConcurrentShort2ObjectMap<Object> shorts = new ConcurrentShort2ObjectMap<>();
        ConcurrentShort2ObjectMap<Object> fastutilShorts = new ConcurrentShort2ObjectMap<>();
        return Stream.of(
            build -> () -> ints.computeIfAbsent(4, (IntFunction<Object>) _ -> build.get()),
            build -> () -> fastutilInts.computeIfAbsent(4, (Int2ObjectFunction<Object>) _ -> build.get()),
            build -> () -> longs.computeIfAbsent(4L, (LongFunction<Object>) _ -> build.get()),
            build -> () -> fastutilLongs.computeIfAbsent(4L, (Long2ObjectFunction<Object>) _ -> build.get()),
            build -> () -> shorts.computeIfAbsent((short) 4, (IntFunction<Object>) _ -> build.get()),
            build -> () -> fastutilShorts.computeIfAbsent((short) 4, (Short2ObjectFunction<Object>) _ -> build.get()));
    }

    static Stream<Filled> filledMaps() {
        ConcurrentInt2ObjectMap<String> ints = new ConcurrentInt2ObjectMap<>();
        ints.put(3, "c");
        ConcurrentLong2ObjectMap<String> longs = new ConcurrentLong2ObjectMap<>();
        longs.put(3L, "c");
        ConcurrentShort2ObjectMap<String> shorts = new ConcurrentShort2ObjectMap<>();
        shorts.put((short) 3, "c");
        ConcurrentObject2BooleanMap<String> booleans = new ConcurrentObject2BooleanMap<>();
        booleans.put("three", true);
        return Stream.of(
            new Filled(ints.int2ObjectEntrySet(), 3, "c", "d"),
            new Filled(longs.long2ObjectEntrySet(), 3L, "c", "d"),
            new Filled(shorts.short2ObjectEntrySet(), (short) 3, "c", "d"),
            new Filled(booleans.object2BooleanEntrySet(), "three", true, false));
    }

    @ParameterizedTest
    @MethodSource("lookups")
    void aLookupRacingAnotherBuildsOnce(UnaryOperator<Supplier<Object>> lookup) throws InterruptedException {
        CountDownLatch building = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger builds = new AtomicInteger();
        Supplier<Object> found = lookup.apply(() -> {
            if (builds.incrementAndGet() == 1) {
                building.countDown();
                TestThreads.await(finish);
            }

            return new Object();
        });
        AtomicReference<Object> firstBuilt = new AtomicReference<>();
        AtomicReference<Object> secondBuilt = new AtomicReference<>();

        Thread first = Thread.ofPlatform().daemon().start(() -> firstBuilt.set(found.get()));
        TestThreads.await(building);
        Thread second = Thread.ofPlatform().daemon().start(() -> secondBuilt.set(found.get()));
        TestThreads.awaitParked(second);
        int buildsWhileTheFirstRuns = builds.get();
        finish.countDown();
        first.join();
        second.join();

        assertEquals(1, buildsWhileTheFirstRuns, "the second lookup waits for the first build");
        assertSame(firstBuilt.get(), secondBuilt.get());
        assertEquals(1, builds.get());
    }

    @ParameterizedTest
    @MethodSource("filledMaps")
    void theEntriesReadTheMap(Filled filled) {
        ObjectSet<? extends Map.Entry<?, ?>> entries = filled.entries();

        assertEquals(1, entries.size());
        assertEquals(List.of(Map.entry(filled.key(), filled.value())), List.copyOf(entries));
        assertTrue(entries.contains(Map.entry(filled.key(), filled.value())));
        assertFalse(entries.contains(Map.entry(filled.key(), filled.otherValue())));
        assertFalse(entries.contains(Map.entry(List.of(), filled.value())), "a key of another type is absent");
    }

    @Test
    void pointOperationsAndDefaultReturnValue() {
        ConcurrentInt2ObjectMap<String> map = new ConcurrentInt2ObjectMap<>();
        assertNull(map.put(1, "a"));
        assertEquals("a", map.put(1, "b"));
        assertTrue(map.containsValue("b"));
        assertEquals("b", map.remove(1));
        assertFalse(map.containsKey(1));
        assertTrue(map.isEmpty());

        map.defaultReturnValue("none");
        assertEquals("none", map.get(1));
        assertEquals("none", map.remove(1));
    }

    @Test
    void mixedKeysRoundTripThroughEveryView() {
        ConcurrentLong2ObjectMap<String> map = new ConcurrentLong2ObjectMap<>();
        for (long key : KEYS) {
            assertEquals(Long.toString(key), map.computeIfAbsent(key, (LongFunction<String>) Long::toString));
        }

        LongOpenHashSet seen = new LongOpenHashSet();
        for (Long2ObjectMap.Entry<String> entry : map.long2ObjectEntrySet()) {
            assertEquals(Long.toString(entry.getLongKey()), entry.getValue());
            seen.add(entry.getLongKey());
        }

        assertEquals(new LongOpenHashSet(KEYS), seen);
        assertEquals(seen, map.keySet());
        for (long key : KEYS) {
            assertTrue(map.containsKey(key));
            assertEquals(Long.toString(key), map.get(key));
        }
    }

    @Test
    void everyRemappingSeesTheUnmixedKey() {
        ConcurrentLong2ObjectMap<Long> keys = new ConcurrentLong2ObjectMap<>();
        long key = (5L << 32) | 9L;
        keys.compute(key, (seen, _) -> seen);
        assertEquals(key, keys.get(key));
        keys.computeIfPresent(key, (seen, value) -> seen + value);
        assertEquals(2 * key, keys.get(key));
        keys.replaceAll((seen, _) -> seen);
        assertEquals(key, keys.get(key));
        keys.compute(key, (_, _) -> null);
        assertNull(keys.get(key));
    }

    @Test
    void aSetIteratesTheUnmixedKeys() {
        ConcurrentLongSet set = new ConcurrentLongSet();
        for (long key : KEYS) {
            set.add(key);
        }

        assertEquals(new LongOpenHashSet(KEYS), new LongOpenHashSet(set));
    }
}
