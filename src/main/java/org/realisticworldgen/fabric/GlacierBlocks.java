package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;

/** R270. The blocks of a valley glacier, laid after the surface pass: a translation of {@link Glaciers}' answers into
 *  block states over any block store, so the generator builds a glacier in a chunk and a test builds one in memory by
 *  the same code.
 *
 *  Per column, whatever the rule says that column is. The ICE is filled from the ground the tongue lies on up to its own
 *  surface -- firn on top in the accumulation zone, grey dirty ice below the firn line, packed ice under that and blue
 *  ice deep in it, with the rubble it carries laid on the surface along its flanks and down its medial stripes -- and
 *  the crevasses and the cave at the snout are cut out of it as air, so they are holes a player falls into and a cave a
 *  player walks into rather than shapes drawn on the surface. The MORAINES are ridges of gravel, cobble and the
 *  country's own stone heaped on the ground. The FORELAND is stripped to the rock under it, which is what scoured means,
 *  with erratic boulders of the cirque's rock standing on it. The OUTWASH is floured over, the STREAM is cut and filled
 *  with its milky water, and the BERGS are rafts of ice floating off a calving front. */
final class GlacierBlocks {
    private GlacierBlocks() {}
    interface Store extends GlacierSurface.Store {}
    /** The country's own rock at a block, as the strata pass would lay it: what an erratic is made of. */
    interface Rock {
        BlockState of(Lithology.Unit unit,int x,int y,int z);
    }

