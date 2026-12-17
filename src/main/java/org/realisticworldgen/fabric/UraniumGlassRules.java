package org.realisticworldgen.fabric;

import java.util.function.DoubleSupplier;

/** MU-GLASS (M2-3), MATERIAL-USES-2 section 2, option C: when uranium glass fluoresces. Pure rules; {@link UraniumGlassContent} reads the world and
 *  calls these one to one. The glass is no lamp: {@link #LIGHT} is 0 in every state, and it lights nothing and stops no spawn. Three triggers, any one
 *  of which turns the fluorescing state on:
 *  <ol><li><b>Daylight</b>: sky light 12 or more at the block, it is day, and the sun is not hidden (storm).</li>
 *  <li><b>Radon</b>: the radon term of {@code Radiation} alone, day or night. The field alone never does, so a pane in a vault hollow is witness
 *  glass and a pane in clean air never lights from the field.</li>
 *  <li><b>Pitchblende</b> touching one of the six faces, with no field here (a pane on a vault wall would otherwise light for the wrong reason).
 *  Autunite and torbernite are not triggers (they already glow at light 7 to 9).</li></ol>
 *  Every number is a proposal from the design. */
public final class UraniumGlassRules {
    private UraniumGlassRules() {}

    /** The light every state gives: none. */
    public static final int LIGHT=0;
    /** Sky light at the block from which daylight excites it (a wall window under a roof line still has 12 or more). */
    public static final int SKY_LIGHT_MIN=12;
    /** The sun occlusion (0 clear to 1 hidden) above which a passing storm dulls the window. */
    public static final float SUN_OCCLUSION_MAX=.5F;
    /** The radon term from which the radon trigger fires. */
    public static final double RADON_MIN=.05;

    /** The cheap half of the daylight trigger: day, with enough sky light. The sun occlusion is only worth reading when this holds. */
    public static boolean daylightReady(int skyLight,boolean day) {return day&&skyLight>=SKY_LIGHT_MIN;}

    /** Trigger 1. */
    public static boolean daylight(int skyLight,boolean day,float sunOcclusion) {
        return daylightReady(skyLight,day)&&sunOcclusion<=SUN_OCCLUSION_MAX;
    }

    /** Trigger 2: the radon term alone. The field is deliberately not a parameter. */
    public static boolean radon(double radon) {return radon>=RADON_MIN;}

    /** Trigger 3: pitchblende on a face, and no field at the block ({@code Radiation.field} is exactly 0 beyond its reach). */
    public static boolean pitchblende(boolean touching,double field) {return touching&&field<=0;}

    /** Any trigger, from the raw readings. The readings are suppliers so a dull window pays for no sample: the sun occlusion is read only when
     *  it is day with enough sky light, the radon only when daylight did not already decide, the field only when pitchblende touches. */
    public static boolean excited(int skyLight,boolean day,DoubleSupplier sunOcclusion,DoubleSupplier radon,boolean touchingPitchblende,
                                  DoubleSupplier field) {
        if(daylightReady(skyLight,day)&&daylight(skyLight,day,(float)sunOcclusion.getAsDouble())) return true;
        if(radon(radon.getAsDouble())) return true;
        return touchingPitchblende&&pitchblende(true,field.getAsDouble());
    }
}
