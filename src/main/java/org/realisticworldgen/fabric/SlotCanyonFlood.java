package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SlotCanyons;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.DoubleBinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;

/** R383's hazard. Rain on the catchment above a slot canyon, and the canyon fills.
 *
 *  THE RULE IS {@link SlotCanyons#flood} AND NOT HERE. Everything about when the water arrives, how fast the front runs
 *  down the corridor, how deep it gets for the catchment the head carries and the width the corridor gives it, and how
 *  long it takes to drain, is a pure function of the storm's age and of how far down the canyon a column stands; it is
 *  measured by {@code DryCountryTests} without a running game. This class decides WHEN a storm is over a canyon's
 *  catchment, and does to whatever is in the corridor what the surge the rule describes would do to it.
 *
 *  <h2>No water blocks: the surge is not water the game can run</h2>
 *  The first version laid the rule's water as blocks: a source in every column from the floor to the rule's surface.
 *  But a slot's floor is GRADED -- it falls the whole way to the mouth -- so a surface the rule's depth over it steps
 *  down a block wherever the floor does, and every step is water standing beside air: the world smoke counted six such
 *  faces at SMALL's first canyon at the peak of a storm, eighteen blocks already running forty ticks later, and when the
 *  storm had drained, forty-six blocks left behind on the floor that the drain never took, because it spared the bottom
 *  layer as the canyon's own pools. A flash flood IS running water, and a level body cannot stand on a floor that falls;
 *  so the one honest choice left is the other one: the surge is represented as what it does, not as blocks. Nothing
 *  here places, removes or changes a block, and a storm leaves the canyon exactly as it found it.
 *
 *  <h2>What the surge does, and the warning, which is the difference between a hazard and a death trap</h2>
 *  <ul>
 *  <li>The rain itself, which a player on the RIM can see and a player on the floor cannot -- that is the terrain's
 *      work, not this class's, and it is why R383 asks for a canyon in a level bench.</li>
 *  <li>{@link SlotCanyons#LAG} ticks -- twenty-one seconds -- between the first drop and anything at the head, which
 *      is how long the storm's water takes to reach the channel.</li>
 *  <li>The surge then runs DOWN the canyon at {@link SlotCanyons#SPEED} blocks a tick, so it reaches the head long
 *      before the mouth, and the roar of it ({@link SoundEvents#WEATHER_RAIN}, rising as the front nears) is heard off
 *      the walls before it arrives. A player who hears it and climbs lives.</li>
 *  <li>Behind the front the corridor to the rule's surface is the flood: spray and white water over it and bubbles
 *      in it, seen from the floor and from the rim. Anything alive standing in it is carried DOWN the canyon, harder
 *      the deeper it stands, and anything whose head is under it is drowning -- after {@link #BREATH} ticks of the
 *      surge over its head, {@link #DROWN} of drowning damage every second. It RISES over {@link SlotCanyons#RISE}
 *      ticks rather than appearing, and is capped at {@link SlotCanyons#DEPTH_CAP} blocks, so the top of the wall is
 *      always above it.</li>
 *  </ul>
 *
 *  COST. Nothing happens on a server with no player standing in a slot canyon: the gate is one biome lookup a player
 *  every quarter second. A player who is in one costs a scan of the canyon columns within {@link #REACH} blocks (a
 *  corridor a block or two wide) for the spray, and the living entities in the same box.
 *
 *  NOT SEEN IN A RUNNING GAME. The rule is pinned by tests and the world smoke runs this against real chunks and a real
 *  animal, but no client has been launched on this branch; what the surge looks like coming down a corridor is not
 *  something a number can tell. */
public final class SlotCanyonFlood {
    private SlotCanyonFlood() {}

    /** Blocks either side of a player the surge is shown and felt over: far enough that the spray is there before the
     *  player sees the edge of it, and near enough that one player costs one corridor. */
    public static final int REACH=28;
    /** Ticks between passes. The surge moves half a block a tick, so five ticks is under three blocks of front. */
    public static final int EVERY=5;
    /** How far ahead of the front the roar is heard, in blocks. */
    public static final double HEARD=90;
    /** How hard the surge carries what stands in it, in blocks a tick of velocity added each pass, at a block of depth
     *  and at the most; and the least depth, in blocks, that carries anything at all. */
    public static final double CARRY=.15,CARRY_MOST=.4,SHALLOWEST=.3;
    /** Ticks of the surge over a head before it drowns, and the drowning damage a second after that. A surge is cold,
     *  brown and full of sand: nobody holds their breath in it for the fifteen seconds they would in a still pool. */
    public static final int BREATH=80;
    public static final float DROWN=2F;

