package org.realisticworldgen.fabric;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.RiverCurrents.Flow;
import org.realisticworldgen.planet.RiverFlowSample;

/** PS-6. Iron washing into a stream leaves a short rust-coloured streak in otherwise pale sand.
 *  A finished pan can read the visible contrast and water direction, never the buried source. */
final class OchreStreams {
    static final int DEPTH=10, STEPS=24, TRIES=8;
    static final String KEY="message."+RealisticWorldgen.ID+".ochre_stream";
    private static final int[] DX={1,0,-1,0},DZ={0,1,0,-1};
    private record Source(int below,BlockState laid) {}
    private Source[] sources;

    @FunctionalInterface interface Current {Flow at(int x,int z);}
    @FunctionalInterface interface BlocksAt {BlockState get(int x,int y,int z);}

    /** Called only on a successful primary iron write. Keep the shallowest source in each column. */
    void remember(int i,int below,BlockState laid) {
        if(below<1||below>DEPTH) return;
        if(sources==null) sources=new Source[256];
        if(sources[i]==null||below<sources[i].below) sources[i]=new Source(below,laid);
    }

    private static boolean water(Flow f,int y) {
        return f.containsY(y+1)&&f.minY()==y+1&&f.baseSpeed()>.002&&Double.isFinite(f.baseSpeed())
                &&Double.isFinite(f.t())&&Double.isFinite(f.dirX())&&Double.isFinite(f.dirZ())
                &&Math.hypot(f.dirX(),f.dirZ())>=.5;
    }

    // After all placer lotteries. Only the original top layer of plain pale sand can change.
    // Stop on the first legible ribbon. Scatter starts across the chunk, independent of body iteration order.
    int paint(int minX,int minZ,DepositBlocks.Top top,DepositBlocks.Store store,Current river) {
        if(sources==null) return 0;
        int tries=0;
        int[] run=null;
        for(int j=0;j<256&&tries<TRIES;j++) {
            int i=j*101&255;
            if(sources[i]==null) continue;
            int x=minX+(i&15),z=minZ+(i>>4),y=top.at(x,z);
            if(!store.get(x,y+1,z).is(Blocks.WATER)
                    ||store.get(x,y-sources[i].below,z)!=sources[i].laid) continue;
            var f=river.at(x,z);
            if(!water(f,y)) continue;
            tries++;
            if(run==null) run=new int[STEPS];
            int count=0;
            double error=.5;
            for(int step=0;step<STEPS;step++) {
                // Face-adjacent steps only. A diagonal must not cross a dry corner.
                double a=Math.abs(f.dirX()),b=Math.abs(f.dirZ());
                error+=a/(a+b);
                int dx=0,dz=0;
                if(error>=1) {dx=f.dirX()>0?1:-1;error--;}
                else dz=f.dirZ()>0?1:-1;
                x+=dx;z+=dz;
                if(x<minX||x>=minX+16||z<minZ||z>=minZ+16) break;
                int nextY=top.at(x,z);
                var next=river.at(x,z);
                if(!water(next,nextY)||next.channelKey()!=f.channelKey()||next.t()<=f.t()
                        ||next.maxY()>f.maxY()||next.maxY()<y+1||f.maxY()<nextY+1
                        ||dx*next.dirX()+dz*next.dirZ()<=0||!store.get(x,nextY+1,z).is(Blocks.WATER)) break;
                boolean pale=next.maxY()-nextY<=2&&store.get(x,nextY,z).is(Blocks.SAND)
                        &&store.get(x,nextY-1,z).isSolidRender();
                if(!pale||nextY!=y) {
                    if(count>=2) break;
                    count=0;
                }
                y=nextY;f=next;
                if(pale) run[count++]=(z-minZ)*16+x-minX;
            }
            if(count<2||!contrast(run,count,minX,minZ,y,store)) continue;
            for(int k=0;k<count;k++)
                store.set(minX+(run[k]&15),y,minZ+(run[k]>>4),Blocks.RED_SAND.defaultBlockState());
            return count;
        }
        return 0;
    }

    // Leave at least one readable edge after painting. A pair of isolated sand grains
    // in gravel would otherwise turn orange without any pale comparison left beside it.
    private static boolean contrast(int[] run,int count,int minX,int minZ,int y,DepositBlocks.Store store) {
        for(int i=0;i<count;i++) {
            int x=run[i]&15,z=run[i]>>4;
            side: for(int d=0;d<4;d++) {
                int a=x+DX[d],b=z+DZ[d];
                if(a<0||b<0||a>=16||b>=16) continue;
                for(int j=0;j<count;j++) if(run[j]==b*16+a) continue side;
                if(store.get(minX+a,y,minZ+b).is(Blocks.SAND)&&store.get(minX+a,y+1,minZ+b).is(Blocks.WATER))
                    return true;
            }
        }
        return false;
    }

    static Component pan(ServerLevel level,BlockPos pos,BlockState state,PanYield.Pan result,Component ordinary) {
        if(level.dimension()!=Level.OVERWORLD||!eligible(state,result)) return ordinary;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk==null) return ordinary;
        var cursor=new BlockPos.MutableBlockPos();
        return read(pos,(x,y,z)->chunk.getBlockState(cursor.set(x,y,z)),
                ()->RiverFlow.sample(level,pos.getX(),pos.getY()+1,pos.getZ()),ordinary);
    }

    static boolean eligible(BlockState state,PanYield.Pan pan) {
        return state.is(Blocks.RED_SAND)&&!pan.find()&&!pan.pannedOut()&&pan.colour()==PanYield.Colour.NONE;
    }

    // Old, desert and player-placed sand carries no provenance. Offer a field test only where
    // the player can actually see a streak beside pale sand. No ore query or survey credit.
    static Component read(BlockPos bed,BlocksAt blocks,Supplier<RiverFlowSample> current,Component ordinary) {
        int x=bed.getX(),y=bed.getY(),z=bed.getZ();
        if(!blocks.get(x,y,z).is(Blocks.RED_SAND)||!blocks.get(x,y+1,z).is(Blocks.WATER)) return ordinary;
        boolean pale=false,orange=false;
        for(int i=0;i<4;i++) {
            int a=x+DX[i],b=z+DZ[i];
            if((a>>4)!=(x>>4)||(b>>4)!=(z>>4)||!blocks.get(a,y+1,b).is(Blocks.WATER)) continue;
            var side=blocks.get(a,y,b);
            pale|=side.is(Blocks.SAND);
            orange|=side.is(Blocks.RED_SAND);
        }
        if(!pale||!orange) return ordinary;
        var flow=current.get();
        if(!SalmonReading.moving(flow,y+1)||flow.minY()!=y+1) return ordinary;
        var up=Component.translatable(SalmonReading.KEY+PlanetCommands.direction(-flow.dirX(),-flow.dirZ()));
        return Component.translatable(KEY,ordinary,up);
    }
}
