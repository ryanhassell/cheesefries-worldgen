package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Fynbos;

/** R392. The fynbos age and regrowth rules, written once against a small view of the world ({@link Ground}) rather than
 *  against a server level. Registered block ticks use the growth methods through {@link #level}; historical fixtures
 *  can still exercise the retired burn arithmetic directly, but no runtime block tick calls {@link #burn} or
 *  {@link #spread}.
 *
 *  The legacy burn model and the active regrowth model remain together here: what a modeled burn left
 *  ({@link #burn}), how the front moves and where it has to stop ({@link #spread}), what fuel will carry a strike
 *  ({@link #carries}), and the regrowth -- a burl sprouting, ash weathering into seedlings, a plant ageing, a stand
 *  thickening, a protea putting up its head and then going leggy ({@link #rootstock}, {@link #ash}, {@link #plant},
 *  {@link #protea}). No state is kept anywhere: every rule reads the blocks and writes the blocks. */
public final class FynbosCycle {
    private FynbosCycle() {}

    /** One random tick in this many takes a restio or an erica from young to mature, and from mature to overgrown. At
     *  vanilla's rate a block sees some five hundred random ticks a game year, so a burn is young for a year or two and
     *  mature for five or so before it starts to go over. The second step is three times the first, because that is the
     *  shape of the real thing -- two or three years of open flowering ground, a decade of closed stand, and then the
     *  long decline -- and because with one rate for both, measured in FynbosCycleTests, a burnt patch was already
     *  mostly overgrown by the time it had finished being young, and the stage R392 calls mature was a moment. */
    public static final int GROW_ODDS=900,OLD_ODDS=2700;
    /** One random tick in this many puts a seedling on a clear column beside a grown plant. */
    public static final int SPREAD_ODDS=620;
    /** One random tick in this many lays litter beside an overgrown plant. */
    public static final int LITTER_ODDS=1500;
    /** One random tick in this many puts new growth on a burl. Fast: a fynbos sprouter is green again within weeks of
     *  a burn, which is the single most surprising thing about the place. */
    public static final int SPROUT_ODDS=42;
    /** One random tick in this many takes a layer of ash off. At vanilla's rate a three-layer burn is bare ground
     *  again after something like a season of game time. */
    public static final int WEATHER_ODDS=46;
    /** Of the columns whose last layer of ash weathers away, this share come up as a seedling: the seed the fire
     *  opened, which is the only moment a fynbos seed germinates. */
    public static final double SEED_SHARE=.34;
    /** Of those seedlings, this share are proteas. A protea is a SEEDER -- killed outright by the fire, it comes back
     *  only from the seed its cones let go in the heat -- so this is the one way a protea returns to burnt ground. A
     *  first version had no such line, and a burnt mature patch could never again carry a protea: the stage it grew
     *  back into was a restio flat with no heads standing out of it, which is not a stage R392 names. */
    public static final double PROTEA_SEED=.09;
    /** One random tick in this many puts a flowering head on a protea seedling, and lifts a flowering protea's head onto
     *  a bare stem. Slower than the ground layer, because a protea takes years to flower and decades to go leggy. */
    public static final int HEAD_ODDS=1400,LIFT_ODDS=2600;
    /** Ticks a column burns before the flame passes on and goes out. About two seconds, so a fire front crosses a
     *  sixty-block patch in a couple of minutes: long enough to watch and short enough to outrun. */
    public static final int BURN_TICKS=38;
    /** Blocks up and down a neighbouring column the fire looks for fuel: a shrubland is not level, and a fire that
     *  could not step up a bank would stop at every furrow. */
    public static final int STEP=1;

    /** What the cycle needs of the world. */
    public interface Ground {
        BlockState get(BlockPos pos);
        void set(BlockPos pos,BlockState state);
        /** Whether anything may be lit or written at a position: loaded, and within vanilla's fire radius of a player. */
        boolean open(BlockPos pos);
        /** Whether a block could stand at a position. */
        boolean survives(BlockState state,BlockPos pos);
        void schedule(BlockPos pos,Block block,int ticks);
        /** The rule's fire patch at a column, and whether the rule says the column is fynbos. */
        long patch(int x,int z);
        boolean shrubland(int x,int z);
    }

    /** A server level as the cycle's ground, or null where the level is not one of the mod's planets. */
    public static Ground level(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return null;
        var rule=Fynbos.of(generator.model());
        return new Ground() {
            @Override public BlockState get(BlockPos pos) {return level.getBlockState(pos);}
            @Override public void set(BlockPos pos,BlockState state) {
                // A plant burnt off a stream's bank is not taken out from under the water it held back (RunningWater).
                if(state.isAir()&&RunningWater.releases(level,pos)) return;
                level.setBlock(pos,state,Block.UPDATE_ALL);
            }
            @Override public boolean open(BlockPos pos) {return level.isLoaded(pos)&&level.canSpreadFireAround(pos);}
            @Override public boolean survives(BlockState state,BlockPos pos) {return state.canSurvive(level,pos);}
            @Override public void schedule(BlockPos pos,Block block,int ticks) {level.scheduleTick(pos,block,ticks);}
            @Override public long patch(int x,int z) {return rule.patch(x,z);}
            @Override public boolean shrubland(int x,int z) {return rule.fynbos(x,z);}
        };
    }

