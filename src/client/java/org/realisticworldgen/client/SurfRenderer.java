package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.surf.SurfMesh;
import org.realisticworldgen.surf.SurfView;

/** R379. Puts the surf into the frame, and changes nothing else about it.
 *
 *  Vanilla's water is not touched: not the block, not its fluid, not its texture. This is a sheet of its own, a few
 *  hundredths of a block above the water's rendered surface, submitted as custom geometry. Because it is its own sheet,
 *  five wave trains, the foam they leave and the light off them are all one layer over the same water, and taking the
 *  mod out leaves the water exactly as vanilla drew it.
 *
 *  AFTER THE WATER, NOT BEFORE IT. Custom geometry that blends goes, by default, into the translucent phase that 26.3
 *  draws BEFORE the translucent terrain -- so vanilla's water was being laid over the surf at its own alpha: every
 *  crest and whitecap came out dimmed and tinted blue as if it were under the surface, while the swash on dry sand,
 *  with no water over it, did not, and the sheet changed brightness at the waterline. It is handed instead to the
 *  phase drawn after the terrain, where the game puts its own translucent particles; under improved transparency that
 *  phase and the old one are the same order-independent pass, so one path serves both settings.
 *
 *  THE DEPTH BUFFER. Drawn against BANNER_PATTERN's pipeline, which tests depth and does not write it. Testing is what
 *  puts the surf behind a boat, a pier or a hill; not writing is what stops one quad of it hiding another, and there
 *  is nothing left to sort because everything overlapping at a point was composited into that point's colour before
 *  any of it became geometry. The lift off the water keeps the two sheets apart; 26.3's depth is reversed, so the lift
 *  holds at the far end of the wave distance as well as it does underfoot.
 *
 *  THE LIGHT is per vertex, from the air over the water round each corner, read when the field is built
 *  ({@link SurfMesh#light}). It used to be one value per quad, read from the block at the quad's corner: at a distance,
 *  where a quad is four or eight blocks wide, that block was often the beach -- solid, unlit -- and the quad came out
 *  black, and under a cliff or a tree the shade stepped quad by quad and jumped as the quads changed size with the eye.
 *
 *  THE TEXTURE is one authored 16x16 foam tile per block, in four variants and eight turns picked by the block's own
 *  coordinates. Without that a coast is one stamp repeated; with it no two blocks of foam are alike. */
public final class SurfRenderer {
    private SurfRenderer() {}
    public static final Identifier FOAM=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/environment/surf_foam.png");
    private static RenderType type;

    static RenderType type() {
        if(type==null) type=RenderType.create("realistic_worldgen_surf",RenderSetup.builder(RenderPipelines.BANNER_PATTERN)
                .withTexture("Sampler0",FOAM).useLightmap().sortOnUpload().createRenderSetup());
        return type;
    }

    /** Hands a sheet of custom geometry to the phase drawn AFTER the translucent terrain, so it lies over vanilla's
     *  water rather than under it. Falls back to the ordinary call if the collector is not the level's own storage. */
    public static void overWater(SubmitNodeCollector out,PoseStack pose,RenderType type,SubmitNodeCollector.CustomGeometryRenderer draw) {
        if(out instanceof SubmitNodeStorage storage)
            storage.order(0).afterTerrain.submit(new CustomFeatureRenderer.Submit(pose.last().copy(),type,draw));
        else out.submitCustomGeometry(pose,type,draw);
    }

