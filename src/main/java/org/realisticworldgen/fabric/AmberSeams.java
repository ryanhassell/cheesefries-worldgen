package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Noise;

/** Collect only the model's gaps. Even a later overlapping body or vein trace takes priority over amber. */
final class AmberSeams {
    static final ResourceKey<LootTable> TABLE=ResourceKey.create(Registries.LOOT_TABLE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"archaeology/amber"));
    private record Gap(int x,int y,int z,int claim,BlockState rock,long seed) {}
    private final ArrayList<Gap> gaps=new ArrayList<>();

    static boolean eligible(Deposits.Part part,Deposits.Ore ore) {
        return part==Deposits.Part.AMBER&&(ore==Deposits.Ore.COAL||ore==Deposits.Ore.LIGNITE);
    }

    void remember(Deposit d,int x,int y,int z,int claim,BlockState rock) {
        if(rock.is(Blocks.CINNABAR)||rock.hasBlockEntity()||!rock.getFluidState().isEmpty()) return;
        // Same find on the wrapped image of this body. Zero would ask vanilla for an unseeded roll.
        int dx=x-(int)Math.floor(d.x),dz=z-(int)Math.floor(d.z);
        long seed=Noise.mix(d.seed^0xA3B227L^BlockPos.asLong(dx,y,dz));
        gaps.add(new Gap(x,y,z,claim,rock,seed==0?1:seed));
    }

    void finish(DepositBlocks.Store store,BitSet claimed,BlockState seam,Predicate<BlockState> solidRock) {
        // Bottom first so a second fragile find cannot rest on the first.
        gaps.sort(Comparator.comparingInt(Gap::y));
        for(var gap:gaps) {
            if(claimed!=null&&claimed.get(gap.claim)) continue;
            int x=gap.x,y=gap.y,z=gap.z;
            if(store.get(x,y,z)!=gap.rock) continue;
            var below=store.get(x,y-1,z);
            if(below.hasBlockEntity()||!below.getFluidState().isEmpty()||!below.isSolidRender()||!solidRock.test(below)) continue;
            store.set(x,y,z,seam);
            store.brushable(x,y,z,gap.seed,TABLE);
        }
    }
}
