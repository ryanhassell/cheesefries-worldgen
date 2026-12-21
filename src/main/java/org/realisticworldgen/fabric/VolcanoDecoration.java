package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.realisticworldgen.fabric.wood.Wood;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.HotSprings;
import org.realisticworldgen.planet.LaharFill;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Volcanoes;

/** VO-17b (design 2.3). What comes back to a volcano, and what the eruption left standing dead: ONE pass over a chunk, hooked once in
 *  {@code applyBiomeDecoration}, that reads the succession facts of each column ({@link Volcanoes#succession}: its age as a share of the
 *  edifice's life, whether the generator laid bare volcanic ground there, how far downwind of the breach it lies) and lays, by age:
 *
 *  <ul>
 *   <li>age under .15: nothing (fresh rock and ash carry no plant);</li>
 *   <li>.15 to .3, the LICHEN stage: {@code pale_moss_carpet} in patches on 20 to 40 % of the rock tops (smooth basalt, basalt, blackstone, andesite, tuff,
 *       the mod's pahoehoe and oxide rock);</li>
 *   <li>.3 to .45, the MOSS stage: {@code moss_carpet} patches on the rock, and {@code fireweed} on the ash (the tephra top turned to coarse dirt under
 *       it, which a plant needs to stand), and in the blast zone (more than {@link #BLAST_FIREWEED} downwind) from age .2;</li>
 *   <li>.45 to .6: ferns and large ferns, sparse bushes, on patches of coarse dirt and podzol;</li>
 *   <li>.6 to .8: an open woodland begins: saplings of the region's trees on coarse dirt, podzol and rooted dirt, with ferns between;</li>
 *   <li>on ground the generator left to its climate (not bare): the old ash is mixed into the soil, so patches of the grass are coarse dirt in the
 *       open and podzol and rooted dirt under leaves, thinning with age.</li>
 *  </ul>
 *  <b>Dead snags</b>: where fresh tephra (age under .2, not a lava flow) lies in country whose climate carries a forest, stripped logs of the
 *  region's wood stand 3 to 9 high, one per 60 to 120 m2 (the thicker end downwind), some leaning. Nothing is a new block: fireweed is the
 *  VO-16c plant, the rest vanilla. Everything is a hash of the world seed and the position, so any order of chunks lays the same blocks; the pass
 *  writes only the chunk's 256 columns and takes {@code DecoDecoration}'s cell laws ({@code lay}) for every plant, so it never plants into water.
 *
 *  <p>Called before {@link VolcanicGasGround}, which then kills whatever has been planted on a gas pool's floor. */
public final class VolcanoDecoration {
    private VolcanoDecoration() {}

    /** The stages, by age (the card's table). */
    public enum Stage {NONE,LICHEN,MOSS,FERN,WOODLAND,FOREST}
    public static final double LICHEN_FROM=.15,MOSS_FROM=.30,FERN_FROM=.45,WOODLAND_FROM=.60,FOREST_FROM=.80;
    /** Snags stand only on tephra younger than this. */
    public static final double SNAG_AGE=.20;
    /** Fireweed: on ash at age {@code MOSS_FROM} to {@code FERN_FROM}; in the blast zone (more than this share downwind) from this age. */
    public static final double BLAST_FIREWEED=.3,BLAST_FROM=.2;
    /** Snag density: one per {@value #SNAG_AREA_FAR} m2 away from the wind, one per {@value #SNAG_AREA_NEAR} m2 where the ash fell hardest. */
    public static final double SNAG_AREA_FAR=120,SNAG_AREA_NEAR=60;
    /** Snag heights, in blocks. */
    public static final int SNAG_MIN=3,SNAG_MAX=9;
    /** The most snags one chunk takes. */
    public static final int SNAG_CAP=48;

    private static final long SALT_PATCH=0x17B00001L,SALT_SOILPATCH=0x17B00002L,SALT_FIREWEED=0x17B00003L,SALT_FERN=0x17B00004L,SALT_BUSH=0x17B00005L,
            SALT_SAPLING=0x17B00006L,SALT_SNAG=0x17B00007L,SALT_SNAG_H=0x17B00008L,SALT_SNAG_LEAN=0x17B00009L,SALT_SNAG_DIR=0x17B0000AL,
            SALT_PODZOL=0x17B0000BL,SALT_LARGE=0x17B0000CL,SALT_OLDSOIL=0x17B0000DL;

