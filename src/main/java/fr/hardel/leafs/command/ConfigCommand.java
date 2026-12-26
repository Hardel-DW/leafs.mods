package fr.hardel.leafs.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.LeafsConfig.Setting;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;

import java.util.Arrays;

public final class ConfigCommand {

    private ConfigCommand() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("config")
            .executes(context -> show(context.getSource()))
            .then(Commands.argument("key", StringArgument.word())
                .suggests(SuggestionProviders.serverOnly((_, _, builder) -> SuggestionContext.suggest(Arrays.stream(Setting.values()).map(Setting::key), builder)))
                .executes(context -> show(context.getSource(), StringArgument.getString(context, "key")))
                .then(Commands.argument("value", IntegerArgument.integer())
                    .executes(context -> set(context.getSource(), StringArgument.getString(context, "key"), IntegerArgument.getInteger(context, "value")))));
    }

    private static int show(CommandSourceStack source) {
        LeafsConfig config = LeafsConfig.get();
        for (Setting setting : Setting.values()) {
            source.sendSuccess(() -> CommandText.stat(setting.key(), setting.read(config)), false);
        }

        return Setting.values().length;
    }

    private static int show(CommandSourceStack source, String key) throws CommandSyntaxException {
        Setting setting = setting(key);
        source.sendSuccess(() -> CommandText.stat(setting.key(), setting.read(LeafsConfig.get())), false);
        return 1;
    }

    private static int set(CommandSourceStack source, String key, int value) throws CommandSyntaxException {
        Setting setting = setting(key);
        if (setting.hardware())
            throw new SimpleCommandExceptionType(Component.literal("%s sets the hardware Leafs uses, edit config/leafs.json".formatted(key))).create();

        try {
            LeafsConfig.rewrite(setting, value);
        } catch (IllegalArgumentException exception) {
            throw new SimpleCommandExceptionType(Component.literal(exception.getMessage())).create();
        }

        source.sendSuccess(() -> Component.literal("%s = %s, applied on the next start".formatted(key, value)).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static Setting setting(String key) throws CommandSyntaxException {
        return Setting.byKey(key).orElseThrow(() -> new SimpleCommandExceptionType(Component.literal("Unknown key %s".formatted(key))).create());
    }
}
