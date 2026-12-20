package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.Volcanoes;

/** VO-20 (design 2.8). The rewards outside the gas: the ores of a volcano that are earned by looking, not by the air bar. Every
 *  block is a vanilla block, or the mod's existing peridotite, or (CP-8) its one new block, the peridot ore.
 *
 *  <ul>
 *   <li><b>Peridotite nodules</b> (the mantle rock a rising basalt carries up): one block in {@link #NODULE_ONE_IN} of the top
 *       {@link #NODULE_DEPTH} blocks of the YOUNG basalt flow units of a shield and of a rift's lava field, swapped for a host that is
 *       already basalt, and one in {@link #NODULE_PAIR_IN} of them is a pair. Never in a tephra cover, never in andesite.</li>
 *   <li><b>Epithermal gold</b>: veins of vanilla gold ore (the deepslate variant in deepslate) wrapped in the bleached rock that
 *       hot water leaves ({@code white_terracotta} and {@code calcite}), {@link #GOLD_MIN} to {@link #GOLD_MAX} blocks under the
 *       summit, in the eroded arc volcanoes that are DORMANT or EXTINCT (never ACTIVE: the long, quiet prize), and in the walls of
 *       their calderas. No silver.</li>
 *   <li><b>Amethyst geodes</b> in the OLD basalt (flow age over {@link Volcanoes#SOIL_AGE}, the flows that have weathered to soil):
 *       the vanilla shells (smooth basalt, calcite, amethyst, budding amethyst) round an air cavity with buds, 10 to 40 blocks down.</li>
 *   <li><b>Thundereggs</b> (VX-13): rare round nodules in the OLD welded ash of a rhyolitic cone (an arc stratovolcano or caldera whose
 *       silica is over {@link #THUNDER_SILICA} and that is DORMANT or EXTINCT): a core of amethyst blocks, a rind of calcite and a
 *       shell of tuff, {@link #THUNDER_DEPTH_MIN} blocks and deeper under the surface, found in cuts, gullies and caves. Vanilla blocks only.</li>
 *  </ul>
 *  Everything is laid only by REPLACING solid host rock inside the chunk being decorated (never air, water, lava, a cave wall's open
 *  face nor a structure box), by a hash of the seed and the position (so any order of chunks lays the same blocks). */
public final class VolcanicOres {
    private VolcanicOres() {}

    /** Nodule rate: one block in this many, over the top {@link #NODULE_DEPTH} blocks of a young basalt flow. */
    public static final int NODULE_ONE_IN=400,NODULE_DEPTH=4,NODULE_PAIR_IN=3;
    /** CP-8: one nodule block in this many is gem peridot ({@link PeridotContent#PERIDOT_ORE}, "Olivine") instead of plain peridotite, rolled on its
     *  own salt AFTER the nodule is placed, so no nodule moves: the swap changes a block's kind and never where a nodule stands. */
    public static final int PERIDOT_ONE_IN=12;
    /** A flow unit is fresh enough for xenoliths while its age is under this (the young band of {@link VolcanoColumn}). */
    public static final double NODULE_AGE=VolcanoColumn.YOUNG;
    /** The depth under the summit a gold vein lies at, in blocks. */
    public static final int GOLD_MIN=20,GOLD_MAX=120;
    /** Per column: the chance a gold vein is tried (about one in two chunks of eligible ground), and a geode (within the chunk's middle 6x6). */
    public static final double GOLD_COLUMN=1/400.,GEODE_COLUMN=.008;
    /** A vein's length in blocks (core only). */
    public static final int VEIN_MIN=6,VEIN_MAX=12;
    /** The most a vein reaches up or down from its centre: half its length at 45 degrees (4.3) and the cell beside it, rounded up. */
    public static final int VEIN_REACH=6;
    /** Geode: depth under the surface (blocks) and the radius of its outer shell. */
    public static final int GEODE_DEPTH_MIN=10,GEODE_DEPTH_SPAN=30;
    public static final double GEODE_AIR=2.0,GEODE_AMETHYST=3.5,GEODE_CALCITE=4.3,GEODE_BASALT=5.0;