    public static Stage stage(double age) {
        if(age<LICHEN_FROM) return Stage.NONE;
        if(age<MOSS_FROM) return Stage.LICHEN;
        if(age<FERN_FROM) return Stage.MOSS;
        if(age<WOODLAND_FROM) return Stage.FERN;
        if(age<FOREST_FROM) return Stage.WOODLAND;
        return Stage.FOREST;
    }
    /** The share of a stage's rock top that carries moss: pale moss from 20 % at .15 to 40 % at .3, moss carpet from 40 % at .3 to 70 % at .45. */
    public static double carpetShare(double age) {
        return switch(stage(age)) {
            case LICHEN -> .20+.20*(age-LICHEN_FROM)/(MOSS_FROM-LICHEN_FROM);
            case MOSS -> .40+.30*(age-MOSS_FROM)/(FERN_FROM-MOSS_FROM);
            case FERN -> .25;
            default -> 0;
        };
    }
    /** The share of columns that are a patch of ash soil (coarse dirt, podzol) once plants need one. */
    public static double soilShare(double age) {
        return switch(stage(age)) {
            case MOSS -> .08;
            case FERN -> .45;
            case WOODLAND -> .75;
            default -> 0;
        };
    }
    /** Whether fireweed may stand on a column of this age and downwind share (tephra ground is the caller's check). */
    public static boolean fireweedAge(double age,double blast) {
        return age>=MOSS_FROM&&age<FERN_FROM||age>=BLAST_FROM&&age<MOSS_FROM&&blast>=BLAST_FIREWEED;
    }
    /** Whether snags may stand on a column: fresh, tephra (not a lava flow), where the climate carries a forest. */
    public static boolean snagGround(double age,boolean tephra,boolean forest) {return forest&&tephra&&age<SNAG_AGE;}
    /** The chance that a snag stands in a column, by how far downwind it is. */
    public static double snagChance(double blast) {return 1/SNAG_AREA_FAR+(1/SNAG_AREA_NEAR-1/SNAG_AREA_FAR)*Noise.clamp(blast,0,1);}

    /** The questions the pass asks of the planet; a test answers them without one. */
    public interface Site {
        long seed();
        /** The succession facts of a column, or null where no volcano stands. */
        Volcanoes.Succession at(int x,int z);
        /** The wood of the region's trees at a column (a snag's log, a sapling). */
        Wood wood(int x,int z);
        /** Whether the climate carries a forest at the column (below the natural tree line, in tree-bearing country). */
        boolean forest(int x,int z);
    }

