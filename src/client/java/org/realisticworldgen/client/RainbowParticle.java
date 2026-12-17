package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** R368. One length of a rainbow: a patch of the spectrum, turned so its colours run the right way.
 *
 *  THE TURN IS THE WHOLE PROBLEM, and it is worth writing down how it is solved because nothing else in this lane needs
 *  anything like it. A bow's colours run ACROSS the band -- violet at 40.6 degrees from the antisolar point, red at 42.4
 *  -- so a patch of it is a quad with the spectrum across it, and that quad has to be turned so that "across" points away
 *  from the antisolar point on the player's screen, at every point round an arc that is horizontal at its top and
 *  vertical at its sides. Get that turn mirrored and the band lies ALONG the arc instead of across it, and no picture
 *  drawn offline would ever catch it.
 *
 *  So it is not guessed at. A patch chooses its own orientation outright by being its own
 *  {@link SingleQuadParticle.FacingCameraMode}: it builds the quad's frame from vectors it knows -- the direction to the
 *  camera, which is the quad's normal, and the bow's OUTWARD direction flattened into that plane, which is where the
 *  quad's local +x is sent. Minecraft lays a particle's four corners with the sprite's u=1 edge at local +x
 *  ({@code QuadParticleRenderState.renderRotatedQuad} gives both the (1,-1) and (1,1) corners u1), and the authored
 *  sprite runs violet at u=0 to red at u=1, so red lands on the bow's outer rim. Every step of that is determined by
 *  something written down; none of it depends on which way round the camera's own basis vectors happen to be named.
 *
 *  A patch does not move and does not fall. A rainbow is a direction, not a thing, so it is spawned where the eye was
 *  looking when it was born and fades in and out over a couple of seconds while the effect lays new ones; that is what
 *  lets the bow travel with a player who walks. Its size is an ANGLE, taken from how far off it was born, so the same
 *  code draws a bow eighty blocks away in the rain and one standing in the spray at the foot of a fall, and both are the
 *  same size to look at.
 *
 *  {@code dx,dy,dz} carry the OUTWARD direction of the bow at this point, its length being how bright the bow is. */
final class RainbowParticle extends SingleQuadParticle implements SingleQuadParticle.FacingCameraMode {
    private final double outX,outY,outZ;
    private final float full;
    private final Matrix3f frame=new Matrix3f();
    private RainbowParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        // Direction and brightness share three numbers: the way the band faces is the direction, and how bright the bow
        // is is the length.
        double strength=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(strength<1e-6) {outX=0;outY=1;outZ=0;full=0;remove();return;}
        outX=dx/strength;outY=dy/strength;outZ=dz/strength;
        full=(float)Math.clamp(strength,0,1)*.92F;
        setColor(1F,1F,1F);
        setAlpha(0);
        lifetime=40+random.nextInt(30);
        gravity=0;friction=1;hasPhysics=false;
        var camera=Minecraft.getInstance().gameRenderer.mainCamera();
        double range=camera.isInitialized()?camera.position().distanceTo(new Vec3(x,y,z)):40;
        quadSize=(float)Math.max(.25,range*RainbowGeometry.PATCH);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new RainbowParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),14);}
    @Override public FacingCameraMode getFacingCameraMode() {return this;}

    /** The quad's own frame: the normal pointed at the camera, local +x along the bow's outward direction, local +y the
     *  third axis of a right-handed set so the quaternion is a true rotation and the quad is not mirrored. */
    @Override public void setRotation(Quaternionf rotation,Camera camera,float partialTick) {
        var eye=camera.position();
        double nx=eye.x-x,ny=eye.y-y,nz=eye.z-z;
        double length=Math.sqrt(nx*nx+ny*ny+nz*nz);
        if(length<1e-6) {rotation.set(camera.rotation());return;}
        nx/=length;ny/=length;nz/=length;
        // The outward direction flattened into the quad's plane. At the distances a bow stands at, outward is already
        // very nearly across the line of sight, so this barely moves it.
        double dot=outX*nx+outY*ny+outZ*nz;
        double rx=outX-nx*dot,ry=outY-ny*dot,rz=outZ-nz*dot;
        double rl=Math.sqrt(rx*rx+ry*ry+rz*rz);
        if(rl<1e-6) {rotation.set(camera.rotation());return;}
        rx/=rl;ry/=rl;rz/=rl;
        double ux=ny*rz-nz*ry,uy=nz*rx-nx*rz,uz=nx*ry-ny*rx;
        frame.set((float)rx,(float)ry,(float)rz,(float)ux,(float)uy,(float)uz,(float)nx,(float)ny,(float)nz);
        rotation.setFromNormalized(frame);
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*3)*Math.min(1,(1-life)*2.5F));
    }
}
