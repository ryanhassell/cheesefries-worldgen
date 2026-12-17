package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.RandomSource;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.VolcanoStatesPayload.Entry;

/** VOLCANOES-V2 2.5 and 2.9, card VO-10. The lava fountains of an eruption, drawn from the {@code VolcanoStates} entry alone:
 *  a HAWAIIAN eruption throws a curtain 10 to 40 blocks high along a fissure through its summit for as long as it erupts, and a
 *  STROMBOLIAN one throws a burst on the clock beat ({@link org.realisticworldgen.planet.EruptionBeat}: a gap of one to three
 *  game minutes, one burst in six a Vulcanian blast). Every number is {@link EruptionShow}'s, so two clients draw the same
 *  fountain on the same tick.
 *
 *  <p>It is a picture and nothing else: no block, entity, damage or fire, and it never touches the server. A clot is a
 *  ballistic {@link LavaSpatterParticle}. Cost: the nearest {@link EruptionShow#MAX_SHOWN} erupting edifices, one list scan a
 *  tick that returns at once when the snapshot has none, and a bid capped at {@link EruptionShow#FOUNTAIN_CAP} that the Air
 *  budget thins and never pops. */
final class LavaFountain implements AirEffect {
    private final Entry[] entry = new Entry[EruptionShow.MAX_SHOWN];
    private final EruptionShow.Fountain[] fountain = new EruptionShow.Fountain[EruptionShow.MAX_SHOWN];
    private final double[] rate = new double[EruptionShow.MAX_SHOWN];
    private int count;
    private double total;
    private Object owner;
    private String dimension = "";

    @Override public String name() {return "the lava fountain";}
    @Override public double cap() {return EruptionShow.FOUNTAIN_CAP;}

    @Override public double want(Air.State s) {
        count = 0;total = 0;
        if(s.level != owner) {owner = s.level;dimension = s.level.dimension().identifier().toString();}
        var entries = VolcanoStates.of(dimension).entries();
        if(entries.isEmpty()) return 0;
        for(var e : EruptionShow.shown(entries, s.x, s.z, s.time)) {
            var f = EruptionShow.fountain(e, s.time);
            double dx = e.x() + .5 - s.x, dz = e.z() + .5 - s.z;
            double r = EruptionShow.fountainRate(f, Math.sqrt(dx * dx + dz * dz));
            if(!(r > 0)) continue;
            entry[count] = e;fountain[count] = f;rate[count] = r;count++;
            total += r;
        }
        return Math.min(total, EruptionShow.FOUNTAIN_CAP);
    }

    @Override public void emit(Air.State s, double share) {
        if(share <= 0 || total <= 0) return;
        var random = s.random;
        for(int i = 0; i < count; i++) {
            int n = Air.count(s, share * rate[i] / total);
            for(int k = 0; k < n; k++) throwOne(s, random, entry[i], fountain[i]);
        }
    }

    /** One clot: from a point on the fissure (or the vent), up at a speed that tops out somewhere in the fountain's height. */
    private static void throwOne(Air.State s, RandomSource random, Entry e, EruptionShow.Fountain f) {
        double[] u = EruptionShow.fissure(e);
        double along = f.length() > 0 ? (random.nextDouble() - .5) * f.length() : 0;
        double jitter = f.length() > 0 ? 1.0 : 1.6;
        double x = e.x() + .5 + u[0] * along + (random.nextDouble() - .5) * jitter;
        double z = e.z() + .5 + u[1] * along + (random.nextDouble() - .5) * jitter;
        double y = e.y() + 1;
        if(!Air.inSight(s, x, y + f.height() * .5, z)) return;
        double up = EruptionShow.launchSpeed(f.height() * (.5 + .5 * random.nextDouble()));
        double sx, sz;
        if(f.length() > 0) {
            // A curtain is thrown across the fissure, to both sides, so it stays a sheet.
            double side = (random.nextDouble() - .5) * .16;
            sx = -u[1] * side;sz = u[0] * side;
        } else {
            double a = random.nextDouble() * Math.PI * 2, v = .02 + .10 * random.nextDouble();
            sx = Math.cos(a) * v;sz = Math.sin(a) * v;
        }
        Air.draw(s, AtmosphereContent.LAVA_SPATTER, x, y, z, sx, up, sz);
    }
}
