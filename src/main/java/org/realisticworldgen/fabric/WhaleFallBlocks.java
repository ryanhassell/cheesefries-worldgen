package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.WhaleFalls;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** R319, R225, R293. THE WHALE FALL: the three blocks it is made of, the shape it is laid in, and the seam that puts
 *  the giant isopods on it.
 *
 *  <h2>One layout, two callers</h2>
 *  {@link #lay} is the only place that knows what a whale fall looks like, and both things that make one call it: the
 *  decorator, laying the falls {@link WhaleFalls} sited at worldgen, and {@link Whale#die}, laying the one a player
 *  just watched happen. That is deliberate -- a fall a player caused and a fall they found have to be the same object,
 *  or the ones they find read as scenery and the ones they cause read as a reward.
 *
 *  <h2>What lives on it</h2>
 *  Two animals that live nowhere else in this world: OSEDAX, the bone-eating worms, in red tufts on the bones of a fall
 *  that has been stripped ({@link BoneWormsBlock}), and the SEEP CLAMS in the sediment round an old one
 *  ({@link SeepClamsBlock}, {@link #clams}), which live on the sulfide the bones give off for decades.
 *
 *  <h2>The isopods</h2>
 *  R293's {@link org.realisticworldgen.fabric.mob.GatherGoal} asks {@link #nearestFall} for a fall within reach, so every
 *  giant isopod within reach of one converges on it and stays -- R319's "drawing the isopods (R293) and the scavengers of
 *  the deep for a long time".
 *
 *  The finder is arithmetic and not a block scan. Sited falls are a hash of the seed and a cell, so "is there a fall
 *  within sixteen blocks of here" is a handful of multiplies; falls made in play are kept in a small bounded list per
 *  level, because a body that has just landed is not in the hash. An isopod asks this at most once every twenty ticks
 *  and it never touches a chunk. */
public final class WhaleFallBlocks {
    private WhaleFallBlocks() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The body. Soft, dark, quick to break and worth nothing: R319's "whaling is not a use", written as a block. */
    public static final WhaleFallBlock WHALE_FALL=new WhaleFallBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("whale_fall")))
            .mapColor(MapColor.COLOR_GRAY).strength(.6F).sound(BlockSoundSets.SLIME_BLOCK)
            .lightLevel(state->1).randomTicks().pushReaction(PushReaction.POPPED));
    /** The skeleton. Harder than the flesh and the thing that stays. */
    public static final WhaleBoneBlock WHALE_BONE=new WhaleBoneBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("whale_bone")))
            .mapColor(MapColor.TERRACOTTA_WHITE).strength(1.8F).sound(BlockSoundSets.BONE_BLOCK).randomTicks());
    /** The clams in the sediment round an old fall ({@link SeepClamsBlock}). */
    public static final SeepClamsBlock SEEP_CLAMS=new SeepClamsBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("seep_clams")))
            .mapColor(MapColor.TERRACOTTA_WHITE).instabreak().noOcclusion().noCollision()
            .sound(BlockSoundSets.CORAL_BLOCK).pushReaction(PushReaction.POPPED));
    /** Osedax. The one block in this mod that can only exist in one kind of place. */
    public static final BoneWormsBlock BONE_WORMS=new BoneWormsBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bone_worms")))
            .mapColor(MapColor.COLOR_RED).instabreak().noOcclusion().noCollision()
            .lightLevel(state->2).sound(BlockSoundSets.WET_GRASS).pushReaction(PushReaction.POPPED));

    /** How many ribs a fall carries and how far apart they stand, and how much of the spine carries them: a whale's
     *  ribs are all in the front two thirds and the tail is bare vertebrae, which is what makes a skeleton read as a
     *  whale from above rather than as a fish bone. */
    public static final int RIB_EVERY=2;
    public static final double RIBBED=.62;

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("whale_fall"),WHALE_FALL);
        Registry.register(BuiltInRegistries.BLOCK,id("whale_bone"),WHALE_BONE);
        Registry.register(BuiltInRegistries.BLOCK,id("bone_worms"),BONE_WORMS);
        var bone=new BlockItem(WHALE_BONE,new net.minecraft.world.item.Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("whale_bone"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("whale_bone"),bone);
        var worms=new BlockItem(BONE_WORMS,new net.minecraft.world.item.Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("bone_worms"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("bone_worms"),worms);
        Registry.register(BuiltInRegistries.BLOCK,id("seep_clams"),SEEP_CLAMS);
        var clams=new BlockItem(SEEP_CLAMS,new net.minecraft.world.item.Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id("seep_clams"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("seep_clams"),clams);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(bone);entries.accept(worms);entries.accept(clams);
        });
    }

    // ---------------------------------------------------------------- laying one

    /** Both the live and generated falls need empty space. Waterlogged blocks, including
     *  replaceable lights, and bubble columns are occupied even when they contain source water. */
    static final class Placement {
        static boolean body(BlockState target,int up) {
            // Only the upper skull can break the surface.
            return target.is(Blocks.WATER)||up==2&&target.isAir();
        }

        static boolean worms(BlockState target) {
            // Worms are waterlogged and would turn a current into a source.
            return target.is(Blocks.WATER)&&target.getFluidState().isSource();
        }
    }

    /** A whale has died. Its body SINKS -- R319's own word -- so the fall is laid on the floor under where it died and
     *  not where it died, which for an animal that dies at the surface is forty metres down and is the whole reason a
     *  player has to go and look for it.
     *
     *  A calf leaves a smaller fall, because it was a smaller animal. */
    public static void sink(ServerLevel level,BlockPos died,boolean calf) {
        // The live animal changes blocks. Sited falls during generation use lay directly.
        if(!level.getGameRules().get(GameRules.MOB_GRIEFING)) return;
        var pos=new BlockPos.MutableBlockPos(died.getX(),died.getY(),died.getZ());
        int floor=level.getMinY();
        while(pos.getY()>level.getMinY()) {
            if(!level.getFluidState(pos).is(FluidTags.WATER)&&!level.getBlockState(pos).isAir()) {floor=pos.getY();break;}
            pos.setY(pos.getY()-1);
        }
        var random=level.getRandom();
        int length=(calf?WhaleFalls.LENGTH_MIN/2:WhaleFalls.LENGTH_MIN)
                +random.nextInt(1+(calf?2:WhaleFalls.LENGTH_MAX-WhaleFalls.LENGTH_MIN));
        lay(level,new BlockPos(died.getX(),floor,died.getZ()),random.nextDouble()*Math.PI,length,
                WhaleFalls.Stage.FLESH,random);
        remember(level,new BlockPos(died.getX(),floor+1,died.getZ()));
    }

    /** THE SHAPE OF A FALL, and the only place that knows it.
     *
     *  A spine along the floor with ribs standing off the front two thirds of it and a heavier skull at the head. What
     *  the blocks ARE depends on the stage: flesh while there is flesh, bone after, and bone with worms on it once the
     *  field is old. Everything is laid on top of the ground the level already has and nothing is dug, so a fall lies
     *  ON the sea floor and never inside it.
     *
     *  @param floor the block of GROUND the spine's middle rests on; the fall is laid in the water above it.
     */
    public static void lay(LevelAccessor level,BlockPos floor,double bearing,int length,
                           WhaleFalls.Stage stage,RandomSource random) {
        lay(level,floor,bearing,length,stage,random,null);
    }
    /** The same, writing ONLY inside {@code within} where one is given.
     *
     *  That parameter is what lets a fall straddle a chunk boundary without either half being lost or laid twice: every
     *  chunk the fall reaches computes the WHOLE skeleton, from the fall's own seed, so every chunk computes the same
     *  one -- and then keeps only the blocks that fall in its own sixteen columns.
     *
     *  The ground is read only in the columns {@code within} holds. A fall reaches up to two chunks past the chunk laying
     *  it, and on 26.3 a chunk's feature pass may only read the chunks it may write (one each side): ground two chunks
     *  away may not be generated yet, and reading it logged "Detected unsafe terrain read" and let two chunks compute
     *  two different skeletons (the world smoke test found it on MEDIUM). Nothing outside {@code within} is written, so
     *  its ground was never needed -- what was needed was that every chunk draws the same numbers, and it does, because
     *  every block of the skeleton draws its numbers whether or not its column is read or has a floor. */
    public static void lay(LevelAccessor level,BlockPos floor,double bearing,int length,
                           WhaleFalls.Stage stage,RandomSource random,
                           net.minecraft.world.level.levelgen.structure.BoundingBox within) {
        double dx=Math.cos(bearing),dz=Math.sin(bearing);
        var pos=new BlockPos.MutableBlockPos();
        // Rounding a diagonal spine or rib can revisit a column. Remember its original floor
        // so an earlier bone is never ground for another one, even where a rib meets the skull.
        var floors=new HashMap<Long,Integer>();
        for(int i=0;i<length;i++) {
            double along=i-(length-1)/2.0;
            int x=(int)Math.round(floor.getX()+dx*along),z=(int)Math.round(floor.getZ()+dz*along);
            int y=floorIn(level,x,z,floor.getY(),within,floors);
            // THE SPINE. The head end is thicker: two blocks high for the skull, one for everything behind it, which
            // is what gives a bone field a front and a back when it is seen from above.
            boolean skull=i<2;
            // Leave the top of the first block clear for the skull, even on worm-covered falls.
            put(level,pos,x,y,1,z,stage,Direction.UP,random,within,skull);
            if(skull) put(level,pos,x,y,2,z,stage,Direction.UP,random,within,false);
            // THE RIBS. Every other vertebra, out to both sides, and the two sides are NOT the same length -- a
            // skeleton that has lain on a sea floor is not symmetric and a mirror-symmetric one reads as built.
            if(i%RIB_EVERY!=0||i>=length*RIBBED) continue;
            double rx=-dz,rz=dx;
            for(int side=-1;side<=1;side+=2) {
                int reach=1+random.nextInt(2);
                for(int r=1;r<=reach;r++) {
                    int bx=(int)Math.round(x+rx*side*r),bz=(int)Math.round(z+rz*side*r);
                    int by=floorIn(level,bx,bz,floor.getY(),within,floors);
                    put(level,pos,bx,by,1,bz,stage,r==reach?Direction.UP:side<0?Direction.WEST:Direction.EAST,random,within,false);
                }
            }
        }
    }
    /** The floor under a column this pass may write, or {@link Integer#MIN_VALUE}: a column outside {@code within} is not
     *  read at all (see {@link #lay}). */
    private static int floorIn(LevelAccessor level,int x,int z,int about,net.minecraft.world.level.levelgen.structure.BoundingBox within,
                               Map<Long,Integer> floors) {
        if(within!=null&&(x<within.minX()||x>within.maxX()||z<within.minZ()||z>within.maxZ())) return Integer.MIN_VALUE;
        return floors.computeIfAbsent(BlockPos.asLong(x,0,z),key->surfaceOfFloor(level,x,z,about));
    }
    /** One block of a fall, {@code up} blocks over the ground at {@code ground}, in whatever the stage makes it. */
    private static void put(LevelAccessor level,BlockPos.MutableBlockPos pos,int x,int ground,int up,int z,WhaleFalls.Stage stage,
                            Direction facing,RandomSource random,net.minecraft.world.level.levelgen.structure.BoundingBox within,
                            boolean skullBase) {
        // The random is drawn FIRST, before the floor or the bounds are asked, so every chunk that computes this fall
        // draws the same numbers in the same order and its share of the skeleton matches its neighbour's exactly.
        int roll=random.nextInt(3),age=random.nextInt(2);
        if(ground==Integer.MIN_VALUE) return;
        pos.set(x,ground+up,z);
        if(within!=null&&!within.isInside(pos)) return;
        if(!Placement.body(level.getBlockState(pos),up)) return;
        switch(stage) {
            case FLESH->level.setBlock(pos,WHALE_FALL.defaultBlockState().setValue(WhaleFallBlock.AGE,age),2);
            // OSEDAX. The bone-eating worms find a bone within months of its being bared, so a fall still being stripped
            // has a tuft on one bone in six; an old bone field is furred with them, a tuft on every other bone.
            case ENRICHED->{
                level.setBlock(pos,WHALE_BONE.defaultBlockState().setValue(WhaleBoneBlock.AXIS_FACING,facing),2);
                if(!skullBase&&roll==0&&age==0) worms(level,pos.above(),within);
            }
            case BONES->{
                level.setBlock(pos,WHALE_BONE.defaultBlockState().setValue(WhaleBoneBlock.AXIS_FACING,facing),2);
                if(!skullBase&&(roll==0||roll==1&&age==0)) worms(level,pos.above(),within);
            }
        }
    }
    /** A tuft of Osedax on the bone under {@code above}, where the sea is open over it. */
    private static void worms(LevelAccessor level,BlockPos above,net.minecraft.world.level.levelgen.structure.BoundingBox within) {
        if(within!=null&&!within.isInside(above)) return;
        if(Placement.worms(level.getBlockState(above)))
            level.setBlock(above,BONE_WORMS.defaultBlockState().setValue(BoneWormsBlock.WATERLOGGED,true),2);
    }

    // ---------------------------------------------------------------- the clams round an old fall

    /** How far from the spine the clams live, in blocks, and the least distance: the bones themselves and the ribs off
     *  them are not sediment. */
    public static final int CLAM_REACH=7;
    public static final double CLAM_NEAREST=2.2;
    /** The share of the sediment round a fall's spine that holds clams at their thickest: a fall still being stripped is
     *  only starting to seep, an old bone field has seeped for decades. */
    public static final double CLAMS_ENRICHED=.24,CLAMS_BONES=.5;

    /** THE CLAMS in the sediment round a fall that has lost its flesh (R319): vesicomyid clams living on the sulfide the
     *  bones and the enriched mud give off, in clusters, thickest beside the skeleton and thinning out over
     *  {@link #CLAM_REACH} blocks from its spine. Returns how many were laid.
     *
     *  Laid ONLY inside {@code within}, and every column is decided by a hash of its own position and the fall's seed --
     *  no random sequence is drawn -- so every chunk the field reaches agrees with its neighbour about it, and no ground is
     *  read outside the chunk being written ("Detected unsafe terrain read during worldgen" is the smoke's failure). */
    public static int clams(LevelAccessor level,BlockPos floor,double bearing,int length,WhaleFalls.Stage stage,long seed,
                            net.minecraft.world.level.levelgen.structure.BoundingBox within) {
        if(stage==WhaleFalls.Stage.FLESH||within==null) return 0;
        int span=(int)Math.ceil((length-1)/2.0)+CLAM_REACH+1;
        int x0=Math.max(within.minX(),floor.getX()-span),x1=Math.min(within.maxX(),floor.getX()+span);
        int z0=Math.max(within.minZ(),floor.getZ()-span),z1=Math.min(within.maxZ(),floor.getZ()+span);
        var pos=new BlockPos.MutableBlockPos();
        int laid=0;
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            if(!clamAt(seed,floor.getX(),floor.getZ(),bearing,length,stage,x,z)) continue;
            int ground=surfaceOfFloor(level,x,z,floor.getY());
            if(ground==Integer.MIN_VALUE) continue;
            var under=level.getBlockState(pos.set(x,ground,z));
            if(!sediment(under)||!under.isFaceSturdy(level,pos,net.minecraft.core.Direction.UP)) continue;
            pos.set(x,ground+1,z);
            if(!level.getFluidState(pos).isSource()||!level.getFluidState(pos).is(FluidTags.WATER)) continue;
            if(!level.getBlockState(pos).isAir()&&!level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.WATER)) continue;
            level.setBlock(pos,SEEP_CLAMS.defaultBlockState().setValue(SeepClamsBlock.WATERLOGGED,true),2);
            laid++;
        }
        return laid;
    }

    /** What a clam can live IN: soft sediment -- clay, mud, sand, gravel, earth. A vesicomyid stands half buried with its
     *  foot down in the sulfide under it, so bare rock (the andesite and diorite a floor is patched with) holds none, and
     *  neither do the bones. */
    public static boolean sediment(net.minecraft.world.level.block.state.BlockState ground) {
        return Sediments.BEDS.contains(ground.getBlock());
    }

    // Delay palette access until after block registration. Offline placement probes can run before tags bind.
    private static final class Sediments {
        static final Set<Block> BEDS;
        static {
            var beds=new HashSet<Block>(Set.of(Blocks.CLAY,Blocks.GRAVEL,Blocks.MUD,Blocks.SAND,Blocks.RED_SAND,
                    Blocks.SUSPICIOUS_SAND,Blocks.SUSPICIOUS_GRAVEL,Blocks.DIRT,Blocks.COARSE_DIRT,
                    Blocks.ROOTED_DIRT,Blocks.PODZOL,WorldgenContent.GYPSUM_SAND));
            for(var kind:Sands.Kind.values()) beds.add(WorldgenContent.sand(kind));
            for(var family:RockFamily.values()) beds.add(RockContent.gravel(family));
            BEDS=Set.copyOf(beds);
        }
    }

    /** Whether the column (x, z) holds clams, for a fall whose spine runs through (fx, fz) along its bearing: a pure
     *  function of the fall and the column and nothing else, which is what lets every chunk of a field agree. */
    public static boolean clamAt(long seed,int fx,int fz,double bearing,int length,WhaleFalls.Stage stage,int x,int z) {
        if(stage==WhaleFalls.Stage.FLESH) return false;
        double share=stage==WhaleFalls.Stage.BONES?CLAMS_BONES:CLAMS_ENRICHED;
        double dx=Math.cos(bearing),dz=Math.sin(bearing),half=(length-1)/2.0;
        // Distance from the column to the spine, a segment through the fall's floor along its bearing.
        double px=x-fx,pz=z-fz;
        double along=Noise.clamp(px*dx+pz*dz,-half,half);
        double d=Math.hypot(px-along*dx,pz-along*dz);
        if(d<CLAM_NEAREST||d>CLAM_REACH) return false;
        double fade=1-(d-CLAM_NEAREST)/(CLAM_REACH-CLAM_NEAREST);
        // In clusters a few blocks across, as clams stand along the cracks the sulfide comes up through.
        double cluster=Noise.clamp(.45+.95*Noise.value(seed^0xC1A3L,x/3.3,0,z/3.3),0,1.3);
        return Noise.unit(seed^(x*0x9E3779B97F4A7C15L)^(z*0xC2B2AE3D27D4EB4FL))<share*fade*cluster;
    }

    /** The top of the ground at a column, searched a few blocks either side of the fall's own floor so a fall lying
     *  across a dip still rests on it. {@link Integer#MIN_VALUE} where there is no floor under water here at all. */
    private static int surfaceOfFloor(LevelAccessor level,int x,int z,int about) {
        var pos=new BlockPos.MutableBlockPos();
        for(int y=about+3;y>=about-4;y--) {
            pos.set(x,y,z);
            if(level.getFluidState(pos).is(FluidTags.WATER)||level.getBlockState(pos).isAir()) continue;
            pos.set(x,y+1,z);
            // Reject the entire column if the foot is occupied. Otherwise a second skull block
            // could still be placed over a waterlogged chest or rail that we skipped below.
            return Placement.body(level.getBlockState(pos),1)?y:Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    // ---------------------------------------------------------------- the isopods

    /** Falls made in play, per level, most recent first and bounded. A sited fall is a hash and needs no memory; one
     *  that has just landed is not in the hash yet, and an isopod two hundred blocks away should still smell it. */
    private static final int REMEMBERED=48;
    private static final Map<ResourceKey<net.minecraft.world.level.Level>,Deque<BlockPos>> FRESH=new ConcurrentHashMap<>();

    static void remember(ServerLevel level,BlockPos at) {
        var list=FRESH.computeIfAbsent(level.dimension(),key->new ArrayDeque<>());
        synchronized(list) {
            list.addFirst(at);
            while(list.size()>REMEMBERED) list.removeLast();
        }
    }

    /** THE NEAREST FALL within a radius, for {@link org.realisticworldgen.fabric.mob.GatherGoal}: a query, asked
     *  directly. (It was once an install into a shared finder slot, which the salmon run's install silently replaced.) */
    public static BlockPos nearestFall(ServerLevel level,BlockPos from,int radius) {
        var list=FRESH.get(level.dimension());
        if(list!=null) synchronized(list) {
            for(var at:list) if(at.distSqr(from)<=(double)radius*radius) return at;
        }
        var planet=org.realisticworldgen.fabric.mob.MobSpawns.planet(level);
        if(planet==null) return null;
        for(var fall:WhaleFalls.near(planet,from.getX()-radius,from.getZ()-radius,
                from.getX()+radius,from.getZ()+radius)) {
            long dx=fall.x()-from.getX(),dz=fall.z()-from.getZ();
            if(dx*dx+dz*dz<=(long)radius*radius) return new BlockPos(fall.x(),from.getY(),fall.z());
        }
        return null;
    }
    /** Whether a position is on or beside a whale fall that still has something on it: the flesh or the bone. */
    public static boolean isFall(ServerLevel level,BlockPos at) {
        var cursor=new BlockPos.MutableBlockPos();
        for(int dx=-2;dx<=2;dx++) for(int dz=-2;dz<=2;dz++) for(int dy=-3;dy<=3;dy++) {
            var state=level.getBlockState(cursor.set(at.getX()+dx,at.getY()+dy,at.getZ()+dz));
            if(state.is(WHALE_FALL)||state.is(WHALE_BONE)) return true;
        }
        return false;
    }
}
