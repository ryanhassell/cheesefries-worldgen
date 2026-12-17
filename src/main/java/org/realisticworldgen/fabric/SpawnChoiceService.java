package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetProgress;
import java.util.Set;

public final class SpawnChoiceService {
    private SpawnChoiceService() {}
    private static volatile ServerLevel level;
    private static volatile PlanetModel model;
    private static volatile ServerLevelData data;
    private static volatile PlanetProgress progress;

    /** The server has set an automatic spawn and will let the player move it. Called from the spawn search. */
    public static void offer(ServerLevel level,PlanetModel model,ServerLevelData data,PlanetProgress progress) {
        SpawnChoiceService.level=level;SpawnChoiceService.model=model;
        SpawnChoiceService.data=data;SpawnChoiceService.progress=progress;
    }
    /** Whether a choice is still open in this JVM. */
    public static boolean pending() {return level!=null&&progress!=null&&progress.choosingSpawn();}
    public static PlanetProgress progress() {return progress;}
    /** The player keeps the spawn the game found. */
    public static void keep() {finish();}
    /** The player chose a region. The search and the move happen on the server thread; the reply says what happened, in
     *  words, on whichever thread it lands. Returns at once: nothing waits. */
    public static void choose(int centerX,int centerZ,java.util.function.Consumer<String> reply) {
        var world=level;var planet=model;var record=progress;var levelData=data;
        if(world==null||planet==null||record==null) {reply.accept("The spawn can no longer be moved.");return;}
        record.spawnChoiceMessage("Finding a safe spawn in the chosen region...");
        world.getServer().execute(()->{
            try {
                // An offered site is looked for as the ground it was chosen for; a point of the player's own, or a site whose
                // ground the block search cannot stand on, falls back to the broad region round it.
                var site=org.realisticworldgen.planet.SpawnSites.of(planet).at(centerX,centerZ);
                var found=site==null?java.util.Optional.<BlockPos>empty():PlanetSpawn.findAtSite(world,planet,site);
                if(found.isEmpty()) found=PlanetSpawn.findInRegion(world,planet,centerX,centerZ,record.spawnChoiceRadius());
                if(found.isEmpty()) {
                    record.spawnChoiceMessage("Nowhere there is dry, lava-free ground the game can stand you on. "
                            +"Choose another region, or keep the spawn you have.");
                    reply.accept(record.spawnChoiceMessage());
                    return;
                }
                var spawn=found.get();
                if(levelData!=null) levelData.setSpawn(LevelData.RespawnData.of(world.dimension(),spawn,0,0));
                for(ServerPlayer player:world.players()) move(player,world,spawn);
                RealisticWorldgen.LOGGER.info("Moved the planet spawn to {} at the player's choosing",spawn);
                finish();
                reply.accept(null);
            } catch(RuntimeException e) {
                RealisticWorldgen.LOGGER.error("Could not move the planet spawn",e);
                record.spawnChoiceMessage("Something went wrong moving the spawn; the one the game found is kept.");
                reply.accept(record.spawnChoiceMessage());
            }
        });
    }
    private static void move(ServerPlayer player,ServerLevel world,BlockPos spawn) {
        player.teleport(new TeleportTransition(world,new Vec3(spawn.getX()+.5,spawn.getY(),spawn.getZ()+.5),
                Vec3.ZERO,player.getYRot(),player.getXRot(),Set.of(),TeleportTransition.DO_NOTHING));
        // The personal respawn point is left alone: the player has set no bed, so they respawn at the world spawn, which
        // is the one that was just moved.
    }
    private static void finish() {
        var record=progress;
        if(record!=null) record.finishSpawnChoice();
        level=null;model=null;data=null;progress=null;
    }
    /** The server stopped, or the player left: nothing is left holding a level. */
    public static void clear() {finish();}
}
