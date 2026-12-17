package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.DoubleBinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;

/** The flash flood of a stony desert's dry washes (PHASE3 P3-10): rain on the 3 x 3 model cells round a wash, and the
 *  wash runs.
 *
 *  THE RULE IS {@link DryWashSurge} AND NOT HERE: how long the water takes to arrive, how deep it gets for the rain that
 *  fed it, which way it runs and how hard it pushes are pure functions measured by {@code DryWashSurgeTests} without a
 *  running game. This class decides WHEN a storm is over a wash's catchment (the same {@link FlashFloodTrigger} that
 *  floods the slot canyons, behind a per-level seam), which columns are a wash or a dry river bed (RT-6b), and what the flood does to what stands in it.
 *
 *  <h2>What it does, and what it does not</h2>
 *  <ul>
 *  <li>Over a wash column, once the rule's level is over {@link DryWashSurge#SHALLOWEST}: white water (SPLASH) on wash
 *      columns within {@link DryWashSurge#SPLASH_REACH} blocks of a player, and the roar ({@link SoundEvents#WEATHER_RAIN}
 *      at pitch {@link DryWashSurge#ROAR_PITCH}) heard from {@link DryWashSurge#HEARD} blocks off, so a player on the
 *      pavement hears the wash fill before the water reaches them.</li>
 *  <li>Anything alive standing in the sheet is carried down the wash, {@link DryWashSurge#PUSH_PER_DEPTH} a block of depth
 *      and at most {@link DryWashSurge#PUSH_MAX}. Creative and flying players and spectators are left alone, and
 *      {@link FloodToggles#pushEnabled} turns the push off (the roar and the spray stay). Nothing drowns: the sheet is a
 *      block deep at the most.</li>
 *  <li>PLACES NO BLOCK. Like the slot canyon's surge, the flood is represented as what it does, not as water blocks a
 *      graded floor could not hold; a storm leaves the wash exactly as it found it.</li>
 *  </ul>
 *
 *  COST. A pass is every {@link #EVERY} ticks per player, and a player who is not near stony desert costs one 25-cell
 *  lookup. Spray, roar and push are only worked out while a flood is actually up. */
public final class DryWashFlood {
    private DryWashFlood() {}

    /** Ticks between passes. */
    public static final int EVERY=5;
    /** Blocks either side of a player the push is felt over (the box of living things), and the spray samples a pass. */
    public static final int REACH=28,SPRAY_SAMPLES=14,ROAR_SAMPLES=12;

    /** The storm over one wash's catchment and its peak rate in mm a tick (what the depth is read from). */
    public record WashStorm(FlashFloodTrigger.Storm storm,double rate) {
        public static WashStorm none(long now,boolean timed) {return new WashStorm(FlashFloodTrigger.Storm.none(now,timed),0);}
    }

    /** The seam between this class and whatever says where it rains: the storm over the catchment of a column. {@code now}
     *  is in the clock the implementation reads (server ticks for the legacy one, weather ticks for a ledger one). The
     *  storm belongs to the CATCHMENT and is derived on every pass, so a player who walks into a wash mid-storm reads the
     *  same answer as one who was there all along. */
    @FunctionalInterface public interface WashRain {
        WashStorm storm(int blockX,int blockZ,long now);
    }

