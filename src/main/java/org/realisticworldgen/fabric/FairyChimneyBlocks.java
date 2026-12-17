package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.FairyChimneys;

/** R219. The blocks of a fairy chimney field, laid after the surface pass: a translation of {@link FairyChimneys}' answers into
 *  block states over any block store, so the generator builds them in a chunk and a test builds them in memory by the same code.
 *
 *  In order, per chunk: the field's tuff, where the sheet is pale, is laid as ignimbrite from each column's ground down past the
 *  lowest ground beside it (so a cliff shows it top to bottom); the soil is stripped to bare tuff where {@link FairyChimneys#ground}
 *  says the rain washes it off, or turned to coarse dirt in patches; the chimneys are laid, their bodies ignimbrite, their caps
 *  the sheet's lava lid or its welded tuff; then the dry grass and dead bushes on the soil that is left. */
final class FairyChimneyBlocks {
    private FairyChimneyBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** The lava lid a cap is made of, chosen by the caller from the region's own rock. */
    interface Palette {
        BlockState lid(FairyChimneys.Field field,int x,int y,int z);
    }
    /** A cap of welded ignimbrite: the dense, darker top of the flow, which is vanilla's own tuff, grey against the pale sheet. */
    static final BlockState WELDED=Blocks.TUFF.defaultBlockState();

    static void build(FairyChimneys fc,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Palette palette,Store store) {
        if(!fc.touches(minX,minZ)) return;
        var ignimbrite=WorldgenContent.IGNIMBRITE.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        int[] surfaces=new int[256];
        FairyChimneys.Ground[] grounds=new FairyChimneys.Ground[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            int surface=ground.applyAsInt(bx,bz);surfaces[z*16+x]=surface;
            var reach=fc.field(bx,bz,FairyChimneys.PALE_REACH);
            if(reach==null||surface<=minY+4||surface>=maxY-2) continue;
            // The pale sheet, down past the lowest ground beside the column.
            int bottom=Math.max(minY+1,Math.min(surface,fc.lowestAround(bx,bz))-3);
            for(int y=surface;y>=bottom;y--) if(store.get(bx,y,bz).is(Blocks.TUFF)&&FairyChimneys.pale(reach,bx,y,bz)) store.set(bx,y,bz,ignimbrite);
            var g=fc.ground(bx,bz);
            if(g==null) continue;
            var top=store.get(bx,surface,bz);
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            grounds[z*16+x]=g;
            if(g.floor()==FairyChimneys.Floor.BARE) {
                // Stripped: the soil and loose ground over the tuff are gone, down to four blocks.
                for(int y=surface;y>surface-4&&loose(store.get(bx,y,bz));y--)
                    store.set(bx,y,bz,FairyChimneys.pale(g.field(),bx,y,bz)?ignimbrite:WELDED);
                var over=store.get(bx,surface+1,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) {
                    store.set(bx,surface+1,bz,air);
                    if(store.get(bx,surface+2,bz).getBlock() instanceof DoublePlantBlock) store.set(bx,surface+2,bz,air);
                }
            } else if(g.floor()==FairyChimneys.Floor.COARSE&&(top.is(Blocks.GRASS_BLOCK)||top.is(Blocks.DIRT)))
                store.set(bx,surface,bz,Blocks.COARSE_DIRT.defaultBlockState());
        }
        for(var c:fc.near(minX,minZ,minX+15,minZ+15)) {
            var field=fc.field((int)Math.floor(c.x()),(int)Math.floor(c.z()),FairyChimneys.PALE_REACH);
            for(int bz=Math.max(minZ,c.minZ());bz<=Math.min(minZ+15,c.maxZ());bz++) for(int bx=Math.max(minX,c.minX());bx<=Math.min(minX+15,c.maxX());bx++) {
                int surface=surfaces[(bz-minZ)*16+bx-minX];
                if(surface<=minY+4||c.top()>=maxY-2) continue;
                if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
                for(int y=Math.max(minY+1,c.base()-FairyChimneys.FOOT);y<=c.top();y++) {
                    var code=FairyChimneys.code(c,bx,y,bz);
                    if(code==FairyChimneys.Block.NONE) continue;
                    var old=store.get(bx,y,bz);
                    if(y<=surface) {
                        // Under the ground the chimney is the ground's own rock; only soil and loose ground are turned to its tuff.
                        if(!loose(old)) continue;
                    } else if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) continue;
                    BlockState state=code==FairyChimneys.Block.BODY?ignimbrite:c.welded()||field==null?WELDED:palette.lid(field,bx,y,bz);
                    store.set(bx,y,bz,state);
                    // A double plant cut at its foot loses its top half too.
                    if(y==surface+1&&store.get(bx,y+1,bz).getBlock() instanceof DoublePlantBlock&&FairyChimneys.code(c,bx,y+1,bz)==FairyChimneys.Block.NONE)
                        store.set(bx,y+1,bz,air);
                }
            }
        }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            var g=grounds[z*16+x];
            if(g==null||g.plant()==FairyChimneys.Plant.NONE||g.floor()==FairyChimneys.Floor.BARE) continue;
            int bx=minX+x,bz=minZ+z,surface=surfaces[z*16+x];
            var top=store.get(bx,surface,bz);
            if(!StoneForestBlocks.soil(top)||!store.get(bx,surface+1,bz).isAir()) continue;
            switch(g.plant()) {
                case DRY_GRASS -> store.set(bx,surface+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
                case GRASS -> store.set(bx,surface+1,bz,Blocks.SHORT_GRASS.defaultBlockState());
                case DEAD_BUSH -> store.set(bx,surface+1,bz,Blocks.DEAD_BUSH.defaultBlockState());
                case TALL_DRY_GRASS -> store.set(bx,surface+1,bz,Blocks.TALL_DRY_GRASS.defaultBlockState());
                default -> {}
            }
        }
    }
    /** Soil and loose ground the rain can carry off a slope: the soil family the surface pass lays, and its sand and gravel. */
    static boolean loose(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.RED_SAND);
    }
}
