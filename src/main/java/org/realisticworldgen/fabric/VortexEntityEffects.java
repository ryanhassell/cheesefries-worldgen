package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ambient.AmbientCreature;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.fish.WaterAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.TornadoLiftPolicy;
import org.realisticworldgen.planet.TornadoLiftPolicy.LiftClass;
import org.realisticworldgen.planet.TornadoLiftPolicy.Release;
import org.realisticworldgen.planet.TornadoLiftPolicy.Velocity;
import org.realisticworldgen.planet.atmosphere.RankineProfile;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Tornado lift, orbit, throw and fall (SEVERE-VORTICES-V2 section 5, task SV-6): the server adapter of the pure
 * {@link TornadoLiftPolicy}. Each level tick it reads the touched-down tornadoes near players from
 * {@link AtmosphereService#vortices}, captures the entities the policy allows, holds them in an orbit by setting their
 * velocity, throws them at the end of the episode and caps the fall of thrown passive mobs.
 *
 * <p>Grief rules kept: the game rules {@code tornado_lift} and {@code tornado_lift_players}; nothing unless the level's
 * atmosphere is running (never while it catches up after a sleep or a reload); only entities within 256 blocks of a player;
 * chunks only through {@code getChunkNow}; every orbit and throw velocity clipped inside the world border; impulses go
 * through the vanilla motion packet ({@code syncVelocity}); the exclusions of V1 2.3 and V2 5.4. Capture needs a sky-open
 * column on the {@code MOTION_BLOCKING_NO_LEAVES} heightmap (a tree does not shelter, a roof does). State is transient:
 * a reload ends every orbit and every fall mark.
 */
public final class VortexEntityEffects {
    /** Entities farther than this from every player are never touched (V1 2.3). */
    static final double PLAYER_RANGE = 256;
    /** Tornadoes whose captured volume reaches within this of a player are read. */
    static final TagKey<EntityType<?>> IMMUNE = TagKey.create(Registries.ENTITY_TYPE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "tornado_immune"));

    private static final Map<ServerLevel, State> STATES = new WeakHashMap<>();

    private VortexEntityEffects() {}

    public static void register() {
        StormWarningService.register();
        ServerTickEvents.END_LEVEL_TICK.register(level -> WeatherTickGuard.run(level, "VortexEntityEffects",
                level.getGameTime(), () -> tick(level)));
    }

    /** The copied scalars of one tornado this tick (the sampler's views are pooled); velocity in blocks per tick. */
    record Funnel(long id, int kind, double cx, double cz, double rc, double vPeak, int sense, double vx, double vz) {
        // A held player may move under cover or teleport while another player keeps this funnel in view.
        // Keep the normal throw at the capture boundary, inside the wider wind field.
        boolean reachesPlayer(double distance, double eyeY, double firstFreeY) {
            return eyeY >= firstFreeY && distance < RankineProfile.TAPER_END_RC * rc;
        }
    }

    private static final class Cap {
        final UUID uuid; final int entityId; final long funnel; final LiftClass cls; final boolean player, item;
        final double h; int orbit, airborne;
        Cap(Entity e, long funnel, LiftClass cls) {
            uuid = e.getUUID(); entityId = e.getId(); this.funnel = funnel; this.cls = cls;
            player = e instanceof Player; item = e instanceof ItemEntity; h = TornadoLiftPolicy.hash01(e.getId());
        }
    }

    private static final class Thrown {
        final UUID uuid; final int entityId; boolean passive; int ticks;
        Thrown(Entity e, boolean passive) { uuid = e.getUUID(); entityId = e.getId(); this.passive = passive; }
    }

    private static final class State {
        final Map<UUID, Cap> caps = new LinkedHashMap<>();
        final Map<UUID, Thrown> thrown = new LinkedHashMap<>();
        final Map<UUID, Long> cooldown = new HashMap<>();
        final TornadoLiftPolicy.Ledger ledger = new TornadoLiftPolicy.Ledger();
        long entitiesLifted;
    }

    private static State state(ServerLevel level) {
        return STATES.computeIfAbsent(level, l -> new State());
    }

    /** Entities this level's tornadoes have lifted since the world loaded (SV-7's {@code /weather query} count may read it). */
    public static long entitiesLifted(ServerLevel level) {
        State s = STATES.get(level);
        return s == null ? 0 : s.entitiesLifted;
    }

    // ---------------------------------------------------------------------------------------------------------- tick

    static void tick(ServerLevel level) {
        State st = state(level);
        if (st.caps.isEmpty() && st.thrown.isEmpty() && st.cooldown.isEmpty() && level.players().isEmpty()) return;
        long now = level.getGameTime();
        st.ledger.beginTick(now);
        st.cooldown.values().removeIf(until -> until <= now);
        updateThrown(level, st);
        var storms = StormGameRules.tornadoLift(level.getServer()) ? AtmosphereWeatherAdapter.liveStorms(level) : null;
        if (storms == null) {
            releaseAll(st);
            return;
        }
        double wrap = wrapSide(level);
        List<Funnel> funnels = funnels(level, wrap, storms);
        Map<Long, Funnel> byId = new HashMap<>();
        for (Funnel f : funnels) byId.put(f.id(), f);
        updateCaptured(level, st, byId, wrap, now);
        if (!funnels.isEmpty()) {
            captureNew(level, st, funnels, wrap, now);
            if (StormGameRules.stormAnimalsFlee(level.getServer()))
                StormAnimalFlee.tick(level, funnels, wrap, now, st.caps.keySet(), st.thrown.keySet());
        }
    }

    /** Nothing lifts while the atmosphere catches up (after a sleep or a reload), pauses or has failed. */
    static boolean healthAllows(AtmosphereService.Health health) {
        return health == AtmosphereService.Health.RUNNING || health == AtmosphereService.Health.SPINNING_UP;
    }

    static double wrapSide(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g
                && g.model().config.topology() == org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED
                ? g.model().config.side() : 0;
    }

    /** The shorter way from {@code b} to {@code a} on a torus of this side (the plain difference when the side is 0). */
    static double delta(double a, double b, double side) {
        double d = a - b;
        if (side > 0) d -= side * Math.floor(d / side + 0.5);
        return d;
    }

    private static List<Funnel> funnels(ServerLevel level, double wrap, AtmosphereWeatherAdapter.FramePair storms) {
        Map<Long, Funnel> out = new LinkedHashMap<>();
        for (ServerPlayer p : level.players()) {
            if (!p.isAlive() || p.isRemoved()) continue;
            for (VortexView v : storms.vortices(p.getX(), p.getZ())) {
                if (v.isCyclone() || !v.touchdown || !(v.radius > 0) || !(v.presence > 0.05f)) continue;
                double dx = delta(v.cx, p.getX(), wrap), dz = delta(v.cz, p.getZ(), wrap);
                if (Math.hypot(dx, dz) > PLAYER_RANGE + TornadoLiftPolicy.CAPTURE_RADIUS_RC * v.radius) continue;
                out.putIfAbsent(v.id, new Funnel(v.id, v.kind, p.getX() + dx, p.getZ() + dz, v.radius,
                        v.vmax * v.presence, v.sense, v.vx / 20.0, v.vz / 20.0));
            }
        }
        return new ArrayList<>(out.values());
    }

    // ---------------------------------------------------------------------------------------------------------- capture

    private static void captureNew(ServerLevel level, State st, List<Funnel> funnels, double wrap, long now) {
        boolean playersAllowed = StormGameRules.tornadoLiftPlayers(level.getServer());
        for (Funnel f : funnels) {
            double reach = TornadoLiftPolicy.CAPTURE_RADIUS_RC * f.rc();
            AABB box = new AABB(f.cx() - reach, level.getMinY(), f.cz() - reach, f.cx() + reach, level.getMaxY() + 1,
                    f.cz() + reach);
            List<Entity> list = new ArrayList<>(level.getEntities((Entity) null, box,
                    e -> e.isAlive() && !e.isRemoved() && (e instanceof ItemEntity || e instanceof LivingEntity)));
            list.sort(Comparator.comparingInt(Entity::getId));
            for (Entity e : list) {
                if (st.caps.containsKey(e.getUUID()) || st.thrown.containsKey(e.getUUID())) continue;
                Long until = st.cooldown.get(e.getUUID());
                boolean cooling = until != null && until > now;
                boolean player = e instanceof Player, item = e instanceof ItemEntity;
                double dx = delta(e.getX(), f.cx(), wrap), dz = delta(e.getZ(), f.cz(), wrap);
                double dist = Math.hypot(dx, dz);
                if (dist > reach) continue;
                LiftClass cls = TornadoLiftPolicy.classify(item, e.getBbWidth(), e.getBbHeight());
                double wind = TornadoLiftPolicy.localWind(dx, dz, f.vPeak(), f.rc(), f.sense());
                boolean enough = wind >= TornadoLiftPolicy.threshold(cls, player);
                if (!enough && (player || item || wind <= org.realisticworldgen.planet.WeatherWindPolicy.START_METRES_PER_SECOND))
                    continue;
                if (!nearPlayer(level, e)) continue;
                var traits = traits(level, e);
                if (TornadoLiftPolicy.excluded(traits, playersAllowed)) continue;
                boolean exposed = exposed(level, e);
                if (!enough) {
                    // under the class threshold: the wind only pushes it, and only where nothing roofs it
                    if (exposed && e instanceof LivingEntity living) pushMob(level, living, dx, dz, f);
                    continue;
                }
                boolean hole = player && e.isCrouching() && inHole(level, e);
                var candidate = new TornadoLiftPolicy.Candidate(cls, player, false, exposed, hole, cooling, f.kind(), dist,
                        f.rc(), wind);
                if (!TornadoLiftPolicy.captured(candidate)) continue;
                if (!st.ledger.tryCapture(f.id())) continue;
                st.caps.put(e.getUUID(), new Cap(e, f.id(), cls));
                st.entitiesLifted++;
                if (e instanceof Mob mob && st.ledger.trySound(f.id())) mob.playAmbientSound();
            }
        }
    }

    private static void pushMob(ServerLevel level, LivingEntity e, double dx, double dz, Funnel f) {
        double[] w = org.realisticworldgen.planet.atmosphere.RankineProfile.surfaceWind(dx, dz, f.vPeak(), f.rc(), f.sense(), 0, 0);
        WeatherWindEffects.apply(level, e, w[0], w[1], 1.0, 1);
    }

    private static boolean nearPlayer(ServerLevel level, Entity e) {
        for (ServerPlayer p : level.players()) {
            if (!p.isAlive()) continue;
            double dx = p.getX() - e.getX(), dz = p.getZ() - e.getZ();
            if (dx * dx + dz * dz <= PLAYER_RANGE * PLAYER_RANGE) return true;
        }
        return false;
    }

    /** The sky-open test at the entity's eye on the no-leaves heightmap of an already loaded chunk. */
    static boolean exposed(ServerLevel level, Entity e) {
        int bx = Mth.floor(e.getX()), bz = Mth.floor(e.getZ());
        LevelChunk chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
        if (chunk == null) return false;
        return Heights.free(chunk, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) <= Mth.floor(e.getEyeY());
    }

    /** True when all four horizontal neighbours at foot level are full collision blocks (loaded chunks only). */
    static boolean inHole(ServerLevel level, Entity e) {
        BlockPos foot = e.blockPosition();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos n = foot.relative(d);
            LevelChunk chunk = level.getChunkSource().getChunkNow(n.getX() >> 4, n.getZ() >> 4);
            if (chunk == null || !chunk.getBlockState(n).isCollisionShapeFullBlock(level, n)) return false;
        }
        return true;
    }

    static TornadoLiftPolicy.Traits traits(ServerLevel level, Entity e) {
        Player p = e instanceof Player pl ? pl : null;
        boolean tamed = e instanceof TamableAnimal t && t.isTame()
                || e instanceof AbstractHorse h && h.isTamed()
                || e instanceof OwnableEntity o && o.getOwnerReference() != null;
        boolean riders = e.isVehicle(), rider = e.isPassenger();
        boolean water = e instanceof WaterAnimal && e.isInWater();
        return new TornadoLiftPolicy.Traits(p != null, tamed, e.hasCustomName(), e instanceof Leashable l && l.isLeashed(),
                e instanceof ArmorStand, e instanceof HangingEntity,
                false, // an owned death pile: ItemEntity's owner field is private and has no accessor on 26.3
                e instanceof ExperienceOrb, e instanceof Projectile, e.getType().builtInRegistryHolder().is(IMMUNE), water,
                p != null && p.isCreative(), p != null && p.isSpectator(),
                p != null && (p.getAbilities().flying || p.isFallFlying()), p != null && p.isSleeping(), riders, rider);
    }

    // ---------------------------------------------------------------------------------------------------------- held

    private static void updateCaptured(ServerLevel level, State st, Map<Long, Funnel> byId, double wrap, long now) {
        boolean playersAllowed = StormGameRules.tornadoLiftPlayers(level.getServer());
        var border = level.getWorldBorder();
        for (Iterator<Cap> it = st.caps.values().iterator(); it.hasNext(); ) {
            Cap c = it.next();
            Entity e = level.getEntity(c.entityId);
            Funnel f = byId.get(c.funnel);
            if (e == null || !e.getUUID().equals(c.uuid) || !e.isAlive() || e.isRemoved() || f == null
                    || TornadoLiftPolicy.excluded(traits(level, e), playersAllowed) || e.isInWater()) {
                st.ledger.release(c.funnel);
                it.remove();
                continue;
            }
            int bx = Mth.floor(e.getX()), bz = Mth.floor(e.getZ());
            LevelChunk chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
            if (chunk == null || !border.isWithinBounds(e.getX(), e.getZ())) {
                st.ledger.release(c.funnel);
                it.remove();
                continue;
            }
            double ground = Heights.free(chunk, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            double dx = delta(e.getX(), f.cx(), wrap), dz = delta(e.getZ(), f.cz(), wrap);
            double dist = Math.hypot(dx, dz);
            if (c.player && !f.reachesPlayer(dist, e.getEyeY(), ground)) {
                st.ledger.release(c.funnel);
                it.remove();
                continue;
            }
            double wind = TornadoLiftPolicy.localWind(dx, dz, f.vPeak(), f.rc(), f.sense());
            c.orbit++;
            if (!e.onGround()) c.airborne++;
            Release r = TornadoLiftPolicy.release(c.cls, c.player, c.orbit, c.airborne, dist, f.rc(), wind);
            Velocity v;
            if (r == Release.NONE) {
                v = TornadoLiftPolicy.orbit(dx, dz, e.getY() - ground, f.rc(), f.vPeak(), f.sense(), c.h,
                        TornadoLiftPolicy.heightTarget(f.vPeak(), f.kind(), c.player));
            } else {
                v = TornadoLiftPolicy.thrown(dx, dz, f.rc(), f.vPeak(), f.sense(), c.h, e.getDeltaMovement().y, c.item);
                st.cooldown.put(c.uuid, now + (c.player ? TornadoLiftPolicy.PLAYER_COOLDOWN_TICKS : TornadoLiftPolicy.COOLDOWN_TICKS));
                Thrown t = new Thrown(e, isPassive(e));
                st.thrown.put(c.uuid, t);
                if (t.passive) markPassive(st, t);
                st.ledger.release(c.funnel);
                it.remove();
            }
            apply(e, TornadoLiftPolicy.clipToBorder(e.getX(), e.getZ(), v, border.getMinX(), border.getMaxX(),
                    border.getMinZ(), border.getMaxZ()));
        }
    }

    private static void apply(Entity e, Velocity v) {
        e.setDeltaMovement(v.x(), v.y(), v.z());
        e.syncVelocity = true; // ServerEntity sends the vanilla motion packet, to the player too
    }

    // ---------------------------------------------------------------------------------------------------------- thrown

    static boolean isPassive(Entity e) {
        return e instanceof Animal || e instanceof AmbientCreature || e instanceof AbstractVillager;
    }

    private static void markPassive(State st, Thrown t) {
        for (Object evicted : st.ledger.mark(t.uuid)) {
            Thrown old = st.thrown.get((UUID) evicted);
            if (old != null) old.passive = false; // oldest mark cleared first: that mob keeps vanilla fall damage
        }
    }

    private static void updateThrown(ServerLevel level, State st) {
        var border = level.getWorldBorder();
        for (Iterator<Thrown> it = st.thrown.values().iterator(); it.hasNext(); ) {
            Thrown t = it.next();
            Entity e = level.getEntity(t.entityId);
            t.ticks++;
            if (e == null || !e.getUUID().equals(t.uuid) || !e.isAlive() || e.isRemoved()
                    || t.ticks > TornadoLiftPolicy.THROWN_TRACK_TICKS || e.isInWater() || t.ticks > 2 && e.onGround()) {
                st.ledger.unmark(t.uuid);
                it.remove();
                continue;
            }
            var motion = e.getDeltaMovement();
            if (t.passive && e instanceof LivingEntity living) {
                e.fallDistance = TornadoLiftPolicy.clampFallDistance(e.fallDistance, living.getMaxHealth(), motion.y);
            }
            Velocity clipped = TornadoLiftPolicy.clipToBorder(e.getX(), e.getZ(), new Velocity(motion.x, motion.y, motion.z),
                    border.getMinX(), border.getMaxX(), border.getMinZ(), border.getMaxZ());
            if (Math.abs(clipped.x() - motion.x) > 1e-9 || Math.abs(clipped.z() - motion.z) > 1e-9) apply(e, clipped);
        }
    }

    private static void releaseAll(State st) {
        if (st.caps.isEmpty()) return;
        for (Cap c : st.caps.values()) st.ledger.release(c.funnel);
        st.caps.clear();
    }
}
