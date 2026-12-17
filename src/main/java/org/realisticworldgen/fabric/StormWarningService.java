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
 * spinning up (the gate of {@link VortexEntityEffects#healthAllows}); the rules and the text are the pure
 * {@link StormWarningPolicy}. The line is a translatable component with the English text as its fallback, so a client that does
 * not have the mod's language file still reads it. The chime is the vanilla note-block chime sent to that player only, on the
 * first line of a warning. Installed from {@link VortexEntityEffects#register()}.
 */
public final class StormWarningService {
    /** Players are checked this often, ticks. */
    static final int CHECK_INTERVAL_TICKS = 20;

    private static final Map<ServerLevel, Map<UUID, PlayerState>> STATES = new WeakHashMap<>();

    private StormWarningService() {}

    static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.getGameTime() % CHECK_INTERVAL_TICKS != 0) return;
            WeatherTickGuard.run(level, "StormWarningService", level.getGameTime(), () -> tick(level));
        });
    }

    static void tick(ServerLevel level) {
        Map<UUID, PlayerState> states = STATES.computeIfAbsent(level, l -> new HashMap<>());
        if (level.players().isEmpty()) {
            states.clear();
            return;
        }
        boolean enabled = enabled(level);
        double wrap = enabled ? VortexEntityEffects.wrapSide(level) : 0;
        long now = level.getGameTime();
        states.keySet().removeIf(id -> level.getPlayerByUUID(id) == null);
        for (ServerPlayer p : level.players()) {
            PlayerState st = states.computeIfAbsent(p.getUUID(), id -> new PlayerState());
            boolean live = enabled && p.isAlive() && !p.isRemoved();
            Threat threat = live ? nearestThreat(level, p, wrap) : null;
            Decision d = StormWarningPolicy.decide(st, live, threat, now);
            if (d.action() == StormWarningPolicy.Action.NONE) continue;
            var m = d.message();
            p.sendOverlayMessage(Component.translatableWithFallback(m.template().key, m.template().english, m.args().toArray()));
            if (d.chime()) chime(level, p);
        }
    }

    /** The rule is on, the level serves an atmosphere and it is running (never while it catches up, pauses or failed). */
    private static boolean enabled(ServerLevel level) {
        if (!StormGameRules.stormWarnings(level.getServer()) || !AtmosphereGate.served(level)) return false;
        var snapshot = AtmosphereService.snapshot(level);
        return snapshot != null && VortexEntityEffects.healthAllows(snapshot.health());
    }

    private static Threat nearestThreat(ServerLevel level, ServerPlayer p, double wrap) {
        List<Threat> threats = new ArrayList<>();
        for (VortexView v : AtmosphereService.vortices(level, p.getX(), p.getZ())) {
            if (!(v.presence >= 0.5f)) continue;
            double x = v.isCyclone() ? v.x : v.cx, z = v.isCyclone() ? v.z : v.cz;
            threats.add(StormWarningPolicy.assess(v.kind, v.vmax, VortexEntityEffects.delta(x, p.getX(), wrap),
                    VortexEntityEffects.delta(z, p.getZ(), wrap), v.vx, v.vz));
        }
        return StormWarningPolicy.nearest(threats);
    }

    /** The vanilla note-block chime to this player alone. */
    private static void chime(ServerLevel level, ServerPlayer p) {
        p.connection.send(new ClientboundSoundPacket(SoundEvents.NOTE_BLOCK_CHIME, SoundSource.MASTER, p.getX(), p.getY(), p.getZ(),
                1.0f, 1.0f, level.getRandom().nextLong()));
    }
}
