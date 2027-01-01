package dev.rubka.blisszonewars.mixin;

import dev.rubka.blisszonewars.ArenaRestorer;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Anota proyectiles, objetos y vehículos creados durante la partida para borrarlos al final,
 * también si acaban fuera de la caja de la arena. Solo cubre entidades nuevas (no las cargadas de disco).
 */
@Mixin(ServerWorld.class)
public abstract class ServerWorldMixin {
    @Inject(method = "addEntity(Lnet/minecraft/entity/Entity;)Z", at = @At("HEAD"))
    private void blisszonewars$track(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        ArenaRestorer.trackSpawn((ServerWorld) (Object) this, entity);
    }
}