    /** The catalog's answer: the mean regional rain over the 3 x 3 cells is over {@link DryWashSurge#LEGACY_RAIN}. Kept per
     *  catchment centre in memory, and answered once a tick however many players ask. */
    public static final class LegacyWashRain implements WashRain {
        private record State(FlashFloodTrigger.Storm storm,double peak,long at) {}
        private final PlanetGrid grid;
        private final DoubleBinaryOperator rainAt;
        private final Map<Integer,State> states=new HashMap<>();
        public LegacyWashRain(PlanetGrid grid,DoubleBinaryOperator rainAt) {this.grid=grid;this.rainAt=rainAt;}
        @Override public synchronized WashStorm storm(int bx,int bz,long now) {
            int key=grid.cellAt(bx,bz);
            var was=states.get(key);
            if(was!=null&&was.at==now) return new WashStorm(was.storm,was.peak);
            int[] cells=DryWashSurge.catchment(grid,bx,bz);
            double sum=0;
            for(int c:cells) {
                double[] at=grid.block(grid.face(c),grid.x(c),grid.z(c));
                sum+=rainAt.applyAsDouble(at[0],at[1]);
            }
            double intensity=cells.length==0?0:sum/cells.length;
            boolean raining=intensity>DryWashSurge.LEGACY_RAIN;
            double rate=DryWashSurge.legacyRate(intensity);
            FlashFloodTrigger.Storm is;double peak;
            var before=was==null?null:was.storm;
            if(before==null||!before.exists()) {
                is=raining?new FlashFloodTrigger.Storm(true,true,now,now,now,true):FlashFloodTrigger.Storm.none(now,true);
                peak=raining?rate:0;
            } else if(raining&&!before.raining()) {
                is=new FlashFloodTrigger.Storm(true,true,now,now,now,true);peak=rate;
            } else if(!raining&&before.raining()) {
                is=new FlashFloodTrigger.Storm(true,false,before.began(),now,now,true);peak=was.peak;
            } else {
                is=new FlashFloodTrigger.Storm(true,before.raining(),before.began(),before.stopped(),now,true);
                peak=before.raining()?Math.max(was.peak,rate):was.peak;
            }
            if(states.size()>256) states.values().removeIf(s->!s.storm.exists()||(!s.storm.raining()&&now-s.storm.stopped()>FlashFloodTrigger.RING_TICKS));
            states.put(key,new State(is,peak,now));
            return new WashStorm(is,peak);
        }
    }

    /** The ledger-backed seam: the 3 x 3 cells' ring through a {@link SlotCanyonFlood.RingCatchmentRain.Source} that P3-11
     *  backs with the router's ledger view, the storm derived from {@link FlashFloodTrigger}. A cube has no single face to
     *  wrap on and the ledger refuses it: no storm there. */
    public static final class RingWashRain implements WashRain {
        private final PlanetGrid grid;
        private final PlanetConfig config;
        private final SlotCanyonFlood.RingCatchmentRain.Source source;
        public RingWashRain(PlanetGrid grid,PlanetConfig config,SlotCanyonFlood.RingCatchmentRain.Source source) {
            this.grid=grid;this.config=config;this.source=source;
        }
        /** The cells a column's trigger reads (and the router manager watches). */
        public int[] cells(double blockX,double blockZ) {
            return config.topology()==PlanetConfig.Topology.CUBE?new int[0]:DryWashSurge.catchment(grid,blockX,blockZ);
        }
        @Override public WashStorm storm(int bx,int bz,long now) {
            int[] cells=cells(bx,bz);
            if(cells.length==0) return WashStorm.none(now,false);
            var steps=source.steps(cells,now);
            var timed=FlashFloodTrigger.evaluate(steps,now);
            if(timed!=null) return new WashStorm(timed,timed.exists()?DryWashSurge.peakRate(steps,timed.began(),now):0);
            double[] slice=source.slice(cells,now);
            if(slice==null||slice.length<3) return WashStorm.none(now,false);
            var uniform=FlashFloodTrigger.uniform(slice[0],(long)slice[1],(long)slice[2],now);
            long span=(long)slice[2]-(long)slice[1];
            return new WashStorm(uniform,uniform.exists()&&span>0?slice[0]/span:0);
        }
    }