    /** What one chunk's pass did. */
    public record Result(int pale,int moss,int fireweed,int ferns,int bushes,int saplings,int soil,int snags,int mudSnags,int hollows) {
        static Result of(int[] n) {return new Result(n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7],n[8],n[9]);}
    }

    // ---------------------------------------------------------------- blocks

    static boolean rock(BlockState s) {
        return s.is(Blocks.SMOOTH_BASALT)||s.is(Blocks.BASALT)||s.is(Blocks.BLACKSTONE)||s.is(Blocks.ANDESITE)||s.is(Blocks.TUFF)
                ||s.is(VolcanoContent.PAHOEHOE_BASALT)||s.is(VolcanoContent.OXIDE_ROCK);
    }
    static boolean ash(BlockState s) {return s.is(VolcanoContent.ASH_LAYER)||s.is(VolcanoContent.CINDER);}
    /** The blocks a soil patch may replace: the bare ground's tephra and rock tops (not sulfur, obsidian, pumice, ignimbrite, snow). */
    static boolean soilable(BlockState s) {return ash(s)||rock(s)||s.is(Blocks.GRAVEL);}
    static boolean climateSoil(BlockState s) {return s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.DIRT);}
    static BlockState tall(Block b,DoubleBlockHalf half) {return b.defaultBlockState().setValue(DoublePlantBlock.HALF,half);}
    static BlockState sapling(Wood w) {
        Block b=switch(w) {
            case SPRUCE->Blocks.SPRUCE_SAPLING;case BIRCH->Blocks.BIRCH_SAPLING;case JUNGLE->Blocks.JUNGLE_SAPLING;case ACACIA->Blocks.ACACIA_SAPLING;
            case CHERRY->Blocks.CHERRY_SAPLING;case DARK_OAK->Blocks.DARK_OAK_SAPLING;case PALE_OAK->Blocks.PALE_OAK_SAPLING;
            default->Blocks.OAK_SAPLING;
        };
        return b.defaultBlockState();
    }

    /** Every block this pass can lay (a test reads it and fails if any other appears). */
    public static java.util.Set<Block> allowed() {
        var out=new java.util.HashSet<Block>();
        out.add(Blocks.PALE_MOSS_CARPET);out.add(Blocks.MOSS_CARPET);out.add(VolcanoContent.FIREWEED);out.add(Blocks.FERN);out.add(Blocks.LARGE_FERN);out.add(Blocks.BUSH);
        out.add(Blocks.COARSE_DIRT);out.add(Blocks.PODZOL);out.add(Blocks.ROOTED_DIRT);
        for(var w:Wood.values()) {out.add(w.stripped());out.add(sapling(w).getBlock());}
        return out;
    }

    // ---------------------------------------------------------------- patches

    /** A patch field in [0,1) that is near-uniform: {@code patch < share} covers about {@code share} of the columns, in blobs {@code size} blocks across. */
    static double patch(long seed,long salt,int x,int z,double size) {
        double v=VolcanicGasGround.blob(seed^salt,x,z,size);
        return 1/(1+Math.exp(-PATCH_K*v));
    }
    /** The logistic gain that makes {@link VolcanicGasGround#blob} near-uniform (measured by VolcanoDecorationTests). */
    static final double PATCH_K=4.36;
    static double roll(long seed,long salt,int x,int z) {return DecoDecoration.roll(seed,salt,x,0,z);}

    // ---------------------------------------------------------------- the game

    /** The game's hook, from {@code applyBiomeDecoration}. */
    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures) {
        var v=model.volcanoes;
        if(v==null||v.edifices().isEmpty()) return;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        boolean reached=false;
        for(int dz=0;dz<=15&&!reached;dz+=15) for(int dx=0;dx<=15&&!reached;dx+=15) reached=v.reaches(model.grid.cellAt(minX+dx,minZ+dz));
        if(!reached) return;
        var boxes=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),s->true).stream().filter(start -> !start.getPieces().isEmpty()).map(StructureStart::getBoundingBox).toList();
        var ground=DecoDecoration.groundOf(level,chunk,boxes);
        run(ground,new OfPlanet(model),minX,minZ);
    }

    /** The game's answers over a planet model (for tools and pictures). */
    public static Site siteOf(PlanetModel model) {return new OfPlanet(model);}

    private static final class OfPlanet implements Site {
        private final PlanetModel model;
        OfPlanet(PlanetModel model) {this.model=model;}
        @Override public long seed() {return model.seed;}
        @Override public Volcanoes.Succession at(int x,int z) {
            if(!model.volcanoes.reaches(model.grid.cellAt(x,z))) return null;
            // VX-5: a hot spring cluster on the flank keeps its own bare, warm ground: no moss, fern or sapling on its pools' rims.
            var springs=HotSprings.of(model);
            var cluster=springs.nearest(x,z);
            if(cluster!=null&&springs.claims(cluster,x,z)) return null;
            return model.volcanoes.succession(x,z);
        }
        private Ecoregions.Region region(int x,int z) {return model.ecoregions().at(x,z,model.column(x,z));}
        @Override public Wood wood(int x,int z) {return TreeHollowDecoration.standOf(region(x,z));}
        @Override public boolean forest(int x,int z) {
            var r=region(x,z);
            if(r.treeline()>=0) return false;
            return switch(r.zone()) {
                case BOREAL_OPEN,BOREAL_TAIGA,BOREAL_CLOSED,BOREAL_OLD_GROWTH,COOL_WOODLAND,COOL_FOREST,COOL_OLD_GROWTH,WARM_FOREST,HOT_FOREST,HOT_RAINFOREST,
                     MONTANE_WOODLAND,RIPARIAN->true;
                default->false;
            };
        }
    }

    // ---------------------------------------------------------------- the pass

    /** The pass for the chunk whose north-west block is (minX, minZ). */
    public static Result run(DecoGround g,Site site,int minX,int minZ) {
        long seed=site.seed();
        int[] n=new int[10];
        var snags=new DecoDecoration.Budget(SNAG_CAP);
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            var s=site.at(x,z);
            if(s==null) continue;
            int y=g.floor(x,z);
            if(y<=g.minY()+3||y+SNAG_MAX+3>=g.maxY()) continue;
            if(!g.fluid(x,y,z).isEmpty()||!g.fluid(x,y+1,z).isEmpty()||g.boxed(x,y,z)) continue;
            var top=g.get(x,y,z);
            // VX-11. A lahar valley's column: the top of a buried trunk is a log, so it is asked before the logs-and-leaves skip.
            boolean lahar=s.bare()&&s.ground().strata()!=null&&s.ground().strata().lahar()!=null;
            if(!lahar&&(top.is(BlockTags.LOGS)||top.is(BlockTags.LEAVES))) continue;
            if(lahar) lahar(g,s.ground(),s.ground().strata().lahar(),x,y,z,top,n);
            else if(s.bare()) bare(g,site,s,x,y,z,top,seed,n,snags);
            else oldSoil(g,s,x,y,z,top,seed,n);
        }
        return Result.of(n);
    }

    /** A bare column: the stage of its age, then the snags. */
    private static void bare(DecoGround g,Site site,Volcanoes.Succession s,int x,int y,int z,BlockState top,long seed,int[] n,DecoDecoration.Budget snags) {
        var gr=s.ground();
        var cover=gr.top();
        if(gr.chimney()>0||gr.snow()!=null||cover==Volcanoes.Cover.SULFUR||cover==Volcanoes.Cover.POTENT_SULFUR||cover==Volcanoes.Cover.OBSIDIAN
                ||cover==Volcanoes.Cover.PUMICE||cover==Volcanoes.Cover.IGNIMBRITE) return;
        double age=s.age();
        boolean tephra=!gr.flowUnit()&&ash(top);
        if(!g.get(x,y+1,z).isAir()) return;
        var stage=stage(age);
        // Snags first: a snag column takes nothing else.
        if(snagGround(age,tephra,age<SNAG_AGE&&site.forest(x,z))&&roll(seed,SALT_SNAG,x,z)<snagChance(s.blast())) {
            if(snags.take()&&snag(g,site.wood(x,z),seed,x,y,z)) {n[7]++;return;}
        }
        if(stage==Stage.NONE&&!(tephra&&fireweedAge(age,s.blast()))) return;
        boolean stoneTop=rock(top);
        switch(stage) {
            case LICHEN -> {
                if(stoneTop&&patch(seed,SALT_PATCH,x,z,6)<carpetShare(age)&&DecoDecoration.lay(g,x,y+1,z,Blocks.PALE_MOSS_CARPET.defaultBlockState(),false)) n[0]++;
            }
            case MOSS -> {
                if(stoneTop&&patch(seed,SALT_PATCH,x,z,6)<carpetShare(age)&&DecoDecoration.lay(g,x,y+1,z,Blocks.MOSS_CARPET.defaultBlockState(),false)) n[1]++;
            }
            case FERN -> {
                if(stoneTop&&patch(seed,SALT_SOILPATCH,x,z,9)>=soilShare(FERN_FROM)&&patch(seed,SALT_PATCH,x,z,6)<carpetShare(age)
                        &&DecoDecoration.lay(g,x,y+1,z,Blocks.MOSS_CARPET.defaultBlockState(),false)) n[1]++;
            }
            default -> {}
        }
        if(tephra&&fireweedAge(age,s.blast())&&roll(seed,SALT_FIREWEED,x,z)<fireweedChance(age)&&fireweed(g,x,y,z,seed)) {n[2]++;n[6]++;return;}
        if(stage==Stage.FERN||stage==Stage.WOODLAND) plants(g,site,stage,x,y,z,top,seed,n);
        else if(stage==Stage.MOSS&&soilable(top)&&patch(seed,SALT_SOILPATCH,x,z,9)<soilShare(age)&&roll(seed,SALT_FERN,x,z)<.15) {
            // The first ferns of the moss stage come up in the hollows: a lone fern on a coarse dirt spot.
            if(soil(g,x,y,z,top,seed,false)) {n[6]++;if(DecoDecoration.lay(g,x,y+1,z,Blocks.FERN.defaultBlockState(),false)) n[3]++;}
        }
    }
    static double fireweedChance(double age) {return age<MOSS_FROM?1/110.:1/36.;}

    private static void plants(DecoGround g,Site site,Stage stage,int x,int y,int z,BlockState top,long seed,int[] n) {
        if(!soilable(top)||patch(seed,SALT_SOILPATCH,x,z,9)>=soilShare(stage==Stage.FERN?.5:.7)) return;
        if(!soil(g,x,y,z,top,seed,stage==Stage.WOODLAND)) return;
        n[6]++;
        double r=roll(seed,SALT_FERN,x,z);
        if(stage==Stage.WOODLAND&&r<1/9.) {
            if(DecoDecoration.lay(g,x,y+1,z,sapling(site.wood(x,z)),false)) n[5]++;
        } else if(r<(stage==Stage.WOODLAND?.30:.38)) {
            if(roll(seed,SALT_LARGE,x,z)<.3&&g.get(x,y+2,z).isAir()&&!g.boxed(x,y+2,z)) {
                if(DecoDecoration.lay(g,x,y+1,z,tall(Blocks.LARGE_FERN,DoubleBlockHalf.LOWER),false)) {
                    g.set(x,y+2,z,tall(Blocks.LARGE_FERN,DoubleBlockHalf.UPPER));n[3]++;
                }
            } else if(DecoDecoration.lay(g,x,y+1,z,Blocks.FERN.defaultBlockState(),false)) n[3]++;
        } else if(roll(seed,SALT_BUSH,x,z)<.07&&DecoDecoration.lay(g,x,y+1,z,Blocks.BUSH.defaultBlockState(),false)) n[4]++;
    }

    /** Turns a tephra or rock top into ash soil: coarse dirt in the open, podzol where a patch says so, and at the woodland stage a little rooted dirt. */
    private static boolean soil(DecoGround g,int x,int y,int z,BlockState top,long seed,boolean woodland) {
        if(!soilable(top)||g.boxed(x,y,z)) return false;
        double p=roll(seed,SALT_PODZOL,x,z);
        var soil=woodland&&p<.12?Blocks.ROOTED_DIRT:patch(seed,SALT_PODZOL,x,z,7)>.62?Blocks.PODZOL:Blocks.COARSE_DIRT;
        g.set(x,y,z,soil.defaultBlockState());
        return true;
    }

    private static boolean fireweed(DecoGround g,int x,int y,int z,long seed) {
        if(!g.get(x,y+2,z).isAir()||g.boxed(x,y+2,z)) return false;
        var below=g.get(x,y,z);
        if(!soilable(below)) return false;
        if(!DecoDecoration.lay(g,x,y+1,z,tall(VolcanoContent.FIREWEED,DoubleBlockHalf.LOWER),false)) return false;
        g.set(x,y+2,z,tall(VolcanoContent.FIREWEED,DoubleBlockHalf.UPPER));
        g.set(x,y,z,Blocks.COARSE_DIRT.defaultBlockState());
        return true;
    }

    /** Non-bare ground on a volcano: the old ash is mixed into the soil. */
    private static void oldSoil(DecoGround g,Volcanoes.Succession s,int x,int y,int z,BlockState top,long seed,int[] n) {
        if(!climateSoil(top)||g.boxed(x,y,z)) return;
        double age=s.age();
        double share=Noise.clamp(1.0-age,0,.4)*.5;
        if(share<=0||patch(seed,SALT_OLDSOIL,x,z,11)>=share) return;
        boolean canopy=g.canopied(x,z);
        double r=roll(seed,SALT_PODZOL,x,z);
        var soil=!canopy?Blocks.COARSE_DIRT:r<.12?Blocks.ROOTED_DIRT:Blocks.PODZOL;
        g.set(x,y,z,soil.defaultBlockState());n[6]++;
    }

    // ---------------------------------------------------------------- VX-11: lahar valleys

    /** VX-11 (design section 10). A lahar valley's floor, whose blocks {@code VolcanoColumn} laid as a stack of buried forests under a mud top: the tops of
     *  the drowned forest's trunks stand out of the mud as stripped snags ({@link LaharFill#poke}), and the stream that came after has dug terraced
     *  hollows ({@link LaharFill#cut}) whose walls show the stack in section. Nothing here grows: it is mud. A column whose top is not the fill's mud
     *  (a structure's, a plant's, water) is left alone, and a hollow is never dug beside water or under a plant. */
    private static void lahar(DecoGround g,Volcanoes.Ground gr,Volcanoes.Lahar l,int x,int y,int z,BlockState top,int[] n) {
        if(gr.snow()!=null||!g.get(x,y+1,z).isAir()) return;
        long seed=l.seed();
        int poke=LaharFill.poke(seed,x,z);
        // A trunk's column tops out in its own log (the buried trunk), every other in mud.
        if(poke>0) {
            var log=VolcanoColumn.laharBlock(l,0,x,z);
            if(top!=log||SolverBlocks.protectedCell(top)) return;
            for(int k=1;k<=poke;k++) if(!g.get(x,y+k,z).isAir()||g.boxed(x,y+k,z)||!g.fluid(x,y+k,z).isEmpty()) return;
            for(int k=1;k<=poke;k++) g.set(x,y+k,z,log);
            n[8]++;
            return;
        }
        int cut=LaharFill.cut(seed,x,z);
        if(cut<=0||y-cut<=g.minY()+3) return;
        // Check the entire slice before cutting. #logs also includes builds and occupied tree hollows.
        // The surface pass knows the exact layer, species and axis of every buried log.
        for(int k=0;k<cut;k++) {
            if(g.boxed(x,y-k,z)) return;
            var state=k==0?top:g.get(x,y-k,z);
            if(state!=VolcanoColumn.laharBlock(l,k,x,z)||SolverBlocks.protectedCell(state)) return;
        }
        // Keep the surface buffer and check each new wall face down to the bottom of the hollow.
        // A neighbouring freeze pass can already have turned the water into ice.
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            if(g.wetOrFrozen(x+dx,y,z+dz)||g.wetOrFrozen(x+dx,y+1,z+dz)) return;
        for(int k=1;k<cut;k++) for(var side:DecoDecoration.HORIZONTAL)
            if(g.wetOrFrozen(x+side.getStepX(),y-k,z+side.getStepZ())) return;
        for(int k=0;k<cut;k++) g.set(x,y-k,z,Blocks.AIR.defaultBlockState());
        n[9]++;
    }

    // ---------------------------------------------------------------- snags

    /** The height of the snag at a column: {@link #SNAG_MIN} to {@link #SNAG_MAX}. */
    public static int snagHeight(long seed,int x,int z) {return SNAG_MIN+(int)Math.floor((SNAG_MAX-SNAG_MIN+1)*roll(seed,SALT_SNAG_H,x,z));}
    /** A dead trunk of stripped logs: straight, or (two in five) leaning one block over from half its height. All of it inside the chunk and in air. */
    static boolean snag(DecoGround g,Wood wood,long seed,int x,int y,int z) {
        int h=snagHeight(seed,x,z);
        var log=wood.stripped().defaultBlockState();
        Direction lean=null;
        int from=h/2+1;
        if(roll(seed,SALT_SNAG_LEAN,x,z)<.4) {
            var d=Direction.Plane.HORIZONTAL.stream().toList().get((int)Math.floor(4*roll(seed,SALT_SNAG_DIR,x,z)));
            boolean room=g.inside(x+d.getStepX(),z+d.getStepZ());
            for(int k=from;k<=h&&room;k++) room=g.get(x+d.getStepX(),y+k,z+d.getStepZ()).isAir()&&!g.boxed(x+d.getStepX(),y+k,z+d.getStepZ());
            if(room) lean=d;
        }
        for(int k=1;k<=h;k++) {
            int cx=x,cz=z;
            if(lean!=null&&k>=from) {cx+=lean.getStepX();cz+=lean.getStepZ();}
            if(!g.get(cx,y+k,cz).isAir()||g.boxed(cx,y+k,cz)||!g.fluid(cx,y+k,cz).isEmpty()) return false;
            if(lean!=null&&k==from&&(!g.get(x,y+k,z).isAir()||g.boxed(x,y+k,z))) return false;
        }
        for(int k=1;k<=h;k++) {
            int cx=x,cz=z;
            if(lean!=null&&k>=from) {cx+=lean.getStepX();cz+=lean.getStepZ();}
            g.set(cx,y+k,cz,log.setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y));
            // The bend: the trunk's own cell at the knee holds a log too, so the lean is joined to the trunk by a face.
            if(lean!=null&&k==from) g.set(x,y+k,z,log.setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y));
        }
        return true;
    }
}
