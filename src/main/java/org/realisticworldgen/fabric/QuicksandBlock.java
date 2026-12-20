package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.planet.Quicksand;

/** R273. Quicksand: ground that looks solid and carries nothing.
 *
 *  THE DECEPTION, and it is the whole block. Its collision shape is EMPTY, so nothing stands on it; its pathfinding
 *  answer is BLOCKED, which is what a mob's walk evaluator reads as solid ground, so a mob paths across a patch exactly
 *  as it paths across the sand beside it and walks straight in. Those two answers disagreeing IS quicksand. It is also
 *  the cheapest way a player learns what the patch is, because a sheep going in to its neck twenty blocks away teaches
 *  it for nothing.
 *
 *  To EVERY OTHER question the answer is that the ground is there: the block is force-solid (see WorldgenContent), so
 *  water does not spread into a patch beside a river or under a tidal flat's inch of sea and wash it away, rain and
 *  snow land on its surface rather than under it, and the motion-blocking heightmap reads the patch's top as the
 *  ground. The collision shape is the only thing on the block that admits there is nothing to stand on, and a body
 *  finds it out by standing on it.
 *
 *  THE SINK is a controller, not a fall. Every tick a body's feet are inside the patch, {@link #entityInside} reads how
 *  deep they are under the patch's own surface, works out where they should be next tick, and sets the velocity that
 *  gets them there; because it re-measures every tick, nothing accumulates and nothing overshoots. Where they should be
 *  is decided by ONE number, how hard the body is STRUGGLING:
 *  <ul>
 *  <li>Sprinting, or lunging upward, or covering {@link #THRASH} blocks of ground in a tick, is struggle 1: the body
 *      sinks at {@link #SINK_MAX} blocks a tick, about half a block a second. A body cannot jump out either, and not
 *      because the block forbids it: with no collision shape nothing in a patch is ever on the ground, and vanilla only
 *      lets a body jump from ground.</li>
 *  <li>Still, or creeping under {@link #CREEP} blocks a tick, is struggle 0: the body rises at {@link #RISE_CALM},
 *      about a tenth of a block a second. Slow, but it is the direction out, and it is what patience buys.</li>
 *  <li>Between the two it is linear, so an ordinary walk sits near the neutral point and a body walking across a patch
 *      goes down gently rather than at once.</li>
 *  <li>CROUCHING adds {@link #SPREAD} and CRAWLING adds twice it -- lying back spreads the weight over enough area for
 *      a body to float, which is the real trick and the one every account of quicksand gives.</li>
 *  <li>A hand on the FIRM EDGE -- any solid block that is not quicksand beside the body's feet or a block above them --
 *      adds {@link #EDGE}.</li>
 *  </ul>
 *  Both helps are multiplied by one minus the struggle, so thrashing at the edge is worth nothing: the block rewards
 *  exactly what works and nothing else.
 *
 *  IT NEVER DROWNS ANYONE. The body stops when its EYES are {@link #EYE_CLEAR} of a block over the surface -- for a
 *  standing player that is the chest, for a crouching one shallower, for a sheep its neck -- and it is held there for
 *  as long as it keeps struggling. The clamp is lifted only where the eyes are already under water, because a body
 *  swimming over a drowned patch was never walking on it. And the rise is clamped to leave the body {@link #FLOAT} of a
 *  block under the surface rather than exactly at it, so it settles instead of bobbing in and out of the block, and
 *  steps out onto the firm ground at the rim in one ordinary step. A body under Slow Falling floats on a patch instead
 *  of sinking into it; that is the one exemption, it is magic, and it reads right.
 *
 *  IT IS READABLE BEFORE IT IS STEPPED ON, which the requirement asks for and which is the fair half of the bargain: a
 *  wet grey surface a third darker than the sand round it, no plant on it (nothing can stand on an empty collision
 *  shape, so a patch grows nothing by construction and the decoration clears what was there), and a bubble breaking out
 *  of it now and then -- {@link #animateTick}, which only the client calls, for the surface block alone, at about one
 *  visit in thirty.
 *
 *  IT COSTS NOTHING when nobody is in it. There is no block entity, no scheduled tick and no scan: the only work is in
 *  vanilla's own inside-block hook, which the game calls for the blocks a body's box actually overlaps, and that work
 *  is one guard and at most four block lookups up the column. */
public final class QuicksandBlock extends Block {

