package dev.rubka.blisszonewars;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.Blocks;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BlissZoneWars implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("blisszonewars");
    private final GameManager game = new GameManager();

    @Override
    public void onInitialize() {
        Extras.init(game);
        Config.load();
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
            ZwCommand.register(dispatcher, game);
            Extras.register(dispatcher, game);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(game::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> game.stop());
        ServerTickEvents.END_SERVER_TICK.register(server -> game.tick());
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
                !(entity instanceof ServerPlayerEntity player) || Extras.allowDeath(game, player, source));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                server.execute(() -> game.onJoin(handler.player)));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> game.onDisconnect(handler.player));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (player instanceof ServerPlayerEntity serverPlayer && game.isParticipant(serverPlayer)
                    && world.getBlockState(hit.getBlockPos()).isOf(Blocks.ENDER_CHEST)) {
                return ActionResult.FAIL;
            }
            return ActionResult.PASS;
        });
    }
}
