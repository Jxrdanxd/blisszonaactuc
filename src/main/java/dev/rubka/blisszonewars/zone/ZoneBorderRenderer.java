package dev.rubka.blisszonewars.zone;

import dev.rubka.blisszonewars.Config;
import dev.rubka.blisszonewars.mixin.DisplayEntityAccessor;
import dev.rubka.blisszonewars.mixin.TextDisplayEntityAccessor;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.decoration.Brightness;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BundleS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionSyncS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;

/**
 * Dibuja la zona desde el servidor, sin mod en el cliente.
 *
 * <p>Modo "wall": paneles TextDisplay que solo existen como paquetes (nunca se añaden al mundo),
 * así que no tienen colisión, no se guardan y no dejan residuos en la arena.
 * Modo "particles": polvo de color cerca de cada jugador.</p>
 *
 * <p>Este renderizador solo envía información: no mueve, frena ni teletransporta a nadie.</p>
 */
public final class ZoneBorderRenderer {
    private static final int ZONE_RGB = 0xFFD400;
    private static final int NEXT_RGB = 0xFFFFFF;
    private static final int PARTICLE_INTERVAL = 10;
    private static final double PARTICLE_RADIUS = 32.0;

    /** Jugadores que ya tienen los paneles en su cliente. */
    private final Map<UUID, ServerPlayerEntity> viewers = new HashMap<>();
    private ServerWorld world;
    private Wall zoneWall;
    private Wall nextWall;
    private DustParticleEffect zoneDust;
    private DustParticleEffect nextDust;
    private boolean circle;
    private boolean showNext;
    private double centerX;
    private double centerZ;
    private int updateTicks;
    private int ticks;

    public void start(ServerWorld arena, Config.Zone zone, double x, double y, double z) {
        clear();
        Config.Border style = zone.border == null ? new Config.Border() : zone.border;
        world = arena;
        circle = ZoneGeometry.isCircle(zone.shape);
        showNext = style.showNextZone;
        centerX = x;
        centerZ = z;
        updateTicks = Math.max(1, Math.min(20, style.updateTicks));
        ticks = 0;
        if ("particles".equalsIgnoreCase(style.style)) {
            zoneDust = new DustParticleEffect(ZoneGeometry.rgb(style.color, ZONE_RGB), 1.5f);
            nextDust = new DustParticleEffect(ZoneGeometry.rgb(style.nextZoneColor, NEXT_RGB), 1.0f);
        } else if (!"none".equalsIgnoreCase(style.style)) {
            double baseY = y + style.bottomOffset;
            double height = Math.max(1.0, Math.min(512.0, style.height));
            zoneWall = new Wall(baseY, height, ZoneGeometry.argb(style.color, style.opacity, ZONE_RGB));
            if (showNext) {
                nextWall = new Wall(baseY, height,
                        ZoneGeometry.argb(style.nextZoneColor, style.nextZoneOpacity, NEXT_RGB));
            }
        }
    }

    /**
     * Llamar una vez por tick mientras haya partida.
     *
     * @param audience     jugadores que deben ver el borde
     * @param diameterIn   diámetro que tendrá la zona dentro de N ticks
     * @param nextDiameter diámetro del siguiente cierre, o NaN si no queda ninguno
     */
    public void tick(List<ServerPlayerEntity> audience, IntToDoubleFunction diameterIn, double nextDiameter) {
        if (world == null) {
            return;
        }
        ticks++;
        if (zoneWall != null) {
            tickWalls(audience, diameterIn, nextDiameter);
        } else if (zoneDust != null && ticks % PARTICLE_INTERVAL == 0) {
            tickParticles(audience, diameterIn.applyAsDouble(0), nextDiameter);
        }
    }

    /**
     * Fuerza el envío en el próximo {@link #tick} y realinea la cadencia. Se llama al empezar un cierre,
     * para que el muro del cliente arranque en el mismo tick que el servidor.
     */
    public void resync() {
        ticks = -1;
    }

    /** El jugador se desconectó: su cliente ya no tiene los paneles. */
    public void forget(UUID id) {
        viewers.remove(id);
    }

