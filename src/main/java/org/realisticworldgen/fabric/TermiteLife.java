package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

/** R318, R274. THE RULES BY WHICH A MOUND HEALS AND REGROWS, over any block grid, so the game's random tick and a test run
 *  one set of rules: {@link TermiteScarBlock} and {@link TermiteCombBlock} are thin adapters over a {@code ServerLevel}.
 *
 *  <ol>
 *  <li>A SCAR carries clay into an air block that is inside the mound's cavity, from the back wall forwards
 *      ({@link #inside}); with none, it cures one step; cured, it becomes wall -- or nursery, see 3.</li>
 *  <li>A COMB seals a breach: with air against it, one random tick in {@link #SEAL_ODDS} lays a scar at REPAIR 0 in that
 *      air. About a game day after a hole opens, a fresh hole still shows its comb; leave any comb in a mound and it
 *      heals itself, and take every comb and the mound is dead clay for good.</li>
 *  <li>THE NURSERY REGROWS, UP TO A LIMIT. A scar that has cured, with the mound's own blocks on all six sides and fewer
 *      than {@link #COMB_ENOUGH} comb within {@link #COMB_REACH} blocks, becomes comb and not wall. A scar open to the
 *      air on any side, or beside a nursery that is still there, becomes wall: so feeding does not run a mound out of
 *      comb, and a worked mound cannot slowly turn into comb either.</li>
 *  </ol>
 *  Nothing here reads the planet model. The mound's family is the blocks of {@link #family} (wall, scar, comb and nest). */
public final class TermiteLife {
    private TermiteLife() {}
    /** A block grid with the flags {@code setBlock} takes, so a ServerLevel and an in-memory map both fit. */
    public interface Grid {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state,int flags);
    }
    /** What a tick did, so the block can make its sound. */
    enum Outcome {IDLE,FILLED,CURED,WALL,COMB,SEALED}

    /** One random tick in this many does anything at all, for a scar. */
    static final int WORK_ODDS=TermiteScarBlock.WORK_ODDS;
    /** One random tick in this many does anything, for a comb that has air against it: a breach seals in about a day. */
    static final int SEAL_ODDS=20;
    /** How many comb blocks within {@link #COMB_REACH} stop a cured scar becoming comb. */
    static final int COMB_ENOUGH=2;
    static final int COMB_REACH=2;

    /** The blocks that make up a mound's body, the nest (TM-5, design 3A.5) among them: without it a nest counts as a gap in
     *  {@link #inside} and lowers a neighbouring hole's enclosure count. The nest is not a comb: a comb's sealing on an air
     *  face would crust a nest's mouth, and the nest has no random tick, so nothing in {@link #scar} or {@link #comb} ever
     *  writes into the cell in front of its mouth unless {@link #inside} says that cell is a hole's own cavity. */
    public static boolean family(BlockState state) {
        return state.is(WorldgenContent.TERMITE_MOUND)||state.is(WorldgenContent.TERMITE_SCAR)||state.is(WorldgenContent.TERMITE_COMB)
                ||state.is(WorldgenContent.TERMITE_NEST);
    }

    /** Whether an air block is inside a mound's own cavity rather than in the open air beside it: counted from the blocks
     *  round it, {@link TermiteScarBlock#ENCLOSED} of six. */
    public static boolean inside(Grid g,int x,int y,int z) {
        int walls=0;
        for(var side:Direction.values())
            if(family(g.get(x+side.getStepX(),y+side.getStepY(),z+side.getStepZ()))) walls++;
        return walls>=TermiteScarBlock.ENCLOSED||walls==TermiteScarBlock.ENCLOSED-1&&family(g.get(x,y+1,z));
    }

    /** A scar's random tick. */
    static Outcome scar(Grid g,int x,int y,int z,BlockState state,RandomSource random) {
        if(random.nextInt(WORK_ODDS)!=0) return Outcome.IDLE;
        for(var side:Direction.values()) {
            int ax=x+side.getStepX(),ay=y+side.getStepY(),az=z+side.getStepZ();
            if(!g.get(ax,ay,az).isAir()||!inside(g,ax,ay,az)) continue;
            g.set(ax,ay,az,WorldgenContent.TERMITE_SCAR.defaultBlockState(),3);
            return Outcome.FILLED;
        }
        int repair=state.getValue(TermiteScarBlock.REPAIR);
        if(repair<TermiteScarBlock.CURED) {
            g.set(x,y,z,state.setValue(TermiteScarBlock.REPAIR,repair+1),2);
            return Outcome.CURED;
        }
        if(sealedAllRound(g,x,y,z)&&combNear(g,x,y,z)<COMB_ENOUGH) {
            g.set(x,y,z,WorldgenContent.TERMITE_COMB.defaultBlockState(),2);
            return Outcome.COMB;
        }
        g.set(x,y,z,WorldgenContent.TERMITE_MOUND.defaultBlockState(),2);
        return Outcome.WALL;
    }

    /** A comb's random tick: one in {@link #SEAL_ODDS} lays a scar at REPAIR 0 in an air face, the first found from a
     *  random side, so a comb with several breach faces seals them one by one. */
    static Outcome comb(Grid g,int x,int y,int z,RandomSource random) {
        if(random.nextInt(SEAL_ODDS)!=0) return Outcome.IDLE;
        int start=random.nextInt(6);
        for(int i=0;i<6;i++) {
            var side=Direction.values()[(start+i)%6];
            int ax=x+side.getStepX(),ay=y+side.getStepY(),az=z+side.getStepZ();
            if(!g.get(ax,ay,az).isAir()) continue;
            g.set(ax,ay,az,WorldgenContent.TERMITE_SCAR.defaultBlockState(),3);
            return Outcome.SEALED;
        }
        return Outcome.IDLE;
    }

    /** Whether the mound's own blocks stand on all six sides. */
    static boolean sealedAllRound(Grid g,int x,int y,int z) {
        for(var side:Direction.values())
            if(!family(g.get(x+side.getStepX(),y+side.getStepY(),z+side.getStepZ()))) return false;
        return true;
    }
    /** Comb blocks within {@link #COMB_REACH} of a cell, itself excluded. One bounded look, once per scar. */
    static int combNear(Grid g,int x,int y,int z) {
        int n=0;
        for(int dy=-COMB_REACH;dy<=COMB_REACH;dy++) for(int dz=-COMB_REACH;dz<=COMB_REACH;dz++) for(int dx=-COMB_REACH;dx<=COMB_REACH;dx++)
            if((dx|dy|dz)!=0&&g.get(x+dx,y+dy,z+dz).is(WorldgenContent.TERMITE_COMB)) n++;
        return n;
    }
}
