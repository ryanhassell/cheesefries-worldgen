package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.world.level.material.FogType;
import org.realisticworldgen.planet.CoastalFog;

/** R367 and R377. The two things this mod says about the air ITSELF rather than about what is floating in it.
 *
 *  Everything else in this lane is particles, and particles are the wrong tool for both of these. A sky that has gone
 *  flat and green before a storm is not a thing standing in the air, it is the air; and a fog bank a player is INSIDE
 *  is not a hundred puffs, it is a wall of white a few blocks away in every direction, which no budget of particles
 *  could ever pay for and which the game already draws for free every time it fogs a distance. R399's fourth fault was
 *  particles over-issued and two whole effects deleted for it, so neither of these adds a single one: both are a
 *  change to the numbers the fog shader is already being handed.
 *
 *  THE STORM LIGHT (R367). Under the anvil of a heavy storm the sun is gone and the light left has been scattered
 *  through kilometres of water, so it arrives from everywhere at once: no shadows, no contrast, no distance, and a
 *  faint sick green in it. That is exactly a fog that has been pulled in close and tinted, which is what this does --
 *  and it does it ONLY while the storm is still coming. The moment the rain has the player, {@link AirStorm#gloom}
 *  falls to zero and the game's own weather darkening has the picture to itself, because two answers to one question
 *  is the fault R399 is named after.
 *
 *  THE SEA FOG (R377). The bank off a cold upwelling coast is the same mechanism at a different hour and a different
 *  colour: pulled in far harder, because a real bank takes visibility to tens of metres, and tinted the flat white of
 *  water rather than the green of a storm. It is thickest at dawn and gone by mid-morning, on {@link CoastalFog}'s own
 *  curve -- the same curve, and the same {@link CoastalFog#RISE} ceiling, that R388's lomas band is drawn at, so the
 *  height a player walks out of the fog at is the height the green stops.
 *
 *  THE WATER (R370). Under water the fog IS the light: how far a player can see and what colour the distance is. The game
 *  gives it the biome's water colour brightened to full, at any depth, in any water. {@link WaterLight} reads how deep
 *  the player is and what the water round them is carrying, and {@link AirWater} turns that into light that falls with
 *  depth, red first, and water that thickens and takes the colour of its silt, its tannin, its rock flour or its
 *  plankton. Like the other two it only ever darkens and thickens, never clears.
 *
 *  BOTH EASE. A fog that changed on the tick would be the switch R367 exists to abolish, so each target is approached
 *  a little each tick and what the renderer reads is never more than {@link #EASE} away from what it read last frame.
 *
 *  HOW IT IS NOT SILENTLY DEAD. This class draws nothing and registers nothing, so none of the fences R399 built
 *  would have caught it being written and never wired: it is set by {@link Air#tick} and read by
 *  {@code WeatherFogMixin}, and if either end were missing it would do exactly nothing with nothing in the log to say
 *  so. {@code AtmosphereCheckMain} now holds both ends -- that the mixin exists, that it is listed in the mixin
 *  config, and that this class is both ticked and read. */
public final class AirSky {
    private AirSky() {}
    /** The most either value may move in one tick. Twenty ticks a second, so a full change takes about four seconds,
     *  which is a sky closing over rather than a light switch. */
    static final double EASE=.0125;
    /** How close the fog is pulled in at full gloom and at a full bank, in blocks, and where each starts. */
    static final float GLOOM_END=132,GLOOM_START=8,BANK_END=34,BANK_START=1;
    /** The flat green of a sky under an anvil, and the flat white of a sea fog, each as a colour to pull toward. */
    static final float[] GREEN={.315F,.360F,.270F},STORM={.335F,.350F,.365F},WHITE={.780F,.800F,.815F},MIST={.690F,.735F,.755F};
    /** How far toward each colour the fog is taken at full strength. Neither is taken all the way: a sky that went to
     *  a flat plate of one colour would read as a bug, and what is wanted is a cast over what is already there. */
    static final float GREEN_MIX=.62F,WHITE_MIX=.86F,MIST_MIX=.68F;

    private static double gloom,distantCast,bank,groundMist,mistStart=11,mistEnd=72,murk,cast,eventObscurity,eventSand,eventBlizzard,eventDust;
    private static ClientLevel sourceLevel;

