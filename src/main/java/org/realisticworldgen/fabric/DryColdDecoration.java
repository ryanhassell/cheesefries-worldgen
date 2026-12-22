package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.*;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** R479 to R485: the seven dry and cold blocks laid in the real chunk, after every feature, each where the model's own
 *  fields say its cause is and each only on the ground the world already has there -- read from the blocks, never from a
 *  formula for what the surface ought to be.
 *
 *  <ul>
 *  <li>{@link #fulgurites}: the paths of lightning strikes ({@link Fulgurites}) through the sand, where {@link Thunderstorms} says storms reach a sand sea.</li>
 *  <li>{@link #varnish}: down the faces of hyperarid rock, in streaks from the lip ({@link DesertVarnish}).</li>
 *  <li>{@link #penitentes}: in ranks on the snow of a high, dry, sunlit field ({@link Penitentes}).</li>
 *  <li>{@link #seaIce}: frost flowers on fresh ice, brinicles under shallow sea ice ({@link SeaIce}).</li>
 *  <li>{@link #shallows}: stromatolites in warm hypersaline shallows ({@link Stromatolites}), and beachrock of coquina in
 *      a warm beach's intertidal band ({@link Beachrock}).</li>
 *  </ul>
 *  Each pass has a gate of five column reads of the model, so a chunk none of them can reach costs twenty-five cached
 *  samples. EVERY write is inside the chunk's own columns (a brinicle's web stops at the border), and every read is of the
 *  chunk's own blocks or of the planet model's answer for a column outside it ({@link DryColdView}): never a neighbour chunk's
 *  blocks, which differ with how far that neighbour had got. Every decision is a hash of the block's position, so a chunk
 *  lays the same blocks whatever was generated first (DryColdOrderTests proves it); the one random walk (the web) is seeded
 *  from its brinicle's position.
 *
 *  Written over {@link World}, so the tests run the same passes over blocks in memory. */
final class DryColdDecoration {
    private DryColdDecoration() {}

    /** What the passes read and write: the generation region, or a test's blocks. */
    interface World {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        /** The topmost non-air block of a column (water counts). */
        int top(int x,int z);
        /** The topmost solid ground of a column, under any water. */
        int floor(int x,int z);
        /** Whether water at (x, y, z) stays open: its biome is warm enough that the freeze passes it by. */
        boolean staysOpen(int x,int y,int z);
        void scheduleBrinicle(int x,int y,int z,int delay);
        /** Whether the column's biome lays sand as its surface (a desert, a beach), for a column up to {@link Fulgurites#REACH} outside the chunk. A
         *  pure function of the planet, answered only by {@link DryColdView}; a block store a pass reads from cannot answer it, because the level's
         *  own biome read (the zoom) reaches chunks a decoration region does not hold. */
        default boolean sandy(int x,int z) {throw new UnsupportedOperationException("sandy is the view's: the planet's biome source, never the level");}
        /** What a block is to these passes; the game reads tags, a test its own blocks. */
        Kinds kinds();
    }
    interface Kinds {
        boolean sand(BlockState state);
        boolean rock(BlockState state);
        boolean snowGround(BlockState state);
    }
    /** Vanilla's sand tag includes suspicious sand with a brushable block entity and loot.
     *  Preserve those deposits and any material a data pack marks as player-built. */
    static boolean mayAlterGround(BlockState state) {
        return !state.hasBlockEntity()&&state.getFluidState().isEmpty()&&!state.is(EruptionWritesLevel.PLAYER_BUILT);
    }

    static final Kinds GAME_KINDS=new Kinds() {
        @Override public boolean sand(BlockState state) {return state.is(BlockTags.SAND)&&mayAlterGround(state);}
        @Override public boolean rock(BlockState state) {
            if(!mayAlterGround(state)) return false;
            return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.TERRACOTTA)||state.is(RockContent.ROCKS_TAG)
                    ||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE)||state.is(Blocks.SMOOTH_SANDSTONE)
                    ||state.is(Blocks.SMOOTH_RED_SANDSTONE)||state.is(Blocks.CALCITE)||state.is(Blocks.BASALT)||state.is(Blocks.SMOOTH_BASALT);
        }
        @Override public boolean snowGround(BlockState state) {
            return state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.PACKED_ICE)||state.is(Blocks.BLUE_ICE)||state.is(Blocks.ICE)
                    ||state.is(WorldgenContent.DIRTY_ICE);
        }
    };

    /** What this run has laid, for the report and the smoke's log. */
    static final AtomicLong CHUNKS=new AtomicLong(),FULGURITES=new AtomicLong(),STRIKES=new AtomicLong(),VARNISH=new AtomicLong(),STREAKS=new AtomicLong(),
            BLADES=new AtomicLong(),SEGMENTS=new AtomicLong(),FLOWERS=new AtomicLong(),BRINICLES=new AtomicLong(),WEB=new AtomicLong(),
            STROMATOLITES=new AtomicLong(),COQUINA=new AtomicLong();
    static String tally() {
        return String.format(Locale.ROOT,"%d chunks: %d fulgurite tubes from %d strikes; %d varnished blocks in %d streaks; %d penitentes in %d segments; "
                        +"%d frost flower blocks; %d brinicles with %d web; %d stromatolite heads; %d coquina blocks",
                CHUNKS.get(),FULGURITES.get(),STRIKES.get(),VARNISH.get(),STREAKS.get(),BLADES.get(),SEGMENTS.get(),FLOWERS.get(),BRINICLES.get(),
                WEB.get(),STROMATOLITES.get(),COQUINA.get());
    }

    /** The game's hook, from {@code applyBiomeDecoration}, after every feature (the ice is the freeze's own). The passes see the
     *  world only through {@link DryColdView}: this chunk's own blocks, and the planet model's answers for every column outside
     *  it, so what a chunk gets does not depend on which chunk was generated first. */
    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,PlanetBiomeSource biomes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        World own=new World() {
            // Only ever asked about this chunk's own columns (DryColdView sends the rest to the model).
            @Override public BlockState get(int x,int y,int z) {return chunk.getBlockState(pos.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
            @Override public int top(int x,int z) {return Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);}
            @Override public int floor(int x,int z) {return Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR,x,z);}
            @Override public boolean staysOpen(int x,int y,int z) {
                var at=new BlockPos(x,y,z);
                return level.getBiome(at).value().warmEnoughToRain(at,level.getSeaLevel());
            }
            @Override public void scheduleBrinicle(int x,int y,int z,int delay) {level.scheduleTick(new BlockPos(x,y,z),DryColdContent.BRINICLE,delay);}
            @Override public Kinds kinds() {return GAME_KINDS;}
        };
        // WHERE A STRIKE'S COLUMN IS SAND comes from the planet's own biome source asked directly (its answer is a pure function of the model; the
        // sampler it is handed is unused), and NEVER from level.getBiome: that goes through the biome zoom, which reads the quarts round the one
        // asked, and a strike up to Fulgurites.REACH blocks outside the chunk puts them in a chunk the region does not hold ("Requested chunk
        // unavailable during world generation", at the great rift valley site, 2026-10-06).
        int seaQuart=Math.floorDiv(level.getSeaLevel(),4);
        place(model,new DryColdView(model,minX,minZ,own,(x,z)->{
            var biome=biomes.getNoiseBiome(Math.floorDiv(x,4),seaQuart,Math.floorDiv(z,4),null);
            return biome.is(net.minecraft.world.level.biome.Biomes.DESERT)||biome.is(net.minecraft.tags.BiomeTags.IS_BEACH);
        }),minX,minZ,chunk.getMinY());
        long n=CHUNKS.incrementAndGet();
        if(n>=1024&&Long.bitCount(n)==1) RealisticWorldgen.LOGGER.info("Dry and cold blocks so far: {}",tally());
    }

    /** Every pass over the sixteen columns at (minX, minZ). */
    static void place(PlanetModel model,World world,int minX,int minZ,int minY) {
        fulgurites(model,world,minX,minZ);
        varnish(model,world,minX,minZ,minY);
        penitentes(model,world,minX,minZ);
        seaIce(model,world,minX,minZ,minY);
        shallows(model,world,minX,minZ,minY);
    }

    /** The four corners and the middle of a chunk, for the gates. */
    private static final int[][] GATE={{8,8},{0,0},{15,0},{0,15},{15,15}};
    @FunctionalInterface private interface Cause {double at(PlanetModel.Sample s,int x,int z);}
    private static boolean gate(PlanetModel model,int minX,int minZ,Cause cause,double bar) {
        for(int[] g:GATE) {
            int x=minX+g[0],z=minZ+g[1];
            if(cause.at(model.column(x,z),x,z)>bar) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------ R479 fulgurites
    /** The paths of the lightning strikes round this chunk, laid where they cross it. A network is a pure function of its strike and the
     *  model ({@link Fulgurites}), so a chunk asks for every strike within {@link Fulgurites#REACH} of its border, builds them all, and lays
     *  the cells that fall in its own columns -- on the chunk's own SAND only -- each joined to the cells beside it in the union of the
     *  networks, so a limb that crosses the border meets, in the next chunk, the limb it was heading for without either chunk seeing
     *  the other's blocks. */
    static void fulgurites(PlanetModel model,World world,int minX,int minZ) {
        int reach=Fulgurites.REACH+1;
        // The gate: nine samples over the chunk and the ring a network could come in from.
        boolean stormy=false;
        for(int gz=0;gz<3&&!stormy;gz++) for(int gx=0;gx<3&&!stormy;gx++) {
            int x=minX-reach+gx*((16+2*reach)/2),z=minZ-reach+gz*((16+2*reach)/2);
            var s=model.column(x,z);
            stormy=Thunderstorms.sandSea(s.moisture())*Thunderstorms.index(model,s,x,z)>.04;
        }
        if(!stormy) return;
        var kinds=world.kinds();
        var union=new java.util.HashSet<Fulgurites.Cell>();
        for(int z=minZ-reach;z<minZ+16+reach;z++) for(int x=minX-reach;x<minX+16+reach;x++) {
            if(!Fulgurites.strikes(model,x,z)||!world.sandy(x,z)) continue;
            var network=Fulgurites.network(model,x,z);
            if(network.isEmpty()) continue;
            union.addAll(network);
            if(x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16) STRIKES.incrementAndGet();
        }
        for(var cell:union) {
            if(cell.x()<minX||cell.x()>=minX+16||cell.z()<minZ||cell.z()>=minZ+16) continue;
            if(!kinds.sand(world.get(cell.x(),cell.y(),cell.z()))) continue;
            var state=DryColdContent.FULGURITE.defaultBlockState();
            for(var d:Direction.values()) {
                if(union.contains(new Fulgurites.Cell(cell.x()+d.getStepX(),cell.y()+d.getStepY(),cell.z()+d.getStepZ())))
                    state=state.setValue(FulguriteBlock.PROPERTY_BY_DIRECTION.get(d),true);
            }
            world.set(cell.x(),cell.y(),cell.z(),state);
            FULGURITES.incrementAndGet();
        }
    }

    // --------------------------------------------------------------------------------------------- R480 desert varnish
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    static void varnish(PlanetModel model,World world,int minX,int minZ,int minY) {
        var yardangs=model.yardangs();
        Cause country=(s,x,z)->DesertVarnish.country(s.temperature(),s.moisture(),yardangs.strength(x,z));
        if(!gate(model,minX,minZ,country,.05)) return;
        var kinds=world.kinds();long seed=model.seed;
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            int top=world.top(x,z);
            if(!kinds.rock(world.get(x,top,z))) continue;
            // The face: the lowest neighbour, at least FACE_MIN under this column's top.
            int low=Integer.MAX_VALUE,side=-1;
            for(int k=0;k<4;k++) {
                int t=world.top(x+SIDES[k][0],z+SIDES[k][1]);
                if(t<low) {low=t;side=k;}
            }
            int face=Math.min(top-low,DesertVarnish.FACE_MOST);
            if(face<DesertVarnish.FACE_MIN) continue;
            var s=model.column(x,z);
            double c=country.at(s,x,z);
            if(c<=0) continue;
            int ox=SIDES[side][0],oz=SIDES[side][1];
            double behind=world.top(x-2*ox,z-2*oz)-top;
            double notch=(world.top(x+oz,z+ox)+world.top(x-oz,z-ox))/2.0-top;
            if(!DesertVarnish.streak(seed,x,z,c,DesertVarnish.runoff(behind,notch))) continue;
            int length=DesertVarnish.length(face,SubBiomes.roll(seed,x,z,0x7A2E16L));
            int laid=0;
            for(int y=top;y>top-length&&y>minY;y--) {
                // Only the rock open to the air on the face's side: a streak is a glaze on a surface, not a vein.
                if(!kinds.rock(world.get(x,y,z))||!world.get(x+ox,y,z+oz).isAir()) continue;
                world.set(x,y,z,DryColdContent.VARNISHED_ROCK.defaultBlockState());laid++;
            }
            if(laid>0) {STREAKS.incrementAndGet();VARNISH.addAndGet(laid);}
        }
    }

    // ------------------------------------------------------------------------------------------------ R481 penitentes
    static void penitentes(PlanetModel model,World world,int minX,int minZ) {
        Cause cause=(s,x,z)->Penitentes.strength(model,s,x,z,s.height());
        if(!gate(model,minX,minZ,cause,Penitentes.LEAST*.6)) return;
        var sun=sun(model,minX+8,minZ+8);
        boolean alongZ=sun.getAxis()==Direction.Axis.Z;
        var kinds=world.kinds();long seed=model.seed;
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            int top=world.top(x,z);
            var ground=world.get(x,top,z);
            // A thin layer of fresh snow may lie on the field; the blade stands in the firn under it and replaces the layer.
            boolean layer=world.get(x,top+1,z).is(Blocks.SNOW);
            if(!kinds.snowGround(ground)) continue;
            // A snowfield, not a cornice: level with its neighbours to a block.
            boolean level=true;
            for(int[] d:SIDES) if(Math.abs(world.top(x+d[0],z+d[1])-top)>1) {level=false;break;}
            if(!level) continue;
            var s=model.column(x,z);
            int h=Penitentes.row(seed,x,z,alongZ,Penitentes.strength(model,s,x,z,top));
            if(h==0) continue;
            boolean room=true;
            for(int i=layer?2:1;i<=h;i++) if(!world.get(x,top+i,z).isAir()) {room=false;break;}
            if(!room) continue;
            for(int i=0;i<h;i++) world.set(x,top+1+i,z,DryColdContent.PENITENTE.segment(sun,i,h));
            BLADES.incrementAndGet();SEGMENTS.addAndGet(h);
        }
    }
    /** The way to the noon sun from (x, z): equatorward, down the gradient of the planet's latitude, to the nearest of
     *  the four directions a blade can lean. */
    static Direction sun(PlanetModel model,int x,int z) {
        var eco=model.ecoregions();
        double here=Math.abs(latitude(model,eco,x,z));
        double gx=Math.abs(latitude(model,eco,x+64,z))-Math.abs(latitude(model,eco,x-64,z));
        double gz=Math.abs(latitude(model,eco,x,z+64))-Math.abs(latitude(model,eco,x,z-64));
        if(Math.abs(gx)<1e-12&&Math.abs(gz)<1e-12) return here>=0?Direction.NORTH:Direction.SOUTH;
        return Math.abs(gx)>Math.abs(gz)?(gx>0?Direction.WEST:Direction.EAST):(gz>0?Direction.NORTH:Direction.SOUTH);
    }
    private static double latitude(PlanetModel model,Ecoregions eco,int x,int z) {
        var at=model.grid.facePoint(x,z);
        return eco.latitude(at.face(),at.u(),at.v());
    }

    // ---------------------------------------------------------------------------- R482, R483 frost flowers, brinicles
    static void seaIce(PlanetModel model,World world,int minX,int minZ,int minY) {
        if(!gate(model,minX,minZ,(s,x,z)->SeaIce.cold(s.temperature()),0)) return;
        int sea=model.config.seaLevel();long seed=model.seed;
        SeaIce.Water open=(x,y,z)->world.get(x,y,z).is(Blocks.WATER)&&world.get(x,y+1,z).isAir()&&world.staysOpen(x,y,z);
        SeaIce.Lake lake=(x,y,z)->{var b=world.get(x,y,z);return b.is(Blocks.ICE)||b.is(Blocks.WATER);};
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            // The ice is at the model's water top to a block (exactly, on the sea; a lake's own level is the model's to a block).
            int top=Integer.MIN_VALUE;
            for(int y:new int[]{world.top(x,z),world.top(x,z)+1,world.top(x,z)-1})
                if(world.get(x,y,z).is(Blocks.ICE)&&world.get(x,y-1,z).is(Blocks.WATER)&&world.get(x,y+1,z).isAir()) {top=y;break;}
            if(top==Integer.MIN_VALUE) continue;
            var s=model.column(x,z);
            double cold=SeaIce.cold(s.temperature());
            if(cold<=0) continue;
            boolean marine=top==sea&&Shores.sea(s,sea);
            double fresh=marine?SeaIce.lead(x,top,z,open):SeaIce.lakeFreshness(x,top,z,open,lake);
            int n=SeaIce.flowers(cold,fresh,SubBiomes.roll(seed,x,z,0xF1057L));
            if(n>0) {
                var facing=Direction.from2DDataValue((int)Math.floor(SubBiomes.roll(seed,x,z,0xF1058L)*4));
                world.set(x,top+1,z,DryColdContent.FROST_FLOWER.defaultBlockState().setValue(FrostFlowerBlock.FLOWERS,n)
                        .setValue(FrostFlowerBlock.FACING,facing));
                FLOWERS.incrementAndGet();
            }
            if(marine) brinicle(model,world,x,top,z,cold,fresh,minX,minZ,minY);
        }
    }
    /** A brinicle under the sea ice at (x, ice, z), where the sea is shallow enough, cold, and the roll falls. */
    static void brinicle(PlanetModel model,World world,int x,int ice,int z,double cold,double fresh,int minX,int minZ,int minY) {
        long seed=model.seed;
        double roll=SubBiomes.roll(seed,x,z,0xB21C1L);
        if(roll>=1/SeaIce.BRINICLE_ONE_IN) return;
        int depth=0;
        while(depth<=SeaIce.BRINICLE_DEEPEST&&ice-1-depth>minY) {
            var b=world.get(x,ice-1-depth,z);
            if(!b.is(Blocks.WATER)||!b.getFluidState().isSource()) break;
            depth++;
        }
        if(depth>SeaIce.BRINICLE_DEEPEST||!BrinicleBlock.bed(world.get(x,ice-1-depth,z))) return;
        if(!SeaIce.brinicle(cold,fresh,depth,roll)) return;
        int length=SeaIce.grown(depth,SubBiomes.roll(seed,x,z,0xB21C2L));
        boolean reached=length==depth;
        for(int i=0;i<length;i++) {
            var part=i==0?BrinicleBlock.Part.ROOT:i<length-1?BrinicleBlock.Part.SHAFT:reached?BrinicleBlock.Part.FOOT:BrinicleBlock.Part.TIP;
            world.set(x,ice-1-i,z,DryColdContent.BRINICLE.part(part));
        }
        BRINICLES.incrementAndGet();
        int end=ice-length;
        if(reached) {
            // The brine has run out over the floor: the bed under the foot frozen first, then the strands from it,
            // walked by a random source seeded from this brinicle alone.
            // The web stays in this chunk: a strand that would leave it stops there, so no chunk writes into a neighbour and none
            // reads one (outside the chunk is air to the walk).
            BrinicleBlock.World access=new BrinicleBlock.World() {
                private boolean mine(BlockPos at) {return at.getX()>=minX&&at.getX()<minX+16&&at.getZ()>=minZ&&at.getZ()<minZ+16;}
                @Override public BlockState get(BlockPos at) {return mine(at)?world.get(at.getX(),at.getY(),at.getZ()):Blocks.AIR.defaultBlockState();}
                @Override public void set(BlockPos at,BlockState state) {if(mine(at)) world.set(at.getX(),at.getY(),at.getZ(),state);}
            };
            var foot=new BlockPos(x,end,z);
            world.set(x,end-1,z,Blocks.ICE.defaultBlockState());
            var random=RandomSource.create(seed^Noise.mix(((long)x<<32)^(z&0xFFFFFFFFL)^0xB21C3L));
            int strands=Math.min(BrinicleBlock.WEB_MOST,SeaIce.web(SubBiomes.roll(seed,x,z,0xB21C4L))),laid=0;
            for(int k=0;k<strands;k++) if(BrinicleBlock.web(access,foot,random)) laid++;
            world.set(x,end,z,DryColdContent.BRINICLE.part(BrinicleBlock.Part.FOOT).setValue(BrinicleBlock.SPREAD,laid));
            WEB.addAndGet(laid+1);
        }
        // It keeps growing in play: its end is due a step.
        world.scheduleBrinicle(x,end,z,BrinicleBlock.delay(RandomSource.create(seed^x^((long)z<<20))));
    }

    // ------------------------------------------------------------------------------- R484, R485 stromatolites, coquina
    static void shallows(PlanetModel model,World world,int minX,int minZ,int minY) {
        int sea=model.config.seaLevel();
        boolean coast=gate(model,minX,minZ,(s,x,z)->s.temperature()>Beachrock.WARM_LOW&&s.height()<sea+6?1:0,0);
        if(!coast) {
            var soda=SodaLakes.of(model);
            if(soda.count()==0||!nearHotLake(model.grid,minX,minZ,cell->soda.hot(model.lakes.lake(cell)))) return;
        }
        var kinds=world.kinds();long seed=model.seed;
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            var s=model.column(x,z);
            if(s.temperature()<=Beachrock.WARM_LOW) continue;
            if(Double.isFinite(s.water())&&s.water()>s.height()&&(coast||s.water()>sea+1)) stromatolite(model,world,s,x,z);
            if(coast) coquina(model,world,kinds,s,x,z,sea,seed);
        }
    }
    // Hot soda lakes have their own level. LakeGraph.lakeAt can select a basin one
    // coarse cell beyond the column. Include that ring even for a narrow lake edge
    // between all five coast samples. The exact water and bed tests still run below.
    static boolean nearHotLake(PlanetGrid grid,int minX,int minZ,java.util.function.IntPredicate hot) {
        int centre=grid.cellAt(minX+8,minZ+8);
        int reach=grid.cellAt(minX,minZ)==grid.cellAt(minX+15,minZ+15)?1:1+(int)Math.ceil(8/grid.config.cellWidth());
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
            if(hot.test(grid.neighbor(centre,dx,dz))) return true;
        return false;
    }

    static void stromatolite(PlanetModel model,World world,PlanetModel.Sample s,int x,int z) {
        if(s.height()<model.config.seaLevel()-8) return;
        double cause=Math.max(Stromatolites.coast(model,s,x,z),Stromatolites.lake(model,s,x,z));
        if(cause<=0) return;
        int floor=world.floor(x,z),surface=world.top(x,z);
        int room=surface-floor;
        var bed=world.get(x,floor,z);
        if(room<1||!BrinicleBlock.bed(bed)&&!bed.is(Blocks.PACKED_MUD)) return;
        int h=Stromatolites.mound(model.seed,x,z,Stromatolites.strength(cause,room),room);
        if(h==0) return;
        for(int i=1;i<=h;i++) if(!world.get(x,floor+i,z).is(Blocks.WATER)) return;
        for(int i=1;i<h;i++) world.set(x,floor+i,z,DryColdContent.STROMATOLITE.state(false,false));
        world.set(x,floor+h,z,DryColdContent.STROMATOLITE.state(true,true));
        STROMATOLITES.incrementAndGet();
    }
    static void coquina(PlanetModel model,World world,Kinds kinds,PlanetModel.Sample s,int x,int z,int sea,long seed) {
        double above=s.height()-sea;
        if(above<-1.5||above>1.3) return;
        int top=world.floor(x,z);
        if(top<sea-1||top>sea+1) return;
        var ground=world.get(x,top,z);
        boolean sabkhaMud=(ground.is(Blocks.MUD)||ground.is(WorldgenContent.GREY_MUD))&&Sabkhas.band(s,sea);
        if(!mayAlterGround(ground)||(!kinds.sand(ground)&&!sabkhaMud)) return;
        // A shore: the sea within a few blocks at its own level.
        boolean shore=false;
        for(int d=1;d<=4&&!shore;d++) for(int[] r:SIDES) if(world.get(x+r[0]*d,sea,z+r[1]*d).is(Blocks.WATER)) {shore=true;break;}
        if(!shore) return;
        double strength=Beachrock.strength(s.temperature(),s.sediment(),s.productivity());
        double grade=.5*Math.hypot(model.column(x+1,z).height()-model.column(x-1,z).height(),model.column(x,z+1).height()-model.column(x,z-1).height());
        if(!Beachrock.ledge(seed,x,z,above,grade,strength)) return;
        COQUINA.addAndGet(cementShore(world,kinds,x,top,z,DryColdContent.COQUINA.defaultBlockState()));
    }

    /** Features have already planted this shore. Keep the soil under rooted plants, but
     *  still cement the layer below it. Submerged seagrass can stand on the rock itself. */
    static int cementShore(World world,Kinds kinds,int x,int top,int z,BlockState rock) {
        var cover=world.get(x,top+1,z);
        // A bulrush foot needs its mud even when the foot itself holds water.
        boolean rootedRush=cover.hasProperty(BulrushBlock.PART)&&cover.getValue(BulrushBlock.PART)==BulrushBlock.Part.BOTTOM;
        int laid=0;
        if(!rootedRush&&!cover.is(Blocks.SUGAR_CANE)&&!cover.is(Blocks.CACTUS)&&!cover.is(Blocks.DEAD_BUSH)
                &&!cover.is(Blocks.BAMBOO)&&!cover.is(Blocks.BAMBOO_SAPLING)
                &&!cover.is(Blocks.SHORT_DRY_GRASS)&&!cover.is(Blocks.TALL_DRY_GRASS)) {
            world.set(x,top,z,rock);
            laid++;
        }
        var under=world.get(x,top-1,z);
        if((kinds.sand(under)||under.is(Blocks.SANDSTONE))&&mayAlterGround(under)) {
            world.set(x,top-1,z,rock);
            laid++;
        }
        return laid;
    }
}
