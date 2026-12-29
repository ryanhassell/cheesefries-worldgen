package org.realisticworldgen.client;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.client.Minecraft;
import org.realisticworldgen.fabric.AtlasProspects.History;
import org.realisticworldgen.fabric.AtlasProspects.Mark;
import org.realisticworldgen.fabric.ProspectingLog;
import org.realisticworldgen.fabric.SampleKnowledge;
import org.realisticworldgen.planet.Deposits.Ore;

/** Historical finds of this connection's player. No ore scanning on the client. */
public final class ProspectingSites {
    /** Empty ore means an untested find in this display only. Never stored or sent. */
    public record Site(String ore,String dimension,int x,int z) {}
    private static final Set<String> VANILLA=Arrays.stream(Ore.original()).map(Ore::id).collect(Collectors.toUnmodifiableSet());
    static final Session<PacketSender> SESSION=new Session<>();

    // PlanetClient validates the play listener. Fabric supplies its same sender at
    // JOIN and on each payload, even across level changes and player replacement.
    static final class Session<S> {
        private WeakReference<S> source=new WeakReference<>(null);
        private ProspectingSites current;

        void join(S sender) {
            if(source.refersTo(sender)) return;
            source=new WeakReference<>(sender);
            current=null;
        }

        void receive(S sender,ProspectingLog packet) {
            if(sender!=null&&source.refersTo(sender)) current=new ProspectingSites(packet);
        }

        void clear() {
            source.clear();
            current=null;
        }

        ProspectingSites current() {return current;}
    }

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
        var current=SESSION.current();
        if(current==null||current.history.isEmpty()) return List.of();
        return current.visible(SampleKnowledge.known(Minecraft.getInstance().player));
    }

    static History chartHistory(Mark chart) {
        var client=Minecraft.getInstance();
        if(client==null||!client.isSameThread()||client.player==null||client.player.isRemoved()
                ||client.getConnection()==null)return History.NONE;
        return chartHistory(chart,entries());
    }

    // Use only the pins this reader can see. Raw history would link a named offer to a question mark.
    static History chartHistory(Mark chart,List<Site> visible) {
        History match=History.NONE;
        for(var site:visible) {
            if(site.ore().isEmpty()||!site.ore().equals(chart.ore())||!site.dimension().equals("minecraft:overworld"))continue;
            if(site.x()==chart.x()&&site.z()==chart.z())return History.EXACT;
            if(ProspectingLog.withinRadius(site.x(),site.z(),chart.x(),chart.z()))match=History.NEARBY;
        }
        return match;
    }

    public static void install() {
        ClientPlayNetworking.registerGlobalReceiver(ProspectingLog.TYPE,(packet,context)->
                SESSION.receive(context.responseSender(),packet));
    }
}
