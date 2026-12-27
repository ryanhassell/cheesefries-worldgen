package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** CP-2, the exposed end of a pod in an ophiolite. The ore replaces only a
 * continuous lens of actual peridotite. Never use a basalt nodule, a transported
 * boulder or the halo of a diamond pipe as evidence of chromium. */
final class ChromitePod {
    private ChromitePod() {}

    static boolean sample(long seed,int x,int z) {
        return Noise.unit(seed^0x43524F4D495445L^x*0x9e3779b97f4a7c15L^z*0x85157af5d66d8415L)<1.0/16;
    }

    static void lay(PlanetModel model,int x0,int z0,DepositBlocks.Top top,DepositBlocks.Store store,List<Deposit> nearby) {
        if(!sample(model.seed,x0,z0)) return;
        var geology=model.geology;
        if(geology.at(x0+8.5,z0+8.5)!=Geology.Province.ULTRAMAFIC) return;
        // The pipe halo can also be made of peridotite. Leave its whole chunk alone.
        for(var d:nearby) if(d.type==Deposits.Type.KIMBERLITE_PIPE) return;
        place(x0,z0,model.config.seaLevel(),top,store,OphioliteContent.PERIDOTITE,Chromite.ORE,
                (x,z)->geology.at(x+.5,z+.5)==Geology.Province.ULTRAMAFIC);
    }

    @FunctionalInterface interface Mantle {boolean contains(int x,int z);}

    // All reads stay in the current chunk. A dry standing face is the lead.
    // A cliff can cut across the tip. The far end must still have four blocks of cover.
    // The narrow tip widens two blocks into the rock, then tapers again.
    static boolean place(int x0,int z0,int sea,DepositBlocks.Top top,DepositBlocks.Store store,
                         Block host,Block ore,Mantle mantle) {
        for(int x=x0+1;x<x0+15;x++) for(int z=z0+1;z<z0+15;z++) {
            int roof=top.at(x,z);
            if(roof<=sea+4||!store.openForRib(x,roof,z)) continue;
            for(int y=roof-1;y>=Math.max(sea+1,roof-24);y--) {
                if(!store.get(x,y,z).is(host)) continue;
                for(var d:Direction.Plane.HORIZONTAL) {
                    int dx=d.getStepX(),dz=d.getStepZ();
                    int a=x-dx,b=z-dz;
                    if(top.at(a,b)<y-1||!store.get(a,y,b).isAir()||!store.get(a,y+1,b).isAir()
                            ||!store.get(a,y-1,b).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)) continue;
                    int endX=x+5*dx,endZ=z+5*dz;
                    if((endX&~15)!=x0||(endZ&~15)!=z0||top.at(endX,endZ)<y+4) continue;
                    var positions=new BlockPos[14];
                    int n=0;
                    for(int depth=0;depth<6;depth++) {
                        int u=x+depth*dx,v=z+depth*dz;
                        positions[n++]=new BlockPos(u,y,v);
                        if(depth==2||depth==3) {
                            positions[n++]=new BlockPos(u,y-1,v);
                            positions[n++]=new BlockPos(u,y+1,v);
                            positions[n++]=new BlockPos(u+dz,y,v-dx);
                            positions[n++]=new BlockPos(u-dz,y,v+dx);
                        }
                    }
                    if(!intact(positions,top,store,host,mantle)) continue;
                    for(var p:positions) store.set(p.getX(),p.getY(),p.getZ(),ore.defaultBlockState());
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean intact(BlockPos[] pod,DepositBlocks.Top top,DepositBlocks.Store store,
                                  Block host,Mantle mantle) {
        for(var p:pod) {
            int x=p.getX(),y=p.getY(),z=p.getZ();
            if(top.at(x,z)<=y||!store.get(x,y,z).is(host)||!mantle.contains(x,z)) return false;
        }
        return true;
    }
}
