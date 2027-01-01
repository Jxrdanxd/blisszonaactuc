package dev.rubka.blisszonewars;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Random;

/** Tiempo de gracia, totems y comandos de tiempos (funciones de la 1.0.12). */
public final class Extras {
    private static int grace = 30;
    private static int totems = 2;
    private static int lastTick = -1;

    private Extras() {
    }

    public static void init(GameManager game) {
        loadExtras();
        // Durante la gracia solo se bloquea el daño de un jugador a otro.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!inGrace(game) || !(entity instanceof ServerPlayerEntity player) || !game.isParticipant(player)) {
                return true;
            }
            return !(source.getAttacker() instanceof ServerPlayerEntity attacker && attacker != player);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!game.isRunning()) {
                lastTick = -1;
                return;
            }
            int ticks = game.matchTicks();
            if (ticks == lastTick) {
                return;
            }
            lastTick = ticks;
            if (grace <= 0) {
                return;
            }
            if (ticks == 1) {
                game.tellParticipants("§aTiempo de gracia: " + grace + " segundos sin PvP");
            }
            if (ticks == grace * 20) {
                game.tellParticipants("§c¡Terminó el tiempo de gracia! PvP activado");
            }
        });
    }

    private static boolean inGrace(GameManager game) {
        return game.isRunning() && game.matchTicks() < grace * 20;
    }

    /** Con un totem en la mano se deja actuar a vanilla; el vacío y /kill eliminan igual. */
    public static boolean allowDeath(GameManager game, ServerPlayerEntity player, DamageSource source) {
        String type = source.getName();
        boolean forced = type.equals("outOfWorld") || type.equals("genericKill")
                || player.getY() < player.getEntityWorld().getBottomY();
        if (!forced && game.isParticipant(player)
                && (player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)
                || player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING))) {
            return true;
        }
        return game.allowDeath(player);
    }

    /** Añade de 0 a maxTotems totems en huecos libres de cada cofre. */
    public static void totems(List<ChestBlockEntity> chests) {
        loadExtras();
        Random random = new Random();
        for (ChestBlockEntity chest : chests) {
            List<Integer> free = new ArrayList<>();
            for (int i = 0; i < chest.size(); ++i) {
                if (chest.getStack(i).isEmpty()) {
                    free.add(i);
                }
            }
            Collections.shuffle(free, random);
            int amount = Math.min(random.nextInt(totems + 1), free.size());
            for (int i = 0; i < amount; ++i) {
                chest.setStack(free.get(i), new ItemStack(Items.TOTEM_OF_UNDYING));
            }
            chest.markDirty();
        }
    }

    private static Path extrasFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("extras.properties");
    }

    private static void loadExtras() {
        try {
            if (!Files.exists(extrasFile())) {
                saveExtras();
                return;
            }
            Properties properties = new Properties();
            try (InputStream in = Files.newInputStream(extrasFile())) {
                properties.load(in);
            }
            grace = Math.max(0, Integer.parseInt(properties.getProperty("graciaSegundos", "30").trim()));
            totems = Math.max(0, Math.min(2, Integer.parseInt(properties.getProperty("maxTotems", "2").trim())));
        } catch (IOException | RuntimeException e) {
            BlissZoneWars.LOG.error("No se pudo leer extras.properties", e);
        }
    }

    private static void saveExtras() {
        Properties properties = new Properties();
        properties.setProperty("graciaSegundos", Integer.toString(grace));
        properties.setProperty("maxTotems", Integer.toString(totems));
        try (OutputStream out = Files.newOutputStream(extrasFile())) {
            properties.store(out, "BlissZoneWars");
        } catch (IOException e) {
            BlissZoneWars.LOG.error("No se pudo guardar extras.properties", e);
        }
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher, GameManager game) {
        dispatcher.register(CommandManager.literal("zw")
                .then(timeCommand(game, "cierre", false))
                .then(timeCommand(game, "duracion", true))
                .then(ZwCommand.admin("gracia").then(number("segundos", 0, 600).executes(c -> {
                    loadExtras();
                    grace = IntegerArgumentType.getInteger(c, "segundos");
                    saveExtras();
                    return ZwCommand.reply(c, null, "Tiempo de gracia: " + grace + " s");
                })))
                .then(ZwCommand.admin("totems").then(number("cantidad", 0, 2).executes(c -> {
                    loadExtras();
                    totems = IntegerArgumentType.getInteger(c, "cantidad");
                    saveExtras();
                    return ZwCommand.reply(c, null, "Máximo de totems por cofre: " + totems);
                })))
                .then(ZwCommand.admin("tiempos").executes(c -> {
                    loadExtras();
                    StringBuilder text = new StringBuilder("Gracia " + grace + " s, totems " + totems);
                    List<Config.Phase> phases = Config.settings.gameSettings.zoneSettings.phases;
                    for (int i = 0; i < phases.size(); ++i) {
                        text.append("\nFase ").append(i + 1).append(": espera ").append(phases.get(i).waitSeconds)
                                .append("s, cierra en ").append(phases.get(i).shrinkSeconds).append("s");
                    }
                    return ZwCommand.reply(c, null, text.toString());
                })));
    }

    private static RequiredArgumentBuilder<ServerCommandSource, Integer> number(String name, int min, int max) {
        return CommandManager.argument(name, IntegerArgumentType.integer(min, max));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> timeCommand(GameManager game, String name,
                                                                           boolean shrink) {
        return ZwCommand.admin(name).then(number("segundos", 1, 3600)
                .executes(c -> setTime(c, game, 0, shrink))
                .then(number("fase", 1, 100)
                        .executes(c -> setTime(c, game, IntegerArgumentType.getInteger(c, "fase"), shrink))));
    }

    /** phase 0 = todas las fases. */
    private static int setTime(CommandContext<ServerCommandSource> context, GameManager game, int phase,
                               boolean shrink) {
        if (game.isRunning()) {
            return ZwCommand.reply(context, "No se puede durante una partida.", "");
        }
        int seconds = IntegerArgumentType.getInteger(context, "segundos");
        List<Config.Phase> phases = Config.settings.gameSettings.zoneSettings.phases;
        if (phase > phases.size()) {
            return ZwCommand.reply(context, "Solo hay " + phases.size() + " fases.", "");
        }
        for (int i = 0; i < phases.size(); ++i) {
            if (phase == 0 || phase == i + 1) {
                if (shrink) {
                    phases.get(i).shrinkSeconds = seconds;
                } else {
                    phases.get(i).waitSeconds = seconds;
                }
            }
        }
        Config.saveSettings();
        return ZwCommand.reply(context, null,
                (shrink ? "La zona tarda en cerrarse " : "La zona espera antes de cerrarse ") + seconds + " s ("
                        + (phase == 0 ? "todas las fases" : "fase " + phase) + ")");
    }
}
