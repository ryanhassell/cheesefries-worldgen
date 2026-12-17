package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** R368. One length of a sunbeam through a break in the cloud.
 *
 *  A beam is a column of lit air, so a length of one is a long soft band -- the sprite is a band down the middle of the
 *  quad, feathered at both ends so the lengths laid along one beam join -- turned about the BEAM'S OWN AXIS to face the
 *  player. That is its own {@link SingleQuadParticle.FacingCameraMode}, built from two vectors it knows the way
 *  {@link RainbowParticle}'s is: the direction to the camera is the quad's normal, and the beam's axis, flattened into
 *  the quad's plane, is its local +y, which is the way the sprite's band runs. A plain camera-facing quad would turn
 *  the band with the player's head and the whole sky of beams would spin.
 *
 *  TWO VIEWS HAVE NOTHING TO SHOW, and it fades in both rather than drawing something wrong. Looking straight up a beam
 *  its axis collapses to a point on the screen and the band would sweep across the whole view; and standing inside a
 *  beam there is no column of light to see, only sunlight. So the alpha falls away as the axis turns end-on and as the
 *  eye comes within a few blocks of it.
 *
 *  It is light, so it draws at a light of its own; it is faint, at most {@link #FAINT}, because what reads is the
 *  overlap of several; and it drifts toward -X with the clouds at the renderer's own rate, because the break it came
 *  through does.
 *
 *  {@code dx,dy,dz} carry the beam's axis, its length saying how strong the beam is. */
final class SunbeamParticle extends SingleQuadParticle implements SingleQuadParticle.FacingCameraMode {
    /** The length of one length of beam, in blocks, and the ticks one lives on average. */
    static final double LENGTH=48,LIFE=105;
    /** The most alpha one length may carry. */
    static final float FAINT=.075F;
    private final double axisX,axisY,axisZ;
    private final float full;
    private float envelope;
    private final Matrix3f frame=new Matrix3f();

    private SunbeamParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        double strength=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(strength<1e-6) {axisX=0;axisY=-1;axisZ=0;full=0;remove();return;}
        axisX=dx/strength;axisY=dy/strength;axisZ=dz/strength;
        full=FAINT*(float)Math.clamp(strength,0,1);
        // A low sun's light is the light that has come furthest through the air: warm.
        setColor(1F,.94F,.80F);
        setAlpha(0);
        lifetime=80+random.nextInt(50);
        gravity=0;friction=1;hasPhysics=false;
        quadSize=(float)(LENGTH*.5);
        xd=-AirCloud.DRIFT;yd=0;zd=0;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SunbeamParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),15);}
    @Override public FacingCameraMode getFacingCameraMode() {return this;}

    @Override public void setRotation(Quaternionf rotation,Camera camera,float partialTick) {
        var eye=camera.position();
        double ex=eye.x-x,ey=eye.y-y,ez=eye.z-z;
        double length=Math.sqrt(ex*ex+ey*ey+ez*ez);
        if(length<1e-6) {setAlpha(0);rotation.set(camera.rotation());return;}
        double nx=ex/length,ny=ey/length,nz=ez/length;
        double dot=axisX*nx+axisY*ny+axisZ*nz;
        double ax=axisX-nx*dot,ay=axisY-ny*dot,az=axisZ-nz*dot;
        double across=Math.sqrt(ax*ax+ay*ay+az*az);
        // How far the eye is from the beam's own line.
        double along=ex*axisX+ey*axisY+ez*axisZ;
        double ox=ex-axisX*along,oy=ey-axisY*along,oz=ez-axisZ*along;
        double off=Math.sqrt(ox*ox+oy*oy+oz*oz);
        setAlpha(envelope*(float)(smooth(.22,.5,across)*smooth(3,11,off)));
        if(across<1e-4) {rotation.set(camera.rotation());return;}
        ax/=across;ay/=across;az/=across;
        // Local +x is the axis crossed with the normal, so x, y and the normal make a right-handed frame and the quad is
        // turned, not mirrored.
        double rx=ay*nz-az*ny,ry=az*nx-ax*nz,rz=ax*ny-ay*nx;
        frame.set((float)rx,(float)ry,(float)rz,(float)ax,(float)ay,(float)az,(float)nx,(float)ny,(float)nz);
        rotation.setFromNormalized(frame);
    }
    private static double smooth(double from,double to,double value) {
        double t=Math.clamp((value-from)/(to-from),0,1);
        return t*t*(3-2*t);
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        envelope=full*Math.min(1,life*4)*Math.min(1,(1-life)*3);
        move(xd,yd,zd);
    }
}
