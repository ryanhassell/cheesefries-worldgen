package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.PanAction;
import org.realisticworldgen.planet.PlacerHost;

import java.util.Map;
import com.google.common.collect.MapMaker;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BrushableBlock;

/** GOLD-PANNING 2.1: the gold pan, a timed use on the brush pattern. Right-click a pannable bed block that has one or two blocks of water
 *  above it while standing in water; a four second swirl ({@link #USE_TICKS}); then {@link GoldPanning#complete} on the server.
 *
 *  <p>What PAN-3 found by javap on 26.3 ({@code minecraft-common.jar}, {@code minecraft-client-only.jar}):
 *  <ul>
 *  <li>{@code LivingEntity.updateUsingItem} calls {@code ItemStack.onUseTick} each tick, then decrements the remaining ticks and, on the
 *  SERVER only and when {@code !useOnRelease()}, calls {@code completeUsingItem} at zero. {@code completeUsingItem} calls
 *  {@code finishUsingItem(Level, LivingEntity)} for ANY item, then writes its result back into the hand and stops the use. So a
 *  BRUSH-animated pan DOES get {@code Item.finishUsingItem} at the end of its duration; no fallback in {@code onUseTick} is needed.
 *  The result of {@code finishUsingItem} replaces the hand stack, so it must return the (hurt) stack.</li>
 *  <li>{@code ProjectileUtil.getHitResultOnViewVector} (what the brush raycasts with) clips with {@code ClipContext.Fluid.NONE}, so the
 *  ray reaches the bed through the water. The pan uses {@code Entity.pick(range, 1, false)} instead, which is the same fluid mode
 *  but ignores entities, so a fish swimming through the swirl does not cancel it.</li>
 *  <li>{@code Player.drop} in 26.3 is {@code drop(ItemStack, boolean, Prediction)}; a server-made drop is {@code Prediction.SERVER_ONLY}.</li>
 *  <li>{@code FirstPersonHandsAndItemsRenderer} switches on {@code ItemStack.getUseAnimation()}, not on {@code Items.BRUSH}, and
 *  {@code applyBrushTransform} is its BRUSH case: ANY item whose animation is {@code BRUSH} gets the brush's arm sweep in first person.
 *  (Design risk 1 does not occur; PAN-4 judges the look.)</li>
 *  </ul>
 *
 *  <p>The target is remembered per player in {@link #TARGETS} (one entry per live player instance) so that the use is
 *  released when the crosshair leaves the block the swirl started on, and so that the pan that finishes is the pan that started. */
public class GoldPanItem extends Item {
    /** The swirl: 80 ticks (4 s). */
    public static final int USE_TICKS=80;
    /** Client: a ring of particles every this many ticks, at angle {@code ticksUsed * SWIRL_STEP} on a circle of {@link #SWIRL_RADIUS}. */
    public static final int SWIRL_PERIOD=2;
    public static final double SWIRL_RADIUS=.32,SWIRL_STEP=.45;
    /** The host's brush sound plays every this many ticks. */
    public static final int SOUND_PERIOD=16;

    // Entity.equals compares numeric ids. In an integrated game both sides can have the same
    // id AND UUID. Weak identity keys isolate them and do not hold disconnected players alive.
    static <K> Map<K,Target> targets() {return new MapMaker().weakKeys().makeMap();}
    private static final Map<Player,Target> TARGETS=targets();

    record Target(ResourceKey<Level> dimension,BlockPos pos,Block bed,InteractionHand hand) {
        Target {pos=pos.immutable();}

        boolean matches(ResourceKey<Level> world,BlockPos hit,Block block,InteractionHand used) {
            return dimension==world&&pos.equals(hit)&&bed==block&&hand==used;
        }
    }

