package dev.rubka.blisszonewars.mixin;

import dev.rubka.blisszonewars.ArenaRestorer;
import net.minecraft.block.BlockState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Guarda el estado original de cada bloque que cambia. No tiene nada que ver con el borde. */
@Mixin(World.class)
public abstract class LevelMixin {
    @Inject(method = "setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;II)Z",
            at = @At("HEAD"))
    private void blisszonewars$record(BlockPos pos, BlockState state, int flags, int maxUpdateDepth,
                                      CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerWorld level) {
            ArenaRestorer.record(level, pos);
        }
    }
}
