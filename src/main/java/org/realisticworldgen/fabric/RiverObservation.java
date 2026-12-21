package org.realisticworldgen.fabric;

import java.util.List;
import java.util.UUID;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** RL-40. Sample viewers when the visible action happens. Only retain their IDs during a short dive. */
public final class RiverObservation {
    private RiverObservation() {}
    public static final double RANGE=24;
    private static final String KEY="witnessed";

    public static Identifier id(String event) {
        return Identifier.fromNamespaceAndPath("realistic_worldgen","river_life/"+event);
    }

    static boolean inView(Vec3 look,Vec3 to) {
        double d=to.lengthSqr();
        // Twenty-five degrees from the player's aim.
        return d>0&&d<=RANGE*RANGE&&look.dot(to)>=.906307787*Math.sqrt(d);
    }

    public static boolean sees(ServerPlayer player,Entity animal) {
        if(!player.isAlive()||player.isSpectator()||player.getCamera()!=player
                ||!animal.isAlive()||animal.isInvisibleTo(player)||player.level()!=animal.level()) return false;
        var delta=animal.getEyePosition().subtract(player.getEyePosition());
        if(!inView(player.getViewVector(1),delta)) return false;
        var a=BlockPos.containing(player.getEyePosition());
        var b=BlockPos.containing(animal.getEyePosition());
        return player.level().hasChunksAt(BlockPos.min(a,b),BlockPos.max(a,b))&&player.hasLineOfSight(animal);
    }

    public static List<UUID> witnesses(ServerLevel level,Entity animal) {
        return level.getEntitiesOfClass(ServerPlayer.class,animal.getBoundingBox().inflate(RANGE),
                player->sees(player,animal)).stream().map(Entity::getUUID).toList();
    }

    public static void finish(ServerLevel level,Entity animal,Identifier event,List<UUID> viewers) {
        for(var id:viewers) {
            var player=level.getServer().getPlayerList().getPlayer(id);
            if(player!=null&&player.level()==level&&player.distanceToSqr(animal)<=RANGE*RANGE) award(player,event);
        }
    }

    /** Vanilla owns completion, revocation and persistence. Do not credit a replacement data pack's criterion. */
    public static boolean award(ServerPlayer player,Identifier event) {
        if(!player.isAlive()||player.isSpectator()) return false;
        var entry=player.level().getServer().getAdvancements().get(event);
        if(entry==null) return false;
        var criterion=entry.value().criteria().get(KEY);
        if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return false;
        var progress=player.getAdvancements();
        var state=progress.getOrStartProgress(entry).getCriterion(KEY);
        return state!=null&&!state.isDone()&&progress.award(entry,KEY);
    }
}
