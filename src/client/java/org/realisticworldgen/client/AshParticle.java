package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** R371. Volcanic ash: the fleck of it in the air, and the bed of it once it is down.
 *
 *  They are one class because they are one material at two moments, and they differ in exactly the way that material
 *  differs from every other thing in this lane's air.
 *
 *  ASH DOES NOT DRIFT LIKE POLLEN. A grain of ash is broken glass with a density near two and a half, an order heavier
 *  than a seed's fluff, so it does not hang: it SINKS, steadily, at a rate you can watch, going sideways with the wind
 *  the whole way down. That steady, purposeful fall is the whole tell that the grey in the air is ash and not fog, and
 *  it is why the fall speed here is a real number rather than the almost-nothing {@link DriftParticle} uses. It also
 *  does not tumble much at this size; it slides.
 *
 *  THE BED DOES NOT FACE THE CAMERA. Ash that has landed is lying on the ground, so it is drawn flat, by the same
 *  frame {@link RippleParticle} uses for a ring on water: a normal pointing straight up, so from a standing player's
 *  eye it is a shallow ellipse on the ground and from above it is a patch. A camera-facing patch would be a grey card
 *  standing on the grass, which is the fault R399 was written about. It lives a long time and fades in slowly, because
 *  what it has to build is a greyness a player notices rather than a thing they see arrive.
 *
 *  THE COLOUR is fresh ash and not soot: a mid grey with the faintest warmth in it, because what is actually falling is
 *  pulverised rhyolite and pumice rather than carbon. It never goes black, at any density, and it is drawn on the
 *  translucent layer with no light of its own -- ash is lit by the sky like everything else, and ash that glowed would
 *  read as embers.
 *
 *  {@code dx,dz} are the wind carrying it. {@code dy} means two different things for the two, and deliberately: for a
 *  fleck in the air it is its VERTICAL SPEED, negative where it is sinking and positive in the column where the gas is
 *  still rising, because that speed is the whole tell that the grey is ash; for the bed, which does not move at all, it
 *  is how thick the ash is there, 0 to 1. */
final class AshParticle extends SingleQuadParticle implements SingleQuadParticle.FacingCameraMode {
    private final boolean bed;
    private final float full;
    private final double slide;
    private final Matrix3f frame=new Matrix3f();

    private AshParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,boolean bed,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.bed=bed;
        setSize(.01F,.01F);
        // Rhyolite ash: grey, a touch warm, never soot. The variation between flecks is what keeps a fall from
        // reading as one flat sheet of colour.
        float shade=.52F+random.nextFloat()*.16F;
        setColor(shade*1.02F,shade,shade*.96F);
        setAlpha(0);
        gravity=0;friction=1;hasPhysics=false;
        if(bed) {
            // Here, and only here, dy is the thickness: a patch of a thick bed is more opaque than a patch of a thin
            // one, which is how a greying ground reads as one thing rather than as a scatter of equal flecks.
            full=.20F+.55F*(float)Math.clamp(dy,0,1);
            quadSize=.36F+random.nextFloat()*.55F;
            lifetime=200+random.nextInt(160);
            xd=0;yd=0;zd=0;
            slide=0;
        } else {
            full=.34F+.10F*random.nextFloat();
            quadSize=.055F+random.nextFloat()*.075F;
            lifetime=110+random.nextInt(90);
            xd=dx;zd=dz;
            // The sink, or the rise: whatever the effect asked for. A grain of ash is glass with a density near two and
            // a half, so it does not hang the way pollen does -- it goes down steadily, sideways with the wind the
            // whole way, and that is what says the grey in the air is ash and not fog.
            yd=dy;
            slide=random.nextDouble()*Math.PI*2;
        }
    }

    static ParticleProvider<SimpleParticleType> falling(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AshParticle(level,x,y,z,dx,dy,dz,false,sprites);
    }
    static ParticleProvider<SimpleParticleType> bed(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AshParticle(level,x,y,z,dx,dy,dz,true,sprites);
    }

    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public FacingCameraMode getFacingCameraMode() {return bed?this:FacingCameraMode.LOOKAT_XYZ;}

    /** Flat on the ground the ash landed on: the quad's normal points straight up, and the other two axes are laid so
     *  the set is right-handed and the quaternion is a rotation rather than a mirror. */
    @Override public void setRotation(Quaternionf rotation,Camera camera,float partialTick) {
        frame.set(1,0,0, 0,0,-1, 0,1,0);
        rotation.setFromNormalized(frame);
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        if(bed) {
            // Slow in, slow out: the bed is a greyness that gathers, not a thing that appears.
            setAlpha(full*Math.min(1,life*5)*Math.min(1,(1-life)*5));
            return;
        }
        setAlpha(full*Math.min(1,life*9)*Math.min(1,(1-life)*5));
        // A chip slides rather than tumbles, and it slides a little sideways out of the fall line as it goes.
        xd+=Math.cos(age*.06+slide)*.00045;
        zd+=Math.sin(age*.05+slide)*.00045;
        move(xd,yd,zd);
    }
}
