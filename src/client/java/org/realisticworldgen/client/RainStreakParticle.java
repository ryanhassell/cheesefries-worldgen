package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.Heights;

/** R367. One length of falling rain in a curtain seen from outside it.
 *
 *  This is not a raindrop. A drop at fifty blocks is invisible; what a player sees of rain at that distance is the
 *  STREAK a column of drops makes, grey against the hill behind it, leaning with the wind, and a curtain is a sheet of
 *  those. So a streak is a tall thin quad, several blocks long, falling fast, faint, and dead within a second or two.
 *
 *  It leans. The quad is rolled by the ratio of the sideways speed it was given to its fall, so the whole curtain slopes
 *  the way the wind is pushing it and a gust tilts every streak in it together. That is the one place the wind is seen
 *  rather than inferred.
 *
 *  It is deliberately dim. A curtain works by taking the contrast out of what is behind it, not by being bright, and a
 *  vivid rain streak reads as a scratch on the screen. */
final class RainStreakParticle extends SingleQuadParticle implements RainStreakBounds.Surface {
    private final float full;
    // Scoped to the synchronous LocalRain draw. NaN leaves distant curtains
    // and spray alone. Local rain uses -infinity, virga its evaporation height.
    private static float nextLengthScale=1;
    private static double nextFloor=Double.NaN;
    private final double floor=nextFloor;
    static void local(float scale,double floorY) {
        nextLengthScale=Float.isFinite(scale)&&scale>0?scale:1;
        nextFloor=floorY;
    }
    private RainStreakParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        // Rain is the colour of the light behind it, which over a valley is pale grey with the sky's blue in it.
        float shade=.70F+random.nextFloat()*.14F;
        setColor(shade*.92F,shade*.96F,shade);
        full=.16F+random.nextFloat()*.14F;
        setAlpha(0);
        lifetime=14+random.nextInt(14);
        gravity=0;friction=1;hasPhysics=false;
        xd=Double.isFinite(dx)?dx:0;
        yd=-Math.max(.05,Double.isFinite(dy)?Math.abs(dy):.05);
        zd=Double.isFinite(dz)?dz:0;
        // As long as it falls in a fifth of a second, which is what makes it a streak and not a dot.
        quadSize=(float)(1.1+Math.abs(yd)*7+random.nextFloat()*.8)*nextLengthScale;
        faceTrajectory();oRoll=roll;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new RainStreakParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;oRoll=roll;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*4)*Math.min(1,(1-life)*3));
        if(!Double.isNaN(floor)) {
            quadSize=RainStreakBounds.clip(this,floor,quadSize,x,z,x+xd,y+yd,z+zd);
            if(quadSize<=0) {remove();return;}
        }
        move(xd,yd,zd);
        faceTrajectory();
    }

    @Override public int firstOpen(int bx,int bz) {
        var chunk=level.getChunkSource().getChunk(bx>>4,bz>>4,ChunkStatus.FULL,false);
        return chunk==null?Integer.MAX_VALUE:Heights.free(chunk,Heightmap.Types.MOTION_BLOCKING,bx,bz);
    }

    /** The texture and its displacement use one signed, projected velocity even as the camera turns. */
    private void faceTrajectory() {
        var camera=Minecraft.getInstance().gameRenderer.mainCamera();
        if(!camera.isInitialized()){roll=0;return;}
        var forward=camera.forwardVector();
        roll=(float)LocalPrecipitationWind.screenLean(xd,zd,yd,forward.x(),forward.z());
    }
}
