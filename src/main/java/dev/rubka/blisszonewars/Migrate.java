package dev.rubka.blisszonewars;

import java.util.List;
import java.util.Objects;

/** Actualiza en memoria el loot de una config antigua (como hacía la 1.0.12). */
public final class Migrate {
    private Migrate() {
    }

    public static void apply() {
        for (Config.Entry entry : Config.settings.chestLoot.mythic) {
            useFunction(entry, "auratus");
            useFunction(entry, "heretic");
            if ("blissgems:mega_mace".equals(entry.item)) {
                entry.item = "minecraft:mace";
            }
        }
        addCommon("minecraft:cobweb", 8, 16);
        addCommon("minecraft:water_bucket", 1, 1);
        List<Config.Entry> rare = Config.settings.chestLoot.rare;
        rare.removeIf(entry -> "blissgems:repair_kit".equals(entry.item));
        add(rare, "blissgems:gem_trader", null, 1);
        add(rare, "minecraft:potion", "minecraft:long_strength", 1);
        add(rare, "minecraft:potion", "minecraft:long_swiftness", 1);
        add(rare, "minecraft:potion", "minecraft:long_fire_resistance", 1);
        add(rare, "minecraft:nether_star", null, 4);
        BlissZoneWars.LOG.info("Loot activo: {} items raros", rare.size());
    }

    private static void addCommon(String item, int min, int max) {
        List<Config.Entry> common = Config.settings.chestLoot.common;
        if (common.stream().anyMatch(entry -> item.equals(entry.item))) {
            return;
        }
        Config.Entry entry = new Config.Entry();
        entry.item = item;
        entry.minCount = min;
        entry.maxCount = max;
        common.add(entry);
    }

    private static void useFunction(Config.Entry entry, String gem) {
        if (entry.giveCommand == null) {
            return;
        }
        String command = entry.giveCommand.trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.equals("bliss give %player% " + gem)) {
            entry.giveCommand = "execute as %player% run function gems:give" + gem;
        }
    }

    private static void add(List<Config.Entry> list, String item, String potion, int max) {
        for (Config.Entry entry : list) {
            if (item.equals(entry.item) && Objects.equals(potion, entry.potion)) {
                return;
            }
        }
        Config.Entry entry = new Config.Entry();
        entry.item = item;
        entry.potion = potion;
        entry.maxCount = max;
        list.add(entry);
    }
}
