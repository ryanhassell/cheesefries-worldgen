package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Noise;

/** M2-16. At most one sealed cavity per chunk, in gangue actually written by a tin vein. */
record GreisenPocket(Deposit vein,int x,int y,int z,long rank) {
    static final ResourceKey<LootTable> TABLE=ResourceKey.create(Registries.LOOT_TABLE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"archaeology/rock_pocket"));

    // Rank only successful writes. Use body-relative coordinates so wrapped copies agree.
    // One draw in 2048 before the contact check. No reroll if the best candidate is barren.
    static GreisenPocket consider(GreisenPocket best,Deposit body,int x,int y,int z) {
        int dx=x-(int)Math.floor(body.x),dz=z-(int)Math.floor(body.z);
        long key=Noise.mix(body.seed^0x4752454953454EL^BlockPos.asLong(dx,y,dz));
        if((key>>>53)!=0||best!=null&&key>=best.rank) return best;
        return new GreisenPocket(body,x,y,z,key);
    }

    void finish(DepositBlocks.Store store,Block host,Block ore,BlockState pocket) {
        if(ore==null||!store.get(x,y,z).is(host)) return;
        // Mining an intact ore face can actually expose the cavity. No reads across chunk edges.
        for(var face:Direction.values()) {
            int u=x+face.getStepX(),v=y+face.getStepY(),w=z+face.getStepZ();
            if((u>>4)!=(x>>4)||(w>>4)!=(z>>4)) continue;
            if(vein.part(u,v,w)!=Deposits.Part.ORE||!store.get(u,v,w).is(ore)) continue;
            long seed=Noise.mix(rank^0x524F434B504F434BL);
            store.set(x,y,z,pocket);
            store.brushable(x,y,z,seed==0?1:seed,TABLE);
            return;
        }
    }
}
