package fr.hardel.leafs;

import fr.hardel.leafs.chunk.holder.Demands;
import fr.hardel.leafs.chunk.pool.PoolLightExecutor;
import fr.hardel.leafs.command.LeafsCommand;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Leafs implements ModInitializer {
    public static final String MOD_ID = "leafs";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        FabricLoader loader = FabricLoader.getInstance();
        LeafsConfig.register(loader.getConfigDir(), loader.getGameDir());
        LeafsConfig config = LeafsConfig.get();
        LOGGER.info("Leafs initialised - {} region workers, {} chunk workers, {}x{}-chunk sections", config.effectiveRegionThreads(), config.effectiveChunkThreads(), config.sectionSize(), config.sectionSize());
        Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "demand"), Demands.TYPE);
        if (loader.isModLoaded("firefly")) {
            PoolLightExecutor.lendToFirefly();
        }

        CommandRegistrationCallback.EVENT.register((dispatcher, _, _) -> dispatcher.register(LeafsCommand.node()));
    }
}
