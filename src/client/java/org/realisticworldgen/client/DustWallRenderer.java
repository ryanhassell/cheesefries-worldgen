package org.realisticworldgen.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.util.ARGB;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.gpu.CloudPipelines;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.client.clouds.FarPlane;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Draws the haboob's dust wall ({@link DustWallGeometry}) from {@code SurfLevelRendererMixin.submitFeatures} TAIL, on the tornado
 *  funnel's proven route: the funnel's no-fog pipeline (entity vertex format, translucent, reverse-Z depth test so
 *  near terrain still hides it, drawn after clouds from the cloud hook, a shader that applies no vanilla fog and no lightmap and keeps soft alpha), the textures bound LINEAR and
 *  REPEAT so a magnified texel blurs instead of stepping.
 *
 *  Each tick it reads the ground under every column of the curtains from the loaded chunks (the wall's last ground where they are not
 *  loaded) and eases toward it; each frame it interpolates the wall's front between ticks and builds the quads. Both windings of every
 *  quad are emitted, since the pipeline culls back faces and the viewer may be on either side.
 *
 *  Cost per frame: at most {@link DustWallGeometry#MAX_QUADS} quads (twice that in vertices), one build of about a millisecond or less,
 *  two draw calls. Nothing is drawn with no wall. */
public final class DustWallRenderer {
    private static final DustWallGeometry.Params P=new DustWallGeometry.Params();
    private static final DustWallGeometry.Scene SCENE=new DustWallGeometry.Scene();
    // Keep the main depth buffer untouched. The isolated cloud target needs the wall's depth for
    // vanilla's OIT blit, including pixels where there was no cloud to supply depth behind the wall.
    private static final RenderPipeline PIPELINE=pipeline("pipeline/dust_wall",false);
    private static final RenderPipeline CLOUD_LAYER=pipeline("pipeline/dust_wall_layer",true);

    private static RenderPipeline pipeline(String location,boolean writeDepth) {
        return RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,location))
            .withVertexShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"core/rwg_tornado"))
            .withFragmentShader(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"core/rwg_tornado"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withVertexBinding(0,DefaultVertexFormat.ENTITY)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL,writeDepth))
            .build();
    }
    private static final String[] TEXTURE={"dust_wall_sheet","dust_wall_billow"};
    private static final RenderType[] TYPES=new RenderType[2];
    private static ClientLevel level;
    private static long grounded=Long.MIN_VALUE;
    private static boolean seeded,tracking;
    private static final org.realisticworldgen.planet.atmosphere.WeatherSample WEATHER=new org.realisticworldgen.planet.atmosphere.WeatherSample();
    private static double exposure,previousOpacity,opacity,transport,lastX,lastZ;
    private static String debug="no wall";

    private DustWallRenderer() {}

    /** One line of what the last frame drew (fixture notes; the game does not use it). */
    static String debugLine() {return debug;}

    private static RenderType type(int layer) {
        var cached=TYPES[layer];
        if(cached!=null) return cached;
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/weather/dust_wall/"+TEXTURE[layer]+".png");
        var setup=RenderSetup.nonOitBuilder(PIPELINE).withForcedSolidModelPhase()
                .withTexture("Sampler0",id,()->RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR))
                .sortOnUpload().createRenderSetup();
        var type=RenderType.create("realistic_worldgen_dust_wall_"+TEXTURE[layer],setup);
        TYPES[layer]=type;
        return type;
    }

    /** The loaded ground under one world column, or {@code fallback} when the chunk is not there (or is still empty). */
    private static double groundAt(ClientLevel world,double x,double z,double fallback) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        if(!world.getChunkSource().hasChunk(bx>>4,bz>>4)) return fallback;
        int h=Heights.free(world,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,bx,bz);
        return h<=world.getMinY()+2?fallback:h;
    }

    /** Once a client tick: the ground under every column of every sheet, eased so a column coming into view does not jump. */
    private static void refreshGround(ClientLevel world,SandLook.Wall wall,double camX,double camY,double camZ) {
        // Where the chunks are not loaded the ground is the wall's last known ground; a wall that has none yet (or an empty chunk's world
        // floor) takes the ground under the camera, as the funnel does.
        double fallback=wall.ground()>world.getMinY()+2?wall.ground():groundAt(world,camX,camZ,camY-2);
        double px=-wall.dz(),pz=wall.dx();
        double time=world.getGameTime()/20.0;
        for(int s=0;s<DustWallGeometry.SHEETS;s++) {
            for(int c=0;c<=DustWallGeometry.COLUMNS;c++) {
                double t=DustWallGeometry.along(c);
                double back=DustWallGeometry.BACK[s]-DustWallGeometry.groundOffset(c,time);
                double x=wall.x()-wall.dx()*back+px*t,z=wall.z()-wall.dz()*back+pz*t;
                double g=groundAt(world,x,z,fallback);
                P.ground[s][c]=seeded?P.ground[s][c]+(g-P.ground[s][c])*.35:g;
            }
        }
        seeded=true;
    }

    /** Called from the level renderer once a frame. Nothing it does may throw into LevelRenderer.renderLevel: the whole submit is guarded and a failure stops the wall for the session. */
    public static void submit(LevelRenderState render,SubmitNodeCollector out) {
        DustWallGuard.runWall("DustWallRenderer.submit",()->submitUnguarded(render,out));
    }

    private static void submitUnguarded(LevelRenderState render,SubmitNodeCollector out) {
        retire();
        var wall=SandLook.wall();
        var minecraft=Minecraft.getInstance();
        var world=minecraft.level;
        if(world==null) {level=null;tracking=false;SandLook.exposure(1);return;}
        long now=world.getGameTime();
        var camera=render.cameraRenderState.pos;
        if(level!=world||now<grounded) {level=world;tracking=false;grounded=Long.MIN_VALUE;}
        if(wall==null) {
            tracking=false;debug="no wall";
            // An event can still drive fog and sound when rain stalls the wall.
            if(grounded!=now) {
                grounded=now;
                var event=LocalWeatherView.events(world);
                exposure=SandstormFogPolicy.strength(event)>0
                        ?DustWallClimate.at(world,camera.x(),camera.y(),camera.z(),event,WEATHER):1;
            }
            SandLook.exposure(exposure);
            return;
        }
        if(now!=grounded||!tracking) {
            var event=LocalWeatherView.events(world);
            boolean fresh=!tracking||now-grounded>80||Math.hypot(wall.prevX()-lastX,wall.prevZ()-lastZ)>2*(now-grounded)+2;
            tracking=true;
            if(fresh) {
                seeded=false;
                previousOpacity=opacity=0;
                // Only raw transport lacks a latched event strength. Keep its mass through packet expiry.
                transport=wall.strength()>0||SandstormFogPolicy.strength(event)>0?0:AeolianDustView.strength(world,now);
            }
            lastX=wall.x();lastZ=wall.z();
            grounded=now;
            exposure=DustWallClimate.at(world,camera.x(),camera.y(),camera.z(),event,WEATHER);
            SandLook.exposure(exposure);
            previousOpacity=opacity;
            double amount=DustWallClimate.target(wall.strength(),transport,SandLook.wallDistance,exposure);
            opacity=DustWallClimate.approach(opacity,amount);
            if(!(exposure>0)) previousOpacity=opacity=0;
            if(opacity>0||previousOpacity>0) refreshGround(world,wall,camera.x(),camera.y(),camera.z());
            else seeded=false;
        }
        float partial=render.worldPartialTicks;
        var p=P;
        p.opacity=previousOpacity+(opacity-previousOpacity)*Math.clamp(partial,0,1);
        if(!(p.opacity>0)) {debug="dust hidden";return;}
        long t0=System.nanoTime();
        p.frontX=wall.prevX()+(wall.x()-wall.prevX())*partial;
        p.frontZ=wall.prevZ()+(wall.z()-wall.prevZ())*partial;
        p.dx=wall.dx();p.dz=wall.dz();
        p.camX=camera.x();p.camY=camera.y();p.camZ=camera.z();
        p.depthFar=render.cameraRenderState.depthFar>0?render.cameraRenderState.depthFar
                :FarPlane.depthFar(minecraft.options.getEffectiveRenderDistance(),128);
        p.time=(now+partial)/20.0;
        double rain=Math.clamp(world.getRainLevel(partial),0,1);
        double night=Math.clamp(world.getSkyDarken()/11F,0,1);
        p.rain=rain;
        p.brightness=(float)((1-.55*night)*(1-.2*rain));
        p.r=wall.r();p.g=wall.g();p.b=wall.b();
        int fog=CloudFog.color();
        p.haze[0]=(fog>>16&255)/255F;p.haze[1]=(fog>>8&255)/255F;p.haze[2]=(fog&255)/255F;
        DustWallGeometry.build(p,SCENE);
        long ns=System.nanoTime()-t0;
        debug=String.format(java.util.Locale.ROOT,"DUST-WALL quads %d (sheets %d billows %d) buildMs %.3f front %.0f,%.0f wallDistance %.0f ground0 %.0f rain %.2f fogEnd %.0f",
                SCENE.total(),SCENE.layers[DustWallGeometry.SHEET].quads,SCENE.layers[DustWallGeometry.BILLOW].quads,ns/1e6,p.frontX,p.frontZ,
                SandLook.wallDistance,P.ground[0][DustWallGeometry.COLUMNS/2],rain,CloudFog.environmentalEnd());
        // Billows lie behind the face sheet for a camera in front of the wall, so they are drawn first there and last once the camera is inside.
        double along=SandLook.wallDistance;
        boolean billowFirst=along>DustWallGeometry.BACK[1];
        int[] order=billowFirst?new int[]{DustWallGeometry.BILLOW,DustWallGeometry.SHEET}:new int[]{DustWallGeometry.SHEET,DustWallGeometry.BILLOW};
        boolean cloudHookDraws=minecraft.options.cloudStatus().get()!=CloudStatus.OFF&&ARGB.alpha(render.cloudColor)>0&&CloudStyleRouter.suppressVanilla();
        if(DustWallGuard.useAfterClouds(cloudHookDraws)) {
            boolean[] uploaded={false};
            DustWallGuard.run("DustWallRenderer.upload",()->uploaded[0]=upload(order));
            if(uploaded[0]) return;
            abandon();   // not uploaded (a failure, or nothing to draw): this frame takes the feature route below
        }
        // No cloud hook draws this frame (clouds off, or vanilla's own): the translucent-feature route, depth-tested and writing no depth.
        for(int layer:order) {
            if(SCENE.layers[layer].quads==0) continue;
            var mesh=SCENE.layers[layer];
            SurfRenderer.overWater(out,new PoseStack(),type(layer),(pose,buffer)->draw(pose,buffer,mesh));
        }
    }

    // ---- the post-cloud route -------------------------------------------------------------------------------------------------------------
    // The game draws the clouds (opaque, depth-written) after every translucent feature, so a wall submitted as a feature is painted over by
    // each cloud behind it, and a wall that WRITES depth to stop that culls every cloud, raindrop and particle drawn after it wherever its
    // faint fragments fall. So the meshes are uploaded here and drawn from the cloud hook, right after the clouds: depth-tested (nearer clouds
    // and terrain hide it, farther clouds show through it). Only the separate cloud layer writes depth.
    //
    // PASS DISCIPLINE (the first real run crashed with "Close the existing render pass before performing additional commands"): everything
    // that can create, grow or load a GPU resource happens in upload(), called from submitFeatures (LevelRenderer.renderLevel, before the
    // frame's passes open): the texture fetch, the pipeline compile, the shared quad index buffer's growth and the vertex buffer creation.
    // The draw (drawAfterClouds) only binds and issues commands on what upload() resolved. The one buffer write left in a pass is
    // DynamicUniforms.writeTransform, the same call vanilla's CloudRenderer.render makes in the same pass at the same hook, and it needs the
    // frame's final model-view matrix, which does not exist yet at submit time.
    private record Retired(long frame,GpuBuffer[] buffers) {}
    private static final java.util.ArrayDeque<Retired> RETIRED=new java.util.ArrayDeque<>();
    private static final GpuBuffer[] PENDING=new GpuBuffer[2];
    private static final int[] PENDING_QUADS=new int[2];
    /** Resolved by upload(), outside any pass, every frame (so a resource reload never leaves a closed texture here). */
    private static final TextureHandle[] PENDING_TEX=new TextureHandle[2];
    private static CompiledRenderPipeline pendingPipeline;
    private static int pendingIndexCount;
    private static int[] pendingOrder={0,1};
    private static boolean havePending,drawn;
    private static long frames;

    /** Hands last frame's buffers to the retire queue (closed four frames later, once the GPU is done with them) and closes the due ones. */
    private static void retire() {
        frames++;
        if(havePending) {RETIRED.add(new Retired(frames,PENDING.clone()));java.util.Arrays.fill(PENDING,null);havePending=false;}
        while(!RETIRED.isEmpty()&&frames-RETIRED.peek().frame()>=4) {
            for(var b:RETIRED.poll().buffers()) if(b!=null&&!b.isClosed()) b.close();
        }
    }

    /** Drops this frame's pending draw (a failure while uploading): the buffers go to the retire queue. */
    private static void abandon() {
        havePending=false;
        for(int l=0;l<2;l++) if(PENDING[l]!=null) {RETIRED.add(new Retired(frames,new GpuBuffer[]{PENDING[l]}));PENDING[l]=null;}
        pendingPipeline=null;java.util.Arrays.fill(PENDING_TEX,null);
    }

    /** Runs outside any render pass (submitFeatures). Returns false when the wall cannot take the post-cloud route this frame. */
    private static boolean upload(int[] order) {
        int size=DefaultVertexFormat.ENTITY.getVertexSize();
        var textures=Minecraft.getInstance().getTextureManager();
        for(int l=0;l<2;l++) PENDING_TEX[l]=textures.getTexture(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/weather/dust_wall/"+TEXTURE[l]+".png"));
        pendingPipeline=CloudPipelines.compiled(Minecraft.getInstance().gameRenderer.useImprovedTransparency()?CLOUD_LAYER:PIPELINE);
        if(pendingPipeline==null) return false;
        int most=0;
        for(int layer=0;layer<2;layer++) {PENDING_QUADS[layer]=SCENE.layers[layer].quads*2;most=Math.max(most,PENDING_QUADS[layer]);}
        if(most==0) return false;
        // May create or grow the shared index buffer: legal only with no pass open, which is why it is here and not in the draw.
        pendingIndexCount=most*6;
        if(RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(pendingIndexCount)==null) return false;
        for(int layer=0;layer<2;layer++) {
            var m=SCENE.layers[layer];
            if(m.quads==0) continue;
            try(var bytes=ByteBufferBuilder.exactlySized(m.quads*8*size)) {
                var builder=new BufferBuilder(bytes,PrimitiveTopology.QUADS,DefaultVertexFormat.ENTITY);
                draw(null,builder,m);
                try(var mesh=builder.buildOrThrow()) {
                    final int l=layer;
                    PENDING[layer]=RenderSystem.getDevice().createBuffer(()->"rwg dust wall "+TEXTURE[l],GpuBuffer.USAGE_VERTEX,mesh.vertexBuffer());
                }
            }
        }
        pendingOrder=order;havePending=true;drawn=false;
        return true;
    }

    /** Whether {@link #drawAfterClouds} has everything it needs without creating anything (the index storage is checked, not grown). */
    private static boolean readyToDraw() {
        if(!havePending||drawn||pendingPipeline==null||pendingIndexCount==0) return false;
        return RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).hasStorage(pendingIndexCount);
    }

    /** Called by the cloud hook inside the active cloud pass, right after the clouds. Only binds and draws what upload() resolved. */
    public static void drawAfterClouds(RenderPass pass) {
        if(!readyToDraw()) return;
        drawn=true;
        var indices=RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer=indices.getBuffer();   // the no-argument form never creates or grows
        if(indexBuffer==null||indexBuffer.isClosed()) return;
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(pendingPipeline);
        pass.setUniform("DynamicTransforms",RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy()));
        pass.setIndexBuffer(indexBuffer,indices.type());
        var sampler=RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
        for(int layer:pendingOrder) {
            var buffer=PENDING[layer];
            if(buffer==null||buffer.isClosed()||PENDING_QUADS[layer]==0) continue;
            TextureHandle texture=PENDING_TEX[layer];
            if(texture==null) continue;
            pass.setUniform("Sampler0",texture.textureView(),sampler);
            pass.setVertexBuffer(0,buffer.slice());
            pass.drawIndexed(PENDING_QUADS[layer]*6,1,0,0,0);
        }
    }

    /** The cloud hook's call (inside the active cloud pass): guarded, so a failure latches the route off instead of crashing. */
    public static void drawAfterCloudsGuarded(RenderPass pass) {
        if(DustWallGuard.postCloudOff()) return;
        DustWallGuard.run("DustWallRenderer.drawAfterClouds",()->drawAfterClouds(pass));
    }

    /** Both windings of every quad: the pipeline culls back faces and the viewer may be on either side. {@code pose} null: vertices as they are. */
    private static void draw(PoseStack.Pose pose,VertexConsumer buffer,DustWallGeometry.Mesh m) {
        for(int q=0;q<m.quads;q++) {
            int i=q*4;
            for(int k=0;k<4;k++) vertex(buffer,pose,m,i+k);
            for(int k=3;k>=0;k--) vertex(buffer,pose,m,i+k);
        }
    }

    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,DustWallGeometry.Mesh m,int i) {
        var v=pose==null?buffer.addVertex(m.x[i],m.y[i],m.z[i]):buffer.addVertex(pose,m.x[i],m.y[i],m.z[i]);
        v.setColor(m.argb[i]).setUv(m.u[i],m.v[i]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT);
        if(pose==null) v.setNormal(0,1,0); else v.setNormal(pose,0,1,0);
    }
}