    public void clear() {
        for (ServerPlayerEntity player : viewers.values()) {
            destroyFor(player);
        }
        viewers.clear();
        world = null;
        zoneWall = null;
        nextWall = null;
        zoneDust = null;
        nextDust = null;
    }

    private void tickWalls(List<ServerPlayerEntity> audience, IntToDoubleFunction diameterIn, double nextDiameter) {
        List<Packet<? super ClientPlayPacketListener>> changes = new ArrayList<>();
        if (!zoneWall.placed || ticks % updateTicks == 0) {
            // Se envía el estado de dentro de 'updateTicks' y el cliente interpola hasta él:
            // movimiento continuo y sin retraso respecto al servidor.
            double diameter = diameterIn.applyAsDouble(updateTicks);
            zoneWall.moveTo(diameter, changes);
            if (nextWall != null) {
                // NaN < x es falso: sin siguiente zona el anillo queda oculto.
                nextWall.moveTo(nextDiameter < diameter - 0.01 ? nextDiameter : 0.0, changes);
            }
        }

        Set<UUID> present = new HashSet<>();
        for (ServerPlayerEntity player : audience) {
            if (player.getEntityWorld() != world) {
                continue;
            }
            present.add(player.getUuid());
            // Objeto distinto = reconexión o reaparición: el cliente empezó de cero.
            if (viewers.put(player.getUuid(), player) != player) {
                List<Packet<? super ClientPlayPacketListener>> spawn = new ArrayList<>();
                zoneWall.spawnPackets(spawn);
                if (nextWall != null) {
                    nextWall.spawnPackets(spawn);
                }
                send(player, spawn);
            } else if (!changes.isEmpty()) {
                send(player, changes);
            }
        }
        viewers.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) {
                return false;
            }
            destroyFor(entry.getValue());
            return true;
        });
    }

    private void destroyFor(ServerPlayerEntity player) {
        if (zoneWall != null) {
            player.networkHandler.sendPacket(new EntitiesDestroyS2CPacket(zoneWall.ids()));
        }
        if (nextWall != null) {
            player.networkHandler.sendPacket(new EntitiesDestroyS2CPacket(nextWall.ids()));
        }
    }

    private static void send(ServerPlayerEntity player, List<Packet<? super ClientPlayPacketListener>> packets) {
        // El bundle hace que el cliente aplique todos los paneles en el mismo fotograma.
        player.networkHandler.sendPacket(new BundleS2CPacket(packets));
    }

    private void tickParticles(List<ServerPlayerEntity> audience, double diameter, double nextDiameter) {
        for (ServerPlayerEntity player : audience) {
            if (player.getEntityWorld() != world) {
                continue;
            }
            dustRing(player, diameter, zoneDust);
            if (showNext && nextDiameter < diameter - 0.01) {
                dustRing(player, nextDiameter, nextDust);
            }
        }
    }

    private void dustRing(ServerPlayerEntity player, double diameter, DustParticleEffect dust) {
        for (int index = 0; index < ZoneGeometry.SEGMENTS; index++) {
            ZoneGeometry.Segment segment = ZoneGeometry.segment(circle, centerX, centerZ, diameter, index);
            double along = Math.toRadians(segment.outwardYaw());
            int points = Math.max(1, (int) Math.ceil(segment.width() / 1.5));
            for (int i = 0; i < points; i++) {
                double offset = segment.width() * ((i + 0.5) / points - 0.5);
                double x = segment.x() + Math.cos(along) * offset;
                double z = segment.z() + Math.sin(along) * offset;
                if (Math.hypot(x - player.getX(), z - player.getZ()) > PARTICLE_RADIUS) {
                    continue;
                }
                for (int dy = -1; dy <= 3; dy += 2) {
                    world.spawnParticles(player, dust, true, true, x, player.getY() + dy, z,
                            1, 0.0, 0.0, 0.0, 0.0);
                }
            }
        }
    }

    /** Un anillo de paneles: dos por tramo porque un TextDisplay solo se ve por delante. */
    private final class Wall {
        private final DisplayEntity.TextDisplayEntity[] panels =
                new DisplayEntity.TextDisplayEntity[ZoneGeometry.SEGMENTS * 2];
        private final double baseY;
        private final double height;
        private double drawn = Double.NaN;
        private boolean placed;

        private Wall(double baseY, double height, int argb) {
            this.baseY = baseY;
            this.height = height;
            for (int i = 0; i < panels.length; i++) {
                DisplayEntity.TextDisplayEntity panel =
                        new DisplayEntity.TextDisplayEntity(EntityType.TEXT_DISPLAY, world);
                TextDisplayEntityAccessor text = (TextDisplayEntityAccessor) (Object) panel;
                text.blisszonewars$setText(Text.literal(" "));
                text.blisszonewars$setBackground(argb);
                DisplayEntityAccessor display = (DisplayEntityAccessor) (Object) panel;
                display.blisszonewars$setBrightness(new Brightness(15, 15));
                display.blisszonewars$setViewRange(10.0f);
                display.blisszonewars$setInterpolationDuration(updateTicks);
                display.blisszonewars$setTeleportDuration(updateTicks);
                panels[i] = panel;
            }
        }

        /** Recoloca los paneles; si cambió, añade a {@code out} los paquetes de actualización. */
        private void moveTo(double diameter, List<Packet<? super ClientPlayPacketListener>> out) {
            if (Math.abs(diameter - drawn) < 1.0e-3) {
                return;
            }
            drawn = diameter;
            boolean update = placed;
            boolean visible = diameter > 0;
            placed = true;
            for (int index = 0; index < ZoneGeometry.SEGMENTS; index++) {
                ZoneGeometry.Segment segment =
                        ZoneGeometry.segment(circle, centerX, centerZ, Math.max(0.0, diameter), index);
                for (int face = 0; face < 2; face++) {
                    DisplayEntity.TextDisplayEntity panel = panels[index * 2 + face];
                    // Al ocultar solo se escala a cero; la primera colocación sí necesita posición.
                    if (visible || !update) {
                        panel.setPosition(segment.x(), baseY, segment.z());
                        panel.setYaw(segment.outwardYaw() + face * 180.0f);
                    }
                    ((DisplayEntityAccessor) (Object) panel).blisszonewars$setTransformation(
                            panelTransform((float) segment.width(), visible ? (float) height : 0.0f));
                    if (update) {
                        // Reinicia la interpolación aunque el valor no cambie.
                        panel.getDataTracker().set(DisplayEntityAccessor.blisszonewars$startInterpolationKey(), 0, true);
                        out.add(EntityPositionSyncS2CPacket.create(panel));
                        List<DataTracker.SerializedEntry<?>> dirty = panel.getDataTracker().getDirtyEntries();
                        if (dirty != null) {
                            out.add(new EntityTrackerUpdateS2CPacket(panel.getId(), dirty));
                        }
                    }
                }
            }
        }

        private void spawnPackets(List<Packet<? super ClientPlayPacketListener>> out) {
            for (DisplayEntity.TextDisplayEntity panel : panels) {
                out.add(new EntitySpawnS2CPacket(panel.getId(), panel.getUuid(),
                        panel.getX(), panel.getY(), panel.getZ(), panel.getPitch(), panel.getYaw(),
                        panel.getType(), 0, Vec3d.ZERO, panel.getYaw()));
                List<DataTracker.SerializedEntry<?>> data = panel.getDataTracker().getChangedEntries();
                if (data != null) {
                    out.add(new EntityTrackerUpdateS2CPacket(panel.getId(), data));
                }
            }
        }

        private int[] ids() {
            int[] ids = new int[panels.length];
            for (int i = 0; i < panels.length; i++) {
                ids[i] = panels[i].getId();
            }
            return ids;
        }
    }

    /**
     * El fondo de un TextDisplay con texto " " mide 1/8 x 1/4 de bloque y está descentrado 1/80:
     * escala (8w, 4h) y traslación -0.1w lo convierten en un rectángulo w x h centrado.
     */
    static AffineTransformation panelTransform(float width, float height) {
        return new AffineTransformation(
                new Vector3f(-0.1f * width, 0.0f, 0.0f), new Quaternionf(),
                new Vector3f(height > 0 ? 8.0f * width : 0.0f, 4.0f * height, 1.0f), new Quaternionf());
    }
}
