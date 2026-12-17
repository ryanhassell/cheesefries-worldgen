package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.WorldgenContent;

/** R384. The mirror: the sky underfoot, and the horizon gone.
 *
 *  WHAT A MIRROR IS, and why this is one rather than a picture of one. A flat sheet of water reflects the sky, and how
 *  much of the sky it returns against how much of the bed it shows through is FRESNEL'S: at a steep angle, looking
 *  straight down at your boots, water returns about two percent and you see the salt through it; at a grazing angle,
 *  looking out across the pan, it returns nearly all of it. Salar de Uyuni is the photograph everybody has seen for
 *  exactly that reason and no other -- it is level to the centimetre over ten thousand square kilometres, so the
 *  grazing angle goes on and on, and the far half of the view is sky. Nothing here is faked towards that picture: the
 *  reflectance is Schlick's approximation of the Fresnel term for water, evaluated per vertex against the real angle
 *  between the camera and that point of the sheet, and the far distance comes out as sky because the arithmetic says
 *  so. Which direction of sky is the exact mirror of the view ray in the plane of the film, and the plane of the film
 *  is exact because {@link org.realisticworldgen.planet.Salars} drew the floor under it to one datum.
 *
 *  WHAT IT IS NOT. It does not reflect the world -- not the rim of the basin, not a player, not a llama. Doing that
 *  means rendering the scene a second time into a texture, which is the single most expensive thing a renderer can be
 *  asked for, and on a salar it would buy almost nothing: there is nothing on the pan TO reflect, and the far half of
 *  the view is sky whichever way a player turns. The sky is the whole of the picture, and the sky is what this draws.
 *
 *  HOW IT IS DRAWN, which is R379's answer to the same question and the reason it is safe: a sheet of its own, a
 *  hundredth of a block over the film, submitted with the entities and the particles against BANNER_PATTERN's
 *  pipeline, which tests depth and does not write it. Vanilla's water block, its fluid and its texture are untouched,
 *  so removing the mod leaves the pan exactly as vanilla drew it, and nothing of this can sort against anything: every
 *  quad's four corners already carry the colour and the alpha they are to have. It samples the SURF's own authored
 *  tile ({@link SurfRenderer#FOAM}), which is a nearly solid mask with a texel of grain in it -- which is what a film
 *  of brine a centimetre deep over a salt crust looks like, and is the one thing an ideal mirror would get wrong.
 *
 *  COST. One biome lookup a frame off a salar, and nothing else: the gate is the camera's own biome. On one, it is a
 *  grid of {@link #STEP}-block quads out to {@link #RADIUS}, frustum-culled, with four sky evaluations a quad and no
 *  per-block work at all, because a salar's film is one plane and the whole sheet is at one height.
 *
 *  NOT SEEN IN A RUNNING GAME. No client has been launched on this branch. What is pinned instead is the arithmetic:
 *  {@code gradlew dryCountryReport} renders the same Fresnel-weighted sky return over the same generated pan from eye
 *  height, and the horizon goes. */
public final class SalarMirror {
    private SalarMirror() {}

    /** How far the sheet is drawn, in blocks, and the size of one quad of it. A mirror needs no detail -- the colour
     *  varies smoothly with the angle and nothing else -- so the quads are large and there are few of them. */
    public static final int RADIUS=112,STEP=4;
    /** How far the sheet is lifted over the film, in blocks: enough that it is never a coin toss per pixel against the
     *  water's own surface, and far less than a player can see. */
    public static final double LIFT=.012;
    /** Schlick's R0 for air to water (n = 1.333): the two percent that comes back when you look straight down. */
    public static final double R0=.020;
    /** How much darker the sky is towards the horizon than overhead, which is what makes the returned sheet read as a
     *  sky and not as a wash of one colour. */
    public static final double HORIZON=.72;
    /** How many blocks under the camera the film may be and still be the one the camera is standing on. */
    private static final int LOOK_DOWN=5;

    private static RenderType type;
    /** The sheet's render type. */
    public static RenderType type() {
        if(type==null) type=RenderType.create("realistic_worldgen_salar_mirror",
                RenderSetup.builder(RenderPipelines.BANNER_PATTERN).withTexture("Sampler0",SurfRenderer.FOAM)
                        .useLightmap().sortOnUpload().createRenderSetup());
        return type;
    }

    /** Schlick's approximation of the Fresnel reflectance of water at a view whose cosine to the surface normal is
     *  {@code cos}: two percent looking straight down, everything at a grazing angle. */
    public static double reflectance(double cos) {
        double c=Math.clamp(cos,0,1);
        double f=1-c;
        return R0+(1-R0)*f*f*f*f*f;
    }
    /** How bright the sky is at an elevation, 0 at the horizon and 1 overhead, as a share of the zenith colour. */
    public static double skyBand(double elevation) {
        return HORIZON+(1-HORIZON)*Math.clamp(elevation,0,1);
    }

