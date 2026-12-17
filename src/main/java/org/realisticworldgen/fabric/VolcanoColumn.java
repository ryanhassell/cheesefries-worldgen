package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.AshBeds;
import org.realisticworldgen.fabric.wood.Wood;
import org.realisticworldgen.planet.ColumnarBasalt;
import org.realisticworldgen.planet.LaharFill;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.Volcanoes;

/** VO-16b (design 2.2). The volcanic column: the one function that says which block a volcano's ground is at a depth under its
 *  top. It was a loop body in {@code PlanetChunkGenerator}; later cards (VO-17a's tephra bands, VO-23) edit THIS and not the
 *  generator. Block = f(rock type, age, depth) only, with no noise inside a flow unit: a lava flow is one rock with one surface
 *  that changes at its edge, not every three blocks (the old 3D-noise mix of basalt, blackstone and andesite was the speckle).
 *
 *  <p>Fresh pahoehoe is the ropy {@code pahoehoe_basalt} over smooth basalt; aa is blackstone over basalt; a blocky andesite flow is
 *  blackstone when fresh and andesite after; weathered aa shows {@code oxide_rock} in a few units of its own, and only where the column is dry;
 *  cinder is the dark falling {@code cinder}; fresh tephra is {@code ash_layer} at eight layers. The moss and lichen patches of a
 *  middle-aged flow are VO-17b's decoration, laid above this ground. */
public final class VolcanoColumn {
    private VolcanoColumn() {}

    /** Age bands of design 2.2: fresh, young, middle-aged (over {@link Volcanoes#SOIL_AGE} the column keeps soil and is never asked). */
    public static final double FRESH=Volcanoes.FRESH_FLOW,YOUNG=.5;
    /** The share of weathered aa flow units that show oxide rock, and only where the column is dry (the only rust tone of the family:
     *  a rainforest or a green hill keeps none, and even a desert keeps few). */
    public static final double OXIDE_SHARE=.15;
    /** Moisture under which a column is dry (the desert-and-savanna side of the climate, as RevealedTerrain draws it). */
    public static final double DRY_MOISTURE=.35;

    /** The block a volcanic ground lays {@code depth} blocks under its top at (x, y, z). {@code below} is the block under that
     *  one as it stands now (loose cinder laid over a cave's air is welded into basalt, or it would pour into the cave). */
    public static BlockState lay(Volcanoes.Ground g,int depth,long seed,int x,int y,int z,BlockState below) {
        // VO-23. A snow or ice cap is the top of the column, over whatever the ground would have laid there.
        if(g.snow()!=null&&depth<g.snow().thickness()) return capBlock(g.snow(),depth,x,z);
        // VX-11. A lahar valley's floor is the stack of the buried forests, whatever the ground would have laid there.
        if(g.strata()!=null&&g.strata().lahar()!=null&&depth<LaharFill.DEPTH) return laharBlock(g.strata().lahar(),depth,x,z);
        BlockState laid=bedded(g,depth,x,z);
        // VX-1. Lava rock (a flow unit's own rock, or a lava bed of a cut) is columnar basalt where the ground says so.
        var columnar=laid==null?(g.flowUnit()?columnar(g,depth,seed,x,y,z):null):laid.is(Blocks.BASALT)?columnar(g,depth,seed,x,y,z):null;
        if(columnar!=null) laid=columnar;
        else if(laid==null) laid=g.flowUnit()?flowBlock(g,depth):cover(depth==0?g.top():g.under(),depth);
        boolean hanging=below.isAir()||!below.getFluidState().isEmpty();
        if(hanging&&AshLayerBlock.isAshLayer(laid)&&laid.getValue(AshLayerBlock.LAYERS)==AshLayerBlock.MAX_LAYERS&&depth>0) laid=Blocks.TUFF.defaultBlockState();
        if(laid.getBlock() instanceof net.minecraft.world.level.block.FallingBlock&&hanging) laid=VolcanoContent.welded(laid);
        return laid;
    }

