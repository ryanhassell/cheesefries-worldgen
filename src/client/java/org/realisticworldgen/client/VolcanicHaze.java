package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.VolcanoContent;

/** VOLCANOES-V2 VO-9. The yellow-white haze of a volcano's sulfur gases, drawn where the air is bad so that it can be read
 *  before it can hurt (the R376 rule, as {@link GasHaze} does it for a limnic lake).
 *
 *  <h2>What it is keyed on</h2>
 *  The blocks the generator laid, not a model the client does not have: a fumarole's ORIFICE, the potent sulfur on top of its
 *  sulfur chimney, standing in air, in the volcano or caldera biome. Each orifice lets up a still haze round it out to
 *  {@link VolcanicHazeField#REACH} blocks (the server's harm stops near eight), thicker toward the vent and tall rather than
 *  wide, because that is the shape of the server's own plume. Over a crater lake (water in those two biomes) the haze lies two
 *  blocks thick on the surface, the acid lake's breath.
 *
 *  <h2>What it does not do</h2>
 *  It applies no potion effect, damage or air change to anything: the bubble bar belongs to {@code fabric/Breath}, and gear
 *  does not protect from it. It does not consult the wind: heavy gas stands.
 *
 *  <h2>Cost</h2>
 *  One chunk of the 7 x 7 round the player is read every {@link #GATE_HOT} ticks near a volcano ({@link #GATE_FAR} elsewhere,
 *  so a crater is still found from afar): 256 heightmap reads and block reads, results kept per chunk. Particles come out of
 *  the shared budget as a bid capped at {@link #CAP}, thinned (never popped) when the budget is short, and only within
 *  {@link #RADIUS} blocks of the camera. */
final class VolcanicHaze implements AirEffect {
    /** Blocks round the player in which orifices and lake cells are kept and drawn, and the chunk radius that covers it. */
    static final int RADIUS=48,CHUNKS=3;
    /** Ticks between the reads of one chunk when a volcano biome is near the player, and when none is known to be. */
    static final int GATE_HOT=2,GATE_FAR=8;
    /** The most of a tick's budget this may take. */
    static final int CAP=28;
    /** Motes a tick per orifice and per lake cell at full strength, and the spacing of the lake cells in blocks. */
    static final double ORIFICE_RATE=.55,LAKE_RATE=.02;
    static final int LAKE_STEP=4;
    /** The haze is full strength this close to the camera and gone at {@link #RADIUS}. */
    static final double NEAR=28;
    /** Lake cells kept per chunk (a crater lake is a few chunks; a sea in a volcano biome must not flood the bid). */
    static final int LAKE_PER_CHUNK=10;

    private record Orifice(int x,int y,int z) {}
    private record Lake(int x,int z,double surface) {}
    private record Cell(List<Orifice> orifices,List<Lake> lakes) {}

    private final Map<Long,Cell> cells=new HashMap<>();
    private net.minecraft.client.multiplayer.ClientLevel seen;
    private int gate,cursor;
    private final List<Orifice> near=new ArrayList<>();
    private double[] nearWeight=new double[16];
    private double orificeTotal,lakeTotal;
    private final List<Lake> lakesNear=new ArrayList<>();
    private final BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();

    @Override public String name() {return "the volcanic haze";}
    @Override public double cap() {return CAP;}

    private static long key(int cx,int cz) {return ((long)cx<<32)^(cz&0xFFFFFFFFL);}
    private static boolean hot(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        return biome.is(VolcanoContent.VOLCANO_BIOME)||biome.is(VolcanoContent.CALDERA_BIOME)||biome.is(VolcanoContent.CRATER_LAKE_BIOME);
    }

    @Override public double want(Air.State s) {
        if(s.level!=seen) {seen=s.level;cells.clear();cursor=0;gate=0;}
        if(--gate<=0) {
            boolean volcano=s.nearby(VolcanoContent.VOLCANO_BIOME)||s.nearby(VolcanoContent.CALDERA_BIOME)||s.nearby(VolcanoContent.CRATER_LAKE_BIOME);
            gate=volcano?GATE_HOT:GATE_FAR;
            scanNext(s);
        }
        near.clear();lakesNear.clear();orificeTotal=0;lakeTotal=0;
        if(cells.isEmpty()) return 0;
        for(var cell:cells.values()) {
            for(var o:cell.orifices()) {
                double w=ORIFICE_RATE*Air.fade(s.distance(o.x()+.5,o.y()+1,o.z()+.5),NEAR,RADIUS);
                if(w<=0) continue;
                if(near.size()>=nearWeight.length) nearWeight=java.util.Arrays.copyOf(nearWeight,nearWeight.length*2);
                nearWeight[near.size()]=w;near.add(o);orificeTotal+=w;
            }
            for(var l:cell.lakes()) {
                double w=LAKE_RATE*Air.fade(s.distance(l.x()+.5,l.surface(),l.z()+.5),NEAR,RADIUS);
                if(w<=0) continue;
                lakesNear.add(l);lakeTotal+=w;
            }
        }
        return orificeTotal+lakeTotal;
    }

