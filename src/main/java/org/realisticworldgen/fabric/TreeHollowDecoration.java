package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.wood.HollowTable;
import org.realisticworldgen.fabric.wood.Hollows;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;
import org.realisticworldgen.fabric.wood.Wood;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.TreeHollows;

/** R303. Puts the hollows and the dead standing trunks the model says a wood has INTO the trees the wood actually grew.
 *
 *  It runs after every vanilla feature, because the trees it cuts into are vanilla's: an old oak wood's oaks are laid by
 *  the biome's own tree feature and this mod does not plant them. So it reads the chunk as built -- trunks off the heightmap, walked down to
 *  the ground they stand on -- and changes a few blocks of it, which is the only honest way to put a hole in a tree
 *  somebody else grew.
 *
 *  <h2>How many, and where</h2>
 *  One question of the model a chunk, at its middle: {@link TreeHollows#rate}, which is zero outside a wood and rises with
 *  the stand's age, its wetness and its leaf. The chunk carries that rate times {@link TreeHollows#HOLLOWS_PER_CHUNK}
 *  hollows and times {@link TreeHollows#SNAGS_PER_CHUNK} snags, with a small rise in opted-in old-growth cores. A
 *  chunk outside a wood costs one column read and nothing else.
 *
 *  <h2>What a hollow holds when the world is made</h2>
 *  Something lives in it, or has, or the tree has filled it. In a nut wood a squirrel has stocked a share of them (R306)
 *  -- acorns, or in a spruce its cones or berries; in a dead wood a share are last year's woodpecker nests, lined with
 *  chips (R307); a share hold what the tree itself drops or grows (a birch's catkins, a wet wood's moss, a cherry's
 *  petals: {@link Wood#litter()}); and the rest stand empty, waiting for a tenant. Each is cut in the wood of the trunk
 *  it is in. Nothing is spawned here: the animals are
 *  placed by their own rules and find the hollows the way they would find one a player cut.
 *
 *  <h2>A snag</h2>
 *  A dead standing trunk is built on open forest floor: the stand's own wood, four to nine blocks of it, its crown gone
 *  and its top broken, its bark coming away in patches, a stub where a limb snapped off, and one or two holes in it -- a
 *  rot hole low down where the heart has gone, and higher up the round hole a woodpecker cut. A snag is the tree a
 *  woodpecker drums on and the tree its hollows come from, so every one of them is a place something lives.
 *
 *  Every write is inside the chunk's own sixteen columns, so chunk order cannot change what a wood looks like. */
final class TreeHollowDecoration {
    private TreeHollowDecoration() {}

    /** What was placed, for a test or a report. */
    private static final boolean SMOKE=!System.getProperty("realistic_worldgen.smoke","").isBlank();
    record Placed(int hollows,int snags) {}