    /** VX-11 (design section 10). The wood of the drowned forest: the vanilla wood of its tree, stripped (a mudflow takes the bark off). */
    public static Wood woodOf(LaharFill.Tree tree) {
        return switch(tree) {
            case OAK->Wood.OAK;case SPRUCE->Wood.SPRUCE;case BIRCH->Wood.BIRCH;case JUNGLE->Wood.JUNGLE;case ACACIA->Wood.ACACIA;case DARK_OAK->Wood.DARK_OAK;
        };
    }
    /** VX-11. The block of a lahar valley's fill at a depth: vanilla mud, packed mud, podzol and coarse dirt for the buried forest floors, and the
     *  drowned wood's stripped logs lying along x or z (a trunk stands up). */
    public static BlockState laharBlock(Volcanoes.Lahar lahar,int depth,int x,int z) {
        var log=woodOf(lahar.tree()).stripped().defaultBlockState();
        return switch(LaharFill.piece(lahar.seed(),depth,x,z)) {
            case MUD -> Blocks.MUD.defaultBlockState();
            case PACKED_MUD -> Blocks.PACKED_MUD.defaultBlockState();
            case PODZOL -> Blocks.PODZOL.defaultBlockState();
            case COARSE_DIRT -> Blocks.COARSE_DIRT.defaultBlockState();
            case LOG_X -> log.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,net.minecraft.core.Direction.Axis.X);
            case LOG_Z -> log.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,net.minecraft.core.Direction.Axis.Z);
            case TRUNK -> log.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,net.minecraft.core.Direction.Axis.Y);
        };
    }

    /** VX-1 (design section 10). The block of a columnar basalt column at a depth, or null where the column is not columnar: vanilla basalt (axis y, the
     *  prism), smooth basalt for the joints between prisms, and polished basalt for the flat top of a prism. {@code y} is the block's own height, so the
     *  column's top is {@code y + depth}. */
    static BlockState columnar(Volcanoes.Ground g,int depth,long seed,int x,int y,int z) {
        return switch(ColumnarBasalt.piece(g,seed,y+depth,x,z,depth)) {
            case NONE -> null;
            case BODY -> Blocks.BASALT.defaultBlockState();
            case JOINT -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case CAP -> Blocks.POLISHED_BASALT.defaultBlockState();
        };
    }

    /** VX-7. Whether a block is hard host rock a regional ash bed may replace: not air, not a fluid, and as hard as sandstone or harder (so
     *  never soil, grass, sand, gravel, leaves, snow, ice or clay: the country's loose cover stays what it is). */
    public static boolean hostRock(BlockState s) {
        return !s.isAir()&&s.getFluidState().isEmpty()&&s.getDestroySpeed(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,net.minecraft.core.BlockPos.ZERO)>=HOST_HARDNESS;
    }
    /** Sandstone's hardness: the softest rock a bed replaces. */
    public static final float HOST_HARDNESS=.8f;

    /** VX-7 (design section 10). The block a regional ash bed lays in a cut at a position, or null where the rock is the country's own. {@code bed} is
     *  {@link AshBeds#bedAt}'s answer at this height; {@code old} is the block that stands there now and {@code below} the one under it. A bed over a void
     *  (a cave, the foot of a cliff) is welded to tuff, as the cover of a volcano's flank is, or its loose ash and gravel would fall. */
    public static BlockState ashBed(AshBeds.Bed bed,BlockState old,BlockState below) {
        if(bed==null||!hostRock(old)) return null;
        boolean hanging=below.isAir()||!below.getFluidState().isEmpty();
        return switch(bed) {
            case ASH -> hanging?Blocks.TUFF.defaultBlockState():VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS,AshLayerBlock.MAX_LAYERS);
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case GRAVEL -> hanging?Blocks.TUFF.defaultBlockState():Blocks.GRAVEL.defaultBlockState();
            case CALCITE -> Blocks.CALCITE.defaultBlockState();
        };
    }

    /** A soft cover rests on the original volcanic block. Put the first solid block at the same
     *  elevation so seven layers meet a full block with only a one-layer step. Ice stays at its
     *  model elevation because the cave planner uses its full depth for the roof. */
    public static Volcanoes.Ground beneathCover(Volcanoes.Ground g) {
        var cap=g.snow();
        if(cap==null||cap.ice())return g;
        var rest=cap.thickness()>1?new Volcanoes.Cap(false,cap.thickness()-1,cap.seed(),cap.rise()):null;
        return new Volcanoes.Ground(g.top(),g.under(),g.depth(),g.chimney(),g.age(),g.unit(),g.dry(),g.strata(),rest,g.sea());
    }

    /** The top of a snow mantle or a block within the permanent ice cap. */
    public static BlockState capBlock(Volcanoes.Cap cap,int depth,int x,int z) {
        if(depth==0&&cap.layers()>0)
            return Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS,cap.layers());
        if(!cap.ice())return Blocks.SNOW_BLOCK.defaultBlockState();
        if(depth==0)return (snowPatch(cap.seed(),x,z)?Blocks.SNOW_BLOCK:Blocks.PACKED_ICE).defaultBlockState();
        return (cap.thickness()>=4&&depth>=cap.thickness()-2?Blocks.BLUE_ICE:Blocks.PACKED_ICE).defaultBlockState();
    }

    /** A white patch is the union of all complete 3 by 3 footprints in the original noise field.
     *  Each column checks only the nine footprints containing it, including across chunk edges. */
    static boolean snowPatch(long seed,int x,int z) {
        if(!white(seed,x,z))return false;
        for(int dz=-2;dz<=0;dz++)for(int dx=-2;dx<=0;dx++) {
            boolean full=true;
            for(int j=0;j<3&&full;j++)for(int i=0;i<3;i++)
                if(!white(seed,x+dx+i,z+dz+j)){full=false;break;}
            if(full)return true;
        }
        return false;
    }

    private static boolean white(long seed,int x,int z) {
        return Noise.value(seed^0x1CEL,x/17.0,.2,z/17.0)<=.25;
    }

    /** VO-17a (design 2.3). The block the beds of a cut, or a gully floor's reworked ash, lay at a depth, or null where the column
     *  shows only its top unit (gentle ground, an interfluve, or the top unit's own depth). A steep face shows the bed that is
     *  {@code depth + cut} blocks under the edifice's uneroded surface, so beds drape the old cone; a flow unit keeps its own top
     *  block (a flow's skin is its surface). A gully floor is ash_layer over gravel: the ash the water carried down. */
    static BlockState bedded(Volcanoes.Ground g,int depth,int x,int z) {
        var st=g.strata();
        if(st==null) return null;
        if(st.floor()) {
            if(depth==0) return VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS,FLOOR_ASH_MIN+(int)Math.floor((AshLayerBlock.MAX_LAYERS-FLOOR_ASH_MIN)*Noise.unit(Noise.mix(st.seed()^0xF100L^x*0x9E3779B97F4A7C15L^z*0x632BE59BD9B4E019L))));
            return depth<=FLOOR_GRAVEL?Blocks.GRAVEL.defaultBlockState():null;
        }
        if(!st.steep()||g.flowUnit()&&depth==0) return null;
        return switch(Volcanoes.bedOf(st,depth,x,z)) {
            case TOP -> null;
            case ASH -> VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS,AshLayerBlock.MAX_LAYERS);
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case LAVA -> (st.silica()>=Volcanoes.SILICIC?Blocks.ANDESITE:Blocks.BASALT).defaultBlockState();
            case CALCITE -> Blocks.CALCITE.defaultBlockState();
        };
    }
    /** A gully floor's ash is this many layers or more (up to a full block), over {@link #FLOOR_GRAVEL} blocks of gravel. */
    static final int FLOOR_ASH_MIN=4,FLOOR_GRAVEL=2;

    /** A lava flow unit's rock at a depth under its top. */
    static BlockState flowBlock(Volcanoes.Ground g,int depth) {
        double age=g.age();
        Block block=switch(g.top()) {
            case PAHOEHOE -> depth==0&&age<FRESH?VolcanoContent.PAHOEHOE_BASALT
                    :depth>=3?Blocks.BASALT:Blocks.SMOOTH_BASALT;
            case AA -> depth>0?Blocks.BASALT
                    :age<YOUNG?Blocks.BLACKSTONE
                    :g.dry()&&Noise.unit(g.unit()^0x0C1DEL)<OXIDE_SHARE?VolcanoContent.OXIDE_ROCK:Blocks.BASALT;
            case ANDESITE -> depth==0&&age<FRESH?Blocks.BLACKSTONE:Blocks.ANDESITE;
            default -> throw new IllegalStateException("not a lava flow cover: "+g.top());
        };
        return block.defaultBlockState();
    }

    /** A cover that is not a lava flow unit's (tephra, tuff, pumice, sulfur, a dome's rock), at a depth. */
    static BlockState cover(Volcanoes.Cover cover,int depth) {
        return switch(cover) {
            case CINDER -> VolcanoContent.CINDER.defaultBlockState();
            // Fresh tephra is eight layers of ash (a full block) on top; the ash under it is the tuff it welds into.
            case ASH -> depth==0?VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS,AshLayerBlock.MAX_LAYERS)
                    :Blocks.TUFF.defaultBlockState();
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case IGNIMBRITE -> WorldgenContent.IGNIMBRITE.defaultBlockState();
            case PUMICE -> WorldgenContent.PUMICE.defaultBlockState();
            case SULFUR -> Blocks.SULFUR.defaultBlockState();
            case POTENT_SULFUR -> Blocks.POTENT_SULFUR.defaultBlockState();
            case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
            case PAHOEHOE -> (depth>=3?Blocks.BASALT:Blocks.SMOOTH_BASALT).defaultBlockState();
            case AA -> (depth==0?Blocks.BLACKSTONE:Blocks.BASALT).defaultBlockState();
            case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
        };
    }

    /** VO-18 (2.4). The blocks of a fumarole's chimney, from the ground block of the vent's centre up: index 0 replaces that ground block with
     *  {@code magma_block} (the mouth, which burns), 1 to {@code chimney-1} are sulfur (potent sulfur on a rich vent), and index {@code chimney} is the
     *  potent-sulfur orifice the client's steam leaves from, which is always the TOP block (a tip above it would hide it from the steam). */
    public static BlockState[] ventStack(Volcanoes.Ground g,boolean rich) {
        int n=g.chimney();
        if(n<=0) return new BlockState[0];
        var out=new BlockState[n+1];
        out[0]=Blocks.MAGMA_BLOCK.defaultBlockState();
        for(int i=1;i<n;i++) out[i]=(rich?Blocks.POTENT_SULFUR:Blocks.SULFUR).defaultBlockState();
        out[n]=Blocks.POTENT_SULFUR.defaultBlockState();
        return out;
    }
    /** VO-18. Whether a sulfur crust column (a fumarole's patch, no chimney) carries a pointed sulfur spike standing on it: about one in eight, so the
     *  spikes stand about the mouth in ones and twos and never in a lawn. */
    public static boolean rimSpike(Volcanoes.Ground g,long seed,int x,int z) {
        if(g.chimney()>0||g.top()!=Volcanoes.Cover.SULFUR&&g.top()!=Volcanoes.Cover.POTENT_SULFUR) return false;
        return Noise.unit(Noise.mix(seed^0x5B1CE5L^x*0x9E3779B97F4A7C15L^z*0x632BE59BD9B4E019L))<SPIKE_SHARE;
    }
    /** The share of sulfur crust columns that carry a spike. */
    public static final double SPIKE_SHARE=.125;
    /** The pointed sulfur spike a crust column carries, standing up. */
    public static BlockState spike() {
        return Blocks.SULFUR_SPIKE.defaultBlockState().setValue(net.minecraft.world.level.block.SpeleothemBlock.TIP_DIRECTION,net.minecraft.core.Direction.UP)
                .setValue(net.minecraft.world.level.block.SpeleothemBlock.THICKNESS,net.minecraft.world.level.block.state.properties.SpeleothemThickness.TIP);
    }

    /** Every block this column can lay: the BINDING BLOCK MAP's set for the ground (a test reads it, and fails if a block outside it is
     *  ever returned). */
    public static Set<Block> allowed() {
        var out=new HashSet<Block>();
        out.add(VolcanoContent.PAHOEHOE_BASALT);out.add(VolcanoContent.OXIDE_ROCK);out.add(VolcanoContent.CINDER);out.add(VolcanoContent.ASH_LAYER);
        out.add(WorldgenContent.IGNIMBRITE);out.add(WorldgenContent.PUMICE);
        out.add(Blocks.SMOOTH_BASALT);out.add(Blocks.BASALT);out.add(Blocks.BLACKSTONE);out.add(Blocks.ANDESITE);out.add(Blocks.TUFF);
        out.add(Blocks.SULFUR);out.add(Blocks.OBSIDIAN);
        // VO-18: the rich vents' crust (the chimney's mouth and spike tips are laid by {@link #ventStack} and {@link #rimSpike}, not by the ground).
        out.add(Blocks.POTENT_SULFUR);
        // VO-17a: the beds of a cut and a gully floor's reworked ash.
        out.add(Blocks.GRAVEL);out.add(Blocks.CALCITE);
        // VX-1: the flat tops of columnar basalt's prisms (its body is basalt, its joints smooth basalt).
        out.add(Blocks.POLISHED_BASALT);
        // VX-11: the buried forests of a lahar valley (vanilla mud and the drowned wood's stripped logs, with the forest floor's soil).
        out.add(Blocks.MUD);out.add(Blocks.PACKED_MUD);out.add(Blocks.PODZOL);out.add(Blocks.COARSE_DIRT);
        for(var t:LaharFill.Tree.values()) out.add(woodOf(t).stripped());
        return out;
    }
    /** VO-23 (2.13). The vanilla blocks of a high cone's snow and ice cap: not volcanic blocks, so not in {@link #allowed()}, which is the binding map. */
    public static Set<Block> capBlocks() {return Set.of(Blocks.SNOW_BLOCK,Blocks.PACKED_ICE,Blocks.BLUE_ICE);}
}