    /** Read once a tick from {@link Air#tick}, with the state it has already gathered. */
    static void tick(Air.State state) {
        // A portal changes ClientLevel without disconnecting. Never ease the old world's atmosphere through the new
        // one; same-level packet expiry still follows the ordinary gradual path below.
        if(needsLevelReset(sourceLevel,state.level)) forget();
        sourceLevel=state.level;
        // R370. The water, read first: under it, the depth and what it carries; out of it, nothing at all, at once --
        // the game changes its own fog the instant the eyes leave the water, and so does this.
        WaterLight.tick(state);
        if(WaterLight.under()) {
            murk=ease(murk,WaterLight.turbidity());
            cast=ease(cast,WaterLight.tintShare());
        } else {murk=0;cast=0;}
        double wantGloom=0,wantDistant=0,wantBank=0,wantMist=LocalGroundMist.tick(state);java.util.List<DistantStormLayout.Cue> shadowCues=java.util.List.of();
        var event=LocalWeatherView.events(state.level);
        var eventFog=eventFog(event,state.underwater,state.underground,state.skyOpen);
        double obscurity=eventFog.obscurity(),sand=eventFog.sand(),blizzard=eventFog.blizzard();
        eventObscurity=ease(eventObscurity,obscurity);eventSand=ease(eventSand,sand);eventBlizzard=ease(eventBlizzard,blizzard);
        eventDust=ease(eventDust,!state.underwater&&!state.underground&&state.skyOpen?SandstormFogPolicy.driven(event,SandLook.wallStrength(),SandLook.fogShare()):0);
        // Neither of these is a thing that happens to a player under a roof, under the ground or under the water: the
        // sky is what is being described, and down there the game is already describing something else.
        if(!state.underwater&&!state.underground) {
            if(state.skyOpen) {
                double local=AirStorm.gloom(state.rain,state.thunder,state.front);
                var cues=DistantStormView.cues(state);
                shadowCues=DistantStormView.shadowCues(state);
                if(!cues.isEmpty())wantDistant=DistantStormGloom.strength(cues,state.x,state.z,state.rain);
                wantGloom=Math.max(local,wantDistant);
                wantDistant=wantGloom<=0?0:wantDistant/wantGloom;
            }
            // The bank is the SAME bank WaterAir lays its puffs in, at the same hour and under the same ceiling: this
            // is what it looks like from inside it, and that is only asked once the player is actually in one.
            wantBank=state.seaFog;
        }
        StormShadowRenderer.tick(state,shadowCues);
        gloom=ease(gloom,wantGloom);
        distantCast=ease(distantCast,wantDistant);
        bank=ease(bank,wantBank);
        groundMist=ease(groundMist,wantMist);
        mistStart=easeDistance(mistStart,LocalGroundMist.fogStart());
        mistEnd=easeDistance(mistEnd,LocalGroundMist.fogEnd());
    }
    private static double ease(double at,double want) {
        if(want>at) return Math.min(want,at+EASE);
        return Math.max(want,at-EASE);
    }
    private static double easeDistance(double at,double want) {
        return at<want?Math.min(want,at+.8):Math.max(want,at-.8);
    }
    /** R370. Whether to keep one of the game's own water specks, which {@code WaterSpeckMixin} asks for each one: all of
     *  them in water carrying something, fewer in clear. A chance, so the thinning is even over the water. */
    public static boolean keepSpeck() {
        double keep=WaterLight.specks();
        return keep>=1||java.util.concurrent.ThreadLocalRandom.current().nextDouble()<keep;
    }

    /** Forget everything on leaving a world, so a fog bank does not follow a player into the next one. */
    public static void forget() {sourceLevel=null;gloom=0;distantCast=0;bank=0;groundMist=0;mistStart=11;mistEnd=72;murk=0;cast=0;eventObscurity=0;eventSand=0;eventBlizzard=0;WaterLight.forget();LocalGroundMist.forget();StormShadowRenderer.forget();}

    static boolean needsLevelReset(Object owned,Object current) {return owned!=null&&owned!=current;}

