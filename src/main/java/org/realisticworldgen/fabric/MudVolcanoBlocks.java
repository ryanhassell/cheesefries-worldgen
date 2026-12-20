package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.MudVolcanoes;
import org.realisticworldgen.planet.Noise;

/** R224. The blocks of a mud volcano field, laid after the surface pass: a translation of {@link MudVolcanoes}' answers into
 *  block states over any block store, so the generator builds a field in a chunk and a test builds one in memory by the same
 *  code.
 *
 *  In order, per chunk: the ground the field has taken is dressed (dried crust over most of it, vanilla mud in the wet
 *  hollows, clay where the crust has been stripped, the surface pass's own soil left where the mud has not reached); then
 *  every edifice reaching the chunk is laid, column by column, from {@link MudVolcanoes#surface} — the solid body up from the
 *  ground, the crater cut into it, the mud standing in the crater with its top block bubbling, and the tongues draped over
 *  whatever that leaves; then dry grass and dead bushes on the soil that is left.
 *
 *  Nothing can float, by construction rather than by a repair pass: an edifice is a HEIGHT over the ground, and every column
 *  it lays is filled from the ground up to that height. */
final class MudVolcanoBlocks {
    private MudVolcanoBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** How deep under the skin the body stops being fresh grey mud and becomes the old, compacted breccia. */
    private static final int SKIN=3;

