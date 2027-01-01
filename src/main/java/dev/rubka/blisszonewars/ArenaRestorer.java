package dev.rubka.blisszonewars;

import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.vehicle.VehicleEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Clearable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3i;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Restaura la arena. Como ahora se puede salir libremente, además de la caja pos1-pos2 cubre
 * lo que los participantes cambian fuera de ella.
 */
public final class ArenaRestorer {
    private static final int RESTORE_FLAGS = 786;
    /** Alcance de colocar o romper bloques, con margen. */
    private static final int ACTION_RADIUS = 8;
    private static final Map<BlockPos, Saved> ORIGINAL = new LinkedHashMap<>();
    private static final Set<UUID> SPAWNED = new HashSet<>();
    private static List<ServerPlayerEntity> fighters = List.of();
    private static ServerWorld level;
    private static BlockPos min;
    private static BlockPos max;

    private ArenaRestorer() {
    }

    public static void start(ServerWorld arena, BlockPos a, BlockPos b) {
        ORIGINAL.clear();
        SPAWNED.clear();
        fighters = List.of();
        level = arena;
        min = BlockPos.min(a, b);
        max = BlockPos.max(a, b);
    }

    /** Jugadores vivos: lo que cambie a su alrededor se restaura aunque esté fuera de la caja. */
    public static void setFighters(List<ServerPlayerEntity> players) {
        fighters = players;
    }

    public static boolean contains(BlockPos p) {
        return p.getX() >= min.getX() && p.getX() <= max.getX()
                && p.getY() >= min.getY() && p.getY() <= max.getY()
                && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
    }

    private static boolean nearFighter(BlockPos p) {
        for (ServerPlayerEntity player : fighters) {
            if (player.getEntityWorld() != level) {
                continue;
            }
            BlockPos at = player.getBlockPos();
            if (Math.abs(at.getX() - p.getX()) <= ACTION_RADIUS
                    && Math.abs(at.getY() - p.getY()) <= ACTION_RADIUS
                    && Math.abs(at.getZ() - p.getZ()) <= ACTION_RADIUS) {
                return true;
            }
        }
        return false;
    }

    /** Agua, lava o fuego que se propagan desde un cambio ya registrado. */
    private static boolean touchesRecorded(BlockPos p) {
        for (Direction side : Direction.values()) {
            if (ORIGINAL.containsKey(p.offset(side))) {
                return true;
            }
        }
        return false;
    }

    public static void record(ServerWorld where, BlockPos pos) {
        if (level != where || ORIGINAL.containsKey(pos)) {
            return;
        }
        if (!contains(pos) && !nearFighter(pos) && !touchesRecorded(pos)) {
            return;
        }
        BlockEntity be = where.getBlockEntity(pos);
        NbtCompound tag = be == null ? null : be.createNbtWithIdentifyingData(where.getRegistryManager());
        ORIGINAL.put(pos.toImmutable(), new Saved(where.getBlockState(pos), tag));
    }

    public static void trackSpawn(ServerWorld where, Entity entity) {
        if (level != where) {
            return;
        }
        boolean debris = entity instanceof ItemEntity || entity instanceof ExperienceOrbEntity
                || entity instanceof ProjectileEntity || entity instanceof VehicleEntity
                || entity instanceof TntEntity || entity instanceof FallingBlockEntity;
        if (debris && (contains(entity.getBlockPos()) || nearFighter(entity.getBlockPos()))) {
            SPAWNED.add(entity.getUuid());
        }
    }

    /** Borra lo anotado por {@link #trackSpawn}. Las entidades en chunks descargados no se tocan. */
    public static void discardSpawned() {
        if (level == null) {
            return;
        }
        for (UUID id : SPAWNED) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                entity.discard();
            }
        }
        SPAWNED.clear();
    }

    public static void restore() {
        if (level == null) {
            return;
        }
        ServerWorld target = level;
        level = null;
        fighters = List.of();
        List<BlockPos> order = new ArrayList<>(ORIGINAL.keySet());
        order.sort(Comparator.comparingInt(Vec3i::getY));
        for (BlockPos pos : order) {
            Saved saved = ORIGINAL.get(pos);
            BlockEntity current = target.getBlockEntity(pos);
            if (current instanceof Clearable clearable) {
                clearable.clear();
            }
            target.setBlockState(pos, saved.state(), RESTORE_FLAGS);
            if (saved.blockEntity() != null) {
                BlockEntity be = BlockEntity.createFromNbt(pos, saved.state(), saved.blockEntity(),
                        target.getRegistryManager());
                if (be != null) {
                    target.addBlockEntity(be);
                }
            }
        }
        ORIGINAL.clear();
    }

    record Saved(BlockState state, NbtCompound blockEntity) {
    }
}