    /** How long each thing in the surge has had it over its head, in ticks. Weak, so a dead or unloaded one is gone. */
    private static final Map<LivingEntity,Immersion> UNDER=new com.google.common.collect.MapMaker().weakKeys().makeMap();

    record Immersion(long at,int ticks) {
        // Leaving the observer radius or disabling the flood can skip the dry pass entirely.
        static Immersion next(Immersion previous,long now) {
            int prior=previous!=null&&now-previous.at==EVERY?previous.ticks:0;
            return new Immersion(now,prior+EVERY);
        }
    }

    /** The storm over one canyon's catchment: the seam between this class and whatever says where it rains.
     *  {@code now} is in the clock the implementation reads (server ticks for the legacy one, weather ticks for a
     *  ledger-backed one). The storm belongs to the CANYON and is derived on every pass; a second player in the same
     *  canyon, or one who walks in mid-storm, reads the same answer. */
    @FunctionalInterface public interface CatchmentRain {
        FlashFloodTrigger.Storm storm(SlotCanyons.Canyon canyon,long now);
    }

    /** The catalog's answer, as it always was: the regional rain rate at the canyon head is over {@link #LEGACY_RAIN}.
     *  Kept per canyon in memory (a canyon's flood timeline must not depend on who is watching it). Used on every level
     *  whose precipitation authority is the catalog; the ledger-backed one replaces it per level through
     *  {@link #bindLedgerRain}. */
    public static final class LegacyCatchmentRain implements CatchmentRain {
        private final DoubleBinaryOperator rainAt;
        private final Map<Integer,FlashFloodTrigger.Storm> storms=new HashMap<>();
        public LegacyCatchmentRain(DoubleBinaryOperator rainAt) {this.rainAt=rainAt;}
        @Override public synchronized FlashFloodTrigger.Storm storm(SlotCanyons.Canyon canyon,long now) {
            boolean raining=rainAt.applyAsDouble(canyon.headX,canyon.headZ)>LEGACY_RAIN;
            var was=storms.get(canyon.id);
            FlashFloodTrigger.Storm is;
            if(was==null) is=raining?new FlashFloodTrigger.Storm(true,true,now,now,now,true):FlashFloodTrigger.Storm.none(now,true);
            else if(raining&&!(was.exists()&&was.raining())) is=new FlashFloodTrigger.Storm(true,true,now,now,now,true);
            else if(!raining&&was.exists()&&was.raining()) is=new FlashFloodTrigger.Storm(true,false,was.began(),now,now,true);
            else is=new FlashFloodTrigger.Storm(was.exists(),was.raining(),was.began(),was.stopped(),now,true);
            if(storms.size()>64) storms.values().removeIf(t->!t.exists()||(!t.raining()&&now-t.stopped()>FlashFloodTrigger.RING_TICKS));
            storms.put(canyon.id,is);
            return is;
        }
    }
    /** The ledger-backed seam: the canyon's 49 catchment cells (3 model cells either side of the head, wrapped across a
     *  WRAPPED seam) read through a {@link Source} that P3-11 backs with the router's ledger view. The storm is derived
     *  from {@link FlashFloodTrigger}; the router is not bound here. */
    public static final class RingCatchmentRain implements CatchmentRain {
        /** What the ledger view can say about a set of model cells at {@code now}. */
        public interface Source {
            /** Ring steps of the catchment, oldest first, with the area-weighted mean liquid; null without ring coverage. */
            List<FlashFloodTrigger.Step> steps(int[] cells,long now);
            /** The slice-uniform stand-in: {mean liquid mm over the slice, slice start tick, slice end tick}. */
            double[] slice(int[] cells,long now);
        }
        private final PlanetGrid grid;
        private final PlanetConfig config;
        private final Source source;
        public RingCatchmentRain(PlanetGrid grid,PlanetConfig config,Source source) {this.grid=grid;this.config=config;this.source=source;}
        /** The cells a canyon's trigger reads (and the router manager watches). */
        public int[] cells(SlotCanyons.Canyon canyon) {return FlashFloodTrigger.catchment(grid,config,canyon.headX,canyon.headZ);}
        @Override public FlashFloodTrigger.Storm storm(SlotCanyons.Canyon canyon,long now) {
            int[] cells=cells(canyon);
            var steps=source.steps(cells,now);
            var timed=FlashFloodTrigger.evaluate(steps,now);
            if(timed!=null) return timed;
            double[] slice=source.slice(cells,now);
            if(slice==null||slice.length<3) return FlashFloodTrigger.Storm.none(now,false);
            return FlashFloodTrigger.uniform(slice[0],(long)slice[1],(long)slice[2],now);
        }
    }
    /** The router's per-step ring over a catchment (P3-11), at the resolution of one {@link #STEP} (100-tick) step: a flash
     *  flood does not wait for the 1,200-tick slice to close. Each step's liquid is the catchment's mean over its cells of
     *  the water the router delivered (the real ledger view splits a slice by the watched ring's steps, and the router
     *  manager watches canyon and wash cells). The steps cover the last ring (6,400 ticks) up to {@code now}, the open
     *  step as far as {@code now}. Closed steps are memoized per (router, cells, step), so a pass costs a lookup plus the
     *  one open step. The slice-uniform stand-in answers only where the ring has no LEDGER coverage at all. Null wherever
     *  the router has no LEDGER answer, so the trigger falls back exactly as the ring does. */
    public static final class RouterRingSource implements RingCatchmentRain.Source {
        /** One ring step, ticks. */
        public static final long STEP=100L;
        private record Key(int[] cells) {
            @Override public boolean equals(Object o) {return o instanceof Key k&&Arrays.equals(cells,k.cells);}
            @Override public int hashCode() {return Arrays.hashCode(cells);}
        }
        private record Memo(long bucket,List<FlashFloodTrigger.Step> closed) {}
        private static final Map<PrecipitationRouter,Map<Key,Memo>> MEMOS=new WeakHashMap<>();
        private final PrecipitationRouter router;
        public RouterRingSource(PrecipitationRouter router) {this.router=router;}
        @Override public List<FlashFloodTrigger.Step> steps(int[] cells,long now) {
            if(router==null||cells.length==0||now<0) return null;
            // A GAP is credited dry. Rain before it cannot start a surge in the resumed segment.
            // Router boundaries are slice edges, so the first eligible step is always aligned.
            var segment=router.segmentAt(now);
            if(segment.mode()!=PrecipitationRouter.Mode.LEDGER) return null;
            long bucket=Math.floorDiv(now,STEP)*STEP;
            long from=Math.max(segment.fromTick(),bucket-FlashFloodTrigger.RING_TICKS);
            var key=new Key(cells.clone());
            List<FlashFloodTrigger.Step> closed;
            synchronized(MEMOS) {
                var memo=MEMOS.computeIfAbsent(router,r->new HashMap<>()).get(key);
                closed=memo!=null&&memo.bucket()==bucket?memo.closed():null;
            }
            if(closed==null) {
                var list=new ArrayList<FlashFloodTrigger.Step>();
                boolean stable=true;
                for(long t=from;t+STEP<=bucket;t+=STEP) {
                    var step=step(cells,t,t+STEP,now);
                    if(step==null) stable=false;else list.add(step);
                }
                closed=list;
                if(stable) synchronized(MEMOS) {
                    var map=MEMOS.computeIfAbsent(router,r->new HashMap<>());
                    if(map.size()>=256) map.clear();
                    map.put(key,new Memo(bucket,closed));
                }
            }
            var steps=new ArrayList<>(closed);
            if(now>bucket&&ledgerWhole(bucket,now)) {
                var open=step(cells,bucket,now,now);
                if(open!=null) steps.add(open);
            }
            return steps.isEmpty()?null:steps;
        }
        /** The catchment's mean liquid over [t0, t1); null while any cell is not answerable yet. */
        private FlashFloodTrigger.Step step(int[] cells,long t0,long t1,long now) {
            double sum=0;
            for(int c:cells) {
                var p=router.interval(c,t0,t1,now);
                if(!p.complete()) return null;
                sum+=p.liquidMm();
            }
            return new FlashFloodTrigger.Step(t0,t1,sum/cells.length);
        }
        @Override public double[] slice(int[] cells,long now) {
            if(router==null||cells.length==0||now<0) return null;
            long from=Math.floorDiv(now,PrecipitationRouter.SLICE)*PrecipitationRouter.SLICE;
            long to=from+PrecipitationRouter.SLICE,elapsed=now-from;
            if(elapsed<=0||!ledgerWhole(from,to)) return null;
            double sum=0;
            for(int c:cells) sum+=router.interval(c,from,to,now).liquidMm();
            // the rain so far at the mean rate of the part of the slice that has passed, scaled to a whole slice
            return new double[]{sum/cells.length*PrecipitationRouter.SLICE/elapsed,from,to};
        }
        /** The whole span [s, e) lies in one LEDGER segment. */
        private boolean ledgerWhole(long s,long e) {
            return router.modeAt(s)==PrecipitationRouter.Mode.LEDGER&&router.segmentEnd(s)>=e;
        }
    }

