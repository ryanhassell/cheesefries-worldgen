package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PatternedGround;

/** R223. The blocks of a patterned ground field and its pingos, laid after the surface pass: a translation of
 *  {@link PatternedGround}'s answers into block states over any block store, so the generator builds them in a chunk and a
 *  test builds them in memory by the same code.
 *
 *  In order, per chunk: every pingo reaching it is built first, from the finished ground up to its own surface — the frozen
 *  peat and gravel of the bed it lifted over a heart of packed and blue ice, with the ice showing where the summit crater
 *  fell in and where the dilation cracks tore the cover — and the columns it stands on are left to it. Then the network over
 *  the ground round them: each column is heaved or dropped by the block its cell asks for, its top laid as the sorted stone
 *  of a border, the peat of a centre, the ice of a wedge's crack or the heaved shoulder beside one, snow drifted where the
 *  wind puts it, and tundra sedge on what the snow leaves bare. */
final class PatternedGroundBlocks {
    private PatternedGroundBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The frost-shattered clasts a sorted border is made of: mostly gravel, with angular cobbles among it and the odd block
     *  of the country's own stone heaved whole out of the ground. */
    private static BlockState clast(long seed,int x,int z) {
        double u=Noise.unit(Noise.mix(seed^0xC1A5L^((long)x*0x9E3779B97F4A7C15L)^((long)z*0xC2B2AE3D27D4EB4FL)));
        return u<.60?Blocks.GRAVEL.defaultBlockState():u<.92?Blocks.COBBLESTONE.defaultBlockState():Blocks.STONE.defaultBlockState();
    }
    /** The fine ground of a centre: frozen peat, with the coarse silt and podzol of the drier patches through it. */
    private static BlockState fine(long seed,int x,int z) {
        // Read off a field rather than a per-block hash, so a centre is patches of one ground and not salt and pepper.
        double u=.5+.5*Noise.value(seed^0xF14EL,x/4.5,0,z/4.5);
        return u<.74?WorldgenContent.FROZEN_PEAT.defaultBlockState()
                :u<.92?Blocks.COARSE_DIRT.defaultBlockState()
                :u<.97?Blocks.PODZOL.defaultBlockState():Blocks.GRAVEL.defaultBlockState();
    }
    private static BlockState snow(int layers) {return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,Math.clamp(layers,1,8));}

    static void build(PatternedGround pg,long seed,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        if(!pg.touches(minX,minZ)) return;
        var air=Blocks.AIR.defaultBlockState();
        var peat=WorldgenContent.FROZEN_PEAT.defaultBlockState();
        int[] surfaces=new int[256];
        boolean[] mound=new boolean[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) surfaces[z*16+x]=ground.applyAsInt(minX+x,minZ+z);
        // The pingos first, so the network is never drawn on ground a mound is about to bury.
        for(var p:pg.near(minX,minZ,minX+15,minZ+15)) {
            for(int bz=Math.max(minZ,p.minZ());bz<=Math.min(minZ+15,p.maxZ());bz++) for(int bx=Math.max(minX,p.minX());bx<=Math.min(minX+15,p.maxX());bx++) {
                int slot=(bz-minZ)*16+bx-minX,surface=surfaces[slot];
                if(surface<=minY+4||p.top()+4>=maxY) continue;
                if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
                double h=PatternedGround.rise(p,bx+.5,bz+.5);
                if(h<.5) continue;
                mound[slot]=true;
                int top=surface;
                for(int y=surface+1;y<=Math.min(maxY-2,p.top()+2);y++) {
                    var code=PatternedGround.code(p,bx,y,bz,surface);
                    if(code==PatternedGround.Block.NONE) continue;
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) continue;
                    if(y==surface+1&&store.get(bx,y+1,bz).getBlock() instanceof DoublePlantBlock) store.set(bx,y+1,bz,air);
                    store.set(bx,y,bz,switch(code) {
                        case CORE->Blocks.BLUE_ICE.defaultBlockState();
                        case ICE->Blocks.PACKED_ICE.defaultBlockState();
                        default->shell(p,bx,y,bz,h);
                    });
                    top=y;
                }
                // Snow gathering round the mound's foot and scoured off its crest, which is where the wind puts it and
                // what leaves a pingo standing as a bare dark dome over a white plain; none of it on bare ice.
                if(top<=surface||top+1>=maxY-1||!store.get(bx,top+1,bz).isAir()) continue;
                var crown=store.get(bx,top,bz);
                if(crown.is(Blocks.PACKED_ICE)||crown.is(Blocks.BLUE_ICE)) continue;
                double lay=2.2*(.35+.7*(.5+.5*Noise.value(p.seed()^0x71L,bx/9.0,0,bz/9.0)))*(1-.9*h/Math.max(3,p.height()));
                int layers=(int)Math.clamp(Math.floor(lay),0,4);
                if(layers>0) store.set(bx,top+1,bz,snow(layers));
            }
        }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z,slot=z*16+x,surface=surfaces[slot];
            if(mound[slot]||surface<=minY+4||surface>=maxY-8) continue;
            var g=pg.ground(bx,bz);
            if(g==null) continue;
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            if(!loose(store.get(bx,surface,bz))&&!store.get(bx,surface,bz).isSolid()) continue;
            // Anything the surface pass grew on this column goes: the frost turns the ground over every year.
            for(int y=surface+1;y<=surface+2;y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
            }
            // The heave: a wedge trough is cut into the ground, a shoulder or a stone ridge stands over it.
            int top=surface;
            if(g.delta()<0) {
                for(int y=surface;y>surface+g.delta()&&y>minY+2;y--) if(loose(store.get(bx,y,bz))||store.get(bx,y,bz).isSolid()) {store.set(bx,y,bz,air);top=y-1;}
            } else if(g.delta()>0) {
                for(int y=surface+1;y<=surface+g.delta()&&y<maxY-2;y++) {
                    var old=store.get(bx,y,bz);
                    if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                    store.set(bx,y,bz,peat);top=y;
                }
            }
            // The top, and the two blocks under it: what the frost has sorted to this part of the cell.
            var face=switch(g.cell()) {
                case BORDER->clast(seed,bx,bz);
                case TROUGH->wedge(g,seed,bx,bz);
                case RIM->rim(g,seed,bx,bz);
                case CENTRE->fine(seed,bx,bz);
            };
            for(int y=top;y>top-3&&y>minY+2;y--) {
                var old=store.get(bx,y,bz);
                if(!loose(old)&&!old.is(Blocks.GRAVEL)&&!old.is(Blocks.COBBLESTONE)&&!old.isSolid()) break;
                if(y==top) store.set(bx,y,bz,face);
                else if(loose(old)) store.set(bx,y,bz,y==top-1&&g.cell()==PatternedGround.Cell.BORDER?Blocks.GRAVEL.defaultBlockState():peat);
            }
            if(top+1>=maxY-1||!store.get(bx,top+1,bz).isAir()) continue;
            if(g.snow()>0) {store.set(bx,top+1,bz,snow(g.snow()));continue;}
            // What the snow leaves bare: tundra sedge on the fine ground, a dwarf shrub on the stone, and now and then a
            // block the frost has heaved whole out of the ground and left standing on it.
            if(g.cell()!=PatternedGround.Cell.TROUGH&&g.strength()>.25
                    &&Noise.unit(Noise.mix(seed^0xB0D5L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0x632BE59BD9B4E019L)))<.004) {
                store.set(bx,top+1,bz,clast(seed^7,bx,bz));continue;
            }
            switch(g.plant()) {
                case GRASS->store.set(bx,top+1,bz,Blocks.SHORT_GRASS.defaultBlockState());
                case DRY_GRASS->store.set(bx,top+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
                case DEAD_BUSH->store.set(bx,top+1,bz,Blocks.DEAD_BUSH.defaultBlockState());
                default->{}
            }
        }
    }
    /** A pingo's cover: the peat and silt of the bed it lifted, with gravel where the flank is steepest and the fines have
     *  washed off it. */
    private static BlockState shell(PatternedGround.Pingo p,int x,int y,int z,double h) {
        // Patches rather than confetti, read off a field of the ground plane, and stonier the higher up the flank the
        // column stands: the fines wash off a pingo's shoulders and gather round its foot.
        double u=.5+.5*Noise.value(p.seed()^0x5E11L,x/5.5,0,z/5.5);
        double steep=Noise.clamp(h/Math.max(3,p.height()*.8),0,1);
        return u<.16+.34*steep?Blocks.GRAVEL.defaultBlockState()
                :u<.30+.34*steep?Blocks.COARSE_DIRT.defaultBlockState():WorldgenContent.FROZEN_PEAT.defaultBlockState();
    }
    /** The floor of an ice wedge's crack: the wedge's own ice where the ground is wet enough to have fed one, else the peat
     *  the crack is cut into. */
    private static BlockState wedge(PatternedGround.Ground g,long seed,int x,int z) {
        double u=Noise.unit(Noise.mix(seed^0x1CE0L^((long)x*0x632BE59BD9B4E019L)^((long)z*0x9E3779B97F4A7C15L)));
        return g.strength()>.5&&g.field().wetness()>.5&&u<.35+.4*g.strength()?Blocks.ICE.defaultBlockState()
                :WorldgenContent.FROZEN_PEAT.defaultBlockState();
    }
    /** A trough's shoulder: peat heaved up with the stones the crack threw out of itself. */
    private static BlockState rim(PatternedGround.Ground g,long seed,int x,int z) {
        double u=Noise.unit(Noise.mix(seed^0x71ADL^((long)x*0x85157AF5D66D8415L)^((long)z*0x632BE59BD9B4E019L)));
        return u<.22+.3*g.strength()?Blocks.GRAVEL.defaultBlockState():WorldgenContent.FROZEN_PEAT.defaultBlockState();
    }
    /** Soil and loose ground the frost turns over: the soil family the surface pass lays, and its sand, gravel and snow. */
    static boolean loose(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)
                ||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.SNOW)||state.is(WorldgenContent.FROZEN_PEAT);
    }
}
