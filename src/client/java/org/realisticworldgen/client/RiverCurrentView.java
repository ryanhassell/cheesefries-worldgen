package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverCurrentPackets;
import org.realisticworldgen.fabric.RiverCurrentRuntime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Immutable current snapshot safe for chunk render workers and ordinary client fluid queries. */
public final class RiverCurrentView {
    private record Chunk(RiverCurrentPackets.Column[] columns){}
    private record View(String dimension,ResourceKey<Level> dimensionKey,long session,long sequence,Map<Long,Chunk> chunks){}
    private static final AtomicReference<View> VIEW=new AtomicReference<>();private RiverCurrentView(){}
    public static void install(){RiverCurrentRuntime.installClient(new RiverCurrentRuntime.ClientLookup(){
        public Vec3 velocity(BlockGetter level,BlockPos pos){return RiverCurrentView.velocity(level,pos);}
        public int[] columnRange(BlockGetter level,int x,int z){return RiverCurrentView.range(x,z);}
        public int rapidByte(BlockGetter level,int x,int z){return RiverCurrentView.rapid(x,z);}});}
    /** The column's rapid byte (class+1 in the top 2 bits, 0..63 intensity), 0 when there is no sample. */
    private static int rapid(int x,int z){var v=VIEW.get();var level=Minecraft.getInstance().level;if(v==null||level==null||!v.dimensionKey.equals(level.dimension()))return 0;var chunk=v.chunks.get(key(x>>4,z>>4));if(chunk==null)return 0;var c=chunk.columns[(z&15)*16+(x&15)];return c==null?0:c.rapid()&0xff;}
    private static int[] range(int x,int z){var v=VIEW.get();var level=Minecraft.getInstance().level;if(v==null||level==null||!v.dimensionKey.equals(level.dimension()))return null;var chunk=v.chunks.get(key(x>>4,z>>4));if(chunk==null)return null;var c=chunk.columns[(z&15)*16+(x&15)];return c==null?null:new int[]{c.minY(),c.maxY()};}
    public static void receive(RiverCurrentPackets.State packet){
        var level=Minecraft.getInstance().level;if(level==null||!packet.dimension().equals(level.dimension().identifier().toString()))return;var old=VIEW.get();
        if(old!=null&&old.session==packet.session()&&old.dimension.equals(packet.dimension())&&packet.sequence()<=old.sequence)return;var chunks=new HashMap<Long,Chunk>();
        if(old!=null&&old.session==packet.session()&&old.dimension.equals(packet.dimension()))for(var e:old.chunks.entrySet()){int cx=(int)(e.getKey()>>32),cz=(int)(long)e.getKey();if(Math.abs((long)cx-packet.centreX())<=RiverCurrentPackets.RADIUS_CHUNKS&&Math.abs((long)cz-packet.centreZ())<=RiverCurrentPackets.RADIUS_CHUNKS)chunks.put(e.getKey(),e.getValue());}
        for(var sent:packet.chunks()){
            if(sent.columns().isEmpty()){chunks.remove(key(sent.x(),sent.z()));continue;}
            var columns=new RiverCurrentPackets.Column[256];for(var c:sent.columns())columns[c.local()]=c;chunks.put(key(sent.x(),sent.z()),new Chunk(columns));}
        VIEW.set(new View(packet.dimension(),level.dimension(),packet.session(),packet.sequence(),Map.copyOf(chunks)));
        // Liquid UVs are baked into the chunk mesh. A chunk already rendered before its current packet arrived needs
        // its occupied water sections rebuilt, otherwise entity drift changes but the river still looks stationary.
        // RS-3: only a column whose drawn class, direction or water range changed (RiverWaterLook.needsRemesh) re-meshes its
        // sections, so a scale resend that keeps every class marks nothing; a chunk first seen re-meshes its whole range.
        boolean same=old!=null&&old.session==packet.session()&&old.dimension.equals(packet.dimension());
        // Columns that leave the moving window lose their baked flow texture too.
        if(old!=null&&old.dimensionKey.equals(level.dimension()))for(var entry:old.chunks.entrySet()) {
            long key=entry.getKey();
            if(same&&inRange(packet,key))continue;
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            for(var c:entry.getValue().columns)if(c!=null) {
                low=Math.min(low,c.minY());high=Math.max(high,c.maxY()+RiverWaterLook.LIP);
            }
            int x=(int)(key>>32),z=(int)key;
            if(low<=high)level.setSectionRangeDirty(x,low>>4,z,x,high>>4,z);
        }
        for(var sent:packet.chunks()) {
            Chunk before=same?old.chunks.get(key(sent.x(),sent.z())):null;
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            if(before!=null){ // a column the resend no longer lists stops being river: back to vanilla water
                boolean[] listed=new boolean[256];for(var c:sent.columns())listed[c.local()]=true;
                for(int i=0;i<256;i++){var gone=before.columns[i];if(gone!=null&&!listed[i]){low=Math.min(low,gone.minY());high=Math.max(high,gone.maxY()+RiverWaterLook.LIP);}}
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
    private static boolean inRange(RiverCurrentPackets.State p,long key) {
        return Math.abs((key>>32)-p.centreX())<=RiverCurrentPackets.RADIUS_CHUNKS
                &&Math.abs((long)(int)key-p.centreZ())<=RiverCurrentPackets.RADIUS_CHUNKS;
    }
    public static void forget(){VIEW.set(null);}
    private static Vec3 velocity(BlockGetter ignored,BlockPos pos){var v=VIEW.get();var level=Minecraft.getInstance().level;if(v==null||level==null||!v.dimensionKey.equals(level.dimension()))return null;var chunk=v.chunks.get(key(pos.getX()>>4,pos.getZ()>>4));if(chunk==null)return null;var c=chunk.columns[(pos.getZ()&15)*16+(pos.getX()&15)];if(c==null||pos.getY()<c.minY()||pos.getY()>c.maxY())return null;double x=c.x(),z=c.z(),length=Math.hypot(x,z),speed=c.speedBlocksPerTick();return length>.99&&length<1.01&&speed>=0&&Double.isFinite(speed)?new Vec3(x/length*speed,0,z/length*speed):null;}
    private static long key(int x,int z){return((long)x<<32)^(z&0xffffffffL);}
}
