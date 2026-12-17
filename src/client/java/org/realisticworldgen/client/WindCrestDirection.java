package org.realisticworldgen.client;

/** Keeps a surveyed lee face tied to the wind direction which proved that it was a crest. */
final class WindCrestDirection {
    private WindCrestDirection() {}

    static double coherence(double surveyedX,double surveyedZ,double windX,double windZ) {
        double surveyed=Math.hypot(surveyedX,surveyedZ),current=Math.hypot(windX,windZ);
        if(surveyed<1e-9||current<1e-9)return 0;
        double dot=(surveyedX*windX+surveyedZ*windZ)/(surveyed*current);
        // A modest veer keeps the sheet continuous. Once the wind crosses the crest, the old lee-face evidence is
        // invalid and fades before the next bounded survey replaces it.
        return Math.clamp((dot-.25)/.75,0,1);
    }
}
