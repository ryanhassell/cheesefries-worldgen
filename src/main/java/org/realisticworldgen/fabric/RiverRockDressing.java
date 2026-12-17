package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** DECO-BLOCKS 2.6 (DB-3). RL-37b's dressing rule (RIVER-LIFE 3.6.4, the "Dressing" paragraph) laid NOW on the river's REAL
 *  stone -- its bed, its banks and the relief of its rapids -- because RL-29's boulder bodies are not wired to the
 *  generator. When the bodies land, RL-37b calls {@link #mossFaceRule} and {@link #algaeFaceChance} on their voxels, and
 *  its own pass shrinks to that call.
 *
 *  <p>The stone is {@code #base_stone_overworld}, {@code #realistic_worldgen:rocks}, cobblestone and mossy cobblestone. A
 *  gilded block, a redd's gravel and sand are not stone, so none of them is ever dressed.
 *
 *  <ul>
 *   <li><b>Algae</b> ({@code river_algae}, a waterlogged multiface film): a plain water source of the river, in a column
 *       whose {@code marginDepth} says it is the river's own water, at {@code y < waterTop} (so nothing at {@code waterTop}
 *       and {@code waterTop + 1}: the bare band), gets the face toward each stone neighbour with probability
 *       {@code .55 x (1 - P) x warm x open}; {@code warm = clamp((temperature + .1)/.5)}, {@code open = 1} within 3 of the
 *       surface and .3 below. The cataract's "thread side" is not tested: the model has no cataract flag on the column, and
 *       {@code (1 - P)} already takes the film away as the rapid's power reaches 1. Cap {@value #ALGAE_CAP} faces a chunk.</li>
 *   <li><b>Moss carpet</b> (vanilla {@code moss_carpet}): the air over a stone top within {@value #NEAR} blocks of the river's
 *       water, at {@code y >= waterTop + 2}, with {@code pm = clamp((moisture - .35)/.40) x (1 - .6 P) x (1 - clamp((temperature - .55)/.25))}.</li>
 *   <li><b>Rock moss</b> ({@code rock_moss}, a dry multiface film): the air cell beside a vertical stone face at
 *       {@code y >= waterTop + 2}, with {@code pm x (.35 + .65 x max(0, -dot(normal, equatorward)))}: the poleward face is
 *       the mossy one. Moss carpet and rock moss share a cap of {@value #MOSS_CAP} cells a chunk.</li>
 *  </ul>
 *
 *  <p>Reads are the chunk's own blocks and the model only: a face whose stone or air lies across the chunk edge is left to
 *  nobody (a one-block seam of fewer films, which a hash-thin film cannot show), and the neighbourhood of river water the
 *  moss looks for is read off the MODEL ({@link DecoSite#margin}), never off the neighbour's blocks, so a chunk lays the
 *  same in any order. When more than a cap's worth of cells qualify, the cap keeps the ones whose roll is lowest against
 *  their chance, so a capped chunk is thinned evenly and not from its north-west corner. */
final class RiverRockDressing {
    private RiverRockDressing() {}

    static final int ALGAE_CAP=48,MOSS_CAP=32;
    /** How far from the river's water a moss carpet or a rock face still counts as its bank, in blocks. */
    static final int NEAR=6;
    /** Moss and carpet stand at this many blocks above the water's top block or higher; the two blocks under it are the bare band. */
    static final int MOSS_ABOVE=2;
    /** Algae is full-strength this close to the surface and thin below it, in blocks. */
    static final int OPEN_DEPTH=3;
    static final double ALGAE_BASE=.55,ALGAE_DEEP=.3;
    private static final long SALT_ALGAE=0x52A1A3E000L,SALT_CARPET=0x52C4A9E100L,SALT_MOSS=0x52E055E200L;
    private static final int NO_WATER=Integer.MIN_VALUE;

    /** The river's stone, face-adjacent to which the dressing grows. */
    static boolean stone(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(RockContent.ROCKS_TAG)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.MOSSY_COBBLESTONE);
    }

    private static double clamp(double v) {return Math.max(0,Math.min(1,v));}

    /** {@code warm = clamp((temperature + .1)/.5)}. */
    static double warm(double temperature) {return clamp((temperature+.1)/.5);}

    /** The chance of an algae face on a water cell {@code depthBelowTop} blocks under the surface's top block. RL-37b's rule on one voxel. */
    static double algaeFaceChance(double rapid,double temperature,int depthBelowTop) {
        return ALGAE_BASE*(1-rapid)*warm(temperature)*(depthBelowTop<=OPEN_DEPTH?1:ALGAE_DEEP);
    }

    /** {@code pm}: how much moss the climate wants at the column. */
    static double mossWanted(double moisture,double temperature,double rapid) {
        return clamp((moisture-.35)/.40)*(1-.6*rapid)*(1-clamp((temperature-.55)/.25));
    }

    /** The chance of rock moss on a vertical face whose outward normal is {@code (nx,nz)}: {@code pm x (.35 + .65 max(0, -dot(n, equatorward)))}.
     *  The equatorward direction is {@code (0, latitudeSign)}; with no latitude (sign 0) there is no poleward side and the
     *  factor is the mean of the two, .675. */
    static double mossFaceChance(double pm,int nx,int nz,int latitudeSign) {
        if(latitudeSign==0) return pm*.675;
        double dot=nz*latitudeSign;
        return pm*(.35+.65*Math.max(0,-dot));
    }

    /** RL-37b's hook: whether a vertical face of a body voxel at {@code (x,y,z)} with outward normal {@code normal} gets rock moss. */
    static boolean mossFaceRule(long seed,int x,int y,int z,Direction normal,double pm,int latitudeSign) {
        return DecoDecoration.roll(seed,SALT_MOSS+normal.ordinal(),x,y,z)<mossFaceChance(pm,normal.getStepX(),normal.getStepZ(),latitudeSign);
    }

    /** One candidate write: {@code face} is the direction from the cell toward the stone it grows on, null for a carpet. */
    private record Cand(double key,int x,int y,int z,Direction face) {}
    private static final Comparator<Cand> ORDER=Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x).thenComparingInt(Cand::z)
            .thenComparingInt(Cand::y).thenComparingInt(c->c.face==null?-1:c.face.ordinal());

    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        final int w=16+2*NEAR;
        // The river's water as the MODEL says it is, over the chunk and the NEAR blocks round it: the top water block of each
        // column of the river's own water, or NO_WATER. A chunk with no such column anywhere near it writes nothing.
        int[] wetTop=new int[w*w];
        boolean any=false;
        for(int dz=0;dz<w;dz++) for(int dx=0;dx<w;dx++) {
            int x=minX-NEAR+dx,z=minZ-NEAR+dz,top=NO_WATER;
            if(site.margin(x,z)&&site.marginDepth(x,z)>=1) {
                double water=site.riverWater(x,z);
                if(Double.isFinite(water)) {top=(int)Math.floor(water);any=true;}
            }
            wetTop[dz*w+dx]=top;
        }
        if(!any) return;
        long seed=site.seed();
        algae(g,site,minX,minZ,wetTop,w,seed);
        moss(g,site,minX,minZ,wetTop,w,seed);
    }

    private static void algae(DecoGround g,DecoSite site,int minX,int minZ,int[] wetTop,int w,long seed) {
        var found=new ArrayList<Cand>();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int waterTop=wetTop[(z+NEAR)*w+x+NEAR];
            if(waterTop==NO_WATER) continue;
            int bx=minX+x,bz=minZ+z;
            double rapid=site.rapid(bx,bz),temperature=site.temperature(bx,bz);
            if(algaeFaceChance(rapid,temperature,0)<=0) continue;
            // From the cell under the top water block down to the bed: the top block and the one above it are the bare band.
            for(int y=waterTop-1;y>g.minY()+1;y--) {
                var here=g.get(bx,y,bz);
                if(!here.is(Blocks.WATER)||!here.getFluidState().isSource()) break;
                double chance=algaeFaceChance(rapid,temperature,waterTop-y);
                for(Direction d:Direction.values()) {
                    int sx=bx+d.getStepX(),sy=y+d.getStepY(),sz=bz+d.getStepZ();
                    if(!g.inside(sx,sz)||!DecoDecoration.supportOk(g,sx,sy,sz,RiverRockDressing::stone)) continue;
                    double roll=DecoDecoration.roll(seed,SALT_ALGAE+d.ordinal(),bx,y,bz);
                    if(roll<chance) found.add(new Cand(roll/chance,bx,y,bz,d));
                }
            }
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(ALGAE_CAP);
        var cells=new LinkedHashMap<Long,BlockState>();
        var where=new LinkedHashMap<Long,int[]>();
        for(var c:found) {
            if(!budget.take()) break;
            long key=cell(c.x,c.y,c.z);
            var state=cells.getOrDefault(key,RiverLifeContent.Dressing.RIVER_ALGAE.defaultBlockState());
            cells.put(key,state.setValue(MultifaceBlock.getFaceProperty(c.face),true));
            where.putIfAbsent(key,new int[]{c.x,c.y,c.z});
        }
        for(var e:cells.entrySet()) {
            var p=where.get(e.getKey());
            DecoDecoration.lay(g,p[0],p[1],p[2],e.getValue(),true);
        }
    }

    private static void moss(DecoGround g,DecoSite site,int minX,int minZ,int[] wetTop,int w,long seed) {
        var found=new ArrayList<Cand>();
        int lat=site.latitudeSign();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            if(wetTop[(z+NEAR)*w+x+NEAR]!=NO_WATER) continue;// the river's own water column carries no moss
            int bx=minX+x,bz=minZ+z;
            // The nearest water of the river within NEAR blocks, which sets the line the bare band is measured from.
            int waterTop=NO_WATER,best=Integer.MAX_VALUE;
            for(int dz=-NEAR;dz<=NEAR;dz++) for(int dx=-NEAR;dx<=NEAR;dx++) {
                int d2=dx*dx+dz*dz;
                if(d2>NEAR*NEAR||d2>=best) continue;
                int t=wetTop[(z+NEAR+dz)*w+x+NEAR+dx];
                if(t!=NO_WATER) {best=d2;waterTop=t;}
            }
            if(waterTop==NO_WATER) continue;
            double pm=mossWanted(site.moisture(bx,bz),site.temperature(bx,bz),site.rapid(bx,bz));
            if(pm<=0) continue;
            int top=g.top(bx,bz),lowest=waterTop+MOSS_ABOVE;
            if(top<=g.minY()+1||top>=g.maxY()-2) continue;
            if(stone(g.get(bx,top,bz))&&top+1>=lowest&&g.get(bx,top+1,bz).isAir()
                    &&DecoDecoration.supportOk(g,bx,top,bz,RiverRockDressing::stone)) {
                double roll=DecoDecoration.roll(seed,SALT_CARPET,bx,top+1,bz);
                if(roll<pm) found.add(new Cand(roll/pm,bx,top+1,bz,null));
            }
            for(int y=top;y>=lowest&&y>top-16;y--) {
                if(!stone(g.get(bx,y,bz))) continue;
                for(Direction h:DecoDecoration.HORIZONTAL) {
                    int ax=bx+h.getStepX(),az=bz+h.getStepZ();
                    if(!g.inside(ax,az)||!g.get(ax,y,az).isAir()||!DecoDecoration.supportOk(g,bx,y,bz,RiverRockDressing::stone)) continue;
                    double chance=mossFaceChance(pm,h.getStepX(),h.getStepZ(),lat);
                    double roll=DecoDecoration.roll(seed,SALT_MOSS+h.ordinal(),ax,y,az);
                    if(roll<chance) found.add(new Cand(roll/chance,ax,y,az,h.getOpposite()));
                }
            }
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(MOSS_CAP);
        var cells=new LinkedHashMap<Long,BlockState>();
        var where=new LinkedHashMap<Long,int[]>();
        var carpets=new ArrayList<Cand>();
        for(var c:found) {
            if(!budget.take()) break;
            if(c.face==null) {carpets.add(c);continue;}
            long key=cell(c.x,c.y,c.z);
            var state=cells.getOrDefault(key,RiverLifeContent.Dressing.ROCK_MOSS.defaultBlockState());
            cells.put(key,state.setValue(MultifaceBlock.getFaceProperty(c.face),true));
            where.putIfAbsent(key,new int[]{c.x,c.y,c.z});
        }
        // Carpets first: the first writer of a cell wins, and a cell that holds a carpet takes no film.
        for(var c:carpets) DecoDecoration.lay(g,c.x,c.y,c.z,Blocks.MOSS_CARPET.defaultBlockState(),false);
        for(var e:cells.entrySet()) {
            var p=where.get(e.getKey());
            DecoDecoration.lay(g,p[0],p[1],p[2],e.getValue(),false);
        }
    }

    private static long cell(int x,int y,int z) {return ((long)x&0x3FFFFFF)<<38|((long)z&0x3FFFFFF)<<12|(y&0xFFF);}
}