    /** Read the next chunk of the 7 x 7 round the player, replacing what was kept for it; forget chunks that fell out. */
    private void scanNext(Air.State s) {
        int side=2*CHUNKS+1;
        cursor=(cursor+1)%(side*side);
        int pcx=Math.floorDiv(s.player.getBlockX(),16),pcz=Math.floorDiv(s.player.getBlockZ(),16);
        int cx=pcx-CHUNKS+cursor%side,cz=pcz-CHUNKS+cursor/side;
        cells.keySet().removeIf(k->Math.abs((int)(k>>32)-pcx)>CHUNKS+1||Math.abs((int)(long)k-pcz)>CHUNKS+1);
        if(!s.level.hasChunk(cx,cz)) {cells.remove(key(cx,cz));return;}
        List<Orifice> orifices=new ArrayList<>();
        List<Lake> lakes=new ArrayList<>();
        // A fixed lattice of lake cells, so a lake is a regular sampling of its surface and not a random one that shimmers.
        for(int lz=0;lz<16;lz++) for(int lx=0;lx<16;lx++) {
            int x=cx*16+lx,z=cz*16+lz;
            int top=s.top(x,z);
            var state=s.level.getBlockState(pos.set(x,top,z));
            if(state.is(Blocks.POTENT_SULFUR)) {
                if(s.level.getBlockState(pos.set(x,top+1,z)).isAir()&&hot(s.level.getBiome(pos.set(x,top,z))))
                    orifices.add(new Orifice(x,top,z));
            } else if(lakes.size()<LAKE_PER_CHUNK&&(lx%LAKE_STEP)==LAKE_STEP/2&&(lz%LAKE_STEP)==LAKE_STEP/2) {
                var fluid=state.getFluidState();
                if(fluid.is(net.minecraft.tags.FluidTags.WATER)&&hot(s.level.getBiome(pos.set(x,top,z))))
                    lakes.add(new Lake(x,z,top+fluid.getHeight(s.level,pos.set(x,top,z))));
            }
        }
        if(orifices.isEmpty()&&lakes.isEmpty()) cells.remove(key(cx,cz));
        else cells.put(key(cx,cz),new Cell(List.copyOf(orifices),List.copyOf(lakes)));
    }

    @Override public void emit(Air.State s,double share) {
        double total=orificeTotal+lakeTotal;
        if(share<=0||total<=0) return;
        var random=s.random;
        for(int i=0;i<near.size();i++) {
            var o=near.get(i);
            int count=Air.count(s,share*nearWeight[i]/total);
            if(count==0) continue;
            // An orifice that was dug out since the read lets up nothing.
            if(!s.level.getBlockState(pos.set(o.x(),o.y(),o.z())).is(Blocks.POTENT_SULFUR)) continue;
            for(int n=0;n<count;n++) {
                var off=VolcanicHazeField.sample(random::nextDouble);
                double x=o.x()+.5+off[0],y=o.y()+off[1],z=o.z()+.5+off[2];
                if(!Air.inSight(s,x,y,z)) continue;
                // Only in open air: not inside rock, which the gas does not reach through.
                if(!s.level.getBlockState(pos.set(Math.floor(x),Math.floor(y),Math.floor(z))).isAir()) continue;
                double c=VolcanicHazeField.strength(VolcanicHazeField.metric(off[0],off[1],off[2]));
                Air.draw(s,AtmosphereContent.VOLCANIC_HAZE,x,y,z,0,c,0);
            }
        }
        int lake=lakesNear.isEmpty()?0:Air.count(s,share*lakeTotal/total);
        for(int n=0;n<lake;n++) {
            var l=lakesNear.get(random.nextInt(lakesNear.size()));
            // The cell stands for a LAKE_STEP square of the surface.
            double x=l.x()+.5+(random.nextDouble()-.5)*LAKE_STEP,z=l.z()+.5+(random.nextDouble()-.5)*LAKE_STEP;
            double y=VolcanicHazeField.lakeHeight(l.surface(),random.nextDouble());
            if(!Air.inSight(s,x,y,z)||!s.wet((int)Math.floor(x),(int)Math.floor(z))) continue;
            Air.draw(s,AtmosphereContent.VOLCANIC_HAZE,x,y,z,0,VolcanicHazeField.LAKE_C,0);
        }
    }
}
