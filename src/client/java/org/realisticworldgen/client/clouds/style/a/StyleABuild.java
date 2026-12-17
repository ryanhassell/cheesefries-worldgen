package org.realisticworldgen.client.clouds.style.a;

import java.util.List;

/**
 * What the style A mesher hands back for one worker job (task CR12): the job's key (a tile id or a storm key) and every
 * non-empty part it now has. A part kind the job had before and lacks now (a tile whose decks cleared) is gone; an empty
 * list means the object has nothing to draw. {@code millis} is the build time, for the log and the budget picture.
 */
public record StyleABuild(long key, List<StyleAPart> parts, double millis) {
    public StyleABuild {
        parts = parts == null ? List.of() : List.copyOf(parts);
    }
}
