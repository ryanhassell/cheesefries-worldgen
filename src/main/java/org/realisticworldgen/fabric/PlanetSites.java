package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverFeatures;
import org.realisticworldgen.planet.riverform.RiverType;

/** R247. Where the planet holds each biome and landform this mod adds, answered from the model's own site lists and rules:
 *  planet-wide, never a block scan bounded by a radius.
 *
 *  Every kind is one {@link Kind} in {@link #KINDS}, registered in the static block below by ONE line, and the command tree
 *  ({@link PlanetCommands}) builds a {@code /planet locate <id>} literal and a {@code near} row from each registration. A new
 *  biome adds itself with one of the two builders:
 *
 *  <ul>
 *  <li>{@link #sites} for a class that keeps a list of what it placed ({@code SulfurFlats.fields()}, {@code BlueHoles.holes()}):
 *      a position for each entry, a probe that turns an entry into a standing place (or nothing, when the entry holds none),
 *      and the absence reason. The whole list is ranked by distance, which costs one pass over it, and only the nearest
 *      entries are probed.</li>
 *  <li>{@link #cells} for a biome decided by a rule rather than a list (salt flats, sabkha, beaches): a gate on the coarse
 *      cells' stored fields that no instance can lie outside of, and a probe that confirms the rule itself on columns inside
 *      a gated cell. The gate is one pass over the cell arrays; columns are sampled only in the nearest gated cells, in order,
 *      until enough are confirmed or the search's time budget runs out, and a result cut short by the budget says so.</li>
 *  </ul>
 *
 *  Nothing here changes terrain or reads a chunk. The standing Y is the ground or water surface for surface kinds and a
 *  block of the passage's own air, over its floor, for cave kinds. */