    /** How much of a body's horizontal movement survives: a third, so crossing a patch is slow whatever it does. */
    public static final double DRAG=.30;
    /** How fast a struggling body sinks, blocks a tick: about half a block a second. */
    public static final double SINK_MAX=.024;
    /** How fast a still body rises, blocks a tick: about a tenth of a block a second. */
    public static final double RISE_CALM=.006;
    /** What crouching is worth, blocks a tick; crawling is worth twice it. */
    public static final double SPREAD=.012;
    /** What a hand on the firm edge is worth, blocks a tick. */
    public static final double EDGE=.012;
    /** Under this horizontal speed a body is creeping and counts as still; at this one it is thrashing. Both are
     *  measured after {@link #DRAG}, so a sneaking player runs about .012 and a walking one about .039. */
    public static final double CREEP=.015,THRASH=.045;
    /** How far a body's eyes stay over the surface once it is held: the chest of a standing player. */
    public static final double EYE_CLEAR=.35;
    /** How far under the surface a floating body settles, so it never bobs in and out of the block. */
    public static final double FLOAT=.15;
    /** The most the controller moves a body in one tick, blocks: a body that fell in fast is drawn back to its chest
     *  over several ticks rather than snapped there. */
    static final double STEP_MAX=.25;
    /** Upward movement in one tick, blocks, past which the body is throwing itself rather than being lifted: twice the
     *  fastest rise the controller ever asks for. */
    public static final double LUNGE=.1;
    /** The cobweb multiplier the block holds a body with: a third of its horizontal movement, all of its vertical. */
    static final Vec3 STUCK=new Vec3(DRAG,1,DRAG);

    public QuicksandBlock(Properties properties) {super(properties);}

