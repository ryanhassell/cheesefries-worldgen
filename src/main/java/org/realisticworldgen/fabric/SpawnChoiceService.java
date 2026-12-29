package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetProgress;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public final class SpawnChoiceService {
    private SpawnChoiceService() {}
    private static final String INTERRUPTED="The spawn search was interrupted. Choose again, or keep the spawn you have.";
    private record Offer(ServerLevel level,PlanetModel model,ServerLevelData data,PlanetProgress progress,Request request) {}
    private static volatile Offer offered;

    // One search per offer at a time. Never hold a lock across terrain reads, teleports or replies.
    static final class Request {
        private enum State { READY, SEARCHING, MOVING, CLOSED }
        private volatile State state=State.READY;
        synchronized boolean begin() {
            if(state!=State.READY) return false;
            state=State.SEARCHING;
            return true;
        }
        boolean searching() {return state==State.SEARCHING;}
        synchronized boolean commit() {
            if(state!=State.SEARCHING) return false;
            state=State.MOVING;
            return true;
        }
        synchronized boolean keep() {
            if(state==State.MOVING) return false;
            state=State.CLOSED;
            return true;
        }
        synchronized void close() {state=State.CLOSED;}
        synchronized boolean retireSearch() {return state==State.SEARCHING&&keep();}
        synchronized boolean retry() {
            if(state!=State.SEARCHING&&state!=State.MOVING) return false;
            state=State.READY;
            return true;
        }
    }

    /** The server has set an automatic spawn and will let the player move it. Called from the spawn search. */
    public static synchronized void offer(ServerLevel level,PlanetModel model,ServerLevelData data,PlanetProgress progress) {
        if(offered!=null) finish(offered);
        offered=new Offer(level,model,data,progress,new Request());
    }
    /** Whether a choice is still open in this JVM. */
    public static boolean pending() {var p=progress();return p!=null&&p.choosingSpawn();}
    public static PlanetProgress progress() {var o=offered;return o==null?null:o.progress();}
    /** Keep can cancel a queued or running search until the server commits the move. */
    public static void keep() {keep(progress());}
    public static synchronized void keep(PlanetProgress expected) {
        if(offered!=null&&offered.progress()==expected&&offered.request().keep()) finish(offered);
    }
    public static void choose(int centerX,int centerZ,Consumer<String> reply) {
        choose(progress(),centerX,centerZ,reply);
    }
    /** The server owns terrain and players. Only the first confirmation reserves this offer. */
    public static void choose(PlanetProgress expected,int centerX,int centerZ,Consumer<String> reply) {
        var offer=offered;
        if(offer==null||offer.progress()!=expected||expected==null||!expected.choosingSpawn()) {
            reply.accept("The spawn can no longer be moved.");
            return;
        }
        synchronized(SpawnChoiceService.class) {
            if(offered!=offer||!offer.request().begin()) return;
            expected.spawnChoiceMessage("Finding a safe spawn in the chosen region...");
        }
        Runnable search=()->{
            if(!offer.request().searching()) return;
            String refusal;
            try {
                refusal=relocate(offer,centerX,centerZ);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Could not move the planet spawn",e);
                refusal="Something went wrong moving the spawn; the one the game found is kept.";
            }
            if(refusal==null) reply.accept(null);
            else refuse(offer,refusal,reply);
        };
        try {
            offer.level().getServer().execute(search);
        } catch(RejectedExecutionException e) {
            refuse(offer,INTERRUPTED,reply);
        }
    }
    private static void refuse(Offer offer,String reason,Consumer<String> reply) {
        synchronized(SpawnChoiceService.class) {
            // Both the on-screen message and the callback can prompt an immediate retry.
            if(offered!=offer||!offer.request().retry()) return;
            offer.progress().spawnChoiceMessage(reason);
        }
        reply.accept(reason);
    }

    // Integrated server only. The world player must still be the host that started the lookup.
    private static ServerPlayer owner(ServerLevel world) {
        var server=world.getServer();
        var host=server.getSingleplayerProfile();
        if(host==null||!server.isRunning()) return null;
        var player=server.getPlayerList().getPlayer(host.id());
        if(player==null||player.level()!=world||!player.isAlive()||player.isRemoved()||player.hasDisconnected()) return null;
        // The connection can already be closed or rebound while the old player is still listed.
        var connection=player.connection;
        return connection!=null&&connection.getPlayer()==player&&connection.isAcceptingMessages()?player:null;
    }

    private static String relocate(Offer offer,int centerX,int centerZ) {
        var world=offer.level();var planet=offer.model();var request=offer.request();
        var playerAtStart=owner(world);
        if(playerAtStart==null||!request.searching()) return INTERRUPTED;
        // A respawn may replace the server player with another instance with the same UUID.
        var site=org.realisticworldgen.planet.SpawnSites.of(planet).at(centerX,centerZ);
        if(!request.searching()) return INTERRUPTED;
        var found=site==null?java.util.Optional.<BlockPos>empty():PlanetSpawn.findAtSite(world,planet,site);
        if(found.isEmpty()) {
            if(!request.searching()||owner(world)!=playerAtStart) return INTERRUPTED;
            found=PlanetSpawn.findInRegion(world,planet,centerX,centerZ,offer.progress().spawnChoiceRadius());
        }
        if(found.isEmpty()) return "Nowhere there is dry, lava-free ground the game can stand you on. "
                +"Choose another region, or keep the spawn you have.";
        if(!request.searching()||owner(world)!=playerAtStart||!request.commit()) return INTERRUPTED;
        var spawn=found.get();
        if(offer.data()!=null) offer.data().setSpawn(LevelData.RespawnData.of(world.dimension(),spawn,0,0));
        for(ServerPlayer player:world.players()) move(player,world,spawn);
        RealisticWorldgen.LOGGER.info("Moved the planet spawn to {} at the player's choosing",spawn);
        finish(offer);
        return null;
    }
    private static void move(ServerPlayer player,ServerLevel world,BlockPos spawn) {
        player.teleport(new TeleportTransition(world,new Vec3(spawn.getX()+.5,spawn.getY(),spawn.getZ()+.5),
                Vec3.ZERO,player.getYRot(),player.getXRot(),Set.of(),TeleportTransition.DO_NOTHING));
        // The personal respawn point is left alone: the player has set no bed, so they respawn at the world spawn, which
        // is the one that was just moved.
    }

    // A queued search can outlive the host, even before its first lookup. A guest leaving is unrelated.
    static synchronized void ownerChanged(ServerPlayer previous,boolean respawn) {
        var o=offered;
        if(o==null||o.level().getServer()!=previous.level().getServer()) return;
        var host=o.level().getServer().getSingleplayerProfile();
        if(host==null||!host.id().equals(previous.getUUID())) return;
        if(!respawn) finish(o);
        else if(o.request().retireSearch()) {
            o.progress().spawnChoiceMessage(INTERRUPTED);
            offered=new Offer(o.level(),o.model(),o.data(),o.progress(),new Request());
        }
    }
    private static synchronized void finish(Offer offer) {
        if(offer==null||offered!=offer) return;
        offer.request().close();
        offer.progress().finishSpawnChoice();
        offered=null;
    }
    /** The server stopped, or the player left: nothing is left holding a level. */
    public static void clear() {finish(offered);}
    static synchronized boolean clear(MinecraftServer server) {
        if(offered!=null&&offered.level().getServer()!=server) return false;
        finish(offered);
        return true;
    }
}
