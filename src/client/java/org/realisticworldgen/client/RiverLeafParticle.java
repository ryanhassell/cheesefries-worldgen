package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverLifeContent;

import java.util.Optional;

/**
 * A leaf that falls like a leaf and then floats with the river (design 3.8). The type is a {@link ColorParticleOption}
 * particle, as vanilla's tinted leaves are; the option's alpha byte says which sprite family the leaf wears, because the
 * poplar sprites are already coloured and the tinted ones are grey:
 * {@code 255} tinted (sprites 0..11, tinted by the RGB), {@code 254} red poplar (12..15), {@code 253} orange (16..19),
 * {@code 252} yellow (20..23). The sprite list of {@code particles/river_leaf.json} is in that order.
 *
 * <p>The state machine is the pure {@link LeafDrift}; this class reads the world for it (water surface and current at
 * the leaf), moves the particle and draws it: camera-facing while it falls, flat on the water while it floats.</p>
 */
final class RiverLeafParticle extends SingleQuadParticle {
    enum Kind {
        TINTED(255,0,12),RED_POPLAR(254,12,4),ORANGE_POPLAR(253,16,4),YELLOW_POPLAR(252,20,4);
        final int alphaByte,first,count;
        Kind(int alphaByte,int first,int count) {this.alphaByte=alphaByte;this.first=first;this.count=count;}
        static Kind of(int alphaByte) {
            for(var k:values())if(k.alphaByte==alphaByte)return k;
            return TINTED;
        }
    }

    /** A leaf farther than this from the camera is removed. */
    static final double MAX_CAMERA_DISTANCE=48;
    static final int ENGINE_LIMIT=160;
    /** The birth argument {@code dy} of a seeded leaf (a real gale is never negative). */
    static final double SEEDED=-1;
    /** Leaves alive now; reset when the level changes. Client thread only. */
    private static int live;
    private static Object liveLevel;

    private final LeafDrift.State drift;
    private final float baseR,baseG,baseB;
    private boolean counted;
    private final java.util.Random rng;

    private RiverLeafParticle(ClientLevel level,double x,double y,double z,TextureAtlasSprite sprite,Kind kind,
                              float r,float g,float b,double windX,double windZ,double gale,boolean seeded) {
        super(level,x,y,z,sprite);
        rng=new java.util.Random(random.nextLong());
        drift=seeded?LeafDrift.State.seeded(windX,windZ,rng):LeafDrift.State.falling(windX,windZ,gale,rng);
        baseR=r;baseG=g;baseB=b;
        setColor(r,g,b);
        if(seeded)setAlpha(0);
        setSize(.02F,.02F);
        quadSize=.09F+random.nextFloat()*.03F;
        gravity=0;friction=1;hasPhysics=true;
        lifetime=Integer.MAX_VALUE;
        roll=oRoll=random.nextFloat()*(float)(Math.PI*2);
        if(liveLevel!=level){liveLevel=level;live=0;}
        live++;counted=true;
    }

    /** The option of a river leaf of this kind; {@code rgb} is only used for the tinted sprites. */
    static ColorParticleOption option(Kind kind,int rgb) {
        return ColorParticleOption.create(RiverLifeContent.RIVER_LEAF,(kind.alphaByte<<24)|(rgb&0xFFFFFF));
    }

    /** The river-leaf option standing in for a vanilla leaf option, or null when no river leaf looks like it (cherry, pale oak). */
    static ParticleOptions riverOptionFor(ParticleOptions vanilla) {
        if(vanilla instanceof ColorParticleOption color&&color.getType()==ParticleTypes.TINTED_LEAVES)
            return option(Kind.TINTED,ARGB.colorFromFloat(1,color.getRed(),color.getGreen(),color.getBlue()));
        if(vanilla==ParticleTypes.RED_POPLAR_LEAVES)return option(Kind.RED_POPLAR,0xFFFFFF);
        if(vanilla==ParticleTypes.ORANGE_POPLAR_LEAVES)return option(Kind.ORANGE_POPLAR,0xFFFFFF);
        if(vanilla==ParticleTypes.YELLOW_POPLAR_LEAVES)return option(Kind.YELLOW_POPLAR,0xFFFFFF);
        return null;
    }

