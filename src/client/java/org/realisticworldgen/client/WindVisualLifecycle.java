package org.realisticworldgen.client;

/** Identity boundary for cached client-only wind evidence. Equal-looking worlds are still different owners. */
final class WindVisualLifecycle {
    private WindVisualLifecycle() {}
    static boolean levelChanged(Object surveyedLevel,Object currentLevel) {
        return surveyedLevel!=null&&surveyedLevel!=currentLevel;
    }
}
