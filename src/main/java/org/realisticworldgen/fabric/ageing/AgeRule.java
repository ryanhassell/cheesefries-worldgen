package org.realisticworldgen.fabric.ageing;

/** Which chance a metal's blocks use once vanilla's 0.05688889 gate has passed (design MATERIAL-USES.md 1.1). */
public enum AgeRule {
    /** Vanilla's rule: neighbours within Manhattan 4 matter, a younger one aborts, the chance is f squared. Slow on big builds. */
    VANILLA,
    /** A flat chance after the gate, no neighbour scan. For a ladder whose first stage can be gated (silver, laterite, amber):
     *  under vanilla's rule a block that can never leave its first stage freezes every block within 4 of it. */
    FLAT
}