    /** How thick each is right now, for anything that wants to agree with the sky. */
    /** The eased dust-storm share of the camera's air (0 clear, 1 inside the wall): the sky rain and thunder levels are scaled by 1 - this. */
    public static double eventDust() {return eventDust;}
    public static double gloom() {return gloom;}
    public static double bank() {return bank;}
    public static double groundMist() {return groundMist;}

    /** R367, R377. Bend the fog the game has already worked out. Called from {@code WeatherFogMixin} once a frame.
     *
     *  Nothing is replaced: the game's own colour, its own distances and its own weather darkening all stand, and
     *  what happens here is that they are pulled some of the way toward a storm's light or a bank's white, by an
     *  amount that is zero whenever neither is happening -- which is almost always. */
    public static void apply(FogData fog,FogType cameraFog) {
        // Water, lava and powder snow are the game's own survival fog: the Fog Density slider never reaches them.
        if(!weatherFogAllowed(cameraFog)) {applyUnscaled(fog,cameraFog);return;}
        // Fog Density: remember what the game said, let every mod fog thicken it, then move the whole result to the slider.
        var vanilla=FogDensity.Snapshot.of(fog);
        applyUnscaled(fog,cameraFog);
        FogDensity.scale(fog,vanilla,FogDensityOption.density(),Math.max(AtmosphereSky.cloudShare(),eventObscurity));
    }
    /** Every fog the mod adds at slider 100%, exactly as designed. */
    private static void applyUnscaled(FogData fog,FogType cameraFog) {
        // R370. Under the water: darker with depth, red going first, and thicker and cast toward the colour of whatever
        // the water is carrying. Only while the camera itself is in water, which is the only time the game is drawing
        // water fog for these numbers to bend.
        if(cameraFog==FogType.WATER&&WaterLight.under()) {
            fog.color.set(fog.color.x()*(float)WaterLight.light(0),fog.color.y()*(float)WaterLight.light(1),
                    fog.color.z()*(float)WaterLight.light(2),fog.color.w());
            // Daylight transmitted through the live submerged aperture. Sediment tint below still obscures it.
            double grotto=BlueGrottoLight.strength();
            if(grotto>1e-3) tint(fog,new float[]{BlueGrottoLight.tint(0),BlueGrottoLight.tint(1),BlueGrottoLight.tint(2)},(float)(.65*grotto));
            if(cast>1e-3) tint(fog,new float[]{WaterLight.tint(0),WaterLight.tint(1),WaterLight.tint(2)},(float)cast);
            if(murk>1e-3) {
                fog.environmentalStart=AirWater.start(fog.environmentalStart,murk);
                fog.environmentalEnd=AirWater.end(fog.environmentalEnd,murk);
                fog.skyEnd=Math.min(fog.skyEnd,fog.environmentalEnd);
                fog.cloudEnd=Math.min(fog.cloudEnd,fog.environmentalEnd);
            }
            return;
        }
        // Lava and powder snow own distinct survival-critical fog. Weather may never recolour or clear either one.
        if(!weatherFogAllowed(cameraFog))return;
        // P2-6: atmosphere authority only (a no-op off a planet level): visibility, deck and fog-layer ends from the live sample.
        AtmosphereSky.applyFog(fog);
        if(gloom<=1e-3&&bank<=1e-3&&groundMist<=1e-3&&eventObscurity<=1e-3) {if(eventDust>1e-3) SandstormFogPolicy.tint(fog,eventDust);return;}
        applyEventFog(fog,eventObscurity,eventSand,eventBlizzard);
        if(eventSand>1e-3) {
            // Colour is kept here so event fog still participates in the later cloud and ground-light tints.
            float[] tone={lerp(WHITE[0],.64F,(float)eventSand),lerp(WHITE[1],.53F,(float)eventSand),lerp(WHITE[2],.36F,(float)eventSand)};
            tint(fog,tone,(float)(.65*eventObscurity));
        }
        if(gloom>1e-3) {
            float[] tone={lerp(GREEN[0],STORM[0],(float)distantCast),lerp(GREEN[1],STORM[1],(float)distantCast),lerp(GREEN[2],STORM[2],(float)distantCast)};
            tint(fog,tone,(float)(GREEN_MIX*gloom));
            pull(fog,GLOOM_START,GLOOM_END,(float)gloom);
        }
        // Sea fog and radiation mist are two observations of condensed water in the camera's air. Let each propose a
        // pull from the same incoming fog, then keep the denser proposal instead of serially double-crediting opacity.
        if(bank>1e-3||groundMist>1e-3) {
            var condensation=FogLayerComposite.compose(fog.environmentalStart,fog.environmentalEnd,bank,groundMist,
                    (float)mistStart,(float)mistEnd);
            float[] tone={lerp(MIST[0],WHITE[0],condensation.bankShare()),lerp(MIST[1],WHITE[1],condensation.bankShare()),
                    lerp(MIST[2],WHITE[2],condensation.bankShare())};
            float mix=(float)Math.max(WHITE_MIX*bank,MIST_MIX*groundMist);
            tint(fog,tone,mix);
            fog.environmentalStart=condensation.start();fog.environmentalEnd=condensation.end();
            fog.skyEnd=Math.min(fog.skyEnd,Math.max(fog.environmentalEnd,fog.skyEnd*(1-condensation.strength()*.5F)));
        }
        // Blowing snow is the final atmospheric cast: other weather may make it denser, but not green or brown.
        if(eventBlizzard>1e-3)tint(fog,BlizzardFogPolicy.WHITE,BlizzardFogPolicy.colorMix(eventBlizzard));
        // The sand haze goes last: the storm gloom and rain tints above are blue-grey, and the far wall is fogged to this colour.
        if(eventDust>1e-3) SandstormFogPolicy.tint(fog,eventDust);
    }
    /** The fog strengths one regional event gives, each 0 to 1: the overall obscurity, the sand share of it and the blowing-snow share. */
    record EventFog(double obscurity,double sand,double blizzard) {}
    static EventFog eventFog(org.realisticworldgen.planet.WeatherEventState event,boolean underwater,boolean underground,boolean skyOpen) {
        return eventFog(event,SandLook.wallStrength(),SandLook.fogShare(),underwater,underground,skyOpen);
    }
    /** The wall carries its own strength: a sandstorm fogs the camera by the wall's latched strength even when no event is over the player any more. */
    static EventFog eventFog(org.realisticworldgen.planet.WeatherEventState event,double wallStrength,double fogShare,boolean underwater,boolean underground,boolean skyOpen) {
        double obscurity=0,sand=0,blizzard=0;
        if(!underwater&&!underground&&skyOpen) {
            if(event!=null) blizzard=BlizzardFogPolicy.strength(event);
            // The same reading the sandstorm roar takes, so the sound and the fog cannot drift apart.
            double dust=SandstormFogPolicy.driven(event,wallStrength,fogShare);
            obscurity=Math.max(dust,blizzard);
            sand=dust>0?obscurity:0;
        }
        return new EventFog(obscurity,sand,blizzard);
    }
    static void applyEventFog(FogData fog,double obscurity,double sand) {
        applyEventFog(fog,obscurity,sand,sand>1e-3?0:obscurity);
    }
    static void applyEventFog(FogData fog,double obscurity,double sand,double blizzard) {
        if(obscurity<=1e-3) return;
        if(sand>1e-3) SandstormFogPolicy.apply(fog,sand);
        else BlizzardFogPolicy.apply(fog,blizzard);
    }
    static boolean weatherFogAllowed(FogType cameraFog){return cameraFog==FogType.NONE;}
    private static void tint(FogData fog,float[] toward,float by) {
        fog.color.set(fog.color.x()+(toward[0]-fog.color.x())*by,
                fog.color.y()+(toward[1]-fog.color.y())*by,
                fog.color.z()+(toward[2]-fog.color.z())*by,fog.color.w());
    }
    /** Bring the fog in, and NEVER push it out: whatever the game said, this may only make the air thicker. A pull
     *  that could also clear the air would be this mod handing a player a view the game meant to deny them. */
    private static void pull(FogData fog,float start,float end,float by) {
        fog.environmentalStart=Math.min(fog.environmentalStart,lerp(fog.environmentalStart,start,by));
        fog.environmentalEnd=Math.min(fog.environmentalEnd,lerp(fog.environmentalEnd,end,by));
        fog.skyEnd=Math.min(fog.skyEnd,Math.max(fog.environmentalEnd,fog.skyEnd*(1-by*.5F)));
    }
    private static float lerp(float from,float to,float by) {return from+(to-from)*by;}
}
