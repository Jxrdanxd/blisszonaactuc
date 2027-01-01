package dev.rubka.blisszonewars;

import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;

public final class LootManager {
    public static final String TOKEN = "zw_mythic";
    private static final Random RANDOM = new Random();

    private LootManager() {
    }

    public static List<ChestBlockEntity> findChests(ServerWorld level, BlockPos a, BlockPos b) {
        BlockPos min = BlockPos.min(a, b);
        BlockPos max = BlockPos.max(a, b);
        List<ChestBlockEntity> chests = new ArrayList<>();
        for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; ++cx) {
            for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; ++cz) {
                for (BlockEntity be : level.getChunk(cx, cz).getBlockEntities().values()) {
                    BlockPos p = be.getPos();
                    if (be instanceof ChestBlockEntity chest
                            && p.getX() >= min.getX() && p.getX() <= max.getX()
                            && p.getY() >= min.getY() && p.getY() <= max.getY()
                            && p.getZ() >= min.getZ() && p.getZ() <= max.getZ()) {
                        chests.add(chest);
                    }
                }
            }
        }
        return chests;
    }

    public static void fill(ServerWorld level, List<ChestBlockEntity> chests) {
        Config.ChestLoot loot = Config.settings.chestLoot;
        List<Config.Entry> common = valid(loot.common);
        List<Config.Entry> rare = valid(loot.rare);
        int commonWeight = common.isEmpty() ? 0 : Math.max(0, loot.rarityWeights.getOrDefault("common", 72));
        int rareWeight = rare.isEmpty() ? 0 : Math.max(0, loot.rarityWeights.getOrDefault("rare", 28));
        if (commonWeight + rareWeight == 0) {
            throw new IllegalStateException("No hay loot común ni raro válido");
        }
        List<ChestBlockEntity> shuffled = new ArrayList<>(chests);
        Collections.shuffle(shuffled, RANDOM);
        int mythics = loot.mythic.isEmpty()
                ? 0
                : Math.min(Math.max(0, loot.maxTotalMythicsPerMatch), chests.size());
        List<ChestBlockEntity> mythicChests = shuffled.subList(0, mythics);
        for (ChestBlockEntity chest : chests) {
            chest.clear();
            List<Integer> slots = new ArrayList<>();
            for (int i = 0; i < chest.size(); ++i) {
                slots.add(i);
            }
            Collections.shuffle(slots, RANDOM);
            int amount = Math.min(between(loot.minItemsPerChest, loot.maxItemsPerChest), slots.size());
            for (int j = 0; j < amount; ++j) {
                boolean isCommon = RANDOM.nextInt(commonWeight + rareWeight) < commonWeight;
                List<Config.Entry> pool = isCommon ? common : rare;
                chest.setStack(slots.get(j), create(level, pool.get(RANDOM.nextInt(pool.size())), -1));
            }
            if (amount > 0 && mythicChests.contains(chest)) {
                int index = RANDOM.nextInt(loot.mythic.size());
                chest.setStack(slots.get(RANDOM.nextInt(amount)), create(level, loot.mythic.get(index), index));
            }
            chest.markDirty();
        }
        Extras.totems(chests);
    }

    private static int between(int a, int b) {
        return a + RANDOM.nextInt(Math.max(0, b - a) + 1);
    }

    private static List<Config.Entry> valid(List<Config.Entry> entries) {
        List<Config.Entry> result = new ArrayList<>();
        for (Config.Entry entry : entries) {
            if (item(entry.item).isPresent()) {
                result.add(entry);
            } else {
                BlissZoneWars.LOG.warn("Ítem desconocido en el loot: {}", entry.item);
            }
        }
        return result;
    }

    private static Optional<Item> item(String id) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        return key == null ? Optional.empty() : Registries.ITEM.getOptionalValue(key);
    }

    private static ItemStack create(ServerWorld level, Config.Entry entry, int mythicIndex) {
        boolean token = mythicIndex >= 0 && entry.giveCommand != null && !entry.giveCommand.isBlank();
        Item item = item(entry.item).orElse(Items.NETHER_STAR);
        ItemStack stack = new ItemStack(item);
        stack.setCount(Math.max(1, Math.min(between(entry.minCount, entry.maxCount), stack.getMaxCount())));
        if (entry.customName != null) {
            stack.set(DataComponentTypes.CUSTOM_NAME, Text.literal(entry.customName));
        }
        if (entry.maxDamage != null) {
            stack.set(DataComponentTypes.MAX_DAMAGE, entry.maxDamage);
            stack.setDamage(0);
        }
        if (entry.enchantments != null) {
            Registry<Enchantment> registry = level.getRegistryManager().getOrThrow(RegistryKeys.ENCHANTMENT);
            entry.enchantments.forEach((id, lvl) -> {
                RegistryKey<Enchantment> key = RegistryKey.of(RegistryKeys.ENCHANTMENT, Identifier.of(id));
                Optional<RegistryEntry.Reference<Enchantment>> holder = registry.getOptional(key);
                if (holder.isPresent()) {
                    stack.addEnchantment(holder.get(), lvl);
                } else {
                    BlissZoneWars.LOG.warn("Encantamiento desconocido: {}", id);
                }
            });
        }
        if (token) {
            NbtCompound tag = new NbtCompound();
            tag.putInt(TOKEN, mythicIndex);
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(tag));
        }
        return Potions.apply(stack, entry);
    }

    public static int tokenIndex(ItemStack stack) {
        if (stack.isEmpty()) {
            return -1;
        }
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data == null ? -1 : data.copyNbt().getInt(TOKEN, -1);
    }
}
