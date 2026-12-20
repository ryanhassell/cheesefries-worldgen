package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.source.DebugSky;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.client.wind.WispField;
import org.realisticworldgen.client.wind.WispPath;
import org.realisticworldgen.client.wind.WispSignal;
import org.realisticworldgen.client.wind.WispSpawner;
import org.realisticworldgen.client.wind.WispStrip;
import org.realisticworldgen.client.wind.WispTuning;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.List;

/** Wind wisps: thin white lines drawn flat toward the viewer, drifting with the real local wind and curling now and then.
 *  This is the only wisp class that touches the game; the model is in {@code client.wind} and has no Minecraft classes.
 *
 *  Wisps do not bid on the shared atmosphere particle budget (a haboob bids 120 and each dust devil 28, so bids would
 *  starve the wisps exactly in storms), they are not entities and they change nothing in the world.
 *
 *  RENDER FACTS (checked against 26.3): the banner pattern pipeline culls back faces, uses the lit entity shader and does
 *  not write depth. So every quad is emitted in both windings, every vertex carries an upward normal and full-bright
 *  light, and the strip itself (see {@link WispStrip}) is square to the camera. */
public final class WispRenderer {
    private static final class Wisp {
        final WispPath path;
        final WispStrip strip=new WispStrip();
        int roof;
        Wisp(WispPath path) {this.path=path;}
    }

    private static final List<Wisp> ACTIVE=new ArrayList<>(WispTuning.MAX_LIVE);
    private static final Wisp[] READY=new Wisp[WispTuning.MAX_LIVE+2];
    private static int ready;
    private static final double[] X=new double[WispStrip.MAX],Y=new double[WispStrip.MAX],Z=new double[WispStrip.MAX],OFFSET=new double[3];
    private static final BlockPos.MutableBlockPos POS=new BlockPos.MutableBlockPos();
    private static final WispPath.Solid SOLID=WispRenderer::solid;
    private static ClientLevel level;
    private static long ticked=Long.MIN_VALUE,seed;
    private static WispField field;
    private static RenderType type;
    private WispRenderer() {}

    /** An invisible retained path must not reappear after its option, world, or time continuity changed. */
    static boolean reset(boolean disabled,boolean changedLevel,long previousTick,long now) {
        return disabled||changedLevel||previousTick>now||now-previousTick>2;
    }

    private static boolean solid(double x,double y,double z) {
        POS.set(x,y,z);
        if(!level.hasChunkAt(POS))return true;
        return !level.getBlockState(POS).isAir();
    }

    private static double particleScale(net.minecraft.server.level.ParticleStatus status) {
        return switch(status) {case ALL->WispTuning.SCALE_ALL;case DECREASED->WispTuning.SCALE_DECREASED;case MINIMAL->WispTuning.SCALE_MINIMAL;};
    }

    /** The path, turbulence and density curves all use AirWind's visual scale. */
    static WindAir.ParticleWind ribbonWind(Air.State s) {
        return WindAir.ParticleWind.of(s.localWeather,s.windX,s.windZ);
    }

    /** Once per weather tick: advances every head, retires the finished and the far, and spawns the new. */
    static void tick(Air.State s) {
        if(reset(!ParticleSettings.windWispEnabled()||DebugSky.current()!=null,level!=s.level,ticked,s.time)) {
            ACTIVE.clear();
            if(level!=s.level||field==null) {
                level=s.level;
                seed=0x57495350L^s.level.dimension().toString().hashCode();
                field=new WispField(seed);
            }
            ticked=s.time;
            return;
        }
        if(ticked==s.time)return;
        ticked=s.time;
        if(s.underwater) {ACTIVE.clear();return;}
        var wind=ribbonWind(s);
        double speed=Math.hypot(wind.x(),wind.z());
        field.advance(wind.x(),wind.z());
        boolean sheltered=WindAir.leafShelter();
        double speedScale=sheltered?WispTuning.SHELTER_SPEED:1;
        double far=WispTuning.DESPAWN*WispTuning.DESPAWN;
        for(int i=ACTIVE.size()-1;i>=0;i--) {
            var wisp=ACTIVE.get(i);
            if(!wisp.path.step(field,wind.x(),wind.z(),s.x,s.y,s.z,s.time,speedScale,SOLID)) {ACTIVE.remove(i);continue;}
            if(s.distanceSqr(wisp.path.headX(),wisp.path.headY(),wisp.path.headZ())>far) {ACTIVE.remove(i);continue;}
            // Never under a roof: a head that has drifted under one fades out.
            POS.set(wisp.path.headX(),wisp.path.headY(),wisp.path.headZ());
            if(level.canSeeSky(POS))wisp.roof=0;
            else if(++wisp.roof>WispTuning.ROOF_TICKS)wisp.path.fadeOut();
        }
        if(speed<=1e-4)return;
        double target=WispSpawner.target(speed,particleScale(s.particles));
        double pulse=WispSpawner.pulse(AirWind.gust(s.x,s.z,s.time));
        double weather=WispSignal.weatherFactor(s.rain,s.snow,Math.max(AirSky.bank(),AirSky.groundMist()));
        int count=WispSpawner.count(target,ACTIVE.size(),pulse,weather,sheltered?WispTuning.SHELTER_RATE:1,WispTuning.unit(seed,s.time,0,1));
        if(count<=0)return;
        var look=s.player.getLookAngle();
        for(int i=0;i<count;i++) {
            for(int attempt=0;attempt<4;attempt++) {
                int index=1+i*8+attempt;
                WispSpawner.offset(look.x,look.z,wind.x(),wind.z(),WispTuning.unit(seed,s.time,index,2),WispTuning.unit(seed,s.time,index,3),
                        WispTuning.unit(seed,s.time,index,4),WispTuning.unit(seed,s.time,index,5),WispTuning.unit(seed,s.time,index,6),OFFSET);
                double x=s.x+OFFSET[0],y=s.y+OFFSET[1],z=s.z+OFFSET[2];
                // Only loaded, open air with sky above it: never under a roof or a canopy, never in water.
                POS.set(x,y,z);
                if(!level.hasChunkAt(POS)||!level.getBlockState(POS).isAir()||!level.canSeeSky(POS))continue;
                var path=new WispPath(Noise.mix(seed+s.time*131+index),x,y,z,speed,field.turbulence(x,y,z,s.time));
                ACTIVE.add(new Wisp(path));
                break;
            }
        }
    }

