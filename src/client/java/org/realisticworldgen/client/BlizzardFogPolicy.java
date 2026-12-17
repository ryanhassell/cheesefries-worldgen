package org.realisticworldgen.client;

import net.minecraft.client.renderer.fog.FogData;
import org.realisticworldgen.planet.WeatherEventState;

/** Close, pale visibility caused by wind-driven snow suspended in exposed air. */
final class BlizzardFogPolicy {
    static final float[] WHITE={.92F,.94F,.96F};
    record Range(float start,float end) {}

    private BlizzardFogPolicy() {}

    /** The same event/wind gate used by the blowing-snow visual. */
    static double strength(WeatherEventState event) {
        if(event==null)return 0;
        boolean blowing=event.kind()==WeatherEventState.Kind.BLIZZARD
                ||event.kind()==WeatherEventState.Kind.THUNDERSNOW&&event.windMetresPerSecond()>=15.6;
        return blowing?Math.clamp(event.intensity(),0,1)*Math.clamp(event.windMetresPerSecond()/25,0,1):0;
    }

    static Range range(double strength) {
        double s=Math.clamp(strength,0,1);
        return new Range((float)(3-2.25*s),(float)(36-26*s));
    }

    static void apply(FogData fog,double strength) {
        double s=Math.clamp(strength,0,1);if(s<=0)return;
        var target=range(s);
        fog.environmentalStart=SandstormFogPolicy.compose(fog.environmentalStart,target.start(),s);
        fog.environmentalEnd=SandstormFogPolicy.compose(fog.environmentalEnd,target.end(),s);
        fog.skyEnd=Math.min(fog.skyEnd,fog.environmentalEnd);
        fog.cloudEnd=Math.min(fog.cloudEnd,fog.environmentalEnd);
    }

    static float colorMix(double strength){return (float)(.88*Math.clamp(strength,0,1));}
}
