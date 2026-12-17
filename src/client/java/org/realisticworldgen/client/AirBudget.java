package org.realisticworldgen.client;

import net.minecraft.util.RandomSource;

/** The two pieces of arithmetic every atmosphere effect shares, kept where they can be checked.
 *
 *  {@link Air} names the mod's biomes and blocks, so touching it drags in the whole content registry and it cannot be
 *  loaded outside the game at all. These two functions carry the framework's only real promises, so they live here
 *  instead, with nothing in the class but numbers, and {@code AtmosphereCheckMain} exercises them offline.
 *
 *  THINNING. {@link #count} is what "degrades by thinning rather than by popping in and out" actually means. A bid cut
 *  by the budget is a real number of particles, and the whole part is spent outright while the fraction left over is
 *  spent as a CHANCE. So an effect squeezed to a third of a particle a tick does not round to nothing and vanish: it
 *  shows one particle every third tick, and over any stretch of time it has spent exactly the third of a particle a tick
 *  it was given. That is the difference between an effect fading out under load and an effect switching off.
 *
 *  FADING. {@link #fade} is the one distance curve. Full inside a near radius, nothing beyond a far one, and smooth
 *  between, so an effect thins with distance instead of ending at a circle a player can walk across. */
public final class AirBudget {
    private AirBudget() {}

    /** A bid of {@code share} particles turned into a whole number, the fraction spent as a chance. */
    public static int count(RandomSource random,double share) {
        if(share<=0) return 0;
        int whole=(int)share;
        return random.nextDouble()<share-whole?whole+1:whole;
    }

    /** 1 within {@code near}, 0 beyond {@code far}, smoothly between. */
    public static double fade(double distance,double near,double far) {
        if(distance<=near) return 1;
        if(distance>=far) return 0;
        double t=1-(distance-near)/(far-near);
        return t*t*(3-2*t);
    }
}
