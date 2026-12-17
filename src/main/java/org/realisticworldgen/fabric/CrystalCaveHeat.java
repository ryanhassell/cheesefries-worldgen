package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;

/** R209. The air of a crystal cave. Naica's Cave of the Crystals is at 58 C and nearly saturated: sweat cannot evaporate, so
 *  the body cannot cool, and a visitor without a cooling suit has minutes. The hazard is that and nothing louder: a player
 *  in the Crystal Caves biome burns food as if working hard, about one point of hunger every five seconds once saturation
 *  is gone, so a long stay needs food and an empty bar starves as it would anywhere. Creative and spectator players are
 *  spared. Once a second per player, one biome lookup each: nothing else is read, and nothing outside the biome is touched. */
public final class CrystalCaveHeat {
    private CrystalCaveHeat() {}
    /** Food exhaustion a second in the heat. Vanilla counts 4 exhaustion a point of food or saturation, and 0.1 a metre of
     *  sprinting, so this is sprinting eight metres a second: a full bar and saturation last about three and a half minutes. */
    public static final float EXHAUSTION_PER_SECOND=.8F;
    /** The exhaustion a second a player takes: the heat's in the biome, nothing outside it or for creative and spectators. */
    public static float exhaustion(boolean inCrystalCave,boolean creativeOrSpectator) {
        return inCrystalCave&&!creativeOrSpectator?EXHAUSTION_PER_SECOND:0;
    }
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getTickCount()%20!=0) return;
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(player.isCreative()||player.isSpectator()||!player.isAlive()) continue;
                boolean inside=player.level().getBiome(player.blockPosition()).is(WorldgenContent.CRYSTAL_CAVES_BIOME);
                float amount=exhaustion(inside,false);
                if(amount>0) player.causeFoodExhaustion(amount);
            }
        });
    }
}
