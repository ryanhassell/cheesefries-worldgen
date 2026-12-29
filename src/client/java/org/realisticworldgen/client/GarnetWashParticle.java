package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** A single still patch of sorted grains on the washed bed. No change to the underlying sand. */
final class GarnetWashParticle extends SingleQuadParticle {
    static final int TICKS=32;
    private static final FacingCameraMode FLAT=(rotation,camera,partial)->rotation.rotationX(-(float)(Math.PI/2));
    private final BlockPos bed,water;

    private GarnetWashParticle(ClientLevel level,double x,double y,double z,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        water=BlockPos.containing(x,y,z);
        bed=water.below();
        lifetime=TICKS;
        quadSize=.4375F;
        setSize(2*quadSize,.02F);
        hasPhysics=false;
        setAlpha(0);
    }

    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GarnetWashParticle(level,x,y,z,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public FacingCameraMode getFacingCameraMode() {return FLAT;}

    static boolean exposed(BlockState bed,BlockState water) {
        return bed.is(Blocks.SAND)&&water.is(Blocks.WATER);
    }

    static float opacity(int age) {
        return .9F*Math.clamp(Math.min(age/6F,(TICKS-age)/12F),0F,1F);
    }

    @Override public void tick() {
        if(++age>=lifetime||level.dimension()!=Level.OVERWORLD||!level.hasChunkAt(bed)
                ||!exposed(level.getBlockState(bed),level.getBlockState(water))) {
            remove();
            return;
        }
        setAlpha(opacity(age));
    }
}