    /** Called from the level renderer once a frame, with the collector it is filling. */
    public static void submit(LevelRenderState level,SubmitNodeCollector out) {
        var client=Minecraft.getInstance();
        var world=client.level;
        if(world==null) return;
        var camera=level.cameraRenderState.pos;
        var eye=new BlockPos((int)Math.floor(camera.x()),(int)Math.floor(camera.y()),(int)Math.floor(camera.z()));
        if(!world.getBiome(eye).is(WorldgenContent.SALAR_BIOME)) return;
        // The film's own plane, found once: a salar is level, so the water the camera is standing in or over is the
        // water everywhere. Under the sheet there is nothing to draw.
        int film=Integer.MIN_VALUE;
        for(int dy=1;dy>=-LOOK_DOWN;dy--) {
            var at=eye.offset(0,dy,0);
            if(world.getBlockState(at).is(Blocks.WATER)) {film=at.getY();break;}
        }
        if(film==Integer.MIN_VALUE) return;
        double surface=film+1+LIFT;
        if(camera.y()<surface) return;
        float partial=client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        // VANILLA'S OWN sky colour for this frame, off the render state the sky was drawn from, with the warm band of
        // a sunrise or a sunset blended into the low elevations exactly as the sky itself carries it. Taken from
        // anywhere else the two would not match, and a mirror whose blue is a shade off the sky's is not a mirror --
        // it is a pale blue floor with a visible horizon, which is the one thing R384 asks for the absence of.
        var skyState=level.skyRenderState;
        if(skyState==null||skyState.skyColor==null) return;
        var sky=skyState.skyColor;
        var dawn=skyState.sunriseAndSunsetColor;
        // Rain takes the mirror away, which is true of every mirror and of this one twice over: the sheet is stippled
        // by the drops falling into it.
        double clear=1-.8*world.getRainLevel(partial);
        if(clear<=.05) return;
        var frustum=level.cameraRenderState.cullFrustum;
        var pose=new PoseStack();
        pose.translate(-camera.x(),-camera.y(),-camera.z());
        int light=LightCoordsUtil.getLightCoords(world,new BlockPos(eye.getX(),film+1,eye.getZ()));
        int base=(int)Math.floor(camera.x()/STEP)*STEP,baseZ=(int)Math.floor(camera.z()/STEP)*STEP;
        final int filmY=film;
        final org.joml.Vector4fc warm=dawn;
        // Over the water and not under it: see SurfRenderer.overWater. Drawn in the ordinary translucent phase, which
        // 26.3 runs BEFORE the water, the film's sky was being covered by the very water it is a reflection on.
        SurfRenderer.overWater(out,pose,type(),(at,buffer)->{
            var pos=new BlockPos.MutableBlockPos();
            for(int z=baseZ-RADIUS;z<baseZ+RADIUS;z+=STEP) for(int x=base-RADIUS;x<base+RADIUS;x+=STEP) {
                if(!frustum.isVisible(new net.minecraft.world.phys.AABB(x,surface-.5,z,x+STEP,surface+.5,z+STEP))) continue;
                // Only over the pan's own film: a quad whose middle is not water is over crust, a ridge or the shore.
                if(!world.getBlockState(pos.set(x+STEP/2,filmY,z+STEP/2)).is(Blocks.WATER)) continue;
                int c00=corner(camera,sky,warm,clear,x,surface,z),c10=corner(camera,sky,warm,clear,x+STEP,surface,z);
                int c11=corner(camera,sky,warm,clear,x+STEP,surface,z+STEP),c01=corner(camera,sky,warm,clear,x,surface,z+STEP);
                // The entity shadow's own winding for a face pointing up.
                vertex(buffer,at,x,surface,z,c00,light);
                vertex(buffer,at,x,surface,z+STEP,c01,light);
                vertex(buffer,at,x+STEP,surface,z+STEP,c11,light);
                vertex(buffer,at,x+STEP,surface,z,c10,light);
            }
        });
    }

    /** The colour and alpha the film returns at one corner of one quad: the sky in the mirrored direction, at the
     *  reflectance the real angle gives. */
    private static int corner(net.minecraft.world.phys.Vec3 camera,org.joml.Vector3fc sky,org.joml.Vector4fc warm,
                              double clear,double x,double y,double z) {
        double dx=x-camera.x(),dy=y-camera.y(),dz=z-camera.z();
        double len=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(len<1e-6) len=1e-6;
        // The cosine to the surface's own normal, which is straight up because the pan is level.
        double cos=Math.abs(dy)/len;
        double alpha=reflectance(cos)*clear;
        // The reflected ray leaves the film at the same elevation on the other side of it: that is the sky this point
        // is showing, and its elevation is the cosine we already have.
        double band=skyBand(cos);
        double r=sky.x()*band,g=sky.y()*band,b=sky.z()*band;
        // A sunrise or a sunset is a band at the horizon, so it belongs to the grazing angles and to nothing else --
        // which on a salar is most of the view, and is why the photographs everyone has seen are taken at dusk.
        if(warm!=null&&warm.w()>0) {
            double t=warm.w()*(1-Math.clamp(cos*3.2,0,1));
            r=r*(1-t)+warm.x()*t;g=g*(1-t)+warm.y()*t;b=b*(1-t)+warm.z()*t;
        }
        int a=(int)Math.round(Math.clamp(alpha,0,1)*255);
        return a<<24|(int)Math.round(Math.clamp(r,0,1)*255)<<16
                |(int)Math.round(Math.clamp(g,0,1)*255)<<8|(int)Math.round(Math.clamp(b,0,1)*255);
    }
    private static void vertex(VertexConsumer buffer,PoseStack.Pose at,double x,double y,double z,int colour,int light) {
        buffer.addVertex(at,(float)x,(float)y,(float)z).setColor(colour)
                .setUv(0,0).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(at,0,1,0);
    }
}
