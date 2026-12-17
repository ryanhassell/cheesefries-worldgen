package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import org.realisticworldgen.fabric.RiverLifeContent;

import java.util.HashMap;
import java.util.function.BooleanSupplier;

/**
 * Vanilla's own falling leaves over a river, in every season (RIVER-LIFE design 3.8, RL-18). The mixin
 * {@code FallingLeavesRiverMixin} wraps the call to {@code FallingParticlesLeavesBlock.spawnFallingLeavesParticle} and asks
 * {@link #spawn} first: a leaf block whose crown is near water (the {@link AutumnLeaves#nearWater} ray test, remembered per
 * block position for {@link NearCache#TTL} ticks) drops a {@code river_leaf} with vanilla's own tint and sprite instead;
 * every other leaf, a block with no river sprite (cherry, pale oak) and any leaf over the soft cap keep vanilla's particle.
 */
public final class FallingLeavesRiver {
    private FallingLeavesRiver() {}

    /** Per-position memory of the near-water answer. Client thread only; cleared on a level change and when it grows past {@link #MAX}. */
    static final class NearCache {
        static final int TTL=200,MAX=4096;
        private final HashMap<Long,Long> expiry=new HashMap<>();
        private final HashMap<Long,Boolean> answer=new HashMap<>();
        int size() {return answer.size();}
        void clear() {expiry.clear();answer.clear();}
        boolean near(long key,long tick,BooleanSupplier compute) {
            Long until=expiry.get(key);
            if(until!=null&&tick<until)return answer.get(key);
            if(answer.size()>=MAX)clear();
            boolean value=compute.getAsBoolean();
            expiry.put(key,tick+TTL);answer.put(key,value);
            return value;
        }
    }

    private static final NearCache CACHE=new NearCache();
    private static Object cacheLevel;

    /**
     * True when this call spawned a river leaf (the caller then skips vanilla's particle). False when vanilla's
     * particle must be spawned: no climate state yet, a block with no river sprite, a crown away from water, the
     * "River leaves" switch off, or the soft cap full.
     */
    public static boolean spawn(Level level,BlockPos pos,RandomSource random) {
        if(!(level instanceof ClientLevel client))return false;
        var s=Air.current();
        if(s==null||s.level!=client)return false;
        var state=client.getBlockState(pos);
        ParticleOptions vanilla=AutumnLeaves.vanillaLeafOption(state,client.getClientLeafTintColor(pos));
        if(vanilla==null)return false;
        if(cacheLevel!=client){cacheLevel=client;CACHE.clear();}
        boolean room=ParticleSettings.enabled(RiverLifeContent.RIVER_LEAF)&&RiverLeafParticle.canSpawn(client,s.particles);
        if(!room)return false;
        boolean near=CACHE.near(pos.asLong(),client.getGameTime(),
                ()->AutumnLeaves.nearWater(pos.getX(),pos.getY(),pos.getZ(),s.windX,s.windZ,
                        (px,pz,lo,hi)->AutumnLeaves.waterSurfaceIn(client,px,pz,lo,hi)));
        var routed=AutumnLeaves.routed(vanilla,near,true);
        if(routed==vanilla)return false;
        // The same spot vanilla's ParticleUtils.spawnParticleBelow picks: under the block, anywhere across its face.
        double x=pos.getX()+random.nextDouble(),y=pos.getY()-.05,z=pos.getZ()+random.nextDouble();
        double gale=WindGroundDebris.windStrength(s.wind);
        return Minecraft.getInstance().particleEngine.createParticle(routed,x,y,z,s.windX,gale,s.windZ)!=null;
    }
}