public final class PlanetSites {
    private PlanetSites() {}
    public enum Ground {SURFACE,CAVE}
    /** A standing place: block X/Z, the Y to stand at, and a short description of the instance. */
    public record Site(int x,int y,int z,String note) {}
    public record Hit(Site site,double distance) {}
    /** The nearest hits, nearest first. {@code absence} explains an empty planet (null when the planet holds some);
     *  {@code complete} is false when the time budget stopped the search with candidates left unexamined. */
    public record Result(List<Hit> hits,String absence,int candidates,int examined,boolean complete) {
        /** An instance can exist even when every sampled landing is unsafe or claimed by a different biome. */
        boolean sampledMiss() {return complete&&examined>0&&hits.isEmpty();}
    }
    private static final Claim NO_SHELF=(x,y,z)->false;
    /** One search: from block (x, z), at most {@code limit} hits within {@code radius} blocks, until {@code deadline} (System.nanoTime). */
    public record Query(PlanetModel model,double x,double z,double radius,int limit,long deadline,Claim claim) {
        public Query(PlanetModel model,double x,double z,double radius,int limit,long deadline) {
            this(model,x,z,radius,limit,deadline,null);
        }
        /** A command knows which biome actually wins overlaps. Standalone model queries still check physical eligibility. */
        Query checking(Kind kind,net.minecraft.world.level.biome.BiomeSource source) {
            if(kind.search() instanceof MoorDeltaLocator habitat) {
                var id=net.minecraft.resources.Identifier.parse(kind.biome());
                return new Query(model,x,z,radius,limit,deadline,habitat.claim(this,source,id));
            }
            if(kind.biome()==null||!(source instanceof PlanetBiomeSource planet)) return this;
            var biome=net.minecraft.resources.Identifier.parse(kind.biome());
            if(kind.id().equals("glacial_flour_lakes")) {
                // The Worldgen-only preset and older sources can have the lake without the silt biome.
                if(!planet.hasGlacialFlourLakes()) return planet.hasGlaciers()
                        ?new Query(model,x,z,radius,limit,deadline,new LakeClaim(null,(bx,bz)->Glaciers.of(model).at(bx,bz))):this;
                Claim lake=sabkhaClaim((qx,qy,qz)->{
                    // A rejected quart must not build unrelated landforms just to name the losing biome.
                    // Pass eligible columns to the real source for priority and holder checks.
                    int bx=qx*4,by=qy*4,bz=qz*4;
                    var s=model.column(bx,bz);
                    if(by<s.height()-8||by>(Double.isFinite(s.water())&&s.water()>s.height()?s.water():s.height())+32
                            ||GlacialLakes.of(model).claimant(s,bx,bz)<0) return null;
                    return planet.getNoiseBiome(qx,qy,qz,null);
                },biome);
                if(planet.hasGlaciers()) lake=new LakeClaim(lake,(bx,bz)->Glaciers.of(model).at(bx,bz));
                return new Query(model,x,z,radius,limit,deadline,lake);
            }
            // Without the optional holder the generator skips the shelf pass altogether.
            if(kind.id().equals("ice_shelf")&&!planet.hasIceShelves())
                return new Query(model,x,z,radius,limit,deadline,NO_SHELF);
            Claim check=(kind.id().equals("sabkha")||kind.id().equals("glacier")||kind.id().equals("ice_shelf")
                    ||kind.id().equals("mud_volcanoes"))
                    ?sabkhaClaim(planet.createResolver(null),biome)
                    :(qx,qy,qz)->planet.getNoiseBiome(qx,qy,qz,null).is(biome);
            if(kind.id().equals("salt_flats")) {
                // A pan's dry lattice point can still zoom into the neighboring basin biome.
                // Preserve the physical search on older sources without the optional holder.
                if(!planet.hasSaltFlats()) return this;
                check=deepLakeClaim(model.seed,planet.createResolver(null),biome);
            }
            if(kind.id().equals("deep_cave_lake")) {
                // A generator without the optional holder still has the physical chamber.
                if(planet.named(PlanetBiomeSource.Named.DEEP_CAVE_LAKE).isEmpty()) return this;
                check=deepLakeClaim(model.seed,planet.createResolver(null),biome);
            }
            return new Query(model,x,z,radius,limit,deadline,check);
        }
        /** A tidal flat, glacier margin, ice shelf, silt bank or mud field can pass its own quart but land in a neighbouring biome.
         *  Confirm the displayed waypoint before the probe stops trying this feature. */
        Claim sabkhaClaim(net.minecraft.world.level.biome.NoiseBiomeResolver source,net.minecraft.resources.Identifier id) {
            var zoom=new net.minecraft.world.level.biome.BiomeManager(source,
                    net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(model.seed));
            return new Claim() {
                public boolean at(int x,int y,int z) {var h=source.getNoiseBiome(x,y,z);return h!=null&&h.is(id);}
                @Override public boolean atBlock(int x,int y,int z) {
                    if(expired()||!Claim.super.atBlock(x,y,z)||expired()) return false;
                    if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
                        // rank reports the nearest repeat, whose biome zoom uses its own block coordinates.
                        double[] here=image(x+.5,z+.5);
                        x=(int)Math.floor(here[0]);
                        z=(int)Math.floor(here[1]);
                    }
                    var h=zoom.getBiome(x,y,z);return h!=null&&h.is(id);
                }
            };
        }
        boolean expired() {return System.nanoTime()>deadline;}
        boolean matches(int bx,int by,int bz) {
            // Reject before selecting one landing for this feature. Otherwise rank can discard its only
            // result even when a second landing in the same feature lies inside the requested radius.
            return !expired()&&distance(bx+.5,bz+.5)<=radius&&(claim==null||claim.atBlock(bx,by,bz));
        }
        /** The planet's copy of a point nearest the origin: a wrapped planet repeats, and the answer is the nearest repeat. */
        double[] image(double px,double pz) {
            if(model.config.topology()!=PlanetConfig.Topology.WRAPPED) return new double[]{px,pz};
            int side=model.config.side();
            return new double[]{px-side*Math.rint((px-x)/side),pz-side*Math.rint((pz-z)/side)};
        }
        double distance(double px,double pz) {double[] at=image(px,pz);return Math.hypot(at[0]-x,at[1]-z);}
    }
    @FunctionalInterface public interface Search {Result find(Query query);}
    /** PlanetBiomeSource reads a four-block biome cell at its centre, including on negative axes. */
    static int centre(int block) {return (block&~3)+2;}
    @FunctionalInterface public interface Claim {
        boolean at(int quartX,int quartY,int quartZ);
        default boolean atBlock(int x,int y,int z) {return at(x>>2,y>>2,z>>2);}
    }
    // A curved bank can lie on either side of a quart boundary. Only the zoomed biome
    // at the player's feet decides the name. Requiring the raw quart too loses valid banks.
    static Claim deepLakeClaim(long seed,net.minecraft.world.level.biome.NoiseBiomeResolver source,
                               net.minecraft.resources.Identifier id) {
        var zoom=new net.minecraft.world.level.biome.BiomeManager(source,
                net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(seed));
        return new Claim() {
            public boolean at(int x,int y,int z) {return source.getNoiseBiome(x,y,z).is(id);}
            public boolean atBlock(int x,int y,int z) {
                return zoom.getBiome(new net.minecraft.core.BlockPos(x,y,z)).is(id);
            }
        };
    }
    @FunctionalInterface interface CheckedProbe<T> {List<Site> probe(Query query,T item);}
    /** A locatable thing. `biome` is the one a player is sent to; `alsoBiomes` are the others the same search
     *  answers for, because a landform can be several biomes in one place -- a tepui is a summit, a wall and a
     *  talus, and a player asking for any of the three wants the same tepui. */
    public record Kind(String id,String label,String biome,java.util.List<String> alsoBiomes,Ground ground,Search search) {
        public Kind(String id,String label,String biome,Ground ground,Search search) {this(id,label,biome,java.util.List.of(),ground,search);}
        public boolean answersFor(String b) {return b!=null&&(b.equals(biome)||alsoBiomes.contains(b));}
    }
    @FunctionalInterface interface Position<T> {double[] at(PlanetModel model,T item);}
    @FunctionalInterface interface Probe<T> {List<Site> probe(PlanetModel model,T item);}
    @FunctionalInterface interface Gate {boolean test(PlanetModel model,int cell);}

    private static final Map<String,Kind> KINDS=new LinkedHashMap<>();
    public static Collection<Kind> kinds() {return Collections.unmodifiableCollection(KINDS.values());}
    public static Kind kind(String id) {return KINDS.get(id);}
    /** The kind whose biome this is, or null: {@code /planet locate biome} answers a registered biome from its site list. */
    public static Kind byBiome(String biome) {
        for(var k:KINDS.values()) if(k.answersFor(biome)) return k;
        return null;
    }
    static void register(Kind kind) {
        if(KINDS.putIfAbsent(kind.id(),kind)!=null) throw new IllegalStateException("Duplicate planet site kind "+kind.id());
    }

    /** How far past the cell's stored climate the salt flat gate reaches, since a column's own climate wanders from its cell's. */
    private static final double CLIMATE_SLACK=.05;
    /** Blocks a tube can run from its vent, for ranking: the longest trunk and the crater round the vent, generously. */
    static final double LAVA_REACH=1600;
    /** R440. How far from an edifice's centre its standing place can lie, for ranking. */
    static final double VOLCANO_REACH=3000;
    /** How far round a dune cell's centre a crest is looked for, in blocks: a few dune spacings. */
    static final double DUNE_REACH=DesertDunes.SPACING_LINEAR*2;
    /** Block radius about the pan's central quart. Allow for rounding to that quart when ranking fields. */
    private static final int SALAR_RADIUS=400;
    private static final int BANK_RADIUS=8;
    /** The dune field a cell must carry for {@code /planet locate dunes} to consider it. LOW, and the probe does the
     *  real work: a cell only has to be dune country at all, and {@link #duneSite} then refuses it unless the sampler
     *  actually laid {@code DesertDunes.BIOME_SAND} of sand somewhere near its middle. At .35 the world smoke's SMALL
     *  planet reported "no site" over 95 cells of dune country that carry sand three blocks deep, because a small
     *  planet's dune country is all margin and none of its cells reach a third of the field. */
    static final double DUNE_SITE=.10;
    /** A cave river's reach from the cell that seeds its tile: the tile's diagonal and the longest walk. */
    static final double RIVER_REACH=1024*Math.sqrt(2)+900;
    /** Bound the full lobes, including their lateral spread and toe beyond the main course. */
    static final double OBSIDIAN_REACH=ObsidianFlows.MAX_LENGTH+5*ObsidianFlows.MAX_HALF;
    private static final Map<String,Sands.Kind> BEACHES=new HashMap<>();

    // ---- The registrations: one line per biome or landform. ----
    // The ranked point can be half a block from its block centre, plus one neighbour on either axis.
    static final double DELTA_LANDING_SLACK=1.5*Math.sqrt(2);
    static {
        register(new Kind("waterfall","waterfalls",null,Ground.SURFACE,sites(m->m.rivers.waterfalls(),PlanetSites::fall,PlanetSites::fallSite,0,
                m->"no river crosses a resistant knickpoint")));
        register(new Kind("salmon_rapid","salmon rapid habitat",null,Ground.SURFACE,PlanetSites::salmonRapids));
        // RIVER-TYPES-V2 RT-4: /planet locate river_type <type>, one kind per active type (a modifier type is found by its modifier bit), found from the type store (17 stations per reach).
        for(var type:RiverType.values()) {
            if(type==RiverType.EPHEMERAL) continue; // Reserved ordinal, never a surface river to locate.
            register(new Kind(PlanetSites.RIVER_TYPE+type.name().toLowerCase(Locale.ROOT),type.name().toLowerCase(Locale.ROOT).replace('_',' ')+" river",null,Ground.SURFACE,
                    sites(m->m.riverTypes().sites(type),PlanetSites::riverTypePoint,PlanetSites::riverTypeSite,
                            type==RiverType.DELTA?DELTA_LANDING_SLACK:0,
                            m->"none of its river stations is classified "+type.name().toLowerCase(Locale.ROOT).replace('_',' '))));
        }
        register(new Kind("frozen_waterfall","frozen waterfalls",null,Ground.SURFACE,sites(m->FrozenFalls.of(m).falls(),(m,f)->new double[]{f.x()+.5,f.z()+.5},
                PlanetSites::frozenFallSite,0,m->"none of its waterfalls stands where the winter freezes moving water")));
        register(new Kind("wonder","great landforms",null,Ground.SURFACE,sites(m->m.wonders,(m,w)->cellCentre(m,w.cell()),
                (m,w)->List.of(wonderSite(m,w)),0,m->"its terrain offered no site for a great landform")));
        register(new Kind("salt_flats","salt flats","realistic_worldgen:salt_flats",Ground.SURFACE,checkedCells(PlanetSites::saltGate,PlanetSites::saltProbe,
                m->"it has no arid, unfrozen evaporite basin above the sea")));
        register(new Kind("soda_lakes","soda lakes","realistic_worldgen:soda_lakes",Ground.SURFACE,cells((m,c)->sodaGate(m,c,false),(m,c)->sodaProbe(m,c,false),
                m->sodaAbsence(m,false))));
        register(new Kind("natron_lakes","natron lakes","realistic_worldgen:natron_lakes",Ground.SURFACE,cells((m,c)->sodaGate(m,c,true),(m,c)->sodaProbe(m,c,true),
                m->sodaAbsence(m,true))));
        register(new Kind("sabkha","sabkha","realistic_worldgen:sabkha",Ground.SURFACE,checkedCells(PlanetSites::sabkhaGate,PlanetSites::sabkhaProbe,
                m->"it has no hot, arid, low coast")));
        register(new Kind("sulfur_flats","sulfur flats","realistic_worldgen:sulfur_flats",Ground.SURFACE,sites(m->m.sulfurFlats().fields(),(m,f)->new double[]{f.x(),f.z()},
                (m,f)->List.of(surface(m,new double[]{f.x(),f.z()},f.source().name().toLowerCase(Locale.ROOT)+" heat, "+Math.round(f.radius())+" m across")),0,
                m->funnel(m.sulfurFlats().census(),m.sulfurFlats().fields().size(),new int[]{2,3,4},
                        "it has no arid closed basin","none of its arid basins lies over geothermal heat","none of its heated basins vents"))));
        register(new Kind("travertine_terraces","travertine terraces","realistic_worldgen:travertine_terraces",Ground.SURFACE,
                checkedFootprints(m->m.travertineTerraces().fields(),(m,f)->new double[]{f.springX()+.5,f.springZ()+.5},PlanetSites::travertineSite,
                f->Math.hypot(f.maxX()-f.minX(),f.maxZ()-f.minZ())+1,
                m->funnel(m.travertineTerraces().census(),m.travertineTerraces().fields().size(),new int[]{3,4,5},
                        "it has no carbonate land","none of its carbonate lies over geothermal heat","none of its heated carbonate vents"))));
        register(new Kind("hot_springs","hot springs","realistic_worldgen:hot_springs",Ground.SURFACE,
                checkedFootprints(m->m.hotSprings().groups(),(m,g)->new double[]{g.x()+.5,g.z()+.5},PlanetSites::hotSpringSite,
                g->Math.hypot(g.maxX()-g.minX(),g.maxZ()-g.minZ())+1,
                m->funnel(m.hotSprings().census(),m.hotSprings().groups().size(),new int[]{2,3,4},
                        "it has no land above the shore","none of its land lies over geothermal heat",
                        "none of its heated land vents through rock that is not carbonate"))));
        register(new Kind("springs","springs",null,Ground.SURFACE,PlanetSites::springSearch));
        register(new Kind("geyser_basins","geyser basins","realistic_worldgen:geyser_basins",Ground.SURFACE,
                checkedSites(m->m.geyserBasins().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::geyserSite,GeyserBasins.MAX_FIELD_REACH,
                m->funnel(m.geyserBasins().census(),m.geyserBasins().fields().size(),new int[]{2,3,4,5,6},
                        "it has no land above the sea","none of its land is silicic rock free of carbonate",
                        "none of its silicic country lies under air wet enough to recharge a geyser",
                        "none of its wet silicic country lies over geothermal heat","none of its heated wet silicic country vents"))));
        register(new Kind("blue_holes","blue holes","realistic_worldgen:blue_hole",Ground.SURFACE,sites(m->m.blueHoles().holes(),(m,h)->new double[]{h.x,h.z},
                (m,h)->List.of(surface(m,new double[]{h.x,h.z},Math.round(h.depth)+" m deep, "+Math.round(2*h.radius)+" m across")),0,
                m->funnel(m.blueHoles().census(),m.blueHoles().holes().size(),new int[]{3,5},
                        "it has no shallow, karstified carbonate bank","its carbonate banks drew no candidate hole"))));
        register(new Kind("hydrothermal_vents","hydrothermal vent fields","realistic_worldgen:hydrothermal_vents",Ground.SURFACE,sites(m->m.hydrothermalVents().fields(),
                (m,f)->new double[]{f.x,f.z},(m,f)->List.of(surface(m,new double[]{f.x,f.z},String.format(Locale.ROOT,"on the sea floor %.0f m down, %d chimneys, the tallest %d m",
                        f.depth,f.chimneys().size(),f.chimneys().stream().mapToInt(HydrothermalVents.Chimney::height).max().orElse(0)))),0,
                m->m.hydrothermalVents().candidateCells()==0?"no spreading ridge is young enough and "+Math.round(HydrothermalVents.DEPTH_MIN)+" m or more under the sea"
                        :"its hot, deep ridge axis drew no field: "+m.hydrothermalVents().census())));
        register(new Kind("brine_pools","brine pools","realistic_worldgen:brine_pool",Ground.SURFACE,checkedSites(m->m.brinePools().pools(),(m,p)->new double[]{p.x,p.z},
                PlanetSites::brineSite,2*BrinePools.RADIUS_MAX,
                m->funnel(m.brinePools().census(),m.brinePools().pools().size(),new int[]{4,1},
                        "it has no salt-bearing deep continental margin: no slope or rise lies under arid air or beside evaporite ground",
                        "its salt provinces raised no dome"))));
        register(new Kind("stone_forests","stone forests","realistic_worldgen:stone_forest",Ground.SURFACE,checkedSites(m->m.stoneForests().fields(),(m,f)->new double[]{f.x(),f.z()},
                PlanetSites::stoneForestSite,StoneForests.RADIUS_MAX*StoneForests.REACH+1,
                m->funnel(m.stoneForests().census(),m.stoneForests().fields().size(),new int[]{2,3},
                        "it has no wet, warm carbonate upland","its karst districts drew no candidate field"))));
        register(new Kind("rainbow_mountains","rainbow mountains","realistic_worldgen:rainbow_mountains",Ground.SURFACE,cells(PlanetSites::rainbowGate,PlanetSites::rainbowProbe,
                m->funnel(m.rainbowMountains().census(),m.rainbowMountains().provinces(),new int[]{1,2,3,4,5},
                        "it has no land above the sea","none of its land is a sandstone and mudstone sequence","none of its clastic country is hot and arid",
                        "none of its hot clastic country is gently folded","none of its folded red beds stands raised and unstepped"))));
        register(new Kind("yardangs","yardangs","realistic_worldgen:yardangs",Ground.SURFACE,
                // The winning crest can be 196 blocks from the field centre, plus block rounding.
                sites(m->m.yardangs().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::yardangSite,200,
                m->funnel(m.yardangs().census(),m.yardangs().fields().size(),new int[]{1,2,3,4,5,6,7},
                        "it has no land above the sea","none of its land is a soft mudstone and sandstone sequence",
                        "none of its soft-bedded country is desert","none of its soft-bedded desert is flat",
                        "none of its flat soft-bedded desert is unfolded","none of its unfolded soft desert beds lies on a basin floor",
                        "none of its soft-bedded desert basins lies under a steady wind"))));
        register(new Kind("gypsum_dunes","white gypsum dunes","realistic_worldgen:gypsum_dunes",Ground.SURFACE,
                sites(m->m.gypsumDunes().fields(),(m,f)->new double[]{f.headX(),f.headZ()},PlanetSites::gypsumSite,
                        GypsumDunes.LENGTH_MAX,
                m->funnel(m.gypsumDunes().census(),m.gypsumDunes().fields().size(),new int[]{1,2},
                        "it has no arid closed evaporite basin above the sea","none of its evaporite pans is big enough to feed a dune field"))));

        // The desert's dune fields, stood on a crest, and R386's oases, on the green at the water.
        register(new Kind("dunes","dune fields","minecraft:desert",Ground.SURFACE,
                cells(PlanetSites::duneGate,PlanetSites::duneSite,DUNE_REACH,null,
                m->"no cell of its desert country carries a dune field: "+m.dunes().census())));
        register(new Kind("oasis","oases","realistic_worldgen:oasis",Ground.SURFACE,
                sites(m->m.oases().oases(),(m,o)->new double[]{o.wx(),o.wz()},PlanetSites::oasisSite,Oases.POND_REACH,
                m->funnel(m.oases().census(),m.oases().oases().size(),new int[]{1,2,3,4},
                        "it has no land above the sea","none of its land is dry, unfrozen desert off an evaporite pan",
                        "all of its desert lies by a river or a lake, which a water table surfaces into instead",
                        "the water table surfaces nowhere in its desert"))));
        register(new Kind("slot_canyon","slot canyons","realistic_worldgen:slot_canyon",Ground.SURFACE,
                cells(PlanetSites::slotGate,PlanetSites::slotSite,
                m->funnel(m.slotCanyons().census(),m.slotCanyons().headCount(),new int[]{1,2,3,4,5,6,7},
                        "it has no land above the sea","none of its land is a cemented sandstone bench with no mudstone in it",
                        "none of its sandstone benches stands in dry country","none of its dry sandstone benches carries a flash-flood wash",
                        "none of its washes runs over flat ground","none of its flat washes lies in unfolded beds",
                        "no cell of that ground reached the bar a canyon head has to clear"))));
        register(new Kind("salar","salar","realistic_worldgen:salar",Ground.SURFACE,
                checkedSites(m->m.salars().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::salarSite,SALAR_RADIUS+4,
                m->funnel(m.salars().census(),m.salars().fields().size(),new int[]{1,2,3,4,5,6},
                        "it has no dry evaporite floor above the sea","its evaporite cells form no connected basin",
                        "none of its basins is big enough to be a salar rather than a salt flat",
                        "none of its big basins stands in a highland","none of the floors of those basins is level enough to be a lake bed",
                        "none of those basins is closed: every one has a way out for its salt"))));
        register(new Kind("patterned_ground","patterned ground","realistic_worldgen:patterned_ground",Ground.SURFACE,
                sites(m->m.patternedGround().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::patternedGroundSite,0,
                m->funnel(m.patternedGround().census(),m.patternedGround().fields().size(),new int[]{2,3},
                        "it has no flat, wet, frozen lowland","its frozen lowlands drew no candidate field"))));
        register(new Kind("pingo","pingos",null,Ground.SURFACE,
                sites(m->m.patternedGround().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::pingoSite,PatternedGround.RADIUS_MAX*PatternedGround.REACH,
                m->m.patternedGround().fields().isEmpty()
                        ?funnel(m.patternedGround().census(),m.patternedGround().fields().size(),new int[]{2,3},
                                "it has no flat, wet, frozen lowland","its frozen lowlands drew no candidate field")
                        :"none of its frozen lowlands holds a drained lake bed for an ice lens to lift")));
        register(new Kind("thermokarst","thermokarst","realistic_worldgen:thermokarst",Ground.SURFACE,
                sites(m->m.thermokarst().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::thermokarstSite,0,
                m->funnel(m.thermokarst().census(),m.thermokarst().fields().size(),new int[]{2,3},
                        "it has no thawing, ice-rich, wooded lowland at the warm edge of its permafrost",
                        "its thawing lowlands drew no candidate field"))));
        register(new Kind("prairie_potholes","prairie potholes","realistic_worldgen:prairie_potholes",Ground.SURFACE,
                checkedSites(m->m.prairiePotholes().fields(),(m,f)->new double[]{f.x(),f.z()},PlanetSites::prairiePotholeSite,
                PrairiePotholes.RADIUS_MAX*PrairiePotholes.REACH+1,
                m->funnel(m.prairiePotholes().census(),m.prairiePotholes().fields().size(),new int[]{2,3},
                        "it has no undrained grassland plain that an ice sheet covered and left",
                        "its till plains drew no candidate field"))));
        register(new Kind("beaver_dam","beaver dams",null,Ground.SURFACE,
                habitatSites(m->org.realisticworldgen.planet.BeaverColonies.of(m).candidates(),(m,c)->new double[]{c.x(),c.z()},
                        PlanetSites::beaverDamSite,org.realisticworldgen.planet.BeaverColonies.POND_REACH,
                        m->"it has no small unfrozen stream in wooded valley country: "+org.realisticworldgen.planet.BeaverColonies.of(m).census())));
        register(new Kind("otter_holt","otter holts",null,Ground.SURFACE,
                habitatSites(m->org.realisticworldgen.planet.OtterHolts.of(m).candidates(),(m,c)->new double[]{c.x(),c.z()},
                        PlanetSites::otterHoltSite,org.realisticworldgen.planet.OtterHolts.ACROSS+org.realisticworldgen.planet.OtterHolts.SLIDE,
                        m->"it has no unfrozen wooded river with a bank an otter could hole up in")));

        register(new Kind("boulder","big land boulders",null,Ground.SURFACE,
                cells(PlanetSites::boulderGate,PlanetSites::boulderProbe,
                        m->"it has no dry ordinary ground a boulder could stand on")));
        // ORE. /planet locate deposit <ore>: the nearest body of each progression ore, the planet's guaranteed one included. The cells
        // are the coarse gate (rock that could host the ore, plus the guaranteed body's own cell), and the probe lists the bodies
        // centred in a cell, so the answer is a deposit a chunk would really lay.
        for(var ore:Deposits.Ore.values())
            register(new Kind("deposit_"+ore.id(),ore.id()+" deposit",null,Ground.SURFACE,
                    cells((m,cell)->Deposits.of(m).hostCellSet(ore).get(cell),(m,cell)->depositSites(m,ore,cell),
                            m->"its rock holds none of the host this ore needs")));
        register(new Kind("glacial_flour_lakes","glacial-flour lakes","realistic_worldgen:glacial_flour_lakes",Ground.SURFACE,
                q->checkedFootprints(m->GlacialLakes.of(m).lakes(),(m,l)->new double[]{l.x(),l.z()},PlanetSites::glacialLakeSite,
                l->2*glacialReach(q.model(),l)+3, // radial probe plus bank walk and rounding
                m->GlacialLakes.of(m).census().startsWith("0 flour")?"none of its glaciers drains into a lake whose water they can colour: "+GlacialLakes.of(m).census()
                        :"its glacier meltwater reaches no lake in a large enough share: "+GlacialLakes.of(m).census()).find(q)));
        register(new Kind("block_field","block fields","realistic_worldgen:block_field",Ground.SURFACE,
                PlanetSites::blockFieldSearch));
        register(new Kind("stony_desert","stony deserts","realistic_worldgen:stony_desert",Ground.SURFACE,
                cells(PlanetSites::stonyGate,PlanetSites::stonyProbe,
                m->"it has no arid, warm desert country on hard shedding rock under a deflating wind: "+StonyDesert.of(m).census())));
        register(new Kind("gale_steppe","gale steppes","realistic_worldgen:gale_steppe",Ground.SURFACE,
                cells(PlanetSites::galeGate,PlanetSites::galeProbe,
                m->"it has no cool, treeless grass plain in the planet's strongest steady winds on low relief: "+GaleSteppe.of(m).census())));
        register(new Kind("heather_moor","heather moor","realistic_worldgen:heather_moor",Ground.SURFACE,MoorDeltaLocator.MOOR));
        register(new Kind("inland_delta","inland delta","realistic_worldgen:inland_delta",Ground.SURFACE,MoorDeltaLocator.DELTA));
        register(new Kind("dry_valleys","dry valleys","realistic_worldgen:dry_valleys",Ground.SURFACE,
                q->noCandidates(q,m->"the planet generator does not place this biome")));
        register(new Kind("malpais","malpais","realistic_worldgen:malpais",Ground.SURFACE,MoorDeltaLocator.MALPAIS));
        register(new Kind("bubble_lakes","bubble lakes","realistic_worldgen:bubble_lakes",Ground.SURFACE,MoorDeltaLocator.BUBBLE));
        register(new Kind("mud_volcanoes","mud volcanoes","realistic_worldgen:mud_volcanoes",Ground.SURFACE,checkedSites(m->m.mudVolcanoes().fields(),(m,f)->new double[]{f.x(),f.z()},
                PlanetSites::mudVolcanoSite,MudVolcanoes.RADIUS_MAX*MudVolcanoes.REACH+2,
                m->funnel(m.mudVolcanoes().census(),m.mudVolcanoes().fields().size(),new int[]{2,3},
                        "it has no squeezed, mud-filled basin: no mudstone-led sedimentary province lies in a compressional belt",
                        "its mud provinces drew no candidate field"))));
        register(new Kind("glacier","glaciers","realistic_worldgen:glacier",Ground.SURFACE,
                checkedSites(m->m.glaciers().tongues(),(m,t)->new double[]{t.headX(),t.headZ()},PlanetSites::glacierSite,
                        Glaciers.MAX_LENGTH*.5,
                m->funnel(m.glaciers().census(),m.glaciers().tongues().size(),new int[]{1,2,3},
                        "it has no cold, snow-fed mountain with a valley under it","its heads drew no valley long enough"))));
        register(new Kind("ice_shelf","ice shelves","realistic_worldgen:ice_shelf",Ground.SURFACE,
                checkedSites(m->IceShelves.of(m).shelves(),(m,s)->new double[]{s.x(),s.z()},PlanetSites::iceShelfSite,1.5*Math.sqrt(IceShelves.AREA_MAX)+IceShelves.DRIFT_MAX*.5,
                m->funnel(IceShelves.of(m).census(),IceShelves.of(m).shelves().size(),new int[]{2,1},
                        "no ice on its land reaches a sea that freezes",
                        "the ice reaching its frozen seas arrives nowhere in a stream big enough to push a shelf out"))));
        register(new Kind("glacier_snout","glacier snouts",null,Ground.SURFACE,
                sites(m->m.glaciers().tongues(),(m,t)->new double[]{t.headX(),t.headZ()},PlanetSites::snoutSite,
                        Glaciers.MAX_LENGTH*.5,
                m->m.glaciers().tongues().isEmpty()
                        ?funnel(m.glaciers().census(),m.glaciers().tongues().size(),new int[]{1,2,3},
                                "it has no cold, snow-fed mountain with a valley under it","its heads drew no valley long enough")
                        :"none of its heads laid out as a glacier with a snout on land")));
        register(new Kind("crystal_caves","crystal caves","realistic_worldgen:crystal_caves",Ground.CAVE,sites(m->m.crystalCaves().chambers(),(m,c)->new double[]{c.x,c.z},
                PlanetSites::crystalSite,0,
                m->funnel(m.crystalCaves().census(),m.crystalCaves().chambers().size(),new int[]{3,4,5},
                        "it has no gypsum-bearing land","none of its gypsum-bearing ground lies over geothermal heat","none of its heated gypsum districts vents"))));
        register(new Kind("mercury_caves","mercury caves","realistic_worldgen:mercury_caves",Ground.CAVE,sites(m->m.mercuryCaves().chambers(),(m,c)->new double[]{c.x,c.z},
                PlanetSites::mercurySite,0,
                m->"it has no cinnabar province with a fault gallery buried deep enough ("+m.mercuryCaves().census()+")")));
        register(new Kind("lava_tubes","lava tubes","realistic_worldgen:lava_tubes",Ground.CAVE,sites(m->m.lavaTubes().networks(),(m,n)->new double[]{n.x,n.z},
                PlanetSites::lavaSite,LAVA_REACH,
                m->funnel(m.lavaTubes().siting(),m.lavaTubes().networks().size(),new int[]{2,3,4},
                        "it has no volcanoes","none of its volcanoes is a hotspot shield or a rift's lava field","none of its shields or lava fields is young enough to be erupting"))));
        // VC-4. A volcano's magma chamber (no biome of its own unless the optional cave biome lands): the standing place is the top of its conduit, the
        // last air under the plug; the note names the volcano and its activity, the roof, the pool and the plug.
        register(new Kind("magma_chamber","magma chambers",null,Ground.CAVE,magmaSearch()));
        // VU-B2. The Volcanic Depths: the drained top of a live chamber. The standing place is a shelf of the hall, clear of the lava.
        register(new Kind("volcanic_depths","volcanic depths","realistic_worldgen:volcanic_depths",Ground.CAVE,depthsSearch()));
        register(new Kind("salt_caves","salt caves","realistic_worldgen:salt_caves",Ground.CAVE,sites(m->m.saltCaves().caves(),(m,c)->new double[]{c.x,c.z},PlanetSites::saltSite,0,
                m->funnel(m.saltCaves().census(),m.saltCaves().caves().size(),new int[]{2,5},"it has no salt flat or sabkha country","all its evaporite country lies over the selenite caves' heat"))));
        register(new Kind("obsidian_flows","obsidian flows","realistic_worldgen:obsidian_flow",Ground.SURFACE,checkedSites(m->m.obsidianFlows().flows(),
                (m,f)->new double[]{f.x,f.z},PlanetSites::obsidianSite,OBSIDIAN_REACH,
                m->funnel(m.obsidianFlows().siting(),m.obsidianFlows().flows().size(),new int[]{2,3,4},
                        "it has no volcanoes","none of its volcanoes is silicic","none of its silicic volcanoes has erupted lately"))));
        // Rank dry rim positions within the requested biome. Forested summits can have no volcano claim.
        register(new Kind("volcano","volcanoes","realistic_worldgen:volcano",Ground.SURFACE,checkedSites(
                m->m.volcanoes.edifices().stream().filter(e->e.kind()==Volcanoes.Kind.STRATO||e.kind()==Volcanoes.Kind.SHIELD).toList(),
                (m,e)->new double[]{e.x(),e.z()},(q,e)->volcanoSite(q,e,Volcanoes.Claim.VOLCANO,false),VOLCANO_REACH,
                m->"no ocean floor goes down under a plate fast enough to feed an arc, and no hotspot rises under one")));
        // VO-15. The new volcano types: a maar (a tuff ring round an explosion crater, a lake in it in wet country) and a lava dome (a
        // stiff blocky pile, obsidian-spined where rhyolite) standing on their own or in a monogenetic field; found from the model's own
        // list. (The dome plugging a stratovolcano's crater or pushed up in a caldera is part of that volcano and found with it.)
        register(new Kind("maar","maars",null,Ground.SURFACE,checkedSites(
                m->m.volcanoes.edifices().stream().filter(e->e.kind()==Volcanoes.Kind.MAAR).toList(),
                (m,e)->new double[]{e.x(),e.z()},(q,e)->volcanoSite(q,e,null,false),VOLCANO_REACH,
                m->"it has no monogenetic field (no rift lava plain and no continental arc to carry one) and no clear ground beside a volcano for a lone maar")));
        register(new Kind("lava_dome","lava domes",null,Ground.SURFACE,checkedSites(
                m->m.volcanoes.edifices().stream().filter(e->e.kind()==Volcanoes.Kind.DOME).toList(),
                (m,e)->new double[]{e.x(),e.z()},(q,e)->volcanoSite(q,e,null,false),VOLCANO_REACH,
                m->"it has no silicic arc volcano to carry a dome and no rift field to stand one in")));
        register(new Kind("caldera","calderas","realistic_worldgen:caldera",Ground.SURFACE,checkedSites(
                m->m.volcanoes.edifices().stream().filter(e->e.kind()==Volcanoes.Kind.CALDERA).toList(),
                (m,e)->new double[]{e.x(),e.z()},(q,e)->volcanoSite(q,e,Volcanoes.Claim.CALDERA,false),VOLCANO_REACH,
                PlanetSites::calderaAbsence)));
        // VO-18. A volcano whose crater holds an acid lake carries the crater_lake biome; found at the volcano itself.
        register(new Kind("crater_lake","crater lakes","realistic_worldgen:crater_lake",Ground.SURFACE,checkedSites(
                m->m.volcanoes.edifices().stream().filter(e->m.volcanoes.acidCrater(e.x(),e.z())).toList(),
                (m,e)->new double[]{e.x(),e.z()},(q,e)->volcanoSite(q,e,Volcanoes.Claim.VOLCANO,true),VOLCANO_REACH,
                m->"none of its volcanoes holds an acid lake in its crater")));
        // RIVER-GOLD (RG-11): where the river drops its gold, the best bar of each gold-draining river cell.
        register(new Kind("placer_gold","gold placers",null,Ground.SURFACE,sites(m->org.realisticworldgen.planet.GoldPlacerSites.of(m),
                (m,s)->new double[]{s.x()+.5,s.z()+.5},PlanetSites::placerGoldSite,1,
                m->"no river of its drains gold: no river cell reaches the gold strength .30 with a bar or pool of coarse richness .35")));
        register(new Kind("peat_bogs","peat bogs","realistic_worldgen:peat_bog",Ground.SURFACE,checkedSites(m->m.peatBogs().bogs(),
                (m,b)->new double[]{b.x(),b.z()},PlanetSites::peatBogSite,PeatBogs.BLANKET_MAX*PeatBogs.REACH,
                m->funnel(m.peatBogs().census(),m.peatBogs().bogs().size(),new int[]{1,2},
                        "no land of its is wet, cool, base-poor and undrained at once","its bog districts drew no candidate"))));
        register(new Kind("bioluminescent_bay","bioluminescent bays","realistic_worldgen:bioluminescent_bay",Ground.SURFACE,sites(m->m.bioBays().all(),
                (m,b)->new double[]{b.x,b.z},(m,b)->List.of(surface(m,new double[]{b.x,b.z},
                        String.format(Locale.ROOT,"%.0f m2 of bay water, mouth %.0f m wide",b.area,b.mouth))),0,
                m->"no warm, shallow, sheltered coast holds a narrow-mouthed bay that joins the sea")));
        register(new Kind("kelp_forest","kelp forests","realistic_worldgen:kelp_forest",Ground.SURFACE,cells(PlanetSites::kelpGate,PlanetSites::kelpProbe,
                m->"no cold, rocky, shallow coast has deep water welling up against it")));
        register(new Kind("paramo","paramos","realistic_worldgen:paramo",Ground.SURFACE,cells(PlanetSites::paramoGate,PlanetSites::paramoProbe,
                m->"no tropical cordillera stands wet, frost-free country high enough for the grassland over the forest")));
        register(new Kind("hyperarid_desert","hyperarid desert","realistic_worldgen:hyperarid_desert",Ground.SURFACE,
                cells(PlanetSites::hyperaridGate,PlanetSites::hyperaridProbe,
                m->funnel(m.hyperarid().census(),m.hyperarid().strongCells(),new int[]{1,2,3,4,5},
                        "it has no land above the sea off an evaporite pan","none of its coasts is chilled by the water beside it",
                        "no cold water rises against any of its coasts","none of its cold coasts stands in a rain shadow",
                        "nothing in those rain shadows is dry, stable and unfrozen enough to be hyperarid"))));
        register(new Kind("lomas","lomas","realistic_worldgen:lomas",Ground.SURFACE,
                cells(PlanetSites::lomasGate,PlanetSites::lomasProbe,
                m->funnel(m.lomas().census(),m.lomas().bandCells(),new int[]{1,2},
                        "it has no hyperarid coast for a fog oasis to stand on",
                        "no cold water rises off that coast, so no fog bank builds over it"))));
        register(new Kind("fynbos","fynbos","realistic_worldgen:fynbos",Ground.SURFACE,cells(PlanetSites::fynbosGate,PlanetSites::fynbosProbe,
                m->"no warm-temperate, summer-dry, maritime country stands on leached quartz sandstone here")));
        register(new Kind("tiankeng","tiankeng","realistic_worldgen:tiankeng",Ground.SURFACE,sites(m->m.tiankengs().all(),
                (m,p)->m.tiankengs().world(p),PlanetSites::tiankengSite,0,
                m->"no cave river runs a large chamber under a wet, level, carbonate plateau deep enough to collapse into a pit")));
        register(new Kind("tepui","tepuis","realistic_worldgen:tepui_summit",
                java.util.List.of("realistic_worldgen:tepui_wall","realistic_worldgen:tepui_talus"),Ground.SURFACE,sites(m->m.tepuis.tepuis(),
                (m,t)->new double[]{t.x(),t.z()},PlanetSites::tepuiSite,0,
                m->"no old, quiet, wet, warm shield worn back to a plain carries a quartz-sandstone cap over a mudstone bed with room for one")));
        register(new Kind("tower_karst","tower karst","realistic_worldgen:tower_karst",Ground.SURFACE,checkedSites(m->m.towerKarst.fields().stream().filter(f->!f.drowned()).toList(),
                (m,f)->new double[]{f.x(),f.z()},PlanetSites::towerKarstSite,TowerKarst.RADIUS_MAX*TowerKarst.REACH+2,
                m->"no thick, pure, unbroken carbonate has been worn down to its own water table in a wet tropical climate here")));
        // R382's other half needs its own kind: a locator that answers "tower_karst" with a dry plain when the player
        // asked for the drowned one has not answered, and PlanetSites.byBiome must name every biome the mod adds.
        register(new Kind("drowned_tower_karst","drowned tower karst","realistic_worldgen:drowned_tower_karst",Ground.SURFACE,
                checkedSites(m->m.towerKarst.fields().stream().filter(TowerKarst.Field::drowned).toList(),
                (m,f)->new double[]{f.x(),f.z()},PlanetSites::towerKarstSite,TowerKarst.RADIUS_MAX*TowerKarst.REACH+2,
                m->"no carbonate platform worn down to its water table in a wet tropical climate lies under the sea here")));
        register(new Kind("anchialine_cave","anchialine caves","realistic_worldgen:anchialine_cave",Ground.CAVE,sites(m->m.anchialineCaves().all(),
                (m,c)->m.anchialineCaves().world(c),PlanetSites::anchialineSite,0,
                m->"no cave river sumps at the sea's own level under soluble rock near enough to a coast for the sea to flood it")));
        register(new Kind("limnic_gas","limnic lakes","realistic_worldgen:limnic_gas",Ground.SURFACE,checkedSites(m->m.limnicLakes().lakes(),
                (m,l)->new double[]{l.x(),l.z()},PlanetSites::limnicSite,LimnicLakes.REACH,
                m->"no deep, enclosed lake stands over volcanic ground with a valley under it to hold the gas")));
        register(new Kind("subterranean_river","subterranean rivers","realistic_worldgen:subterranean_river",Ground.CAVE,checkedCells(PlanetSites::karstRiverGate,
                (q,c)->caveRiverProbe(q,c,false),RIVER_REACH,PlanetSites::tileGroup,m->"no surface river runs beside carbonate country, where a cave river resurges")));
        register(new Kind("luminescent_caves","luminescent caves","realistic_worldgen:luminescent_caves",Ground.CAVE,checkedCells(PlanetSites::karstRiverGate,
                (q,c)->caveRiverProbe(q,c,true),RIVER_REACH,PlanetSites::tileGroup,m->"no surface river runs beside carbonate country, where a cave river resurges")));
        for(var habitat:new RiverCaveHabitats.Type[]{RiverCaveHabitats.Type.DEEP_LAKE,RiverCaveHabitats.Type.GLOWWORM_LAKE,
                RiverCaveHabitats.Type.CASCADE_GORGE,RiverCaveHabitats.Type.SEDIMENT_DELTA}) {
            String id=switch(habitat) {
                case DEEP_LAKE->"deep_cave_lake";
                case SEDIMENT_DELTA->"subterranean_delta";
                default->habitat.name().toLowerCase(Locale.ROOT);
            };
            register(new Kind(id,id.replace('_',' '),"realistic_worldgen:"+id,Ground.CAVE,checkedCells(PlanetSites::karstRiverGate,
                    (q,c)->riverCavernProbe(q.model(),c,habitat,habitat==RiverCaveHabitats.Type.DEEP_LAKE?q:null),RIVER_REACH,PlanetSites::tileGroup,
                    m->"no accepted river chamber has this habitat and a supported two-block-high landing in the searched area")));
        }
        for(var sand:new Sands.Kind[]{Sands.Kind.BLACK,Sands.Kind.OLIVINE,Sands.Kind.CORAL,Sands.Kind.PINK,Sands.Kind.QUARTZ,Sands.Kind.PEBBLE}) {
            BEACHES.put(beachId(sand),sand);
            register(new Kind(beachId(sand),beachLabel(sand),null,Ground.SURFACE,checkedCells((m,c)->beachGate(m,c,sand),(q,c)->beachProbe(q,c,sand),
                    m->"no coastal cell matched the sampled supply criteria")));
        }
    }

    // ---- The two builders. ----
    /** Resolve overlaps while selecting a place within an instance, before ranking or limiting the hits. */
    static <T> Search checkedSites(Function<PlanetModel,List<T>> list,Position<T> at,CheckedProbe<T> probe,double slack,Function<PlanetModel,String> none) {
        return q->sites(list,at,(m,item)->probe.probe(q,item),slack,none).find(q);
    }
    /** Use the actual footprint bounds of irregular aprons and runoff channels. */
    private static <T> Search checkedFootprints(Function<PlanetModel,List<T>> list,Position<T> at,CheckedProbe<T> probe,
                                               java.util.function.ToDoubleFunction<T> extent,Function<PlanetModel,String> none) {
        return q->{
            if(q.expired()) return timedOut();
            var items=list.apply(q.model());
            if(items.isEmpty()) return noCandidates(q,none);
            double slack=0;
            for(var item:items) {
                if(q.expired()) return timedOut();
                slack=Math.max(slack,extent.applyAsDouble(item));
            }
            return rank(q,items,at,(m,item)->probe.probe(q,item),slack,0,null,none);
        };
    }
    static Search checkedCells(Gate gate,CheckedProbe<Integer> probe,Function<PlanetModel,String> none) {
        return checkedCells(gate,probe,-1,null,none);
    }
    static Search checkedCells(Gate gate,CheckedProbe<Integer> probe,double slack,CellGroup group,Function<PlanetModel,String> none) {
        return q->cells(gate,(m,item)->probe.probe(q,item),slack,group,none).find(q);
    }
    private static Result timedOut() {return new Result(List.of(),null,0,0,false);}

    private static Result noCandidates(Query q,Function<PlanetModel,String> none) {
        if(q.expired()) return timedOut();
        var reason=none.apply(q.model());
        return q.expired()?timedOut():new Result(List.of(),reason,0,0,true);
    }

    /** A kind whose class lists what it placed. {@code slack} is how far a probed place can lie from the entry's position. */
    static <T> Search sites(Function<PlanetModel,List<T>> list,Position<T> at,Probe<T> probe,double slack,Function<PlanetModel,String> none) {
        return q->{
            if(q.expired()) return timedOut();
            var items=list.apply(q.model());
            if(items.isEmpty()) return noCandidates(q,none);
            return rank(q,items,at,probe,slack,0,null,none);
        };
    }
    /** The optional animal generator looks up dams and holts by absolute chunk
     *  coordinates. Its candidate bins do not repeat with a wrapped terrain sampler. */
    private record HabitatSearch(Search active) implements Search {
        public Result find(Query q) {
            if(q.expired()) return timedOut();
            if(!AnimalHabitats.enabled()) return noCandidates(q,m->"animal habitat generation is not installed");
            return active.find(q);
        }
    }
    private static <T> Search habitatSites(Function<PlanetModel,List<T>> list,Position<T> at,Probe<T> probe,
                                            double slack,Function<PlanetModel,String> none) {
        return new HabitatSearch(q->{
            var items=list.apply(q.model());
            if(items.isEmpty()) return noCandidates(q,none);
            return rank(q,items,at,probe,slack,0,null,none,false);
        });
    }
    static double nearestRadius(Kind kind,PlanetModel model,double x,double z) {
        return searchRadius(model,x,z,!(kind.search() instanceof HabitatSearch));
    }
    private static double searchRadius(PlanetModel model,double x,double z,boolean repeat) {
        return wholePlanet(model)+(!repeat&&model.config.topology()==PlanetConfig.Topology.WRAPPED?Math.hypot(x,z):0);
    }
    /** A rule-decided kind over the gated coarse cells, probed a cell at a time. {@code slack} defaults to the cell's half
     *  diagonal; {@code group} names cells whose probe gives the same answer, so each group is probed once. */
    static Search cells(Gate gate,Probe<Integer> probe,Function<PlanetModel,String> none) {return cells(gate,probe,-1,null,none);}
    static Search cells(Gate gate,Probe<Integer> probe,double slack,CellGroup group,Function<PlanetModel,String> none) {
        return q->{
            var m=q.model();var cells=new ArrayList<Integer>();
            for(int i=0;i<m.grid.count;i++) {
                if((i&63)==0&&q.expired()) return timedOut();
                if(gate.test(m,i)) cells.add(i);
            }
            if(cells.isEmpty()) return noCandidates(q,none);
            double cw=m.config.cellWidth();
            double reach=slack>=0?slack:cw*Math.sqrt(.5);
            Function<Integer,Long> key=group==null?null:cell->group.key(m,cell);
            return rank(q,cells,PlanetSites::cellCentre,probe,reach,Math.max(256,2*cw),key,none);
        };
    }
    @FunctionalInterface interface CellGroup {long key(PlanetModel model,int cell);}
    /** Ranks every entry by distance, then probes nearest first until {@code limit} hits stand and no unprobed entry can be
     *  nearer than the last of them, the budget runs out, or the entries within reach are spent. */
    private static <T> Result rank(Query q,List<T> items,Position<T> at,Probe<T> probe,double slack,double separation,
                                   Function<T,Long> group,Function<PlanetModel,String> none) {
        return rank(q,items,at,probe,slack,separation,group,none,true);
    }
    private static <T> Result rank(Query q,List<T> items,Position<T> at,Probe<T> probe,double slack,double separation,
                                   Function<T,Long> group,Function<PlanetModel,String> none,boolean repeat) {
        var m=q.model();int n=items.size();
        double[] distance=new double[n];var order=new ArrayList<Integer>();
        for(int i=0;i<n;i++) {
            if((i&63)==0&&q.expired()) return timedOut();
            double[] p=at.at(m,items.get(i));
            distance[i]=repeat?q.distance(p[0],p[1]):Math.hypot(p[0]-q.x(),p[1]-q.z());
            if(distance[i]-slack<=q.radius()) order.add(i);
        }
        if(q.expired()) return timedOut();
        order.sort(Comparator.comparingDouble(i->distance[i]));
        // Apply spacing in landing-distance order. Defer each hit until all cells that
        // could beat it have been probed, or until the search stops with a partial result.
        var pending=new PriorityQueue<>(Comparator.comparingDouble(Hit::distance)
                .thenComparingInt(h->h.site().x()).thenComparingInt(h->h.site().z()));
        var hits=new ArrayList<Hit>();var probed=new HashSet<Long>();int examined=0;boolean complete=true;
        for(int i:order) {
            if(separation>0&&q.limit()>1) selectSpaced(pending,hits,q.limit(),separation,distance[i]-slack);
            if(hits.size()>=q.limit()&&distance[i]-slack>hits.get(q.limit()-1).distance()) break;
            if(System.nanoTime()>q.deadline()) {complete=false;break;}
            var item=items.get(i);
            if(group!=null&&!probed.add(group.apply(item))) continue;
            examined++;
            for(var site:probe.probe(m,item)) {
                double[] image=repeat?q.image(site.x()+.5,site.z()+.5):new double[]{site.x()+.5,site.z()+.5};
                double d=Math.hypot(image[0]-q.x(),image[1]-q.z());
                if(d>q.radius()) continue;
                var placed=new Site((int)Math.floor(image[0]),site.y(),(int)Math.floor(image[1]),site.note());
                if(separation>0&&q.limit()>1) {
                    pending.add(new Hit(placed,d));
                    continue;
                }
                hits.add(new Hit(placed,d));
                hits.sort(Comparator.comparingDouble(Hit::distance));
                if(hits.size()>q.limit()) hits.removeLast();
            }
        }
        selectSpaced(pending,hits,q.limit(),separation,Double.POSITIVE_INFINITY);
        if(q.expired()) complete=false; // A probe can itself run out of time, even on the last candidate.
        // Every entry on the planet was ranked and none within reach held a place: say why when the reach was the whole planet.
        String absence=null;
        if(hits.isEmpty()&&complete&&q.radius()>=searchRadius(m,q.x(),q.z(),repeat)) {
            if(order.isEmpty()) return noCandidates(q,none);
            absence=emptyAfterProbing(m,items.size());
        }
        return new Result(List.copyOf(hits),absence,order.size(),examined,complete);
    }
    private static void selectSpaced(Queue<Hit> pending,List<Hit> hits,int limit,double separation,double before) {
        while(hits.size()<limit&&!pending.isEmpty()&&pending.peek().distance()<before) {
            var next=pending.remove();
            var site=next.site();
            boolean crowded=false;
            for(var h:hits) if(Math.hypot(h.site().x()-site.x(),h.site().z()-site.z())<separation) {crowded=true;break;}
            if(!crowded) hits.add(next);
        }
    }
    private static String emptyAfterProbing(PlanetModel m,int candidates) {
        return "its rule held nowhere it was checked, in all "+candidates+" candidate place"+(candidates==1?"":"s")+
                " (a sampled check, which can miss a patch smaller than its spacing)";
    }
    /** A radius at least the planet's diagonal: a query this wide is a question about the whole planet. */
    public static double wholePlanet(PlanetModel m) {return m.config.side()*(m.config.topology()==PlanetConfig.Topology.CUBE?6:Math.sqrt(2));}

    // ---- Shared geometry. ----
    static double[] cellCentre(PlanetModel m,int cell) {return m.grid.block(m.grid.face(cell),m.grid.x(cell),m.grid.z(cell));}
    // A wonder records its cell, not a landing height. Both reports must clear the current
    // column, including the water over a drowned trough and the rounded ground on dry land.
    static Site wonderSite(PlanetModel m,Wonders.Wonder w) {
        double[] at=cellCentre(m,w.cell());
        int x=(int)Math.floor(at[0]),z=(int)Math.floor(at[1]);
        var s=m.column(x,z);
        int top=s.top(m.config.seaLevel());
        if(Double.isFinite(s.water())) top=Math.max(top,(int)Math.floor(s.water()));
        return new Site(x,top+1,z,w.kind().label);
    }
    /** Standing on the ground, or on the water where there is water. */
    static Site surface(PlanetModel m,double[] at,String note) {
        int x=(int)Math.floor(at[0]),z=(int)Math.floor(at[1]);var s=m.column(x,z);
        double top=Double.isFinite(s.water())&&s.water()>s.height()?s.water():s.height();
        return new Site(x,(int)Math.floor(top)+1,z,note);
    }
    /** The block lattice a probe reads in a cell: k by k points spread over its footprint, centre first. */
    static List<int[]> lattice(PlanetModel m,int cell) {
        double[] c=cellCentre(m,cell);double cw=m.config.cellWidth();
        int k=(int)Math.clamp(Math.round(cw/64),4,12);
        var out=new ArrayList<int[]>();out.add(new int[]{(int)Math.floor(c[0]),(int)Math.floor(c[1])});
        for(int j=0;j<k;j++) for(int i=0;i<k;i++)
            out.add(new int[]{(int)Math.floor(c[0]+((i+.5)/k-.5)*cw),(int)Math.floor(c[1]+((j+.5)/k-.5)*cw)});
        return out;
    }
    @FunctionalInterface interface Voxel {boolean at(int x,int y,int z);}
    /** A block of a cave's own air to stand in: air there and above, not air below, and inside the biome's claim. */
    static Site stand(List<double[]> points,int lo,int hi,Voxel air,Voxel claim,String note) {
        for(var p:points) {
            int x=(int)Math.floor(p[0]),z=(int)Math.floor(p[1]);
            for(int y=lo+1;y<hi;y++) if(air.at(x,y,z)&&air.at(x,y+1,z)&&!air.at(x,y-1,z)&&claim.at(x,y,z)) return new Site(x,y,z,note);
        }
        return null;
    }
    /** Numbers from the census clause before its first semicolon, where every site class states its funnel. */
    private static final Pattern NUMBER=Pattern.compile("\\d+");
    static int[] counts(String census) {
        int cut=census.indexOf(';');String head=cut<0?census:census.substring(0,cut);
        return NUMBER.matcher(head).results().mapToInt(r->Integer.parseInt(r.group())).toArray();
    }
    /** Why a site class placed none, from its own census: the first stage of its funnel that holds nothing, or the refusals
     *  when every stage held something and each site was refused. Falls back to the census itself if it does not read as
     *  expected, so a changed census format cannot put a wrong reason in front of a player. */
    static String funnel(String census,int placed,int[] stages,String... reasons) {
        int[] c=counts(census);
        if(c.length<=Arrays.stream(stages).max().orElse(0)||c[0]!=placed) return "its siting census reads: "+census;
        for(int k=0;k<stages.length;k++) if(c[stages[k]]==0) return reasons[k];
        var refused=refusals(census);
        if(refused.isEmpty()) return "every site it tried was refused";
        return "every site it tried was refused, most often as "+String.join(" or ",refused.stream().limit(2).map(r->r.text()+" ("+r.count()+")").toList());
    }
    record Refusal(int count,String text) {}
    private static final Pattern CLAUSE=Pattern.compile("(\\d+) ([a-z][a-z '-]*[a-z])");
    /** The census's refusal clauses after its first semicolon, "59 wet or low", largest first, zeros dropped. */
    static List<Refusal> refusals(String census) {
        int cut=census.indexOf(';');
        if(cut<0) return List.of();
        return CLAUSE.matcher(census.substring(cut+1)).results().map(r->new Refusal(Integer.parseInt(r.group(1)),r.group(2)))
                .filter(r->r.count()>0).sorted(Comparator.comparingInt(Refusal::count).reversed()).toList();
    }
    /** R440. Why a planet holds no caldera: no arc volcano at all, or none of the ones it holds collapsed -- on a small planet,
     *  which holds only its land's budget of arc volcanoes, that is the common case. */
    private static String calderaAbsence(PlanetModel m) {
        long arcs=m.volcanoes.edifices().stream().filter(e->e.kind()==Volcanoes.Kind.STRATO).count();
        if(arcs==0) return "no ocean floor goes down under a plate fast enough to feed an arc volcano to collapse";
        return "none of its "+arcs+" arc stratovolcano"+(arcs==1?"":"es")+" is the largest silicic edifice on its arc that collapsed"
                +(PlateSystem.areaShare(m.config)<1?" (a planet this small holds only its land's budget of arc volcanoes)":"");
    }

    // ---- River-head springs (RR-8a/8b/8c/9/10). ----
    /** The river heads fed by a spring, found lazily from the same {@link RiverHeadDecoration} sites the generator dresses and kept per
     *  model. It holds only data, never the model, so the weak key lets a closed world go. {@code next} is the plan index the walk has
     *  reached: a query that runs out of time leaves the rest for the next one. */
    static final class SpringIndex {
        final List<RiverHeadDecoration.Site> found=new ArrayList<>();
        /** SV-8e: the seep starts among {@code found} (a humid runoff head that carries a plan), by head id: look, anchor and size. */
        final Map<Integer,SeepStartInfo> seeps=new HashMap<>();
        int next;boolean done;
        /** Walks plans until all are read or {@code deadline} passes (at least one per call). True once every plan has been read. */
        synchronized boolean advance(PlanetModel m,long deadline) {
            if(done) return true;
            var deco=new RiverHeadDecoration(m);int n=deco.planCount();
            while(next<n) {
                int index=next++;
                deco.site(index).ifPresent(s->{
                    if(springHead(s)) {found.add(s);return;}
                    var e=deco.seep(index);   // a seep start is a humid runoff head the SV-8 looks built a plan for
                    if(e.plan()==null) return;
                    found.add(s);
                    seeps.put(s.head(),new SeepStartInfo(e.built(),e.anchorX(),e.anchorZ(),SeepStart.visibility(e.plan()).extent()));
                });
                if(next<n&&System.nanoTime()>deadline) return false;
            }
            return done=true;
        }
        synchronized List<RiverHeadDecoration.Site> snapshot() {return List.copyOf(found);}
        synchronized Map<Integer,SeepStartInfo> seepSnapshot() {return Map.copyOf(seeps);}
    }
    /** A seep start (SV-8): the look that was built (A mossy seep hollow, B bubbling spring pool, C rock-face spring), where its creek begins, and its extent. */
    record SeepStartInfo(String look,int x,int z,int extent) {}
    private static final Map<PlanetModel,SpringIndex> SPRING_INDEX=Collections.synchronizedMap(new WeakHashMap<>());
    /** A head whose water comes from the ground: a spring pool, a karst spring, a break-spring seep or notch, a seep meadow. */
    static boolean springHead(RiverHeadDecoration.Site s) {
        var look=s.look();
        return look==RiverFeatures.Kind.POOL||look==RiverFeatures.Kind.KARST_POOL||look==RiverFeatures.Kind.SEEP||look==RiverFeatures.Kind.SEEP_MEADOW;
    }
    static Result springSearch(Query q) {
        if(q.expired()) return timedOut();
        var m=q.model();
        var index=SPRING_INDEX.computeIfAbsent(m,k->new SpringIndex());
        boolean read=index.advance(m,q.deadline());
        if(q.expired()) return timedOut();
        var springs=index.snapshot();
        var seeps=index.seepSnapshot();
        if(springs.isEmpty()) return new Result(List.of(),read?"none of its river heads is fed by a spring":null,0,0,read);
        var r=rank(q,springs,(mm,s)->{var seep=seeps.get(s.head());return seep!=null?new double[]{seep.x(),seep.z()}:new double[]{s.cx(),s.cz()};},
                (mm,s)->springSite(mm,s,seeps.get(s.head())),0,0,null,mm->"none of its river heads is fed by a spring");
        return read?r:new Result(r.hits(),null,r.candidates(),r.examined(),false);
    }
    /** Where a spring head is described: its kind, and the standing place on the water (or ground) at its centre. */
    static String springNote(RiverHeadDecoration.Site s) {
        String climate=s.cold()?"cold":s.warm()?"warm":"temperate";
        String across=Math.round(2*s.radius())+" m across";
        return switch(s.look()) {
            case POOL -> s.fallback()?"spring notch (no room for a pool), "+climate+" country":"spring pool, "+across+", "+climate+" country";
            case KARST_POOL -> s.fallback()?"karst spring notch (no room for a pool)":"karst spring pool, "+across;
            case SEEP -> s.fallback()?"spring notch (no room for a pool)":"seep (break spring), "+climate+" country";
            default -> "seep meadow, "+across;
        };
    }
    /** SV-8e: the words for a seep start, led by its look: "rock-face spring" (C), "spring pool" (B) or "seep hollow" (A). */
    static String seepNote(SeepStartInfo seep,RiverHeadDecoration.Site s) {
        String climate=s.cold()?"cold":s.warm()?"warm":"temperate";
        String look=switch(seep.look()) {case "C" -> "rock-face spring";case "B" -> "spring pool";default -> "seep hollow";};
        return look+" (seep start), "+seep.extent()+" m across, "+climate+" country";
    }
    private static List<Site> springSite(PlanetModel m,RiverHeadDecoration.Site s,SeepStartInfo seep) {
        if(seep!=null) return List.of(surface(m,new double[]{seep.x(),seep.z()},seepNote(seep,s)));
        var on=surface(m,new double[]{s.cx(),s.cz()},springNote(s));
        boolean pool=(s.look()==RiverFeatures.Kind.POOL||s.look()==RiverFeatures.Kind.KARST_POOL)&&!s.fallback();
        return List.of(pool?new Site(on.x(),Math.max(on.y(),s.level()+1),on.z(),on.note()):on);
    }

    // RL-40. The exact landing block is known before the channel or flow tile is built.
    // Use its nearest image for distance, but always validate the canonical block.
    private record RapidTarget(RiverNetwork.Rapid rapid,int x,int z,double distance,double midpoint,int order) {}
    private static Result salmonRapids(Query q) {
        if(q.expired()) return timedOut();
        var m=q.model();
        if(m.config.topology()==PlanetConfig.Topology.CUBE)
            return noCandidates(q,ignored->"river currents are unavailable on cube worlds");
        var rapids=m.rivers.rapids();
        // For equal landing distances retain the original stable midpoint order.
        var nearest=new PriorityQueue<>(Comparator.comparingDouble(RapidTarget::distance)
                .thenComparingDouble(RapidTarget::midpoint).thenComparingInt(RapidTarget::order));
        int count=0,seen=0;
        if(!rapids.isEmpty()) {
            var runs=SalmonRuns.of(m);
            for(var r:rapids) {
                if((seen++&63)==0&&q.expired()) return timedOut();
                if(!runs.reaches(r.from())) continue;
                count++;
                var p=m.rivers.point(r.from(),(r.startParameter()+r.endParameter())*.5);
                var at=m.grid.block(m.grid.face(r.from()),p.x(),p.z());
                int x=(int)Math.floor(at[0]),z=(int)Math.floor(at[1]);
                double distance=q.distance(x+.5,z+.5);
                if(distance<=q.radius()) nearest.add(new RapidTarget(r,x,z,distance,q.distance(at[0],at[1]),count));
            }
        }
        if(count==0||(nearest.isEmpty()&&q.radius()>=wholePlanet(m)))
            return noCandidates(q,ignored->"no mapped rapid lies on a salmon run");
        int candidates=nearest.size();
        var hits=new ArrayList<Hit>();
        while(!nearest.isEmpty()&&hits.size()<q.limit()&&!q.expired()) {
            var next=nearest.remove();
            var site=salmonRapidSite(m,next.rapid(),next.x(),next.z());
            if(site==null) continue;
            var image=q.image(next.x()+.5,next.z()+.5);
            var placed=new Site((int)Math.floor(image[0]),site.y(),(int)Math.floor(image[1]),site.note());
            hits.add(new Hit(placed,next.distance()));
        }
        boolean complete=!q.expired();
        String absence=complete&&hits.isEmpty()&&q.radius()>=wholePlanet(m)?emptyAfterProbing(m,count):null;
        return new Result(List.copyOf(hits),absence,candidates,candidates-nearest.size(),complete);
    }

    private static Site salmonRapidSite(PlanetModel m,RiverNetwork.Rapid r,int x,int z) {
        long owner=m.channelOwner(x,z);
        if(owner==ChannelLayer.NO_OWNER||RiverFeatures.isRill(owner)||ChannelLayer.reachOf(owner)!=r.from()) return null;
        var flow=RiverCurrents.of(m).flow(x,z);
        if(!flow.present()||flow.rapid()<=0||flow.maxY()<=flow.minY()||flow.maxY()<=m.config.seaLevel()) return null;
        return new Site(x,flow.maxY()+1,z,r.kind().name().toLowerCase(Locale.ROOT)
                +" on a salmon run. Watch from the bank and follow the river upstream to shallow gravel");
    }

    // ---- River types (RT-4). ----
    /** The id prefix of the river-type kinds, which hang under {@code locate river_type}. */
    public static final String RIVER_TYPE="river_type_";
    private static double[] riverTypePoint(PlanetModel m,org.realisticworldgen.planet.RiverTypes.Site site) {
        var p=m.rivers.point(site.cell(),site.t());return m.grid.block(m.grid.face(site.cell()),p.x(),p.z());
    }
    private static List<Site> riverTypeSite(PlanetModel m,org.realisticworldgen.planet.RiverTypes.Site site) {
        double[] at=riverTypePoint(m,site);
        if(site.type()==RiverType.DELTA) {
            // Two mouths can share an outlet. The continuous station may round onto the other
            // reach, so use the same block owner as /planet river before advertising this delta.
            at=deltaLanding(at,(x,z)->{
                var w=RiverTypes.where(m,x,z);
                return w!=null&&w.cell()==site.cell()&&m.riverTypes().at(w.cell(),w.t())==RiverType.DELTA;
            });
            if(at==null) return List.of();
        }
        double width=2*m.rivers.width(site.cell(),site.t(),0);
        return List.of(surface(m,at,String.format(Locale.ROOT,"%s reach, %.0f m wide",
                site.type().name().toLowerCase(Locale.ROOT).replace('_',' '),width)));
    }

    @FunctionalInterface interface DeltaColumn {boolean owns(int x,int z);}
    static double[] deltaLanding(double[] at,DeltaColumn delta) {
        int x=(int)Math.floor(at[0]),z=(int)Math.floor(at[1]);
        if(delta.owns(x,z)) return at;
        double best=Double.POSITIVE_INFINITY;
        double[] result=null;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            double a=x+dx+.5-at[0],b=z+dz+.5-at[1],d=a*a+b*b;
            if(d<best&&delta.owns(x+dx,z+dz)) {
                best=d;
                result=new double[]{x+dx+.5,z+dz+.5};
            }
        }
        return result;
    }

    // ---- Waterfalls. ----
    // Rank the reported block centre. A continuous lip just outside the radius can round inside it.
    static double[] fall(PlanetModel m,RiverNetwork.Waterfall f) {
        double[] at=m.grid.block(m.grid.face(f.from()),f.x(),f.z());
        at[0]=Math.floor(at[0])+.5;
        at[1]=Math.floor(at[1])+.5;
        return at;
    }
    private static List<Site> fallSite(PlanetModel m,RiverNetwork.Waterfall f) {
        double[] at=fall(m,f);
        return List.of(new Site((int)Math.floor(at[0]),f.top()+1,(int)Math.floor(at[1]),
                f.drop()+" m "+f.kind().name().toLowerCase(Locale.ROOT)+" fall to Y "+f.bottom()));
    }

    /** R214: on the ice at the brink of a frozen fall, over its first lip. */
    private static List<Site> frozenFallSite(PlanetModel m,FrozenFalls.Frozen f) {
        var fall=f.fall();
        return List.of(new Site(f.x(),fall.top()+1,f.z(),String.format(Locale.ROOT,"%d m frozen fall to Y %d, hardness %.2f",fall.drop(),fall.bottom(),f.hardness())));
    }

    // ---- Salt flats: SubBiomes.saltFlat. The gate is the evaporite class of the cell and the same climate lines, a little wide. ----
    private static boolean saltGate(PlanetModel m,int c) {
        return m.sediment(c)==Sediment.EVAPORITE.ordinal()&&m.temperature(c)>SubBiomes.SALT_FROST-CLIMATE_SLACK
                &&m.moisture(c)<SubBiomes.ARID+CLIMATE_SLACK&&m.height(c)>m.config.seaLevel()-4;
    }
    private static List<Site> saltProbe(Query q,int cell) {
        var m=q.model();
        for(int[] p:lattice(m,cell)) {
            if(q.expired()) break;
            var s=m.column(p[0],p[1]);
            if(!SubBiomes.saltFlat(m,s,p[0],p[1])) continue;
            int floor=s.top(m.config.seaLevel());
            if(q.matches(p[0],floor+1,p[1]))
                return List.of(new Site(p[0],floor+1,p[1],"evaporite floor at Y "+floor));
        }
        return List.of();
    }

    // ---- Brine pools: BrinePools, per pool, on the sea over its deepest brine. ----
    /** On the sea's surface over the deepest confirmed brine column, with how far down the brine lies: the pool is thirty metres or
     *  more under the sea, and a place to stand in it would be a place to drown. */
    static List<Site> brineSite(Query q,BrinePools.Pool p) {
        var m=q.model();
        int bestX=(int)Math.floor(p.x),bestZ=(int)Math.floor(p.z),deepest=Integer.MAX_VALUE;
        for(int z=p.z0;z<p.z0+p.h;z++) for(int x=p.x0;x<p.x0+p.w;x++) {
            if(q.expired()) return List.of();
            if(!p.brine(x,z)||!p.brine(centre(x),centre(z))) continue;
            int ground=(int)Math.floor(m.column(x,z).height())-p.cut(x,z);
            // The safe waypoint is at sea level. The biome belongs to the brine beneath it.
            if(ground>=deepest||!m.brinePools().claims(centre(x),centre(p.surface),centre(z))
                    ||!q.matches(x,p.surface,z)) continue;
            deepest=ground;bestX=x;bestZ=z;
        }
        if(deepest==Integer.MAX_VALUE) return List.of();
        return List.of(surface(m,new double[]{bestX+.5,bestZ+.5},String.format(Locale.ROOT,"brine surface at Y %d, %d m down, %d m2%s",
                p.surface,p.waterOver(m.config.seaLevel()),p.area,p.saturated?", saturated":"")));
    }

    // ---- Soda and natron lakes: SodaLakes, per lake; natron lakes are its hot ones. ----
    private static boolean sodaGate(PlanetModel m,int c,boolean hot) {
        int lake=m.lakes.lake(c);
        var soda=SodaLakes.of(m);
        return soda.soda(lake)&&soda.hot(lake)==hot;
    }
    private static List<Site> sodaProbe(PlanetModel m,int cell,boolean hot) {
        var soda=SodaLakes.of(m);
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!soda.water(s,p[0],p[1])) continue;
            int lake=soda.lake(s,p[0],p[1]);
            if(soda.hot(lake)!=hot) continue;
            return List.of(new Site(p[0],(int)Math.floor(s.water())+1,p[1],String.format(Locale.ROOT,"lake %d, mean temperature %.2f",lake,soda.temperature(lake))));
        }
        return List.of();
    }
    private static String sodaAbsence(PlanetModel m,boolean hot) {
        var soda=SodaLakes.of(m);var lakes=m.lakes.lakes();int sea=m.config.seaLevel();
        if(soda.count()==0) {
            long raised=lakes.stream().filter(l->l.level()>sea+1).count();
            return raised==0?"it has no lake above the sea":"none of its "+raised+" lakes above the sea lies in an arid, unfrozen basin";
        }
        if(!hot) return "none of its "+soda.count()+" soda lake basins holds water where the rule was checked";
        double warmest=Double.NEGATIVE_INFINITY;
        for(int id=0;id<lakes.size();id++) if(soda.soda(id)) warmest=Math.max(warmest,soda.temperature(id));
        return String.format(Locale.ROOT,"none of its %d soda lakes is hot: the warmest averages %.2f, under the %.2f line",soda.count(),warmest,SodaLakes.HOT);
    }

    // ---- Sabkha: SubBiomes.sabkha. The gate is low ground in reach of the sea, in hot dry air, a little wide. ----
    private static boolean sabkhaGate(PlanetModel m,int c) {
        int sea=m.config.seaLevel();
        if(m.height(c)>sea+24) return false;
        double warm=m.temperature(c)+Math.max(0,m.height(c)-sea)*PlanetModel.LAPSE_PER_METRE;
        if(m.moisture(c)>=SubBiomes.ARID+.15||warm<=Sabkhas.HOT-.15) return false;
        int reach=(int)Math.clamp(Math.ceil(Math.min(Sabkhas.REACH,4*m.config.cellWidth())/m.config.cellWidth()),1,6);
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) if(m.height(m.grid.neighbor(c,dx,dz))<=sea) return true;
        return false;
    }
    private static List<Site> sabkhaProbe(Query q,int cell) {
        var m=q.model();
        int sea=m.config.seaLevel();
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!Sabkhas.band(s,sea)||!SubBiomes.sabkha(m,s,p[0],p[1])) continue;
            int y=s.top(sea)+1,x=centre(p[0]),z=centre(p[1]);
            if(Double.isFinite(s.water())) y=Math.max(y,(int)Math.floor(s.water())+1);
            if(!SubBiomes.sabkha(m,m.column(x,z),x,z)||!q.matches(p[0],y,p[1])) continue;
            return List.of(new Site(p[0],y,p[1],
                    Sabkhas.of(m).floor(s,p[0],p[1]).name().toLowerCase(Locale.ROOT)+" floor"));
        }
        return List.of();
    }

    /** The spring and terrace biome rules both sample the start of a four-block cell. */
    private static boolean thermalClaim(Query q,int x,int y,int z,boolean spring) {
        var m=q.model();
        int bx=x&~3,by=y&~3,bz=z&~3;
        var s=m.column(bx,bz);
        return by>=s.height()-8&&by<=s.height()+(spring?24:32)
                &&(spring?m.hotSprings().claims(bx,bz):m.travertineTerraces().claims(s,bx,bz))
                &&q.matches(x,y,z);
    }

    /** R231. Prefer the lowest dry part of the main pool lip, then the local apron. */
    private static List<Site> hotSpringSite(Query q,HotSprings.Group g) {
        var springs=q.model().hotSprings();
        var spout=springs.spout(g);
        long pools=g.pools().stream().filter(p->!p.bead()).count();
        String note=String.format(Locale.ROOT,"%d pools over %s heat in %s country, %d m of water",
                pools,g.source().name().toLowerCase(Locale.ROOT),g.cold()?"cold":"temperate",g.area());
        LocalSite dry=(x,z)->{
            if(springs.nearest(x,z)!=g) return null;
            var kind=springs.kind(g,x,z);
            if(kind==HotSprings.Kind.NONE||kind==HotSprings.Kind.WATER||kind==HotSprings.Kind.VENT) return null;
            if(spout.isPresent()&&spout.get().x()==x&&spout.get().z()==z) return null;
            int y=Math.max(springs.top(g,x,z),springs.ground(g,x,z))+1;
            return thermalClaim(q,x,y,z,true)?new Site(x,y,z,note):null;
        };
        Site best=null;
        for(long k:g.spring().rim()) {
            if(q.expired()) break;
            int x=(int)(k>>32),z=(int)k;
            if(q.distance(x+.5,z+.5)>q.radius()||best!=null&&springs.top(g,x,z)+1>=best.y()) continue;
            var site=dry.at(x,z);
            if(site!=null) best=site;
        }
        if(best!=null) return List.of(best);
        var apron=nearbySites(q,g.x(),g.z(),dry);
        return apron.isEmpty()?localEdge(q,g.x(),g.z(),dry):apron;
    }

    /** R206. The spring can be two blocks deep. Stand on its dry mineral tread. */
    private static List<Site> travertineSite(Query q,TravertineTerraces.Field f) {
        var m=q.model();var terraces=m.travertineTerraces();
        String note=String.format(Locale.ROOT,"spring over %s heat, %.0f m of terraces",f.source().name().toLowerCase(Locale.ROOT),f.drop());
        LocalSite dry=(x,z)->{
            if(terraces.nearest(x,z)!=f||!terraces.claims(f,m.column(x,z),x,z)||terraces.pool(f,x,z)) return null;
            int y=terraces.top(f,x,z)+1;
            return thermalClaim(q,x,y,z,false)?new Site(x,y,z,note):null;
        };
        var lip=nearbySites(q,f.springX(),f.springZ(),dry);
        if(!lip.isEmpty()) return lip;
        var local=localEdge(q,f.x(),f.z(),dry);
        if(!local.isEmpty()) return local;
        // A broader pool can span the spring neighbourhood. Follow its runoff
        // down to the next treads without scanning the whole apron.
        for(int i=8;i+1<f.path().length;i+=16) {
            if(q.expired()) break;
            var tread=nearbySites(q,(int)Math.floor(f.path()[i]),(int)Math.floor(f.path()[i+1]),dry);
            if(!tread.isEmpty()) return tread;
        }
        return List.of();
    }
    /** R220. A place to stand on a flow: a block of its own ridged top, tried along the main tongue from the middle outwards,
     *  and the vent's dome if the tongue itself never claims a column. */
    private static List<Site> obsidianSite(Query q,ObsidianFlows.Flow f) {
        var main=f.lobes().getFirst();
        if(q.expired()) return List.of();
        String note=String.format(Locale.ROOT,"%.0f m tongue, %.0f m of glass at the front, %d lobe%s",
                main.length,f.thickness,f.lobes().size(),f.lobes().size()==1?"":"s");
        LocalSite landing=(x,z)->{
            if(q.distance(x+.5,z+.5)>q.radius()) return null;
            var flows=q.model().obsidianFlows();
            var column=flows.column(x,z);
            if(column==null||column.flow!=f||column.part!=ObsidianFlows.Part.BODY) return null;
            int y=column.top+1;
            return flows.claims(centre(x),centre(y),centre(z))&&q.matches(x,y,z)?new Site(x,y,z,note):null;
        };
        for(double share:new double[]{.5,.35,.65,.2,.8,.05,0}) {
            if(q.expired()) return List.of();
            var p=share==0?new double[]{f.x,f.z}:main.point(main.length*share);
            var site=landing.at((int)Math.floor(p[0]),(int)Math.floor(p[1]));
            if(site!=null) return List.of(site);
        }
        return localEdge(q,f.x,f.z,landing);
    }
    /** R440. A volcano's standing place: the highest dry block on its crater's rim (or a caldera's), looking in; on a
     *  worn cone with no crater, its summit. None if the edifice never reaches the surface. The note says what it is. */
    private static List<Site> volcanoSite(Query q,Volcanoes.Edifice e,Volcanoes.Claim expected,boolean acid) {
        var m=q.model();
        int sea=m.config.seaLevel();
        double ring=e.crater()>0?e.crater()*1.08:e.radius()*.04;
        double[] centre=m.volcanoes.craterCentre(e);
        int bx=0,bz=0,by=Integer.MIN_VALUE;
        for(int a=0;a<48;a++) for(double share:new double[]{1,.8,1.2,.5}) {
            double angle=2*Math.PI*a/48;
            int x=(int)Math.floor(centre[0]+ring*share*Math.cos(angle)),z=(int)Math.floor(centre[1]+ring*share*Math.sin(angle));
            var s=m.column(x,z);
            if(Double.isFinite(s.water())||s.height()<=sea+1) continue;
            int top=s.top(sea);
            if(top<=by) continue;
            if(expected!=null&&(m.volcanoes.claim(centre(x),centre(z))!=expected
                    ||expected==Volcanoes.Claim.VOLCANO&&m.volcanoes.acidCrater(centre(x),centre(z))!=acid
                    ||!q.matches(x,top+1,z))) continue;
            by=top;bx=x;bz=z;
        }
        if(by==Integer.MIN_VALUE) return List.of();
        var lake=m.volcanoes.lake(e,m::craterFreeHeight);
        String what=switch(e.kind()) {
            case CALDERA->"caldera";
            case SHIELD->e.order()==0?"shield volcano over its hotspot":"shield volcano, "+e.order()+" down its chain";
            default->e.setting()==Volcanoes.Setting.ISLAND_ARC?"island arc stratovolcano":"stratovolcano";
        };
        String summit=switch(e.summit()) {
            case Volcanoes.DOME->", a lava dome in its crater";
            case Volcanoes.BREACHED->", its crater breached down one flank";
            case Volcanoes.LAKE_CONE->", a cone grown back in its lake";
            case Volcanoes.RESURGENT->", its floor pushed up into a dome";
            case Volcanoes.LAVA_LAKE->", lava standing in its pit";
            default->"";
        };
        String water=lake==null?"":String.format(Locale.ROOT,", a lake %.0f m deep in it",lake.level()-lake.floor());
        if(e.kind()==Volcanoes.Kind.MAAR) return List.of(new Site(bx,by+1,bz,String.format(Locale.ROOT,
                "maar, a crater %.0f m across and %.0f m deep in a tuff ring %.0f m high%s",2*e.crater(),e.craterDepth(),e.height(),water)));
        if(e.kind()==Volcanoes.Kind.DOME) return List.of(new Site(bx,by+1,bz,String.format(Locale.ROOT,
                "lava dome %.0f m high and %.0f m across, %s",e.height(),2*e.radius(),
                e.silica()>=Volcanoes.RHYOLITE?"rhyolite with obsidian spines":e.silica()>=Volcanoes.SILICIC?"dacite":"andesite")));
        return List.of(new Site(bx,by+1,bz,String.format(Locale.ROOT,"%s %.0f m high and %.1f km across%s%s",
                what,e.height(),2*e.radius()/1000,summit,water)));
    }
    @FunctionalInterface private interface LocalSite {Site at(int x,int z);}

    /** A bounded fallback for irregular edges missed by the field samples. Check the origin and
     *  four-block rings through the minimum command radius, in the feature's own wrapped copy. */
    private static List<Site> localEdge(Query q,double cx,double cz,LocalSite probe) {
        double[] image=q.image(cx,cz);
        int ox=(int)Math.floor(q.x()-(image[0]-cx)),oz=(int)Math.floor(q.z()-(image[1]-cz));
        return nearbySites(q,ox,oz,probe);
    }

    private static List<Site> nearbySites(Query q,int ox,int oz,LocalSite probe) {
        for(int r=0;r<=16;r+=4) for(int dx=-r;dx<=r;dx+=4) for(int dz=-r;dz<=r;dz+=4) {
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r||dx*dx+dz*dz>256) continue;
            if(q.expired()) return List.of();
            int x=ox+dx,z=oz+dz;
            if(q.distance(x+.5,z+.5)>q.radius()) continue;
            var site=probe.at(x,z);
            if(site!=null) return List.of(site);
        }
        return List.of();
    }

    /** R232. A place to stand on a bog: a column of its own lawn, tried from the middle outwards, and never a pool,
     *  because a player teleported into one stands in water. */
    private static List<Site> peatBogSite(Query q,PeatBogs.Bog b) {
        for(double share:new double[]{0,.25,.45,.62,.8}) for(int a=0;a<(share==0?1:16);a++) {
            if(q.expired()) return List.of();
            double angle=2*Math.PI*a/16+b.seed()%7;
            int x=(int)Math.floor(b.x()+b.radius()*share*Math.cos(angle)),z=(int)Math.floor(b.z()+b.radius()*share*Math.sin(angle));
            if(q.distance(x+.5,z+.5)>q.radius()) continue;
            var site=peatLanding(q,b,x,z);
            if(site!=null) return List.of(site);
        }
        if(q.distance(b.x(),b.z())>b.radius()*PeatBogs.REACH+17) return List.of();
        return localEdge(q,b.x(),b.z(),(x,z)->peatLanding(q,b,x,z));
    }
    private static Site peatLanding(Query q,PeatBogs.Bog b,int x,int z) {
        var bogs=q.model().peatBogs();
        var column=bogs.column(x,z);
        if(column==null||column.bog.id()!=b.id()||column.pool()) return null;
        if(!bogs.claims(centre(x),centre(column.top+1),centre(z))||!q.matches(x,column.top+1,z)) return null;
        return new Site(x,column.top+1,z,String.format(Locale.ROOT,"%s bog %.0f m across, %d blocks of peat here%s",
                b.raised()?"raised":"blanket",2*b.radius(),column.depth(),b.raised()?String.format(Locale.ROOT,", domed %.1f m",b.rise()):""));
    }
    /** R222. A basin centre can be a boiling pool, a vent or a gap in the sheet.
     *  Try the surrounding deposit before falling back to the caller's local edge. */
    private static List<Site> geyserSite(Query q,GeyserBasins.Field f) {
        var m=q.model();var basins=m.geyserBasins();
        String note=String.format(Locale.ROOT,"%s heat, %.0f m across, %d springs (%d cones, %d pools)",
                f.source().name().toLowerCase(Locale.ROOT),2*f.radius(),f.geysers().size(),f.cones(),f.pools());
        LocalSite landing=(x,z)->{
            if(basins.nearest(x,z)!=f||!basins.claims(f,x,z)) return null;
            // Skin depends on the block under it. Only use the continuous deposit.
            var cover=basins.cover(f,x,z);
            if(cover==GeyserBasins.Cover.SKIN||cover==GeyserBasins.Cover.POOL||cover==GeyserBasins.Cover.VENT) return null;
            var hot=basins.hot(f,x,z);
            if(hot==GeyserBasins.Hot.MAGMA||hot==GeyserBasins.Hot.MUD||hot==GeyserBasins.Hot.MUD_BUBBLING
                    ||hot.crust()&&basins.spike(f,x,z)) return null;
            // The basin biome samples the start of its quart, unlike the later centre-based claims.
            int y=basins.top(f,x,z)+1;
            var ground=m.column(x&~3,z&~3);
            if((y&~3)<ground.height()-8||(y&~3)>ground.height()+32||!basins.claims(ground,x&~3,z&~3)) return null;
            return q.matches(x,y,z)?new Site(x,y,z,note):null;
        };
        var middle=nearbySites(q,f.siteX(),f.siteZ(),landing);
        if(!middle.isEmpty()||q.expired()) return middle;
        if(q.distance(f.x(),f.z())>f.radius()*GeyserBasins.REACH+17) return List.of();
        return localEdge(q,f.x(),f.z(),landing);
    }
    private static List<Site> stoneForestSite(Query q,StoneForests.Field f) {
        var m=q.model();var forests=m.stoneForests();
        String note=String.format(Locale.ROOT,"%.0f m across, pinnacles to %.0f m",2*f.radius(),f.height());
        LocalSite landing=(x,z)->{
            if(q.distance(x+.5,z+.5)>q.radius()) return null;
            var column=forests.column(x,z);
            if(column==null||column.field!=f) return null;
            // Slots are cut down to their floor. Pavement and low pinnacles can
            // already stand a block higher on the density-rounded ground.
            int surface=m.column(x,z).top(m.config.seaLevel());
            int y=1+(column.slot?Math.min(surface,column.floor):Math.max(surface,column.top));
            return forests.claims(centre(x),centre(y),centre(z))&&q.matches(x,y,z)?new Site(x,y,z,note):null;
        };
        var site=landing.at((int)Math.floor(f.x()),(int)Math.floor(f.z()));
        if(site!=null) return List.of(site);
        if(q.distance(f.x(),f.z())>f.radius()*StoneForests.REACH+17) return List.of();
        return localEdge(q,f.x(),f.z(),landing);
    }

    // ---- Yardangs: R271, one site per field, on the crest of a ridge so a player arrives looking along the wind. ----
    private static List<Site> yardangSite(PlanetModel m,Yardangs.Field f) {
        var y=m.yardangs();
        double best=-1;int bx=(int)f.x(),bz=(int)f.z();
        // The tallest ridge within a couple of hundred blocks of the field's strongest cell: the one worth arriving at.
        for(double r=0;r<=200;r+=14) for(int a=0;a<12;a++) {
            int px=(int)Math.floor(f.x()+r*Math.cos(a*Math.PI/6)),pz=(int)Math.floor(f.z()+r*Math.sin(a*Math.PI/6));
            var s=m.column(px,pz);
            if(!y.claims(px,(int)Math.floor(s.height()),pz)) continue;
            double lift=y.lift(px,pz);
            if(lift>best) {best=lift;bx=px;bz=pz;}
        }
        if(best<0) return List.of();
        return List.of(surface(m,new double[]{bx+.5,bz+.5},String.format(Locale.ROOT,"%.2f km2 of ridges %.0f m high, the wind out of %s",
                f.area(),best,compass(f.heading()+Math.PI))));
    }
    // ---- Gypsum dunes: R272, one site per plume, on a dune, with the pan it came from named. ----
    private static List<Site> gypsumSite(PlanetModel m,GypsumDunes.Field f) {
        var g=m.gypsumDunes();
        double best=-1;int bx=(int)f.headX(),bz=(int)f.headZ();
        double cos=Math.cos(f.bearing()),sin=Math.sin(f.bearing());
        for(double t=.08;t<=.8;t+=.06) for(int k=-3;k<=3;k++) {
            double along=t*f.length(),across=k/3.0*f.width()*.35;
            int px=(int)Math.floor(f.headX()+along*cos-across*sin),pz=(int)Math.floor(f.headZ()+along*sin+across*cos);
            var s=m.column(px,pz);
            if(!g.claims(px,(int)Math.floor(s.height()),pz)) continue;
            double sand=g.sand(px,pz);
            if(sand>best) {best=sand;bx=px;bz=pz;}
        }
        if(best<0) return List.of();
        return List.of(surface(m,new double[]{bx+.5,bz+.5},String.format(Locale.ROOT,"%.0f m of gypsum sand, %.0f m %s of the %.2f km2 pan that feeds it",
                best,Math.hypot(bx-f.playaX(),bz-f.playaZ()),compass(f.bearing()),f.playaArea())));
    }
    /** A bearing in radians as a point of the compass, for a note a player reads: the model's x runs east and its z south. */
    static String compass(double radians) {
        String[] points={"east","south-east","south","south-west","west","north-west","north","north-east"};
        int k=(int)Math.floorMod(Math.round(radians/(Math.PI/4)),8);
        return points[k];
    }

    // ---- The dune fields: one site per cell of dune country, stood on the nearest crest. ----
    private static boolean duneGate(PlanetModel m,int cell) {return m.dunes().cellField(cell)>=DUNE_SITE;}
    private static List<Site> duneSite(PlanetModel m,int cell) {
        var dunes=m.dunes();double[] centre=cellCentre(m,cell);
        double best=-1;int bx=(int)Math.floor(centre[0]),bz=(int)Math.floor(centre[1]);
        for(int r=0;r<=DUNE_REACH;r+=8) for(int a=0;a<Math.max(1,r/8*6);a++) {
            double angle=a*2*Math.PI/Math.max(1,r/8*6);
            int px=(int)Math.floor(centre[0]+r*Math.cos(angle)),pz=(int)Math.floor(centre[1]+r*Math.sin(angle));
            double sand=m.column(px,pz).sand();
            if(sand>best) {best=sand;bx=px;bz=pz;}
        }
        if(best<DesertDunes.BIOME_SAND) return List.of();
        // Up the dune to its crest, so the player arrives on the top and not on a flank.
        for(int step=0;step<40;step++) {
            int nx=bx,nz=bz;double top=m.column(bx,bz).sand();
            for(int[] d:new int[][]{{2,0},{-2,0},{0,2},{0,-2},{2,2},{-2,-2},{2,-2},{-2,2}}) {
                double v=m.column(bx+d[0],bz+d[1]).sand();
                if(v>top) {top=v;nx=bx+d[0];nz=bz+d[1];}
            }
            if(nx==bx&&nz==bz) break;
            bx=nx;bz=nz;
        }
        double heading=Winds.heading(m,bx,bz);
        return List.of(surface(m,new double[]{bx+.5,bz+.5},String.format(Locale.ROOT,
                "a %.0f m dune, the wind toward the %s",m.column(bx,bz).sand(),compass(heading))));
    }

    // ---- Oases: R386, one site per oasis, on the green at the water's edge. ----
    private static List<Site> oasisSite(PlanetModel m,Oases.Oasis o) {
        var oases=m.oases();int level=oases.level(o);
        // Out from the middle of the pond, round the compass, to the first dry column with the green standing on it.
        for(int a=0;a<16;a++) {
            double angle=o.heading()+a*2*Math.PI/16;
            for(double r=o.radius()*.8;r<=o.radius()*2+24;r+=1) {
                int bx=(int)Math.floor(o.wx()+r*Math.cos(angle)),bz=(int)Math.floor(o.wz()+r*Math.sin(angle));
                if(oases.pond(bx,bz)!=Integer.MIN_VALUE) continue;
                if(oases.rim(bx,bz)!=Integer.MIN_VALUE||oases.green(bx,bz)<.3) continue;
                var s=m.column(bx,bz);
                if(Double.isFinite(s.water())&&s.water()>s.height()) continue;
                return List.of(new Site(bx,(int)Math.floor(s.height()+.5)+1,bz,String.format(Locale.ROOT,
                        "water at Y%d, a pond about %.0f m across in %s, the water table %.2f",level,2*o.radius(),
                        o.ground()==Oases.Ground.DUNES?"a dune field":"a stony desert",o.water())));
            }
        }
        return List.of(surface(m,new double[]{o.wx(),o.wz()},String.format(Locale.ROOT,"water at Y%d",level)));
    }

    // ---- Slot canyons: R383, one site per head cell, standing on the floor of the widest chamber the cut opens into,
    // which is where the light comes down and the only place in a corridor a block wide worth arriving at. ----
    private static boolean slotGate(PlanetModel m,int c) {return m.slotCanyons().isHead(c);}
    private static List<Site> slotSite(PlanetModel m,int cell) {
        var canyons=m.slotCanyons();
        var canyon=canyons.canyonFromHead(cell);
        if(canyon==null) return List.of();
        int best=-1;double widest=-1;
        for(int i=1;i<canyon.points-1;i++) {
            double open=canyon.chamber(canyon.ps[i]);
            if(open>widest) {widest=open;best=i;}
        }
        if(best<0) return List.of();
        // Out across the cut from the centreline until a column is open at knee height: the corridor's axis moves
        // sideways as it goes down, so the line itself can be rock where a player would stand.
        for(int k=0;k<=8;k++) for(int sign=-1;sign<=1;sign+=2) {
            int a=Math.max(0,best-1),b=Math.min(canyon.points-1,best+1);
            double tx=canyon.px[b]-canyon.px[a],tz=canyon.pz[b]-canyon.pz[a];
            double tl=Math.max(1e-6,Math.hypot(tx,tz));
            double d=k*sign*.9;
            double[] w=canyons.world(canyon.face,canyon.px[best]-tz/tl*d,canyon.pz[best]+tx/tl*d);
            int bx=(int)Math.floor(w[0]),bz=(int)Math.floor(w[1]);
            var column=canyons.column(bx,bz);
            if(column==null||!column.air(column.floorY+1)||!column.air(column.floorY+2)) {if(k==0) break;continue;}
            return List.of(new Site(bx,column.floorY+1,bz,String.format(Locale.ROOT,
                    "%.0f m of corridor, %d blocks deep here, sinuosity %.2f",
                    canyon.length,column.rimY-column.floorY,canyon.sinuosity())));
        }
        return List.of();
    }

    // ---- Salar: R384, one site per pan, standing on the crust nearest its middle. ----
    private static List<Site> salarSite(Query q,Salars.Field f) {
        var m=q.model();
        var pans=m.salars();
        int cx=centre((int)Math.floor(f.x())),cz=centre((int)Math.floor(f.z()));
        // Visit each quart once in square rings. On MEDIUM 847 a narrow strip of crust survives
        // beside a soda lake between the old eight-block spokes. Skip off-pan cells before sampling terrain.
        for(int r=0;r<=SALAR_RADIUS;r+=4) for(int dx=-r;dx<=r;dx+=4) {
            int stride=Math.abs(dx)==r?4:2*r; // Entire west/east edge, otherwise just north and south.
            for(int dz=-r;dz<=r;dz+=stride) {
                if(q.expired()) return List.of();
                if(dx*dx+dz*dz>SALAR_RADIUS*SALAR_RADIUS) continue;
                int bx=cx+dx,bz=cz+dz;
                if(q.distance(bx+.5,bz+.5)>q.radius()) continue;
                var p=m.grid.facePoint(bx,bz);
                if((float)pans.datum(p.face(),p.u(),p.v())!=(float)f.datum()||pans.cover(bx,bz,f.datum())==null) continue;
                var s=m.column(bx,bz);
                int top=s.top(m.config.seaLevel());
                if(Double.isFinite(s.water())||!pans.claims(bx,top,bz)) continue;
                // A raised seam and a seasonal sheet both add one block on top of the crust.
                int y=top+(pans.cover(bx,bz,s.height())==Salars.Cover.RIDGE||pans.wet(bx,bz)?2:1);
                if(!pans.claims(bx,centre(y),bz)||!q.matches(bx,y,bz)) continue;
                return List.of(new Site(bx,y,bz,String.format(Locale.ROOT,
                        "%.2f km2 of crust at one level, %.0f m over the sea, rimmed %.0f m above its floor, %s",
                        f.area(),f.datum()-m.config.seaLevel(),f.rim(),pans.wet(bx,bz)?"under its film of water":"dry and cracked")));
            }
        }
        return List.of();
    }

    // ---- Rainbow mountains: RainbowMountains, a rule over its provinces. The gate is a province cell; the probe the claim. ----
    private static boolean rainbowGate(PlanetModel m,int c) {return m.rainbowMountains().cellPotential(c)>=RainbowMountains.CLAIM;}
    private static List<Site> rainbowProbe(PlanetModel m,int cell) {
        var rainbow=m.rainbowMountains();
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);int y=(int)Math.floor(s.height());
            if(rainbow.claims(p[0],y,p[1]))
                return List.of(new Site(p[0],y+1,p[1],String.format(Locale.ROOT,"banded red beds %d m over the sea",y-m.config.seaLevel())));
        }
        return List.of();
    }
    /** R268. A tiankeng's standing place: its floor, beside the cave river that crosses it, where a player who has fallen in
     *  or walked down the bench arrives. The note says how big the pit is and which way out it has. */
    /** R269. A limnic lake is found by its GAS, not by its water: the standing place is the dead ground at the edge
     *  of its deepest pool, where a player can see the whole hollow and is not standing in it. */
    private static List<Site> limnicSite(Query q,LimnicLakes.Lake lake) {
        var m=q.model();
        var gas=m.limnicLakes();
        var deep=lake.pools().stream().max(Comparator.comparingDouble(LimnicLakes.Pool::thickness)).orElse(null);
        if(deep==null) return List.of();
        int bx=0,bz=0,by=Integer.MIN_VALUE;
        // Out from the pool's deepest column until the ground stands clear of the gas: the rim a player stands on.
        search:
        for(double r=2;r<=64;r+=2) for(int a=0;a<32;a++) {
            if(q.expired()) return List.of();
            int px=(int)Math.floor(deep.x()+r*Math.cos(a*Math.PI/16)),pz=(int)Math.floor(deep.z()+r*Math.sin(a*Math.PI/16));
            if(gas.pool(px,pz)!=null||gas.deadness(px,pz)<=0) continue;
            var s=m.column(px,pz);
            if(Double.isFinite(s.water())) continue;
            int y=s.top(m.config.seaLevel())+1;
            // Stand clear of the gas, within a biome cell that straddles its edge.
            if(!gas.claims(centre(px),y&~3,centre(pz))||!q.matches(px,y,pz)) continue;
            bx=px;bz=pz;by=y;break search;
        }
        if(by==Integer.MIN_VALUE) return List.of();
        String note=String.format(Locale.ROOT,"a %.0f m deep lake at %d,%d; %d pool%s of heavy gas down the valley, "
                        +"the deepest %.1f m, reaching %.0f m from the rim",
                lake.depth(),lake.x(),lake.z(),lake.pools().size(),lake.pools().size()==1?"":"s",
                lake.deepestGas(),lake.reach());
        return List.of(new Site(bx,by,bz,note));
    }
    private static List<Site> tiankengSite(PlanetModel m,Tiankengs.Pit p) {
        var keng=m.tiankengs();
        double[] centre=keng.world(p);
        int cx=(int)Math.floor(centre[0]),cz=(int)Math.floor(centre[1]);
        int bx=cx,bz=cz,y=p.base+1;
        // The first column of floor with two blocks of air over it, spiralling out from the centre.
        search:
        for(double reach=0;reach<=p.radius*.8;reach+=4) for(int a=0;a<12;a++) {
            int px=(int)Math.floor(centre[0]+reach*Math.cos(a*Math.PI/6)),pz=(int)Math.floor(centre[1]+reach*Math.sin(a*Math.PI/6));
            var c=keng.column(px,pz);
            if(c==null||!c.air(c.floorY+1)||!c.air(c.floorY+2)) continue;
            if(c.riverDist<c.riverHalf+1) continue;// not standing in the stream
            bx=px;bz=pz;y=c.floorY+1;break search;
            }
        String note=String.format(Locale.ROOT,"%.0f m across and %.0f m deep, a cave river over its floor, out by %s",
                2*p.radius,p.depth,p.wayOut?"the debris bench or the passage":"the passage the river leaves by");
        return List.of(new Site(bx,y,bz,note));
    }
    /** R381. A tepui's standing place: ON THE SUMMIT, which is the half of it a player cannot otherwise get to and the
     *  half the requirement is about -- a block of open cap out of the clefts and clear of the pools. The note says how
     *  high the wall is, how much summit there is, how many pools stand on it and how many falls leave it. */
    private static List<Site> tepuiSite(PlanetModel m,Tepuis.Tepui t) {
        var tepuis=m.tepuis;
        int bx=(int)Math.round(t.x()),bz=(int)Math.round(t.z());
        int y=(int)Math.floor(t.base()+t.rise())+1;
        var summit=tepuis.summitOf(t);
        // The first open block of cap, spiralling out from the centre: a centre that falls in a canyon or a pool is not
        // somewhere to arrive.
        search:
        for(double reach=0;reach<=t.radius()*.85;reach+=5) for(int a=0;a<12;a++) {
            int px=(int)Math.floor(t.x()+reach*Math.cos(a*Math.PI/6)),pz=(int)Math.floor(t.z()+reach*Math.sin(a*Math.PI/6));
            var column=tepuis.column(px,pz);
            if(column==null||column.band!=Tepuis.Band.SUMMIT||column.pool!=Integer.MIN_VALUE) continue;
            bx=px;bz=pz;y=column.ground+1;break search;
        }
        String note=String.format(Locale.ROOT,"a wall %.0f m high, %.1f ha of summit, %d pools on it and %d falls off the rim",
                t.rise(),summit.capArea/1e4,summit.pools,tepuis.curtains(t).size());
        return List.of(new Site(bx,y,bz,note));
    }
    /** R382. A tower karst field's standing place: out on the PLAIN at the foot of the biggest tower near its centre,
     *  looking up at it, because the plain and what stands out of it is the whole of what R382 describes and the summit of
     *  one peak shows none of it. The note says how wide the basin is, how many towers stand on it, how high the tallest
     *  is, and whether it is drowned. */
    private static List<Site> towerKarstSite(Query q,TowerKarst.Field f) {
        var m=q.model();
        var karst=m.towerKarst;
        int span=(int)Math.ceil(f.reach()/f.cell())+1;
        TowerKarst.Tower best=null;int towers=0;
        for(int cz=-span;cz<=span;cz++) for(int cx=-span;cx<=span;cx++) {
            var t=karst.tower(f,cx,cz);
            if(t==null||karst.develop(f,t.x(),t.z())<.9) continue;
            towers++;
            if(best==null||t.rise()>best.rise()) best=t;
        }
        double tx=best==null?f.x():best.x(),tz=best==null?f.z():best.z();
        double rise=best==null?0:best.rise(),girth=best==null?20:best.girth();
        int bx=0,bz=0,y=Integer.MIN_VALUE;
        // The first block of open plain out from that tower's foot: somewhere to stand and look up, not inside the rock.
        search:
        for(double reach=girth+8;reach<=girth+70;reach+=3) for(int a=0;a<16;a++) {
            int px=(int)Math.floor(tx+reach*Math.cos(a*Math.PI/8)),pz=(int)Math.floor(tz+reach*Math.sin(a*Math.PI/8));
            var place=karst.place(f,px+.5,pz+.5);
            if(place.band()!=TowerKarst.Band.PLAIN) continue;
            var column=karst.column(px,pz);
            if(column==null||column.hasCave()&&column.caveTop>=column.ground-2) continue;
            var quart=karst.place(centre(px),centre(pz));
            if(quart.band()==TowerKarst.Band.NONE||quart.field()!=f||q.distance(px+.5,pz+.5)>q.radius()) continue;
            if(q.expired()) return List.of();
            // The channel pass can regrade the plain. Use the final bed and fluid, including the
            // standing water TowerKarstBlocks adds after the fill on undrowned plains.
            var sample=m.column(px,pz);
            int bed=sample.top(m.config.seaLevel());
            if(column.hasCave()&&column.caveTop>=bed-2) continue;
            int top=bed+1;
            if(Double.isFinite(sample.water())) top=Math.max(top,(int)Math.floor(sample.water())+1);
            if(column.above(column.water,bed)==TowerKarst.Lay.WATER) top=Math.max(top,column.water+1);
            if(!q.matches(px,top,pz)) continue;
            bx=px;bz=pz;y=top;break search;
        }
        if(y==Integer.MIN_VALUE) return List.of();
        String note=String.format(Locale.ROOT,"a %s plain %.0f blocks across with %d towers on it, the tallest %.0f m",
                f.drowned()?"drowned":"flat alluvial",2*f.radius(),towers,rise);
        return List.of(new Site(bx,y,bz,note));
    }
    /** R275. An anchialine cave's standing place: the dome of air over its water, where a swimmer surfaces and breathes,
     *  which is the one place inside the system a player can stand. The note says how long the system is, how deep its
     *  halocline lies there, and how it is got into. */
    private static List<Site> anchialineSite(PlanetModel m,AnchialineCaves.Cave c) {
        var caves=m.anchialineCaves();
        int bx=0,bz=0,y=c.sea+1;boolean found=false;double halocline=0;
        // The widest dome of air, looked for out from each chamber first and then along the conduit: the chambers are where
        // the roof stands highest, and a chamber with air over its water is the room a diver takes his mask off in.
        search:
        for(int pass=0;pass<2&&!found;pass++) {
            for(int i=0;i<c.nx.length;i+=pass==0?3:1) {
                double[] w=caves.world(c.face,c.nx[i],c.nz[i]);
                for(double reach=0;reach<=(pass==0?10:22);reach+=2) for(int a=0;a<8;a++) {
                    int px=(int)Math.floor(w[0]+reach*Math.cos(a*Math.PI/4)),pz=(int)Math.floor(w[1]+reach*Math.sin(a*Math.PI/4));
                    var column=caves.column(px,pz);
                    if(column==null||!column.air(c.sea+1)||!column.air(c.sea+2)) continue;
                    bx=px;bz=pz;y=c.sea+1;halocline=c.sea-column.haloclineY;found=true;break search;
                }
            }
        }
        if(!found) {
            double[] w=caves.world(c);
            bx=(int)Math.floor(w[0]);bz=(int)Math.floor(w[1]);
            halocline=c.sea-c.interfaceAt(c.nx[0],c.nz[0]);
        }
        String note=String.format(Locale.ROOT,"%.0f m of flooded passage, halocline %.0f m down, %d chamber%s, in by %s",
                c.length,halocline,c.rooms.size(),c.rooms.size()==1?"":"s",
                c.reachesSea&&c.cenote!=null?"the sea or the cenote over it":c.reachesSea?"swimming in from the sea":"the cenote over it");
        return List.of(new Site(bx,y,bz,note));
    }
    /** R223. On a polygon's own centre, beside the border the frost sorted round it: the ground the pattern is read from,
     *  rather than the field's drawn centre, which may be a trough or a stone ridge. */
    private static List<Site> patternedGroundSite(PlanetModel m,PatternedGround.Field f) {
        var pg=m.patternedGround();
        double x=f.x(),z=f.z();String note=String.format(Locale.ROOT,"%.0f m across",2*f.radius());
        var layout=pg.layout(f);
        if(!layout.pingos.isEmpty()) note+=String.format(Locale.ROOT,", %d pingos, the tallest %d m",layout.pingos.size(),
                layout.pingos.stream().mapToInt(PatternedGround.Pingo::height).max().orElse(0));
        search:
        for(double reach=0;reach<=f.radius()*.7;reach+=11) for(int a=0;a<12;a++) {
            int px=(int)Math.floor(f.x()+reach*Math.cos(a*Math.PI/6)),pz=(int)Math.floor(f.z()+reach*Math.sin(a*Math.PI/6));
            var g=pg.ground(px,pz);
            if(g==null||g.cell()!=PatternedGround.Cell.CENTRE||g.strength()<.5) continue;
            boolean bordered=false;
            for(int b=0;b<8&&!bordered;b++) {
                var n=pg.ground(px+(int)Math.round(g.size()*.6*Math.cos(b*Math.PI/4)),pz+(int)Math.round(g.size()*.6*Math.sin(b*Math.PI/4)));
                bordered=n!=null&&n.cell()!=PatternedGround.Cell.CENTRE;
            }
            if(!bordered) continue;
            x=px+.5;z=pz+.5;
            note=String.format(Locale.ROOT,"%s, on a %.0f m %s",note,g.size(),g.form().name().toLowerCase(Locale.ROOT).replace("polygon","polygon's fine centre"));
            break search;
        }
        return List.of(surface(m,new double[]{x,z},note));
    }
    private static Result blockFieldSearch(Query q) {
        if(q.expired()) return timedOut();
        var model=q.model();
        var fields=BlockFields.of(model);
        // A warped patch can spill into the query cell from a neighbour above the coarse bar.
        int origin=model.grid.cellAt(q.x(),q.z());
        boolean local=fields.reaches(q.x(),q.z());
        return checkedCells((m,c)->fields.cellPotential(c)>BlockFields.BAR||c==origin&&local,
                (query,c)->blockFieldProbe(query,c,fields,c==origin&&local),
                m->"it has no high, bare, hard-rock plateau under thin snow above its treeline: "+fields.census()).find(q);
    }
    /** SURFACE-1. On the rubble of the cell's lattice column of greatest weight, with how high over the sea it stands. */
    private static List<Site> blockFieldProbe(Query q,int cell,BlockFields fields,boolean local) {
        var m=q.model();
        double best=0;
        Site found=null;
        for(int[] p:lattice(m,cell)) {
            if(q.expired()) break;
            int x=p[0],z=p[1];
            if(q.distance(x+.5,z+.5)>q.radius()) continue;
            var s=m.column(x,z);
            double w=fields.weight(s,x,z);
            if(w<=best) continue;
            var candidate=rubble(q,fields,x,z,s,w);
            if(candidate!=null) {best=w;found=candidate;}
        }
        if(found!=null) return List.of(found);
        if(!local) return List.of();
        double[] c=cellCentre(m,cell);
        return localEdge(q,c[0],c[1],(x,z)->{
            var s=m.column(x,z);
            return rubble(q,fields,x,z,s,fields.weight(s,x,z));
        });
    }
    private static Site rubble(Query q,BlockFields fields,int x,int z,PlanetModel.Sample s,double weight) {
        int sea=q.model().config.seaLevel(),y=s.top(sea)+1;
        if(weight<=0||!fields.claims(centre(x),centre(y),centre(z))||!q.matches(x,y,z)) return null;
        return new Site(x,y,z,String.format(Locale.ROOT,"block field weight %.2f, %d m over the sea",weight,(int)Math.round(s.height()-sea)));
    }
    /** SB-GS2. A coarse cell is gale steppe country when the law's cell potential is over its bar. */
    private static boolean galeGate(PlanetModel m,int cell) {return GaleSteppe.of(m).cellPotential(cell)>GaleSteppe.BAR;}
    /** SB-GS2. On the open grass of the cell's lattice column of greatest weight, never on a blowout's floor or lunette. */
    private static List<Site> galeProbe(PlanetModel m,int cell) {
        var gale=GaleSteppe.of(m);int sea=m.config.seaLevel();
        double best=0;int bx=0,bz=0;boolean found=false;
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            double w=gale.weight(s,p[0],p[1]);
            if(w<=best) continue;
            boolean clear=true;
            for(var b:gale.blowoutsNear(p[0],p[1])) if(b.radius(p[0],p[1])<1.8) clear=false;
            if(clear) {best=w;bx=p[0];bz=p[1];found=true;}
        }
        if(!found) return List.of();
        var s=m.column(bx,bz);
        return List.of(new Site(bx,s.top(sea)+1,bz,String.format(Locale.ROOT,"gale steppe weight %.2f, %d m over the sea, the grass leaning %d degrees",best,(int)Math.round(s.height()-sea),
                (int)Math.round(Math.toDegrees(GaleSteppe.headingOf(gale.headingIndex(bx,bz)))))));
    }
    /** SURFACE-1. A coarse cell is stony desert country when the rule's cell potential is over its bar. */
    private static boolean stonyGate(PlanetModel m,int cell) {return StonyDesert.of(m).cellPotential(cell)>StonyDesert.BAR;}
    /** SURFACE-1. On the pavement of the cell's lattice column of greatest weight. */
    private static List<Site> stonyProbe(PlanetModel m,int cell) {
        var desert=StonyDesert.of(m);int sea=m.config.seaLevel();
        double best=0;int bx=0,bz=0;boolean found=false;
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            double w=desert.weight(s,p[0],p[1]);
            if(w>best) {best=w;bx=p[0];bz=p[1];found=true;}
        }
        if(!found) return List.of();
        var s=m.column(bx,bz);
        return List.of(new Site(bx,s.top(sea)+1,bz,String.format(Locale.ROOT,"stony desert weight %.2f, %d m over the sea",best,(int)Math.round(s.height()-sea))));
    }
    private static double glacialReach(PlanetModel m,GlacialLakes.Lake l) {
        return Math.max(48,Math.sqrt(l.cells())*m.config.cellWidth()*.9);
    }
    // Biome zoom alone cannot see the glacier built over the drainage surface.
    record LakeClaim(Claim zoom,GlacierColumn ice) implements Claim {
        public boolean at(int x,int y,int z) {return zoom==null||zoom.at(x,y,z);}
        public boolean atBlock(int x,int y,int z) {return (zoom==null||zoom.atBlock(x,y,z))&&clear(x,y,z);}
        boolean clear(int x,int y,int z) {
            var a=ice.at(x,z);
            return a==null||(a.part()!=Glaciers.Part.ICE&&a.part()!=Glaciers.Part.MORAINE)||a.surface()<y;
        }
    }
    private static final int[][] LAKE_AXES={{1,0},{-1,0},{0,1},{0,-1}};
    // An open water column can be the bottom of a vertical ice shaft. Only offer dry banks
    // with a walk-out. No flood fill, chunk access or water fallback, even at small radii.
    private static boolean bankExit(PlanetModel m,LakeClaim ice,int x,int y,int z) {
        for(var d:LAKE_AXES) {
            int bx=x+d[0],bz=z+d[1];
            var s=m.column(bx,bz);
            int by=s.top(m.config.seaLevel())+1;
            if(Math.abs(by-y)<=1&&!(s.water()>s.height())&&(ice==null||ice.clear(bx,by,bz))) return true;
        }
        return false;
    }
    private static List<Site> glacialLakeSite(Query q,GlacialLakes.Lake l) {
        var m=q.model();
        double reach=glacialReach(m,l);
        if(q.distance(l.x(),l.z())>q.radius()+2*reach+3) return List.of();
        var lakes=GlacialLakes.of(m);
        String note=String.format(Locale.ROOT,"fed by tongue %d, %.0f%% of its water the glacier's, %d cells",l.tongue(),100*l.share(),l.cells());
        int cx=(int)Math.floor(l.x()),cz=(int)Math.floor(l.z());
        LakeClaim ice=q.claim() instanceof LakeClaim c?c:null;
        boolean named=ice==null?q.claim()!=null:ice.zoom()!=null;
        // Preserve the first walk. If it fails, try at most two exposed starts on
        // the existing lattice, with a hard limit on extra samples and walk length.
        int walks=0,remaining=256;
        for(double r=0;r<=reach;r+=8) for(int a=0;a<(r==0?1:16);a++) {
            if(q.expired()||(walks>0&&remaining--==0)) return List.of();
            int x=(int)Math.floor(cx+r*Math.cos(a*Math.PI/8)),z=(int)Math.floor(cz+r*Math.sin(a*Math.PI/8));
            var s=m.column(x,z);
            if(!lakes.water(s,x,z)||lakes.lake(s,x,z)!=l.id()) continue;
            if(walks>0&&ice!=null&&!ice.clear(x,(int)Math.floor(s.water()),z)) continue;
            double distance=walks==0?reach:Math.min(reach,256);
            for(int[] d:LAKE_AXES) for(int k=1;k<=distance;k+=2) {
                if(q.expired()) return List.of();
                int bx=x+d[0]*k,bz=z+d[1]*k;
                var t=m.column(bx,bz);
                if(lakes.water(t,bx,bz)) {
                    if(lakes.lake(t,bx,bz)!=l.id()) break;
                    continue;
                }
                int by=t.top(m.config.seaLevel())+1;
                if(lakes.bankLake(t,bx,bz)==l.id()&&q.matches(bx,by,bz)&&bankExit(m,ice,bx,by,bz))
                    return List.of(new Site(bx,by,bz,note+(named?", on its silt bank":", on its bank")));
                break;
            }
            if(++walks==3) return List.of();
        }
        return List.of();
    }
    /** R394. On the turf at the lip of the field's biggest alas, over the headwall: the one place a player sees the ice
     *  face, the thaw lake and the drunken forest leaning into it at once. The field's centre where it has no alas. */
    private static List<Site> thermokarstSite(PlanetModel m,Thermokarst.Field f) {
        var karst=m.thermokarst();
        var layout=karst.layout(f);
        double lean=layout.trees.stream().mapToDouble(Thermokarst.Tree::tilt).average().orElse(0);
        String note=String.format(Locale.ROOT,"%.0f m across, %d trees leaning a mean %.0f degrees, %d of them dead, %d thaw basins",
                2*f.radius(),layout.trees.size(),Math.toDegrees(lean),layout.trees.stream().filter(Thermokarst.Tree::dead).count(),
                layout.alases.size());
        var biggest=layout.alases.stream().max(java.util.Comparator.comparingDouble(Thermokarst.Alas::radius));
        if(biggest.isPresent()) {
            var a=biggest.get();
            for(double reach=a.radius()*1.02;reach<a.radius()*1.5;reach+=2) {
                int px=(int)Math.floor(a.x()+reach*Math.cos(a.headwall())),pz=(int)Math.floor(a.z()+reach*Math.sin(a.headwall()));
                var g=karst.ground(px,pz);
                if(g==null||g.cover()==Thermokarst.Cover.WATER) continue;
                return List.of(new Site(px,g.top()+1,pz,note+String.format(Locale.ROOT,
                        ", over the headwall of one %.0f m across%s",2*a.radius(),a.ponded()?" with a thaw lake in it":"")));
            }
        }
        int x=(int)Math.floor(f.x()),z=(int)Math.floor(f.z());
        var g=karst.ground(x,z);
        return List.of(g==null?surface(m,new double[]{f.x(),f.z()},note):new Site(x,g.top()+1,z,note));
    }
    /** R391. On the dry shore of the field's widest pond, beside its reeds: the pond, the ring and the pocked plain
     *  beyond. The field's centre where no hollow in it holds water. */
    /** Every ore body centred in a cell, each as the place to stand over it (the ground at its centre) and what it is. */
    private static List<Site> depositSites(PlanetModel m,Deposits.Ore ore,int cell) {
        var out=new ArrayList<Site>();
        for(var d:Deposits.of(m).inCell(ore,cell)) {
            int across=(int)Math.round(2*(d.type==Deposits.Type.KIMBERLITE_PIPE?d.a:Math.max(d.a,d.b)));
            String note=String.format(Locale.ROOT,"%s, %d m across, Y %d to %d%s",d.type.label,across,d.minY,d.maxY,
                    d.promoted?" (the guaranteed one: this planet has no host rock for the ore, so it was put in the nearest rock to it)":d.anchor?" (the guaranteed one)":"");
            out.add(surface(m,new double[]{d.x,d.z},note));
        }
        return out;
    }
    /** Stood on the top of the dam, over the keystone, looking up the pond. */
    private static List<Site> beaverDamSite(PlanetModel m,org.realisticworldgen.planet.BeaverColonies.Candidate c) {
        var colony=org.realisticworldgen.planet.BeaverColonies.of(m).colony(c).orElse(null);
        if(colony==null) return List.of();
        return List.of(new Site(colony.keyX,colony.crest+1,colony.keyZ,colony.note()));
    }
    /** Stood over the gilded bed, on the water where there is water. */
    private static List<Site> placerGoldSite(PlanetModel m,org.realisticworldgen.planet.GoldRivers.Site s) {
        var at=surface(m,new double[]{s.x()+.5,s.z()+.5},String.format(Locale.ROOT,"gold placer: R_coarse %.2f, K %.2f, cell gold %.2f",
                s.reading().rCoarse(),s.reading().k(),s.p()));
        return List.of(at);
    }
    /** Stood on the bank over the holt, at the top of the slide. */
    private static List<Site> otterHoltSite(PlanetModel m,org.realisticworldgen.planet.OtterHolts.Candidate c) {
        var holt=org.realisticworldgen.planet.OtterHolts.of(m).holt(c).orElse(null);
        if(holt==null) return List.of();
        return List.of(new Site(holt.x(),holt.bankTop()+1,holt.z(),holt.note()));
    }
    /** LB-4. Dry land. */
    private static boolean boulderGate(PlanetModel m,int cell) {return m.height(cell)>m.config.seaLevel()+1;}
    /** LB-4. The widest body of the sites centred in the cell, stood on its top, if it is 9 or more wide (a site list only, never a generated chunk). */
    private static List<Site> boulderProbe(PlanetModel m,int cell) {
        LandBoulderRefusals.install();
        double[] c=cellCentre(m,cell);double cw=m.config.cellWidth();
        int x0=(int)Math.floor(c[0]-cw/2),z0=(int)Math.floor(c[1]-cw/2),x1=(int)Math.floor(c[0]+cw/2)-1,z1=(int)Math.floor(c[1]+cw/2)-1;
        var law=LandBoulders.of(m);var rock=LandBoulderRock.of(m);
        LandBoulders.Body best=null;LandBoulders.Site bestSite=null;
        for(var s:law.near(x0,z0,x1,z1))
            for(var b:s.bodies()) {
                if(b.width()<9||b.x()<x0||b.x()>x1||b.z()<z0||b.z()>z1) continue;
                if(best==null||b.width()>best.width()) {best=b;bestSite=s;}
            }
        if(best==null) return List.of();
        int top=m.column(best.x(),best.z()).top(m.config.seaLevel());
        var r=rock.rock(bestSite);
        // Width does not give the standing height of a flattened or tilted boulder.
        // Read the same seeded centre column that LandBoulderBlocks seats on this foot.
        var voxels=BoulderBody.Voxels.of(LandBoulderRock.formOf(best));
        int rise=voxels.lowest(0,0)>LandBoulderBlocks.DRAPE+1?0:Math.max(0,voxels.highest(0,0));
        return List.of(new Site(best.x(),top+1+rise,best.z(),
                String.format(Locale.ROOT,"a %s boulder %d wide of %s%s",best.kind().name().toLowerCase(Locale.ROOT),best.width(),
                        r.smoothBasalt()?"smooth basalt":r.unit().name().toLowerCase(Locale.ROOT),bestSite.bodies().size()>1?", one of a group of "+bestSite.bodies().size():"")));
    }
    private static List<Site> prairiePotholeSite(Query q,PrairiePotholes.Field f) {
        var pot=q.model().prairiePotholes();
        var layout=pot.layout(f);
        if(q.expired()) return List.of();
        long ponded=layout.ponds.stream().filter(PrairiePotholes.Pond::ponded).count();
        String note=String.format(Locale.ROOT,"%.0f m across, %d hollows, %d of them holding water",2*f.radius(),layout.ponds.size(),ponded);
        LocalSite dry=(x,z)->{
            var g=pot.ground(x,z);
            if(g==null||g.field()!=f||g.inPond()||g.water()>g.top()||g.erratic()>0||g.plant()==PrairiePotholes.Plant.REED) return null;
            int y=g.top()+1;
            return pot.claims(centre(x),centre(y),centre(z))&&q.matches(x,y,z)?new Site(x,y,z,note):null;
        };
        var widest=layout.ponds.stream().filter(PrairiePotholes.Pond::ponded).max(Comparator.comparingDouble(PrairiePotholes.Pond::radius));
        if(widest.isPresent()) {
            var p=widest.get();
            for(double reach=p.radius();reach<p.radius()*1.6+6;reach+=1.5) for(int a=0;a<12;a++) {
                if(q.expired()) return List.of();
                int x=(int)Math.floor(p.x()+reach*Math.cos(a*Math.PI/6)),z=(int)Math.floor(p.z()+reach*Math.sin(a*Math.PI/6));
                if(q.distance(x+.5,z+.5)>q.radius()) continue;
                var site=dry.at(x,z);
                if(site!=null) return List.of(new Site(x,site.y(),z,note+String.format(Locale.ROOT,", on the shore of one %.0f m across",2*p.radius())));
            }
        }
        var middle=nearbySites(q,(int)Math.floor(f.x()),(int)Math.floor(f.z()),dry);
        return middle.isEmpty()?localEdge(q,f.x(),f.z(),dry):middle;
    }
    /** R223. On clear ground beside a field's tallest pingo, looking up at it; nothing where its field grew none. */
    private static List<Site> pingoSite(PlanetModel m,PatternedGround.Field f) {
        var layout=m.patternedGround().layout(f);
        var tallest=layout.pingos.stream().max(java.util.Comparator.comparingInt(PatternedGround.Pingo::height));
        if(tallest.isEmpty()) return List.of();
        var p=tallest.get();
        String note=String.format(Locale.ROOT,"an ice-cored mound %d m tall and %.0f m across%s",p.height(),2*p.radius(),
                p.cratered()?", its summit fallen into a crater":", its summit still whole");
        double x=p.x(),z=p.z();
        search:
        for(double reach=p.radius()*1.05;reach<p.radius()*1.5;reach+=4) for(int a=0;a<12;a++) {
            int px=(int)Math.floor(p.x()+reach*Math.cos(a*Math.PI/6)),pz=(int)Math.floor(p.z()+reach*Math.sin(a*Math.PI/6));
            var s=m.column(px,pz);
            if(Double.isFinite(s.water())||PatternedGround.rise(p,px+.5,pz+.5)>=.5) continue;
            x=px+.5;z=pz+.5;break search;
        }
        return List.of(surface(m,new double[]{x,z},note));
    }
    /** R224. On the ground beside the field's tallest cone, looking up at it: its foot, not its summit. The centre where a
     *  field holds no cone worth walking to. */
    private static List<Site> mudVolcanoSite(Query q,MudVolcanoes.Field f) {
        var m=q.model();
        var mud=m.mudVolcanoes();
        var layout=mud.layout(f);
        var tallest=layout.volcanoes.stream().max(Comparator.comparingDouble(MudVolcanoes.Volcano::height)).orElse(null);
        String note=String.format(Locale.ROOT,"%.0f m across, %d vents",2*f.radius(),layout.volcanoes.size());
        // Prefer the lip of the tallest vent. Its apron can run beyond the field or into a channel.
        for(boolean beside:new boolean[]{true,false}) {
            if(beside&&(tallest==null||tallest.height()<2)) continue;
            double cx=beside?tallest.x():f.x(),cz=beside?tallest.z():f.z();
            for(double r=beside?tallest.r0()+2:0;r<=(beside?tallest.r0()+10:f.radius());r+=beside?2:6) {
                int count=r==0?1:beside?12:Math.min(48,(int)r);
                for(int i=0;i<count;i++) {
                    if(q.expired()) return List.of();
                    double angle=2*Math.PI*i/count;
                    int x=(int)Math.floor(cx+r*Math.cos(angle)),z=(int)Math.floor(cz+r*Math.sin(angle));
                    if(mud.field(x,z)!=f) continue;
                    var s=m.column(x,z);
                    int y=s.top(m.config.seaLevel())+1;
                    if(!mud.claims(x,y,z)||MudVolcanoes.surface(layout.at(x,z),x,z,s.height())!=null) continue;
                    if(!mud.claims(centre(x),centre(y),centre(z))||!q.matches(x,y,z)) continue;
                    if(beside) note+=String.format(Locale.ROOT,", beside a %s %.0f m tall",
                            tallest.kind().name().toLowerCase(Locale.ROOT),tallest.height());
                    return List.of(new Site(x,y,z,note));
                }
            }
        }
        return List.of();
    }

    /** R270. On the ice itself, in the most crevassed reach a player can stand in: the place a glacier reads as one,
     *  with the slots across the flow in front of them. Nothing where the head laid out as no glacier. */
    private static List<Site> glacierSite(Query q,Glaciers.Tongue t) {
        var ice=q.model().glaciers();
        var l=ice.layout(t);
        if(!l.valid) return List.of();
        int node=Math.max(1,l.nodes()/3);
        for(int i=0;i<l.nodes();i++) if(l.crevasse[i]>l.crevasse[node]) node=i;
        return glacierLanding(l.px[node],l.pz[node],Glaciers.Layout.heading(l.px,l.pz,node),l.summary,
                q.deadline(),ice::at,ice::claims,q::matches);
    }
    @FunctionalInterface interface GlacierColumn {Glaciers.At at(int x,int z);}
    /** Keep the transverse search order. The node itself is a last candidate, subject to the same checks. */
    static List<Site> glacierLanding(double cx,double cz,double[] d,String note,long deadline,
                                     GlacierColumn column,Voxel claims,Voxel matches) {
        final int rows=11,width=8;
        for(int i=0;i<=rows*width;i++) {
            if(System.nanoTime()>deadline) break;
            boolean centreline=i==rows*width;
            double back=centreline?0:6*(i/width),side=centreline?0:(i%width-3.5)*4;
            int x=(int)Math.floor(cx-d[0]*back+d[1]*side),z=(int)Math.floor(cz-d[1]*back-d[0]*side);
            var at=column.at(x,z);
            if(at==null||at.part()!=Glaciers.Part.ICE||at.crevasse()>0||at.thickness()<6) continue;
            int y=(int)Math.floor(at.surface())+1;
            // The biome samples the quart centre. A different feature can still win this quart.
            if(claims.at(centre(x),centre(y),centre(z))&&matches.at(x,y,z)) return List.of(new Site(x,y,z,note));
        }
        return List.of();
    }
    /** R395. On the plain a little in from the calving front, so the cliff edge and the sea are in front of the player:
     *  the node nearest thirty blocks in from the front on the side furthest from the outlets, on firm snow -- not a crack
     *  or a lake. Nothing where the shelf laid out as none. */
    private static List<Site> iceShelfSite(Query q,IceShelves.Shelf s) {
        if(q.claim()==NO_SHELF) return List.of();
        var shelves=IceShelves.of(q.model());
        var l=shelves.layout(s);
        if(!l.valid) return List.of();
        double best=Double.MAX_VALUE;
        Site landing=null;
        Voxel claims=shelves::claims,matches=q::matches;
        for(int j=0;j<l.h&&!q.expired();j++) for(int i=0;i<l.w;i++) {
            if(l.nodeKind(i,j)!=2) continue;
            float f=l.nodeFront(i,j);
            if(!(f>22&&f<44)) continue;
            int x=l.ox+i*l.step,z=l.oz+j*l.step;
            double rank=Math.abs(f-30)-.02*Math.hypot(x-s.x(),z-s.z());
            if(rank>=best) continue;
            // The pit pattern is applied at the actual block in the displayed repeat.
            double[] image=q.image(x+.5,z+.5);
            if(Math.hypot(image[0]-q.x(),image[1]-q.z())>q.radius()) continue;
            int bx=(int)Math.floor(image[0]),bz=(int)Math.floor(image[1]);
            var a=shelves.at(bx,bz);
            var site=shelfLanding(a,bx,bz,l.summary,claims,matches);
            if(site==null||GlacierSurface.shelfDrift(shelves,a,bx,bz,q.model().config.seaLevel())) continue;
            best=rank;landing=site;
        }
        return landing==null?List.of():List.of(landing);
    }
    static Site shelfLanding(IceShelves.At a,int x,int z,String note,Voxel claims,Voxel matches) {
        if(a==null||a.part()!=IceShelves.Part.SHELF||a.crack()||a.water()!=Integer.MIN_VALUE) return null;
        if(GlacierSurface.pitRadiusSquared(a.shelf().seed(),x,z)<1) return null;
        int y=a.top()+1;
        if(!claims.at(centre(x),centre(y),centre(z))||!matches.at(x,y,z)) return null;
        return new Site(x,y,z,note);
    }
    /** R270. At the mouth of the ice cave at a snout, on the bank of the meltwater coming out of it, looking into it. */
    private static List<Site> snoutSite(PlanetModel m,Glaciers.Tongue t) {
        var l=m.glaciers().layout(t);
        if(!l.valid||l.cave==null) return List.of();
        var c=l.cave;
        String note=String.format(Locale.ROOT,"an ice cave %.0f m into the snout, its meltwater to %s; %s",
                c.length(),l.joined,l.summary);
        double x=c.x()-c.dirX()*4,z=c.z()-c.dirZ()*4;
        for(double out=3;out<=40;out+=2) {
            double qx=c.x()-c.dirX()*out,qz=c.z()-c.dirZ()*out;
            var at=m.glaciers().at((int)Math.floor(qx),(int)Math.floor(qz));
            if(at!=null&&at.part()==Glaciers.Part.ICE) continue;
            if(Double.isFinite(m.column((int)Math.floor(qx),(int)Math.floor(qz)).water())) continue;
            x=qx;z=qz;break;
        }
        return List.of(surface(m,new double[]{x,z},note));
    }

    // ---- Caves: a block of the chamber's, trap's or tube's own air, inside the biome's claim. ----
    static List<Site> crystalSite(PlanetModel m,CrystalCaves.Chamber c) {
        var caves=m.crystalCaves();var registry=CaveRegistry.of(m);
        var later=new ArrayList<CaveRegistry.System>();boolean after=false;
        for(var system:registry.systems()) {
            if(system.type()==CaveRegistry.Type.CRYSTAL_CAVE) {after=true;continue;}
            if(after&&system.measurable()) later.add(system);
        }
        var byChunk=new HashMap<Long,List<CaveRegistry.System>>();
        var route=new ArrayList<>(c.route());int midpoint=route.size()/2;
        var ordered=new ArrayList<Integer>();for(int i=0;i<route.size();i++) ordered.add(i);
        ordered.sort(Comparator.comparingInt(i->Math.abs(i-midpoint)));
        for(int i:ordered) {
            var q=route.get(i);int x=q.x(),y=q.y(),z=q.z();
            if(y>m.column(x,z).height()-CrystalCaves.ROOF_MIN||!caves.claims(x,y,z)
                    ||caves.code(x,y,z)!=CrystalCaves.Block.AIR||caves.code(x,y+1,z)!=CrystalCaves.Block.AIR) continue;
            var support=caves.code(x,y-1,z);
            if(support!=CrystalCaves.Block.SHELL&&support!=CrystalCaves.Block.ROCK&&!support.crystal()) continue;
            int minX=Math.floorDiv(x,16)*16,minZ=Math.floorDiv(z,16)*16;
            var near=byChunk.computeIfAbsent(CaveRegistry.chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)),
                    key->later.stream().filter(s->s.touches(minX,minZ)).toList());
            boolean overwritten=false;
            for(var s:near) if(s.owns(x,y-1,z)||s.owns(x,y,z)||s.owns(x,y+1,z)) {overwritten=true;break;}
            if(!overwritten) return List.of(new Site(x,y,z,String.format(Locale.ROOT,
                    "%.0f m chamber over %s heat; retained internal route",c.length,c.source.name().toLowerCase(Locale.ROOT))));
        }
        return List.of();
    }
    /** A block of the fault gallery's own air, over a solid floor (never over the mercury pools), at the middle of a fracture. */
    static List<Site> mercurySite(PlanetModel m,MercuryCaves.Chamber c) {
        var cell=c.locateCell();   // planet side since MC-13: the dress keeps this cell and the one above clear
        if(cell==null)return List.of();
        return List.of(new Site(cell.x(),cell.y(),cell.z(),String.format(Locale.ROOT,"%.0f m fault gallery with %d mercury pool(s)",cell.fractureLength(),c.basins().size())));
    }
    private static List<Site> saltSite(PlanetModel m,SaltCaves.Cave c) {
        var caves=m.saltCaves();var points=new ArrayList<double[]>();
        for(var r:c.rooms) points.add(new double[]{r.x,r.z});
        var g=c.galleries.getFirst();
        for(double f:new double[]{.5,.3,.7}) points.add(g.point(g.length*f));
        var site=stand(points,c.minY,c.maxY,(x,y,z)->caves.code(x,y,z)==SaltCaves.Block.AIR,
                (x,y,z)->y<=m.column(x,z).height()-SaltCaves.CLAIM_DEPTH&&caves.claims(x,y,z),
                String.format(Locale.ROOT,"%d chamber%s under %s crust",c.rooms.size(),c.rooms.size()==1?"":"s",c.country==SaltCaves.Country.SALT_FLAT?"salt flat":"sabkha"));
        return site==null?List.of():List.of(site);
    }
    /** How far the top of a conduit can stand from its edifice's apex (the chamber's reach). */
    static final double MAGMA_REACH=520;
    private static Search magmaSearch() {
        Search sites=sites(m->m.magmaChambers().entries(),(m,e)->new double[]{e.edifice().x(),e.edifice().z()},PlanetSites::magmaSite,MAGMA_REACH,
                m->"no volcano on this planet is active or dormant enough to hold a magma chamber (each one erupts or sleeps on a clock; the extinct, the cinder cones, the domes and the maars have none)");
        return q->{
            var r=sites.find(q);
            if(!r.hits().isEmpty()||r.absence()==null||q.model().magmaChambers().entries().isEmpty()) return r;
            // Chambers were due but none was laid: say why, from the census the planner keeps (no room under the cone, too big, too near a seam).
            return new Result(r.hits(),"every volcano with a chamber was turned away ("+q.model().magmaChambers().census()+")",r.candidates(),r.examined(),r.complete());
        };
    }
    static List<Site> magmaSite(PlanetModel m,MagmaChambers.Entry en) {
        var planned=m.magmaChambers().planOf(en);var b=planned.body();
        if(b==null) return List.of();
        int x,y,z;
        var c=b.conduit;
        if(c!=null) {
            y=c.y1;x=(int)Math.floor(c.centreX(y));z=(int)Math.floor(c.centreZ(y));
        } else {
            x=(int)Math.floor(b.cx);z=(int)Math.floor(b.cz);y=Math.max(b.floorMin,b.poolY)+1;
            while(y<b.roofMax&&b.code(x,y,z)!=MagmaChambers.Code.AIR) y++;
        }
        String pool=b.active?"lava pool at y="+b.poolY:"frozen lake at y="+b.poolY;
        return List.of(new Site(x,y,z,String.format(Locale.ROOT,"volcano #%d (%s %s), roof y=%d, %s, plug %d m under the crater",
                b.edifice,b.active?"active":"dormant",b.kind.name().toLowerCase(Locale.ROOT),b.roofMax,pool,b.plugDepth)));
    }
    private static Search depthsSearch() {
        Search sites=sites(m->VolcanicDepths.of(m).entries(),(m,e)->new double[]{e.edifice().x(),e.edifice().z()},PlanetSites::depthsSite,VolcanicDepths.REACH,
                m->"no volcano on this planet is active, or dormant and restless enough, to hold a magma chamber (the extinct, the cinder cones, the domes and the maars have none)");
        return q->{
            var r=sites.find(q);
            if(!r.hits().isEmpty()||r.absence()==null||VolcanicDepths.of(q.model()).entries().isEmpty()) return r;
            return new Result(r.hits(),"every volcano with a hall was turned away ("+VolcanicDepths.of(q.model()).census()+")",r.candidates(),r.examined(),r.complete());
        };
    }
    /** How far from a hall's shelf cell the lava must lie for a safe standing place, in blocks (the zone distance on the code grid). */
    static final double DEPTHS_SAFE=4;
    /** A shelf of the hall to stand on: the tread cell nearest the hall's centre with two cells of air over it, inside the biome's claim and its depth gate,
     *  at least {@link #DEPTHS_SAFE} from any lava. Ties break on the coordinates, so the answer never depends on the code grid's storage order. */
    static List<Site> depthsSite(PlanetModel m,MagmaChambers.Entry en) {
        var planned=VolcanicDepths.of(m).planOf(en);var b=planned.body();
        if(b==null) return List.of();
        double cx=b.hall.cx,cz=b.hall.cz;
        long[] best={Long.MAX_VALUE};int[] at=new int[3];
        b.forEach((x,y,z,c)->{
            if(c!=VolcanicDepths.Code.SHELF_TOP&&c!=VolcanicDepths.Code.SHELF_BODY) return;
            if(b.kind(x,y+1,z)!=VolcanicDepths.Kind.AIR||b.kind(x,y+2,z)!=VolcanicDepths.Kind.AIR) return;
            var above=b.code(x,y+1,z);
            if(above!=VolcanicDepths.Code.KEEP&&above.block!=null&&!above.block.equals("minecraft:air")) return;
            if(b.lavaDistance(x,y+1,z)<DEPTHS_SAFE) return;
            long d=(long)(Math.hypot(x+.5-cx,z+.5-cz)*16);
            long key=d<<40|((long)(x&0xFFF)<<28)|((long)(z&0xFFF)<<16)|(y&0xFFFF);
            if(key<best[0]&&b.claims(x,y+1,z)&&y+3<=m.column(x,z).height()-VolcanicDepths.CLAIM_DEPTH) {best[0]=key;at[0]=x;at[1]=y+1;at[2]=z;}
        });
        if(best[0]==Long.MAX_VALUE) return List.of();
        return List.of(new Site(at[0],at[1],at[2],String.format(Locale.ROOT,"volcano #%d (%s %s), %s hall, %d fissure%s%s, %d pod%s",
                b.edifice,b.live?"active":"restless",b.hall.kind.name().toLowerCase(Locale.ROOT),b.live?"lava-lake":"frozen-lake",b.census.fissures(),
                b.census.fissures()==1?"":"s",b.census.gallery()?", conduit gallery":"",b.census.pods(),b.census.pods()==1?"":"s")));
    }
    private static List<Site> lavaSite(PlanetModel m,LavaTubes.Network n) {
        var tubes=m.lavaTubes();
        for(var t:n.tubes()) {
            var points=new ArrayList<double[]>();
            for(double f:new double[]{.5,.35,.65,.2,.8}) points.add(t.point(t.length*f));
            var site=stand(points,t.minY,t.maxY,(x,y,z)->tubes.code(x,y,z)==LavaTubes.Block.AIR,(x,y,z)->tubes.claims(x,y,z),
                    String.format(Locale.ROOT,"%s tube, %.0f m long, from a %s vent",t.kind.name().toLowerCase(Locale.ROOT),t.length,n.source.name().toLowerCase(Locale.ROOT)));
            if(site!=null) return List.of(site);
        }
        return List.of();
    }

    // ---- Cave rivers: CaveRivers tiles, built only where a resurgence can be. ----
    /** The resurgence gate CaveRivers.enumerate applies before walking, without its waterfall and estuary clauses: a surface
     *  river cell with carbonate province within two cells. Looser than the walk, never tighter. */
    private static boolean karstRiverGate(PlanetModel m,int c) {
        if(!m.rivers.contains(c)) return false;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++)
            if(m.geology.province(m.grid.neighbor(c,dx,dz))==Geology.Province.CARBONATE) return true;
        return false;
    }
    private static long tileGroup(PlanetModel m,int cell) {
        double[] at=cellCentre(m,cell);
        return ((long)Math.floorDiv((int)Math.floor(at[0]),1024)<<32)^(Math.floorDiv((int)Math.floor(at[1]),1024)&0xFFFFFFFFL);
    }
    private static List<Site> caveRiverProbe(Query q,int cell,boolean glow) {
        var m=q.model();
        var caves=m.caveRivers();double[] at=cellCentre(m,cell);
        var out=new ArrayList<Site>();
        for(var r:caves.tileRivers(at[0],at[1])) {
            int n=r.vertices(),step=Math.max(1,n/16);
            // Start in the middle of the course, furthest from daylight. Only try raised banks
            // after the waterline has failed along the whole course.
            Site found=null;
            for(int pass=0;pass<=(glow?1:0)&&found==null;pass++) {
                for(int k=0;k<=n/2&&found==null;k+=step) for(int side=1;side>=-1;side-=2) {
                    if(q.expired()) return out;
                    int i=n/2+k*side;
                    if(i>=n||(side<0&&k==0)) continue;
                    double[] w=caves.world(r.face(),r.x(i),r.z(i));
                    int x=(int)Math.floor(w[0]),z=(int)Math.floor(w[1]);
                    double reach=pass==0?0:BANK_RADIUS*Math.sqrt(2);
                    if(q.distance(x+.5,z+.5)>q.radius()+reach) continue;
                    if(pass==0) {
                        var column=caves.column(x,z);
                        if(column==null||column.river.id()!=r.id()) continue;
                        found=caveLanding(q,column,x,r.level(i)+1,z,glow);
                    } else found=glowBank(q,r,x,z);
                    if(found!=null) break;
                }
            }
            if(found!=null) out.add(found);
        }
        return out;
    }

    /** The river biome often owns the waterline. A sloping bank can reach the glow quart
     *  above it while still providing a floor. Stay within two quart widths of the sampled vertex. */
    private static Site glowBank(Query q,CaveRivers.River river,int x,int z) {
        var caves=q.model().caveRivers();
        for(int dx=-BANK_RADIUS;dx<=BANK_RADIUS;dx++) for(int dz=-BANK_RADIUS;dz<=BANK_RADIUS;dz++) {
            if(q.expired()) return null;
            int bx=x+dx,bz=z+dz;
            var column=caves.column(bx,bz);
            if(column==null||column.floor<=column.level||column.river.id()!=river.id()) continue;
            var site=caveLanding(q,column,bx,column.floor+1,bz,true);
            if(site!=null) return site;
        }
        return null;
    }

    private static Site caveLanding(Query q,CaveRivers.Column column,int x,int y,int z,boolean glow) {
        var m=q.model();
        if(column.at(y)!=CaveRivers.Block.AIR||column.at(y+1)!=CaveRivers.Block.AIR) return null;
        // WALL leaves existing air untouched in PlanetChunkGenerator. Require a real floor or water surface.
        switch(column.at(y-1)) {
            case WATER,SEAL,GRAVEL,CLAY,RIM -> {}
            default -> {return null;}
        }
        if(glow) {
            if(!column.passage(y,y+2)) return null;
            var s=m.column(x,z);
            if(!GlowCaves.climate(s.height(),s.temperature(),s.moisture(),m.config.seaLevel())) return null;
        } else if(!column.river(y,y)) return null;
        if(!q.matches(x,y,z)) return null;
        return new Site(x,y,z,String.format(Locale.ROOT,"%.0f m cave river, water at Y %d",column.river.length(),column.level));
    }

    static List<Site> riverCavernProbe(PlanetModel m,int cell,RiverCaveHabitats.Type habitat) {
        return riverCavernProbe(m,cell,habitat,null);
    }
    private static List<Site> riverCavernProbe(PlanetModel m,int cell,RiverCaveHabitats.Type habitat,Query lake) {
        if(m.config.topology()!=PlanetConfig.Topology.BOUNDED) return List.of();
        double[] at=cellCentre(m,cell);var p=m.grid.facePoint(at[0],at[1]);
        int tx=(int)Math.floor((p.u()+1)*m.config.side()*.5/1024),tz=(int)Math.floor((p.v()+1)*m.config.side()*.5/1024);
        var features=RiverCaveFeatures.of(m);var habitats=RiverCaveHabitats.of(m);var out=new ArrayList<Site>();
        boolean gorge=habitat==RiverCaveHabitats.Type.CASCADE_GORGE;
        for(var body:features.bodiesInTiles(p.face(),tx,tz,tx,tz)) {
            if(lake!=null&&(lake.expired()||body.type()!=RiverCaveFeatures.Type.LAKE_CHAMBER)) continue;
            int y0=body.head()+1;Site found=null;
            // a fall shaft's gorge sits below its water head, so with the cascade walk on it searches every y of the body
            boolean allY=gorge&&CASCADE_WALK&&body.type()==RiverCaveFeatures.Type.FALL_SHAFT;
            for(int y=allY?body.minY():y0;y<=(allY?body.maxY()-1:y0)&&found==null;y++)
            for(int z=body.minZ();z<=body.maxZ()&&found==null;z++) for(int x=body.minX();x<=body.maxX()&&found==null;x++) {
                if(features.code(x,y,z)!=RiverCaveFeatures.Block.AIR||features.code(x,y+1,z)!=RiverCaveFeatures.Block.AIR) continue;
                var floor=features.code(x,y-1,z);
                if(floor!=RiverCaveFeatures.Block.FLOOR&&floor!=RiverCaveFeatures.Block.BANK
                        &&RiverCaveDeltas.of(m).code(x,y-1,z)!=RiverCaveDeltas.Block.SEDIMENT) continue;
                if(habitats.typeAt(x,y,z)!=habitat) continue;
                // Rank sees a single seat per body. Keep walking this bank after a radius or biome miss.
                if(lake!=null&&!lake.matches(x,y,z)) continue;
                found=new Site(x,y,z,String.format(Locale.ROOT,"%s, %.0f blocks wide; water at Y %d",body.type().name().toLowerCase(Locale.ROOT),body.across()*2,body.head()));
            }
            if(found!=null) out.add(found);
        }
        if(gorge&&CASCADE_WALK) {
            var cascades=RiverCaveCascades.of(m);
            for(var body:cascades.bodiesInTiles(p.face(),tx,tz,tx,tz)) {
                Site found=null;
                for(int z=body.minZ();z<=body.maxZ()&&found==null;z++) for(int x=body.minX();x<=body.maxX()&&found==null;x++) {
                    int y=PlanetCommands.cascadeStandingY(cascades,x,z);
                    if(y==Integer.MIN_VALUE||habitats.typeAt(x,y,z)!=habitat) continue;
                    found=new Site(x,y,z,String.format(Locale.ROOT,"cascade, %d blocks of fall; water at Y %d",body.drop(),body.downstreamY()));
                }
                if(found!=null) out.add(found);
            }
        }
        return out;
    }
    /** Test switch: off restores the locator that walks only RiverCaveFeatures at head+1 (the wave 0 count). */
    static boolean CASCADE_WALK=true;

    // ---- Beaches by sand: Shores decides the beach, the surf grade is sand, and Sands decides its make-up. ----
    static String beachId(Sands.Kind kind) {return kind==Sands.Kind.PEBBLE?"quartz_pebble_beach":kind.name().toLowerCase(Locale.ROOT)+"_sand_beach";}
    static String beachLabel(Sands.Kind kind) {return kind==Sands.Kind.PEBBLE?"quartz pebble beaches":kind.name().toLowerCase(Locale.ROOT)+" sand beaches";}
    static Sands.Kind beachKind(Kind kind) {return BEACHES.get(kind.id());}
    /** A coastal cell whose supply at its centre comes within a generous margin of the sand's bar; the dither moves a bar by
     *  at most .07, and a share interpolates across the cell. */
    private static boolean beachGate(PlanetModel m,int c,Sands.Kind kind) {
        int sea=m.config.seaLevel();boolean wet=false,dry=false;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {if(m.height(m.grid.neighbor(c,dx,dz))<=sea) wet=true;else dry=true;}
        if(!wet||!dry) return false;
        double[] at=cellCentre(m,c);var s=Sands.of(m).supply((int)Math.floor(at[0]),(int)Math.floor(at[1]));
        double slack=.25;
        return switch(kind) {
            case CORAL,PINK -> s.carbonate()>Sands.CARBONATE_BAR-slack;
            case BLACK -> s.basalt()>Sands.BASALT_BAR-slack;
            case OLIVINE -> s.basalt()>Sands.BASALT_BAR-slack&&s.cone()>Sands.CONE_BAR-slack;
            case PEBBLE -> s.pebble()>Sands.PEBBLE_BAR-slack;
            case QUARTZ -> s.quartz()>Sands.QUARTZ_BAR-slack;
            case TAN -> true;
        };
    }
    private static List<Site> beachProbe(Query q,int cell,Sands.Kind kind) {
        var m=q.model();var sands=Sands.of(m);int sea=m.config.seaLevel();
        var margins=new ArrayList<int[]>();
        for(int[] p:lattice(m,cell)) {
            if(q.expired()) return List.of();
            var hit=beachPoint(q,sands,sea,p[0],p[1],kind,margins);
            if(hit!=null) return List.of(hit);
        }
        // A narrow strand may miss every lattice point. Only revisit dry, low margins
        // with the requested sand supply, staying within the site's eight-block refinement.
        int step=Math.min(5,(int)(m.config.cellWidth()/8));
        margins.sort(Comparator.comparingDouble(p->q.distance(p[0]+.5,p[1]+.5)));
        if(step>0) for(var p:margins) {
            for(int dx=-step;dx<=step;dx+=step) for(int dz=-step;dz<=step;dz+=step) {
                if(q.expired()) return List.of();
                if(dx==0&&dz==0) continue;
                var hit=beachPoint(q,sands,sea,p[0]+dx,p[1]+dz,kind,null);
                if(hit!=null) return List.of(hit);
            }
        }
        return List.of();
    }
    private static Site beachPoint(Query q,Sands sands,int sea,int x,int z,Sands.Kind kind,List<int[]> margins) {
        var m=q.model();
        if(Sands.choose(sands.supply(x,z),m.seed,x,z,0)!=kind) return null;
        var s=m.column(x,z);
        if(Double.isFinite(s.water())||s.height()<=sea||s.height()>sea+Shores.BERM) return null;
        var shore=Shores.at(m,x,z,s);
        if(shore!=Shores.Kind.BEACH&&shore!=Shores.Kind.SNOWY_BEACH) {
            if(margins!=null) margins.add(new int[]{x,z});
            return null;
        }
        if(q.distance(x+.5,z+.5)>q.radius()) return null;
        var grade=Shores.sediment(m,x,z,s);
        if(grade!=Sediment.SAND&&grade!=Sediment.CARBONATE) return null;
        if(GroundCover.sand(sands,sea,x,z,s)!=kind) return null;
        return new Site(x,s.top(sea)+1,z,"estimated beach area");
    }

    // Only refine the returned sites, after wrapping and ranking. A radius of eight covers the
    // nearby shore across a quart boundary and bounds the work at 197 columns per returned hit.
    private record Offset(int dx,int dz) {int distance2(){return dx*dx+dz*dz;}}
    private static final List<Offset> BEACH_OFFSETS=beachOffsets();
    private static List<Offset> beachOffsets() {
        var offsets=new ArrayList<Offset>();
        for(int z=-8;z<=8;z++) for(int x=-8;x<=8;x++) if(x*x+z*z<=64) offsets.add(new Offset(x,z));
        offsets.sort(Comparator.comparingInt(Offset::distance2));
        return List.copyOf(offsets);
    }
    @FunctionalInterface interface BeachTop {int at(int x,int z);}
    static final int NO_TOP=Integer.MIN_VALUE;

    /** Top Y is the material block. A command coordinate is one block above it. */
    static Hit nearbySand(double originX,double originZ,double radius,int x,int z,BeachTop top,String note) {
        for(var offset:BEACH_OFFSETS) {
            int px=x+offset.dx(),pz=z+offset.dz();
            double d=Math.hypot(px+.5-originX,pz+.5-originZ);
            if(d>radius) continue;
            int y=top.at(px,pz);
            if(y!=NO_TOP) return new Hit(new Site(px,y+1,pz,note),d);
        }
        return null;
    }

    /** Use the same seeded block biome as dry ground cover. The actual height and surface
     *  material still depend on generation, so this is a hint even when all checks pass. */
    static Hit beachEstimate(Query q,Hit hit,Sands.Kind kind,Voxel shore) {
        var m=q.model();var site=hit.site();int sea=m.config.seaLevel();
        var sands=Sands.of(m);
        var adjusted=nearbySand(q.x(),q.z(),q.radius(),site.x(),site.z(),(x,z)->{
            if(System.nanoTime()>q.deadline()||sands.at(x,z,0)!=kind) return NO_TOP;
            var c=m.column(x,z);
            if(Double.isFinite(c.water())||c.height()<=sea||c.height()>sea+Shores.BERM) return NO_TOP;
            var grade=Shores.sediment(m,x,z,c);
            if(grade!=Sediment.SAND&&grade!=Sediment.CARBONATE) return NO_TOP;
            int y=c.top(sea);
            return GroundCover.sand(sands,sea,x,z,c)==kind&&shore.at(x,y,z)?y:NO_TOP;
        },"estimated shore, sand unverified");
        return adjusted==null?hit:adjusted;
    }

    // ---- Kelp forests: KelpForests.forest. The gate is the cause's coarse clauses over the cells a column's reading can reach
    // (its own interpolation and the rule's warp): somewhere cold enough and unfrozen, sea with water rising, and rock. ----
    private static boolean kelpGate(PlanetModel m,int c) {
        var kelp=KelpForests.of(m);int sea=m.config.seaLevel();
        int reach=1+(int)Math.ceil(KelpForests.WARP/m.config.cellWidth());
        boolean cold=false,rising=false,rock=false;
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            int at=m.grid.neighbor(c,dx,dz);
            double t=m.temperature(at);
            if(t<KelpForests.COLD_EDGE&&t>KelpForests.ICE_EDGE) cold=true;
            if(m.height(at)>sea) continue;
            if(m.circulation.upwelling(at)/kelp.upwellingScale()>KelpForests.LIFT_LOW) rising=true;
            if(kelp.rockField()[at]>KelpForests.ROCK_LOW) rock=true;
        }
        return cold&&rising&&rock;
    }
    /** R392. A cell worth probing for fynbos: somewhere within the rule's warp of it the climate clauses hold, and within
     *  the material boundary's reach a column carries quartz sandstone. Both coarse, so a cell is never refused for a
     *  reason that varies inside it; the rock at the block and the ground are read per column by the probe. */
    private static boolean fynbosGate(PlanetModel m,int c) {
        var rule=Fynbos.of(m);
        int reach=2+(int)Math.ceil(Fynbos.WARP/m.config.cellWidth());
        boolean climate=false,sand=false;
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            int at=m.grid.neighbor(c,dx,dz);
            if(rule.climateField()[at]>0) climate=true;
            for(var unit:m.lithology.sequence(at))
                if(unit==Lithology.Unit.SANDSTONE||unit==Lithology.Unit.RED_SANDSTONE) {sand=true;break;}
            if(climate&&sand) return true;
        }
        return false;
    }
    private static List<Site> fynbosProbe(PlanetModel m,int cell) {
        var rule=Fynbos.of(m);
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!rule.fynbos(s,p[0],p[1])) continue;
            return List.of(new Site(p[0],(int)Math.floor(s.height())+1,p[1],
                    String.format(Locale.ROOT,"%s stand on %s, %.0f m over the sea, density %.2f",
                            rule.stage(p[0],p[1]).id(),rule.unit(s,p[0],p[1]).name().toLowerCase(Locale.ROOT),
                            s.height()-m.config.seaLevel(),Fynbos.density(rule.habitat(s,p[0],p[1])))));
        }
        return List.of();
    }

    /** R254. A cell worth probing for a paramo, gated on the same coarse fields the rule multiplies: somewhere within the
     *  rule's warp of it the climate clauses hold at once and the mountain's reach has a mountain's relief. The gate is
     *  deliberately the CLIMATE only -- the band, the snow line and the ground are read per column by the probe -- so a
     *  cell is never refused for a reason that varies inside it. */
    private static boolean paramoGate(PlanetModel m,int c) {
        var paramos=Paramos.of(m);
        int reach=1+(int)Math.ceil(Paramos.WARP/m.config.cellWidth());
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) {
            int at=m.grid.neighbor(c,dx,dz);
            if(paramos.climateField()[at]>0&&paramos.relief(at)>=Paramos.RELIEF_LOW) return true;
        }
        return false;
    }
    private static List<Site> paramoProbe(PlanetModel m,int cell) {
        var paramos=Paramos.of(m);
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!paramos.paramo(s,p[0],p[1])) continue;
            var f=paramos.factors(s,p[0],p[1]);
            return List.of(new Site(p[0],(int)Math.floor(s.height())+1,p[1],
                    String.format(Locale.ROOT,"%.0f m over the forest's ceiling, %.0f m over the sea, %s, density %.2f",
                            f.rise(),s.height()-m.config.seaLevel(),paramos.ground(s,p[0],p[1]).name().toLowerCase(Locale.ROOT),
                            Paramos.density(paramos.habitat(s,p[0],p[1])))));
        }
        return List.of();
    }

    /** R387. A cell worth probing for hyperarid desert: the rule's own potential, over the cells the mask's warp can
     *  reach from here. The gate is the COARSE cause only -- the column's own water, channel and pan clauses are read
     *  per column by the probe -- so a cell is never refused for a reason that varies inside it. */
    private static boolean hyperaridGate(PlanetModel m,int c) {
        var desert=m.hyperarid();
        int reach=1+(int)Math.ceil(Hyperarid.WARP/m.config.cellWidth());
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++)
            if(desert.cellPotential(m.grid.neighbor(c,dx,dz))>0) return true;
        return false;
    }
    private static List<Site> hyperaridProbe(PlanetModel m,int cell) {
        var desert=m.hyperarid();
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!desert.desert(s,p[0],p[1])) continue;
            return List.of(new Site(p[0],(int)Math.floor(s.height())+1,p[1],String.format(Locale.ROOT,
                    "moisture %.2f, %s underfoot, %.0f m over the sea",s.moisture(),
                    desert.cover(s,p[0],p[1]).name().toLowerCase(Locale.ROOT).replace('_',' '),s.height()-m.config.seaLevel())));
        }
        return List.of();
    }
    /** R388. A cell worth probing for a lomas: the rule's own coarse gate, which is the hyperarid coast, the rising
     *  water off it and ground that reaches the fog's band. */
    private static boolean lomasGate(PlanetModel m,int c) {return m.lomas().nearCell(c);}
    private static List<Site> lomasProbe(PlanetModel m,int cell) {
        var band=m.lomas();
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!band.lomas(s,p[0],p[1])) continue;
            var f=band.factors(s,p[0],p[1]);
            return List.of(new Site(p[0],(int)Math.floor(s.height())+1,p[1],String.format(Locale.ROOT,
                    "%.0f m over the sea, %.0f m under the fog's ceiling, %.0f m of bare rock over the band, density %.2f",
                    s.height()-m.config.seaLevel(),f.under(),band.head(p[0],p[1]),Lomas.density(band.habitat(s,p[0],p[1])))));
        }
        return List.of();
    }

    private static List<Site> kelpProbe(PlanetModel m,int cell) {
        var kelp=KelpForests.of(m);int sea=m.config.seaLevel();
        for(int[] p:lattice(m,cell)) {
            var s=m.column(p[0],p[1]);
            if(!kelp.forest(s,p[0],p[1])) continue;
            return List.of(new Site(p[0],sea+1,p[1],String.format(Locale.ROOT,"%.0f m of water, density %.2f",sea-s.height(),
                    kelp.column(s,p[0],p[1]).density())));
        }
        return List.of();
    }

    /** The preset a planet was made with, for messages, or a plain description when it matches none. */
    public static String planetName(PlanetConfig config) {
        for(var size:PlanetConfig.Size.values())
            if(size.side==config.side()&&size.resolution==config.resolution())
                return config.topology()==PlanetConfig.Topology.BOUNDED?size.name():size.name()+" "+config.topology().name();
        return "This planet";
    }
}
