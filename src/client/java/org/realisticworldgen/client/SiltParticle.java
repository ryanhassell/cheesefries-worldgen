package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;

/** R378. Silt lifted off a streambed, clouding the water and going downstream.
 *
 *  A hen salmon cuts her redd by turning on her side and beating the gravel with her tail, and what a player on the bank
 *  sees is not the fish -- it is the CLOUD: fines lifted out of the bed, hanging in the water and drawn off downstream
 *  in a plume. So this is slow, faint and long-lived: a soft knot that rises a hand's breadth, swells, and drifts with
 *  the {@code dx,dz} it was given, which is the current, and settles again as it goes.
 *
 *  It takes its colour from the bed it came off, as {@link GroundParticle} does, so a redd in grey gravel clouds grey
 *  and one in a red-sand river clouds red -- lifted a little, because suspended fines are lit from every side. And it
 *  lives in the water or not at all: out of the water it is gone at once, which keeps a plume from standing above a
 *  shallow riffle as smoke. */
final class SiltParticle extends SingleQuadParticle {
    /** How far down it looks for the bed whose colour it takes: a redd is in shallow water by definition. */
    static final int BED_SEARCH=5;
    private final float full;
    private SiltParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        tint(level,x,y,z);
        full=.20F+random.nextFloat()*.14F;
        setAlpha(0);
        lifetime=70+random.nextInt(60);
        quadSize=.30F+random.nextFloat()*.34F;
        gravity=0;friction=.985F;hasPhysics=false;
        xd=dx;yd=dy;zd=dz;
    }
    private void tint(ClientLevel level,double x,double y,double z) {
        var pos=BlockPos.containing(x,y,z).mutable();
        var state=level.getBlockState(pos);
        for(int down=0;down<BED_SEARCH&&!state.getFluidState().isEmpty()&&!state.isSolid();down++)
            state=level.getBlockState(pos.move(0,-1,0));
        // A particle can cross the lip of a shallow bed into a deeper column.
        // At the search limit there may still be water here, including a waterlogged solid.
        int colour=state.isSolid()?state.getMapColor(level,pos).col:0;
        if(colour==0) colour=0x9A8E7A;
        float r=(colour>>16&255)/255F,g=(colour>>8&255)/255F,b=(colour&255)/255F;
        // Fines are paler than the stones they came from, and a little warmer.
        setColor(Math.min(1,r+(1-r)*.30F+.02F),g+(1-g)*.30F,b+(1-b)*.26F);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SiltParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        // In the water or nowhere, asked every few ticks: a plume carried over a riffle's lip into the air is not silt.
        if(age%6==0&&!level.getFluidState(BlockPos.containing(x,y,z)).is(FluidTags.WATER)) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*8)*Math.min(1,(1-life)*2.2F));
        quadSize*=1.006F;
        move(xd,yd,zd);
        xd*=friction;zd*=friction;
        // Lifted, then settling: the fines go back down as the water carries them off.
        yd=yd*.93-.0005;
    }
}
