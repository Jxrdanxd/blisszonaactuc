package dev.rubka.blisszonewars;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path DIR = FabricLoader.getInstance().getConfigDir();
    private static final Path MAIN = DIR.resolve("blisszonewars.json");
    private static final Path LOCATIONS = DIR.resolve("blisszonewars_locations.json");
    private static final Path PENDING = DIR.resolve("blisszonewars_pending.json");
    public static Root settings = new Root();
    public static Locations locations = new Locations();

    private Config() {
    }

    public static void load() {
        try {
            Files.createDirectories(DIR);
            if (!Files.exists(MAIN)) {
                try (InputStream in = Config.class.getResourceAsStream("/blisszonewars.default.json")) {
                    if (in == null) {
                        throw new IOException("Falta la configuración por defecto en el jar");
                    }
                    Files.copy(in, MAIN);
                }
            }
            settings = read(MAIN, Root.class, new Root());
            locations = read(LOCATIONS, Locations.class, new Locations());
            Migrate.apply();
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("No se pudo leer la configuración de BlissZoneWars", e);
        }
    }

    private static <T> T read(Path path, Class<T> type, T fallback) throws IOException {
        if (!Files.exists(path)) {
            return fallback;
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            T value = GSON.fromJson(reader, type);
            return value == null ? fallback : value;
        }
    }

    public static void saveSettings() {
        write(MAIN, settings);
    }

    public static void saveLocations() {
        write(LOCATIONS, locations);
    }

    public static List<String> loadPending() {
        try {
            String[] ids = read(PENDING, String[].class, new String[0]);
            return new ArrayList<>(List.of(ids));
        } catch (IOException | RuntimeException e) {
            BlissZoneWars.LOG.error("No se pudo leer {}", PENDING, e);
            return new ArrayList<>();
        }
    }

    public static void savePending(Iterable<String> ids) {
        List<String> list = new ArrayList<>();
        ids.forEach(list::add);
        write(PENDING, list);
    }

    private static void write(Path path, Object value) {
        try {
            Files.writeString(path, GSON.toJson(value), StandardCharsets.UTF_8);
        } catch (IOException e) {
            BlissZoneWars.LOG.error("No se pudo guardar {}", path, e);
        }
    }

    public static final class Root {
        public GameSettings gameSettings = new GameSettings();
        public ChestLoot chestLoot = new ChestLoot();
    }

    public static final class GameSettings {
        public int minPlayers = 2;
        public int countdownSeconds = 10;
        public String startCommand = "bliss reroll %player% 2";
        public List<String> bannedGemKeywords = new ArrayList<>(List.of("gold", "golden"));
        public Zone zoneSettings = new Zone();
        public String deathSound = "minecraft:entity.wither.spawn";
        public float deathSoundPitch = 1.4f;
    }

    public static final class Zone {
        public double initialDiameter = 300.0;
        public double finalDiameter = 10.0;
        /** Daño de tormenta por bloque más allá de damageBuffer. 0 = sin daño. */
        public double damagePerBlock = 1.5;
        /** Margen sin daño fuera del borde (el world border vanilla usaba 5). */
        public double damageBuffer = 5.0;
        /** "circle" (estilo Fortnite) o "square" (la huella anterior). */
        public String shape = "circle";
        /** Aviso en la barra de acción cuando estás fuera. */
        public boolean outsideWarning = true;
        public Border border = new Border();
        public List<Phase> phases = new ArrayList<>();
    }

    public static final class Border {
        /** "wall", "particles" o "none". */
        public String style = "wall";
        public String color = "#FFD400";
        public double opacity = 0.35;
        public boolean showNextZone = true;
        public String nextZoneColor = "#FFFFFF";
        public double nextZoneOpacity = 0.15;
        /** Base del muro respecto a la Y del centro (/zw setcenter). */
        public double bottomOffset = -32.0;
        public double height = 128.0;
        /** Cada cuántos ticks se mueve el muro (1-20). El cliente interpola entre envíos. */
        public int updateTicks = 10;
    }

    public static final class Phase {
        public int waitSeconds;
        public int shrinkSeconds;
        public double targetDiameter;
    }

    public static final class ChestLoot {
        public int minItemsPerChest = 8;
        public int maxItemsPerChest = 17;
        public int maxTotalMythicsPerMatch = 1;
        public Map<String, Integer> rarityWeights = new LinkedHashMap<>();
        public List<Entry> common = new ArrayList<>();
        public List<Entry> rare = new ArrayList<>();
        public List<Entry> mythic = new ArrayList<>();
    }

    public static final class Entry {
        public String item;
        public String customName;
        public String giveCommand;
        public String potion;
        public Integer maxDamage;
        public int minCount = 1;
        public int maxCount = 1;
        public Map<String, Integer> enchantments;
    }

    public static final class Point {
        public String dimension;
        public double x;
        public double y;
        public double z;
        public float yaw;
        public float pitch;
    }

    public static final class Locations {
        public Point lobby;
        public Point center;
        public Point pos1;
        public Point pos2;
        public List<Point> spawns = new ArrayList<>();
    }
}
