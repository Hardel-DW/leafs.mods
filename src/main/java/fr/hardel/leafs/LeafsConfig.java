package fr.hardel.leafs;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.MobCategory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;

public record LeafsConfig(
    int regionThreads,
    int chunkThreads,
    int sectionSize,
    int regionMergeDistance,
    int regionBufferDistance,
    boolean sharedCollections,
    Debug debug,
    Gameplay gameplay
) {
    public static final int ALL_CORES = -1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path file;

    public record Debug(int watchdogWarnSeconds, boolean perRegionLogs, int slowTaskWarnMillis) {
        public static final int DISABLED = -1;

        public long watchdogWarnNanos() {
            return nanos(watchdogWarnSeconds, 1_000_000_000L);
        }

        public long slowTaskNanos() {
            return nanos(slowTaskWarnMillis, 1_000_000L);
        }

        private static long nanos(int value, long unit) {
            return value < 0 ? Long.MAX_VALUE : value * unit;
        }
    }

    public record Gameplay(MobCapScope mobCapScope, Map<MobCategory, Integer> mobCap) {
        public int mobCap(MobCategory category) {
            return mobCap.getOrDefault(category, category.getMaxInstancesPerChunk());
        }
    }

    public enum MobCapScope implements StringRepresentable {
        LEVEL("level"),
        REGION("region");

        private final String name;

        MobCapScope(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public enum Setting {
        REGION_THREADS("region_threads", LeafsConfig::regionThreads, true),
        CHUNK_THREADS("chunk_threads", LeafsConfig::chunkThreads, true),
        SECTION_SIZE("section_size", LeafsConfig::sectionSize, false),
        REGION_MERGE_DISTANCE("region_merge_distance", LeafsConfig::regionMergeDistance, false),
        REGION_BUFFER_DISTANCE("region_buffer_distance", LeafsConfig::regionBufferDistance, false);

        private final String key;
        private final ToIntFunction<LeafsConfig> getter;
        private final boolean hardware;

        Setting(String key, ToIntFunction<LeafsConfig> getter, boolean hardware) {
            this.key = key;
            this.getter = getter;
            this.hardware = hardware;
        }

        public String key() {
            return key;
        }

        public boolean hardware() {
            return hardware;
        }

        public int read(LeafsConfig config) {
            return getter.applyAsInt(config);
        }

        public static Optional<Setting> byKey(String key) {
            return Arrays.stream(values()).filter(setting -> setting.key.equals(key)).findFirst();
        }
    }

    private static Codec<Integer> threads(Setting setting) {
        return atMost(setting.key(), 1024, "negative uses all cores")
            .validate(value -> value == 0
                ? DataResult.error(() -> "%s 0 is invalid: negative uses all cores".formatted(setting.key()))
                : DataResult.success(value));
    }

    private static final Codec<Integer> SECTION_SIZE = Codec.intRange(2, 256)
        .validate(value -> Integer.bitCount(value) == 1
            ? DataResult.success(value)
            : DataResult.error(() -> "section_size must be a power of two: 2, 4, 8, 16, 32, 64, 128 or 256"));

    private static Codec<Integer> atMost(String key, int max, String negative) {
        return Codec.INT.validate(value -> value > max
            ? DataResult.error(() -> "%s must be at most %s, %s".formatted(key, max, negative))
            : DataResult.success(value));
    }

    private static final Codec<Integer> WATCHDOG_WARN_SECONDS = atMost("watchdog_warn_seconds", 600, "negative disables it")
        .validate(value -> value == 0
            ? DataResult.error(() -> "watchdog_warn_seconds 0 is invalid: negative disables it")
            : DataResult.success(value));

    private static final MapCodec<Debug> DEBUG = RecordCodecBuilder.mapCodec(builder -> builder.group(
        WATCHDOG_WARN_SECONDS.lenientOptionalFieldOf("watchdog_warn_seconds", Debug.DISABLED).forGetter(Debug::watchdogWarnSeconds),
        Codec.BOOL.lenientOptionalFieldOf("per_region_logs", false).forGetter(Debug::perRegionLogs),
        atMost("slow_task_warn_millis", 60_000, "negative disables it").lenientOptionalFieldOf("slow_task_warn_millis", Debug.DISABLED).forGetter(Debug::slowTaskWarnMillis)
    ).apply(builder, Debug::new));

    private static final MapCodec<Gameplay> GAMEPLAY = RecordCodecBuilder.mapCodec(builder -> builder.group(
        StringRepresentable.fromEnum(MobCapScope::values).lenientOptionalFieldOf("mob_cap_scope", MobCapScope.LEVEL).forGetter(Gameplay::mobCapScope),
        Codec.unboundedMap(MobCategory.CODEC, Codec.intRange(0, 100_000)).lenientOptionalFieldOf("mob_cap", vanillaMobCaps()).forGetter(Gameplay::mobCap)
    ).apply(builder, Gameplay::new));

    private static final Codec<LeafsConfig> CODEC = RecordCodecBuilder.create(builder -> builder.group(
        threads(Setting.REGION_THREADS).lenientOptionalFieldOf(Setting.REGION_THREADS.key(), ALL_CORES).forGetter(LeafsConfig::regionThreads),
        threads(Setting.CHUNK_THREADS).lenientOptionalFieldOf(Setting.CHUNK_THREADS.key(), ALL_CORES).forGetter(LeafsConfig::chunkThreads),
        SECTION_SIZE.lenientOptionalFieldOf(Setting.SECTION_SIZE.key(), 2).forGetter(LeafsConfig::sectionSize),
        Codec.intRange(1, 8).lenientOptionalFieldOf(Setting.REGION_MERGE_DISTANCE.key(), 1).forGetter(LeafsConfig::regionMergeDistance),
        Codec.intRange(1, 8).lenientOptionalFieldOf(Setting.REGION_BUFFER_DISTANCE.key(), 1).forGetter(LeafsConfig::regionBufferDistance),
        Codec.BOOL.lenientOptionalFieldOf(LeafsPreLaunch.SHARED_COLLECTIONS_KEY, false).forGetter(LeafsConfig::sharedCollections),
        DEBUG.codec().lenientOptionalFieldOf("debug", defaultsOf(DEBUG.codec())).forGetter(LeafsConfig::debug),
        GAMEPLAY.codec().lenientOptionalFieldOf("gameplay", defaultsOf(GAMEPLAY.codec())).forGetter(LeafsConfig::gameplay)
    ).apply(builder, LeafsConfig::new));

    private static LeafsConfig instance = defaults();

    private static Map<MobCategory, Integer> vanillaMobCaps() {
        Map<MobCategory, Integer> caps = new EnumMap<>(MobCategory.class);
        for (MobCategory category : MobCategory.values()) {
            if (category != MobCategory.MISC) {
                caps.put(category, category.getMaxInstancesPerChunk());
            }
        }

        return caps;
    }

    public static void register(Path configDir, Path gameDir) {
        file = configDir.resolve("%s.json".formatted(Leafs.MOD_ID));
        if (Files.notExists(file)) {
            writeServerProperty(gameDir.resolve("server.properties"), "sync-chunk-writes", "false");
        }

        instance = load(file);
    }

    static void writeServerProperty(Path propertiesFile, String key, String value) {
        try {
            List<String> lines = Files.notExists(propertiesFile) ? new ArrayList<>() : new ArrayList<>(Files.readAllLines(propertiesFile));
            String prefix = "%s=".formatted(key);
            lines.removeIf(line -> line.startsWith(prefix));
            lines.add("%s%s".formatted(prefix, value));
            Files.write(propertiesFile, lines);
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to update %s".formatted(propertiesFile), exception);
        }
    }

    public static LeafsConfig get() {
        return instance;
    }

    public static LeafsConfig defaults() {
        return defaultsOf(CODEC);
    }

    static LeafsConfig load(Path file) {
        return Files.notExists(file) ? write(file, defaults()) : parse(read(file));
    }

    public static void rewrite(Setting setting, int value) {
        rewrite(file, setting, value);
    }

    static void rewrite(Path file, Setting setting, int value) {
        JsonElement read = read(file);
        JsonObject json = read.isJsonObject() ? read.getAsJsonObject() : new JsonObject();
        json.addProperty(setting.key(), value);
        LeafsConfig config = parse(json);
        if (setting.read(config) != value)
            throw new IllegalArgumentException("%s %s is invalid".formatted(setting.key(), value));

        write(file, config);
    }

    public int effectiveRegionThreads() {
        return effective(regionThreads, Runtime.getRuntime().availableProcessors());
    }

    public int effectiveChunkThreads() {
        return effective(chunkThreads, Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
    }

    private static int effective(int threads, int allCores) {
        return threads > 0 ? threads : allCores;
    }

    public int sectionShift() {
        return Integer.numberOfTrailingZeros(sectionSize);
    }

    private static <T> T defaultsOf(Codec<T> codec) {
        return codec.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow();
    }

    private static JsonObject encode(LeafsConfig config) {
        return CODEC.encodeStart(JsonOps.INSTANCE, config).getOrThrow().getAsJsonObject();
    }

    private static LeafsConfig parse(JsonElement json) {
        return CODEC.parse(JsonOps.INSTANCE, json).result().orElseGet(LeafsConfig::defaults);
    }

    private static JsonElement read(Path file) {
        try {
            return JsonParser.parseString(Files.readString(file));
        } catch (JsonParseException exception) {
            return new JsonObject();
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to read %s".formatted(file), exception);
        }
    }

    private static LeafsConfig write(Path file, LeafsConfig config) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "%s%s".formatted(GSON.toJson(encode(config)), System.lineSeparator()));
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to write %s".formatted(file), exception);
        }

        return config;
    }
}
