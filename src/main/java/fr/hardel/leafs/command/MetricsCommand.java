package fr.hardel.leafs.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import fr.hardel.leafs.chunk.pool.ChunkTask;
import fr.hardel.leafs.chunk.pool.ReservationBlocks;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.metrics.DeferReason;
import fr.hardel.leafs.tick.metrics.DeferStats;
import fr.hardel.leafs.tick.metrics.ServerMetrics;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Locale;

public final class MetricsCommand {

    private MetricsCommand() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("metrics").executes(context -> report(context.getSource()));
    }

    private static int report(CommandSourceStack source) {
        TickingManager ticking = TickingManager.of(source.getServer());
        ServerMetrics metrics = ticking.metrics();
        source.sendSuccess(() -> Component.literal("deferred").withStyle(ChatFormatting.AQUA), false);

        DeferStats defers = metrics.deferStats();
        for (DeferReason reason : DeferReason.values()) {
            long deferred = defers.deferrals(reason).perMinute();
            long dropped = defers.drops(reason).perMinute();
            if (deferred == 0 && dropped == 0) {
                continue;
            }

            MutableComponent line = Component.empty()
                .append(CommandText.gray("  %s".formatted(reason.name().toLowerCase(Locale.ROOT).replace('_', ' '))))
                .append(CommandText.stat("deferred", perMinute(deferred)));
            if (dropped > 0) {
                line.append(CommandText.stat("dropped", perMinute(dropped)));
            }

            source.sendSuccess(() -> line, false);
        }

        source.sendSuccess(() -> Component.empty()
            .append(Component.literal("flow").withStyle(ChatFormatting.AQUA))
            .append(CommandText.stat("packets in", perMinute(metrics.packetsIn().perMinute())))
            .append(CommandText.stat("out", perMinute(metrics.packetsOut().perMinute())))
            .append(CommandText.stat("chunk loads", perMinute(metrics.chunkLoads().perMinute())))
            .append(CommandText.stat("unloads", perMinute(metrics.chunkUnloads().perMinute()))), false);

        ReservationBlocks blocks = ticking.chunkPool().blocks();
        for (ChunkTask.Kind blocked : ChunkTask.Kind.values()) {
            for (ChunkTask.Kind holder : ChunkTask.Kind.values()) {
                long count = blocks.of(blocked, holder).perMinute();
                if (count > 0) {
                    String parked = "  pool tasks parked, %s behind %s".formatted(blocked.name().toLowerCase(Locale.ROOT), holder.name().toLowerCase(Locale.ROOT));
                    source.sendSuccess(() -> Component.empty().append(CommandText.gray(parked)).append(CommandText.stat("", perMinute(count))), false);
                }
            }
        }

        source.sendSuccess(() -> Component.empty()
            .append(Component.literal("players").withStyle(ChatFormatting.AQUA))
            .append(CommandText.stat("two threads on one player", perMinute(metrics.sharedPlayers().perMinute()))), false);

        return 1;
    }

    private static String perMinute(long count) {
        return "%s/min".formatted(count);
    }

}
