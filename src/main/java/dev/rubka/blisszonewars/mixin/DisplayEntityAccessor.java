package dev.rubka.blisszonewars.mixin;

import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.decoration.Brightness;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.util.math.AffineTransformation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Setters privados que necesita el borde para construir sus paquetes. */
@Mixin(DisplayEntity.class)
public interface DisplayEntityAccessor {
    @Accessor("START_INTERPOLATION")
    static TrackedData<Integer> blisszonewars$startInterpolationKey() {
        throw new AssertionError();
    }

    @Invoker("setTransformation")
    void blisszonewars$setTransformation(AffineTransformation transformation);

    @Invoker("setInterpolationDuration")
    void blisszonewars$setInterpolationDuration(int ticks);

    @Invoker("setTeleportDuration")
    void blisszonewars$setTeleportDuration(int ticks);

    @Invoker("setBrightness")
    void blisszonewars$setBrightness(Brightness brightness);

    @Invoker("setViewRange")
    void blisszonewars$setViewRange(float range);
}