    static ParticleProvider<ColorParticleOption> provider(FabricSpriteSet sprites) {
        return (option,level,x,y,z,dx,dy,dz,random)->{
            var list=sprites.getSprites();
            int alphaByte=Math.round(option.getAlpha()*255);
            Kind kind=Kind.of(alphaByte);
            int index=kind.first+random.nextInt(kind.count);
            // A short sprite list (exported copies, a resource pack) must not crash the leaf: fall back to the first sprite.
            var sprite=list.get(index<list.size()?index:0);
            float r=1,g=1,b=1;
            if(kind==Kind.TINTED){r=option.getRed();g=option.getGreen();b=option.getBlue();}
            // dy carries the gale at birth; SEEDED (negative) marks a leaf the upstream seeder places already floating.
            return new RiverLeafParticle(level,x,y,z,sprite,kind,r,g,b,dx,dz,Math.max(0,dy),dy<0);
        };
    }

    /** The cap on live river leaves for the player's particle setting. */
    static int softCap(ParticleStatus status) {
        return LeafDrift.softCap(status==ParticleStatus.ALL?0:status==ParticleStatus.DECREASED?1:2);
    }

    /** Whether one more river leaf may be spawned under the soft cap (a full or zero cap sends the leaf to vanilla's particle). */
    static boolean canSpawn(ClientLevel level,ParticleStatus status) {
        int setting=status==ParticleStatus.ALL?0:status==ParticleStatus.DECREASED?1:2;
        return LeafDrift.roomFor(liveLevel!=level?0:live,setting);
    }

    @Override public Optional<ParticleLimit> getParticleLimit() {return Optional.of(new ParticleLimit(ENGINE_LIMIT));}

    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}

    @Override public FacingCameraMode getFacingCameraMode() {
        // Flat on the water: lay the quad down; the roll (our yaw) is applied by the base class after this.
        return drift.mode==LeafDrift.Mode.FLOAT?FLAT:FacingCameraMode.LOOKAT_XYZ;
    }

    private static final FacingCameraMode FLAT=(Quaternionf q,Camera camera,float partial)->q.rotationX(-(float)(Math.PI/2));

    private WeatherVisuals.Flight flight;

    /** Interpolate from the flight's own starting angle, including the first tick after it takes over. */
    static float advanceFlight(WeatherVisuals.Flight flight, LeafDrift.State drift) {
        float previous = flight.roll();
        flight.step();
        drift.vx = flight.vx(); drift.vy = flight.vy(); drift.vz = flight.vz();
        return previous;
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;oRoll=roll;
        var camera=Minecraft.getInstance().gameRenderer.mainCamera();
        if(camera!=null&&camera.position().distanceToSqr(x,y,z)>MAX_CAMERA_DISTANCE*MAX_CAMERA_DISTANCE) {remove();return;}
        var pos=BlockPos.containing(x,y,z);
        var fluid=level.getFluidState(pos);
        LeafDrift.Sample sample=LeafDrift.Sample.DRY;
        if(fluid.is(FluidTags.WATER)) {
            double surface=pos.getY()+fluid.getHeight(level,pos);
            double ux=0,uz=0;
            Vec3 river=RiverFlow.velocity(level,pos);
            if(river!=null){ux=river.x;uz=river.z;}
            else{var flow=fluid.getFlow(level,pos);ux=flow.x*.035;uz=flow.z*.035;}
            sample=new LeafDrift.Sample(surface,ux,uz);
        }
        LeafDrift.step(drift,y,sample,rng);
        age=drift.age;
        if(drift.finished()) {remove();return;}
        if (drift.mode == LeafDrift.Mode.FALL) {
            if (flight == null) flight = WeatherVisuals.current().flight(drift.phi);
            if (flight != null) oRoll = advanceFlight(flight, drift);
        } else flight = null;
        double mx=drift.vx+(flight==null?LeafDrift.swayX(drift):0),mz=drift.vz;
        double sx=x,sz=z;
        move(mx,drift.vy,mz);
        LeafDrift.afterMove(drift,Math.hypot(x-sx,z-sz),rng);
        if(onGround&&drift.mode==LeafDrift.Mode.FALL)LeafDrift.landed(drift);
        if(drift.mode==LeafDrift.Mode.FLOAT)roll+=(float)(.4*drift.speed());
        else if(flight!=null)roll=flight.roll();
        else if(drift.mode==LeafDrift.Mode.FALL)roll+=.05F*(float)Math.sin(age*.1+drift.phi);
        float dark=(float)(1-drift.darken);
        setColor(baseR*dark,baseG*dark,baseB*dark);
        setAlpha((float)drift.alpha);
    }

    @Override public void remove() {
        super.remove();
        if(counted){counted=false;if(live>0)live--;}
    }
}
