package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.*;

/** MB-7. A loose, submerged shoulder of the exposed river rock on hard lowland reaches.
 *  Rapids, falls and stepped beds keep their own relief. No bed, bank or waterline edits. */
final class LowlandRiverRocks {
    private LowlandRiverRocks() {}

    // One primary at most. Thin by the SCATTER rate per square metre over a chunk.
    static final double CHANCE=256*.0012;
    private static final long SALT=0x524c313653L;
    static long draw(long seed,int minX,int minZ) {
        return Noise.mix(seed^SALT^minX*0x9e3779b97f4a7c15L^minZ*0x94d049bb133111ebL);
    }

    static double supply(double hardness,double gradient) {
        return Noise.clamp((hardness-.52)/.42,0,1)*Noise.clamp((gradient-.020)/.040,0,1);
    }

    // A centred stone with one broken shoulder and one or two offset lobes. Each corner
    // touches an arm. Even a one-layer stone has a continuous, non-rectangular outline.
    static int footprint(long draw) {
        int arms=0b010111010;
        int omit=(int)(4*Noise.unit(draw^3));
        arms&=~(1<<(1+2*omit));
        int corner=(int)(4*Noise.unit(draw^4));
        int mask=arms|cornerBit(corner);
        if(Noise.unit(draw^5)<.5) mask|=cornerBit(3-corner);
        return mask;
    }
    private static int cornerBit(int i) {return 1<<((i&1)*2+(i>>1)*6);}

    static boolean shoulder(double offset,double thread) {
        return Math.abs(offset)>=RiverNetwork.THALWEG&&Math.abs(offset)<RiverNetwork.BOULDER_EDGE
                &&Math.abs(offset-thread)>=RiverNetwork.THALWEG;
    }

    static boolean stone(BlockState s) {
        if(s.hasBlockEntity()||s.is(GoldPanContent.PANNABLE)||SolverBlocks.protectedCell(s)) return false;
        if(s.is(Blocks.BASALT)||s.is(Blocks.TUFF)||s.is(Blocks.CALCITE)||s.is(Blocks.STONE)
                ||s.is(Blocks.GRANITE)||s.is(Blocks.DIORITE)||s.is(Blocks.ANDESITE)||s.is(Blocks.DEEPSLATE)) return true;
        // A datapack extending the rocks tag must never turn ore into a copied boulder.
        if(s.is(RockContent.ROCKS_TAG)) for(var family:RockFamily.values())
            if(family.newRock&&s.is(RockContent.rock(family))) return true;
        return false;
    }

    static int place(DecoGround ground,PlanetModel model,int minX,int minZ) {
        long draw=draw(model.seed,minX,minZ);
        double roll=Noise.unit(draw);
        if(roll>=CHANCE) return 0;
        int x=minX+2+(int)(12*Noise.unit(draw^1)),z=minZ+2+(int)(12*Noise.unit(draw^2));
        int water=ground.top(x,z),bed=ground.floor(x,z),sea=model.config.seaLevel();
        if(water<=sea+2||water>sea+25||water-bed<2||water-bed>6
                ||!source(ground.get(x,water,z))||!stone(ground.get(x,bed,z))) return 0;
        var where=RiverTypes.where(model,x,z);
        if(where==null) return 0;
        var r=model.rivers;
        int key=where.cell();
        if(roll>=CHANCE*supply(r.hardness(key),r.gradient(key))
                ||r.rapid(key)!=null||r.waterfall(key)!=null||r.nearFall(key)) return 0;
        if(!eligible(model,x,z,key,bed,water)) return 0;
        // Centre a single body on the nearest level shelf off the shoal, never on the
        // navigation line. Pick from the immutable water field before testing obstructions.
        var currents=RiverCurrents.of(model);
        int cx=0,cz=0,bottom=0,best=17;
        for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++) {
            int d=dx*dx+dz*dz;
            if(d>=best||!ground.inside(x+dx-2,z+dz-2)||!ground.inside(x+dx+2,z+dz+2)) continue;
            int floor=shelf(currents,x+dx,z+dz,key,water);
            if(floor==Integer.MIN_VALUE) continue;
            cx=x+dx;cz=z+dz;bottom=floor;best=d;
        }
        if(best==17) return 0;
        for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++)
            if(!eligible(model,cx+i,cz+j,key,bottom,water)) return 0;
        if(!BeaverColonies.of(model).near(cx-1,cz-1,cx+1,cz+1).isEmpty()
                ||!OtterHolts.of(model).near(cx-1,cz-1,cx+1,cz+1).isEmpty()) return 0;
        return lay(ground,cx,cz,bottom,water,draw);
    }

    private static boolean eligible(PlanetModel m,int x,int z,int key,int bed,int water) {
        var flow=RiverCurrents.of(m).flow(x,z);
        if(flow.channelKey()!=key||flow.minY()!=bed+1||flow.maxY()!=water||flow.rapid()>0
                ||!shoulder(flow.lateral(),m.rivers.thalweg(key,flow.t()))) return false;
        var owner=RiverTypes.where(m,x,z);
        if(owner==null||owner.cell()!=key||owner.t()<.05||owner.t()>.95) return false;
        var s=m.column(x,z);
        if(s.rapid()>0||Double.isFinite(s.fallingWater())||s.channelDistance()>=RiverNetwork.BOULDER_EDGE
                ||RiverTypes.standingWater(m,x,z,s)) return false;
        return switch(m.riverTypes().at(key,owner.t())) {
            case MEANDERING,PLANE_BED,RIFFLE_POOL,SAND_BED,BRAIDED,WANDERING,ANASTOMOSING->true;
            default->false;
        };
    }

    private static int shelf(RiverCurrents currents,int x,int z,int key,int water) {
        int bed=currents.flow(x,z).minY()-1;
        if(water-bed<3||water-bed>6) return Integer.MIN_VALUE;
        for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++) {
            var f=currents.flow(x+i,z+j);
            if(f.channelKey()!=key||f.maxY()!=water||f.minY()!=bed+1) return Integer.MIN_VALUE;
        }
        return bed;
    }

    private static boolean source(BlockState s) {return s.is(Blocks.WATER)&&s.getFluidState().isSource();}

    /** Reject the whole site on any mismatch, including ice, thin risers, films, gravel and placer clues.
     *  Copy the exposed centre stone once. Never excavate or seed a resource from buried strata. */
    static int lay(DecoGround g,int x,int z,int bed,int water,long draw) {
        if(water-bed<3||water-bed>6||!g.inside(x-2,z-2)||!g.inside(x+2,z+2)) return 0;
        for(int i=x-1;i<=x+1;i++) for(int j=z-1;j<=z+1;j++) {
            if(g.top(i,j)!=water||g.floor(i,j)!=bed||!stone(g.get(i,bed,j))||g.boxed(i,bed,j)) return 0;
            for(int y=bed+1;y<=water;y++)
                if(g.boxed(i,y,j)||!source(g.get(i,y,j))) return 0;
        }
        BlockState rock=g.get(x,bed,z);
        int mask=footprint(draw),count=0;
        for(int bit=0;bit<9;bit++) if((mask&(1<<bit))!=0) {
            g.set(x+bit%3-1,bed+1,z+bit/3-1,rock);
            count++;
        }
        if(water-bed>=4) {
            g.set(x,bed+2,z,rock);
            count++;
        }
        return count;
    }
}
