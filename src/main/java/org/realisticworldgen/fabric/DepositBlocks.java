package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.*;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntToDoubleFunction;

/** THE ORE, LAID (docs/PLAN-ore.md). The blocks of every {@link Deposit} that reaches a chunk, and nothing else.
 *
 *  A deposit says WHAT a position in it is ({@link Deposits.Part}); this says which block that is, and whether the block
 *  already there may be replaced. The rule is one sentence: ore replaces only the rock it belongs in, and is that rock's own ore
 *  ({@link HostOreContent#of}: a vein type's in its vein rock, a country type's in the rock it replaces, a pair the table does
 *  not lay is skipped, a promoted body falls back to vanilla's stone and deepslate ores). A body is laid in the
 *  columns whose rock is one of its type's hosts, over blocks that are stone or its kin (never air, water, a cave, soil or
 *  sand). Bare cliffs can expose the connected tip of a shallow vein after the surface clues are laid. Everything
 *  it reads is its own chunk's blocks and the planet model, never a neighbour's, so a body that crosses a chunk border is
 *  laid by each side from the same answer and the world comes out the same whichever chunk was made first
 *  ({@code DepositBlockTests}).
 *
 *  After the placers: a river carrying diamond wash can leave flecked gravel; where it drains
 *  a gold province, the traps of the river (a bend's inside, a boulder's lee, the pool below a fall) hold GILDED sediments, and
 *  the richest bar heads show black-sand streaks (RIVER-GOLD 6.6 to 6.8). Both are brushed. */
final class DepositBlocks {
    private DepositBlocks() {}

