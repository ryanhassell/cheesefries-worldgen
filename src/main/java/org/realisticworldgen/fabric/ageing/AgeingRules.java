package org.realisticworldgen.fabric.ageing;

/** The pure half of the ageing rule: no level, no registry, so a test can run it. */
public final class AgeingRules {
    private AgeingRules() {}
    public enum Decision {
        /** Stay as it is. */ NONE,
        /** Move on, the flat rule's roll succeeded. */ ADVANCE,
        /** Hand over to vanilla's neighbour rule. */ VANILLA
    }

    /** What a random tick that passed the gate does to a block at {@code stage} of {@code stageCount}. The trigger is asked first for
     *  both rules: a stage whose trigger does not hold neither rolls nor scans. */
    public static Decision decide(AgeRule rule,int stage,int stageCount,boolean triggerHolds,float roll,float flatChance) {
        if(stage>=stageCount-1) return Decision.NONE;
        if(!triggerHolds) return Decision.NONE;
        if(rule==AgeRule.VANILLA) return Decision.VANILLA;
        return roll<flatChance?Decision.ADVANCE:Decision.NONE;
    }
}