    static void build(MudVolcanoes mv,long seed,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        if(!mv.touches(minX,minZ)) return;
        var grey=WorldgenContent.GREY_MUD.defaultBlockState();
        var bubbling=grey.setValue(GreyMudBlock.BUBBLING,true);
        var dried=WorldgenContent.DRIED_MUD.defaultBlockState();
        var packed=Blocks.PACKED_MUD.defaultBlockState();
        var clay=Blocks.CLAY.defaultBlockState();
        var wetMud=Blocks.MUD.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        var near=mv.near(minX,minZ,minX+15,minZ+15);
        int[] surfaces=new int[256];
        MudVolcanoes.Surface[] forms=new MudVolcanoes.Surface[256];
        MudVolcanoes.Ground[] grounds=new MudVolcanoes.Ground[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            int surface=ground.applyAsInt(bx,bz);surfaces[z*16+x]=surface;
            if(surface<=minY+4||surface>=maxY-2) continue;
            // Check the entire cut and fill against the original column. Even the first
            // dressing pass must leave it alone when the crater cannot be built.
            var form=near.isEmpty()?null:MudVolcanoes.surface(near,bx,bz,surface);
            if(form!=null) {
                if(!prepareColumn(store,bx,bz,surface,minY,maxY,form)) continue;
                forms[z*16+x]=form;
            }
            var g=mv.ground(bx,bz);
            if(g==null||g.floor()==MudVolcanoes.Floor.KEEP) {grounds[z*16+x]=g;continue;}
            grounds[z*16+x]=g;
            var top=store.get(bx,surface,bz);
            if(!loose(top)) continue;
            var over=store.get(bx,surface+1,bz);
            if(!clearable(over)) continue;
            store.set(bx,surface,bz,switch(g.floor()) {
                case CRUST -> dried;
                case MUD -> wetMud;
                case CLAY -> clay;
                default -> top;
            });
            // Under the dressing the ground is the mud itself, two blocks of it, so a cut or a footprint shows mud and not soil.
            for(int y=surface-1;y>surface-3&&loose(store.get(bx,y,bz));y--) store.set(bx,y,bz,clay);
            if(!over.isAir()) {
                store.set(bx,surface+1,bz,air);
                removeUpper(store,bx,surface+1,bz,over);
            }
        }
        if(!near.isEmpty()) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z,surface=surfaces[z*16+x];
            var s=forms[z*16+x];
            if(s==null) continue;
            // The body: filled from the ground it stands on up to its own height, so it can never stand on air. A crater's
            // floor cut below that ground is lined with the same mud, so the pan a salse holds is mud and not grass.
            int body=s.solid();
            if(body>surface) for(int y=surface+1;y<=Math.min(body,maxY-2);y++) {
                store.set(bx,y,bz,body(seed,bx,y,bz,body-y,s.wet(),grey,dried,packed,clay));
            }
            if(s.crater()) {
                // The crater is cut: everything over the mud, up to the rim the edifice reaches, is opened.
                int open=Math.max(s.pool(),body);
                for(int y=open+1;y<=Math.min(Math.max(surface,s.clearTo()),maxY-2);y++) {
                    var old=store.get(bx,y,bz);
                    if(old.isAir()||!old.getFluidState().isEmpty()) continue;
                    store.set(bx,y,bz,air);
                }
                if(body<=surface) for(int y=body;y>body-SKIN&&y>minY+1;y--) {
                    var old=store.get(bx,y,bz);
                    if(old.isAir()) continue;
                    store.set(bx,y,bz,body(seed,bx,y,bz,body-y,s.wet(),grey,dried,packed,clay));
                }
                for(int y=body+1;y<=Math.min(s.pool(),maxY-2);y++) store.set(bx,y,bz,y==s.pool()?bubbling:grey);
            }
            // The tongues drape over what is there, cone flank or plain: fresh grey at the head and along the middle, pale
            // cracked crust at the toe and both margins.
            if(s.drape()>0) {
                int on=Math.max(body,surface);
                for(int y=on+1;y<=Math.min(on+s.drape(),maxY-2);y++) {
                    store.set(bx,y,bz,body(seed,bx,y,bz,on+s.drape()-y,s.wet(),grey,dried,packed,clay));
                }
            }
        }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            var g=grounds[z*16+x];
            if(g==null||g.plant()==MudVolcanoes.Plant.NONE||g.floor()!=MudVolcanoes.Floor.KEEP) continue;
            int bx=minX+x,bz=minZ+z,surface=surfaces[z*16+x];
            var under=store.get(bx,surface,bz);
            if(mud(under)||under.hasBlockEntity()||!under.getFluidState().isEmpty()
                    ||!StoneForestBlocks.soil(under)||!store.get(bx,surface+1,bz).isAir()) continue;
            switch(g.plant()) {
                case DRY_GRASS -> store.set(bx,surface+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
                case TALL_DRY_GRASS -> store.set(bx,surface+1,bz,Blocks.TALL_DRY_GRASS.defaultBlockState());
                case DEAD_BUSH -> store.set(bx,surface+1,bz,Blocks.DEAD_BUSH.defaultBlockState());
                default -> {}
            }
        }
    }
    private static boolean clearable(BlockState state) {
        return state.isAir()||state.canBeReplaced()&&!state.hasBlockEntity()&&state.getFluidState().isEmpty();
    }

    private static void removeUpper(Store store,int x,int y,int z,BlockState lower) {
        if(!(lower.getBlock() instanceof DoublePlantBlock)||lower.getValue(DoublePlantBlock.HALF)!=DoubleBlockHalf.LOWER) return;
        var upper=store.get(x,y+1,z);
        if(upper.is(lower.getBlock())&&upper.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.UPPER&&clearable(upper))
            store.set(x,y+1,z,Blocks.AIR.defaultBlockState());
    }

    private static boolean prepareColumn(Store store,int x,int z,int surface,int minY,int maxY,MudVolcanoes.Surface s) {
        int bottom=s.crater()&&s.solid()<=surface?s.solid()-SKIN+1:surface;
        int top=Math.max(surface,s.solid());
        top=s.crater()?Math.max(top,Math.max(s.clearTo(),s.pool())):top+s.drape();
        if(bottom<=minY+1||top>=maxY-1) return false;
        if(top==surface&&!clearable(store.get(x,surface+1,z))) return false;
        for(int y=bottom;y<=surface;y++) {
            var old=store.get(x,y,z);
            if(old.hasBlockEntity()||!old.getFluidState().isEmpty()||old.isAir()) return false;
            if(!loose(old)&&!SubBiomeDecoration.natural(old)&&!old.is(Blocks.STONE)
                    &&!old.is(Blocks.SANDSTONE)&&!old.is(Blocks.RED_SANDSTONE)&&!old.is(Blocks.MUDDY_MANGROVE_ROOTS)) return false;
        }
        for(int y=surface+1;y<=top;y++) {
            var old=store.get(x,y,z);
            if(!clearable(old)) return false;
            // A one-block fringe can cover just the lower half of a plant.
            if(y==top) removeUpper(store,x,y,z,old);
        }
        return true;
    }

    /** The block of an edifice's body {@code depth} under its own surface: the skin fresh grey mud where the mud is still wet
     *  and pale cracked crust where it has dried, fresh mud for a couple of blocks under that, and below it the old compacted
     *  breccia the cone is built of, with lenses of the grey clay it carried up in it. */
    static BlockState body(long seed,int x,int y,int z,int depth,double wet,BlockState grey,BlockState dried,BlockState packed,BlockState clay) {
        if(depth<=0) {
            // The contact between wet mud and dried crust is dithered, so it wanders across a flank instead of drawing a contour.
            double bar=.46+.30*Noise.value(seed^0x51L,x/6.5,0,z/6.5)+.12*Noise.value(seed^0x52L,x/2.3,0,z/2.3);
            return wet>bar?grey:dried;
        }
        if(depth<=3) return grey;
        // A cone is a pile of the flows it has erupted, so under its skin it is BEDDED: mostly the same grey mud, with beds of
        // the grey clay it carried up and of the drier, older flows in it. The beds are thin, read on a field that varies four
        // times faster up than across, because a bed drawn as thick as the block that shows it prints one flat pale panel
        // across a crater wall, which is what the first eye view showed.
        double bed=Noise.value(seed^0x53L,x/9.0,y/2.0,z/9.0);
        return bed>.58?packed:bed<-.52?clay:grey;
    }
    /** VO-22. The mud of a fumarole field's mud pot: vanilla mud. */
    static BlockState potMud() {return Blocks.MUD.defaultBlockState();}
    /** VO-22. The surface of a mud pot: the grey mud of this family with its bubbling surface, which throws specks of mud and the
     *  wet slap on the client and costs the server nothing. */
    static BlockState potBubbling() {return WorldgenContent.GREY_MUD.defaultBlockState().setValue(GreyMudBlock.BUBBLING,true);}
    /** Soil and loose ground a field's mud takes: the field's own mud first, then the soil family the surface pass lays, and its
     *  sand and gravel. The mud is asked first because the answer for it is a block compare and the soil family's first clause is
     *  a TAG probe, which throws on a block registered after the tags were bound -- which is every block this mod adds, in the
     *  in-memory test that builds a field with no datapack behind it. */
    static boolean loose(BlockState state) {
        if(state.hasBlockEntity()||!state.getFluidState().isEmpty()) return false;
        return mud(state)||StoneForestBlocks.soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.SAND)
                ||state.is(Blocks.GRAVEL)||state.is(Blocks.RED_SAND);
    }
    /** Whether a block is one the field itself lays. */
    static boolean mud(BlockState state) {
        return state.is(WorldgenContent.GREY_MUD)||state.is(WorldgenContent.DRIED_MUD)
                ||state.is(Blocks.CLAY)||state.is(Blocks.MUD)||state.is(Blocks.PACKED_MUD);
    }
}
