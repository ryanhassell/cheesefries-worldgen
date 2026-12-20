package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PrairiePotholes;

/** R391. The blocks of a prairie pothole plain: {@link PrairiePotholes}'s column rule translated into block states over
 *  any block store, so the generator lays a chunk's ponds and a test lays them in memory by the same code.
 *
 *  Per column, after the surface pass:
 *  <ul>
 *  <li>THE SWELL. The plain is knob and kettle, so the ground is raised or lowered a block or two to the rule's own
 *      settled top. Raising fills with the drift under it; lowering cuts the soil away.</li>
 *  <li>THE HOLLOW. Inside a pond the ground is cut to the basin's floor and the floor is MUD -- the fine silt a closed
 *      hollow with no outlet accumulates -- with the till under it.</li>
 *  <li>THE WATER, at the year's mean ({@link PrairiePotholes#mean}), and it stays there: nothing moves a pothole's
 *      water after the chunk is made. The ring between that mean and the pond's spring high mark is left as bare mud
 *      with the sedge coming back into it, which is what a pothole's drawdown zone looks like and is how the season
 *      shows -- the mark of the spring water, standing round a pond that has fallen from it. (A seasonal pass once moved
 *      the water round players; a pond half in unloaded chunks cannot change level all at once without standing a wall
 *      of water at the join, and the world smoke counted it running down a shaft.)</li>
 *  <li>THE REED BED. Bulrush at the margin, one plant a column, two or three blocks tall -- a foot, a stem in the tall
 *      ones and a head -- with each part waterlogged where it stands in the pond, so the bed runs from the wet mud
 *      outside the waterline to a couple of blocks inside it and every head stands out of the water. Its density is a
 *      field round each pond, so one side is a wall of reed and the other is open shore, and its heights come in the
 *      patches a clonal stand grows in ({@link PrairiePotholes.Layout#reedHeight}).</li>
 *  <li>THE PRAIRIE. Grass and tall grass over the sod, thinning onto the stony till, and the odd erratic: one to three
 *      blocks of shield rock standing on the turf. The rock is deliberately NOT the local bedrock -- an erratic is a
 *      boulder the ice carried a hundred kilometres, and that is the whole meaning of the word -- so it is drawn from
 *      the granite, diorite and gneiss of a shield rather than from the column's own lithology.</li>
 *  </ul>
 *  Laid after the surface pass, so the sod it lays buries the soil the pass laid; before the carvers, which are masked
 *  over every column it builds, and before the features, which then see its surface as the ground. */
final class PrairiePotholeBlocks {
    private PrairiePotholeBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** The erratics: the plutonic and metamorphic rock of a shield, which is what a prairie boulder is and what the
     *  sedimentary plain under it is not. */
    private static BlockState erratic(long seed,int x,int z) {
        double u=Noise.unit(Noise.mix(seed^0xE44AL^((long)x*0x9E3779B97F4A7C15L)^((long)z*0xC2B2AE3D27D4EB4FL)));
        return u<.34?Blocks.GRANITE.defaultBlockState():u<.58?Blocks.DIORITE.defaultBlockState()
                :u<.80?Blocks.ANDESITE.defaultBlockState():u<.93?Blocks.COBBLESTONE.defaultBlockState()
                :Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    }
    /** The stony till where the sod is thin: gravel and coarse dirt, as a ground moraine weathers out. */
    private static BlockState till(long seed,int x,int z) {
        double u=.5+.5*Noise.value(seed^0x7110L,x/4.5,0,z/4.5);
        return u<.55?Blocks.COARSE_DIRT.defaultBlockState():u<.86?Blocks.GRAVEL.defaultBlockState()
                :Blocks.PODZOL.defaultBlockState();
    }
    static BlockState cover(PrairiePotholes.Cover cover,long seed,int x,int z) {
        return switch(cover) {
            case SOD->Blocks.GRASS_BLOCK.defaultBlockState();
            case TILL->till(seed,x,z);
            case MUD->Blocks.MUD.defaultBlockState();
            case WATER->Blocks.WATER.defaultBlockState();
        };
    }

