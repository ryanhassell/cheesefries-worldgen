package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.Volcanoes;
import org.realisticworldgen.fabric.VolcanoStatesPayload.Entry;
import org.realisticworldgen.fabric.VolcanoStatesPayload.States;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * VOLCANOES-V2 2.5, card VO-5b: tells each player which volcanoes are near and what state they are in. Once a second per planet
 * level the nearby list (within {@link VolcanoStatesPayload#RANGE} blocks, nearest {@link VolcanoStatesPayload#SEND_CAP}) is
 * built for every player and compared with what that player was last sent; it goes out whole on join, on a dimension change, and
 * on every difference (a state change, an operator's override, a volcano coming into range). Between changes nothing is sent.
 * One idle second costs a distance test per edifice per player and one clock lookup per edifice in range.
 */
public final class VolcanoStatesService {
    private VolcanoStatesService() {}

    /** Ticks between sweeps of a level. */
    public static final int PERIOD = 20;

    private record Sent(String dimension, List<Entry> entries) {}
    private static final Map<UUID, Sent> SENT = new HashMap<>();

    public static void register() {
        VolcanoStatesPayload.register();
        VolcanoWorlds.register();
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if(level.getGameTime() % PERIOD == 7 && !level.players().isEmpty()) sweep(level);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            synchronized(SENT) {SENT.remove(handler.getPlayer().getUUID());}
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            synchronized(SENT) {SENT.clear();}
        });
    }

    /** The entries a player standing at (x, z) is told about at {@code tick}. On a WRAPPED planet each summit is sent as its
     *  nearest repeat to the player, so the client's plain distance test is right across the seam. */
    static List<Entry> entriesFor(VolcanoWorlds.World world, double x, double z, long tick) {
        var out = new ArrayList<Entry>();
        for(var e : world.within(x, z, VolcanoStatesPayload.RANGE, VolcanoStatesPayload.SEND_CAP)) out.add(entry(world, e, x, z, tick));
        return out;
    }

    static Entry entry(VolcanoWorlds.World world, Volcanoes.Edifice e, double viewerX, double viewerZ, long tick) {
        var view = world.view(e, tick);
        var summit = world.summit(e);
        int sx = (int) Math.round(world.image(summit.x(), viewerX)), sz = (int) Math.round(world.image(summit.z(), viewerZ));
        return new Entry(e.id(), sx, summit.y(), sz, (int) Math.round(e.radius()), e.kind(), view.state(), view.style(), view.start());
    }

    /** Sends every player of the level the list that differs from the one they hold. */
    public static void sweep(ServerLevel level) {
        var world = VolcanoWorlds.of(level);
        if(world == null || world.edifices().isEmpty()) return;
        String dimension = level.dimension().identifier().toString();
        long tick = level.getGameTime();
        for(ServerPlayer player : level.players()) {
            if(!ServerPlayNetworking.canSend(player, States.TYPE)) continue;
            var entries = entriesFor(world, player.getX(), player.getZ(), tick);
            var now = new Sent(dimension, entries);
            synchronized(SENT) {
                var before = SENT.get(player.getUUID());
                if(now.equals(before)) continue;
                // A player with nothing near and nothing sent needs no packet; one who moved away from the last volcano is
                // told the list is empty so the client forgets it.
                if(entries.isEmpty() && (before == null || before.entries.isEmpty())) {SENT.put(player.getUUID(), now); continue;}
                SENT.put(player.getUUID(), now);
            }
            ServerPlayNetworking.send(player, new States(dimension, entries));
        }
    }
}