    public GoldPanItem(Properties properties) {super(properties);}

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        // A valid bed always takes priority over a comparison on bare rock.
        if(!check(context.getLevel(),player,pos).ok()) return RiverSamples.tryRock(context);
        if(player.isUsingItem()) return InteractionResult.PASS;
        var level=context.getLevel();
        player.startUsingItem(context.getHand());
        if(!player.isUsingItem()) return InteractionResult.PASS;
        TARGETS.put(player,new Target(level.dimension(),pos,level.getBlockState(pos).getBlock(),context.getHand()));
        return InteractionResult.CONSUME;
    }

    @Override public ItemUseAnimation getUseAnimation(ItemStack stack) {return ItemUseAnimation.BRUSH;}

    @Override public int getUseDuration(ItemStack stack,LivingEntity entity) {return USE_TICKS;}

    @Override public void onUseTick(Level level,LivingEntity entity,ItemStack stack,int remaining) {
        if(!(entity instanceof Player player)) {entity.releaseUsingItem();return;}
        var target=TARGETS.get(player);
        if(target==null&&level.isClientSide()) return; // another player's animation
        var hit=hit(player);
        if(!valid(target,level,player,hit)) {forget(player);player.releaseUsingItem();return;}
        var pos=hit.getBlockPos();
        int used=USE_TICKS-remaining;
        var state=level.getBlockState(pos);
        if(level.isClientSide()&&used%SWIRL_PERIOD==0) swirl(level,pos,state,hit.getLocation(),used);
        if(used%SOUND_PERIOD==0) {
            var sound=state.getBlock() instanceof BrushableBlock bed?bed.getBrushSound()
                    :GoldPanning.hostOf(state)==PlacerHost.COARSE?SoundEvents.BRUSH_GRAVEL:SoundEvents.BRUSH_SAND;
            level.playSound(player,pos,sound,SoundSource.BLOCKS,.5f,.8f);
            level.playSound(player,pos,SoundEvents.BOAT_PADDLE_WATER,SoundSource.PLAYERS,.3f,1f);
        }
    }

    @Override public boolean releaseUsing(ItemStack stack,Level level,LivingEntity entity,int remaining) {
        if(entity instanceof Player player) forget(player);
        return false;
    }

    @Override public ItemStack finishUsingItem(ItemStack stack,Level level,LivingEntity entity) {
        if(!(entity instanceof ServerPlayer player)||!(level instanceof ServerLevel server)) {
            if(entity instanceof Player player) forget(player);
            return stack;
        }
        var target=TARGETS.remove(player);
        var hit=hit(player);
        // the pan that finishes is the pan that started: the crosshair must still be on the block, and the rule must still pass
        if(!valid(target,server,player,hit)) return stack;
        var pos=hit.getBlockPos();
        var result=GoldPanning.complete(server,player,pos,server.getBlockState(pos),stack,hit.getLocation());
        if(result.kind()!=GoldPanning.Kind.NONE) stack.hurtAndBreak(1,player,player.getUsedItemHand());
        return stack;
    }

    // ------------------------------------------------------------------------------------------ rules and effects

    /** {@link PanAction#check} for the block at {@code pos} and this player: the world turned into the pure rule's arguments. */
    static PanAction.Result check(Level level,Player player,BlockPos pos) {
        var state=level.getBlockState(pos);
        // Single-use sediments share the same shallow-water rule. Never add them to the renewable bed tag.
        boolean oneShot=state.getBlock() instanceof GildedBlock||state.getBlock() instanceof DiamondGravelBlock;
        boolean pannable=state.is(GoldPanContent.PANNABLE);
        int water=PanAction.waterAbove(n->level.getFluidState(pos.above(n)).is(FluidTags.WATER));
        return PanAction.check(pannable,oneShot,water,player.isInWater(),player.isUnderWater());
    }

    /** The block the crosshair is on within reach (water and entities ignored), or null. */
    private static net.minecraft.world.phys.BlockHitResult hit(Player player) {
        var result=player.pick(player.blockInteractionRange(),1f,false);
        return result.getType()==HitResult.Type.BLOCK?(net.minecraft.world.phys.BlockHitResult)result:null;
    }

    private static boolean valid(Target target,Level level,Player player,net.minecraft.world.phys.BlockHitResult hit) {
        if(target==null||hit==null) return false;
        var pos=hit.getBlockPos();
        return target.matches(level.dimension(),pos,level.getBlockState(pos).getBlock(),player.getUsedItemHand())
                &&check(level,player,pos).ok();
    }

    private static void forget(Player player) {TARGETS.remove(player);}

    /** Client: one splash on the water surface, one bubble rising from the bed and one puff of bed-block dust, round the hit point. */
    private static void swirl(Level level,BlockPos bed,net.minecraft.world.level.block.state.BlockState state,Vec3 at,int used) {
        double a=used*SWIRL_STEP;
        double px=at.x+Math.cos(a)*SWIRL_RADIUS,pz=at.z+Math.sin(a)*SWIRL_RADIUS;
        int depth=PanAction.waterAbove(n->level.getFluidState(bed.above(n)).is(FluidTags.WATER));
        var top=bed.above(Math.max(depth,1));
        double surface=top.getY()+level.getFluidState(top).getHeight(level,top);
        double floor=bed.getY()+1;
        level.addParticle(ParticleTypes.SPLASH,px,surface+.02,pz,0,0,0);
        level.addParticle(ParticleTypes.BUBBLE,px,floor+.05,pz,0,.08,0);
        if(state.shouldSpawnTerrainParticles())
            level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK,state),px,floor+.1,pz,-Math.sin(a)*.04,.05,Math.cos(a)*.04);
    }
}
