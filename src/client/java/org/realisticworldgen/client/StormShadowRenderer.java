package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.client.clouds.ShadowMask;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.LinkedHashMap;
import java.util.List;

/** Depth-tested, loaded-column ground patches cast by the coherent distant storm footprint. */
public final class StormShadowRenderer {
    static final int STEP=8,RADIUS=64,REBUILD_TICKS=5,MAX_TILES=640,MAX_SAMPLES=MAX_TILES-4;
    static final double LIFT=.035;
    private record Receiver(int x,double y,int z) {}
    private record Sample(int x,double y,int z,int alpha,int light) {}
    private record Tile(int x,int z,double y00,double y01,double y11,double y10,int a00,int a01,int a11,int a10,int l00,int l01,int l11,int l10) {}
    private static ClientLevel level;private static long built=Long.MIN_VALUE;private static List<Tile> tiles=List.of();private static RenderType type;
    private static ShadowMask sampledMask;
    private StormShadowRenderer() {}

    static boolean due(long last, long now) {
        // A first tick has no prior sample. Subtracting MIN_VALUE would wrap negative.
        return last == Long.MIN_VALUE || now < last || now - last >= REBUILD_TICKS;
    }

    static void tick(Air.State state,List<DistantStormLayout.Cue> source) {
        if(level!=state.level){forget();level=state.level;}
        if(!state.skyOpen||state.underwater||state.underground||!state.sunUp
                ||state.sunY<=DistantStormCloudShadow.MIN_SUN){built=Long.MIN_VALUE;tiles=List.of();return;}
        var mask=ShadowMaskSource.current(state);
        if(mask==null){forget();return;}
        if(mask==sampledMask&&!due(built,state.time))return;
        sampledMask=mask;
        built=state.time;var samples=new LinkedHashMap<Long,Sample>();var pos=new BlockPos.MutableBlockPos();
        var receivers=new java.util.ArrayList<Receiver>();
        int x0=(int)Math.floor((state.x-RADIUS)/STEP)*STEP,z0=(int)Math.floor((state.z-RADIUS)/STEP)*STEP;
        for(int z=z0;z<=state.z+RADIUS&&receivers.size()<MAX_SAMPLES;z+=STEP)for(int x=x0;x<=state.x+RADIUS&&receivers.size()<MAX_SAMPLES;x+=STEP) {
                if(!loaded(state.level,x,z))continue;
                int top=state.top(x,z);var fluid=state.level.getFluidState(pos.set(x,top,z));double y=StormShadowTerrain.surface(top,fluid.is(FluidTags.WATER),fluid.getHeight(state.level,pos));
                receivers.add(new Receiver(x,y,z));
        }
        if(receivers.isEmpty()){tiles=List.of();return;}
        CloudShadowVolume.Opacity shadow=(px,py,pz,pr)->CloudShadowVolume.maskOpacity(mask,px,py,pz,state.sunX,state.sunY,state.sunZ,pr);
        for(var receiver:receivers) {
                int x=receiver.x,z=receiver.z;double y=receiver.y;
                double cover=shadow.opacity(x,y,z,state.rain);
                pos.set(x,(int)Math.ceil(y),z);
                int alpha=shade(cover,x-state.x,z-state.z);
                long key=key(x,z);var sample=new Sample(x,y,z,alpha,LightCoordsUtil.getLightCoords(state.level,pos));
                samples.merge(key,sample,(a,b)->a.alpha>=b.alpha?a:b);
        }
        var out=new java.util.ArrayList<Tile>(samples.size());
        for(var a:samples.values()){var b=samples.get(key(a.x,a.z+STEP));var c=samples.get(key(a.x+STEP,a.z+STEP));var d=samples.get(key(a.x+STEP,a.z));
            if(b==null||c==null||d==null||!StormShadowTerrain.fits(a.y,b.y,c.y,d.y))continue;
            if((a.alpha|b.alpha|c.alpha|d.alpha)==0)continue;
            out.add(new Tile(a.x,a.z,a.y,b.y,c.y,d.y,a.alpha,b.alpha,c.alpha,d.alpha,a.light,b.light,c.light,d.light));
            if(out.size()==MAX_TILES)break;
        }
        tiles=List.copyOf(out);
    }

    // Adjacent faces share their edge samples, including fully unshaded samples.
    // Finish the fade one step inside the sampled radius even as the camera moves.
    static int shade(double cover,double dx,double dz) {
        double t=Math.clamp((RADIUS-STEP-Math.hypot(dx,dz))/(3*STEP),0,1);
        return (int)Math.round(36*Math.clamp(cover,0,CloudShadowVolume.MASK_CAP)*t*t*(3-2*t));
    }

    private static RenderType type(){
        // BANNER_PATTERN is TRANSLUCENT with reversed-depth GREATER_THAN_OR_EQUAL and depth writes disabled.
        // Use just the central opaque texel as a solid brush. The shared sky mask supplies the shape.
        // terrain still occludes the overlay and the overlay cannot occlude later geometry by writing depth.
        if(type==null)type=RenderTypes.bannerPattern(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/particle/storm_cloud.png"));
        return type;
    }

    public static void submit(LevelRenderState render,SubmitNodeCollector out) {
        var world=Minecraft.getInstance().level;if(world==null||world!=level||tiles.isEmpty()||!ShadowMaskSource.stillLive(world,sampledMask))return;
        var camera=render.cameraRenderState.pos;var frustum=render.cameraRenderState.cullFrustum;var pose=new PoseStack();pose.translate(-camera.x(),-camera.y(),-camera.z());
        out.submitCustomGeometry(pose,type(),(at,buffer)->{for(var tile:tiles){double lo=StormShadowTerrain.min(tile.y00,tile.y01,tile.y11,tile.y10)+LIFT,hi=StormShadowTerrain.max(tile.y00,tile.y01,tile.y11,tile.y10)+LIFT;if(!frustum.isVisible(new AABB(tile.x,lo-.1,tile.z,tile.x+STEP,hi+.1,tile.z+STEP)))continue;quad(buffer,at,tile);}});
    }
    static void forget(){sampledMask=null;level=null;built=Long.MIN_VALUE;tiles=List.of();}
    private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}
    private static boolean loaded(ClientLevel level,int x,int z){return level.hasChunk(x>>4,z>>4);}
    // One fixed sample, never a copy of the cloud sprite stretched over each terrain tile.
    static final float BRUSH_UV=8.5f/16;
    private static void quad(VertexConsumer b,PoseStack.Pose p,Tile t) {
        vertex(b,p,t.x,t.y00+LIFT,t.z,t.a00,t.l00);
        vertex(b,p,t.x,t.y01+LIFT,t.z+STEP,t.a01,t.l01);
        vertex(b,p,t.x+STEP,t.y11+LIFT,t.z+STEP,t.a11,t.l11);
        vertex(b,p,t.x+STEP,t.y10+LIFT,t.z,t.a10,t.l10);
    }
    private static void vertex(VertexConsumer b,PoseStack.Pose p,double x,double y,double z,int alpha,int light) {
        b.addVertex(p,(float)x,(float)y,(float)z).setColor(alpha<<24).setUv(BRUSH_UV,BRUSH_UV)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(p,0,1,0);
    }
}
