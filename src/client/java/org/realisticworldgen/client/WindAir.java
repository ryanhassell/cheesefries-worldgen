package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RockContent;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import java.util.ArrayList;
import java.util.List;
import org.realisticworldgen.client.wind.WispSignal;

/** R367. What the wind picks up: dust devils in hot dry basins, and loose material streaming off a crest.
 *
 *  A DUST DEVIL is not weather. It is a column of air spun up by ground so hot the air over it rises faster than it can
 *  be replaced, and it lasts a minute or two, wanders where the wind pushes it, leans as it goes and dies. So it is a
 *  SITE here rather than a particle effect: a place with a radius, a height and a life, which moves and is eventually
 *  replaced, and the dust is drawn on a helix up it -- tight at the ground and opening out with height, the way a real
 *  one stands. It is visible from a long way off, which is the point of it, so it is drawn out to {@link #FAR} blocks
 *  rather than to the short radius everything else uses. At most {@link #DEVILS} stand at once however big the basin is.
 *
 *  A CREST is the other half, and it is one rule serving two of R367's lines: on a ridge in wind, snow streams off the
 *  top as spindrift; on a dune field in wind, sand skates over the crests. Both are "a column of loose material with the
 *  ground falling away downwind of it", so the survey looks for exactly that, and what streams off is whatever the
 *  column is made of -- {@link GroundParticle} takes its colour from the block, so snow comes off white and quartz sand
 *  comes off pale without either being named here.
 *
 *  The old haboob wall geometry is retained but dormant. Dry biome plus thunder alone cannot create a physically owned
 *  dust wall: a future producer must first prove that explicit loose sediment was lifted and transported by the storm.
 *
 *  A SNOW DEVIL is the cold cousin, and it is the same code: {@link GroundParticle} takes its colour from the block, so
 *  a devil standing on snow comes out white and one on red sand comes out red, without either being named here. Only
 *  {@link #raise} knows the difference, and only because snow wants cold country where dust wants dry.
 *
 *  All of it wants wind. Under {@link #BREEZE} nothing moves at all, and that is most days. */
final class WindAir implements AirEffect {
    static final int RADIUS=34,PROBES=14,GATE=20,DEVILS=2;
    static final double FAR=110;
    /** Wind below which nothing is lifted, and the wind a crest streams best at. */
    static final double BREEZE=.020,STREAMING=.045;
    /** How long a devil lasts, in ticks, and how far off one may stand. */
    static final int SHORTEST=260,LONGEST=900;
    static final double DEVIL_NEAR=24,DEVIL_FAR=95;

    /** Dormant haboob geometry, pending a source-bound airborne sediment event. */
    static final int HABOOB_LIFE=2600;
    /** How long a commanded wall keeps rolling after its event stops being sent (the event drifts off the player long before the wall arrives). */
    static final int HABOOB_GRACE=1200;

    /** A crest with the ground falling away downwind of it. */
    private record Crest(double x,double y,double z,double drop,double windX,double windZ,boolean snow) {}
    /** Crests and devils were tuned to AirWind's particle scale (.075 at 24 m/s). Live
     *  atmosphere wind is physical blocks per tick, while fallback wind is already on that scale. */
    record ParticleWind(double x, double z, double stream) {
        static final ParticleWind CALM = new ParticleWind(0, 0, 0);

        static ParticleWind of(boolean localWeather, double x, double z) {
            double speed = Math.hypot(x, z);
            if (!(speed > 0) || !Double.isFinite(speed)) return CALM;
            if (localWeather) {
                double metres = speed * WeatherSampler.TICKS_PER_SECOND;
                double visual = AirWind.STORM * Math.min(1, metres / SurfWindAuthority.MAX_METRES_PER_SECOND);
                x *= visual / speed;
                z *= visual / speed;
                speed = visual;
            }
            return new ParticleWind(x, z, Math.clamp((speed - BREEZE) / (STREAMING - BREEZE), 0, 1));
        }

