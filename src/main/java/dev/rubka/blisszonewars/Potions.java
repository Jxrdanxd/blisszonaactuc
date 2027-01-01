package dev.rubka.blisszonewars;

import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

public final class Potions {
    private Potions() {
    }

    public static ItemStack apply(ItemStack stack, Config.Entry entry) {
        Identifier id = entry.potion == null ? null : Identifier.tryParse(entry.potion);
        if (id == null) {
            return stack;
        }
        return Registries.POTION.getEntry(id)
                .map(potion -> PotionContentsComponent.createStack(stack.getItem(), potion))
                .orElse(stack);
    }
}
