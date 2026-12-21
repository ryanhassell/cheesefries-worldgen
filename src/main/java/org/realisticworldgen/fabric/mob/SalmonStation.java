package org.realisticworldgen.fabric.mob;

/** Read-only river activity for predators. A vanilla salmon without a run goal has no station. */
public interface SalmonStation {
    enum Motion {NONE, HOLD, PUSH}

    Motion realisticWorldgen$station();
}