    /** Use one processed weather tick for all catchments in this player's pass. */
    static CatchmentRain ledgerCatchment(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return null;
        var model=generator.model();
        return ledgerCatchment(model.grid,model.config,PrecipitationRouterService.router(level),
                WeatherClockService.observe(level).processedWeatherTick());
    }

    static CatchmentRain ledgerCatchment(PlanetGrid grid,PlanetConfig config,PrecipitationRouter router,long now) {
        if(router==null) return null;
        // Returning null during a GAP would let the legacy intensity sampler invent a flood.
        if(router.modeAt(now)==PrecipitationRouter.Mode.GAP) return (canyon,serverTick)->FlashFloodTrigger.Storm.none(now,false);
        var ring=new RingCatchmentRain(grid,config,new RouterRingSource(router));
        return (canyon,serverTick)->ring.storm(canyon,now);
    }

    /** The catalog's rain rate at a canyon head above which a canyon floods (the figure the per-player version used). */
    public static final double LEGACY_RAIN=.3;

    private static final Map<ServerLevel,CatchmentRain> LEGACY=new WeakHashMap<>();
    private static volatile Function<ServerLevel,CatchmentRain> ledgerRain=level->null;
    /** Only a missing binding or a level without a router falls back to instantaneous local rain. */
    public static void bindLedgerRain(Function<ServerLevel,CatchmentRain> binding) {
        ledgerRain=binding==null?level->null:binding;
    }
    /** The seam in force for a level: the ledger one when the binding supplies it, else the legacy one. */
    static CatchmentRain catchmentRain(ServerLevel level) {
        return choose(ledgerRain,level,()->LEGACY.computeIfAbsent(level,l->
                new LegacyCatchmentRain(weakRain(l,RegionalWeatherService::rainAt))));
    }
    /** A rain operator that holds its subject WEAKLY: the LEGACY map's value must not keep its own WeakHashMap key
     *  reachable, or the entry (and the level) would never be collected. Answers 0 once the subject is gone. */
    static <T> DoubleBinaryOperator weakRain(T subject,RainRead<T> read) {
        var ref=new java.lang.ref.WeakReference<>(subject);
        return (x,z)->{T t=ref.get();return t==null?0:read.rainAt(t,x,z);};
    }
    @FunctionalInterface interface RainRead<T> {double rainAt(T subject,double x,double z);}
    /** Pure choice, for the tests: the ledger answer when there is one, otherwise the legacy supplier's. */
    static CatchmentRain choose(Function<ServerLevel,CatchmentRain> ledger,ServerLevel level,Supplier<CatchmentRain> legacy) {
        CatchmentRain chosen=ledger.apply(level);
        return chosen!=null?chosen:legacy.get();
    }