    /** Thundereggs: per column of the chunk's middle {@link #THUNDER_FROM}..{@link #THUNDER_TO} (so a whole egg fits in the chunk) the chance an egg is
     *  tried, the depth of its centre under the surface, and the radii (in egg units, before the per-egg scale) of its amethyst core, calcite rind and
     *  tuff shell. {@link #THUNDER_REACH} is how far a cell of the largest egg can stand from its centre. */
    public static final double THUNDER_COLUMN=1/130.;
    public static final int THUNDER_FROM=5,THUNDER_TO=10,THUNDER_DEPTH_MIN=7,THUNDER_DEPTH_SPAN=35,THUNDER_REACH=5;
    public static final double THUNDER_CORE=1.4,THUNDER_RIND=2.6,THUNDER_SCALE_MIN=.9,THUNDER_SCALE_SPAN=.4;
    /** The silica from which a cone's old ash is rhyolite enough for eggs. The model's cones top out near .62 (the {@link Volcanoes#RHYOLITE} bar of .7 is
     *  for lava domes and is never reached by a stratovolcano or caldera), so this is the evolved end of the real range: the continental arcs and the calderas. */
    public static final double THUNDER_SILICA=.45;

    private static final long SALT_THUNDER=0x7D3A66L;
    private static final long SALT_NODULE=0x70E21D07L,SALT_GOLD=0x601DL<<8,SALT_GEODE=0x6E0DE5L,SALT_AT=0xA7L,SALT_PAIR=0xBA1L,SALT_PERIDOT=0x9E81D07L;

    /** The chunk being decorated, as the ores see it: the game's, or a test's array. */
    public interface Terrain {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        /** The topmost solid block of the column. */
        int floor(int x,int z);
        /** Whether the column is one of the chunk's 256. */
        boolean inside(int x,int z);
        boolean boxed(int x,int y,int z);
        int minY();
    }
    /** The volcano model, as the ores see it. */
    public interface Site {
        Volcanoes.Place place(int bx,int bz);
        Volcanoes.Ground ground(int bx,int bz);
        Volcanoes.Unit unit(Volcanoes.Place place,int bx,int bz);
    }
    /** What one chunk's pass placed. */
    public record Result(int nodules,int goldOre,int bleached,int geodes,int thundereggs) {
        public Result(int nodules,int goldOre,int bleached,int geodes) {this(nodules,goldOre,bleached,geodes,0);}
        public Result plus(Result o) {return new Result(nodules+o.nodules,goldOre+o.goldOre,bleached+o.bleached,geodes+o.geodes,thundereggs+o.thundereggs);}
    }

    // ---------------------------------------------------------------- the rules (pure)

    /** Whether the edifice's rock may hold nodules of fresh basalt: a shield, or a rift's lava field. */
    public static boolean noduleEdifice(Volcanoes.Edifice e) {
        return e.kind()==Volcanoes.Kind.SHIELD||e.kind()==Volcanoes.Kind.FIELD&&e.setting()==Volcanoes.Setting.RIFT;
    }
    /** Whether the edifice may hold epithermal gold: an arc stratovolcano or caldera that is not ACTIVE. */
    public static boolean goldEdifice(Volcanoes.Edifice e) {
        if(e.kind()!=Volcanoes.Kind.STRATO&&e.kind()!=Volcanoes.Kind.CALDERA) return false;
        if(e.setting()!=Volcanoes.Setting.ARC&&e.setting()!=Volcanoes.Setting.ISLAND_ARC) return false;
        return VolcanoClock.activity(e.kind(),e.youth())!=VolcanoClock.Activity.ACTIVE;
    }
    /** VX-13. Whether the edifice's old ash may hold thundereggs: an arc stratovolcano or caldera of rhyolite (silica over {@link #THUNDER_SILICA})
     *  that is not ACTIVE (the egg is a devitrified glass: it takes an age). */
    public static boolean thundereggEdifice(Volcanoes.Edifice e) {
        if(e.kind()!=Volcanoes.Kind.STRATO&&e.kind()!=Volcanoes.Kind.CALDERA) return false;
        if(e.setting()!=Volcanoes.Setting.ARC&&e.setting()!=Volcanoes.Setting.ISLAND_ARC) return false;
        if(e.silica()<THUNDER_SILICA) return false;
        return VolcanoClock.activity(e.kind(),e.youth())!=VolcanoClock.Activity.ACTIVE;
    }
    /** The ash a thunderegg grows in: the welded tuff, and the ignimbrite sheet. */
    public static boolean thundereggAsh(BlockState s) {return s.is(Blocks.TUFF)||s.is(WorldgenContent.IGNIMBRITE);}
    /** Rock a thunderegg may stand in: the ash, and the rock of the cone between its beds (andesite, stone and the like). */
    public static boolean thundereggHost(BlockState s) {return rock(s)||s.is(WorldgenContent.IGNIMBRITE);}

