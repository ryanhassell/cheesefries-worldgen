package org.realisticworldgen.fabric;

import java.util.BitSet;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology;

/** A short continuation of the vein rock above an actual ore shoot. No new ore,
 *  no excavation. The first open rock surface must be accessible within this chunk. */
final class VeinTraces {
    static final int RISE=6,MAX_STEPS=3*RISE;
    private record Source(Deposit body,int y,BlockState ore) {}
    private Source[] sources;

    /** Lodes stop at dy=-2. Only a successfully placed metal on that last level
     *  can supply a trace. Deeper metal behind a gangue cap remains hidden. */
    void remember(int i,int y,int depth,Deposit d,Deposits.Part part,BlockState laid) {
        if(depth<1||depth>RISE||!CliffLodes.lode(d.type)||y!=(int)Math.floor(d.y)+2) return;
        var ore=part==Deposits.Part.ORE?d.type.ore:part==Deposits.Part.SECOND?d.type.second:null;
        if(ore==null||HostOreContent.oreOf(laid.getBlock())!=ore) return;
        if(sources==null) sources=new Source[256];
        if(sources[i]==null||y>sources[i].y()) sources[i]=new Source(d,y,laid);
    }

    enum Step {BLOCKED,ROCK,SURFACE}
    @FunctionalInterface interface Check {Step at(int index,int rise);}

    /** Project in the vein's cross-strike direction. Use cumulative tilt because
     *  the offset per block is less than half a block. Move sideways at the last
     *  height before rising again so every hop shares a face with the previous one.
     *  A route is usable only when its entire prefix reaches daylight. */
    static int route(Deposit d,int i,Check check,int[] path) {
        int x=i&15,z=i>>4,n=0;
        for(int h=1;h<=RISE;h++) {
            int tx=(i&15)+(int)Math.round(h*d.p2*d.sin);
            int tz=(i>>4)+(int)Math.round(-h*d.p2*d.cos);
            if(tx<0||tx>=16||tz<0||tz>=16) return 0;
            for(int axis=0;axis<3;axis++) {
                if(axis==0) {if(tx==x) continue;x=tx;}
                if(axis==1) {if(tz==z) continue;z=tz;}
                int rise=axis==2?h:h-1;
                int index=z*16+x;
                Step step=check.at(index,rise);
                if(step==Step.BLOCKED) return 0;
                path[n++]=(rise<<8)|index;
                if(step==Step.SURFACE) return n;
            }
        }
        return 0;
    }

    QuartzRibs finish(int minX,int minZ,int floor,int[] tops,Geology.Province[] province,
                BitSet claimed,DepositBlocks.Store store) {
        if(sources==null) return null;
        QuartzRibs ribs=null;
        var taken=claimed==null?new BitSet():claimed;
        int[] path=new int[MAX_STEPS];
        for(int i=0;i<sources.length;i++) {
            var src=sources[i];
            if(src==null) continue;
            int sx=minX+(i&15),sz=minZ+(i>>4);
            if(store.get(sx,src.y(),sz)!=src.ore()) continue;
            var body=src.body();
            var vein=DepositBlocks.block(body,Deposits.Part.GANGUE,src.ore(),sx,src.y(),sz);
            int length=route(body,i,(j,rise)->{
                int x=minX+(j&15),z=minZ+(j>>4),y=src.y()+rise;
                // An unvisited column is outside the body's checked footprint.
                if(y>tops[j]||taken.get((y-floor)*256+j)) return Step.BLOCKED;
                if(!body.promoted&&(province==null||!body.type.hosts.contains(province[j]))) return Step.BLOCKED;
                var rock=store.get(x,y,z);
                // Also protect previously exposed vein rock, including cliff caps.
                if(!DepositBlocks.host(rock)||rock.is(Blocks.CINNABAR)||rock.is(Blocks.CALCITE)
                        ||rock.is(GreisenContent.GREISEN)||!rock.getFluidState().isEmpty()) return Step.BLOCKED;
                if(y<tops[j]) return Step.ROCK;
                return store.get(x,y+1,z).isAir()?Step.SURFACE:Step.BLOCKED;
            },path);
            for(int k=0;k<length;k++) {
                int j=path[k]&255,y=src.y()+(path[k]>>>8);
                store.set(minX+(j&15),y,minZ+(j>>4),vein);
                taken.set((y-floor)*256+j);
            }
            if(length>0) {
                int end=path[length-1]&255;
                if(store.openForRib(minX+(end&15),tops[end],minZ+(end>>4))) {
                    if(ribs==null) ribs=new QuartzRibs(minX,minZ,tops,province);
                    ribs.remember(end,body,i,src.y(),src.ore(),vein);
                }
            }
        }
        return ribs;
    }
}
