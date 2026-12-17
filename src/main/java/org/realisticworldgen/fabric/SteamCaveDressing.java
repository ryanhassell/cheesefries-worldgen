package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SteamCaveEnvironment;
import org.realisticworldgen.planet.SteamCaves;

/** Thin native siliceous crust on hot, humid, dry walls of an accepted B5 conduit. */
public final class SteamCaveDressing {
    private SteamCaveDressing() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Kinds {boolean nativeRock(BlockState state);}
    public interface Skip {boolean at(int x,int y,int z);}

    public static int dress(SteamCaves caves,SteamCaveEnvironment env,int minX,int minZ,int minY,int maxY,
                            Skip later,Store store,Kinds kinds) {
        var bodies=caves.nearChunk(minX,minZ);if(bodies.isEmpty())return 0;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var body:bodies){lo=Math.min(lo,body.minY());hi=Math.max(hi,body.maxY());}lo=Math.max(lo,minY);hi=Math.min(hi,maxY);int laid=0;
        for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)for(int y=lo;y<=hi;y++)if(!later.at(x,y,z)&&eligible(caves,env,x,y,z)&&kinds.nativeRock(store.get(x,y,z))){
            var state=GeyserContent.SILICEOUS_SINTER.defaultBlockState();if(!state.equals(store.get(x,y,z))){store.set(x,y,z,state);laid++;}}
        return laid;
    }

    public static boolean eligible(SteamCaves caves,SteamCaveEnvironment env,int x,int y,int z) {
        return env.siliceousCrust(x, y, z);
    }
}
