package fr.hardel.leafs.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionState;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionTicker;
import fr.hardel.leafs.tick.TickingManager;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

public final class RegionsCommand {
    private RegionsCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("regions")
            .executes(context -> overview(context.getSource()))
            .then(Commands.argument("dimension", DimensionArgument.dimension())
                .executes(context -> detail(context.getSource(), DimensionArgument.getDimension(context, "dimension"))));
    }

    private static int overview(CommandSourceStack source) {
        List<LevelRegions> levels = TickingManager.of(source.getServer()).levels();
        long now = System.nanoTime();
        double serverTps = levels.isEmpty() ? 0 : levels.getFirst().stages().sample(now).tps();
        source.sendSuccess(() -> Component.empty()
            .append(Component.literal("Leafs ").withStyle(ChatFormatting.GREEN))
            .append(CommandText.gray("%d region workers, server thread ".formatted(LeafsConfig.get().effectiveRegionThreads())))
            .append(CommandText.tps(serverTps)), false);

        levels.forEach(regions -> source.sendSuccess(() -> overviewLine(regions, now), false));
        playerLine(source, now);
        source.sendSuccess(() -> Component.literal("/leafs regions <dimension> shows each region").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC), false);
        return levels.size();
    }

    private static Component overviewLine(LevelRegions regions, long now) {
        List<RegionTicker> live = liveRegions(regions);
        MutableComponent line = Component.empty()
            .append(dimension(regions.level()))
            .append(CommandText.stat("regions", live.size()))
            .append(CommandText.stat("chunks", regions.chunkCount()))
            .append(CommandText.stat("entities", regions.entityCount()))
            .append(CommandText.stat("serial", CommandText.rate(regions.stages().sample(now))));

        live.stream().min(Comparator.comparingDouble(ticker -> ticker.stages().sample(now).tps())).ifPresent(slowest -> line
            .append(CommandText.stat("slowest", CommandText.white("R#%s".formatted(slowest.id()))))
            .append(CommandText.sep()).append(CommandText.tps(slowest.stages().sample(now).tps())));

        return line;
    }

    private static int detail(CommandSourceStack source, ServerLevel level) {
        LevelRegions regions = LevelRegions.of(level);
        List<RegionTicker> live = liveRegions(regions);
        long now = System.nanoTime();
        source.sendSuccess(() -> Component.empty()
            .append(dimension(level))
            .append(CommandText.stat("regions", live.size()))
            .append(CommandText.stat("sections", regions.sections())).append(CommandText.gray(" (%d dead)".formatted(regions.deadSections())))
            .append(CommandText.stat("created", regions.created()))
            .append(CommandText.stat("destroyed", regions.destroyed()))
            .append(CommandText.stat("merged", regions.merged()))
            .append(CommandText.stat("split", regions.split())), false);

        ServerPlayer player = source.getPlayer();
        RegionTicker mine = player == null || player.level() != level ? null : tickerOf(player);
        live.forEach(ticker -> source.sendSuccess(() -> detailLine(ticker, ticker == mine, now), false));
        return live.size();
    }

    private static Component detailLine(RegionTicker ticker, boolean mine, long now) {
        MutableComponent line = Component.empty()
            .append(CommandText.sep()).append(CommandText.white("R#%s".formatted(ticker.id())))
            .append(CommandText.sep()).append(state(ticker.region().state()))
            .append(CommandText.sep()).append(CommandText.rate(ticker.stages().sample(now)))
            .append(CommandText.stat("chunks", ticker.chunkCount()))
            .append(CommandText.stat("entities", ticker.entityCount()));

        return mine ? line.append(CommandText.sep()).append(Component.literal("<- you").withStyle(ChatFormatting.GOLD)) : line;
    }

    private static void playerLine(CommandSourceStack source, long now) {
        ServerPlayer player = source.getPlayer();
        RegionTicker ticker = player == null ? null : tickerOf(player);
        if (ticker == null) {
            return;
        }

        source.sendSuccess(() -> Component.empty()
            .append(Component.literal("You ").withStyle(ChatFormatting.GOLD))
            .append(CommandText.white("R#%s".formatted(ticker.id())))
            .append(CommandText.gray(" in ")).append(dimension(player.level()))
            .append(CommandText.sep()).append(CommandText.rate(ticker.stages().sample(now))), false);
    }

    private static @Nullable RegionTicker tickerOf(ServerPlayer player) {
        Region<RegionTicker> region = LevelRegions.of(player.level()).regionizer().regionAt(player.chunkPosition().x(), player.chunkPosition().z());
        return region == null ? null : region.data();
    }

    private static List<RegionTicker> liveRegions(LevelRegions regions) {
        return regions.regionizer().regionsView().stream().map(Region::data).filter(RegionTicker::alive).sorted(Comparator.comparingLong(RegionTicker::id)).toList();
    }

    private static Component dimension(ServerLevel level) {
        return Component.literal(level.dimension().identifier().toShortString()).withStyle(ChatFormatting.AQUA);
    }

    private static Component state(RegionState value) {
        ChatFormatting color = switch (value) {
            case TICKING -> ChatFormatting.AQUA;
            case READY -> ChatFormatting.GREEN;
            case DEAD -> ChatFormatting.DARK_RED;
        };

        return Component.literal(value.name()).withStyle(color);
    }
}
