package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;

/** Open only the last block of a vein where erosion has left a bare rock ledge.
 *  The lower block must have won the ordinary host and overlap checks. The cap
 *  must itself belong to this body. Nothing extends into air or neighbouring chunks. */
final class CliffLodes {
    private record Tip(Deposit body,Part cap,BlockState below) {}
    private Tip[] tips;

    static boolean lode(Type type) {
        return type==Type.GOLD_LODE||type==Type.EPITHERMAL_GOLD||type==Type.GREISEN_TIN;
    }

    static Part continuation(Deposit body,int x,int y,int z,Part lower) {
        // Show only the granite sheet on bare ledges. Both cells must be gangue.
        // The existing wall ore and its chances stay entirely in the normal deposit pass.
        if(body.type==Type.PEGMATITE_EMERALD)
            return lower==Part.GANGUE&&body.part(x,y+1,z)==Part.GANGUE?Part.GANGUE:Part.NONE;
        // A pipe exposes only its barren cap. Never extend its ore, halo or interior.
        if(body.type==Type.KIMBERLITE_PIPE)
            return lower==Part.CAP&&body.part(x,y+1,z)==Part.CAP?Part.CAP:Part.NONE;
        if(!lode(body.type)||(lower!=Part.ORE&&lower!=Part.SECOND&&lower!=Part.GANGUE)) return Part.NONE;
        Part cap=body.part(x,y+1,z);
        if(cap==Part.ORE||cap==Part.SECOND) return cap;
        return cap==Part.GANGUE&&lower!=Part.GANGUE?cap:Part.NONE;
    }

    /** Called only for an actual write immediately below the original top.
     *  A clay or rock-filled gap, an earlier claim or a cave leaves no candidate. */
    void remember(int i,Deposit body,int x,int y,int z,Part lower,BlockState laid) {
        var cap=continuation(body,x,y,z,lower);
        if(cap==Part.NONE) return;
        if(body.type==Type.PEGMATITE_EMERALD&&!laid.is(Blocks.GRANITE)) return;
        if(lower!=Part.GANGUE&&lower!=Part.CAP) {
            var metal=lower==Part.SECOND?body.type.second:body.type.ore;
            if(metal==null||HostOreContent.oreOf(laid.getBlock())!=metal) return;
        }
        if(tips==null) tips=new Tip[256];
        tips[i]=new Tip(body,cap,laid);
    }

    /** A two-block open face distinguishes a cliff from a one-block path or a
     *  roofed cavity. At boundaries consider only faces inside this chunk. */
    static boolean ledge(int i,int x,int y,int z,DepositBlocks.Top top,DepositBlocks.Store store) {
        return (i&15)>0&&open(x-1,y,z,top,store)
                ||(i&15)<15&&open(x+1,y,z,top,store)
                ||i>=16&&open(x,y,z-1,top,store)
                ||i<240&&open(x,y,z+1,top,store);
    }

    private static boolean open(int x,int y,int z,DepositBlocks.Top top,DepositBlocks.Store store) {
        return top.at(x,z)<=y-2&&store.get(x,y,z).isAir()&&store.get(x,y-1,z).isAir();
    }

    /** Stains, float, plants and overlying water have priority. Keep the existing
     *  ore mapping, including the secondary silver band of epithermal veins. */
    void finish(int minX,int minZ,int[] tops,DepositBlocks.Top top,DepositBlocks.Store store) {
        if(tips==null) return;
        for(int i=0;i<tips.length;i++) {
            var tip=tips[i];
            if(tip==null) continue;
            int x=minX+(i&15),z=minZ+(i>>4),y=tops[i];
            var rock=store.get(x,y,z);
            if(!DepositBlocks.host(rock)||rock.is(Blocks.CINNABAR)||!rock.getFluidState().isEmpty()
                    ||!store.get(x,y+1,z).isAir()||store.get(x,y-1,z)!=tip.below()
                    ||!ledge(i,x,y,z,top,store)) continue;
            var block=DepositBlocks.block(tip.body(),tip.cap(),rock,x,y,z);
            if(block==rock) continue;
            if(tip.cap()!=Part.GANGUE&&tip.cap()!=Part.CAP) {
                var ore=tip.cap()==Part.SECOND?tip.body().type.second:tip.body().type.ore;
                if(ore==null||HostOreContent.oreOf(block.getBlock())!=ore) continue;
            }
            store.set(x,y,z,block);
        }
    }
}
