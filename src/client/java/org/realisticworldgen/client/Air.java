package org.realisticworldgen.client;

import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.TiankengContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** R367-R378. The one place that decides what is in the air round the player, and how much of it there may be.
 *
 *  Every atmosphere effect in this mod is a client effect that costs the server nothing, and every one of them needs the
 *  same handful of answers before it can decide anything: where the player is standing, what biome is round them, whether
 *  the sky is over their head, where the sun is, how hard it is raining, how cold it is, what the wind is doing and what
 *  time of the year it is. Read separately, those answers cost one scan each, per effect, per tick, and twenty effects
 *  scanning for themselves is exactly the per-frame cost the shared standard above R367 forbids. So they are read ONCE, by
 *  this class, into a {@link State} that every effect is handed; an effect that is not live for that state costs one
 *  predicate call and nothing else.
 *
 *  THE BUDGET. The tick has a fixed number of particles to spend, {@link #BUDGET} at the player's full particle setting and
 *  less at the reduced ones, and the effects bid for it. Each live effect says how many particles it WANTS this tick
 *  ({@link AirEffect#want}); if the bids come to more than the budget, every bid is multiplied by the same fraction, so
 *  a storm over a bog at dusk thins every effect together rather than letting whichever effect ticks first take the lot and
 *  the rest show nothing. A bid is a real number and the fraction of a particle left over is spent as a probability, so an
 *  effect squeezed down to a third of a particle a tick still shows one every three seconds instead of popping off
 *  altogether. No single effect may bid more than {@link AirEffect#cap} of the tick, so nothing can starve the others.
 *
 *  DISTANCE. {@link #fade} is the one curve all of them use: full inside a near radius, out at a far one, smooth between,
 *  so an effect thins with distance instead of ending at a circle. {@link #inSight} drops anything behind the player, which
 *  is most of a sphere's worth of particles for nothing, keeping only what is close enough to be seen by turning round.
 *
 *  WHAT IT REFUSES TO DO. Nothing here touches the server, nothing here is an entity or a block entity, nothing here
 *  writes to the world, and nothing here is the only way to see a hazard: an effect says what is happening, and what
 *  happens to a player is decided elsewhere by the blocks. */
public final class Air {
    private Air() {}
    /** Particles a tick, all atmosphere effects together, at each of the game's three particle settings. */
    static final int BUDGET=220,BUDGET_DECREASED=90,BUDGET_MINIMAL=20;
    /** Ticks between one survey of the country round the player and the next: the biome reads and the wind. */
    static final int SURVEY=20;
    /** How far the survey looks for one of the mod's biomes. Big enough that a bog or a bay is found before the player is
     *  standing in it, so an effect fades in as they walk up rather than switching on at the border. */
    static final int SURVEY_RADIUS=72;
    /** How far the shared list of living things reaches, how many of them it keeps, and how often it is rebuilt. Breath
     *  in the cold, footfalls and everything an animal throws all want the same list, and one box query every half
     *  second for all of them is the whole cost of it. */
    static final int LIVING_RADIUS=36,LIVING_MAX=40,LIVING_GATE=10;
    /** The peat bog's key. Every other biome this mod adds has a constant in the class that registers its content; the
     *  bog's has never needed one, so it is named here rather than reaching into a data file by string twice. */
    public static final ResourceKey<Biome> PEAT_BOG=ResourceKey.create(net.minecraft.core.registries.Registries.BIOME,
            net.minecraft.resources.Identifier.fromNamespaceAndPath(org.realisticworldgen.fabric.RealisticWorldgen.ID,"peat_bog"));
    /** The mod's biomes the survey reports on. Kept to the ones an atmosphere effect actually asks about, since each is a
     *  biome read a second. */
    static final List<ResourceKey<Biome>> WATCHED=List.of(
            WorldgenContent.BIOLUMINESCENT_BAY_BIOME,WorldgenContent.HOT_SPRINGS_BIOME,WorldgenContent.SULFUR_FLATS_BIOME,
            WorldgenContent.MUD_VOLCANOES_BIOME,WorldgenContent.SALT_CAVES_BIOME,WorldgenContent.CRYSTAL_CAVES_BIOME,
            WorldgenContent.LAVA_TUBES_BIOME,WorldgenContent.SODA_LAKES_BIOME,
            WorldgenContent.NATRON_LAKES_BIOME,WorldgenContent.PATTERNED_GROUND_BIOME,
            WorldgenContent.TRAVERTINE_TERRACES_BIOME,WorldgenContent.HYDROTHERMAL_VENTS_BIOME,WorldgenContent.BRINE_POOL_BIOME,
            TiankengContent.TIANKENG_BIOME,PEAT_BOG,
            org.realisticworldgen.fabric.KelpForestContent.KELP_FOREST_BIOME,
            org.realisticworldgen.fabric.GeyserContent.GEYSER_BASINS_BIOME,
            org.realisticworldgen.fabric.LimnicGas.LIMNIC_GAS_BIOME,
            // VO-9: the volcano and caldera biomes, which VolcanicHaze scans for fumaroles at a quick pace.
            org.realisticworldgen.fabric.VolcanoContent.VOLCANO_BIOME,org.realisticworldgen.fabric.VolcanoContent.CALDERA_BIOME,
            org.realisticworldgen.fabric.VolcanoContent.CRATER_LAKE_BIOME,
            // R372's second sweep: the biomes that landed after the first one and were silent, each of which now has a
            // one-shot in BiomeVoices that has to be able to ask whether it is anywhere near.
            WorldgenContent.SLOT_CANYON_BIOME,WorldgenContent.SALAR_BIOME,
            org.realisticworldgen.fabric.TowerKarstContent.TOWER_KARST_BIOME,
            org.realisticworldgen.fabric.TowerKarstContent.DROWNED_TOWER_KARST_BIOME,
            org.realisticworldgen.fabric.ParamoContent.PARAMO_BIOME,
            // R377, R388. The fog coast's two biomes, which are the model's other written mark of cold upwelling water.
            org.realisticworldgen.fabric.AtacamaContent.HYPERARID_DESERT_BIOME,
            org.realisticworldgen.fabric.AtacamaContent.LOMAS_BIOME,
            // R392: the fynbos, which VeldFire sweeps for a burning patch only when one is within reach.
            org.realisticworldgen.fabric.FynbosContent.FYNBOS_BIOME,
            net.minecraft.world.level.biome.Biomes.DAPPLED_FOREST);

    /** Ticks between any two ambient voices, whichever effect raises them. */
    static final int VOICE_GAP=50;
    /** Ticks between two weather voices -- drips off the wood, rustle off the canopy. Short, because they are the weather
     *  itself and not its ambience: a drip that waits fifty ticks behind a bird is a drip that did not happen. */
    static final int WEATHER_VOICE_GAP=6;
    /** What {@link State#waterSurface} answers for a column that is not water. */
    public static final double DRY=Double.NEGATIVE_INFINITY;
    /** How far from the camera the game draws a particle asked for in the ordinary way, in blocks. Past this it drops
     *  it in silence, which is why {@link #draw} exists and why nothing in this lane calls {@code addParticle} itself. */
    public static final double CULL=32;
    /** The shared gates. Ambient voices (birds, biome calls, the wood's own calls) share one; weather voices have their own,
     *  so the two never hold each other back. Thunder resets only the ambient one. */
    private static final VoiceGate AMBIENT_GATE=new VoiceGate(VOICE_GAP),WEATHER_GATE=new VoiceGate(WEATHER_VOICE_GAP);
    private static final List<AirEffect> EFFECTS=new ArrayList<>();
    private static final State STATE=new State();
    private static final double[] BIDS=new double[64];
    /** Latest client atmosphere sample for bounded renderers that submit once per frame rather than once per tick. */
    static State current(){return STATE.level==Minecraft.getInstance().level?STATE:null;}

    /** Every effect, in the order it was installed. Order decides nothing but the order bids are paid out in. */
    public static void install(AirEffect... effects) {
        for(var effect:effects) EFFECTS.add(effect);
        if(EFFECTS.size()>BIDS.length) throw new IllegalStateException("More atmosphere effects than the bid table holds");
    }

    public static void tick(ClientLevel level) {
        // The live atmosphere feeds this tick (the state read, the voices, the emitters): guard it in atmosphere authority only,
        // so an exception there switches the atmosphere off for the session instead of crashing the client.
        if(AtmosphereFacade.active(level)) ClientAtmosphereGuard.run("Air.tick",()->tickBody(level));
        else tickBody(level);
    }

    private static void tickBody(ClientLevel level) {
        var minecraft=Minecraft.getInstance();
        var player=minecraft.player;
        if(player==null||player.level()!=level||EFFECTS.isEmpty()) return;
        // The player's own particle setting is the first word on how much of this there may be, and MINIMAL means almost
        // none of it: the setting exists because a player asked for fewer particles, and an atmosphere that ignored it
        // would be the mod arguing with them.
        var status=minecraft.options.particles().get();
        var state=STATE;
        state.read(level,player,status);
        // Voices first, and outside the budget entirely: a player who turned particles down did not ask for silence.
        for(int i=0;i<EFFECTS.size();i++) EFFECTS.get(i).voice(state);
        // R367, R377. The air itself, which is not a particle and so is not in the budget at all: the light going flat
        // and green ahead of a storm, and the inside of a sea fog. Raised here, with the voices and BEFORE the budget,
        // for the same reason the voices are: the two early returns below are about having no particles to spend, and
        // a player who turned particles down did not ask for the weather to stop happening. The one field it reads
        // that an effect writes -- the bank's depth, from WaterAir's own survey -- is therefore a tick old, which is a
        // twentieth of a second on a bank that takes four seconds to close in.
        WeatherVisuals.current().wind(state.windX, state.windZ, state.rain);
        AirSky.tick(state);
        WispRenderer.tick(state);
        if(state.budget<=0) return;
        double total=0;
        for(int i=0;i<EFFECTS.size();i++) {
            double want=Math.max(0,Math.min(EFFECTS.get(i).cap(),EFFECTS.get(i).want(state)));
            BIDS[i]=want;total+=want;
        }
        if(total<=0) return;
        // Degrade by thinning, never by popping: one fraction over all of them, so the storm that overruns the budget
        // takes a little off everything rather than silencing whatever bid last.
        double scale=total>state.budget?state.budget/total:1;
        for(int i=0;i<EFFECTS.size();i++) if(BIDS[i]>0) EFFECTS.get(i).emit(state,BIDS[i]*scale);
    }

    /** Say something, once, where its cause is.
     *
     *  R372 asks that the mod's sounds never stack into noise, and one line does most of that work: no two atmosphere
     *  voices may be raised within {@link #VOICE_GAP} ticks of each other, whatever is asking. On top of that each voice
     *  keeps its own long gap, so what a player hears over a minute is a handful of separated sounds rather than a
     *  chorus. The channel is AMBIENT, so the player's own volume sliders decide the rest, and the sound is local: the
     *  server is never told and never asked. Weather voices (drips, rustle) pass {@link #speakWeather} instead, on their
     *  own gate, so a bird never holds back the rain that is falling on the same player. */
    public static boolean speak(State state,String sound,double x,double y,double z,float volume,float pitch) {
        return speak(state,org.realisticworldgen.fabric.AtmosphereContent.sound(sound).value(),x,y,z,volume,pitch);
    }
    /** The same shared atmosphere voice gate for an established vanilla sound. */
    public static boolean speak(State state,net.minecraft.sounds.SoundEvent sound,double x,double y,double z,float volume,float pitch) {
        return sayThrough(AMBIENT_GATE,state,sound,x,y,z,volume,pitch);
    }

    /** Say something weather makes -- a drip off the wood, the canopy rustling -- through the weather gate, which has its
     *  own short gap and is not held back by birds, biome calls or the thunder that resets the ambient one. */
    public static boolean speakWeather(State state,String sound,double x,double y,double z,float volume,float pitch) {
        return speakWeather(state,org.realisticworldgen.fabric.AtmosphereContent.sound(sound).value(),x,y,z,volume,pitch);
    }
    /** The same weather gate for an established vanilla sound. */
    public static boolean speakWeather(State state,net.minecraft.sounds.SoundEvent sound,double x,double y,double z,float volume,float pitch) {
        return sayThrough(WEATHER_GATE,state,sound,x,y,z,volume,pitch);
    }

    private static boolean sayThrough(VoiceGate gate,State state,net.minecraft.sounds.SoundEvent sound,double x,double y,double z,
                                      float volume,float pitch) {
        if(!gate.open(state.time)) return false;
        gate.mark(state.time);
        state.level.playLocalSound(x,y,z,sound,
                net.minecraft.sounds.SoundSource.AMBIENT,volume,pitch,false);
        return true;
    }

    /** R367. Say something that CANNOT be refused, and reset the gap behind it.
     *
     *  {@link #speak} exists so that nothing in this lane ever stacks into noise, and it is right for every ambient
     *  voice there is: a bog bird that loses its turn to a geyser has lost nothing a player could name. Thunder is the
     *  one sound in the mod that is not ambient. It is the ANSWER TO A FLASH THE PLAYER HAS ALREADY SEEN, and the gap
     *  between the two is the only measurement of distance the game offers -- so a roll swallowed by a two-second
     *  courtesy gap is not a missing sound, it is a lie about how far away the storm is, told to a player who was
     *  counting. So thunder goes through regardless, and pushes the gap forward behind it so nothing else piles on
     *  top of the one sound in the world that wants a silence after it.
     *
     *  Nothing else in this lane may use this, and the gap it sets is what keeps that honest: a second insistent voice
     *  would still have to get past the first one's silence. */
    public static void insist(State state,String sound,double x,double y,double z,float volume,float pitch) {
        insist(state,org.realisticworldgen.fabric.AtmosphereContent.sound(sound).value(),x,y,z,volume,pitch);
    }
    /** R367, F3. {@link #insist} for an established vanilla sound: a close clap layers the game's own recorded crack
     *  under this lane's roll, at the same place and the same tick. Reserved for {@link Thunder}: any other effect that
     *  reaches for it would bypass the voice gate and the silence rule that the insistent overload above sets. */
    public static void insist(State state,net.minecraft.sounds.SoundEvent event,double x,double y,double z,float volume,float pitch) {
        // Resets the ambient gate only: thunder does not hold back the weather voices that are the storm itself.
        AMBIENT_GATE.mark(state.time);
        // F3. Thunder is played through the sound manager with no distance attenuation: the volume is the loudness that
        // Thunder chose, not a number the game then divides by distance. The position is kept, so the roll still pans
        // to the quarter of the sky it comes from. The sound's own random source is separate from the level's, as the
        // game's own local sounds are.
        Minecraft.getInstance().getSoundManager().play(new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                event.location(),net.minecraft.sounds.SoundSource.WEATHER,volume,pitch,
                net.minecraft.util.RandomSource.create(state.random.nextLong()),false,0,
                net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE,x,y,z,false));
    }

    /** A bid of {@code share} particles turned into a whole number: the fraction left over is spent as a chance, so an
     *  effect thinned to a third of a particle a tick shows one every third tick instead of nothing at all. The
     *  arithmetic itself lives in {@link AirBudget}, which can be loaded and checked outside the game. */
    public static int count(State state,double share) {return AirBudget.count(state.random,share);}

    /** R399. Draw one particle where the effect asked for it, INCLUDING FURTHER OFF THAN THE GAME WILL ON ITS OWN.
     *
     *  {@code ClientLevel.addParticle} throws away, in silence and without a log line, anything asked for more than
     *  {@link #CULL} blocks from the camera. Nothing in the call says so and nothing in the game reports it, and the
     *  cost of not knowing it was the whole far half of this lane: R367's rain curtain stands a hundred and fifty
     *  blocks upwind so a storm can be watched coming, R368's bow stands between fifty and a hundred and ten, R368's
     *  aurora at a hundred and fifty, R377's skein at ninety, R367's dust devil at up to ninety-five, R375's slide
     *  cloud at up to a hundred and fifty, and every one of those particles was being computed, bid for out of the
     *  budget, and dropped on the floor. Every one of those effects has been in the game for days and NONE of them had
     *  ever been seen; the offline previews drew the geometry, which was right, and the geometry was never the
     *  question.
     *
     *  There is exactly one way past it: the {@code overrideLimiter} flag on the longer {@code addParticle}, which the
     *  game itself uses for the particles it means to be seen across a valley. Taking it also skips the game's own
     *  answer to the player's particle setting, so that answer is made here instead and made the SAME way the game
     *  makes it -- nothing at MINIMAL, and one in three dropped at DECREASED -- so a player who turned particles down
     *  is told the same thing by this mod as by the game.
     *
     *  Inside the cull radius this is {@code level.addParticle} and nothing else: the near half of the lane, which
     *  players have already seen and judged, is not touched by any of this. */
    public static void draw(State state,net.minecraft.core.particles.ParticleOptions type,
                            double x,double y,double z,double dx,double dy,double dz) {
        var camera=Minecraft.getInstance().gameRenderer.mainCamera();
        double d2=camera.isInitialized()?camera.position().distanceToSqr(x,y,z):state.distanceSqr(x,y,z);
        if(d2<=CULL*CULL) {state.level.addParticle(type,x,y,z,dx,dy,dz);return;}
        // The game's own reading of the player's setting, made here because taking the override skips the game's.
        if(state.particles==ParticleStatus.MINIMAL) return;
        if(state.particles==ParticleStatus.DECREASED&&state.random.nextInt(3)==0) return;
        state.level.addParticle(type,true,false,x,y,z,dx,dy,dz);
    }
    /** One curve for every effect's distance falloff: 1 within {@code near}, 0 beyond {@code far}, smooth between. */
    public static double fade(double distance,double near,double far) {return AirBudget.fade(distance,near,far);}
    /** Whether a point is worth drawing at all: in front of the camera, or close enough that turning round would find it.
     *  A sphere of particles round a player is mostly behind them, and drawing that half is half the budget for nothing. */
    public static boolean inSight(State state,double x,double y,double z) {
        double dx=x-state.x,dy=y-state.y,dz=z-state.z,d2=dx*dx+dy*dy+dz*dz;
        if(d2<64) return true;
        var camera=Minecraft.getInstance().gameRenderer.mainCamera();
        if(!camera.isInitialized()) return true;
        var forward=camera.forwardVector();
        // A generous cone, not the frustum: a particle a little outside the screen must already exist when the player
        // turns their head to it, or every turn would show the air filling up.
        return (dx*forward.x()+dy*forward.y()+dz*forward.z())/Math.sqrt(d2)>-.35;
    }

    /** Per-emitter clock. A level can change at the same tick, and the same level can rewind. */
    static final class SurveyClock {
        private long epoch,lastTick=Long.MIN_VALUE;

        boolean changed(State s) {
            boolean reset=epoch!=s.levelEpoch||s.time<lastTick;
            epoch=s.levelEpoch;lastTick=s.time;
            return reset;
        }
    }

    /** What the client can read where the player is standing, read once a tick and handed to every effect.
     *
     *  Rebuilt in place rather than allocated, because it is rebuilt twenty times a second forever. */
    public static final class State {
        public ClientLevel level;
        public LocalPlayer player;
        /** The player's eyes, which is where every distance and every sight test is measured from. */
        public double x,y,z;
        public long time;
        /** Ticks on the world's day clock; {@code timeOfDay} is where that sits in the 24000-tick day. */
        public long dayTime;public int timeOfDay;
        /** Visible rain/snow and thunder, 0 to 1. Local packet state may replace rain/snow; globalRain retains the
         * client's vanilla level so local effects never duplicate vanilla precipitation. */
        public float rain,snow,thunder,globalRain;
        /** Whether precipitation and wind came from the server's bounded local model sample this tick. */
        public boolean localWeather;
        /** R367. Where the world is in a storm's ARRIVAL: +1 while the rain level is climbing and a front is coming
         *  on, -1 while it is falling and one is going away, decaying toward 0 in between. See {@link AirStorm#front}.
         *
         *  It is read here rather than by the curtain that needs it most, because three separate effects were about to
         *  keep three copies of the same one-line memory of last tick's rain and disagree about it by a tick: the
         *  curtain stands on it, the wind gusts ahead of it, the light goes flat under it and the thunder is timed off
         *  it. One number, read once, and they cannot drift. */
        public double front;
        /** R367. Where the front itself stands: the point the curtain is drawn at, the gust is blowing off and the
         *  thunder is rolling from, and how far away it is. Upwind of the player while a storm is coming in and
         *  downwind while it walks away, at {@link AirStorm#range} blocks. */
        public double frontX,frontZ,frontRange;
        /** R377. How deep in a coastal fog bank the player is standing, 0 to 1, written by {@link WaterAir} from the
         *  columns it has already surveyed and read by {@link AirSky} to fog the air for real. */
        public double seaFog;
        private float wasRain;
        /** F20. The smoothed rain a local storm's front is read from, the rain level it last turned at, and the side of the
         *  player the front stands on. -1 marks a smoothed value that has not been started yet. */
        private double frontSmooth=-1,frontHold,frontSide=-1;
        /** How dark the sky has gone: 0 in daylight, 1 at full night, and the whole of dusk in between. */
        public float night;
        /** The unit vector toward the sun, from the game's own sun angle, so a shaft and a bow stand where the sun that
         *  is drawn in the sky actually is, at whatever hour and on whatever timeline the dimension runs. */
        public double sunX,sunY,sunZ;
        public boolean sunUp;
        /** The biome the player is standing in, and its temperature: the only climate the client has. */
        public Holder<Biome> biome;
        public float temperature;
        public boolean freezing;
        /** Nothing between the player and the sky. */
        public boolean skyOpen;
        public boolean underwater,underground;
        /** The planet's own three-cell wind where the player stands, in blocks a tick, and the direction it blows. */
        public double windX,windZ,wind;
        /** Where the year stands, 0 to 1 from the turn of spring. See {@link AirWind#season}. */
        public float season;
        public ParticleStatus particles;
        boolean cloudsOff;
        public RandomSource random;
        public final BlockPos.MutableBlockPos scratch=new BlockPos.MutableBlockPos();
        public int budget;
        /** Every living thing within {@link #LIVING_RADIUS} of the player, nearest first, the player included, rebuilt
         *  every {@link #LIVING_GATE} ticks. Shared, because an effect that asked for its own would ask for this one. */
        public final List<LivingEntity> living=new ArrayList<>();
        /** Everything at all within the same reach, the player included: boats and dropped items stir a bay's water and
         *  leave a wake in it exactly as a swimmer does, and they are not living things. */
        public final List<Entity> entities=new ArrayList<>();
        private final Set<ResourceKey<Biome>> near=new HashSet<>();
        private int gate,livingGate;
        /** Lets emitters invalidate timers without retaining a previous ClientLevel. */
        long levelEpoch;
        private long lastTick=Long.MIN_VALUE;

        /** A portal can change levels without disconnecting. Clear the last survey before voices and sky read it.
         *  WaterAir and WindAir publish the next bank and wall later in this tick. */
        void beginLevel(Object previous,Object current) {
            if(AirSky.needsLevelReset(previous,current)||time<lastTick) {
                levelEpoch++;
                AirSky.forget();
                seaFog=0;
                front=frontX=frontZ=frontRange=0;
                frontSmooth=frontSide=-1;frontHold=0;wasRain=-1;
                gate=livingGate=0;
            }
            lastTick=time;
        }

        boolean skipCloudParticles() {return cloudsOff||particles==ParticleStatus.MINIMAL;}

        void skyOptions(ParticleStatus status,CloudStatus clouds) {
            boolean hidden=skipCloudParticles();
            particles=status;
            cloudsOff=clouds==CloudStatus.OFF;
            // A disabled survey no longer visits current() to drop the previous camera mask.
            if(!hidden&&skipCloudParticles()) ShadowMaskSource.forget();
        }

        void read(ClientLevel level,LocalPlayer player,ParticleStatus status) {
            time=level.getGameTime();
            beginLevel(this.level,level);
            this.level=level;this.player=player;
            skyOptions(status,Minecraft.getInstance().options.getCloudStatus());
            random=level.getRandom();
            x=player.getX();y=player.getEyeY();z=player.getZ();
            dayTime=level.getDefaultClockTime();timeOfDay=(int)Math.floorMod(dayTime,24000L);
            season=AirWind.localSeason(org.realisticworldgen.fabric.season.Seasons.tick(level),AirWind.latitude(this));
            // P2-4. In atmosphere authority the season comes from the live frame's own season phase (the weather clock).
            if(AtmosphereFacade.active(level)) {
                float live=AtmosphereFacade.season(AtmosphereView.newest(),AtmosphereView.player().weatherTick(),AirWind.latitude(this));
                if(live==live) season=live;
            }
            // The raw vanilla level, read past the local sky override, so globalRain stays vanilla's own value.
            rain=globalRain=LocalWeatherView.vanillaRainLevel(level);snow=0;thunder=level.getThunderLevel(1);
            localWeather=false;
            LocalWeatherView.applyAtmosphere(this);
            // F20. A local storm's front reads smoothed rain behind a dead-band; vanilla's keeps its own one-tick reading.
            if(localWeather) {
                if(frontSmooth<0) {frontSmooth=rain;frontHold=rain;}
                frontSmooth=AirStorm.smoothRain(frontSmooth,rain);
                front=AirStorm.localFront(front,frontSmooth,frontHold);
                if(Math.abs(frontSmooth-frontHold)>AirStorm.FRONT_BAND) frontHold=frontSmooth;
            } else {
                frontSmooth=-1;
                // Take the first rain sample after a reset as the baseline for the next tick.
                front=AirStorm.front(front,rain,wasRain<0?rain:wasRain);
            }
            wasRain=rain;
            night=level.getSkyDarken()/11F;
            AirWind.sun(this);
            underwater=player.isUnderWater();
            budget=switch(status) {case ALL->BUDGET;case DECREASED->BUDGET_DECREASED;case MINIMAL->BUDGET_MINIMAL;};
            refreshExposure();
            if(--gate<=0) {gate=SURVEY;survey();}
            if(--livingGate<=0) {livingGate=LIVING_GATE;gather();}
            LocalWeatherView.applyWind(this);
            // After the survey, because it stands on the wind the survey reads. The wind blows a storm ALONG itself,
            // so a front that is arriving lies against the wind from the player and one that is leaving lies with it.
            frontRange=AirStorm.range(rain);
            double along=Math.hypot(windX,windZ);
            // F20. The side is kept while the front is at rest: a front that has decayed to zero keeps the side it was
            // on, so the thunder's bearing does not swing round half a turn at the moment the storm finishes arriving.
            if(front!=0) frontSide=front>0?-1:1;
            double sign=frontSide;
            frontX=along>1e-9?x+windX/along*frontRange*sign:x;
            frontZ=along>1e-9?z+windZ/along*frontRange*sign:z;
        }
        /** The shared list of living things. One box query, sorted by range and cut to a cap, so a pen full of animals
         *  costs what a pair of them does. */
        private void gather() {
            living.clear();entities.clear();
            entities.addAll(level.getEntities((Entity)null,player.getBoundingBox().inflate(LIVING_RADIUS,24,LIVING_RADIUS),
                    e->!e.isSpectator()));
            entities.sort(java.util.Comparator.comparingDouble(e->e.distanceToSqr(x,y,z)));
            if(entities.size()>LIVING_MAX) entities.subList(LIVING_MAX,entities.size()).clear();
            for(var entity:entities) if(entity instanceof LivingEntity alive) living.add(alive);
        }
        // A doorway or a newly placed roof must affect this tick's voices,
        // shadows and precipitation cues, even between biome surveys.
        private void refreshExposure() {
            int bx=player.getBlockX(),bz=player.getBlockZ();
            var chunk=level.getChunkSource().getChunk(bx>>4,bz>>4,ChunkStatus.FULL,false);
            // Do not infer an open sky from a missing column during travel.
            if(chunk==null) {skyOpen=false;underground=true;return;}
            // Leaves count as shelter. Only a covered column needs a light read.
            skyOpen=openAtEye(org.realisticworldgen.fabric.Heights.free(chunk,Heightmap.Types.MOTION_BLOCKING,bx,bz));
            underground=!skyOpen&&level.getBrightness(LightLayer.SKY,scratch.set(bx,net.minecraft.util.Mth.floor(y),bz))<4;
        }
        // The water surface can be above the feet block + 1 but below the eyes, e.g. on a submerged slab.
        boolean openAtEye(int firstOpenY) {return y>=firstOpenY;}
        /** The once-a-second read of nearby biomes and wind. */
        private void survey() {
            int bx=player.getBlockX(),by=player.getBlockY(),bz=player.getBlockZ();
            near.clear();
            biome=level.getBiome(scratch.set(bx,by,bz));
            temperature=biome.value().getBaseTemperature();
            freezing=biome.value().coldEnoughToSnow(scratch.set(bx,by,bz),level.getSeaLevel());
            for(var key:WATCHED) if(biome.is(key)) near.add(key);
            for(int ring=1;ring<=2;ring++) {
                int r=ring*SURVEY_RADIUS/2;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    if((dx|dz)==0) continue;
                    var other=level.getBiome(scratch.set(bx+dx*r,by,bz+dz*r));
                    for(var key:WATCHED) if(other.is(key)) near.add(key);
                }
            }
            // P2-4. The live atmosphere owns the wind in atmosphere authority; the synthetic planet band stays out.
            if(!AtmosphereFacade.active(level)) AirWind.wind(this);
        }
        /** Whether one of the mod's biomes is within {@link #SURVEY_RADIUS} of the player. */
        public boolean nearby(ResourceKey<Biome> key) {return near.contains(key);}
        public boolean standingIn(ResourceKey<Biome> key) {return biome!=null&&biome.is(key);}
        /** R399. The top of a column, IGNORING THE CANOPY.
         *
         *  Every effect that wants to know what the ground or the water at a column is must ask this and not
         *  {@code MOTION_BLOCKING}, because above a forest {@code MOTION_BLOCKING} returns the LEAVES. That is exactly
         *  how the surf, the coast fog and the beach foam ended up drawn on tree tops: each asked a heightmap where the
         *  surface was, got the canopy, and believed it. {@code MOTION_BLOCKING_NO_LEAVES} counts blocks that stop
         *  motion and fluids, and nothing else, so a wood over a pond gives the pond. */
        public int top(int x,int z) {return org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);}

        /** R399. The y of the WATER'S OWN TOP FACE at a column, or {@link #DRY} where the column is not water.
         *
         *  Not the block under the water, not the block over it, and not the height a heightmap happened to return: the
         *  fluid's own render height, which for a full source is about seven-eighths of the way up its block and for a
         *  partly filled one is lower. An effect that draws at {@code top+1} floats above the water and one that draws
         *  at {@code top} is inside it, and both were being done before this existed. */
        public double waterSurface(int x,int z) {
            int top=top(x,z);
            var fluid=level.getFluidState(scratch.set(x,top,z));
            if(!fluid.is(FluidTags.WATER)) return DRY;
            return top+fluid.getHeight(level,scratch);
        }
        /** R399. Whether a column is water AT ALL, asked of the block and never of a biome or a heightmap. */
        public boolean wet(int x,int z) {return waterSurface(x,z)>DRY;}

        /** Whether a point is inside water, under that block's own surface. The one water test every effect shares. */
        public boolean inWater(double px,double py,double pz) {
            var pos=BlockPos.containing(px,py,pz);var fluid=level.getFluidState(pos);
            return fluid.is(FluidTags.WATER)&&py<pos.getY()+fluid.getHeight(level,pos);
        }
        public double distance(double px,double py,double pz) {
            double dx=px-x,dy=py-y,dz=pz-z;return Math.sqrt(dx*dx+dy*dy+dz*dz);
        }
        public double distanceSqr(double px,double py,double pz) {
            double dx=px-x,dy=py-y,dz=pz-z;return dx*dx+dy*dy+dz*dz;
        }
    }
}