    /** The host of a nodule: a basalt of the flow column (the swap leaves the flow's look; a nodule is a few blocks of green in black). */
    public static boolean noduleHost(BlockState s) {
        return s.is(Blocks.BASALT)||s.is(Blocks.SMOOTH_BASALT)||s.is(Blocks.BLACKSTONE)||s.is(VolcanoContent.PAHOEHOE_BASALT);
    }
    /** Solid rock a vein or a geode may replace: stone, the other base stones of the overworld (named, not by tag: the tag is unbound in a unit test), and the basalts. */
    public static boolean rock(BlockState s) {
        var b=s.getBlock();
        return b==Blocks.STONE||b==Blocks.GRANITE||b==Blocks.DIORITE||b==Blocks.ANDESITE||b==Blocks.TUFF||b==Blocks.DEEPSLATE
                ||b==Blocks.BASALT||b==Blocks.SMOOTH_BASALT||b==Blocks.BLACKSTONE;
    }

    /** The block of the nodule cell at (x,y,z): one in {@link #PERIDOT_ONE_IN} is the gem peridot ore, the rest peridotite. */
    static BlockState noduleBlock(long seed,int x,int y,int z) {
        return (roll(seed,SALT_PERIDOT,x,y,z)*PERIDOT_ONE_IN<1?PeridotContent.PERIDOT_ORE:OphioliteContent.PERIDOTITE).defaultBlockState();
    }

    /** Every block this pass can lay (a test reads it, and fails if a block outside it is ever placed). */
    public static Set<Block> allowed() {
        var out=new HashSet<Block>();
        out.add(OphioliteContent.PERIDOTITE);out.add(PeridotContent.PERIDOT_ORE);
        out.add(Blocks.GOLD_ORE);out.add(Blocks.DEEPSLATE_GOLD_ORE);out.add(Blocks.DYED_TERRACOTTA.white());out.add(Blocks.CALCITE);
        // OR-5: gold in a host rock is the host ore (the table's gold pairs: andesite, tuff, blackstone, calcite).
        for(var en:HostOreContent.all().entrySet()) if(HostOreContent.oreOf(en.getValue())==Deposits.Ore.GOLD) out.add(en.getValue());
        out.add(Blocks.AMETHYST_BLOCK);out.add(Blocks.BUDDING_AMETHYST);out.add(Blocks.TUFF);out.add(Blocks.SMOOTH_BASALT);out.add(Blocks.AIR);
        out.add(Blocks.AMETHYST_CLUSTER);out.add(Blocks.LARGE_AMETHYST_BUD);out.add(Blocks.MEDIUM_AMETHYST_BUD);out.add(Blocks.SMALL_AMETHYST_BUD);
        return out;
    }

    static double roll(long seed,long salt,int x,int y,int z) {
        return Noise.unit(seed^salt^(x*0x9e3779b97f4a7c15L)^(y*0x632be59bd9b4e019L)^(z*0x85157af5d66d8415L));
    }

    // ---------------------------------------------------------------- the pass

