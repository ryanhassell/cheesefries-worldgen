package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Position;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** R212. Bottled bioluminescence: a glass bottle of a bay's water taken at night, with the dinoflagellates in it. They flash when
 *  the water is shaken, so that is what it does. Used while sneaking it is shaken, and blue sparks flicker in it in the hand;
 *  used otherwise it is thrown, and where it breaks the water it held bursts into the same flashes a bay makes round anything
 *  moving through it. It brews an Awkward Potion into Night Vision, giving back its bottle. It makes no light.
 *
 *  It is got only from a bay's own water, only when that water is dark enough to glow ({@link #fill}); by day the bottle fills
 *  with ordinary water, as anywhere. */
public final class BottledBioluminescenceItem extends Item implements ProjectileItem {
    /** The light of the water block, at most, at which the bay glows: the client's BayGlow.DARK, the same number. */
    public static final int DARK=6;
    /** Ticks between one shake and the next. */
    static final int SHAKE=12;
    public BottledBioluminescenceItem(Properties properties) {super(properties);}

    @Override public InteractionResult use(Level level,Player player,InteractionHand hand) {
        var stack=player.getItemInHand(hand);
        if(player.isSecondaryUseActive()) {
            if(level instanceof ServerLevel server) {
                var at=hand(player,hand);
                server.sendParticles(BioBayContent.BIOLUMINESCENT_SPARK,at.x,at.y,at.z,14,.09,.12,.09,.015);
                level.playSound(null,player.getX(),player.getY(),player.getZ(),SoundEvents.BOTTLE_FILL,SoundSource.PLAYERS,.35F,1.6F+level.getRandom().nextFloat()*.3F);
            }
            player.getCooldowns().addCooldown(stack,SHAKE);
            return InteractionResult.SUCCESS;
        }
        level.playSound(null,player.getX(),player.getY(),player.getZ(),SoundEvents.SPLASH_POTION_THROW,SoundSource.PLAYERS,.5F,
                .4F/(level.getRandom().nextFloat()*.4F+.8F));
        if(level instanceof ServerLevel server)
            Projectile.spawnProjectileFromRotation(ThrownBioluminescence::new,server,stack,player,-20F,.5F,1F);
        player.awardStat(Stats.ITEM_USED.get(this));
        stack.consume(1,player);
        return InteractionResult.SUCCESS;
    }
    @Override public Projectile asProjectile(Level level,Position position,ItemStack stack,Direction direction) {
        return new ThrownBioluminescence(level,position.x(),position.y(),position.z(),stack);
    }

    /** Roughly where a player's hand holds a bottle: a little in front of the eyes, to that hand's side and below. */
    public static Vec3 hand(Player player,InteractionHand hand) {
        var look=player.getViewVector(1);
        double yaw=Math.toRadians(player.getYRot());
        int side=(hand==InteractionHand.MAIN_HAND)==(player.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT)?1:-1;
        double rx=-Math.cos(yaw)*side,rz=-Math.sin(yaw)*side;
        return player.getEyePosition().add(look.x*.55+rx*.32,look.y*.55-.32,look.z*.55+rz*.32);
    }

    /** Whether bay water at a block is dark enough to glow: the light that block gets, sky or lamp, at most {@link #DARK}. */
    public static boolean dark(Level level,BlockPos pos) {return level.getMaxLocalRawBrightness(pos)<=DARK;}

    /** A glass bottle used on a bioluminescent bay's water in the dark takes the plankton with it. Anywhere else, or by day,
     *  this passes, and the bottle fills with water as vanilla's does. */
    static InteractionResult fill(Player player,Level level,InteractionHand hand) {
        var stack=player.getItemInHand(hand);
        if(!stack.is(Items.GLASS_BOTTLE)||player.isSpectator()) return InteractionResult.PASS;
        var eye=player.getEyePosition();
        var hit=level.clip(new ClipContext(eye,eye.add(player.getViewVector(1).scale(player.blockInteractionRange())),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.SOURCE_ONLY,player));
        if(hit.getType()!=HitResult.Type.BLOCK) return InteractionResult.PASS;
        var pos=hit.getBlockPos();
        if(!level.mayInteract(player,pos)||!level.getFluidState(pos).is(FluidTags.WATER)) return InteractionResult.PASS;
        if(!level.getBiome(pos).is(WorldgenContent.BIOLUMINESCENT_BAY_BIOME)||!dark(level,pos)) return InteractionResult.PASS;
        level.playSound(player,player.getX(),player.getY(),player.getZ(),SoundEvents.BOTTLE_FILL,SoundSource.NEUTRAL,1F,1F);
        level.gameEvent(player,GameEvent.FLUID_PICKUP,pos);
        player.awardStat(Stats.ITEM_USED.get(Items.GLASS_BOTTLE));
        player.setItemInHand(hand,ItemUtils.createFilledResult(stack,player,new ItemStack(BioBayContent.BOTTLED_BIOLUMINESCENCE)));
        return InteractionResult.SUCCESS;
    }
}
