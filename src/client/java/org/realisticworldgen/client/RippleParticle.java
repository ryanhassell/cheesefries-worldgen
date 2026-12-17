package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** R374. A ring spreading on water: a drop landing, or a fish taking something off the surface.
 *
 *  A ring is the one thing in this lane that must NOT face the camera. It lies on the water, so it is drawn flat, and it
 *  is drawn flat by the same trick {@link RainbowParticle} uses to turn a band: the particle is its own facing mode and
 *  hands the renderer a frame whose normal points straight up. Seen from the bank it is an ellipse and from above a
 *  circle, which is what a ripple is; a camera-facing ring would be a hoop standing in the water.
 *
 *  It grows and thins. The wave front travels outward at a speed that barely slows, and the ring loses height as it
 *  spreads because the same water is going round a bigger circle, so the radius climbs steadily while the alpha falls
 *  off. It never leaves the surface it was born on: there is no gravity on it and no drift beyond the current it was
 *  given.
 *
 *  {@code dy} is how hard the surface was struck, which sets how big the ring gets and how long it lasts. */
final class RippleParticle extends SingleQuadParticle implements SingleQuadParticle.FacingCameraMode {
    /** How fast the front travels outward, in blocks a tick, and the smallest and largest a ring may reach. */
    static final double SPEED=.055;
    private final float full,reach;
    private final Matrix3f frame=new Matrix3f();
    private RippleParticle(ClientLevel level,double x,double y,double z,double dx,double force,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        float hit=(float)Math.clamp(force,0,1);
        full=.16F+.34F*hit;
        setColor(.88F,.93F,.97F);
        setAlpha(0);
        reach=.35F+1.9F*hit;
        quadSize=.06F;
        lifetime=(int)(reach/SPEED)+6;
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;yd=0;zd=dz;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new RippleParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public FacingCameraMode getFacingCameraMode() {return this;}

    /** Flat on the water: the quad's normal is straight up, and the other two axes are laid so the set is right-handed
     *  and the quaternion is a true rotation rather than a mirror. */
    @Override public void setRotation(Quaternionf rotation,Camera camera,float partialTick) {
        frame.set(1,0,0, 0,0,-1, 0,1,0);
        rotation.setFromNormalized(frame);
    }
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        quadSize=(float)(.06+age*SPEED);
        // Up at once, then away as the same water goes round a bigger and bigger circle.
        setAlpha(full*Math.min(1,life*7)*(1-life)*(1-life));
        move(xd,yd,zd);
    }
}
