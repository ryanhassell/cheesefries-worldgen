package org.realisticworldgen.client;
import net.minecraft.client.multiplayer.ClientLevel;import org.realisticworldgen.fabric.AeolianDustPackets;
/** Short-lived client view of server-owned, positively transported airborne sediment. */
final class AeolianDustView{private static AeolianDustPackets.State state;private static ClientLevel level;private AeolianDustView(){}static void receive(AeolianDustPackets.State next,ClientLevel source){if(next.fresh(source.dimension().identifier().toString(),source.getGameTime())){state=next;level=source;}}static boolean active(Air.State air){return state!=null&&level==air.level&&state.fresh(air.level.dimension().identifier().toString(),air.time);}static double windX(){return state==null?0:state.windX();}static double windZ(){return state==null?0:state.windZ();}static void forget(){state=null;level=null;}
    static void retainLevel(Object next) {
        if(level!=next)forget();
    }
    /** Same airborne-mass curve as the server's event cue. Raw transport has no event strength. */
    static double strength(ClientLevel world,long tick) {
        return state!=null&&level==world&&state.fresh(world.dimension().identifier().toString(),tick)
                ?massStrength(state.airborneKg()):0;
    }
    static double massStrength(double kg) {
        return kg>0?Math.clamp(Math.sqrt(kg/100),.15,1):0;
    }
}
