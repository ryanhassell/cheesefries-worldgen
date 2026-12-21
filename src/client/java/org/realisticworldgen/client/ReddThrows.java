package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.fabric.AirActs;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.Redds;
import java.util.ArrayList;
import java.util.List;

/** R378, R397. The gravel and silt a hen salmon lifts as she cuts her redd.
 *
 *  A hen cuts a nest by turning on her side and beating the gravel with her tail, and from the bank the fish is a dark
 *  shape holding still -- what shows the work is the CLOUD: silt coming up off the bed in a plume that the current draws
 *  away downstream, and a few stones kicked up and falling back. That is what this throws, at the fish, on the bed.
 *
 *  THE FISH IS VANILLA'S (R335), so there is no state of this mod's on it to watch: the stage a run fish is in lives in a
 *  goal on the server and nowhere else. So the server says so, on the tick of each beat of her tail
 *  ({@link AirActs#CUT}), and the receiver hands it here. The act carries the fish and nothing else; everything drawn is
 *  worked out on the client from blocks, R399's way:
 *  <ul>
 *  <li>THE BED is the first solid block under the fish, looked for through the water, and the silt takes its colour.</li>
 *  <li>DOWNSTREAM is asked of the river with the redd's own question ({@link Redds#downstream}), the same one that laid
 *      the nest along its river, so the plume goes the way the mound was laid. Still water answers nothing, and then
 *      the cloud hangs where it was lifted, which is what it does in still water.</li>
 *  <li>Every particle is born IN the water, over the bed; silt that finds itself in air is gone
 *      ({@link SiltParticle}).</li>
 *  </ul>
 *  A GUARDING hen throws nothing: she holds station over a finished nest, and the nest is the block a player sees. */
final class ReddThrows implements AirEffect {
    /** How many beats may be waiting, and how old one may be before it is not worth drawing. */
    static final int WAITING=32,STALE=4;
    /** How far below a fish the bed is looked for. A redd is in shallow water (Redds.DEEPEST). */
    static final int BED_SEARCH=5;
    /** How fast the plume is carried downstream, blocks a tick, and how hard a kicked stone goes up. */
    static final double CURRENT=.022,KICK=.13;

    /** The beats heard, and the tick each arrived, written by the receiver and read by {@link #want}. Both on the
     *  client's own thread: the receiver is a global one, which the game runs there. */
    private static final IntArrayList HEARD=new IntArrayList();
    private static final List<Long> WHEN=new ArrayList<>();
    private static long now;

    /** A beat of a hen's tail, from the server. */
    static void heard(AirActs.Act act) {
        if(act.kind()!=AirActs.CUT||HEARD.size()>=WAITING) return;
        HEARD.add(act.entity());WHEN.add(now);
    }
    /** Nothing heard in one world is drawn in the next. */
    static void forget() {HEARD.clear();WHEN.clear();}

    private record Throw(double x,double bedTop,double z,double dx,double dz) {}
    private final List<Throw> throwing=new ArrayList<>();
    private final BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();

    @Override public String name() {return "redd throws";}
    @Override public double cap() {return AirThrows.REDD_CAP;}

    // CUT can arrive on either side of the block update. Gravel and both waterlogged redd
    // shapes are solid. Stop there before testing the fluid or the plume starts inside the bed.
    static BlockPos bedBelow(BlockGetter level,BlockPos.MutableBlockPos cursor) {
        for(int down=0;down<BED_SEARCH;down++,cursor.move(0,-1,0)) {
            var state=level.getBlockState(cursor);
            if(state.isSolid()) return down==0?null:cursor.immutable();
            // The run goal cuts through plain water. Allow submerged plants if the fish drifted.
            if(!state.is(Blocks.WATER)&&!state.getFluidState().is(FluidTags.WATER)) return null;
        }
        return null;
    }

    @Override public double want(Air.State s) {
        throwing.clear();
        now=s.time;
        if(HEARD.isEmpty()) return 0;
        for(int i=0;i<HEARD.size();i++) {
            if(s.time-WHEN.get(i)>STALE) continue;
            if(!(s.level.getEntity(HEARD.getInt(i)) instanceof AbstractFish fish)) continue;
            if(s.distance(fish.getX(),fish.getY(),fish.getZ())>AirThrows.REDD_FAR) continue;
            var bed=bedBelow(s.level,cursor.set(fish.getBlockX(),fish.getBlockY(),fish.getBlockZ()));
            if(bed==null) continue;
            double dx=0,dz=0;
            int surface=Redds.surfaceY(s.level,bed);
            if(surface>=0) {
                var way=Redds.downstream(s.level,surface,bed.getX(),bed.getZ());
                if(way!=null) {dx=way[0]*CURRENT;dz=way[1]*CURRENT;}
            }
            throwing.add(new Throw(fish.getX(),bed.getY()+1,fish.getZ(),dx,dz));
        }
        HEARD.clear();WHEN.clear();
        return throwing.size()*AirThrows.CUT;
    }

    @Override public void emit(Air.State s,double share) {
        if(throwing.isEmpty()||share<=0) return;
        var random=s.random;
        double each=share/throwing.size();
        for(var thrown:throwing) {
            int count=Air.count(s,each);
            if(!Air.inSight(s,thrown.x(),thrown.bedTop(),thrown.z())) continue;
            for(int i=0;i<count;i++) {
                double x=thrown.x()+(random.nextDouble()-.5)*1.0,z=thrown.z()+(random.nextDouble()-.5)*1.0;
                double y=thrown.bedTop()+.06+random.nextDouble()*.3;
                if(!s.inWater(x,y,z)) continue;
                if(i%3==2) {
                    // A stone kicked up off the bed by the tail, falling straight back. Born right on the bed: a grain
                    // takes the colour of the block a fifth of a block under it, and higher up that block is water.
                    Air.draw(s,AtmosphereContent.STEP_GRAIN,x,thrown.bedTop()+.05+random.nextDouble()*.1,z,(random.nextDouble()-.5)*.06,KICK*(.6+random.nextDouble()*.5),
                            (random.nextDouble()-.5)*.06);
                    continue;
                }
                // The silt: lifted a hand's breadth and taken off downstream.
                Air.draw(s,AtmosphereContent.SILT,x,y,z,thrown.dx()*(.7+random.nextDouble()*.6)+(random.nextDouble()-.5)*.01,
                        .010+random.nextDouble()*.018,thrown.dz()*(.7+random.nextDouble()*.6)+(random.nextDouble()-.5)*.01);
            }
        }
    }
}