    private static RenderType type() {
        if(type==null)type=RenderType.create("realistic_worldgen_wind_wisp",RenderSetup.builder(RenderPipelines.BANNER_PATTERN)
                // The centre texel is solid white. Constant UVs make every face one unbroken stroke.
                .withTexture("Sampler0",Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/particle/wind_trace.png"))
                .useLightmap().sortOnUpload().createRenderSetup());
        return type;
    }

    /** Called from the level renderer once a frame: builds each visible strip and queues one draw. */
    public static void submit(LevelRenderState render,SubmitNodeCollector out) {
        ready=0;
        // The cloud GATE measures the cloud renderer on a synthetic sky: the wind wisp (a thin white streak that crosses a
        // zenith frame for ten seconds at a time) is not part of it, and it made the changed-pixel series look periodic.
        if(DebugSky.current()!=null)return;
        if(ACTIVE.isEmpty()||!ParticleSettings.windWispEnabled()||level!=Minecraft.getInstance().level)return;
        var camera=render.cameraRenderState.pos;
        var frustum=render.cameraRenderState.cullFrustum;
        float partial=render.worldPartialTicks;
        for(int w=0;w<ACTIVE.size()&&ready<READY.length;w++) {
            var wisp=ACTIVE.get(w);
            int count=wisp.path.fill(X,Y,Z,partial);
            if(count<3)continue;
            double loX=Double.POSITIVE_INFINITY,loY=loX,loZ=loX,hiX=Double.NEGATIVE_INFINITY,hiY=hiX,hiZ=hiX;
            for(int i=0;i<count;i++) {
                loX=Math.min(loX,X[i]);loY=Math.min(loY,Y[i]);loZ=Math.min(loZ,Z[i]);
                hiX=Math.max(hiX,X[i]);hiY=Math.max(hiY,Y[i]);hiZ=Math.max(hiZ,Z[i]);
            }
            if(!frustum.isVisible(new AABB(loX-.1,loY-.1,loZ-.1,hiX+.1,hiY+.1,hiZ+.1)))continue;
            double head=Math.sqrt(Math.pow(X[count-1]-camera.x(),2)+Math.pow(Y[count-1]-camera.y(),2)+Math.pow(Z[count-1]-camera.z(),2));
            double opacity=wisp.path.fade(partial)*Math.clamp((WispTuning.DESPAWN-head)/WispTuning.DESPAWN_FADE,0,1);
            if(opacity<=.004)continue;
            if(wisp.strip.build(X,Y,Z,count,camera.x(),camera.y(),camera.z(),opacity,wisp.path.window()*WispTuning.SUBSAMPLES)<2)continue;
            READY[ready++]=wisp;
        }
        if(ready==0)return;
        // The strip is built relative to the camera, so the pose is the identity.
        SurfRenderer.overWater(out,new PoseStack(),type(),DRAW);
    }

    private static final SubmitNodeCollector.CustomGeometryRenderer DRAW=(pose,buffer)->{
        for(int w=0;w<ready;w++) {
            var strip=READY[w].strip;
            for(int i=0;i<strip.n-1;i++) {
                int j=i+1;
                // Both windings of every quad: the pipeline culls back faces and the viewer may be on either side.
                vertex(buffer,pose,strip.lx[i],strip.ly[i],strip.lz[i],strip.color[i]);
                vertex(buffer,pose,strip.rx[i],strip.ry[i],strip.rz[i],strip.color[i]);
                vertex(buffer,pose,strip.rx[j],strip.ry[j],strip.rz[j],strip.color[j]);
                vertex(buffer,pose,strip.lx[j],strip.ly[j],strip.lz[j],strip.color[j]);
                vertex(buffer,pose,strip.lx[j],strip.ly[j],strip.lz[j],strip.color[j]);
                vertex(buffer,pose,strip.rx[j],strip.ry[j],strip.rz[j],strip.color[j]);
                vertex(buffer,pose,strip.rx[i],strip.ry[i],strip.rz[i],strip.color[i]);
                vertex(buffer,pose,strip.lx[i],strip.ly[i],strip.lz[i],strip.color[i]);
            }
        }
    };

    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,float x,float y,float z,int color) {
        buffer.addVertex(pose,x,y,z).setColor(color).setUv(.5F,.5F).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose,0,1,0);
    }
}
