package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.realisticworldgen.planet.StormWarningPolicy;
import org.realisticworldgen.planet.StormWarningPolicy.Decision;
import org.realisticworldgen.planet.StormWarningPolicy.PlayerState;
import org.realisticworldgen.planet.StormWarningPolicy.Threat;
import org.realisticworldgen.planet.TornadoLiftPolicy;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Storm warnings (SX-2, was SV-11): an action-bar line and one chime when a tornado, landspout, waterspout or cyclone threatens
 * a player. Every 20 ticks per level, only while the {@code storm_warnings} rule is true and the atmosphere is running or
 * spinning up (the gate of {@link VortexEntityEffects#healthAllows}). {@link StormWarningPolicy} controls all decisions.
 * The line is a translatable component with the English text as its fallback, so a client that does
 * not have the mod's language file still reads it. The chime is the vanilla note-block chime sent to that player only, on the
 * first line of a warning. Installed from {@link VortexEntityEffects#register()}.
 */
public final class StormWarningService {
    /** Players are checked this often, ticks. */
    static final int CHECK_INTERVAL_TICKS = 20;

    private static final Map<ServerLevel, Map<UUID, Watch>> STATES = new WeakHashMap<>();

    private StormWarningService() {}

    static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.getGameTime() % CHECK_INTERVAL_TICKS != 0) return;
            WeatherTickGuard.run(level, "StormWarningService", level.getGameTime(), () -> tick(level));
        });
    }

    static void tick(ServerLevel level) {
        Map<UUID, Watch> states = STATES.computeIfAbsent(level, l -> new HashMap<>());
        if (level.players().isEmpty()) {
            states.clear();
            return;
        }
        var storms = StormGameRules.stormWarnings(level.getServer()) ? AtmosphereWeatherAdapter.liveStorms(level) : null;
        boolean enabled = storms != null;
        double wrap = enabled ? VortexEntityEffects.wrapSide(level) : 0;
        long now = level.getGameTime();
        states.keySet().removeIf(id -> level.getPlayerByUUID(id) == null);
        for (ServerPlayer p : level.players()) {
            Watch watch = states.computeIfAbsent(p.getUUID(), id -> new Watch());
            boolean live = enabled && p.isAlive() && !p.isRemoved();
            double x = p.getX(), z = p.getZ();
            List<VortexView> vortices = live ? storms.vortices(x, z) : List.of();
            Scan scan = scan(vortices, x, z, wrap);
            Threat threat = scan.nearest();
            watch.record(threat, storms, now, p.getId(), p.blockPosition().asLong());
            Decision d = StormWarningPolicy.decide(watch.pacing, live, threat, now, scan.contact());
            if (d.action() == StormWarningPolicy.Action.NONE) continue;
            p.sendOverlayMessage(overlay(d, vortices, x, z, wrap));
            if (d.chime()) chime(level, p);
        }
    }

    /** A manual reading can show the latest distance even while an unchanged alert is quiet. */
    static Threat approaching(ServerLevel level, ServerPlayer player) {
        var states = STATES.get(level);
        var watch = states == null ? null : states.get(player.getUUID());
        if (watch == null || watch.last == null || !player.isAlive() || player.isRemoved()
                || !StormGameRules.stormWarnings(level.getServer())) return null;
        return watch.current(AtmosphereWeatherAdapter.liveStorms(level), level.getGameTime(),
                player.getId(), player.blockPosition().asLong());
    }

    // Same lifetime as the warning policy. Never retain the player, level or weather frames.
    static final class Watch {
        final PlayerState pacing = new PlayerState();
        private Threat last;
        private long checked, source, position;
        private int entity;
        private double weatherTick;

        void record(Threat t, AtmosphereWeatherAdapter.FramePair frames, long now, int id, long pos) {
            last = null; // A warning in its grace period is not a current observation.
            if (t == null || frames == null || frames.held()
                    || (t.kind() != StormWarningPolicy.Kind.TORNADO && t.kind() != StormWarningPolicy.Kind.HURRICANE)
                    || !(t.etaSeconds() > 0 && t.etaSeconds() <= StormWarningPolicy.APPROACH_MAX_SECONDS)) return;
            last = t;
            checked = now;
            source = frames.a().sourceId();
            weatherTick = frames.tick();
            entity = id;
            position = pos;
        }

        Threat current(AtmosphereWeatherAdapter.FramePair frames, long now, int id, long pos) {
            if (last == null || frames == null || frames.held() || id != entity || pos != position
                    || now < checked || now - checked >= CHECK_INTERVAL_TICKS || frames.a().sourceId() != source) return null;
            double age = frames.tick() - weatherTick;
            double eta = last.etaSeconds();
            if (!(age >= 0 && age < CHECK_INTERVAL_TICKS && age < eta * WeatherSampler.TICKS_PER_SECOND)) return null;
            // Cyclones can qualify for a general warning far off track. Require a close pass here too.
            return Math.hypot(last.dx() + eta * last.vx(), last.dz() + eta * last.vz())
                    < StormWarningPolicy.CLOSEST_MAX ? last : null;
        }
    }

    record Scan(Threat nearest, boolean contact) {
        static final Scan EMPTY = new Scan(null, false);
    }

    static Scan scan(List<VortexView> vortices, double px, double pz, double wrap) {
        if (vortices.isEmpty()) return Scan.EMPTY;
        List<Threat> threats = new ArrayList<>();
        boolean contact = false;
        for (VortexView v : vortices) {
            // A wobbling touchdown can still overlap the player after its track turns away.
            // Use the entity effects footprint even on fade-out, without inventing an approach ETA.
            boolean down = (v.kind == StormWarningPolicy.KIND_TORNADO || v.kind == StormWarningPolicy.KIND_BAND_TORNADO)
                    && v.touchdown && v.presence > 0.05f && v.radius > 0;
            if (!down && !(v.presence >= 0.5f)) continue;
            double dx = VortexEntityEffects.delta(v.isCyclone() ? v.x : v.cx, px, wrap);
            double dz = VortexEntityEffects.delta(v.isCyclone() ? v.z : v.cz, pz, wrap);
            if (down && Math.hypot(dx, dz) <= TornadoLiftPolicy.CAPTURE_RADIUS_RC * v.radius) contact = true;
            if (v.presence >= 0.5f) threats.add(StormWarningPolicy.assess(v.kind, v.vmax, dx, dz, v.vx, v.vz));
        }
        Threat nearest = StormWarningPolicy.nearest(threats);
        return nearest == null && !contact ? Scan.EMPTY : new Scan(nearest, contact);
    }

    /** A close funnel can drift outside the approach window even before touchdown. Only change a due clear's wording. */
    static Component overlay(Decision d, List<VortexView> vortices, double px, double pz, double wrap) {
        if (d.action() == StormWarningPolicy.Action.CLEAR) {
            for (VortexView v : vortices) {
                if (v.kind != StormWarningPolicy.KIND_TORNADO && v.kind != StormWarningPolicy.KIND_BAND_TORNADO) continue;
                if (!(v.presence >= 0.5f && v.funnelAlpha > 0 && (v.touchdown || v.funnelReach > 0)
                        && v.radius > 0 && v.vmax > 0 && Float.isFinite(v.radius) && Float.isFinite(v.vmax)
                        && Float.isFinite(v.vx) && Float.isFinite(v.vz))) continue;
                double dx = VortexEntityEffects.delta(v.cx, px, wrap), dz = VortexEntityEffects.delta(v.cz, pz, wrap);
                if (Math.hypot(dx, dz) < StormWarningPolicy.CLOSEST_MAX) {
                    return Component.translatableWithFallback("message.realistic_worldgen.storm_warning.funnel_nearby",
                            "Tornado funnel nearby. Check local conditions.");
                }
            }
        }
        var m = d.message();
        return Component.translatableWithFallback(m.template().key, m.template().english, m.args().toArray());
    }

    /** The vanilla note-block chime to this player alone. */
    private static void chime(ServerLevel level, ServerPlayer p) {
        p.connection.send(new ClientboundSoundPacket(SoundEvents.NOTE_BLOCK_CHIME, SoundSource.MASTER, p.getX(), p.getY(), p.getZ(),
                1.0f, 1.0f, level.getRandom().nextLong()));
    }
}
