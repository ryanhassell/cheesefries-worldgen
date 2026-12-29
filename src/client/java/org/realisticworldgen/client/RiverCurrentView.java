package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverCurrentPackets;
import org.realisticworldgen.fabric.RiverCurrentRuntime;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.surf.RapidSprayModel;
import org.realisticworldgen.surf.SurfField;
import java.util.concurrent.atomic.AtomicReference;

/** Immutable current snapshot safe for chunk render workers and ordinary client fluid queries. */
public final class RiverCurrentView {
    private record Chunk(int x, int z, RiverCurrentPackets.Column[] columns) {}

    // Payloads contain changes within a square of known size. Index it directly instead of
    // hashing a boxed chunk position for every water block visited by the section builder.
    static final class Window {
        private static final int R = RiverCurrentPackets.RADIUS_CHUNKS;
        private static final int SIDE = 2 * R + 1;
        private final int centreX, centreZ;
        private final Chunk[] cells = new Chunk[SIDE * SIDE];

        Window(Window previous, RiverCurrentPackets.State packet) {
            centreX = packet.centreX();
            centreZ = packet.centreZ();
            // Chunk contents never change after publication. A worker can finish using the
            // previous window while the client thread installs a shifted or partial update.
            if (previous != null) for (var chunk : previous.cells) {
                if (chunk == null) continue;
                int i = index(chunk.x, chunk.z);
                if (i >= 0) cells[i] = chunk;
            }
            for (var sent : packet.chunks()) {
                int i = index(sent.x(), sent.z()); // validated by State
                if (sent.columns().isEmpty()) {
                    cells[i] = null;
                    continue;
                }
                var columns = new RiverCurrentPackets.Column[256];
                for (var c : sent.columns()) columns[c.local()] = c;
                cells[i] = new Chunk(sent.x(), sent.z(), columns);
            }
        }

        private int index(int x, int z) {
            long dx = (long) x - centreX + R, dz = (long) z - centreZ + R;
            if (dx < 0 || dx >= SIDE || dz < 0 || dz >= SIDE) return -1;
            return (int) (dz * SIDE + dx);
        }

        private Chunk get(int x, int z) {
            int i = index(x, z);
            return i < 0 ? null : cells[i];
        }

        RiverCurrentPackets.Column sample(int x, int z) {
            var chunk = get(x >> 4, z >> 4);
            return chunk == null ? null : chunk.columns[(z & 15) * 16 + (x & 15)];
        }
    }

    private record View(String dimension,ResourceKey<Level> dimensionKey,long session,long sequence,Window chunks){}
    private static final AtomicReference<View> VIEW=new AtomicReference<>();private RiverCurrentView(){}
    public static void install(){RiverCurrentRuntime.installClient(new RiverCurrentRuntime.ClientLookup(){
        public Vec3 velocity(BlockGetter level,BlockPos pos){return RiverCurrentView.velocity(level,pos);}
        public int[] columnRange(BlockGetter level,int x,int z){return RiverCurrentView.range(x,z);}
        public int rapidByte(BlockGetter level,int x,int z){return RiverCurrentView.rapid(x,z);}});}
    private static RiverCurrentPackets.Column sample(int x, int z) {
        var v = VIEW.get();
        var level = Minecraft.getInstance().level;
        return v == null || level == null || !v.dimensionKey.equals(level.dimension())
                ? null : v.chunks.sample(x, z);
    }

    private static int rapid(int x, int z) {
        var c = sample(x, z);
        return c == null ? 0 : c.rapid() & 0xff;
    }

    private static int[] range(int x, int z) {
        var c = sample(x, z);
        return c == null ? null : new int[]{c.minY(), c.maxY()};
    }