        double crestPush() { return 8 + 12 * stream; }
    }
    /** A real loaded leaf canopy which locates a restrained rustle. */
    private record Canopy(double x,double y,double z,net.minecraft.sounds.SoundEvent sound) {}
    /** A dust devil: where it stands, how big it is and when it dies. */
    private static final class Devil {double x,z,ground,radius,height,spin;long out;boolean snow;}

    /** The wall of a haboob: where its front is, which way it is going, and how long it has left. */
    private static final class Haboob {double x,z,px,pz,dx,dz,ground,strength;long out,seen;boolean commanded;}

    private float[] wallTint=DustWallLook.tint(DustWallLook.TAN[0],DustWallLook.TAN[1],DustWallLook.TAN[2]);
    private long wallTintAt=-1;

    private final List<Crest> crests=new ArrayList<>();
    private final List<Canopy> canopies=new ArrayList<>();
    private final List<Devil> devils=new ArrayList<>();
    private Haboob haboob;
    private int gate;
    private long said;
    private net.minecraft.client.multiplayer.ClientLevel surveyLevel;
    private double dry,cold,rawCue;
    private ParticleWind particles=ParticleWind.CALM;
    private boolean lifting,leafShelter;
    /** Whether the player stands under leaf canopy, for the wind wisps (they thin and slow there). Package-private. */
    private static boolean shelter;
    static boolean leafShelter() {return shelter;}
    private double commandedSand;

    @Override public String name() {return "wind-borne";}
    @Override public double cap() {return 46;}

