package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import org.realisticworldgen.fabric.ProspectingLog;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.realisticworldgen.planet.Deposits.Ore;

/** Historical finds of this connection's player. No ore scanning on the client. */
public final class ProspectingSites {
    /** Empty ore means an untested find in this display only. Never stored or sent. */
    public record Site(String ore,String dimension,int x,int z) {}
    private static final Set<String> VANILLA=Arrays.stream(Ore.original()).map(Ore::id).collect(Collectors.toUnmodifiableSet());
    private static ProspectingSites current;

    private final List<ProspectingLog.Site> history;
    private Set<String> shownFor;
    private List<Site> pins;

    ProspectingSites(ProspectingLog log) {history=log.sites();}

    // Site packets and the owner's discoveries can arrive in either order. Reproject on
    // a change to either, without retaining a player or rebuilding 256 pins each frame.
    List<Site> visible(Set<String> known) {
        if(!known.equals(shownFor)) {
            shownFor=Set.copyOf(known);
            pins=history.stream().map(s->new Site(
                    VANILLA.contains(s.ore())||shownFor.contains(s.ore())?s.ore():"",
                    s.dimension(),s.x(),s.z())).toList();
        }
        return pins;
    }

    public static List<Site> entries() {
        if(current==null||current.history.isEmpty()) return List.of();
        return current.visible(SampleKnowledge.known(Minecraft.getInstance().player));
    }

    public static void install() {
        ClientPlayNetworking.registerGlobalReceiver(ProspectingLog.TYPE,(packet,context)->current=new ProspectingSites(packet));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->current=null);
    }
}
