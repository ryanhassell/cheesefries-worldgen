package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** SMALL FAUNA 2.0.4 item 5 (SF2-5). Ground marks that an animal leaves as it moves: the sidewinder's J-marks, a garden snail's
 *  glisten line. CLIENT ONLY: the server knows nothing of them, a mark is a picture and not a thing.
 *
 *  <p>A per-level ring of at most {@link #MAX} ground quads. Each is born at the game tick it was put down and fades over
 *  {@link #FADE} ticks (two minutes) and is then gone; when the ring is full the oldest mark is overwritten, so the cost
 *  is bounded whatever the animals do. The animal's own renderer appends marks from the animal's own CLIENT positions
 *  ({@link #follow}): a mark is put down when the animal has moved {@code minDist} blocks and {@code minTicks} ticks since its
 *  last one, so a standing animal leaves nothing. The ring belongs to one {@code ClientLevel} (held weakly) and is cleared when
 *  another level is current or the game clock moves backwards.
 *
 *  <p>Drawn from the level renderer's feature submit ({@code SurfLevelRendererMixin}): two submits a frame at most, one per
 *  kind, marks nearer than {@link #DRAW_RANGE} blocks only. */
public final class TrackDecals {
    private TrackDecals() {}

    /** The most marks in a level. */
    public static final int MAX=256;
    /** Ticks a mark takes to fade out. */
    public static final int FADE=2400;
    /** The farthest a mark is drawn, blocks. */
    public static final double DRAW_RANGE=48;
    /** Height above the ground the quads lie (above a flat sprite's .01). */
    public static final float LIFT=.015F;

    /** What a mark looks like. {@code size}: the quad edge, blocks; {@code opacity}: the most opaque it is drawn. */
    public enum Kind {
        /** The sidewinder's J-shaped mark in the sand. */
        J_MARK("track/j_mark.png",.5F,.8F),
        /** The wet line a garden snail leaves. */
        GLISTEN("track/glisten.png",.5F,.55F);
        public final Identifier texture;public final float size,opacity;
        Kind(String path,float size,float opacity) {
            this.texture=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/entity/"+path);
            this.size=size;this.opacity=opacity;
        }
    }

    /** 1 when put down, falling in a straight line to 0 at {@link #FADE} ticks; 0 after. Pure. */
    public static float alpha(long born,long now) {
        long age=now-born;
        if(now<born||age<0||age>=FADE) return 0F;
        return 1F-(float)age/FADE;
    }

    /** The ring: parallel arrays, newest overwriting oldest. Pure; the level binding is the facade's. */
    public static final class Ring {
        private final double[] x=new double[MAX],y=new double[MAX],z=new double[MAX];
        private final float[] yaw=new float[MAX];
        private final byte[] kind=new byte[MAX];
        private final long[] born=new long[MAX];
        private final int[] light=new int[MAX];
        private int next,count;
        private long lastTick=Long.MIN_VALUE,epoch;

        // A rewind can happen while no animal is on screen. Observe both submissions and sightings.
        private void observe(long now) {
            if(now<lastTick) clear();
            lastTick=now;
        }

        public void add(double px,double py,double pz,float pyaw,Kind pkind,int plight,long now) {
            observe(now);
            x[next]=px;y[next]=py;z[next]=pz;yaw[next]=pyaw;kind[next]=(byte)pkind.ordinal();born[next]=now;light[next]=plight;
            next=(next+1)%MAX;
            if(count<MAX) count++;
        }
        /** Marks held (alive or not yet noticed to be faded). */
        public int size() {return count;}
        /** Marks still visible at {@code now}. */
        public int alive(long now) {
            observe(now);
            int n=0;
            for(int i=0;i<count;i++) if(alpha(born[i],now)>0F) n++;
            return n;
        }
        public void clear() {next=0;count=0;lastTick=Long.MIN_VALUE;epoch++;}
        /** Calls {@code each} for every mark of {@code which} that is alive. */
        public void forEach(Kind which,long now,Visitor each) {
            for(int i=0;i<count;i++) {
                if(kind[i]!=which.ordinal()) continue;
                float a=alpha(born[i],now);
                if(a<=0F) continue;
                each.mark(x[i],y[i],z[i],yaw[i],light[i],a);
            }
        }
        public interface Visitor {void mark(double x,double y,double z,float yaw,int light,float alpha);}
    }

    /** Remembers where each following animal last put a mark down. Pure. */
    public static final class Followers {
        private record Last(double x,double z,long tick) {}
        private final Map<Integer,Last> last=new HashMap<>();
        private long epoch;

        /** Puts a mark in {@code ring} when the animal has moved {@code minDist} blocks and {@code minTicks} ticks since its last
         *  mark. The first sighting only records the spot. Returns whether a mark was made. */
        public boolean follow(Ring ring,int id,double px,double py,double pz,float yaw,Kind kind,int light,long now,double minDist,int minTicks) {
            ring.observe(now);
            if(epoch!=ring.epoch) {last.clear();epoch=ring.epoch;}
            Last before=last.get(id);
            if(before==null) {remember(id,px,pz,now);return false;}
            if(now-before.tick<minTicks) return false;
            double dx=px-before.x,dz=pz-before.z;
            if(dx*dx+dz*dz<minDist*minDist||(dx==0&&dz==0)) return false;
            ring.add(px,py,pz,yaw,kind,light,now);
            remember(id,px,pz,now);
            return true;
        }
        private void remember(int id,double px,double pz,long now) {
            last.put(id,new Last(px,pz,now));
            if(last.size()>128) {
                for(Iterator<Last> it=last.values().iterator();it.hasNext();) if(now-it.next().tick>400) it.remove();
            }
        }
        public int tracked() {return last.size();}
        public void clear() {last.clear();}
    }

    // ---------------------------------------------------------------- the facade (the client level)

    private static final Ring RING=new Ring();
    private static final Followers FOLLOWERS=new Followers();
    private static WeakReference<Object> bound=new WeakReference<>(null);

    private static void bind(Object level) {
        if(bound.get()!=level) {RING.clear();FOLLOWERS.clear();bound=new WeakReference<>(level);}
    }
    public static void forget() {RING.clear();FOLLOWERS.clear();bound=new WeakReference<>(null);}

    /** Called by an animal's renderer for its own client position each frame it is extracted. */
    public static void follow(net.minecraft.client.multiplayer.ClientLevel level,int entityId,double x,double y,double z,float yaw,Kind kind,double minDist,int minTicks) {
        bind(level);
        int light=net.minecraft.util.LightCoordsUtil.getLightCoords(level,net.minecraft.core.BlockPos.containing(x,y+.5,z));
        FOLLOWERS.follow(RING,entityId,x,y,z,yaw,kind,light,level.getGameTime(),minDist,minTicks);
    }

    /** Called from the level renderer once a frame. */
    public static void submit(LevelRenderState render,SubmitNodeCollector out) {
        var level=net.minecraft.client.Minecraft.getInstance().level;
        if(level==null||bound.get()!=level) return;
        long now=level.getGameTime();
        if(RING.alive(now)==0) return;
        long epoch=RING.epoch;
        var cam=render.cameraRenderState.pos;
        for(Kind kind:Kind.values()) {
            var pose=new PoseStack();
            pose.translate(-cam.x(),-cam.y(),-cam.z());
            out.submitCustomGeometry(pose,RenderTypes.entityTranslucent(kind.texture),(at,buffer)->{
                if(epoch!=RING.epoch) return;
                RING.forEach(kind,now,(x,y,z,yaw,light,alpha)->{
                    double dx=x-cam.x(),dz=z-cam.z();
                    if(dx*dx+dz*dz>DRAW_RANGE*DRAW_RANGE) return;
                    quad(buffer,at,x,y+LIFT,z,yaw,kind.size/2F,light,(int)(alpha*kind.opacity*255F));
                });
            });
        }
    }

    /** One ground quad, centred at (x,y,z), turned by {@code yawDegrees}. */
    static void quad(VertexConsumer buffer,PoseStack.Pose pose,double x,double y,double z,float yawDegrees,float half,int light,int alpha255) {
        double rad=Math.toRadians(yawDegrees),s=Math.sin(rad),c=Math.cos(rad);
        int color=(Math.clamp(alpha255,0,255)<<24)|0xFFFFFF;
        float[][] corner={{-half,-half,0,0},{-half,half,0,1},{half,half,1,1},{half,-half,1,0}};
        for(float[] k:corner) {
            double rx=k[0]*c-k[1]*s,rz=k[0]*s+k[1]*c;
            buffer.addVertex(pose,(float)(x+rx),(float)y,(float)(z+rz)).setColor(color).setUv(k[2],k[3])
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,0,1,0);
        }
    }
}
