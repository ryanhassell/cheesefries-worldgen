package org.realisticworldgen.fabric;

import java.util.BitSet;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Noise;

/** Weather-resistant remnants above completed up-dip traces. Only the pale rock
 *  rises. The metal stays where the normal deposit pass put it. */
final class QuartzRibs {
    static final int ARM=2,MAX_RUN=2*ARM+1,MAX_RIBS=3;
    private record Tip(Deposit body,int source,int y,BlockState ore,BlockState vein) {}
    private final Tip[] tips=new Tip[256];
    private final int minX,minZ;
    private final int[] tops;
    private final Geology.Province[] provinces;
    private boolean finished;

    QuartzRibs(int minX,int minZ,int[] tops,Geology.Province[] provinces) {
        this.minX=minX;this.minZ=minZ;this.tops=tops;this.provinces=provinces;
    }

    void remember(int end,Deposit body,int source,int y,BlockState ore,BlockState vein) {
        tips[end]=new Tip(body,source,y,ore,vein);
    }

    /** Manhattan distance along the strike. Consecutive columns always share a face.
     *  The two arms stop independently at the edge of the generating chunk. */
    static int step(Deposit body,int centre,int distance) {
        int n=Math.abs(distance),sign=Integer.signum(distance);
        double dx=Math.abs(body.cos),dz=Math.abs(body.sin);
        int alongX=(int)Math.round(n*dx/(dx+dz));
        int x=(centre&15)+sign*alongX*(body.cos<0?-1:1);
        int z=(centre>>4)+sign*(n-alongX)*(body.sin<0?-1:1);
        return x<0||x>=16||z<0||z>=16?-1:x+16*z;
    }

    /** Stay low at the ends. Three-block crests need two shoulders. */
    static int profile(long key,int distance,int left,int right) {
        if(distance< -left||distance>right||left+right==0) return 0;
        if(left+right<=2&&(key&16)!=0) return 1;
        int peak=left>0&&right>0&&left+right>=3&&(key&3)==0?3:2;
        if(distance==0) return peak;
        return peak==3&&Math.abs(distance)==1?2:1;
    }

    private int x(int i) {return minX+(i&15);}
    private int z(int i) {return minZ+(i>>4);}

    private boolean clear(int i,int y,Tip tip,BitSet gap,DepositBlocks.Store store) {
        if(i<0||gap.get(i)||tops[i]!=y) return false;
        var body=tip.body();
        if(!body.promoted&&(provinces==null||!body.type.hosts.contains(provinces[i]))) return false;
        int x=x(i),z=z(i);
        if(!store.openForRib(x,y,z)) return false;
        var ground=store.get(x,y,z);
        if(tips[i]!=null) {
            if(tips[i].body()!=body||ground!=tips[i].vein()) return false;
        } else if(!DepositBlocks.host(ground)||ground.is(Blocks.CALCITE)||ground.is(Blocks.CINNABAR)
                ||ground.is(TepuiContent.QUARTZITE)||ground.is(GreisenContent.GREISEN)) return false;
        if(!ground.isSolidRender()||!ground.getFluidState().isEmpty()) return false;
        for(int h=1;h<=3;h++) if(!store.get(x,y+h,z).is(Blocks.AIR)) return false;
        return true;
    }

    private int arm(int root,int sign,Tip tip,BitSet gap,DepositBlocks.Store store) {
        for(int n=1;n<=ARM;n++)
            if(!clear(step(tip.body(),root,sign*n),tops[root],tip,gap,store)) return n-1;
        return ARM;
    }

    /** Run after placers so these heights never affect the original bed.
     *  Every raised section has its own verified root and a break around it. */
    void finish(DepositBlocks.Store store) {
        if(finished) return;
        finished=true;
        var gap=new BitSet(256);
        int segments=0;
        for(int i=0;i<tips.length&&segments<MAX_RIBS;i++) {
            var tip=tips[i];
            if(tip==null||gap.get(i)) continue;
            var body=tip.body();
            if(store.get(x(tip.source()),tip.y(),z(tip.source()))!=tip.ore()
                    ||!clear(i,tops[i],tip,gap,store)) continue;
            int left=arm(i,-1,tip,gap,store),right=arm(i,1,tip,gap,store);
            if(left+right==0) continue;
            long key=Noise.mix(body.seed^((long)i*0x9E3779B97F4A7C15L));
            if(left==ARM&&(key&4)!=0) left--;
            if(right==ARM&&(key&8)!=0) right--;
            for(int d=-left;d<=right;d++) {
                int j=step(body,i,d),height=profile(key,d,left,right);
                for(int h=1;h<=height;h++)
                    store.set(x(j),tops[i]+h,z(j),TepuiContent.QUARTZITE.defaultBlockState());
                for(int v=Math.max(0,(j>>4)-1);v<=Math.min(15,(j>>4)+1);v++)
                    gap.set(v*16+Math.max(0,(j&15)-1),v*16+Math.min(16,(j&15)+2));
            }
            segments++;
        }
    }
}