    /** Called from the level renderer once a frame, with the collector it is filling. */
    public static void submit(LevelRenderState level,SubmitNodeCollector out) {
        if(!WaveDistance.enabled()) return;
        var client=Minecraft.getInstance();
        var world=client.level;
        if(world==null) return;
        var camera=level.cameraRenderState.pos;
        var sea=Surf.sea(world,camera.x(),camera.z());
        if(sea==null) return;
        var was=Surf.fading();
        float fade=Surf.fade(sea);
        float partial=client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var view=new SurfView().at((world.getGameTime()+(double)partial)/20.0).eye(camera.x(),camera.y(),camera.z())
                .distance(WaveDistance.blocks());
        sun(world,camera,view,partial);
        var frustum=level.cameraRenderState.cullFrustum;
        double lo=world.getMinY(),hi=world.getMaxY()+1;
        var pose=new PoseStack();
        pose.translate(-camera.x(),-camera.y(),-camera.z());
        overWater(out,pose,type(),(at,buffer)->{
            SurfMesh.Tiles tiles=(x0,z0,x1,z1)->frustum.isVisible(new AABB(x0,lo,z0,x1,hi,z1));
            SurfMesh.Sink sink=new SurfMesh.Sink() {
                @Override public void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01) {
                    quad(x0,z0,x1,z1,y,c00,c10,c11,c01,240<<8,240<<8,240<<8,240<<8);
                }
                @Override public void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01,
                                           int l00,int l10,int l11,int l01) {
                    int turn=SurfMesh.turn((int)Math.floor(x0),(int)Math.floor(z0)),variant=SurfMesh.variant((int)Math.floor(x0),(int)Math.floor(z0));
                    float v0=variant/(float)SurfMesh.VARIANTS,v1=(variant+1F)/SurfMesh.VARIANTS;
                    // The entity shadow's own winding for a face pointing up, so the surf is never the one quad in
                    // the frame that is culled from the side a player is standing on.
                    vertex(buffer,at,x0,y,z0,c00,turn,0,0,v0,v1,light(l00),0,1,0);
                    vertex(buffer,at,x0,y,z1,c01,turn,0,1,v0,v1,light(l01),0,1,0);
                    vertex(buffer,at,x1,y,z1,c11,turn,1,1,v0,v1,light(l11),0,1,0);
                    vertex(buffer,at,x1,y,z0,c10,turn,1,0,v0,v1,light(l10),0,1,0);
                }
                @Override public void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01) {
                    wall(x0,z0,x1,z1,y0,y1,c00,c10,c11,c01,240<<8);
                }
                @Override public void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01,int l) {
                    int turn=SurfMesh.turn((int)Math.floor(x0),(int)Math.floor(z0)),variant=SurfMesh.variant((int)Math.floor(x0),(int)Math.floor(z0));
                    float v0=variant/(float)SurfMesh.VARIANTS,v1=(variant+1F)/SurfMesh.VARIANTS;
                    float nx=z1-z0,nz=x0-x1,len=(float)Math.sqrt(nx*nx+nz*nz);
                    if(len>1e-4F) {nx/=len;nz/=len;}
                    int light=light(l);
                    vertex(buffer,at,x0,y0,z0,c00,turn,0,0,v0,v1,light,nx,0,nz);
                    vertex(buffer,at,x1,y0,z1,c10,turn,1,0,v0,v1,light,nx,0,nz);
                    vertex(buffer,at,x1,y1,z1,c11,turn,1,1,v0,v1,light,nx,0,nz);
                    vertex(buffer,at,x0,y1,z0,c01,turn,0,1,v0,v1,light,nx,0,nz);
                }
            };
            try {
                SurfMesh.water(sea.near(),sea.far(),was==null||fade>=1?null:was.near(),was==null||fade>=1?null:was.far(),
                        fade,view,-1,tiles,sink);
            } catch(RuntimeException e) {
                // A frame of surf is not worth a crash. Said once, so a fault that repeats every frame is one line.
                if(!warned) {warned=true;RealisticWorldgen.LOGGER.warn("Surf skipped a frame",e);}
            }
        });
    }
    private static boolean warned;

    /** The sun the sky is actually drawn with, as {@link AirWind} reads it, and how much of it reaches the water. */
    static void sun(net.minecraft.client.multiplayer.ClientLevel world,Vec3 camera,SurfView view,float partial) {
        float degrees;
        try {degrees=world.environmentAttributes().getValue(EnvironmentAttributes.SUN_ANGLE,camera);}
        catch(RuntimeException e) {degrees=0;}
        double a=Math.toRadians(degrees);
        float x=(float)-Math.sin(a),y=(float)Math.cos(a);
        float clear=1-.9F*world.getRainLevel(partial);
        view.sun(x,y,0,clear*org.realisticworldgen.surf.SurfWaves.step(0F,.12F,y));
    }

    /** {@code sky << 8 | block} in sixteenths of a level, as the mesh gives it, into the game's smooth light. */
    static int light(int packed) {return LightCoordsUtil.smoothPack(packed&255,packed>>8&255);}

    /** One vertex, with the tile turned into one of its eight orientations: flip u, flip v, swap the two. */
    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,float x,float y,float z,int colour,
                               int turn,int u,int v,float v0,float v1,int light,float nx,float ny,float nz) {
        float a=SurfMesh.turnedU(turn,u,v),b=SurfMesh.turnedV(turn,u,v);
        buffer.addVertex(pose,x,y,z).setColor(colour).setUv(a,v0+(v1-v0)*b)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,nx,ny,nz);
    }
}