    /** Nothing stands on quicksand. */
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    /** Nor is a body walled in by it: with no collision the game would not suffocate anyone here anyway, but a body
     *  whose head dips under on the way in must see out rather than see the inside of a cube. */
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    /** The whole cube, so the inside-block hook fires for every body whose box overlaps the patch at all and not only
     *  for one that overlaps a collision shape there is none of. */
    @Override protected VoxelShape getEntityInsideCollisionShape(BlockState state,BlockGetter level,BlockPos pos,Entity entity) {
        return Shapes.block();
    }
    /** BLOCKED, which a walk evaluator reads as ground: a mob paths over a patch as it paths over the sand beside it,
     *  and walks in. Soul sand answers the same for the opposite reason -- so that mobs walk on it rather than round
     *  it -- and this is that answer used as the trap it describes. */
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}

    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,
                                          InsideBlockEffectApplier effects,boolean intersects) {
        if(!(entity instanceof LivingEntity living)||entity.isSpectator()||entity.noPhysics||entity.isPassenger()) return;
        if(entity instanceof Player player&&player.getAbilities().flying) return;
        // One call a tick for one body: the block under its feet, in its own column. A body's box can overlap four
        // columns of a patch, and four controllers fighting over the same velocity would be four times the sink.
        if(pos.getX()!=Mth.floor(entity.getX())||pos.getZ()!=Mth.floor(entity.getZ())
                ||pos.getY()!=Mth.floor(entity.getY())) return;
        double surface=surface(level,pos);
        double depth=surface-entity.getY();
        if(depth<=0) return;
        // Slow Falling floats a body on a patch rather than letting it sink: it is magic, and it reads right. The
        // controller used to get this for free from the gravity it added back (below); it is asked for outright now.
        double rate=living.hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING)?RISE_CALM+SPREAD*2
                :rate(struggle(living),living.isCrouching(),living.isVisuallyCrawling(),edge(level,pos,entity));
        // The chest, unless the eyes are under water already. Never less than the float line, so a body with a very low
        // eye -- a chicken, a bat -- is still held in the patch rather than expelled from it.
        double hold=living.isEyeInFluid(FluidTags.WATER)?Double.MAX_VALUE
                :Math.max(FLOAT,hold(living.getEyeHeight(living.getPose())));
        // HELD, by vanilla's own cobweb mechanic: the multiplier is applied to the whole of next tick's movement, input
        // and all, so a body really does cross a patch at a third speed instead of walking out of it at walking pace.
        // It also resets the fall distance, which is why nothing takes fall damage for going in.
        entity.makeStuckInBlock(state,STUCK);
        // The velocity that moves the body to where it should be next tick, with no horizontal carried over -- next
        // tick's horizontal is next tick's input, damped.
        entity.setDeltaMovement(0,velocity(depth,rate,hold),0);
    }

    /** The vertical velocity to leave on a body whose feet are {@code depth} under the patch's surface, so that its next
     *  move puts it where the bargain says it should be: {@code rate} closer to the surface (positive up), never shallower
     *  than {@link #FLOAT} or deeper than {@code hold}, and never more than {@link #STEP_MAX} in one tick.
     *
     *  NOTHING IS ADDED FOR GRAVITY, and that is the whole of a bug reported from play: "quicksand is pushing me up". On
     *  26.3 a living body's tick is {@code travel} -- which moves it by its current velocity, then takes gravity off that
     *  velocity for the tick after -- and only THEN the inside-block effects (LivingEntity.aiStep, confirmed in 26.3's
     *  bytecode), so the velocity this hook leaves is exactly the next move, untouched. On 26.2 the effects ran inside
     *  the move, before gravity, and the controller added gravity back to cancel it; carried over to 26.3 that added
     *  0.08 of a block of LIFT to every tick, three times the fastest sink the block asks for. A body could not sink at
     *  all -- it settled 0.07 under the surface whatever it did -- and one that fell in deep was pushed back up at a
     *  block and a half a second. */
    public static double velocity(double depth,double rate,double hold) {
        double want=Math.clamp(depth-rate,FLOAT,hold);
        return Math.clamp(depth-want,-STEP_MAX,STEP_MAX);
    }

    /** How fast the body goes, blocks a tick, positive UP: the whole bargain the block offers, in one expression.
     *  Struggle runs it from {@link #RISE_CALM} at nought to {@link #SINK_MAX} downward at one; crouching and crawling
     *  spread the weight and the firm edge gives a hold, and both are worth one minus the struggle, so thrashing at the
     *  bank is worth exactly nothing. */
    public static double rate(double struggle,boolean crouching,boolean crawling,boolean edge) {
        double help=(crawling?SPREAD*2:crouching?SPREAD:0)+(edge?EDGE:0);
        return RISE_CALM-struggle*(RISE_CALM+SINK_MAX)+(1-struggle)*help;
    }
    /** How deep a body of this eye height is held, in blocks of its feet under the surface: the depth at which its eyes
     *  stand {@link #EYE_CLEAR} of a block clear of the quicksand. A standing player's eye is 1.62, so it is held at
     *  1.27 -- its chest. */
    public static double hold(double eyeHeight) {return eyeHeight-EYE_CLEAR;}

    /** How hard a body is struggling, 0 to 1, measured on the ground it has actually covered this tick rather than on
     *  its velocity: vanilla zeroes the velocity as it consumes the stuck multiplier, and a displacement is in any case
     *  the honest question -- how far did this body thrash. Sprinting is struggle outright whatever the speed, and so is
     *  any upward lunge, since the controller itself never lifts a body by more than a twentieth of a block in a tick,
     *  so anything faster than {@link #LUNGE} upward is the body throwing itself. Both are read the same way on the
     *  client and on the server, which the jump flag is not. */
    static double struggle(LivingEntity living) {
        if(living.isSprinting()||living.getY()-living.yOld>LUNGE) return 1;
        return Math.clamp((Math.hypot(living.getX()-living.xOld,living.getZ()-living.zOld)-CREEP)/(THRASH-CREEP),0,1);
    }

    /** The top of the patch in this column: the block over the last quicksand, in world coordinates. At most
     *  {@link Quicksand#MAX_DEPTH} lookups, because that is as deep as a patch is ever laid. */
    static double surface(Level level,BlockPos pos) {
        var up=pos.mutable();
        for(int i=0;i<Quicksand.MAX_DEPTH;i++) {
            up.move(Direction.UP);
            if(!level.getBlockState(up).is(WorldgenContent.QUICKSAND)) return up.getY();
        }
        return up.getY()+1;
    }

    /** Whether the body can reach firm ground: a block that stops motion and is not quicksand, beside its feet or
     *  beside the block over them. Being able to reach it is enough -- a body in quicksand that can touch the bank
     *  takes hold of it. */
    static boolean edge(Level level,BlockPos pos,Entity entity) {
        for(var side:Direction.Plane.HORIZONTAL) {
            for(int dy=0;dy<=1;dy++) {
                var at=pos.relative(side).above(dy);
                var state=level.getBlockState(at);
                if(state.is(WorldgenContent.QUICKSAND)) continue;
                if(WorldgenContent.blocksMotion(state)) return true;
            }
        }
        return false;
    }

    /** A bubble breaking at the surface: the gas the seepage carries up comes out through the top block and throws a
     *  little of the patch's own wet sand with it. Client only, surface block only, about one visit in thirty, and the
     *  wet slap that goes with it about one bubble in five. This is the tell a player who is paying attention sees from
     *  a distance, and it is why the texture carries no drawn bubble: a bubble is an event. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(30)!=0) return;
        var above=pos.above();
        if(!level.getBlockState(above).isAir()) return;
        int specks=1+random.nextInt(3);
        for(int i=0;i<specks;i++) {
            double dx=(random.nextDouble()-.5)*.6,dz=(random.nextDouble()-.5)*.6;
            level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK,state),pos.getX()+.5+dx,pos.getY()+1.02,pos.getZ()+.5+dz,
                    dx*.1,.07+random.nextDouble()*.09,dz*.1);
        }
        // No water splash with it. That was vanilla's SPLASH -- a spray of blue droplets -- and reported from play: "i see
        // water particles on it". A patch is saturated sand, not open water, and nothing on its surface is blue; the
        // specks of its own wet sand above are the bubble breaking, and the slap below is what it sounds like.
        if(random.nextInt(5)==0) {
            MaterialSounds.get(level,BlockSoundSets.MUD).placeSound().ifPresent(sound->
                level.playLocalSound(pos.getX()+.5,pos.getY()+1,pos.getZ()+.5,sound.value(),SoundSource.BLOCKS,
                            .16F+random.nextFloat()*.14F,.6F+random.nextFloat()*.2F,false));
        }
    }
}