    /** The game's hook, from {@code applyBiomeDecoration}. */
    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures) {
        var volcanoes=model.volcanoes;
        if(volcanoes==null) return;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!reaches(model,minX,minZ)) return;
        var boxes=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),structure->true).stream()
                .filter(start -> !start.getPieces().isEmpty()).map(StructureStart::getBoundingBox).toList();
        var ground=DecoDecoration.groundOf(level,chunk,boxes);
        run(of(ground),of(model),model.seed,minX,minZ);
    }

    /** Whether any of the chunk's corners or its middle stands in a coarse cell a volcano's form reaches (the fast exit). */
    static boolean reaches(PlanetModel model,int minX,int minZ) {
        var v=model.volcanoes;
        for(int dz=0;dz<=16;dz+=8) for(int dx=0;dx<=16;dx+=8)
            if(v.reaches(model.grid.cellAt(minX+Math.min(dx,15),minZ+Math.min(dz,15)))) return true;
        return false;
    }

    static Terrain of(DecoGround g) {
        return new Terrain() {
            @Override public BlockState get(int x,int y,int z) {return g.get(x,y,z);}
            @Override public void set(int x,int y,int z,BlockState state) {g.set(x,y,z,state);}
            @Override public int floor(int x,int z) {return g.floor(x,z);}
            @Override public boolean inside(int x,int z) {return g.inside(x,z);}
            @Override public boolean boxed(int x,int y,int z) {return g.boxed(x,y,z);}
            @Override public int minY() {return g.minY();}
        };
    }
    static Site of(PlanetModel model) {
        var v=model.volcanoes;
        return new Site() {
            @Override public Volcanoes.Place place(int bx,int bz) {return v.place(bx,bz);}
            @Override public Volcanoes.Ground ground(int bx,int bz) {
                var g=v.ground(bx,bz);
                // The surface pass leaves a kipuka (an island of the old country in a flow) its own ground.
                if(g!=null&&(g.top()==Volcanoes.Cover.AA||g.top()==Volcanoes.Cover.PAHOEHOE)&&model.kipuka(bx,bz)) return null;
                return g;
            }
            @Override public Volcanoes.Unit unit(Volcanoes.Place p,int bx,int bz) {return v.unitAt(p.edifice(),p,bx,bz);}
        };
    }

    /** The pass for the chunk whose north-west block is (minX, minZ): the columns that roll a nodule, a vein or a geode are
     *  looked at, and only they. */
    public static Result run(Terrain t,Site site,long seed,int minX,int minZ) {
        Result total=new Result(0,0,0,0);
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            boolean nodule=roll(seed,SALT_NODULE,x,0,z)<NODULE_DEPTH/(double)NODULE_ONE_IN;
            boolean gold=roll(seed,SALT_GOLD,x,0,z)<GOLD_COLUMN;
            boolean geode=dx>=5&&dx<=10&&dz>=5&&dz<=10&&roll(seed,SALT_GEODE,x,0,z)<GEODE_COLUMN;
            boolean egg=dx>=THUNDER_FROM&&dx<=THUNDER_TO&&dz>=THUNDER_FROM&&dz<=THUNDER_TO&&roll(seed,SALT_THUNDER,x,0,z)<THUNDER_COLUMN;
            if(!(nodule||gold||geode||egg)) continue;
            var place=site.place(x,z);
            if(place==null) continue;
            if(nodule) total=total.plus(nodule(t,site,seed,x,z,place));
            if(gold) total=total.plus(vein(t,seed,x,z,place));
            if(geode) total=total.plus(geode(t,site,seed,x,z,place));
            if(egg) total=total.plus(thunderegg(t,seed,x,z,place));
        }
        return total;
    }

    /** One nodule (or a pair) in the top blocks of a young basalt flow at the column. */
    static Result nodule(Terrain t,Site site,long seed,int x,int z,Volcanoes.Place place) {
        var e=place.edifice();
        if(!noduleEdifice(e)) return new Result(0,0,0,0);
        var g=site.ground(x,z);
        if(g==null||!g.flowUnit()||g.age()>=NODULE_AGE||g.top()!=Volcanoes.Cover.PAHOEHOE&&g.top()!=Volcanoes.Cover.AA) return new Result(0,0,0,0);
        // The column rolled for the deepest flow there is (NODULE_DEPTH blocks); a thinner flow keeps its share of the rolls, so the rate is
        // one nodule in NODULE_ONE_IN blocks of the flow whatever its thickness.
        int blocks=Math.min(NODULE_DEPTH,Math.max(1,g.depth()));
        if(roll(seed,SALT_AT,x,7,z)*NODULE_DEPTH>=blocks) return new Result(0,0,0,0);
        int depth=(int)(roll(seed,SALT_AT,x,1,z)*blocks);
        int y=t.floor(x,z)-depth;
        if(y<=t.minY()||t.boxed(x,y,z)||!noduleHost(t.get(x,y,z))) return new Result(0,0,0,0);
        t.set(x,y,z,noduleBlock(seed,x,y,z));
        int n=1;
        if(roll(seed,SALT_PAIR,x,y,z)*NODULE_PAIR_IN<1) {
            var d=Direction.values()[(int)(roll(seed,SALT_PAIR+1,x,y,z)*6)%6];
            int nx=x+d.getStepX(),ny=y+d.getStepY(),nz=z+d.getStepZ();
            if(t.inside(nx,nz)&&ny>t.minY()&&!t.boxed(nx,ny,nz)&&noduleHost(t.get(nx,ny,nz))) {
                t.set(nx,ny,nz,noduleBlock(seed,nx,ny,nz));n++;
            }
        }
        return new Result(n,0,0,0);
    }

    /** One vein of gold in bleached rock, 20 to 120 blocks under the summit of a non-active arc volcano. */
    static Result vein(Terrain t,long seed,int x,int z,Volcanoes.Place place) {
        var e=place.edifice();
        if(!goldEdifice(e)||place.t()>1.1) return new Result(0,0,0,0);
        int surface=t.floor(x,z);
        // The summit stands this far over the ground here (the form's height less how far this column stands over its own ground).
        double summitY=surface+Math.max(0,e.height()-place.above());
        // The vein's centre keeps VEIN_REACH off both ends of the band, so that no cell of it (a dipping line, and the cell beside it) leaves 20 to 120.
        double lowest=Math.max(GOLD_MIN+VEIN_REACH,summitY-(surface-3));
        double highest=GOLD_MAX-VEIN_REACH;
        if(lowest>highest) return new Result(0,0,0,0);
        int cy=(int)Math.round(summitY-(lowest+roll(seed,SALT_AT,x,2,z)*(highest-lowest)));
        if(cy<t.minY()+5) return new Result(0,0,0,0);
        // The vein: a line of length L through (x, cy, z), dipping up to 45 degrees, with a second cell beside a third of its cells.
        double a=roll(seed,SALT_AT,x,3,z)*2*Math.PI,b=(roll(seed,SALT_AT,x,4,z)-.5)*Math.PI/2;
        double len=VEIN_MIN+roll(seed,SALT_AT,x,5,z)*(VEIN_MAX-VEIN_MIN);
        double dx=Math.cos(a)*Math.cos(b),dy=Math.sin(b),dz=Math.sin(a)*Math.cos(b);
        var core=new LinkedHashSet<Long>();
        for(double s=-len/2;s<=len/2;s+=.7) {
            int px=(int)Math.round(x+dx*s),py=(int)Math.round(cy+dy*s),pz=(int)Math.round(z+dz*s);
            core.add(pack(px,py,pz));
            if(roll(seed,SALT_AT,px,py,pz)<.33) core.add(pack(px,py+(roll(seed,SALT_AT+1,px,py,pz)<.5?1:-1),pz));
        }
        int gold=0,bleached=0;
        var laid=new HashSet<Long>();
        for(long c:core) {
            int px=unpackX(c),py=unpackY(c),pz=unpackZ(c);
            if(!t.inside(px,pz)||t.boxed(px,py,pz)||py>t.floor(px,pz)-3) continue;
            var here=t.get(px,py,pz);
            if(!rock(here)) continue;
            // OR-5b: the gold that rock takes (stone and deepslate vanilla's, andesite, tuff and blackstone their host ore). Granite, diorite and the
            // basalts have no pair of their own (ORES-EVERY-ROCK 4.4): the vein is a calcite vein there, so its cell is the calcite gold ore.
            var ore=HostOreContent.of(Deposits.Ore.GOLD,here.getBlock());
            if(ore==null) ore=HostOreContent.of(Deposits.Ore.GOLD,Blocks.CALCITE);
            t.set(px,py,pz,ore.defaultBlockState());
            laid.add(c);gold++;
        }
        if(gold==0) return new Result(0,0,0,0);
        // The bleached rock the hot water left round the vein.
        for(long c:laid) {
            int px=unpackX(c),py=unpackY(c),pz=unpackZ(c);
            for(var d:Direction.values()) {
                int nx=px+d.getStepX(),ny=py+d.getStepY(),nz=pz+d.getStepZ();
                if(laid.contains(pack(nx,ny,nz))||!t.inside(nx,nz)||t.boxed(nx,ny,nz)||ny>t.floor(nx,nz)-2) continue;
                if(!rock(t.get(nx,ny,nz))) continue;
                t.set(nx,ny,nz,(roll(seed,SALT_AT+3,nx,ny,nz)<.7?Blocks.DYED_TERRACOTTA.white():Blocks.CALCITE).defaultBlockState());bleached++;
            }
        }
        return new Result(0,gold,bleached,0);
    }

    /** One amethyst geode in the old basalt under the column. */
    static Result geode(Terrain t,Site site,long seed,int x,int z,Volcanoes.Place place) {
        var e=place.edifice();
        if(e.kind()!=Volcanoes.Kind.SHIELD&&e.kind()!=Volcanoes.Kind.FIELD&&e.kind()!=Volcanoes.Kind.STRATO&&e.kind()!=Volcanoes.Kind.CALDERA)
            return new Result(0,0,0,0);
        var unit=site.unit(place,x,z);
        if(unit==null||unit.age()<=Volcanoes.SOIL_AGE||unit.cover()!=Volcanoes.Cover.PAHOEHOE&&unit.cover()!=Volcanoes.Cover.AA)
            return new Result(0,0,0,0);
        int cy=t.floor(x,z)-GEODE_DEPTH_MIN-(int)(roll(seed,SALT_AT,x,6,z)*GEODE_DEPTH_SPAN);
        int r=(int)Math.ceil(GEODE_BASALT);
        if(cy-r<=t.minY()+4) return new Result(0,0,0,0);
        // Every cell of the outer shell's box must be solid rock inside the chunk and no structure: a geode never opens into a cave.
        for(int oy=-r;oy<=r;oy++) for(int oz=-r;oz<=r;oz++) for(int ox=-r;ox<=r;ox++) {
            if(ox*ox+oy*oy+oz*oz>(GEODE_BASALT+.4)*(GEODE_BASALT+.4)) continue;
            int px=x+ox,py=cy+oy,pz=z+oz;
            if(!t.inside(px,pz)||t.boxed(px,py,pz)||!rock(t.get(px,py,pz))) return new Result(0,0,0,0);
        }
        var air=new HashSet<Long>();
        for(int oy=-r;oy<=r;oy++) for(int oz=-r;oz<=r;oz++) for(int ox=-r;ox<=r;ox++) {
            int px=x+ox,py=cy+oy,pz=z+oz;
            double d=Math.sqrt(ox*ox+oy*oy*1.15*1.15+oz*oz)+(roll(seed,SALT_AT+4,px,py,pz)-.5)*.3;
            BlockState laid;
            if(d<=GEODE_AIR) {laid=Blocks.AIR.defaultBlockState();air.add(pack(px,py,pz));}
            else if(d<=GEODE_AMETHYST) laid=(roll(seed,SALT_AT+5,px,py,pz)<.18?Blocks.BUDDING_AMETHYST:Blocks.AMETHYST_BLOCK).defaultBlockState();
            else if(d<=GEODE_CALCITE) laid=Blocks.CALCITE.defaultBlockState();
            else if(d<=GEODE_BASALT) laid=Blocks.SMOOTH_BASALT.defaultBlockState();
            else continue;
            t.set(px,py,pz,laid);
        }
        // Buds on the amethyst wall, pointing into the cavity.
        for(long c:air) {
            int px=unpackX(c),py=unpackY(c),pz=unpackZ(c);
            for(var d:Direction.values()) {
                var wall=t.get(px+d.getStepX(),py+d.getStepY(),pz+d.getStepZ());
                if(!(wall.is(Blocks.AMETHYST_BLOCK)||wall.is(Blocks.BUDDING_AMETHYST))||!t.get(px,py,pz).isAir()) continue;
                double q=roll(seed,SALT_AT+6,px*7+d.ordinal(),py,pz);
                if(q>=.3) continue;
                var bud=q<.04?Blocks.AMETHYST_CLUSTER:q<.1?Blocks.LARGE_AMETHYST_BUD:q<.2?Blocks.MEDIUM_AMETHYST_BUD:Blocks.SMALL_AMETHYST_BUD;
                t.set(px,py,pz,bud.defaultBlockState().setValue(AmethystClusterBlock.FACING,d.getOpposite()));
            }
        }
        return new Result(0,0,0,1);
    }

    /** One thunderegg in the old rhyolite ash under the column: a slightly squashed sphere of tuff shell, calcite rind and an amethyst core, laid over
     *  rock only. A single cell of air, water, lava or a structure box in its reach, a centre that is not ash, or a host that is less than half ash, and no egg
     *  is laid (it never opens into a cave and never grows in basalt). */
    public static Result thunderegg(Terrain t,long seed,int x,int z,Volcanoes.Place place) {
        var none=new Result(0,0,0,0);
        if(!thundereggEdifice(place.edifice())||place.t()>1.1) return none;
        int cy=t.floor(x,z)-THUNDER_DEPTH_MIN-(int)(roll(seed,SALT_THUNDER,x,1,z)*THUNDER_DEPTH_SPAN);
        if(cy-THUNDER_REACH<=t.minY()+2||!thundereggAsh(t.get(x,cy,z))) return none;
        double scale=THUNDER_SCALE_MIN+roll(seed,SALT_THUNDER,x,2,z)*THUNDER_SCALE_SPAN;
        // The layers: core by distance, rind by distance AND every cell touching the core, shell every cell touching the rind. 2 core, 1 rind, 0 shell.
        var layer=new java.util.HashMap<Long,Integer>();
        for(int oy=-THUNDER_REACH;oy<=THUNDER_REACH;oy++) for(int oz=-THUNDER_REACH;oz<=THUNDER_REACH;oz++) for(int ox=-THUNDER_REACH;ox<=THUNDER_REACH;ox++) {
            int px=x+ox,py=cy+oy,pz=z+oz;
            double d=Math.sqrt(ox*ox+oy*oy*1.1*1.1+oz*oz)/scale+(roll(seed,SALT_THUNDER+1,px,py,pz)-.5)*.2;
            if(d<=THUNDER_CORE) layer.put(pack(px,py,pz),2);else if(d<=THUNDER_RIND) layer.put(pack(px,py,pz),1);
        }
        layer.put(pack(x,cy,z),2);
        for(var en:new java.util.ArrayList<>(layer.entrySet())) if(en.getValue()==2) touching(layer,en.getKey(),1);
        for(var en:new java.util.ArrayList<>(layer.entrySet())) if(en.getValue()==1) touching(layer,en.getKey(),0);
        int ash=0;
        for(var en:layer.entrySet()) {
            int px=unpackX(en.getKey()),py=unpackY(en.getKey()),pz=unpackZ(en.getKey());
            if(!t.inside(px,pz)||t.boxed(px,py,pz)) return none;
            var here=t.get(px,py,pz);
            if(!thundereggHost(here)) return none;
            if(thundereggAsh(here)) ash++;
        }
        if(ash*2<layer.size()) return none;
        for(var en:layer.entrySet()) {
            int v=en.getValue();
            t.set(unpackX(en.getKey()),unpackY(en.getKey()),unpackZ(en.getKey()),(v==2?Blocks.AMETHYST_BLOCK:v==1?Blocks.CALCITE:Blocks.TUFF).defaultBlockState());
        }
        return new Result(0,0,0,0,1);
    }

    /** Gives the six cells touching {@code cell} the layer {@code value} where they have none yet. */
    private static void touching(java.util.Map<Long,Integer> layer,long cell,int value) {
        int px=unpackX(cell),py=unpackY(cell),pz=unpackZ(cell);
        for(var d:Direction.values()) layer.putIfAbsent(pack(px+d.getStepX(),py+d.getStepY(),pz+d.getStepZ()),value);
    }
    private static long pack(int x,int y,int z) {return ((long)(x+(1<<24))&0x1FFFFFFL)<<38|((long)(y+(1<<11))&0xFFFL)<<26|((long)(z+(1<<24))&0x1FFFFFFL);}
    private static int unpackX(long p) {return (int)(p>>>38&0x1FFFFFFL)-(1<<24);}
    private static int unpackY(long p) {return (int)(p>>>26&0xFFFL)-(1<<11);}
    private static int unpackZ(long p) {return (int)(p&0x1FFFFFFL)-(1<<24);}
}
