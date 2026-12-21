package org.realisticworldgen.client;

import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.realisticworldgen.fabric.ProspectingLog;

/** Historical finds of this connection's player. No ore scanning on the client. */
public final class ProspectingSites {
    private ProspectingSites() {}
    public record Site(String ore,String dimension,int x,int z) {}
    private static List<Site> current=List.of();
    public static List<Site> entries() {return current;}

    public static void install() {
        ClientPlayNetworking.registerGlobalReceiver(ProspectingLog.TYPE,(packet,context)->
                current=packet.sites().stream().map(s->new Site(s.ore(),s.dimension(),s.x(),s.z())).toList());
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->current=List.of());
    }
}