    private static final Map<ServerLevel,WashRain> LEGACY=new WeakHashMap<>();
    private static volatile Function<ServerLevel,WashRain> ledgerRain=level->null;
    /** Installs the ledger-backed rain (P3-11 binds the router here). The function returns null for a level that is not in
     *  LEDGER mode; every such level, and every level while nothing is bound, uses the legacy seam. */
    public static void bindLedgerRain(Function<ServerLevel,WashRain> binding) {
        ledgerRain=binding==null?level->null:binding;
    }
    /** The seam in force for a level: the ledger one when the binding supplies it, else the legacy one. */
    static WashRain washRain(ServerLevel level,PlanetGrid grid) {
        return choose(ledgerRain,level,()->LEGACY.computeIfAbsent(level,l->
                new LegacyWashRain(grid,SlotCanyonFlood.weakRain(l,RegionalWeatherService::rainAt))));
    }
    /** The ledger binding of {@link #bindLedgerRain} (P3-11): the 3 x 3 cells' ring over the router's closed slices. The
     *  register loop passes server ticks, so the ring reads the processed weather tick instead. Null on every level that
     *  is not in LEDGER mode, which keeps the legacy seam. */
    static WashRain ledgerWash(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return null;
        var clock=WeatherClockService.observe(level);
        if(!RegionalWeatherService.ledgerLevel(level,clock)) return null;
        var model=generator.model();
        var ring=new RingWashRain(model.grid,model.config,
                new SlotCanyonFlood.RouterRingSource(PrecipitationRouterService.router(level)));
        return (bx,bz,serverTick)->ring.storm(bx,bz,WeatherClockService.observe(level).processedWeatherTick());
    }

    /** Pure choice, for the tests: the ledger answer when there is one, otherwise the legacy supplier's. */
    static WashRain choose(Function<ServerLevel,WashRain> ledger,ServerLevel level,Supplier<WashRain> legacy) {
        WashRain chosen=ledger.apply(level);
        return chosen!=null?chosen:legacy.get();
    }

    /** Whether the column is the floor of a dry wash: stony desert there, and the wash network crossing it. Exactly the
     *  test the generator lays the wash by ({@code StonyDesertBlocks}), so the flood runs where the cut is. */
    public static boolean isWash(PlanetModel model,StonyDesert desert,int bx,int bz) {
        if(!desert.reaches(bx,bz)) return false;
        double w=desert.weight(model.column(bx,bz),bx,bz);
        return w>0&&desert.cover(bx+.5,bz+.5,w)==StonyDesert.Cover.WASH;
    }

    /** Only the established stony-desert wash network supplies a flash-flood floor. */
    public static boolean floods(PlanetModel model,StonyDesert desert,int bx,int bz) {
        return isWash(model,desert,bx,bz);
    }

    /** A wash follows its heightmap gradient; river reaches no longer supply a separate dry-bed flood route. */
    static double[] flowOver(PlanetModel model,int bx,int bz,java.util.function.Supplier<double[]> gradient) {
        return gradient.get();
    }

    /** The cheap gate of a pass: stony desert within two cells. */
    static boolean mayFlood(PlanetModel model,StonyDesert desert,double bx,double bz) {
        return desert.reaches(bx,bz);
    }