    /** The chunk, as this pass sees it. {@code top} is the original highest solid block of a column. */
    interface Store {
        default boolean kaolinPockets() {return false;}
        default boolean greisenPockets() {return false;}
        default boolean bauxiteCrusts() {return false;}
        /** A store must certify open sky, build height and clearance from structure chunks before a rib may rise. */
        default boolean openForRib(int x,int y,int z) {return false;}
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        /** A brushable block (sediment, seam or pocket) was laid: give it the loot table {@code table}. */
        void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> table);
    }
    @FunctionalInterface interface Top {int at(int x,int z);}

    private static Block named(String path) {
        var id=Identifier.fromNamespaceAndPath("minecraft",path);
        var block=BuiltInRegistries.BLOCK.getValue(id);
        return block==Blocks.AIR&&!path.equals("air")?Blocks.STONE:block;
    }
    private static Block mine(String path) {
        var block=BuiltInRegistries.BLOCK.getValue(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path));
        return block==Blocks.AIR?Blocks.STONE:block;
    }

    /** The rock an ore may replace: every stone the lithology can paint. Not soil, sand, gravel, ice or anything an ore or a
     *  vein is made of that is not also a rock. */
    private static final Set<Block> HOST=new HashSet<>();
    /** The dark rocks, whose ore is the deepslate kind. Since ORES-EVERY-ROCK only the PROMOTED fallback and the fossil coal of a
     *  bed with no host coal ore read this: every other ore comes from {@link HostOreContent#of}. */
    private static final Set<Block> DARK=new HashSet<>();
    private static final Block[] STONE_ORE=new Block[Deposits.Ore.values().length],DEEP_ORE=new Block[Deposits.Ore.values().length];
    private static Block serpentinite,peridotite,quartzite,breccia,marble,sulfide,oxidised;
    private static final Set<Block> GRAVEL=new HashSet<>();
    private static boolean ready;
    private static synchronized void init() {
        if(ready) return;
        for(var b:new Block[]{Blocks.STONE,Blocks.DEEPSLATE,Blocks.GRANITE,Blocks.DIORITE,Blocks.ANDESITE,Blocks.TUFF,Blocks.CALCITE,SpeleoContent.KARST,SpeleoContent.SKARN,
                Blocks.BASALT,Blocks.SMOOTH_BASALT,Blocks.BLACKSTONE,Blocks.SANDSTONE,Blocks.RED_SANDSTONE,Blocks.TERRACOTTA,Blocks.CINNABAR})
            HOST.add(b);
        for(var family:RockFamily.values()) if(family.newRock) HOST.add(RockContent.rock(family));
        serpentinite=OphioliteContent.SERPENTINITE;peridotite=OphioliteContent.PERIDOTITE;quartzite=TepuiContent.QUARTZITE;
        HOST.add(serpentinite);HOST.add(peridotite);HOST.add(quartzite);
        breccia=RockContent.rock(RockFamily.BRECCIA);marble=RockContent.rock(RockFamily.MARBLE);sulfide=WorldgenContent.SULFIDE;
        oxidised=named("oxidized_copper");
        for(var b:new Block[]{Blocks.DEEPSLATE,Blocks.BASALT,Blocks.SMOOTH_BASALT,Blocks.BLACKSTONE,peridotite,RockContent.rock(RockFamily.SLATE),RockContent.rock(RockFamily.DOLERITE)})
            DARK.add(b);
        for(var o:Deposits.Ore.original()) {      // NO-3: a mod ore has no vanilla block and never promotes
            STONE_ORE[o.ordinal()]=named(o.id()+"_ore");DEEP_ORE[o.ordinal()]=named("deepslate_"+o.id()+"_ore");
        }
        GRAVEL.add(Blocks.GRAVEL);
        for(var family:RockFamily.values()) GRAVEL.add(RockContent.gravel(family));
        ready=true;
    }

    static boolean host(BlockState state) {init();return HOST.contains(state.getBlock());}
    static boolean gravel(BlockState state) {init();return GRAVEL.contains(state.getBlock());}

    /** The rock a VEIN type is made of: the block its GANGUE arm lays and the one its ore sits in (ORES-EVERY-ROCK 4.2). Null for
     *  a COUNTRY type (coal seam, red-bed copper, iron crust, pegmatite emerald), whose ore is a selvage in the rock it replaces.
     *  One table feeds both arms so the ore and the rock round it cannot drift apart. */
    private static Block veinRock(Deposit d) {
        return switch(d.type) {
            case KIMBERLITE_PIPE->serpentinite;
            case BANDED_IRON->d.province==Geology.Province.CRATON?JaspiliteContent.JASPILITE:quartzite;      // RK-1: banded iron on a craton is jaspilite; on metamorphic ground it is itabirite, quartzite here
            case LATERITE_IRON->LateriteContent.LATERITE;      // RK-2
            case SKARN_IRON,SKARN_COPPER,SKARN_LEAD_ZINC->SpeleoContent.SKARN;
            case PORPHYRY_COPPER->Blocks.DIORITE;
            case GOLD_LODE,EPITHERMAL_GOLD,FLUORITE_VEIN->Blocks.CALCITE;      // NO-5a: the fluorite vein's GANGUE is calcite; its ORE sits in the country rock (see oreRock)
            case GREISEN_TIN->GreisenContent.GREISEN;      // NO-5a: gangue and ore are both greisen (RK-3), the pair greisen_tin_ore
            case GRANITE_URANIUM->Blocks.GRANITE;      // NO-5a: vein uranium in granite
            case CINNABAR_STOCKWORK->Blocks.CINNABAR;
            case MARBLE_LAPIS,MARBLE_RUBY->marble;
            case SERPENTINE_JADE->serpentinite;
            default->null;
        };
    }

    /** The rock a body's ORE sits in when that is its vein rock, else null (the ore is a selvage in the country rock it replaces). A fluorite vein has a calcite
     *  gangue but its ore is in the granite or limestone round it (NEW-ORES 4.1: "gangue calcite, ore country"), so it differs from {@link #veinRock}. */
    private static Block oreRock(Deposit d) {return d.type==Deposits.Type.FLUORITE_VEIN?null:veinRock(d);}

    /** A visible sample must use the same fixed host as the deposit. A country-rock ore
     *  already identifies its own host, but we cannot recover the block it replaced. */
    static boolean matchesHost(Deposit body,Deposits.Ore ore,Block visible) {
        init();
        var host=oreRock(body);
        return host==null||HostOreContent.of(ore,host)==visible;
    }

    /** The ORE block of a body over the rock {@code block}: a vein type's ore is its vein rock's ore ({@link HostOreContent#of}), a
     *  country type's the ore of the rock it replaces. A pair the table does not lay ({@code null}) lays nothing: the rock stays.
     *  A PROMOTED body (the guarantee, sited where its type's host rock is absent) still lays every ore it has: a null pair there
     *  falls back to the old rule, deepslate ore in a dark rock and stone ore in any other, so the guarantee holds.
     *  A non-ore body has no ore. */
    private static Block ore(Deposit d,Block block) {
        var kind=d.type.ore;
        if(kind==null) return block;
        var vein=oreRock(d);
        var laid=HostOreContent.of(kind,vein!=null?vein:block);
        if(laid==null&&d.promoted&&kind.isOriginal()) laid=(DARK.contains(block)?DEEP_ORE:STONE_ORE)[kind.ordinal()];
        return laid==null?block:laid;
    }

    /** The secondary ore uses the same host as the primary, including country rock for carbonate lead-zinc pods. A pair the table does not
     *  lay falls back to the vein rock itself, as a GANGUE cell would be, so a missing row never leaves a hole in the vein.
     *  Amber waits for all bodies in layBodies. */
    private static Block second(Deposit d,Block block) {
        var vein=veinRock(d);
        var laid=d.type.second==null?null:HostOreContent.of(d.type.second,vein!=null?vein:block);
        return laid!=null?laid:vein!=null?vein:block;
    }

    /** The block a part of a deposit is, over the rock it replaces; null where the part leaves the rock as it was. */
    static BlockState block(Deposit d,Deposits.Part part,BlockState over,int x,int y,int z) {
        init();
        Block block=over.getBlock();
        if(d.type.fossil()) return fossilBlock(d,part,over,x,y,z);
        Block laid=switch(part) {
            case ORE->ore(d,block);
            case SECOND->second(d,block);
            case GANGUE->{
                var vein=veinRock(d);
                yield vein!=null?vein:d.type==Deposits.Type.PEGMATITE_EMERALD?Blocks.GRANITE:block;
            }
            case HALO->switch(d.type) {case KIMBERLITE_PIPE->peridotite;case PORPHYRY_COPPER->sulfide;default->block;};
            case CAP->switch(d.type) {
                case KIMBERLITE_PIPE->((x*31+z*17+y*7)&3)<3?breccia:Blocks.TUFF;
                case PORPHYRY_COPPER->Blocks.TERRACOTTA;
                default->block;
            };
            case SUPERGENE->oxidised;
            default->block;
        };
        return laid==block?over:laid.defaultBlockState();
    }

    static BlockState fossilBlock(Deposit d,Deposits.Part part,BlockState over,int x,int y,int z) {
        Block block=over.getBlock();
        return switch(part) {

            case ORE->{
                var coal=HostOreContent.of(Deposits.Ore.COAL,block);
                yield (coal!=null?coal:(DARK.contains(block)?DEEP_ORE:STONE_ORE)[Deposits.Ore.COAL.ordinal()]).defaultBlockState();
            }
            case GANGUE->Blocks.BONE_BLOCK.defaultBlockState().setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,
                    switch(d.boneAxis(x,y,z)) {case 0->net.minecraft.core.Direction.Axis.X;case 2->net.minecraft.core.Direction.Axis.Z;default->net.minecraft.core.Direction.Axis.Y;});
            case CAP->Blocks.CALCITE.defaultBlockState();
            default->over;
        };
    }

    /** Lays every deposit reaching the chunk whose minimum corner is ({@code minX}, {@code minZ}). {@code floor} is the lowest
     *  block it may touch. */
    static void lay(PlanetModel model,Deposits deposits,int minX,int minZ,int floor,Top top,Store store) {
        init();
        var ochre=new OchreStreams();
        var nearby=deposits.near(minX,minZ,minX+15,minZ+15);
        var ribs=layBodies(model,nearby,minX,minZ,floor,top,store,
                (x,z)->SurfaceProspecting.dry(model,x,z),(x,z)->model.lithology.profile(x,z),ochre);
        placers(model,deposits,minX,minZ,top,store);
        if(ribs!=null) ribs.finish(store);
        ochre.paint(minX,minZ,top,store,(x,z)->RiverCurrents.of(model).flow(x,z));
        ChromitePod.lay(model,minX,minZ,top,store,nearby);
        FieldMineralDeposits.lay(model,deposits,minX,minZ,floor,top,store,nearby);
        AdditionalMineralDeposits.lay(model,deposits,minX,minZ,floor,top,store,nearby);
        if(store.kaolinPockets()) KaolinPocket.lay(model,minX,minZ,floor,top,store);
    }
    /** The deposits of {@code list} laid into the chunk, nothing else: the seam a test lays a fixture body through. */
    static QuartzRibs layBodies(PlanetModel model,java.util.List<Deposit> list,int minX,int minZ,int floor,Top top,Store store) {
        return layBodies(model,list,minX,minZ,floor,top,store,(x,z)->SurfaceProspecting.dry(model,x,z));
    }
    static QuartzRibs layBodies(PlanetModel model,java.util.List<Deposit> list,int minX,int minZ,int floor,Top top,
                                Store store,SurfaceProspecting.Dry dry) {
        return layBodies(model,list,minX,minZ,floor,top,store,dry,(x,z)->model.lithology.profile(x,z));
    }

    @FunctionalInterface interface Profiles {Lithology.Profile at(int x,int z);}

    /** A fifth of skeletons can show an actual surviving bone on a bare ledge. Do not move
     *  a bed up, expose its coal, alter its shell pavement or manufacture a missing cell. */
    static boolean boneLedge(Deposit d,int i,int x,int y,int z,Top top,Store store) {
        if(d.type==Deposits.Type.AMMONITE_PAVEMENT||d.seed%5!=0||y<d.minY||y>d.maxY
                ||d.partAtDepth(x,y,z,0)!=Deposits.Part.GANGUE) return false;
        var over=store.get(x,y,z);
        if(!host(over)||over.is(Blocks.CINNABAR)||!over.getFluidState().isEmpty()
                ||!store.get(x,y+1,z).isAir()||!store.openForRib(x,y,z)) return false;
        var below=store.get(x,y-1,z);
        return !below.isAir()&&below.getFluidState().isEmpty()&&CliffLodes.ledge(i,x,y,z,top,store);
    }

    static QuartzRibs layBodies(PlanetModel model,java.util.List<Deposit> list,int minX,int minZ,int floor,Top top,
                                Store store,SurfaceProspecting.Dry dry,Profiles profiles) {
        return layBodies(model,list,minX,minZ,floor,top,store,dry,profiles,null);
    }

    static QuartzRibs layBodies(PlanetModel model,java.util.List<Deposit> list,int minX,int minZ,int floor,Top top,
                                Store store,SurfaceProspecting.Dry dry,Profiles profiles,OchreStreams ochre) {
        init();
        if(!list.isEmpty()) {
            AmberSeams amber=null;
            GreisenPocket pocket=null;
            var stains=new SurfaceProspecting();
            var cliffs=new CliffLodes();
            var traces=new VeinTraces();
            Geology.Province[] province=null;
            int[] tops=new int[256];
            for(int i=0;i<256;i++) tops[i]=Integer.MIN_VALUE;
            // RK-2c: the first body to lay a block keeps it. HOST holds the vein rocks (quartzite, serpentinite, skarn, calcite, marble...), so a later
            // body would otherwise read an older body's vein rock as host and overwrite it. Positions this call has set are never set again.
            java.util.BitSet claimed=list.size()>1?new java.util.BitSet():null;
            for(var d:list) {
                boolean pockets=d.type==Deposits.Type.GREISEN_TIN&&store.greisenPockets();
                int x0=Math.max(minX,d.minX),x1=Math.min(minX+15,d.maxX),z0=Math.max(minZ,d.minZ),z1=Math.min(minZ+15,d.maxZ);
                for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
                    int i=(z-minZ)*16+(x-minX);
                    if(!d.promoted) {
                        if(province==null) province=new Geology.Province[256];
                        if(province[i]==null) province[i]=model.geology.at(x+.5,z+.5);
                        if(!d.type.hosts.contains(province[i])) continue;
                    }
                    if(tops[i]==Integer.MIN_VALUE) tops[i]=top.at(x,z);
                    boolean fossil=d.type.fossil();
                    int hi=Math.min(d.maxY,tops[i]-1);
                    if(fossil&&tops[i]>floor&&boneLedge(d,i,x,tops[i],z,top,store)) hi=tops[i];
                    Lithology.Profile profile=null;
                    for(int y=Math.max(d.minY,floor);y<=hi;y++) {
                        // A fossil is weathered by its depth under the column's ground (6.3) and stands only in the units it was buried in.
                        var part=fossil?d.partAtDepth(x,y,z,tops[i]-y):d.part(x,y,z);
                        if(part==Deposits.Part.NONE) continue;
                        if(fossil) {
                            if(profile==null) profile=profiles.at(x,z);
                            if(!d.type.units.contains(profile.at(y))) continue;
                        }
                        var over=store.get(x,y,z);
                        if(!HOST.contains(over.getBlock())) continue;
                        int claim=(y-floor)*256+i;
                        if(claimed!=null&&claimed.get(claim)) continue;
                        if(AmberSeams.eligible(part,d.type.ore)) {
                            if(y<=floor) continue;
                            if(amber==null) amber=new AmberSeams();
                            amber.remember(d,x,y,z,claim,over);
                            continue;
                        }
                        var laid=block(d,part,over,x,y,z);
                        if(d.type==Deposits.Type.LATERITE_IRON&&store.bauxiteCrusts()
                                &&laid.is(LateriteContent.LATERITE)&&BauxiteCrust.at(model,d,part,x,y,z,tops[i]))
                            laid=LateriteContent.BAUXITE.defaultBlockState();
                        if(laid!=over) {
                            store.set(x,y,z,laid);
                            if(claimed!=null) claimed.set(claim);
                            if(pockets&&part==Deposits.Part.GANGUE&&laid.is(GreisenContent.GREISEN)
                                    &&y>floor&&tops[i]-y>=3)
                                pocket=GreisenPocket.consider(pocket,d,x,y,z);
                            if(y==tops[i]-1) cliffs.remember(i,d,x,y,z,part,laid);
                            if(y>=tops[i]-VeinTraces.RISE) traces.remember(i,y,tops[i]-y,d,part,laid);
                            if((part==Deposits.Part.ORE||part==Deposits.Part.SECOND)
                                    &&tops[i]-y<=SurfaceProspecting.LIMIT) {
                                var ore=HostOreContent.oreOf(laid.getBlock());
                                stains.record(i,tops[i]-y,ore,d,x,z);
                                if(ochre!=null&&part==Deposits.Part.ORE&&d.type.ore==Deposits.Ore.IRON&&ore==Deposits.Ore.IRON)
                                    ochre.remember(i,tops[i]-y,laid);
                            }
                        }
                    }
                }
            }
            stains.finish(minX,minZ,tops,store,dry);
            stains.scatter(minX,minZ,tops,top,store);
            cliffs.finish(minX,minZ,tops,top,store);
            var ribs=traces.finish(minX,minZ,floor,tops,province,claimed,store);
            stains.seeps(minX,minZ,floor,tops,top,claimed,store,dry);
            if(amber!=null) amber.finish(store,claimed,AmberContent.SEAM.defaultBlockState(),
                    s->HOST.contains(s.getBlock())||HostOreContent.oreOf(s.getBlock())!=null);
            if(pocket!=null) pocket.finish(store,GreisenContent.GREISEN,
                    HostOreContent.of(Deposits.Ore.TIN,GreisenContent.GREISEN),GreisenContent.POCKET.defaultBlockState());
            return ribs;
        }
        return null;
    }

    /** The placers of a column's bed: the diamond placer's brushable gravel, and gold's GILDED sediments (RIVER-GOLD 6.8). */
    static void placers(PlanetModel model,Deposits deposits,int minX,int minZ,Top top,Store store) {
        placers(RiverGold.of(model),minX,minZ,top,store,true,
                cell->deposits.placer(Deposits.Ore.SILVER,cell));
        JadeCobble.scatter(new JadeCobble.Network(model,deposits),minX,minZ,top,store);
    }
    static void placers(PlacerGold.Inputs in,int minX,int minZ,Top top,Store store) {placers(in,minX,minZ,top,store,true);}

    /** The pass of RIVER-GOLD 6.8, per column in this fixed order: (1) the cell memo and the {@code P < .04} skip; (2) the DIAMOND
     *  placer on the original gravel. The same winners, loot and seeds as suspicious gravel, now visibly graded
     *  by the diamond supply that set the odds. (3) the gold gate ({@link PlacerGold#wet}: the river's own
     *  water, never a lake or the sea); (4) a gold host in the window; (5) the exact prefilter; then {@link #gold}. {@code prefilter}
     *  false runs the full rule on every wet column (the tests prove the two give the same blocks). */
    static void placers(PlacerGold.Inputs in,int minX,int minZ,Top top,Store store,boolean prefilter) {
        placers(in,minX,minZ,top,store,prefilter,c->0);
    }

    static void placers(PlacerGold.Inputs in,int minX,int minZ,Top top,Store store,boolean prefilter,
                        IntToDoubleFunction silver) {
        init();
        long seed=in.seed();int sea=in.seaLevel();
        // Keep diamond gravel on its original grid, with independent memoization.
        var river=in instanceof RiverGold wash?wash:null;
        var grid=river==null?in:river.grid();
        int lastCell=-1,lastGrid=-1;double gold=0,diamond=0;int reach=0;
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            int local=grid.cell(x,z);
            if(local!=lastGrid) {
                lastGrid=local;
                diamond=grid.diamond(local);
                // Even the old shared cutoff belongs to that grid. A stronger or weaker
                // gold channel must not turn a marginal diamond draw on or off.
                if(diamond>0&&diamond<.04&&grid.gold(local)<PlacerGold.P_MIN) diamond=0;
            }
            int cell=river==null?local:river.feeder(x,z,local);
            if(cell!=lastCell) {lastCell=cell;gold=in.gold(cell);reach=in.reach(cell);}
            if(gold<PlacerGold.P_MIN&&diamond<=0) continue;
            var s=in.column(x,z);
            if(s.channelDistance()>1.4||!(Double.isFinite(s.water())||s.riverWater()>sea)) continue;
            int t=top.at(x,z);
            if(diamond>0) for(int y=t;y>=t-3;y--) {
                var over=store.get(x,y,z);
                if(!GRAVEL.contains(over.getBlock())) continue;
                double r=(Noise.mix(seed^0x91AC3L^(x*0x9E3779B97F4A7C15L)^(y*0x632BE59BD9B4E019L)^(z*0x85157AF5D66D8415L))>>>11)*0x1.0p-53;
                if(!(r<diamond*.05)) continue;
                store.set(x,y,z,DiamondGravelBlock.BLOCK.defaultBlockState()
                        .setValue(DiamondGravelBlock.RICH,denseDiamond(diamond)));
                store.brushable(x,y,z,Noise.mix(seed^x*31L^y*17L^z),PlacerLoot.DIAMOND);
            }
            if(gold>=PlacerGold.P_MIN&&PlacerGold.wet(sea,s)) gold(in,x,z,t,s,gold,cell,reach,store,prefilter,silver);
        }
    }

    /** Whether the block under window layer {@code d} is solid and dry (not air, not any fluid): a host rests on something. */
    private static boolean solidBelow(BlockState[] win,int d) {
        var below=win[d+1];
        return !below.isAir()&&below.getFluidState().isEmpty();
    }
    /** The lag factor L's condition for layer {@code d} of the ORIGINAL window: the block below is a solid non-host (rock), or clay
     *  under sand or gravel. Not solid: false (the layer is skipped before L is read). */
    private static boolean lagBelow(BlockState[] win,int d,PlacerHost host) {
        if(!solidBelow(win,d)) return false;
        var below=win[d+1];
        if(GildedContent.forHost(below.getBlock())==null) return true;
        return below.getBlock()==Blocks.CLAY&&(host==PlacerHost.SAND||host==PlacerHost.COARSE);
    }
    // At half supply or better, winners are at least half as frequent as at full supply.
    // This is a reach-level clue, independent of the archaeology roll hidden in each block.
    static boolean denseDiamond(double supply) {return supply>=.5&&supply<=1;}

    /** Original concentration of the final host, independent of pocket rolls, silver and later depletion. */
    static boolean denseGold(PlacerGold.Reading reading,PlacerHost host) {
        return reading.richness(host)>=PanYield.RICH;
    }

    /** Sand and gravel (vanilla or family), the hosts a black-sand streak may turn: never cobble, mud or clay. */
    private static boolean streakable(Block gilded) {
        return gilded==GildedContent.SAND||gilded==GildedContent.RED_SAND||gilded==GildedContent.GRAVEL;
    }

    /** One wet column of a gold river (6.8 steps 4 to 8). {@code t} is the bed top. */
    private static void gold(PlacerGold.Inputs in,int x,int z,int t,PlanetModel.Sample s,double p,int cell,int reach,Store store,boolean prefilter,
                             IntToDoubleFunction silver) {
        long seed=in.seed();
        var win=new BlockState[5];var gild=new Block[4];boolean any=false;
        for(int d=0;d<5;d++) win[d]=store.get(x,t-d,z);
        for(int d=0;d<4;d++) {gild[d]=GildedContent.forHost(win[d].getBlock());any|=gild[d]!=null;}
        if(!any) return;
        // L is read from the ORIGINAL window (a streaked block keeps the lag of the block it was), so the prefilter bound is exact.
        var lag=new boolean[4];
        for(int d=0;d<4;d++) if(gild[d]!=null) lag[d]=lagBelow(win,d,GildedContent.hostClass(gild[d]));
        double k=PlacerGold.k(seed,x,z),n2=PlacerGold.n2(seed,x,z);
        var fining=PlacerGold.fining(reach);
        if(prefilter&&!PlacerGold.streakPossible(p,n2)) {
            boolean live=false;
            for(int d=0;d<4&&!live;d++) {
                if(gild[d]==null) continue;
                double pm=PlacerGold.pmax(p,k,d,PlacerGold.lagFactor(lag[d]),GildedContent.hostClass(gild[d]),fining,false);
                live=PlacerGold.u(seed,PlacerGold.SALT_LOTTERY,x,t-d,z)<pm;
            }
            if(!live) return;
        }
        if(in.boulder(x,z,s)) return;
        var site=in.traps(x,z,s);
        if(site==null) return;
        var read=PlacerGold.read(seed,x,z,p,reach,site,in.confluence(cell));
        if(PlacerGold.streak(read)) {
            for(int d=0;d<=(PlacerGold.streakSecondLayer(read.ss())?1:0);d++) {
                if(gild[d]==null||!streakable(gild[d])||!solidBelow(win,d)) continue;
                var black=WorldgenContent.BLACK_SAND.defaultBlockState();
                store.set(x,t-d,z,black);win[d]=black;gild[d]=GildedContent.BLACK_SAND;
            }
        }
        // Only proven winning columns need the secondary ore query.
        double supply=-1;
        for(int d=0;d<4;d++) {
            if(gild[d]==null||!solidBelow(win,d)) continue;
            var host=GildedContent.hostClass(gild[d]);
            double chance=PlacerGold.chance(read.richness(host),read.k(),d,PlacerGold.lagFactor(lag[d]),host,read.fining());
            int y=t-d;
            if(!(PlacerGold.u(seed,PlacerGold.SALT_LOTTERY,x,y,z)<chance)) continue;
            var tier=PlacerGold.tier(read,host,PlacerGold.u(seed,PlacerGold.SALT_POCKET,x,y,z));
            if(supply<0) supply=silver.applyAsDouble(cell);
            store.set(x,y,z,gild[d].defaultBlockState().setValue(GildedBlock.RICH,denseGold(read,host)));
            store.brushable(x,y,z,Noise.mix(seed^x*31L^y*17L^z),PlacerLoot.natural(tier,supply,seed,x,y,z));
        }
    }
}