    public static void register() {
        bindLedgerRain(SlotCanyonFlood::ledgerCatchment);
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            if(tick%EVERY!=0) return;
            var pass=new FloodEffects.Pass<LivingEntity>();
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||!(player.level() instanceof ServerLevel level)) continue;
                if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) continue;
                // The gate: the player's own biome. A planet's other million columns cost nothing.
                if(!level.getBiome(player.blockPosition()).is(WorldgenContent.SLOT_CANYON_BIOME)) continue;
                var canyons=SlotCanyons.of(generator.model());
                var here=canyons.column(player.getBlockX(),player.getBlockZ());
                if(here==null) continue;
                // The storm over THIS canyon's catchment (not vanilla's dimension flag, not the player's own spot).
                var storm=catchmentRain(level).storm(here.canyon,tick);
                if(!storm.exists()) continue;
                int age=storm.age(),since=storm.since();
                var front=SlotCanyons.flood(here.canyon,here.along,age,storm.raining(),since);
                // The roar, before the water: heard while the front is still upstream and closing.
                double ahead=here.along-front.front();
                if(ahead>0&&ahead<HEARD&&front.peak()>0)
                    FloodEffects.roar(level,player.blockPosition(),
                            (float)(.25+.75*(1-ahead/HEARD)),.6F);
                surge(level,canyons,player.getBlockX(),player.getBlockY(),player.getBlockZ(),age,storm.raining(),since,
                        FloodToggles.pushEnabled(level),pass,here.canyon);
            }
        });
    }

    /** One pass of the surge round a point: the spray over the canyon columns within {@link #REACH}, and what it does to
     *  every living thing standing in it. Returns how many living things it carried. Places no block. */
    static int surge(ServerLevel level,SlotCanyons canyons,int atX,int atY,int atZ,int age,boolean raining,int since) {
        return surge(level,canyons,atX,atY,atZ,age,raining,since,true);
    }
    /** As above; with {@code pushing} false (the {@link FloodToggles} seam) the spray stays and the living are left alone:
     *  no carrying and no drowning, so returns 0. */
    static int surge(ServerLevel level,SlotCanyons canyons,int atX,int atY,int atZ,int age,boolean raining,int since,boolean pushing) {
        var here=canyons.column(atX,atZ);
        return surge(level,canyons,atX,atY,atZ,age,raining,since,pushing,new FloodEffects.Pass<>(),here==null?null:here.canyon);
    }
    private static int surge(ServerLevel level,SlotCanyons canyons,int atX,int atY,int atZ,int age,boolean raining,int since,
                             boolean pushing,FloodEffects.Pass<LivingEntity> pass,SlotCanyons.Canyon source) {
        // The spray: a sample of the corridor's columns a pass, so the white water moves rather than standing in a
        // lattice, and a corridor's worth of packets is not sent every quarter second.
        var random=level.getRandom();
        for(int n=0;n<24;n++) {
            int bx=atX+random.nextInt(2*REACH+1)-REACH,bz=atZ+random.nextInt(2*REACH+1)-REACH;
            var column=canyons.column(bx,bz);
            if(column==null||!column.inside||(source!=null&&column.canyon.id!=source.id)) continue;
            var flood=SlotCanyons.flood(column.canyon,column.along,age,raining,since);
            if(flood.level()<SHALLOWEST) continue;
            double top=surface(column,flood);
            FloodEffects.spray(level,bx,top,bz,6,.35);
            FloodEffects.foam(level,bx,top,bz,flood.level()>1.5);
        }
        if(!pushing) return 0;
        int carried=0;
        var box=new AABB(atX-REACH,atY-SlotCanyons.DEPTH_MAX-4,atZ-REACH,atX+REACH+1,atY+SlotCanyons.DEPTH_MAX+4,atZ+REACH+1);
        for(var living:level.getEntitiesOfClass(LivingEntity.class,box,e->e.isAlive()&&!e.isSpectator())) {
            if(living instanceof ServerPlayer p&&(p.getAbilities().flying||p.isCreative())) continue;
            var column=canyons.column(living.getBlockX(),living.getBlockZ());
            if(column==null||!column.inside) {UNDER.remove(living);continue;}
            // A nearby canyon has its own storm clock. Only its own pass may affect it.
            if(source!=null&&column.canyon.id!=source.id) continue;
            var flood=SlotCanyons.flood(column.canyon,column.along,age,raining,since);
            double top=surface(column,flood);
            if(flood.level()<SHALLOWEST||living.getY()>=top) {UNDER.remove(living);continue;}
            if(!pass.enter(living,living.getY(),living.getBoundingBox().maxY,column.floorY+1,top)) continue;
            // Carried DOWN the canyon: the way its own along-canyon distance grows, read off the columns either side.
            double[] down=downstream(canyons,column);
            double depth=Math.min(top-living.getY(),SlotCanyons.DEPTH_CAP);
            double push=Math.min(CARRY_MOST,CARRY*depth);
            FloodEffects.carry(living,FloodEffects.along(down[0],down[1],push,.02),true);
            if(!living.isPassenger()) carried++;
            // And under it, drowning.
            double eyes=living.getEyeY();
            if(eyes>=column.floorY+1&&eyes<top&&!living.canBreatheUnderwater()) {
                var exposure=Immersion.next(UNDER.get(living),level.getGameTime());
                UNDER.put(living,exposure);
                int under=exposure.ticks();
                if(under>BREATH&&(under-BREATH)%20<EVERY) living.hurtServer(level,level.damageSources().drown(),DROWN);
            } else UNDER.remove(living);
        }
        return carried;
    }
    /** The top of the surge over a column, in world Y: the rule's depth over the top of the floor block. */
    static double surface(SlotCanyons.Column column,SlotCanyons.Flood flood) {return column.floorY+1+flood.level();}
    /** The way down the canyon at a column, as a unit vector in X and Z: toward whichever neighbour stands further along
     *  it. The corridor bends, so this is read where the animal is and not from the canyon's bearing. */
    static double[] downstream(SlotCanyons canyons,SlotCanyons.Column at) {
        double gx=0,gz=0;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            var c=canyons.column(at.x+d[0],at.z+d[1]);
            if(c==null||c.canyon!=at.canyon) continue;
            gx+=d[0]*(c.along-at.along);gz+=d[1]*(c.along-at.along);
        }
        double l=Math.hypot(gx,gz);
        return l<1e-6?new double[]{0,0}:new double[]{gx/l,gz/l};
    }
}
