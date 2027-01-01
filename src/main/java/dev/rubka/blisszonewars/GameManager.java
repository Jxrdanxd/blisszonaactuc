package dev.rubka.blisszonewars;

import dev.rubka.blisszonewars.zone.ZoneBorderRenderer;
import dev.rubka.blisszonewars.zone.ZoneGeometry;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageType;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.GameMode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class GameManager {
    private static final int REROLL_CHECK_DELAY = 30;
    private static final int MAX_REROLLS = 10;
    private static final int END_DELAY = 100;
    /** Daño propio sin empuje ni tirón de velocidad (ver data/blisszonewars/damage_type). */
    private static final RegistryKey<DamageType> STORM_DAMAGE =
            RegistryKey.of(RegistryKeys.DAMAGE_TYPE, Identifier.of("blisszonewars", "storm"));

    private final Set<UUID> queue = new LinkedHashSet<>();
    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Set<UUID> alive = new LinkedHashSet<>();
    private final Map<UUID, Check> gemChecks = new HashMap<>();
    private final Set<UUID> pendingCleanup = new HashSet<>();
    private final Set<UUID> previousEntities = new HashSet<>();
    private final ServerBossBar bossBar =
            new ServerBossBar(Text.literal("Zone Wars"), BossBar.Color.YELLOW, BossBar.Style.PROGRESS);
    private final ZoneBorderRenderer border = new ZoneBorderRenderer();
    private State state = State.WAITING;
    private MinecraftServer server;
    private ServerWorld arena;
    private int countdown;
    private int startPlayers;
    private int phase;
    private int phaseTicks;
    private boolean shrinking;
    private double shrinkFrom;
    private double zoneDiameter;
    private int stormTicks;
    private int endTicks;

    public void onServerStarted(MinecraftServer server) {
        this.server = server;
        pendingCleanup.clear();
        for (String id : Config.loadPending()) {
            pendingCleanup.add(UUID.fromString(id));
        }
    }

    public boolean isRunning() {
        return state == State.RUNNING;
    }

    /** Ticks desde que empezó la partida; lo usa el tiempo de gracia. */
    int matchTicks() {
        return stormTicks;
    }

    void tellParticipants(String message) {
        broadcast(participantsOnline(), message);
    }

    public boolean isParticipant(ServerPlayerEntity player) {
        return state == State.RUNNING && participants.contains(player.getUuid());
    }

    public String join(ServerPlayerEntity player) {
        if (state == State.RUNNING) {
            return "Ya hay una partida en curso.";
        }
        if (!queue.add(player.getUuid())) {
            return "Ya estás en la cola.";
        }
        if (Config.locations.lobby != null) {
            teleport(player, Config.locations.lobby);
        }
        broadcast(queued(), "§e" + player.getNameForScoreboard() + " entró a la cola (" + queue.size() + "/"
                + Config.settings.gameSettings.minPlayers + ")");
        return null;
    }

    public String leave(ServerPlayerEntity player) {
        UUID id = player.getUuid();
        if (queue.remove(id)) {
            return null;
        }
        if (!isParticipant(player)) {
            return "No estás en la cola ni en partida.";
        }
        eliminate(id);
        release(player);
        return null;
    }

    public String forceStart() {
        if (state == State.RUNNING) {
            return "Ya hay una partida en curso.";
        }
        if (queued().isEmpty()) {
            return "No hay nadie en la cola.";
        }
        return start();
    }

    /** Termina la espera actual (empieza a cerrar) o el cierre actual (salta al tamaño objetivo). */
    public String nextPhase() {
        if (state != State.RUNNING || endTicks >= 0) {
            return "No hay una partida en curso.";
        }
        if (phase >= Config.settings.gameSettings.zoneSettings.phases.size()) {
            return "La zona ya está en su fase final.";
        }
        phaseTicks = 1;
        return null;
    }

    /** Estado del servidor, para comprobar que el muro y la lógica coinciden. */
    public String status(ServerPlayerEntity player) {
        if (state != State.RUNNING) {
            return "Sin partida (" + state.name().toLowerCase(Locale.ROOT) + "). En cola: " + queue.size();
        }
        Config.Zone zone = Config.settings.gameSettings.zoneSettings;
        String step = phase >= zone.phases.size()
                ? "zona final"
                : "fase " + (phase + 1) + "/" + zone.phases.size() + (shrinking ? " cerrando " : " en espera ")
                        + Math.max(0, (phaseTicks + 19) / 20) + "s";
        String where = "";
        if (player != null && player.getEntityWorld() == arena) {
            double over = distanceOutside(player);
            where = String.format(Locale.ROOT, " | %s %.1f bloques del borde", over > 0 ? "FUERA a" : "dentro a",
                    Math.abs(over));
        }
        return String.format(Locale.ROOT, "%s | diámetro %.1f | vivos %d%s", step, zoneDiameter, alive.size(), where);
    }

    private String start() {
        Config.Locations loc = Config.locations;
        if (loc.lobby == null || loc.center == null || loc.pos1 == null || loc.pos2 == null || loc.spawns.isEmpty()) {
            return fail("Faltan puntos: usa setlobby, setcenter, addspawn y setbounds pos1/pos2.");
        }
        arena = level(loc.pos1.dimension);
        if (arena == null || !loc.pos2.dimension.equals(loc.pos1.dimension)
                || !loc.center.dimension.equals(loc.pos1.dimension)
                || loc.spawns.stream().anyMatch(s -> !s.dimension.equals(loc.pos1.dimension))) {
            return fail("pos1, pos2, el centro y los spawns deben estar en la misma dimensión.");
        }
        BlockPos a = BlockPos.ofFloored(loc.pos1.x, loc.pos1.y, loc.pos1.z);
        BlockPos b = BlockPos.ofFloored(loc.pos2.x, loc.pos2.y, loc.pos2.z);
        List<ChestBlockEntity> chests = LootManager.findChests(arena, a, b);
        if (chests.isEmpty()) {
            return fail("No hay cofres dentro de la arena.");
        }
        ArenaRestorer.start(arena, a, b);
        previousEntities.clear();
        for (Entity entity : arenaEntities()) {
            previousEntities.add(entity.getUuid());
        }
        LootManager.fill(arena, chests);
        List<ServerPlayerEntity> players = queued();
        queue.clear();
        participants.clear();
        alive.clear();
        state = State.RUNNING;
        endTicks = -1;
        startPlayers = players.size();
        Config.Zone zone = Config.settings.gameSettings.zoneSettings;
        zoneDiameter = zone.initialDiameter;
        phase = 0;
        shrinking = false;
        phaseTicks = zone.phases.isEmpty() ? 0 : zone.phases.get(0).waitSeconds * 20;
        stormTicks = 0;
        border.start(arena, zone, loc.center.x, loc.center.y, loc.center.z);
        warnSpawnsOutside(loc, zone);
        int spawn = 0;
        for (ServerPlayerEntity player : players) {
            participants.add(player.getUuid());
            alive.add(player.getUuid());
            pendingCleanup.add(player.getUuid());
            wipe(player);
            player.changeGameMode(GameMode.SURVIVAL);
            teleport(player, loc.spawns.get(spawn++ % loc.spawns.size()));
            bossBar.addPlayer(player);
            reroll(player);
            gemChecks.put(player.getUuid(), new Check());
        }
        savePending();
        announce("§c§l¡ZONE WARS!", "§7Sobrevive hasta el final", SoundEvents.ENTITY_ENDER_DRAGON_GROWL);
        return null;
    }

    private static void warnSpawnsOutside(Config.Locations loc, Config.Zone zone) {
        for (Config.Point spawn : loc.spawns) {
            double over = ZoneGeometry.distanceOutside(ZoneGeometry.isCircle(zone.shape), loc.center.x,
                    loc.center.z, zone.initialDiameter, spawn.x, spawn.z);
            if (over > 0) {
                BlissZoneWars.LOG.warn("El spawn ({}, {}) queda {} bloques fuera de la zona inicial",
                        spawn.x, spawn.z, Math.ceil(over));
            }
        }
    }

    private String fail(String message) {
        broadcast(queued(), "§c" + message);
        return message;
    }

    public void tick() {
        if (server == null) {
            return;
        }
        if (state == State.RUNNING) {
            tickRunning();
        } else {
            tickLobby();
        }
        // Se comprueba otra vez: tickRunning puede haber terminado la partida.
        if (state == State.RUNNING) {
            Config.Zone zone = Config.settings.gameSettings.zoneSettings;
            // Igual que el world border: lo ve cualquiera que esté en la dimensión de la arena.
            border.tick(arena.getPlayers(), this::diameterIn,
                    phase < zone.phases.size() ? targetOf(zone, zone.phases.get(phase)) : Double.NaN);
        }
    }

    private void tickLobby() {
        int min = Math.max(1, Config.settings.gameSettings.minPlayers);
        if (state == State.WAITING) {
            if (queued().size() >= min) {
                state = State.COUNTDOWN;
                countdown = Config.settings.gameSettings.countdownSeconds * 20;
            }
            return;
        }
        if (queued().size() < min) {
            state = State.WAITING;
            broadcast(queued(), "§cCuenta regresiva cancelada: faltan jugadores.");
            return;
        }
        if (countdown > 0 && countdown % 20 == 0) {
            broadcast(queued(), "§eLa partida empieza en " + countdown / 20 + "s");
        }
        if (--countdown <= 0 && start() != null) {
            state = State.WAITING;
            queue.clear();
        }
    }

    private void tickRunning() {
        if (endTicks >= 0) {
            if (--endTicks <= 0) {
                stop();
            }
            return;
        }
        tickGemChecks();
        tickPlayers();
        tickZone();
        if (alive.size() <= (startPlayers > 1 ? 1 : 0)) {
            ServerPlayerEntity winner = alive.isEmpty() ? null : online(alive.iterator().next());
            announce(winner == null ? "§7Fin de la partida" : "§6§l¡" + winner.getNameForScoreboard() + " gana!",
                    "§eZone Wars", SoundEvents.UI_TOAST_CHALLENGE_COMPLETE);
            gemChecks.clear();
            endTicks = END_DELAY;
        }
    }

    private void reroll(ServerPlayerEntity player) {
        command(Config.settings.gameSettings.startCommand, player);
    }

    private void tickGemChecks() {
        Iterator<Map.Entry<UUID, Check>> iterator = gemChecks.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Check> entry = iterator.next();
            ServerPlayerEntity player = online(entry.getKey());
            if (player == null) {
                iterator.remove();
                continue;
            }
            Check check = entry.getValue();
            if (--check.ticks > 0) {
                continue;
            }
            if (hasAllowedGem(player)) {
                iterator.remove();
            } else if (check.attempts >= MAX_REROLLS) {
                BlissZoneWars.LOG.error("Sin gema válida para {} tras {} intentos",
                        player.getNameForScoreboard(), MAX_REROLLS);
                removeBannedGems(player);
                iterator.remove();
            } else {
                removeBannedGems(player);
                reroll(player);
                ++check.attempts;
                check.ticks = REROLL_CHECK_DELAY;
            }
        }
    }

    private static boolean isGem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        Identifier id = Registries.ITEM.getId(stack.getItem());
        return id.getNamespace().equals("blissgems") && id.getPath().contains("_gem_");
    }

    private static boolean isBanned(ItemStack stack) {
        String id = Registries.ITEM.getId(stack.getItem()).toString();
        String name = stack.getName().getString();
        String text = (id + " " + name).toLowerCase(Locale.ROOT);
        return Config.settings.gameSettings.bannedGemKeywords.stream()
                .anyMatch(word -> text.contains(word.toLowerCase(Locale.ROOT)));
    }

    private static boolean hasAllowedGem(ServerPlayerEntity player) {
        boolean found = false;
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.size(); ++i) {
            ItemStack stack = inventory.getStack(i);
            if (isGem(stack)) {
                if (isBanned(stack)) {
                    return false;
                }
                found = true;
            }
        }
        return found;
    }

    private static void removeBannedGems(ServerPlayerEntity player) {
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.size(); ++i) {
            ItemStack stack = inventory.getStack(i);
            if (isGem(stack) && isBanned(stack)) {
                inventory.setStack(i, ItemStack.EMPTY);
            }
        }
    }

    /**
     * Salida libre: aquí no se teletransporta, frena ni empuja a nadie. Los eliminados (espectadores)
     * se quedan donde estén; los vivos que salgan solo reciben aviso y, si se configura, daño.
     */
    private void tickPlayers() {
        Config.Zone zone = Config.settings.gameSettings.zoneSettings;
        // Copia: el daño de tormenta puede eliminar a alguien mientras se recorre.
        List<ServerPlayerEntity> fighters = onlineOf(alive);
        ArenaRestorer.setFighters(fighters);
        ++stormTicks;
        for (ServerPlayerEntity player : fighters) {
            redeemMythics(player);
            tickStorm(player, zone);
        }
    }

    private void tickStorm(ServerPlayerEntity player, Config.Zone zone) {
        if (player.getEntityWorld() != arena) {
            return;
        }
        double over = distanceOutside(player);
        if (over <= 0) {
            return;
        }
        if (zone.outsideWarning && stormTicks % 20 == 0) {
            player.sendMessage(Text.literal("§e⚠ Fuera de la zona: " + (int) Math.ceil(over) + " bloques"), true);
        }
        double excess = over - zone.damageBuffer;
        if (zone.damagePerBlock > 0 && excess > 0) {
            // Como el world border vanilla: se intenta cada tick y la invulnerabilidad lo deja en un golpe cada 0,5 s.
            float amount = (float) Math.max(1, Math.floor(excess * zone.damagePerBlock));
            player.damage(arena, stormSource(player), amount);
        }
    }

    private DamageSource stormSource(ServerPlayerEntity player) {
        Registry<DamageType> types = arena.getRegistryManager().getOrThrow(RegistryKeys.DAMAGE_TYPE);
        Optional<RegistryEntry.Reference<DamageType>> storm = types.getOptional(STORM_DAMAGE);
        return storm.isPresent() ? new DamageSource(storm.get()) : player.getDamageSources().outsideBorder();
    }

    private double distanceOutside(ServerPlayerEntity player) {
        return ZoneGeometry.distanceOutside(
                ZoneGeometry.isCircle(Config.settings.gameSettings.zoneSettings.shape),
                Config.locations.center.x, Config.locations.center.z, zoneDiameter,
                player.getX(), player.getZ());
    }

    private void redeemMythics(ServerPlayerEntity player) {
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.size(); ++i) {
            int index = LootManager.tokenIndex(inventory.getStack(i));
            if (index >= 0) {
                inventory.setStack(i, ItemStack.EMPTY);
                giveMythic(player, index);
            }
        }
        int carried = LootManager.tokenIndex(player.currentScreenHandler.getCursorStack());
        if (carried >= 0) {
            player.currentScreenHandler.setCursorStack(ItemStack.EMPTY);
            giveMythic(player, carried);
        }
    }

    private void giveMythic(ServerPlayerEntity player, int index) {
        List<Config.Entry> mythic = Config.settings.chestLoot.mythic;
        if (index >= mythic.size()) {
            return;
        }
        command(mythic.get(index).giveCommand, player);
        String name = mythic.get(index).customName;
        broadcast(participantsOnline(), "§d✦ " + player.getNameForScoreboard() + " §7encontró "
                + (name == null ? "un ítem mítico" : name));
    }

    private static double targetOf(Config.Zone zone, Config.Phase phase) {
        return Math.max(zone.finalDiameter, phase.targetDiameter);
    }

    /** Diámetro dentro de {@code ahead} ticks, para que el cliente interpole hacia el estado correcto. */
    private double diameterIn(int ahead) {
        Config.Zone zone = Config.settings.gameSettings.zoneSettings;
        if (!shrinking || endTicks >= 0 || phase >= zone.phases.size()) {
            return zoneDiameter;
        }
        Config.Phase current = zone.phases.get(phase);
        int total = Math.max(1, current.shrinkSeconds * 20);
        double done = Math.min(1.0, 1.0 - (phaseTicks - ahead) / (double) total);
        return shrinkFrom + (targetOf(zone, current) - shrinkFrom) * done;
    }

    private void tickZone() {
        Config.Zone zone = Config.settings.gameSettings.zoneSettings;
        String status = "Zona final";
        float progress = 1.0f;
        if (phase < zone.phases.size()) {
            Config.Phase current = zone.phases.get(phase);
            int total = Math.max(1, (shrinking ? current.shrinkSeconds : current.waitSeconds) * 20);
            double target = targetOf(zone, current);
            --phaseTicks;
            if (shrinking) {
                double done = Math.min(1.0, 1.0 - phaseTicks / (double) total);
                zoneDiameter = shrinkFrom + (target - shrinkFrom) * done;
            }
            status = (shrinking ? "Cerrando: " : "Próximo cierre: ") + Math.max(0, (phaseTicks + 19) / 20) + "s";
            progress = Math.max(0.0f, Math.min(1.0f, phaseTicks / (float) total));
            if (phaseTicks <= 0) {
                if (!shrinking) {
                    shrinking = true;
                    shrinkFrom = zoneDiameter;
                    phaseTicks = Math.max(1, current.shrinkSeconds * 20);
                    border.resync();
                    announce("§c¡La zona se cierra!", "§7Nuevo diámetro: " + (int) target,
                            SoundEvents.ENTITY_ENDER_DRAGON_GROWL);
                } else {
                    zoneDiameter = target;
                    shrinking = false;
                    ++phase;
                    if (phase < zone.phases.size()) {
                        phaseTicks = zone.phases.get(phase).waitSeconds * 20;
                    }
                }
            }
        }
        bossBar.setName(Text.literal("§fZona: §e" + (int) Math.ceil(zoneDiameter) + " §8| §f" + status
                + " §8| §fVivos: §a" + alive.size()));
        bossBar.setPercent(progress);
    }

    public boolean allowDeath(ServerPlayerEntity player) {
        if (!isParticipant(player)) {
            return true;
        }
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        wipe(player);
        player.changeGameMode(GameMode.SPECTATOR);
        // Solo se rescata de la caída al vacío. Morir fuera de la zona ya no devuelve al interior.
        if (player.getY() < arena.getBottomY()) {
            teleport(player, Config.locations.center);
        }
        if (alive.remove(player.getUuid())) {
            gemChecks.remove(player.getUuid());
            if (y < arena.getBottomY()) {
                Config.Point center = Config.locations.center;
                deathEffects(player, center.x, center.y, center.z);
            } else {
                deathEffects(player, x, y, z);
            }
            broadcast(participantsOnline(), "§c☠ " + player.getNameForScoreboard()
                    + " fue eliminado. Quedan " + alive.size());
        }
        return false;
    }

    /** Rayo decorativo, cabeza del eliminado y sonido para los participantes. */
    private void deathEffects(ServerPlayerEntity victim, double x, double y, double z) {
        LightningEntity lightning = new LightningEntity(EntityType.LIGHTNING_BOLT, arena);
        lightning.setCosmetic(true);
        lightning.setPosition(x, y, z);
        arena.spawnEntity(lightning);
        run("execute in " + arena.getRegistryKey().getValue() + " run summon minecraft:item " + x + " " + (y + 0.5)
                + " " + z + " {Item:{id:\"minecraft:player_head\",count:1,components:{\"minecraft:profile\":{name:\""
                + victim.getNameForScoreboard() + "\"}}},PickupDelay:10s}");
        Config.GameSettings settings = Config.settings.gameSettings;
        for (ServerPlayerEntity player : participantsOnline()) {
            run("execute at " + player.getNameForScoreboard() + " run playsound " + settings.deathSound + " master "
                    + player.getNameForScoreboard() + " ~ ~ ~ 1 " + settings.deathSoundPitch);
        }
    }

    private void eliminate(UUID id) {
        participants.remove(id);
        alive.remove(id);
        gemChecks.remove(id);
    }

    public void onDisconnect(ServerPlayerEntity player) {
        queue.remove(player.getUuid());
        border.forget(player.getUuid());
        if (!isParticipant(player)) {
            return;
        }
        eliminate(player.getUuid());
        bossBar.removePlayer(player);
        wipe(player);
        player.changeGameMode(GameMode.SURVIVAL);
    }

    public void onJoin(ServerPlayerEntity player) {
        if (pendingCleanup.contains(player.getUuid()) && !participants.contains(player.getUuid())) {
            release(player);
        }
    }

    public void stop() {
        if (state != State.RUNNING) {
            state = State.WAITING;
            queue.clear();
            return;
        }
        border.clear();
        for (ServerPlayerEntity player : participantsOnline()) {
            release(player);
        }
        for (Entity entity : arenaEntities()) {
            if (!previousEntities.contains(entity.getUuid())) {
                entity.discard();
            }
        }
        ArenaRestorer.discardSpawned();
        ArenaRestorer.restore();
        for (ChestBlockEntity chest : LootManager.findChests(arena,
                BlockPos.ofFloored(Config.locations.pos1.x, Config.locations.pos1.y, Config.locations.pos1.z),
                BlockPos.ofFloored(Config.locations.pos2.x, Config.locations.pos2.y, Config.locations.pos2.z))) {
            chest.clear();
            chest.markDirty();
        }
        bossBar.clearPlayers();
        participants.clear();
        alive.clear();
        gemChecks.clear();
        previousEntities.clear();
        state = State.WAITING;
    }

    private List<Entity> arenaEntities() {
        Config.Point a = Config.locations.pos1;
        Config.Point b = Config.locations.pos2;
        Box box = new Box(Math.floor(Math.min(a.x, b.x)), Math.floor(Math.min(a.y, b.y)),
                Math.floor(Math.min(a.z, b.z)), Math.floor(Math.max(a.x, b.x)) + 1.0,
                Math.floor(Math.max(a.y, b.y)) + 1.0, Math.floor(Math.max(a.z, b.z)) + 1.0);
        return arena.getOtherEntities(null, box, entity -> !(entity instanceof ServerPlayerEntity));
    }

    private void release(ServerPlayerEntity player) {
        bossBar.removePlayer(player);
        wipe(player);
        player.changeGameMode(GameMode.SURVIVAL);
        if (Config.locations.lobby != null) {
            teleport(player, Config.locations.lobby);
        }
        pendingCleanup.remove(player.getUuid());
        savePending();
    }

    private static void wipe(ServerPlayerEntity player) {
        player.closeHandledScreen();
        player.currentScreenHandler.setCursorStack(ItemStack.EMPTY);
        for (int i = 0; i < 5; ++i) {
            player.playerScreenHandler.getSlot(i).setStackNoCallbacks(ItemStack.EMPTY);
        }
        player.getInventory().clear();
        player.clearStatusEffects();
        player.extinguish();
        player.setHealth(player.getMaxHealth());
        player.getHungerManager().setFoodLevel(20);
        player.getHungerManager().setSaturationLevel(5.0f);
        player.fallDistance = 0.0;
        player.playerScreenHandler.sendContentUpdates();
    }

    private void savePending() {
        Config.savePending(pendingCleanup.stream().map(UUID::toString).toList());
    }

    private void command(String template, ServerPlayerEntity player) {
        String command = template.replace("%player%", player.getNameForScoreboard());
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        run(command);
    }

    private void run(String command) {
        server.getCommandManager().parseAndExecute(server.getCommandSource().withSilent(), command);
    }

    private ServerWorld level(String dimension) {
        return server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(dimension)));
    }

    private void teleport(ServerPlayerEntity player, Config.Point point) {
        ServerWorld level = level(point.dimension);
        if (level == null) {
            return;
        }
        player.teleport(level, point.x, point.y, point.z, Set.of(), point.yaw, point.pitch, true);
        player.fallDistance = 0.0;
    }

    private ServerPlayerEntity online(UUID id) {
        return server.getPlayerManager().getPlayer(id);
    }

    private List<ServerPlayerEntity> onlineOf(Set<UUID> ids) {
        List<ServerPlayerEntity> players = new ArrayList<>();
        for (UUID id : ids) {
            ServerPlayerEntity player = online(id);
            if (player != null) {
                players.add(player);
            }
        }
        return players;
    }

    private List<ServerPlayerEntity> queued() {
        return onlineOf(queue);
    }

    private List<ServerPlayerEntity> participantsOnline() {
        return onlineOf(participants);
    }

    private static void broadcast(List<ServerPlayerEntity> players, String message) {
        for (ServerPlayerEntity player : players) {
            player.sendMessage(Text.literal(message));
        }
    }

    private void announce(String title, String subtitle, SoundEvent sound) {
        for (ServerPlayerEntity player : participantsOnline()) {
            player.networkHandler.sendPacket(new TitleFadeS2CPacket(10, 50, 10));
            player.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal(subtitle)));
            player.networkHandler.sendPacket(new TitleS2CPacket(Text.literal(title)));
            player.networkHandler.sendPacket(new PlaySoundS2CPacket(Registries.SOUND_EVENT.getEntry(sound),
                    SoundCategory.MASTER, player.getX(), player.getY(), player.getZ(), 1.0f, 1.0f,
                    player.getRandom().nextLong()));
        }
    }

    private enum State {
        WAITING,
        COUNTDOWN,
        RUNNING
    }

    private static final class Check {
        int ticks = REROLL_CHECK_DELAY;
        int attempts = 1;
    }
}
