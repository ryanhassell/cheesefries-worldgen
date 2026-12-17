package org.realisticworldgen.fabric;

/** The fall of one quicksilver drop from a drip block, as pure arithmetic so a test can drive it without a client: the same numbers
 *  as the client's {@code QuicksilverDropParticle}, which only supplies the {@link World} from the real level.
 *
 *  Vanilla has no particle that falls like this and splashes only where it lands (falling dust sinks through a pool and lies on a
 *  ledge until it expires), so the drop is its own: vanilla's drip gravity .06 taken off the speed before the move and drag .98
 *  after it, a hard cap of {@link #MAX_AGE} ticks, and it ends on the first thing it meets going down: the top of a solid face
 *  or the surface of quicksilver, whichever is higher. It never ends in the air. */
public final class QuicksilverDropFall {
    public static final double GRAVITY=.06,DRAG=.98;
    public static final int MAX_AGE=40;
    /** The height above the block's floor a drip spawns its drop at: the cross model's two planes meet at the block centre, and the thread is texel column 7 to 8. */
    public static final double SPAWN_OFFSET=.47;

    public enum Kind {FALLING,SOLID,POOL,EXPIRED}
    /** Where and how a step ended: {@code y} is the hit height for SOLID and POOL, else the drop's height. */
    public record Result(Kind kind,double y) {}

    /** What the drop falls through. Both answers are the highest surface crossed by the move from {@code from} down to {@code to}
     *  (to <= top <= from), or NaN when there is none. */
    public interface World {
        double solidTop(double from,double to);
        double quicksilverSurface(double from,double to);
    }

    private double y,speed;
    private int age;

    public QuicksilverDropFall(double startY) {y=startY;}

    public double y() {return y;}
    public int age() {return age;}

    /** One game tick. After a hit or expiry the drop is finished and the caller removes it (and starts the splash for SOLID and POOL). */
    public Result tick(World world) {
        if(++age>=MAX_AGE) return new Result(Kind.EXPIRED,y);
        speed-=GRAVITY;
        double from=y,to=y+speed;
        double solid=world.solidTop(from,to),pool=world.quicksilverSurface(from,to);
        boolean hitSolid=!Double.isNaN(solid),hitPool=!Double.isNaN(pool);
        if(hitSolid||hitPool) {
            // The higher surface is the one met first on the way down; on a tie the solid face wins (the splash sits on stone).
            boolean solidFirst=hitSolid&&(!hitPool||solid>=pool);
            y=solidFirst?solid:pool;
            return new Result(solidFirst?Kind.SOLID:Kind.POOL,y);
        }
        y=to;
        speed*=DRAG;
        return new Result(Kind.FALLING,y);
    }
}