    public static void register() {
        bindLedgerRain(DryWashFlood::ledgerWash);
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            if(tick%EVERY!=0) return;
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||!(player.level() instanceof ServerLevel level)) continue;
                if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) continue;
                var model=generator.model();
                var desert=StonyDesert.of(model);
                // The gate: stony desert within two cells, or a dry river within one. A planet's other million columns cost nothing.
                if(!mayFlood(model,desert,player.getBlockX(),player.getBlockZ())) continue;
                pass(level,model,desert,player,tick);
            }
        });
    }

    /** One pass for one player: roar, spray, and the push on what stands in a flooding wash near them. */
    private static void pass(ServerLevel level,PlanetModel model,StonyDesert desert,ServerPlayer player,int tick) {
        var rain=washRain(level,model.grid);
        // The level over a catchment, worked out once a pass for each catchment centre it is asked about.
        Map<Integer,Double> levels=new HashMap<>();
        var levelAt=new LevelAt(rain,model.grid,tick,levels);
        int px=player.getBlockX(),pz=player.getBlockZ();
        var random=level.getRandom();
        // The roar: the nearest flooding wash column within earshot, sampled.
        double nearest=Double.MAX_VALUE,roarLevel=0;
        for(int n=0;n<ROAR_SAMPLES;n++) {
            int bx=px+random.nextInt(2*(int)DryWashSurge.HEARD+1)-(int)DryWashSurge.HEARD,bz=pz+random.nextInt(2*(int)DryWashSurge.HEARD+1)-(int)DryWashSurge.HEARD;
            double d=Math.hypot(bx-px,bz-pz);
            if(d>=nearest||d>=DryWashSurge.HEARD) continue;
            double lv=levelAt.at(bx,bz);
            if(lv<DryWashSurge.SHALLOWEST||!floods(model,desert,bx,bz)) continue;
            nearest=d;roarLevel=lv;
        }
        float volume=DryWashSurge.roar(roarLevel,nearest);
        if(volume>0) level.playSound(null,player.blockPosition(),SoundEvents.WEATHER_RAIN,SoundSource.WEATHER,volume,(float)DryWashSurge.ROAR_PITCH);
        double flat=levelAt.at(px,pz);
        if(flat<DryWashSurge.SHALLOWEST&&volume<=0) return;
        // The spray: wash columns within SPLASH_REACH of the player.
        int reach=(int)DryWashSurge.SPLASH_REACH;
        for(int n=0;n<SPRAY_SAMPLES;n++) {
            int bx=px+random.nextInt(2*reach+1)-reach,bz=pz+random.nextInt(2*reach+1)-reach;
            if(Math.hypot(bx-px,bz-pz)>DryWashSurge.SPLASH_REACH) continue;
            double lv=levelAt.at(bx,bz);
            if(lv<DryWashSurge.SHALLOWEST||!floods(model,desert,bx,bz)||!level.hasChunk(bx>>4,bz>>4)) continue;
            double top=floorY(level,bx,bz)+lv;
            level.sendParticles(ParticleTypes.SPLASH,bx+.5,top,bz+.5,5,.3,.05,.3,.1);
        }
        if(!FloodToggles.pushEnabled(level)) return;
        var box=new AABB(px-REACH,player.getY()-8,pz-REACH,px+REACH+1,player.getY()+8,pz+REACH+1);
        for(var living:level.getEntitiesOfClass(LivingEntity.class,box,e->e.isAlive())) {
            int bx=living.getBlockX(),bz=living.getBlockZ();
            double lv=levelAt.at(bx,bz);
            if(lv<DryWashSurge.SHALLOWEST||!level.hasChunk(bx>>4,bz>>4)) continue;
            boolean exempt=living.isSpectator()||living instanceof ServerPlayer p&&(p.getAbilities().flying||p.isCreative());
            double floor=floorY(level,bx,bz);
            double[] flow=flowOver(model,bx,bz,()->DryWashSurge.downhill((x,z)->heightAt(level,(int)x,(int)z),bx,bz));
            var push=DryWashSurge.carry(floods(model,desert,bx,bz),exempt,floor+lv,living.getY(),lv,flow);
            if(push==null) continue;
            living.push(push[0],0,push[1]);
            if(living instanceof ServerPlayer) living.syncVelocity=true;
        }
    }

    /** The level over the catchment of a column at this pass, remembered per catchment centre for the pass. */
    private static final class LevelAt {
        private final WashRain rain;private final PlanetGrid grid;private final int tick;private final Map<Integer,Double> memo;
        LevelAt(WashRain rain,PlanetGrid grid,int tick,Map<Integer,Double> memo) {this.rain=rain;this.grid=grid;this.tick=tick;this.memo=memo;}
        double at(int bx,int bz) {
            return memo.computeIfAbsent(grid.cellAt(bx,bz),cell->{
                var w=rain.storm(bx,bz,tick);
                var s=w.storm();
                return s.exists()?DryWashSurge.level(w.rate(),s.age(),s.raining(),s.since()):0.0;
            });
        }
    }

    /** The first free Y over the column's ground, or the sea-level-ish minimum when its chunk is not loaded (a NaN to the
     *  gradient rule). */
    static double heightAt(ServerLevel level,int x,int z) {
        if(!level.hasChunk(x>>4,z>>4)) return Double.NaN;
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
    }
    private static double floorY(ServerLevel level,int x,int z) {
        double h=heightAt(level,x,z);
        return Double.isNaN(h)?level.getMinY():h;
    }
}