    @Override public double want(Air.State s) {
        if(WindVisualLifecycle.levelChanged(surveyLevel,s.level)) {
            // No surveyed coordinate, canopy sound or cadence belongs to another client level. Force this level's
            // bounded survey now rather than letting an old crest stream or an old audio timestamp linger for GATE ticks.
            devils.clear();haboob=null;SandLook.clear();commandedSand=0;crests.clear();canopies.clear();bursts.clear();said=0;gate=0;
            surveyLevel=null;shelter=false;
        }
        if(s.underwater) {
            crests.clear();canopies.clear();devils.clear();haboob=null;commandedSand=0;shelter=false;
            SandLook.clear();
            return 0;
        }
        rawCue=WispSignal.cue(s.wind,s.rain,s.snow,Math.max(AirSky.bank(),AirSky.groundMist()));
        lifting=s.rain<=.15F;
        // How dry and hot the country is: what a devil needs. The biome's own precipitation is the model's aridity as
        // the ground records it, which is the same reading R367's rain shadow uses.
        dry=lifting&&s.skyOpen&&s.sunUp&&s.sunY>.22?Math.clamp((s.temperature-.75)/.5,0,1)*(1-s.rain):0;
        // Cold country with the sun on it lifts loose snow the way hot country lifts dust: the sun is the engine either
        // way, and a polar noon is not warm but it is warmer than the snow under it.
        cold=lifting&&s.skyOpen&&s.sunUp&&s.sunY>.18&&s.freezing?Math.clamp((.25-s.temperature)/.5,0,1)*(1-s.rain):0;
        particles=lifting?ParticleWind.of(s.localWeather,s.windX,s.windZ):ParticleWind.CALM;
        if(!lifting) {crests.clear();devils.clear();}
        if(--gate<=0) {gate=GATE;survey(s);}
        var event=LocalWeatherView.events(s.level);
        if(DustTransition.blocked(s,event)) {
            // The survey and the wandering columns can outlive their source. Keep only real spindrift.
            dry=0;
            crests.removeIf(c->!c.snow());
            devils.removeIf(d->!d.snow);
        }
        shelter=leafShelter&&!s.skyOpen&&!s.underground;
        devils.removeIf(d->s.time>d.out);
        if(dry+cold>.15&&devils.size()<DEVILS&&s.random.nextFloat()<.008F) raise(s);
        boolean commanded=haboobWall(s.skyOpen,event);
        commandedSand=commandedSand(commandedSand,commanded,commanded?event.intensity():0);
        if(haboob!=null&&s.time>haboob.out) haboob=null;
        // A commanded event takes over from a wall the natural dust rolled earlier, so its wall starts upwind where it can be watched coming.
        if(haboob!=null&&!haboob.commanded&&commandedSand>0) haboob=null;
        if(haboob!=null&&haboob.commanded) {
            // The wall persists until it has passed the player: the commanded event drifts off, and the wall must not vanish with it.
            if(commanded) {haboob.seen=s.time;align(haboob,s.windX,s.windZ);}
            else if(s.time-haboob.seen>HABOOB_GRACE||DustWallLook.wallDistance(s.x,s.z,haboob.x,haboob.z,haboob.dx,haboob.dz)<-DustWallLook.DEPTH*1.5) haboob=null;
        }
        if(haboob==null&&lifting&&(AeolianDustView.active(s)||commandedSand>0))roll(s,commandedSand>0?s.windX:AeolianDustView.windX(),commandedSand>0?s.windZ:AeolianDustView.windZ(),commandedSand>0);
        // The wall carries its own strength, latched while the commanded event is over the player: the event drifts off before the wall arrives.
        if(haboob!=null&&haboob.commanded&&commanded) haboob.strength=SandstormFogPolicy.strength(event);
        // Travel cannot depend on winning a particle bid: a newly arriving wall begins outside the visible band.
        if(haboob!=null&&lifting) {
            if(s.localWeather&&(!haboob.commanded||commanded))align(haboob,s.windX,s.windZ);
            double advance=haboobAdvance(s.wind),nx=haboob.x+haboob.dx*advance,nz=haboob.z+haboob.dz*advance;
            // A wall seen from far off stands over chunks the client has not loaded: it keeps travelling, and takes its
            // ground from the terrain wherever that is known and from the last ground it stood on where it is not.
            haboob.px=haboob.x;haboob.pz=haboob.z;
            haboob.x=nx;haboob.z=nz;
            if(loaded(s,nx,nz)) {int h=s.top(WindVisualColumns.block(nx),WindVisualColumns.block(nz));if(h>s.level.getMinY()+2)haboob.ground=h+1;}
        }
        if(haboob==null) SandLook.clear();
        else {
            // The sand under the player's feet tints the whole wall, pulled toward tan so no ground can make it blue-grey.
            if(s.time%40==0||wallTintAt<0) {
                var pos=new BlockPos(s.player.getBlockX(),s.top(s.player.getBlockX(),s.player.getBlockZ()),s.player.getBlockZ());
                int rgb=s.level.getBlockState(pos).getMapColor(s.level,pos).col;
                wallTint=DustWallLook.tint(((rgb>>16)&255)/255F,((rgb>>8)&255)/255F,(rgb&255)/255F);
                wallTintAt=s.time;
            }
            SandLook.set(new SandLook.Wall(haboob.px,haboob.pz,haboob.x,haboob.z,haboob.dx,haboob.dz,haboob.ground,haboob.strength,wallTint[0],wallTint[1],wallTint[2]),
                    DustWallLook.wallDistance(s.x,s.z,haboob.x,haboob.z,haboob.dx,haboob.dz));
        }
        // No visual dust wall from aridity/thunder alone; only a fresh server-owned airborne-material event rolls it.
        // The wind wisps are not a particle and do not bid here: they have their own count in WispRenderer.
        double want=0;
        for(var devil:devils) want+=28*Air.fade(range(s,devil.x,devil.ground+devil.height*.4,devil.z),40,FAR);
        for(var crest:crests) want+=crestWeight(s,crest);
        return want;
    }
    private double range(Air.State s,double x,double y,double z) {return s.distance(x,y,z);}
    /** Query fence for visual-only terrain reads. This asks the chunk source for presence and never requests a chunk. */
    private static boolean loaded(Air.State s,double x,double z) {
        return s.level.hasChunkAt(s.scratch.set(WindVisualColumns.block(x),s.player.getBlockY(),WindVisualColumns.block(z)));
    }

