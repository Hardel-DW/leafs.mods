package fr.hardel.leafs;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import fr.hardel.shared.transform.KnotSharedTransformer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class LeafsPreLaunch implements PreLaunchEntrypoint {
    static final String SHARED_COLLECTIONS_KEY = "shared_collections";
    private static final String SHARED_COLLECTIONS_PROPERTY = "leafs.sharedCollections";
    private static final Logger LOGGER = LoggerFactory.getLogger(Leafs.MOD_ID);

    @Override
    public void onPreLaunch() {
        if (!sharedCollectionsEnabled(FabricLoader.getInstance().getConfigDir())) {
            return;
        }

        KnotSharedTransformer.install();
        LOGGER.info("Leafs shares the collections of mods between regions ({} is on)", SHARED_COLLECTIONS_KEY);
    }

    private static boolean sharedCollectionsEnabled(Path configDir) {
        String override = System.getProperty(SHARED_COLLECTIONS_PROPERTY);
        if (override != null) {
            return Boolean.parseBoolean(override);
        }

        Path file = configDir.resolve("%s.json".formatted(Leafs.MOD_ID));
        return Files.exists(file) && readSharedCollections(file);
    }

    private static boolean readSharedCollections(Path file) {
        try {
            return JsonParser.parseString(Files.readString(file)) instanceof JsonObject config
                && config.get(SHARED_COLLECTIONS_KEY) instanceof JsonPrimitive value
                && value.isBoolean()
                && value.getAsBoolean();

        } catch (JsonParseException exception) {
            return false;
        } catch (IOException exception) {
            throw new UncheckedIOException("Unable to read %s".formatted(file), exception);
        }
    }
}
