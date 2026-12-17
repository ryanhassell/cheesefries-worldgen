package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PlanetModel;

import java.util.concurrent.atomic.AtomicLong;

/** WHAT A DRY AND COLD PASS MAY READ, so the blocks it lays are the same whichever chunk the game generated first.
 *
 *  A chunk's feature pass may read the chunks round it, but what it finds there depends on how far each has got: a neighbour
 *  that has been carved and decorated shows other blocks than one that has not (a tree, a cave, the neighbour's own features
 *  spilled over the border). A pass that decided from them laid different blocks in the same chunk on different runs -- the
 *  varnish at one site came out 522 blocks and then 461. So the passes see the world through this view:
 *  <ul>
 *  <li>a column INSIDE the chunk is the chunk's own as to its BLOCKS ({@code inner}), and the model's as to its HEIGHTS;</li>
 *  <li>a column OUTSIDE it is the PLANET MODEL's, and nothing else: the top solid block {@code Sample.top(sea)}, the water the
 *      model holds over it (the sea to its level, a lake to its own), ice on the top of water whose biome is cold enough to
 *      freeze, air above. The model answers the same whenever it is asked;</li>
 *  <li>a WRITE outside the chunk is refused (and counted in {@link #OUTSIDE_WRITES}, which a test holds at zero), so no chunk
 *      leaves blocks in a neighbour for the neighbour to find or not.</li>
 *  </ul>
 *  The cost is that a decision at a chunk's edge is made on the model's shape of the next chunk and not its blocks: a cave
 *  mouth or a treetop over the border is not seen. That is the price of an answer that does not depend on the order. */
final class DryColdView implements DryColdDecoration.World {
    /** Writes the passes tried to make outside their chunk and were refused: zero, or a pass has a bug. */
    static final AtomicLong OUTSIDE_WRITES=new AtomicLong();

    private final PlanetModel model;
    private final int minX,minZ,sea;
    private final DryColdDecoration.World inner;
    private final java.util.function.BiPredicate<Integer,Integer> sandy;

    /** {@code sandy} says whether a column's biome lays sand as its surface (a desert, a beach), and MUST be a pure function of the planet (the
     *  biome source asked directly), never the level's zoomed biome, which reads chunks the region may not hold. */
    DryColdView(PlanetModel model,int minX,int minZ,DryColdDecoration.World inner,java.util.function.BiPredicate<Integer,Integer> sandy) {
        this.model=model;this.minX=minX;this.minZ=minZ;this.inner=inner;this.sandy=sandy;this.sea=model.config.seaLevel();
    }
    boolean inside(int x,int z) {return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16;}

    /** The top block of the water the model holds over this column, or {@link Integer#MIN_VALUE} where there is none: a lake
     *  to its own level, the sea to the sea's. */
    static int waterTop(PlanetModel.Sample s,int sea) {
        int ground=s.top(sea);
        if(Double.isFinite(s.water())&&s.water()>s.height()) return Math.max(ground,(int)Math.floor(s.water()));
        return ground<sea?sea:Integer.MIN_VALUE;
    }

    /** The top solid block of a column as the model has it: the ground, or the surface of the glacier ice standing on it
     *  ({@code Glaciers.At.surface}, which is what the glacier pass lays its top block at, and which is not the ground's height). */
    static int solidTop(PlanetModel model,PlanetModel.Sample s,int x,int z,int sea) {
        int ground=s.top(sea);
        var glaciers=model.glaciers();
        var a=glaciers==null?null:glaciers.at(x,z);
        return a!=null&&a.part()==org.realisticworldgen.planet.Glaciers.Part.ICE?Math.max(ground,(int)Math.floor(a.surface())):ground;
    }

    @Override public BlockState get(int x,int y,int z) {
        if(inside(x,z)) return inner.get(x,y,z);
        var s=model.column(x,z);
        if(y<=solidTop(model,s,x,z,sea)) return Blocks.STONE.defaultBlockState();
        int water=waterTop(s,sea);
        if(y>water) return Blocks.AIR.defaultBlockState();
        return y==water&&!inner.staysOpen(x,y,z)?Blocks.ICE.defaultBlockState():Blocks.WATER.defaultBlockState();
    }
    @Override public void set(int x,int y,int z,BlockState state) {
        if(inside(x,z)) inner.set(x,y,z,state);
        else OUTSIDE_WRITES.incrementAndGet();
    }
    /** The top of a column, INSIDE the chunk as well as outside it, is the model's: not the chunk's heightmaps, which a neighbour's
     *  features move (a mangrove's roots and a canopy spilled over the border raised a coast's heightmap in one run and not the
     *  next, and the beach rock on it came out 30 blocks and then 11). The block AT that height is still the chunk's own. */
    @Override public int top(int x,int z) {
        var s=model.column(x,z);
        return Math.max(solidTop(model,s,x,z,sea),waterTop(s,sea));
    }
    @Override public int floor(int x,int z) {return model.column(x,z).top(sea);}
    @Override public boolean staysOpen(int x,int y,int z) {return inner.staysOpen(x,y,z);}
    /** Whether the column's biome lays sand as its surface; the same answer in any chunk. */
    @Override public boolean sandy(int x,int z) {return sandy.test(x,z);}
    @Override public void scheduleBrinicle(int x,int y,int z,int delay) {
        if(inside(x,z)) inner.scheduleBrinicle(x,y,z,delay);
    }
    @Override public DryColdDecoration.Kinds kinds() {return inner.kinds();}
}
