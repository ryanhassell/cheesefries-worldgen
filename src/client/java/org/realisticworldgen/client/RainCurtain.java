package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.ArrayList;
import java.util.List;

/** R367. Legacy vanilla-weather front cue used only while the server's local weather authority is unavailable.
 *
 *  Vanilla weather is a number that goes from nought to one over about five seconds, everywhere at once, and the first
 *  thing a player knows about it is that they are wet. What a storm really does is cross the country toward you: a grey
 *  wall standing under the cloud, trailing out beneath it, which you can watch come and get under a roof before it
 *  arrives. That is worth building because it gives the player something to DO with the information.
 *
 *  THE FRONT. The client already has the number, and the number is enough: while the level's rain is climbing, the storm
 *  is arriving, and the curtain stands upwind of the player at a distance that shrinks as the number climbs -- the whole
 *  of {@link #REACH} blocks away as it starts, on top of them as it reaches one. While the number is falling the storm
 *  is leaving, and the same curtain stands downwind and walks away. No server tick, no synchronisation, and every client
 *  in the world sees the same front because they are all reading the same rain level and the same wind.
 *
 *  THE RAIN SHADOW, which is the part R367 actually asks for. The client has no planet model, but it does not need one:
 *  the model's rain shadow is already written into the ground as biomes, because the leeward side of a range is dry in
 *  the model and so grows a dry biome. For vanilla global weather the curtain asks each column whether rain falls there
 *  and stops where the answer is no. A fresh server local-weather sample is stronger evidence than that long-term biome
 *  climate, however, so a modeled storm crossing normally dry terrain remains visible.
 *
 *  The columns are surveyed once a second -- {@link #SAMPLES} of them across the front, each one heightmap and biome --
 *  and the streaks are spawned into whichever of them said yes, so the per-tick cost is a few particles and no reads. */
final class RainCurtain implements AirEffect {
    /** How far off a curtain is first seen, and how wide a stretch of it is drawn. The reach is
     *  {@link AirStorm#REACH}: the front the curtain draws, the front the gust blows off and the front the thunder
     *  rolls from are one front standing in one place. */
    static final int REACH=(int)AirStorm.REACH,SPAN=130,SAMPLES=22;
    /** How high the cloud the rain is falling out of stands over the ground under it. */
    static final int CLOUD=46;
    /** Below this rain level there is no storm to see, and above it the player is in it and vanilla's own rain takes
     *  over: a curtain drawn round a player standing inside it is a wall of grey across their face. The pair lives in
     *  {@link AirStorm} because the curtain, the light going flat and the thunder must agree to the tick about where
     *  this mod stops describing the storm and the game starts. */
    static final float START=AirStorm.START,INSIDE=AirStorm.INSIDE;

    /** One column the curtain may fall through: where it is and how far up the rain reaches. */
    private record Column(double x,double z,int ground) {}
    private final List<Column> wet=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate;
    private double strength,leadX,leadZ,distance;

    @Override public String name() {return "rain curtain";}
    @Override public double cap() {return 44;}

    @Override public double want(Air.State s) {
        // A new level can start at the same rain strength. Never reuse another level's wet front.
        if(clock.changed(s)) {wet.clear();gate=0;}
        float rain=s.rain;
        distance=0;
        // R367. The front is Air's now, and the reason is that four things were about to keep four copies of it: the
        // curtain, the gust ahead of it, the light going flat under it and the roll of the thunder timed off it.
        // A local coherent sample already has physical storm positions in DistantStorms. This older guessed
        // upwind wall would put a second storm in a place the server never simulated.
        if(s.localWeather||s.underwater||rain<=START||rain>=INSIDE||!s.skyOpen) {wet.clear();return 0;}
        if(s.front==0) {
            // A storm sitting at a steady level between the two thresholds still has an edge somewhere; keep the last
            // front rather than blinking the curtain out for the ticks the number happens not to move.
            if(wet.isEmpty()) return 0;
        }
        // Where the front stands, which Air has already worked out for everything that needs it.
        double windLength=Math.hypot(s.windX,s.windZ);
        if(windLength<1e-6) return 0;
        double ux=s.windX/windLength,uz=s.windZ/windLength;
        double progress=(rain-START)/(INSIDE-START);
        distance=s.frontRange;
        leadX=s.frontX;leadZ=s.frontZ;
        // Thickest in the middle of its arrival: a front is a band, not a wall of constant depth.
        strength=Math.min(1,progress*3.5)*Math.min(1,(1-progress)*2.6+.25);
        if(--gate<=0) {gate=Air.SURVEY;survey(s,-uz,ux);}
        if(wet.isEmpty()) return 0;
        double near=Air.fade(distance,20,REACH+30);
        return 30*strength*(.35+.65*near);
    }

    /** The columns the curtain is allowed to fall through, across the front. Run once a second. */
    private void survey(Air.State s,double acrossX,double acrossZ) {
        wet.clear();
        var pos=new BlockPos.MutableBlockPos();
        for(int i=0;i<SAMPLES;i++) {
            double along=(i/(SAMPLES-1.0)-.5)*SPAN;
            int x=(int)Math.round(leadX+acrossX*along),z=(int)Math.round(leadZ+acrossZ*along);
            if(!s.level.hasChunk(x>>4,z>>4)) continue;
            int ground=s.top(x,z)+1;                             // R399: past the canopy
            var biome=s.level.getBiome(pos.set(x,ground,z));
            // Vanilla biome flags are useful only for vanilla's global weather. A fresh local packet is explicit storm
            // authority at this player and must not disappear merely because long-term climate made the biome dry.
            if(!allowsColumn(s.localWeather,biome.value().hasPrecipitation(),
                    biome.value().getPrecipitationAt(pos,s.level.getSeaLevel())==Biome.Precipitation.NONE))continue;
            wet.add(new Column(x+.5,z+.5,ground));
        }
    }

    static boolean allowsColumn(boolean localWeather,boolean biomePrecipitates,boolean precipitationNone) {
        return localWeather||biomePrecipitates&&!precipitationNone;
    }

    @Override public void emit(Air.State s,double share) {
        if(wet.isEmpty()||share<=0) return;
        int count=Air.count(s,share);
        var random=s.random;
        for(int i=0;i<count;i++) {
            var column=wet.get(random.nextInt(wet.size()));
            // Along the front a little either side of the sampled column, so the curtain is a sheet and not a row of
            // stripes at the sample spacing.
            double jitter=(random.nextDouble()-.5)*SPAN/SAMPLES;
            double x=column.x+jitter*-s.windZ/Math.max(1e-6,Math.hypot(s.windX,s.windZ));
            double z=column.z+jitter*s.windX/Math.max(1e-6,Math.hypot(s.windX,s.windZ));
            // Thick under the cloud and trailing out beneath it: the height is drawn toward the top of the column, and
            // the lower the streak the further downwind it has been carried, which is what makes a curtain slope.
            double up=Math.pow(random.nextDouble(),.55);
            double y=column.ground+2+CLOUD*up;
            double trail=(1-up)*CLOUD*.55;
            x+=s.windX*trail*3;z+=s.windZ*trail*3;
            if(!Air.inSight(s,x,y,z)) continue;
            double fall=-.42-random.nextDouble()*.22;
            Air.draw(s,AtmosphereContent.RAIN_STREAK,x,y,z,
                    s.windX*8+(random.nextDouble()-.5)*.05,fall,s.windZ*8+(random.nextDouble()-.5)*.05);
        }
    }
}