    /** How hard one crest streams: the wind it stands in, how far the ground falls away behind it, and how near it is.
     *  A face that drops three blocks smokes a little; one that drops ten pours off its top. */
    private double crestWeight(Air.State s,Crest crest) {
        double coherent=WindCrestDirection.coherence(crest.windX,crest.windZ,s.windX,s.windZ);
        return 1.6*particles.stream*coherent*Math.min(2.2,.8+crest.drop()*.18)*Air.fade(s.distance(crest.x,crest.y,crest.z),14,RADIUS+14);
    }

    /** The crests round the player: a column of something loose with the ground falling away downwind. */
    private void survey(Air.State s) {
        surveyLevel=s.level;
        crests.clear();
        canopies.clear();
        leafShelter=false;
        if(rawCue<=0&&particles.stream<=0) return;
        double windLength=Math.hypot(s.windX,s.windZ);
        if(windLength<1e-6) return;
        int lx=(int)Math.round(s.windX/windLength*4),lz=(int)Math.round(s.windZ/windLength*4);
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        if(loaded(s,px,pz)) {
            int canopy=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,px,pz);
            // +1 is normally the standing player's head block, but is the first overhead block while crawling.
            int leafY=WindCanopyShelter.leafY(s.player.getBlockY()+1,canopy,y->{var state=s.level.getBlockState(pos.set(px,y,pz));
                if(state.is(BlockTags.LEAVES))return WindCanopyShelter.Layer.LEAVES;
                return org.realisticworldgen.fabric.WorldgenContent.blocksMotion(state)?WindCanopyShelter.Layer.BLOCKER:WindCanopyShelter.Layer.OPEN;});
            if(leafY!=WindCanopyShelter.NO_LEAVES){var state=s.level.getBlockState(pos.set(px,leafY,pz));leafShelter=true;state.getSounds(s.level).stepSound().ifPresent(sound->canopies.add(new Canopy(px+.5,leafY+.7,pz+.5,sound.value())));}
        }
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            if(!s.level.hasChunkAt(pos.set(x,s.player.getBlockY(),z))) continue;
            int canopy=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,x,z);
            var canopyState=s.level.getBlockState(pos.set(x,canopy,z));
            if(rawCue>0&&canopyState.is(BlockTags.LEAVES))
                canopyState.getSounds(s.level).stepSound().ifPresent(sound->canopies.add(new Canopy(x+.5,canopy+.7,z+.5,sound.value())));
            if(particles.stream<=0) continue;
            int top=s.top(x,z);                                  // R399: past the canopy
            var state=s.level.getBlockState(pos.set(x,top,z));
            boolean snow=state.is(Blocks.SNOW)||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.POWDER_SNOW);
            boolean loose=snow||state.is(BlockTags.SAND)||state.is(Footfalls.SANDS)||state.is(RockContent.GRAVELS_TAG);
            if(!loose) continue;
            // Downwind of it the ground must fall away: that is what makes it a crest rather than a flat.
            int leeX=x+lx,leeZ=z+lz;
            if(!loaded(s,leeX,leeZ))continue;
            int lee=s.top(leeX,leeZ);
            if(top-lee<3) continue;
            crests.add(new Crest(x+.5,top+1.0,z+.5,top-lee,s.windX/windLength,s.windZ/windLength,snow));
        }
    }

    /** One rustle still to come: the rest of a burst, due at {@code at} at a canopy of its own. */
    private record Burst(long at,double x,double y,double z,net.minecraft.sounds.SoundEvent sound,float volume,float pitch) {}
    private final List<Burst> bursts=new ArrayList<>();
    private boolean grassTurn;

    /** A canopy speaks only from an observed leaf block, after its own long gap and the shared weather gap. One trigger is
     *  two to four overlapping rustles at different leaves: the first goes through the weather gate, and the rest are due
     *  over the next ten ticks, so a burst is one event to the gate and a rustle to the ear. */
    @Override public void voice(Air.State s) {
        if(s.underwater) bursts.clear(); // a burst queued above the surface is not played through the water
        playBursts(s);
        double audible=WindCanopyAudio.rustle(s.wind);
        if(audible<=.08||canopies.isEmpty()||surveyLevel!=s.level||s.underwater||!WindCanopyShelter.audible(s.skyOpen,s.underground,leafShelter)) return;
        int gap=WindCanopyAudio.gapTicks(audible);
        if(s.time>=said&&s.time-said<gap||s.random.nextDouble()>WindCanopyAudio.chance(audible)) return;
        var taken=new ArrayList<Canopy>(4);
        var first=rustleAt(s,anchor(s,taken),audible,s.time);
        if(!Air.speakWeather(s,first.sound,first.x,first.y,first.z,first.volume,first.pitch)) return;
        said=s.time;
        int more=1+s.random.nextInt(3);
        for(int i=0;i<more;i++) {
            long at=s.time+1+s.random.nextInt(10);
            bursts.add(rustleAt(s,anchor(s,taken),audible,at));
        }
    }

    /** The canopy the next rustle of a burst speaks from. Each canopy is used once per burst while there are others to
     *  use (F9: "different canopy anchors"); the canopies in earshot are preferred, and failing that the nearest unused one.
     *  Only once every canopy has been used does a burst repeat one. The chosen canopy is recorded in {@code taken}. */
    private Canopy anchor(Air.State s,List<Canopy> taken) {
        var near=new ArrayList<Canopy>();
        Canopy nearest=null;double best=Double.MAX_VALUE;
        for(var canopy:canopies) {
            if(taken.contains(canopy)) continue;
            double distance=s.distance(canopy.x,canopy.y,canopy.z);
            if(distance<=WindCanopyAudio.PICK_REACH) near.add(canopy);
            if(distance<best) {best=distance;nearest=canopy;}
        }
        Canopy chosen=!near.isEmpty()?near.get(s.random.nextInt(near.size()))
                :nearest!=null?nearest:canopies.get(s.random.nextInt(canopies.size()));
        taken.add(chosen);
        return chosen;
    }

    /** The rustle a canopy makes. Grass-type leaves alternate between the grass step and the azalea step, at a lower pitch
     *  than the rest; the other canopies keep the step their own leaves make. It is voiced where
     *  {@link WindCanopyAudio#place} puts it, so a canopy out of earshot is still heard from its own direction. */
    private Burst rustleAt(Air.State s,Canopy canopy,double audible,long at) {
        var sound=canopy.sound;
        float pitch=.82F+s.random.nextFloat()*.20F;
        if(sound.equals(MaterialSounds.get(s.level,BlockSoundSets.GRASS).stepSound().map(Holder::value).orElse(null))) {
            if(grassTurn) sound=MaterialSounds.get(s.level,BlockSoundSets.AZALEA_LEAVES).stepSound()
                    .map(Holder::value).orElse(sound);
            grassTurn=!grassTurn;
            pitch=.6F+s.random.nextFloat()*.25F;
        }
        double[] heard=WindCanopyAudio.place(s.x,s.y,s.z,canopy.x,canopy.y,canopy.z);
        return new Burst(at,heard[0],heard[1],heard[2],sound,WindCanopyAudio.volume(audible),pitch);
    }

    /** Plays the rest of each burst that has come due. These are not gated: the trigger already was. A burst that was
     *  queued on another level is dropped, not played at that level's coordinates. */
    private void playBursts(Air.State s) {
        if(bursts.isEmpty()) return;
        if(surveyLevel!=s.level) {bursts.clear();return;}
        var due=new ArrayList<Burst>();
        for(var burst:bursts) if(s.time>=burst.at()) due.add(burst);
        bursts.removeAll(due);
        for(var burst:due) s.level.playLocalSound(burst.x(),burst.y(),burst.z(),burst.sound(),
                net.minecraft.sounds.SoundSource.AMBIENT,burst.volume(),burst.pitch(),false);
    }

    /** Set a haboob rolling: upwind of the player, lying across the wind, at the pace an outflow travels. */
    private void roll(Air.State s,double windX,double windZ,boolean commanded) {
        double length=Math.hypot(windX,windZ);
        if(length<1e-6) return;
        var wall=new Haboob();
        wall.dx=windX/length;wall.dz=windZ/length;
        wall.x=s.x-wall.dx*DustWallLook.START;wall.z=s.z-wall.dz*DustWallLook.START;wall.px=wall.x;wall.pz=wall.z;
        {int h=s.top(s.player.getBlockX(),s.player.getBlockZ());wall.ground=h>s.level.getMinY()+2?h+1:s.player.getY();}
        wall.seen=s.time;
        wall.out=s.time+HABOOB_LIFE;
        wall.commanded=commanded;
        haboob=wall;
    }
    static double haboobAdvance(double windBlocksPerTick){return Math.clamp(10*Math.max(0,windBlocksPerTick),0,1.12);}
    /** Whether an event raises the haboob wall: its kind is SANDSTORM and the sky is open. Whether a command made it never matters. */
    static boolean haboobWall(boolean skyOpen,org.realisticworldgen.planet.WeatherEventState event) {
        return skyOpen&&event!=null&&event.kind()==org.realisticworldgen.planet.WeatherEventState.Kind.SANDSTORM;
    }
    static double commandedSand(double previous,boolean active,double intensity){double target=active?Math.clamp(intensity,0,1):0;return previous+Math.clamp(target-previous,-.08,.08);}
    private static void align(Haboob wall,double windX,double windZ){double length=Math.hypot(windX,windZ);if(length>1e-6){wall.dx=windX/length;wall.dz=windZ/length;}}

    /** Raise a devil on hot dry open ground, or on cold open snow, at a distance a player can watch it from. */
    private void raise(Air.State s) {
        var random=s.random;
        double angle=random.nextDouble()*Math.PI*2;
        double range=DEVIL_NEAR+random.nextDouble()*(DEVIL_FAR-DEVIL_NEAR);
        int x=(int)Math.round(s.x+Math.cos(angle)*range),z=(int)Math.round(s.z+Math.sin(angle)*range);
        var pos=new BlockPos.MutableBlockPos();
        if(!loaded(s,x,z))return;
        int top=s.top(x,z);                                      // R399: a devil stands on the ground, not on leaves
        var biome=s.level.getBiome(pos.set(x,top,z));
        var state=s.level.getBlockState(pos.set(x,top,z));
        boolean snow=state.is(Blocks.SNOW)||state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.POWDER_SNOW);
        if(snow) {
            // R377's snow devil: cold ground with the sun on it, and nothing else about it differs from a dust devil.
            if(cold<=.15||!biome.value().coldEnoughToSnow(pos,s.level.getSeaLevel())) return;
        } else {
            // Dry country, as the ground itself records it: a basin the model gave no moisture to.
            if(dry<=.15) return;
            if(biome.value().getPrecipitationAt(pos,s.level.getSeaLevel())!=Biome.Precipitation.NONE) return;
            boolean loose=state.is(BlockTags.SAND)||state.is(Footfalls.SANDS)||state.is(RockContent.GRAVELS_TAG)
                    ||state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.TERRACOTTA)
                    ||state.is(org.realisticworldgen.fabric.WorldgenContent.DRIED_MUD);
            if(!loose) return;
        }
        var devil=new Devil();devil.snow=snow;
        devil.x=x+.5;devil.z=z+.5;devil.ground=top+1;
        devil.radius=.9+random.nextDouble()*2.0;
        devil.height=9+random.nextDouble()*20;
        devil.spin=(random.nextBoolean()?1:-1)*(.20+random.nextDouble()*.16);
        devil.out=s.time+SHORTEST+random.nextInt(LONGEST-SHORTEST);
        devils.add(devil);
    }

    @Override public void emit(Air.State s,double share) {
        double total=0;
        for(var devil:devils) total+=28*Air.fade(range(s,devil.x,devil.ground+devil.height*.4,devil.z),40,FAR);
        for(var crest:crests) total+=crestWeight(s,crest);
        if(total<=0||share<=0) return;
        var random=s.random;
        for(var iterator=devils.iterator();iterator.hasNext();) {
            var devil=iterator.next();
            double weight=28*Air.fade(range(s,devil.x,devil.ground+devil.height*.4,devil.z),40,FAR);
            int count=Air.count(s,share*weight/total);
            for(int i=0;i<count;i++) spin(s,devil,random);
            // It wanders: carried by the wind, and turning off it the way a real one does.
            double nextX=devil.x+particles.x*3+(random.nextDouble()-.5)*.06;
            double nextZ=devil.z+particles.z*3+(random.nextDouble()-.5)*.06;
            if(!loaded(s,nextX,nextZ)){iterator.remove();continue;}
            devil.x=nextX;devil.z=nextZ;
            devil.ground=s.top(WindVisualColumns.block(nextX),WindVisualColumns.block(nextZ))+1;
        }
        for(var crest:crests) {
            double weight=crestWeight(s,crest);
            int count=Air.count(s,share*weight/total);
            for(int i=0;i<count;i++) {
                double x=crest.x+(random.nextDouble()-.5)*2.4,z=crest.z+(random.nextDouble()-.5)*2.4;
                double y=crest.y+random.nextDouble()*.5;
                if(!loaded(s,x,z)||!Air.inSight(s,x,y,z)) continue;
                // Off the top and away downwind, fast and low: a sheet skating over the crest, not a cloud rising.
                double push=particles.crestPush();
                Air.draw(s,AtmosphereContent.STEP_GRAIN,x,y,z,
                        particles.x*push+(random.nextDouble()-.5)*.06,.02+random.nextDouble()*.05*particles.stream,
                        particles.z*push+(random.nextDouble()-.5)*.06);
            }
        }
    }

    /** One grain or puff on the devil's helix. */
    private void spin(Air.State s,Devil devil,net.minecraft.util.RandomSource random) {
        // Up the column: tight at the foot, opening out with height, and leaning downwind as it climbs.
        double up=Math.pow(random.nextDouble(),.8);
        double radius=devil.radius*(.28+1.5*up);
        double angle=s.time*devil.spin+up*5.5+random.nextDouble()*.6;
        double lean=up*devil.height*.22;
        double x=devil.x+Math.cos(angle)*radius+particles.x*lean*6;
        double z=devil.z+Math.sin(angle)*radius+particles.z*lean*6;
        double y=devil.ground+.1+up*devil.height;
        if(!loaded(s,x,z)||!Air.inSight(s,x,y,z)) return;
        // The tangent of the spin, so the dust goes round the column rather than out of it.
        double tx=-Math.sin(angle)*devil.spin*radius*1.6,tz=Math.cos(angle)*devil.spin*radius*1.6;
        boolean grit=up<.30&&random.nextFloat()<.55F;
        Air.draw(s,grit?AtmosphereContent.STEP_GRAIN:AtmosphereContent.STEP_PUFF,x,y,z,
                tx+particles.x*2,grit?.06+random.nextDouble()*.1:.03+random.nextDouble()*.05,tz+particles.z*2);
    }
}