    public static void receive(RiverCurrentPackets.State packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !packet.dimension().equals(level.dimension().identifier().toString())) return;
        var old = VIEW.get();
        boolean same = old != null && old.session == packet.session() && old.dimension.equals(packet.dimension());
        if (same && packet.sequence() <= old.sequence) return;
        var chunks = new Window(same ? old.chunks : null, packet);
        VIEW.set(new View(packet.dimension(), level.dimension(), packet.session(), packet.sequence(), chunks));
        // Liquid UVs are baked into the chunk mesh. A chunk already rendered before its current packet arrived needs
        // its occupied water sections rebuilt, otherwise entity drift changes but the river still looks stationary.
        // RS-3: only a column whose drawn class, direction or water range changed (RiverWaterLook.needsRemesh) re-meshes its
        // sections, so a scale resend that keeps every class marks nothing; a chunk first seen re-meshes its whole range.
        // Columns that leave the moving window lose their baked flow texture too.
        if (old != null && old.dimensionKey.equals(level.dimension())) for (var chunk : old.chunks.cells) {
            if (chunk == null || (same && chunks.index(chunk.x, chunk.z) >= 0)) continue;
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            for (var c : chunk.columns) if (c != null) {
                low = Math.min(low, c.minY());
                high = Math.max(high, c.maxY() + RiverWaterLook.LIP);
            }
            if (low <= high) level.setSectionRangeDirty(chunk.x, low >> 4, chunk.z, chunk.x, high >> 4, chunk.z);
        }
        for(var sent:packet.chunks()) {
            Chunk before=same?old.chunks.get(sent.x(),sent.z()):null;
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            if(before!=null){ // a column the resend no longer lists stops being river: back to vanilla water
                var after = chunks.get(sent.x(), sent.z());
                for(int i=0;i<256;i++){var gone=before.columns[i];if(gone!=null && (after == null || after.columns[i] == null)){low=Math.min(low,gone.minY());high=Math.max(high,gone.maxY()+RiverWaterLook.LIP);}}
            }
            for(var c:sent.columns()){
                RiverCurrentPackets.Column was=before==null?null:before.columns[c.local()];
                if(was!=null&&!RiverWaterLook.needsRemesh(was,c,(sent.x()<<4)|(c.local()&15),(sent.z()<<4)|(c.local()>>4)))continue;
                low=Math.min(low,c.minY());high=Math.max(high,c.maxY()+RiverWaterLook.LIP);
                if(was!=null){low=Math.min(low,was.minY());high=Math.max(high,was.maxY()+RiverWaterLook.LIP);}
            }
            if(low<=high)level.setSectionRangeDirty(sent.x(),low>>4,sent.z(),sent.x(),high>>4,sent.z());
        }
    }
    public static void forget(){VIEW.set(null);}

    private static Vec3 velocity(BlockGetter ignored, BlockPos pos) {
        return velocityAt(sample(pos.getX(), pos.getZ()), pos.getY());
    }

    // The surveyed surface may be a different stream above the authored channel.
    // Share one window lookup per wet site between the range, velocity and rapid reads.
    static RapidSprayModel.FlowSampler surfaceSampler(SurfField field) {
        return (x,z)->{
            if(!field.holds(x,z)) return null;
            int i=field.index(x,z);
            return field.water(i)?surfaceSample(sample(x,z),field.surface[i]):null;
        };
    }

    static RiverFlowSample surfaceSample(RiverCurrentPackets.Column c,float surface) {
        if(c==null||!Float.isFinite(surface)) return null;
        var v=velocityAt(c,(int)Math.floor(surface));
        return v==null?null:RiverFlow.clientSample(v,c.rapid()&255,c.minY(),c.maxY());
    }

    // Include the surface and step lip carried by RiverFlow.sample and the water sprite.
    static Vec3 velocityAt(RiverCurrentPackets.Column c, int y) {
        if (c == null || !RiverWaterLook.carriesCurrent(c.minY(), c.maxY(), y)) return null;
        double x = c.x(), z = c.z(), length = Math.hypot(x, z), speed = c.speedBlocksPerTick();
        return length > .99 && length < 1.01 && speed >= 0 && Double.isFinite(speed)
                ? new Vec3(x/length*speed, 0, z/length*speed) : null;
    }
}