    /** Builds the potholes in the sixteen columns at (minX, minZ). {@code ground} is each column's top solid block after
     *  the surface pass. Returns blocks written. */
    static long build(PrairiePotholes potholes,long seed,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Store store) {
        if(!potholes.touches(minX,minZ)) return 0;
        var air=Blocks.AIR.defaultBlockState();
        long written=0;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var g=potholes.ground(bx,bz);
            if(g==null) continue;
            int surface=ground.applyAsInt(bx,bz);
            if(surface<=minY+6||surface>=maxY-12) continue;
            // A column the model does not know is under water is left alone: the pass has already flooded it and a
            // pothole cut into a lake bed is not a pothole.
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            if(!loose(store.get(bx,surface,bz))&&!store.get(bx,surface,bz).isSolid()) continue;
            int top=g.top();
            // Whatever the surface pass grew here goes; the plain's own cover is laid below.
            for(int y=surface+1;y<=surface+2&&y<maxY-1;y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) {store.set(bx,y,bz,air);written++;}
                if(store.get(bx,y,bz).getBlock() instanceof DoublePlantBlock) {store.set(bx,y,bz,air);written++;}
            }
            // The swell and the hollow: cut the ground down to the finished top, or raise it on its own drift.
            if(top<surface) {
                for(int y=surface;y>top&&y>minY+2;y--) {
                    var old=store.get(bx,y,bz);
                    if(!loose(old)&&!old.isSolid()) break;
                    store.set(bx,y,bz,air);written++;
                }
            } else if(top>surface) {
                for(int y=surface+1;y<=top&&y<maxY-2;y++) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) {top=y-1;break;}
                    store.set(bx,y,bz,Blocks.COARSE_DIRT.defaultBlockState());written++;
                }
            }
            if(top<=minY+3) continue;
            // The top block and what lies under it: mud in a basin, sod or till on the plain, over the drift.
            var face=cover(g.cover()==PrairiePotholes.Cover.WATER?PrairiePotholes.Cover.MUD:g.cover(),seed,bx,bz);
            store.set(bx,top,bz,face);written++;
            int mud=g.mud();
            for(int i=1;i<=3;i++) {
                int y=top-i;
                if(y<=minY+2) break;
                var old=store.get(bx,y,bz);
                if(!loose(old)&&!old.is(Blocks.GRAVEL)&&!old.is(Blocks.MUD)&&!old.isSolid()) break;
                if(!loose(old)&&!old.is(Blocks.GRAVEL)&&!old.is(Blocks.MUD)) break;
                store.set(bx,y,bz,i<=mud?Blocks.MUD.defaultBlockState()
                        :i==1?Blocks.DIRT.defaultBlockState():Blocks.COARSE_DIRT.defaultBlockState());
                written++;
            }
            // THE BASIN HOLDS. A pond is only as good as the ground round it and under it: a noise cave or any void a
            // block under the sod beside the water is a hole in the pond's side, and the game runs the pond down it --
            // the world smoke found one on SMALL, a crust of mud over a shaft eighteen blocks deep. So under every
            // column a pond's water can stand in or against, the drift is solid for SEAL blocks under the top.
            if(holdsWater(potholes,g,bx,bz)) {
                for(int y=top-1;y>=top-SEAL&&y>minY+2;y--) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&old.getFluidState().isEmpty()&&!old.canBeReplaced()) continue;
                    store.set(bx,y,bz,Blocks.COARSE_DIRT.defaultBlockState());written++;
                }
            }
            // The water, at the year's mean.
            int water=g.water();
            if(water!=Integer.MIN_VALUE&&water>top) {
                for(int y=top+1;y<=Math.min(water,maxY-2);y++) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!old.canBeReplaced()) break;
                    store.set(bx,y,bz,Blocks.WATER.defaultBlockState());written++;
                }
            }
            // The reed bed and the prairie over it.
            int stand=water!=Integer.MIN_VALUE&&water>top?water:top;
            if(stand+1>=maxY-3) continue;
            if(g.plant()==PrairiePotholes.Plant.REED) {
                written+=reed(store,bx,bz,top,g.reed(),water,maxY);
                continue;
            }
            if(!store.get(bx,top+1,bz).isAir()) continue;
            if(g.erratic()>0) {
                for(int i=0;i<g.erratic();i++) {
                    int y=top+1+i;
                    if(y>=maxY-2||!store.get(bx,y,bz).isAir()) break;
                    store.set(bx,y,bz,erratic(seed,bx+i,bz));written++;
                }
                continue;
            }
            switch(g.plant()) {
                case GRASS->{store.set(bx,top+1,bz,Blocks.SHORT_GRASS.defaultBlockState());written++;}
                case TALL_GRASS->{
                    // Vanilla's tall grass is two blocks; where the second will not fit, a short one stands instead.
                    if(top+2<maxY-2&&store.get(bx,top+2,bz).isAir()) {
                        store.set(bx,top+1,bz,Blocks.TALL_GRASS.defaultBlockState()
                                .setValue(DoublePlantBlock.HALF,net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER));
                        store.set(bx,top+2,bz,Blocks.TALL_GRASS.defaultBlockState()
                                .setValue(DoublePlantBlock.HALF,net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
                        written+=2;
                    } else {store.set(bx,top+1,bz,Blocks.SHORT_GRASS.defaultBlockState());written++;}
                }
                case DEAD_BUSH->{store.set(bx,top+1,bz,Blocks.DEAD_BUSH.defaultBlockState());written++;}
                default->{}
            }
        }
        return written;
    }
    /** Stands one bulrush {@code height} blocks tall on the ground at {@code top}: its foot, a stem in a three-block plant,
     *  and its head, each part waterlogged where it stands at or under the pond's water. WHOLE OR NOT AT ALL: every block
     *  it will stand in is looked at first, and if any of them is not open (air, or the pond's own water) nothing is laid,
     *  so no generated plant is a foot without a head, a head without a foot or a stem cut short under a block. The head
     *  is out of the water by the rule's own height ({@link PrairiePotholes#REED_TALLEST}); it is checked again here, and
     *  a plant whose head would stand in water is not laid either. Returns blocks written. */
    static int reed(Store store,int x,int z,int top,int height,int water,int maxY) {
        if(height<BulrushBlock.SHORTEST||height>BulrushBlock.TALLEST||top+height>=maxY-2) return 0;
        boolean ponded=water!=Integer.MIN_VALUE;
        if(ponded&&top+height<=water) return 0;
        for(int i=1;i<=height;i++) {
            var old=store.get(x,top+i,z);
            // Use the water the basin actually holds. A stale level must neither
            // turn air into a source nor drain a wet stem or a submerged head.
            if(ponded&&top+i<=water) {
                if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) return 0;
            } else if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) return 0;
        }
        for(int i=1;i<=height;i++) {
            int y=top+i;
            store.set(x,y,z,WorldgenContent.BULRUSH.state(BulrushBlock.part(i-1,height),ponded&&y<=water));
        }
        return height;
    }
    /** Blocks of ground under the top that are kept solid wherever a pond's water can stand in or against a column:
     *  deeper than the deepest pond ({@link PrairiePotholes#DEPTH_MAX}), so no void opens under its rim. */
    static final int SEAL=PrairiePotholes.DEPTH_MAX+1;
    /** Whether a pond's water can stand in this column or against it: in a pond, or within the lip the rule raises
     *  round one that holds water. */
    static boolean holdsWater(PrairiePotholes potholes,PrairiePotholes.Ground g,int x,int z) {
        if(g.inPond()) return true;
        var layout=potholes.layout(g.field());
        for(var p:layout.at(x,z)) {
            if(!p.ponded()) continue;
            if(layout.depthAt(p,x+.5,z+.5)<1+Math.max(.45,2.6/p.radius())+.25) return true;
        }
        return false;
    }
    /** Soil and loose ground a pothole is cut into: the soil family the surface pass lays, plus its sand and gravel. */
    static boolean loose(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.MUD)
                ||state.is(Blocks.CLAY)||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.SNOW);
    }
}