    /** The rubble a moraine is built of: the frost-shattered load a glacier carries, mostly gravel with angular cobbles
     *  among it and the odd block of the country's own stone. */
    private static BlockState rubble(long seed,int x,int y,int z) {
        double u=Noise.unit(Noise.mix(seed^0x6D04L^((long)x*0x9E3779B97F4A7C15L)^((long)y*0x85157AF5D66D8415L)
                ^((long)z*0xC2B2AE3D27D4EB4FL)));
        return u<.58?Blocks.GRAVEL.defaultBlockState():u<.90?Blocks.COBBLESTONE.defaultBlockState()
                :Blocks.STONE.defaultBlockState();
    }
    /** Loose ground the ice scours off: the soil family the surface pass lays, and its sand, gravel and snow. */
    static boolean loose(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)
                ||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.SNOW)||state.is(Blocks.POWDER_SNOW);
    }

    static void build(Glaciers glaciers,long seed,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Rock rock,Store store) {
        build(glaciers,seed,minX,minZ,minY,maxY,ground,(x,z)->Integer.MIN_VALUE,rock,store);
    }
    /** As above, with {@code river} the top block of the model's own water in a column (the river the ice stands over),
     *  or MIN_VALUE where it holds none: the snout's cave and the crevasses are never cut through that water, nor beside
     *  it at a height it stands at. */
    static void build(Glaciers glaciers,long seed,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,java.util.function.IntBinaryOperator river,Rock rock,Store store) {
        if(!glaciers.touches(minX,minZ)) return;
        var air=Blocks.AIR.defaultBlockState();
        var water=Blocks.WATER.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var a=glaciers.at(bx,bz);
            if(a==null) continue;
            var layout=glaciers.layout(a.tongue());
            int surface=ground.applyAsInt(bx,bz);
            if(surface<=minY+4||surface>=maxY-8) continue;
            if(a.part()==Glaciers.Part.ICE) {
                // THE GROUND THE ICE STANDS ON IS THE MODEL'S, NOT A LID'S. The heightmap's top block can be a solid the surface pass laid
                // over a lake -- a block of snow, in the glacier's cold biome, on the water's top: MEDIUM's tongue 168 had one at 145 over
                // sixteen blocks of lake, and the ice, taking that lid for the ground, was laid from it up and left the lake under it.
                // The ice fills from the ground the rule measured the tongue against: where the real ground is lower (a channel cut
                // under it) that is the heightmap's, and where it is higher the rock simply stays, since the ice replaces only air,
                // water and plants.
                surface=Math.min(surface,(int)Math.floor(a.floor()+.5));
            }
            int top=(int)Math.floor(a.surface());
            if(top>=maxY-2) continue;
            switch(a.part()) {
                case ICE->{
                    // Wrapped copies use the trace's coordinates for drifts and veins.
                    // The nearest trace node is within one width and a step of the ice,
                    // well under half a planet. Keep all block access in this chunk.
                    int sx=bx,sz=bz;
                    if(layout.model.config.topology()==PlanetConfig.Topology.WRAPPED) {
                        int side=layout.model.config.side();
                        int node=Math.min(layout.nodes()-1,(int)(a.along()/Glaciers.NODE));
                        sx+=(int)Math.round((layout.px[node]-bx)/side)*side;
                        sz+=(int)Math.round((layout.pz[node]-bz)/side)*side;
                    }
                    // Anything the surface pass grew on this column goes under the ice; the ice itself starts at the
                    // ground and is not allowed to float over whatever was standing there.
                    for(int y=surface+1;y<=Math.min(maxY-2,Math.max(top,surface+3));y++) {
                        var over=store.get(bx,y,bz);
                        if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
                    }
                    for(int y=Math.max(minY+2,surface-1);y<=top;y++) {
                        var code=layout.code(a,bx,y,bz,surface);
                        if(code==Glaciers.Material.NONE) continue;
                        var old=store.get(bx,y,bz);
                        if(code==Glaciers.Material.AIR) {
                            // A crevasse and the cave are cut THROUGH whatever is there, which is the whole point of
                            // them: they are holes in the ice and not a pattern on it. But not through the meltwater river
                            // the snout stands over, which is the one thing under the ice that is not ice: cut through it,
                            // the cave left the river's surface block hanging over a gap of air with more river under that
                            // -- 571 faces of water against air at SMALL's first snout, 500 blocks newly wet the moment the
                            // square was ticked. Under the river's surface the cave is the river; beside it, at a height
                            // the river stands at, the ice is the river's bank and stays.
                            // Only the cave's: a crevasse over the model's water is cut like any other, its slot floored at the
                            // ice the water was displaced by, and held off the river by the same bank rule below.
                            if(y<=river.applyAsInt(bx,bz)&&layout.caveAir(bx+.5,y,bz+.5)) continue;
                            if(beside(river,bx,y,bz)) {
                                if(old.isAir()||old.canBeReplaced()) store.set(bx,y,bz,state(Glaciers.Material.PACKED_ICE,seed,bx,y,bz,a));
                                continue;
                            }
                            if(!old.isAir()) store.set(bx,y,bz,air);
                            continue;
                        }
                        // THE ICE DISPLACES THE WATER IT STANDS IN. The drainage knows nothing of the glacier (it runs after the
                        // ice is carved), so the fill left the valley's river and the lake in its rock basin lying over the
                        // ground the ice is laid on, and the ice used to skip every water block and be laid on top: ground,
                        // water, then thirty blocks of ice resting on the water -- 18% of the ice columns at the smoke's
                        // twenty-six sites, a lid over a river that ran out through the first opening and left the ice
                        // hanging. Ice standing on its bed pushes the water aside, so a solid code takes the block.
                        boolean wet=!old.getFluidState().isEmpty();
                        if(y>surface&&!old.isAir()&&!(old.canBeReplaced()&&!wet)&&!(wet&&code!=Glaciers.Material.WATER)) continue;
                        // At or under the ground the ice keeps what is there (it is the ground), except water: the heightmap
                        // can stand a block or two over a hollow that still holds some, and ice does not float on that either.
                        if(y<=surface&&code!=Glaciers.Material.WATER&&!(wet&&code!=Glaciers.Material.AIR)) continue;
                        store.set(bx,y,bz,state(code,seed,sx,y,sz,a));
                    }
                    GlacierSurface.valley(glaciers,a,bx,top,bz,surface,river,store,sx,sz);
                }
                case MORAINE->{
                    for(int y=surface+1;y<=Math.min(maxY-2,top);y++) {
                        var old=store.get(bx,y,bz);
                        if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                        store.set(bx,y,bz,rubble(seed,bx,y,bz));
                    }
                }
                case FORELAND->{
                    // Scoured: the loose ground the ice took away is gone, and the rock it planed is the surface. The
                    // soil is REPLACED rather than removed, so the ground keeps its height and nothing is left standing
                    // on air; the rock put there is the rock already under the column.
                    var under=store.get(bx,Math.max(minY+1,surface-3),bz);
                    if(!under.isSolid()||loose(under)) under=Blocks.STONE.defaultBlockState();
                    for(int y=surface;y>surface-2&&y>minY+2;y--) if(loose(store.get(bx,y,bz))) store.set(bx,y,bz,under);
                    if(surface+1<maxY-1) {
                        var over=store.get(bx,surface+1,bz);
                        if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,surface+1,bz,air);
                    }
                    int stand=layout.boulder(a,bx,bz);
                    for(int y=surface+1;y<=Math.min(maxY-2,surface+stand);y++) {
                        if(!store.get(bx,y,bz).isAir()) break;
                        store.set(bx,y,bz,rock.of(a.tongue().erratic(),bx,y,bz));
                    }
                }
                case OUTWASH->{
                    if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
                    if(loose(store.get(bx,surface,bz))||store.get(bx,surface,bz).isSolid())
                        store.set(bx,surface,bz,WorldgenContent.GLACIAL_FLOUR.defaultBlockState());
                    var over=store.get(bx,surface+1,bz);
                    if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,surface+1,bz,air);
                }
                case STREAM->{
                    int bed=(int)Math.floor(a.surface());
                    // A pitch too steep to hold a channel carries a cascade over wet floured rock and no standing
                    // water: a tube of water laid across a cliff face is what the first snout render showed.
                    int level=Double.isNaN(a.water())?bed-1:(int)Math.floor(a.water());
                    if(bed<=minY+2) continue;
                    for(int y=Math.min(maxY-2,surface+2);y>bed;y--) {
                        var old=store.get(bx,y,bz);
                        if(old.isAir()) continue;
                        store.set(bx,y,bz,y<=level?water:air);
                    }
                    store.set(bx,bed,bz,WorldgenContent.GLACIAL_FLOUR.defaultBlockState());
                }
                case BERG->{
                    int keel=(int)Math.ceil(a.floor());
                    if(surface>=keel) continue;// aground: nothing floats here
                    for(int y=keel;y<=Math.min(maxY-2,top);y++) {
                        var old=store.get(bx,y,bz);
                        if(!old.isAir()&&old.getFluidState().isEmpty()) continue;
                        store.set(bx,y,bz,state(layout.code(a,bx,y,bz,surface),seed,bx,y,bz,a));
                    }
                }
            }
        }
    }
    /** Whether the model's water stands at height y in a column beside this one. */
    private static boolean beside(java.util.function.IntBinaryOperator water,int x,int y,int z) {
        return water.applyAsInt(x+1,z)>=y||water.applyAsInt(x-1,z)>=y||water.applyAsInt(x,z+1)>=y||water.applyAsInt(x,z-1)>=y;
    }
    private static BlockState state(Glaciers.Material code,long seed,int x,int y,int z,Glaciers.At a) {
        return switch(code) {
            case FIRN->Blocks.SNOW_BLOCK.defaultBlockState();
            case DIRTY_ICE->WorldgenContent.DIRTY_ICE.defaultBlockState();
            case PACKED_ICE->Blocks.PACKED_ICE.defaultBlockState();
            case BLUE_ICE->Blocks.BLUE_ICE.defaultBlockState();
            case RUBBLE->rubble(seed,x,y,z);
            case FLOUR->WorldgenContent.GLACIAL_FLOUR.defaultBlockState();
            case WATER->Blocks.WATER.defaultBlockState();
            default->Blocks.AIR.defaultBlockState();
        };
    }
}