    // ---- the fire ----

    /** Whether the plant at a block is fuel that will carry a strike. A stand at age 0 is green, low and half bare sand
     *  and does not burn, and a protea that has not yet put up its head is a seedling: that is the fire-return interval,
     *  read off the block, so ground that burnt recently cannot burn again until it has grown back and the mosaic keeps
     *  its ages apart instead of collapsing to one. */
    public static boolean carries(BlockState state,BlockState above) {
        if(state.getBlock() instanceof FynbosPlantBlock) return state.getValue(FynbosPlantBlock.AGE)>=1;
        if(state.getBlock() instanceof ProteaBlock) return state.getValue(ProteaBlock.PART)==ProteaBlock.Part.BASE&&above.getBlock() instanceof ProteaBlock;
        return false;
    }

    /** Sets one column alight: takes the plant off it, leaves what that plant leaves, and puts burning ash down or, for a
     *  sprouter, its rootstock. Returns false where there was nothing here this fire will burn -- which is everything that
     *  is not this biome's own plants, the litter and grass among them, or the dead wood of an old stand. */
    public static boolean burn(Ground ground,BlockPos pos) {
        if(!ground.open(pos)) return false;
        var state=ground.get(pos);
        int layers;
        boolean sprouter=false;
        if(state.getBlock() instanceof FynbosPlantBlock plant) {
            sprouter=plant.sprouter;
            // An old stand has more to burn than a young one, so it leaves more ash: the fuel load, made visible.
            layers=1+state.getValue(FynbosPlantBlock.AGE);
        } else if(state.getBlock() instanceof ProteaBlock) {
            if(state.getValue(ProteaBlock.PART)!=ProteaBlock.Part.BASE) return false;
            // The whole plant, base to head: a protea is killed outright and comes back only from seed.
            for(int i=1;i<=2;i++) {
                var above=pos.above(i);
                if(ground.get(above).getBlock()==state.getBlock()) ground.set(above,Blocks.AIR.defaultBlockState());
            }
            layers=3;
        } else if(state.is(Blocks.LEAF_LITTER)||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.DEAD_BUSH)) layers=1;
        else return false;
        if(sprouter) {
            // The burl survives underground; everything over it is gone. It carries the front on as a burning column
            // does -- or a patch thick with ericas, which leave no ash, would stop a fire dead in its best fuel.
            int kind=state.hasProperty(EricaBlock.KIND)?state.getValue(EricaBlock.KIND):0;
            ground.set(pos,FynbosContent.ROOTSTOCK.defaultBlockState().setValue(EricaBlock.KIND,kind));
            ground.schedule(pos,FynbosContent.ROOTSTOCK,BURN_TICKS);
            return true;
        }
        var ash=FynbosContent.ASH.defaultBlockState()
                .setValue(FynbosAshBlock.LAYERS,Math.min(3,layers)).setValue(FynbosAshBlock.BURNING,true);
        if(!ground.survives(ash,pos)) {ground.set(pos,Blocks.AIR.defaultBlockState());return false;}
        ground.set(pos,ash);
        ground.schedule(pos,FynbosContent.ASH,BURN_TICKS);
        return true;
    }

    /** The front, one step: everything burnable in the eight columns round this one that is fynbos and in the SAME fire
     *  patch. The patch test is asked before anything is read or written, which is what makes a patch a firebreak. */
    public static int spread(Ground ground,BlockPos from,RandomSource random) {
        long patch=ground.patch(from.getX(),from.getZ());
        int lit=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            // A diagonal catches less often than a side, which is what keeps a front from being a growing square.
            if(dx!=0&&dz!=0&&random.nextInt(3)==0) continue;
            int x=from.getX()+dx,z=from.getZ()+dz;
            if(ground.patch(x,z)!=patch) continue;
            if(!ground.shrubland(x,z)) continue;
            for(int dy=STEP;dy>=-STEP;dy--) {
                var at=new BlockPos(x,from.getY()+dy,z);
                if(!ground.open(at)) break;
                if(burn(ground,at)) {lit++;break;}
            }
        }
        return lit;
    }

    // ---- the regrowth ----

    /** A restio's or an erica's random tick after the strike has been asked: age, spread, shed litter. */
    public static void plant(Ground ground,BlockPos pos,BlockState state,RandomSource random) {
        int age=state.getValue(FynbosPlantBlock.AGE);
        if(age<FynbosPlantBlock.OLDEST&&random.nextInt(age==0?GROW_ODDS:OLD_ODDS)==0) {ground.set(pos,state.setValue(FynbosPlantBlock.AGE,age+1));return;}
        if(age>=1&&random.nextInt(SPREAD_ODDS)==0) {
            var at=pos.offset(random.nextInt(3)-1,random.nextInt(3)-1,random.nextInt(3)-1);
            if(at.equals(pos)||!ground.open(at)||!ground.get(at).isAir()) return;
            if(!ground.shrubland(at.getX(),at.getZ())) return;
            // The seed of THIS plant, so a heath spreads as its own kind and the species keep their clumps.
            var seedling=state.setValue(FynbosPlantBlock.AGE,0);
            if(ground.survives(seedling,at)) ground.set(at,seedling);
            return;
        }
        if(age>=FynbosPlantBlock.OLDEST&&random.nextInt(LITTER_ODDS)==0) {
            // An old restio sheds more than it rots: the fuel an unburnt fynbos piles up, and why the next fire is hotter.
            var at=pos.offset(random.nextInt(3)-1,0,random.nextInt(3)-1);
            if(at.equals(pos)||!ground.open(at)||!ground.get(at).isAir()) return;
            var litter=Blocks.LEAF_LITTER.defaultBlockState();
            if(ground.survives(litter,at)) ground.set(at,litter);
        }
    }

    /** A burl's random tick: new growth on top of it, an erica at age 0, and the burl stays under it for good. */
    public static void rootstock(Ground ground,BlockPos pos,RandomSource random) {
        if(random.nextInt(SPROUT_ODDS)!=0) return;
        var above=pos.above();
        if(!ground.open(above)||!ground.get(above).isAir()) return;
        var burl=ground.get(pos);
        int kind=burl.hasProperty(EricaBlock.KIND)?burl.getValue(EricaBlock.KIND):0;
        var shoot=FynbosContent.ERICA.defaultBlockState().setValue(FynbosPlantBlock.AGE,0).setValue(EricaBlock.KIND,kind);
        if(ground.survives(shoot,above)) ground.set(above,shoot);
    }

    /** Ash's random tick: a layer weathers off, and when the last one goes, the fire-opened seed germinates on a share
     *  of those columns -- a restio, an erica, or now and then a protea. */
    public static void ash(Ground ground,BlockPos pos,BlockState state,RandomSource random) {
        if(state.getValue(FynbosAshBlock.BURNING)) return;
        if(random.nextInt(WEATHER_ODDS)!=0) return;
        int layers=state.getValue(FynbosAshBlock.LAYERS);
        if(layers>1) {ground.set(pos,state.setValue(FynbosAshBlock.LAYERS,layers-1));return;}
        var air=Blocks.AIR.defaultBlockState();
        if(random.nextDouble()<SEED_SHARE&&ground.shrubland(pos.getX(),pos.getZ())) {
            double kind=random.nextDouble();
            var seedling=kind<PROTEA_SEED?FynbosContent.PROTEA.defaultBlockState().setValue(ProteaBlock.PART,ProteaBlock.Part.BASE)
                    :kind<PROTEA_SEED+(1-PROTEA_SEED)*.5?FynbosContent.RESTIO.defaultBlockState().setValue(FynbosPlantBlock.AGE,0)
                    :FynbosContent.ERICA.defaultBlockState().setValue(FynbosPlantBlock.AGE,0).setValue(EricaBlock.KIND,random.nextInt(4));
            ground.set(pos,air);
            if(ground.survives(seedling,pos)) {ground.set(pos,seedling);return;}
        }
        ground.set(pos,air);
    }

    /** A protea base's random tick: a seedling puts up its flowering head, and a flowering plant, much later, lifts its
     *  head onto a bare stem. Two blocks is a mature protea and three is an old one, and nothing but the plant says which. */
    public static void protea(Ground ground,BlockPos pos,RandomSource random) {
        var above=pos.above();
        if(!ground.open(above)) return;
        var up=ground.get(above);
        var block=FynbosContent.PROTEA;
        if(up.isAir()) {
            if(random.nextInt(HEAD_ODDS)==0) ground.set(above,block.defaultBlockState().setValue(ProteaBlock.PART,ProteaBlock.Part.HEAD));
            return;
        }
        if(up.getBlock()!=block||up.getValue(ProteaBlock.PART)!=ProteaBlock.Part.HEAD) return;
        if(random.nextInt(LIFT_ODDS)!=0) return;
        var top=above.above();
        if(!ground.open(top)||!ground.get(top).isAir()) return;
        ground.set(above,block.defaultBlockState().setValue(ProteaBlock.PART,ProteaBlock.Part.STEM));
        ground.set(top,block.defaultBlockState().setValue(ProteaBlock.PART,ProteaBlock.Part.HEAD));
    }
}
