package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

/** R212. A thrown bottle of bioluminescence ({@link BottledBioluminescenceItem}). It breaks where it lands, and the water it held
 *  splashes out in blue flashes: in water, the bay's own flash, which lives only under the surface; in the air and on the
 *  ground, sparks of the same light that fall and go out. Nothing is hurt and nothing is lit; the burst is drawn by every
 *  client that sees the bottle break. */
public final class ThrownBioluminescence extends ThrowableItemProjectile {
    /** Flashes in one burst, and how far from the break they scatter, in blocks. */
    static final int BURST=46;
    static final double REACH=1.3;
    public ThrownBioluminescence(EntityType<? extends ThrownBioluminescence> type,Level level) {super(type,level);}
    public ThrownBioluminescence(Level level,LivingEntity owner,ItemStack stack) {super(BioBayContent.THROWN_BIOLUMINESCENCE,owner,level,stack);}
    public ThrownBioluminescence(Level level,double x,double y,double z,ItemStack stack) {super(BioBayContent.THROWN_BIOLUMINESCENCE,x,y,z,level,stack);}
    @Override protected Item getDefaultItem() {return BioBayContent.BOTTLED_BIOLUMINESCENCE;}
    @Override protected double getDefaultGravity() {return .07;}

    @Override protected void onHit(HitResult hit) {
        super.onHit(hit);
        if(!level().isClientSide()) {
            level().playSound(null,getX(),getY(),getZ(),SoundEvents.SPLASH_POTION_BREAK,SoundSource.NEUTRAL,1F,level().getRandom().nextFloat()*.1F+.9F);
            level().broadcastEntityEvent(this,(byte)3);
            discard();
        }
    }
    @Override public void handleEntityEvent(byte id) {
        if(id!=3) {super.handleEntityEvent(id);return;}
        var level=level();var random=level.getRandom();
        var shards=new ItemParticleOption(ParticleTypes.ITEM,ItemStackTemplate.fromNonEmptyStack(new ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE)));
        for(int i=0;i<8;i++) level.addParticle(shards,getX(),getY(),getZ(),random.nextGaussian()*.08,random.nextDouble()*.2,random.nextGaussian()*.08);
        for(int i=0;i<BURST;i++) {
            // Scattered through a ball round the break, thicker near it, pushed outward as the water splashes.
            double dx=random.nextGaussian(),dy=random.nextGaussian(),dz=random.nextGaussian(),n=Math.sqrt(dx*dx+dy*dy+dz*dz)+1e-6;
            double r=REACH*Math.cbrt(random.nextDouble());
            double x=getX()+dx/n*r,y=getY()+.1+dy/n*r*.7,z=getZ()+dz/n*r;
            var pos=BlockPos.containing(x,y,z);var fluid=level.getFluidState(pos);
            boolean inWater=fluid.is(FluidTags.WATER)&&y<pos.getY()+fluid.getHeight(level,pos)-.04;
            level.addParticle(inWater?WorldgenContent.BIOLUMINESCENCE:BioBayContent.BIOLUMINESCENT_SPARK,x,y,z,dx/n*.06,dy/n*.04+(inWater?0:.03),dz/n*.06);
        }
    }
}
