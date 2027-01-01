package dev.rubka.blisszonewars;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.function.Consumer;

public final class ZwCommand {
    private ZwCommand() {
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher, GameManager game) {
        dispatcher.register(CommandManager.literal("zw")
                .then(CommandManager.literal("join").executes(c ->
                        reply(c, game.join(c.getSource().getPlayerOrThrow()), "Entraste a la cola.")))
                .then(CommandManager.literal("leave").executes(c ->
                        reply(c, game.leave(c.getSource().getPlayerOrThrow()), "Saliste.")))
                .then(admin("setlobby").executes(c ->
                        setPoint(c, game, "Lobby guardado.", p -> Config.locations.lobby = p)))
                .then(admin("setcenter").executes(c ->
                        setPoint(c, game, "Centro guardado.", p -> Config.locations.center = p)))
                .then(admin("addspawn").executes(c ->
                        setPoint(c, game, "Spawn añadido.", p -> Config.locations.spawns.add(p))))
                .then(admin("clearspawns").executes(c -> {
                    if (game.isRunning()) {
                        return reply(c, "No se puede durante una partida.", "");
                    }
                    Config.locations.spawns.clear();
                    Config.saveLocations();
                    return reply(c, null, "Spawns borrados.");
                }))
                .then(admin("setbounds")
                        .then(CommandManager.literal("pos1").executes(c ->
                                setPoint(c, game, "pos1 guardada.", p -> Config.locations.pos1 = p)))
                        .then(CommandManager.literal("pos2").executes(c ->
                                setPoint(c, game, "pos2 guardada.", p -> Config.locations.pos2 = p))))
                .then(admin("forcestart").executes(c -> reply(c, game.forceStart(), "Partida iniciada.")))
                .then(admin("nextphase").executes(c -> reply(c, game.nextPhase(), "Fase avanzada.")))
                .then(admin("status").executes(c -> {
                    String status = game.status(c.getSource().getPlayer());
                    c.getSource().sendFeedback(() -> Text.literal(status), false);
                    return 1;
                }))
                .then(admin("stop").executes(c -> {
                    game.stop();
                    return reply(c, null, "Partida detenida.");
                }))
                .then(admin("reload").executes(c -> {
                    if (game.isRunning()) {
                        return reply(c, "No se puede durante una partida.", "");
                    }
                    Config.load();
                    return reply(c, null, "Configuración recargada.");
                })));
    }

    static LiteralArgumentBuilder<ServerCommandSource> admin(String name) {
        return CommandManager.literal(name)
                .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK));
    }

    private static int setPoint(CommandContext<ServerCommandSource> context, GameManager game, String ok,
                                Consumer<Config.Point> setter) throws CommandSyntaxException {
        if (game.isRunning()) {
            return reply(context, "No se puede durante una partida.", "");
        }
        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
        Config.Point point = new Config.Point();
        point.dimension = player.getEntityWorld().getRegistryKey().getValue().toString();
        point.x = player.getX();
        point.y = player.getY();
        point.z = player.getZ();
        point.yaw = player.getYaw();
        point.pitch = player.getPitch();
        setter.accept(point);
        Config.saveLocations();
        return reply(context, null, ok);
    }

    static int reply(CommandContext<ServerCommandSource> context, String error, String ok) {
        if (error != null) {
            context.getSource().sendError(Text.literal(error));
            return 0;
        }
        context.getSource().sendFeedback(() -> Text.literal("§a" + ok), false);
        return 1;
    }
}
