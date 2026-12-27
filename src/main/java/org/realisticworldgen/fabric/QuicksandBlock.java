package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffects;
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

/** A walkable-looking surface with no supporting collision. An upright animal settles slowly;
 *  struggling speeds descent. Only spreading out or Slow Falling floats it. At a firm bank a
 *  crouching player can climb out by pressing toward the bank. */
public final class QuicksandBlock extends Block {
    public static final double DRAG=.30;
    public static final double SINK_IDLE=.010, SINK_MAX=.024;
    public static final double EYE_CLEAR=.35, FLOAT=.15;
    static final double RISE=.014, RISE_MAX=.030;
    static final double LUNGE=.10;
    private static final double LIP_CLEARANCE=.005;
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
        boolean floating=living.hasEffect(MobEffects.SLOW_FALLING);
        boolean crouch=living.isShiftKeyDown();
        boolean crawl=living.isVisuallyCrawling();
        Vec3 intent=moveIntent(living);
        double struggle=struggle(living,intent,crouch||crawl);
        // A blocked move has zero displacement. Read the requested direction, then verify the
        // actual lip before letting feet clear the surface. A wall or buried solid gives no lift.
        boolean bank=(crouch||crawl||floating)&&struggle<1&&intent.horizontalDistanceSqr()>0
                &&atBank(level,living,surface,intent);
        double speed=floating?RISE_MAX:rate(struggle,crouch,crawl,bank);
        double limit=hold(living.getEyeHeight());
        // The cobweb multiplier applies to the next move, including input, and resets fall damage.
        entity.makeStuckInBlock(state,STUCK);
        entity.setDeltaMovement(0,velocity(depth,speed,limit,bank),0);
    }

    /** Travel applies gravity before the inside-block hook in 26.4.1. This is the next move,
     *  positive up. The eye limit also applies to submerged patches. Changing pose may reduce
     *  that limit abruptly, but recovery must stay slow enough to avoid launching the player. */
    public static double velocity(double depth,double rate,double hold) {
        return velocity(depth,rate,hold,false);
    }

    static double velocity(double depth,double rate,double hold,boolean bank) {
        if(depth>hold) return Math.min(RISE_MAX,depth-hold);
        if(rate<=0) return Math.max(Math.max(rate,-SINK_MAX),depth-hold);
        // Without real support a floating player would fall straight back in. Only at a bank
        // let Y clear the lip just before X/Z are resolved, above the .003 movement dead zone.
        double lift=bank?depth+LIP_CLEARANCE:Math.max(0,depth-FLOAT);
        return Math.min(lift,Math.min(rate,RISE_MAX));
    }

    public static double rate(double struggle,boolean crouching,boolean crawling,boolean edge) {
        double calm=crawling||crouching?(edge||crawling?RISE_MAX:RISE):-SINK_IDLE;
        return calm-(calm+SINK_MAX)*struggle;
    }

    public static double hold(double eyeHeight) {return Math.max(FLOAT,eyeHeight-EYE_CLEAR);}

    private static Vec3 moveIntent(LivingEntity living) {
        if(living instanceof ServerPlayer player) return player.getLastClientMoveIntent();
        return new Vec3(living.xxa,0,living.zza).yRot(-living.getYRot()*Mth.DEG_TO_RAD);
    }

    private static double struggle(LivingEntity living,Vec3 intent,boolean spread) {
        boolean jump=living instanceof ServerPlayer p?p.getLastClientInput().jump():living.isJumping();
        if(living.isSprinting()||jump||living.getY()-living.yOld>LUNGE) return 1;
        if(spread) return 0;
        if(living instanceof Player) return intent.horizontalDistanceSqr()>0?.5:0;
        // Air acceleration after drag is only about .006 blocks/tick for a normal walk.
        return Math.clamp(Math.hypot(living.getX()-living.xOld,living.getZ()-living.zOld)/.012,0,1);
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

    private static boolean atBank(Level level,LivingEntity living,double surface,Vec3 intent) {
        var box=living.getBoundingBox();
        for(var side:Direction.Plane.HORIZONTAL) {
            int x=side.getStepX(),z=side.getStepZ();
            if(intent.x*x+intent.z*z<=0) continue;
            // Sample just beyond the leading face, including negative world coordinates.
            double reach=living.getBbWidth()*.5+.0001;
            var lip=BlockPos.containing(living.getX()+reach*x,surface-1,living.getZ()+reach*z);
            var state=level.getBlockState(lip);
            if(state.is(WorldgenContent.QUICKSAND)||!state.isFaceSturdy(level,lip,Direction.UP)) continue;
            // Both the vertical exit and a step forward must fit under any overhang.
            var exit=box.move(0,surface+LIP_CLEARANCE-living.getY(),0);
            if(level.noCollision(living,exit.expandTowards(.12*x,0,.12*z))) return true;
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