    /** R303. WHAT THIS RUN HAS ACTUALLY CUT: chunks the rule said were dead wood, and the hollows and snags placed in them.
     *  The census's count is the rule's ceiling -- a hollow needs a trunk the biome's own trees grew -- and this is the
     *  number a running game reached, logged when a server has finished preparing its spawn. */
    static final java.util.concurrent.atomic.AtomicLong DEAD_CHUNKS=new java.util.concurrent.atomic.AtomicLong(),
            HOLLOWS=new java.util.concurrent.atomic.AtomicLong(),SNAGS=new java.util.concurrent.atomic.AtomicLong(),
            EXPECTED=new java.util.concurrent.atomic.AtomicLong();
    /** THE DENOMINATOR: standing trunks (a column whose highest wood is a log of a wood this rule knows) in every chunk
     *  this rule was asked about, and in the chunks of dead wood alone. Counted so a census can say hollows and snags per
     *  thousand trees, which is what a player walking a wood sees, rather than per chunk, which nobody sees. Every chunk's
     *  trunks are counted only in a smoke run: a player's game pays for the dead wood's own scan and nothing more. */
    static final java.util.concurrent.atomic.AtomicLong TREES=new java.util.concurrent.atomic.AtomicLong(),
            DEAD_TREES=new java.util.concurrent.atomic.AtomicLong();
    /** Every hollow cut, by the wood it was cut in and by what it was made holding: the proof that each tree's hollows
     *  are in that tree and hold that tree's things, which a count alone cannot give. */
    static final java.util.concurrent.ConcurrentSkipListMap<String,java.util.concurrent.atomic.LongAdder> BY_WOOD=
            new java.util.concurrent.ConcurrentSkipListMap<>(),BY_CONTENT=new java.util.concurrent.ConcurrentSkipListMap<>();
    private static void counted(BlockState hollow) {
        BY_WOOD.computeIfAbsent(hollow.getValue(TreeHollowBlock.WOOD).getSerializedName(),k->new java.util.concurrent.atomic.LongAdder()).increment();
        BY_CONTENT.computeIfAbsent(hollow.getValue(TreeHollowBlock.WOOD).getSerializedName()+" "
                +hollow.getValue(TreeHollowBlock.HELD).getSerializedName(),k->new java.util.concurrent.atomic.LongAdder()).increment();
    }
    static String tally() {
        long trees=TREES.get(),dead=DEAD_TREES.get();
        return String.format(java.util.Locale.ROOT,"%d chunks of dead wood decorated; %d hollows cut into trunks of the %d "
                        +"the rule allowed them, and %d snags standing. Trees: %d trunks in the dead wood (%.1f hollows and %.1f "
                        +"snags per 1000), %d in every chunk counted (%.1f and %.1f per 1000), and %d wild bees' nests. By wood: %s. By wood and content: %s",
                DEAD_CHUNKS.get(),HOLLOWS.get(),EXPECTED.get(),SNAGS.get(),dead,per(HOLLOWS.get(),dead),per(SNAGS.get(),dead),
                trees,per(HOLLOWS.get(),trees),per(SNAGS.get(),trees),BEES.get(),BY_WOOD,BY_CONTENT);
    }
    private static double per(long count,long trees) {return trees<=0?0:1000.0*count/trees;}
    /** The standing trunks in a chunk, for the census. */
    private static int trunks(ChunkAccess chunk,int minX,int minZ) {
        var cursor=new BlockPos.MutableBlockPos();
        int n=0;
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) if(trunkIn(chunk,cursor,minX+dx,minZ+dz,minX,minZ)!=null) n++;
        return n;
    }

    /** How far up a trunk a hollow is carried past its first pick, to find a face that is not under water or boxed in. */
    static final int CLIMB=4;
    /** How many columns a chunk tries for room to stand a snag in before it gives up. */
    static final int TRIES=24;
    /** How far a snag stands from the nearest living trunk: far enough that it is a tree of its own. */
    static final int SNAG_CLEAR=2;
    /** The bark a snag has lost, as a chance per block, and the chance of a broken limb. A snag keeps most of its bark
     *  below its broken top: the first snags lost .42 of it a block and read, from play, as stripped trees. */
    static final double BARE=.26,STUB=.45;
    /** ASKED FOR FROM PLAY: "the dead tree trunks standing lets have the chance of a bee nest on them. we could also
     *  have a bee nest in the hollows too."
     *
     *  IT IS VANILLA'S OWN BLOCK, and that is the whole point: a bee nest this mod drew itself would be a picture of a
     *  bee nest, and what was asked for is that "bees behave normally". So a share of the holes this pass would have
     *  cut become {@code minecraft:bee_nest} instead -- a wild colony took the cavity, which is exactly how a bees'
     *  nest in a wood comes about -- facing the way the hole would have faced, with three bees already in it, and from
     *  there the game's own rules have it: the bees fly out and pollinate, the honey level fills, and shears or a
     *  bottle take it.
     *
     *  A hollow in twenty-five, and a snag in four. At {@link TreeHollows#HOLLOWS_PER_CHUNK} that is a bees' cavity
     *  about every thirty-six chunks of old wood, and because a snag is itself rare the bee snag is the rarer of the
     *  two: something a player finds by walking a wood, not a thing every tree has. */
    static final double BEES_IN_HOLLOW=.04,BEES_ON_SNAG=.25;
    /** How many bees are in one when the world is made: vanilla's own tree decorator puts two or three in. */
    static final int BEES_LEAST=2,BEES_MORE=2;
    /** The bees' nests this run has laid, for the census line. */
    static final java.util.concurrent.atomic.AtomicLong BEES=new java.util.concurrent.atomic.AtomicLong();

    enum Snag { NONE, ORDINARY, OLD_GROWTH }

    // SV-D1. Keep the second draw in the chunk stream. A bonus can only take an old miss.
    static Snag snagRoll(boolean enabled,Ecoregions.Region region,double rate,double draw) {
        if(draw<rate*TreeHollows.SNAGS_PER_CHUNK) return Snag.ORDINARY;
        if(!enabled||region.maturity()<=.60||
                (region.zone()!=Ecoregions.Zone.COOL_OLD_GROWTH&&region.zone()!=Ecoregions.Zone.BOREAL_OLD_GROWTH))
            return Snag.NONE;
        double t=Math.min(1,(region.maturity()-.60)/.30);
        double chance=rate*(TreeHollows.SNAGS_PER_CHUNK+.07*t*t*(3-2*t));
        return draw<Math.min(.10,chance)?Snag.OLD_GROWTH:Snag.NONE;
    }

    static boolean coreBiome(Ecoregions.Zone zone,ResourceKey<Biome> biome) {
        return switch(zone) {
            case COOL_OLD_GROWTH -> biome==Biomes.OLD_GROWTH_BIRCH_FOREST||biome==Biomes.DARK_FOREST;
            case BOREAL_OLD_GROWTH -> biome==Biomes.OLD_GROWTH_PINE_TAIGA||biome==Biomes.OLD_GROWTH_SPRUCE_TAIGA;
            default -> false;
        };
    }

    static Placed place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,boolean oldGrowthSnags) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        int mx=minX+8,mz=minZ+8;
        // The census's denominator, in a smoke run only: every chunk's trunks, dead wood or not.
        if(SMOKE) TREES.addAndGet(trunks(chunk,minX,minZ));
        var column=model.column(mx,mz);
        if(column.height()<=model.config.seaLevel()) return new Placed(0,0);
        var region=model.ecoregions().at(mx,mz,column);
        double rate=TreeHollows.rate(region,column.moisture());
        if(rate<=0) return new Placed(0,0);
        var random=RandomSource.create(model.seed^minX*0x9E3779B97F4A7C15L^minZ*0xC2B2AE3D27D4EB4FL^0x7A11E5L);
        boolean nuts=TreeHollows.nutWood(region);
        var nesting=new Nesting(model,region.band());
        int hollows=count(rate*TreeHollows.HOLLOWS_PER_CHUNK,random);
        Snag snag=snagRoll(oldGrowthSnags,region,rate,random.nextDouble());
        int placedHollows=0,placedSnags=0;
        Wood stand=null;
        var cursor=new BlockPos.MutableBlockPos();
        // EVERY trunk in the chunk, in an order the chunk's own seed shuffles. The first version probed twenty-four random
        // columns for one, and a server run at seed 847 showed what that cost: a wood is a trunk in every twenty or thirty
        // columns, so the probes found one in a chunk about as often as not, and 7 hollows were cut of the 69 the rule
        // allowed. Reading the heightmap of all 256 columns is two lookups a column, in a chunk that has just grown a wood.
        var trunks=new java.util.ArrayList<BlockPos>();
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            var trunk=trunkIn(chunk,cursor,minX+dx,minZ+dz,minX,minZ);
            if(trunk!=null) trunks.add(trunk);
        }
        DEAD_TREES.addAndGet(trunks.size());
        // Shuffled only where a hollow is due, so a chunk with none spends no draws and its snags are where they were.
        if(hollows>0) for(int i=trunks.size()-1;i>0;i--) java.util.Collections.swap(trunks,i,random.nextInt(i+1));
        for(var trunk:trunks) {
            if(placedHollows>=hollows) break;
            var base=Hollows.base(level,trunk);
            if(base==null) continue;
            int tall=Hollows.height(level,base);
            if(tall<Hollows.TRUNK_LEAST+1) continue;
            if(stand==null&&Wood.of(level.getBlockState(base))!=null) stand=Wood.of(level.getBlockState(base)).tree();
            var at=base.above(1+random.nextInt(Math.min(3,tall-2)));
            // Up the trunk to the first block with room in front of it, a few at most: a mangrove stands in water, and a hole is cut above it, not given up on. No draw is spent here,
            // so the chunk's sequence of numbers is the same whichever trunk this is.
            for(int up=0;up<CLIMB&&!Hollows.boreable(level,at)&&at.getY()-base.getY()<tall-2;up++) at=at.above();
            if(!Hollows.boreable(level,at)) continue;
            var face=Hollows.openFace(level,at);
            // A wild colony took this cavity before anything else could: vanilla's own bee nest, facing the way the
            // hole would have faced. It counts as a hollow placed, because it is one of the holes this wood had.
            if(random.nextDouble()<BEES_IN_HOLLOW&&bees(level,at,face,random)) {placedHollows++;continue;}
            var hollow=hollowOf(level.getBlockState(at),face,content(random,nuts,Wood.of(level.getBlockState(at)),false,column.moisture()),nesting,at);
            if(hollow==null) continue;
            level.setBlock(at,hollow,2);
            counted(hollow);
            placedHollows++;
        }
        // A bonus needs an actual wood. Never broaden the baseline footprint on a structure or during retrogen.
        boolean bonus=snag==Snag.OLD_GROWTH;
        if(bonus&&(trunks.isEmpty()||chunk.isUpgrading()||!chunk.getAllStarts().isEmpty()
                ||!chunk.getAllReferences().isEmpty()||Double.isFinite(column.water())&&column.water()>column.height()))
            snag=Snag.NONE;
        for(int t=0;t<TRIES&&snag!=Snag.NONE&&placedSnags==0;t++) {
            int x=minX+2+random.nextInt(12),z=minZ+2+random.nextInt(12);
            if(snag(level,chunk,cursor,x,z,minX,minZ,stand!=null?stand:standOf(region),nuts,column.moisture(),
                    nesting,random,bonus?region.zone():null)) placedSnags++;
        }
        EXPECTED.addAndGet(hollows);HOLLOWS.addAndGet(placedHollows);SNAGS.addAndGet(placedSnags);
        // Logged at every doubling past 256 chunks of dead wood: a handful of lines in a long session, and the number a
        // player -- or a server run -- can read back to see the game cutting hollows rather than the census predicting it.
        long decorated=DEAD_CHUNKS.incrementAndGet();
        if(decorated>=256&&Long.bitCount(decorated)==1) RealisticWorldgen.LOGGER.info("Tree hollows so far: {}",tally());
        return new Placed(placedHollows,placedSnags);
    }
    private static int count(double expected,RandomSource random) {
        int whole=(int)Math.floor(expected);
        return whole+(random.nextDouble()<expected-whole?1:0);
    }

    /** The top of a standing trunk in a column of this chunk, or null. The heightmap without leaves stops at the top of
     *  the highest wood, so a column that has a tree in it starts on its trunk. */
    static BlockPos trunkIn(ChunkAccess chunk,BlockPos.MutableBlockPos cursor,int x,int z,int minX,int minZ) {
        int top=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x-minX,z-minZ);
        cursor.set(x,top,z);
        var state=chunk.getBlockState(cursor);
        if(!Hollows.trunk(state)||Wood.of(state)==null) return null;
        return cursor.immutable();
    }

    /** What a hollow holds when the world is made: ONE draw from the one table ({@link HollowTable}), which reads the
     *  hole -- a rot hole low on a living trunk or a woodpecker's hole high on a snag -- its wood, whether the wood
     *  feeds a squirrel, and how wet it is. */
    static TreeHollowBlock.Held content(RandomSource random,boolean nutWood,Wood wood,boolean high,double wet) {
        var held=HollowTable.pick(random,new HollowTable.Where(wood==null?Wood.OAK:wood,nutWood,high,wet));
        return !SupplementalSpawns.custom()&&held.eggs()>0?held.withEggs(0):held;
    }

    /** BN-13. WHERE A CLUTCH IS LAID, for deciding whose it is: the model (open water within a wood duck's reach) and the
     *  band of the stand (robin in the cool temperate wood, hummingbird in the warm and the tropical). Reads the model only
     *  for a woven clutch, draws nothing. */
    record Nesting(PlanetModel model,int band) {
        Species species(Held held,BlockPos at) {
            if(held==null||!held.woven()||held.eggs()<=0) return Species.WOODPECKER;
            boolean water=TreeHollows.waterNear(model,at.getX(),at.getZ(),HollowTable.DUCK_WATER);
            return HollowTable.clutchSpecies(held,band,water,BirdNestDecoration::exists);
        }
    }
    /** The hollow cut into this trunk holding this: a woven clutch belongs to the bird the wood breeds (see
     *  {@link HollowTable#clutchSpecies}), a hummingbird's is two eggs at most, every other content is a woodpecker's
     *  default as before. Null if the block is not a log this class knows. */
    static BlockState hollowOf(BlockState log,Direction face,Held held,Nesting nesting,BlockPos at) {
        var species=nesting.species(held,at);
        return TreeHollowBlock.of(log,face,HollowTable.sized(held,species),species);
    }

    /** The wood a snag stands in when no tree in the chunk has said: the band's own trees. */
    static Wood standOf(Ecoregions.Region region) {
        return switch(region.band()) {
            case 1->Wood.SPRUCE;
            case 3->region.flavour()>.25?Wood.ACACIA:Wood.OAK;
            case 4->Wood.JUNGLE;
            default->region.flavour()<-.15?Wood.BIRCH:Wood.OAK;
        };
    }

    /** Builds one dead standing trunk on open forest floor, if there is room for one here. */
    private static boolean snag(WorldGenLevel level,ChunkAccess chunk,BlockPos.MutableBlockPos cursor,int x,int z,
                                int minX,int minZ,Wood wood,boolean nuts,double wet,Nesting nesting,RandomSource random,
                                Ecoregions.Zone bonusZone) {
        // A chunk's heightmap answers with the highest block itself, which on open forest floor is the ground.
        int ground=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x-minX,z-minZ);
        cursor.set(x,ground,z);
        var floor=chunk.getBlockState(cursor);
        // Soil a tree stands in. On 26.3 #dirt does NOT carry grass -- #substrate_overworld does -- and the first version
        // asked #dirt alone, so a snag could stand only on podzol and coarse dirt: the server run found 2 in 94 chunks.
        if(!(floor.is(BlockTags.SUBSTRATE_OVERWORLD)||floor.is(BlockTags.DIRT))||!floor.isFaceSturdy(level,cursor,Direction.UP))
            return false;
        if(bonusZone!=null&&(!floor.getFluidState().isEmpty()
                ||!coreBiome(bonusZone,chunk.getBiome(x,ground,z).unwrapKey().orElse(null)))) return false;
        int tall=4+random.nextInt(6);
        if(ground+tall>level.getMaxY()) return false;
        // Clear of the living trunks: none within a couple of blocks. Its own column may run up through a neighbour's
        // leaves, because a snag is a dead tree standing IN the wood, its dead top among the living crowns.
        for(int dx=-SNAG_CLEAR;dx<=SNAG_CLEAR;dx++) for(int dz=-SNAG_CLEAR;dz<=SNAG_CLEAR;dz++) for(int dy=1;dy<=tall;dy++) {
            cursor.set(x+dx,ground+dy,z+dz);
            var state=level.getBlockState(cursor);
            if(state.is(BlockTags.LOGS)) return false;
            if(dx==0&&dz==0) {
                if(!NestPlacement.open(level,cursor,state,true)) return false;
            }
        }
        var log=wood.log().defaultBlockState();
        var bare=wood.stripped().defaultBlockState();
        for(int dy=1;dy<=tall;dy++) {
            cursor.set(x,ground+dy,z);
            // The bark goes first where the tree has been dead longest, which is its top, and it comes away in patches.
            boolean stripped=dy==tall||random.nextDouble()<BARE*(.5+dy/(double)tall);
            level.setBlock(cursor,stripped?bare:log,2);
        }
        // A limb that broke off, leaving a stub: a short length of wood lying out from the trunk.
        if(random.nextDouble()<STUB&&tall>=5) {
            var side=Direction.Plane.HORIZONTAL.getRandomDirection(random);
            cursor.set(x+side.getStepX(),ground+3+random.nextInt(tall-4),z+side.getStepZ());
            if(level.getBlockState(cursor).isAir())
                level.setBlock(cursor,(random.nextBoolean()?bare:log).setValue(RotatedPillarBlock.AXIS,side.getAxis()),2);
        }
        // The holes: a rot hole low where the heart has gone, and on a tall snag the woodpecker's hole near the top.
        hole(level,cursor.set(x,ground+2,z).immutable(),nuts,false,wet,nesting,random);
        if(tall>=6) hole(level,new BlockPos(x,ground+tall-2,z),nuts,true,wet,nesting,random);
        // AND THE BEES. A dead standing trunk with the heart gone out of it is the classic wild bees' tree: dry, hollow
        // and warm, with a way in a squirrel cannot widen. It goes at mid height, above the rot hole and below the
        // broken top, on whichever side has air in front of it.
        if(tall>=5&&random.nextDouble()<BEES_ON_SNAG) {
            var at=new BlockPos(x,ground+3+random.nextInt(Math.max(1,tall-4)),z);
            if(Hollows.boreable(level,at)) bees(level,at,Hollows.openFace(level,at),random);
        }
        return true;
    }
    private static void hole(WorldGenLevel level,BlockPos at,boolean nuts,boolean high,double wet,Nesting nesting,RandomSource random) {
        if(!Hollows.boreable(level,at)) return;
        var state=level.getBlockState(at);
        var hollow=hollowOf(state,Hollows.openFace(level,at),content(random,nuts,Wood.of(state),high,wet),nesting,at);
        if(hollow!=null) {level.setBlock(at,hollow,2);counted(hollow);}
    }
    /** R303, from play. A WILD BEES' NEST IN A TRUNK: vanilla's own block, facing out of the wood, with a colony
     *  already in it in custom spawn mode. The block, the block entity, the occupants and
     *  everything that happens afterwards are the game's, which is what "so bees behave normally" asks for. Returns
     *  whether one went in.
     *
     *  The bees are stored the way vanilla's own tree decorator stores them, each with a random head start inside, so a
     *  chunk that loads at dawn does not empty every nest in it on the same tick. */
    static boolean bees(WorldGenLevel level,BlockPos at,Direction face,RandomSource random) {
        if(!level.setBlock(at,Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.FACING,face),2)) return false;
        if(level.getBlockEntity(at) instanceof BeehiveBlockEntity hive)
            seedBees(random,ticks->hive.storeBee(BeehiveBlockEntity.Occupant.create(ticks)));
        BEES.incrementAndGet();
        return true;
    }

    static void seedBees(RandomSource random,java.util.function.IntConsumer store) {
        int n=BEES_LEAST+random.nextInt(BEES_MORE);
        for(int i=0;i<n;i++) {
            // Keep the decoration stream identical for the rest of the wood in both modes.
            int ticks=random.nextInt(599);
            if(SupplementalSpawns.custom()) store.accept(ticks);
        }
    }

    /** Whether a block is a trunk this decoration would cut into, for the in-memory test. */
    static boolean cuttable(BlockState state) {return Hollows.trunk(state)&&Wood.of(state)!=null;}
}
