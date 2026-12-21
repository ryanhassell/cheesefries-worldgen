package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.*;
import java.io.*;
import java.util.*;

/** Version 2 of the atlas protocol. The channel names carry the version, so a client and server built against
 *  different layouts simply do not see each other's channel and the map reports "No planet atlas" instead of
 *  misreading bytes. */
public final class AtlasPackets {
    public static final int PAGE_POINTS=128, MAX_OTHERS=32, MAX_PAGE_BYTES=32768;
    /** What a request asks the server to do besides sending a view. */
    public static final int VIEW=0, RESURVEY=1, REBUILD=2;
    private AtlasPackets() {}
    public record Request(int token,int centerX,int centerZ,int level,boolean debug,int mode) implements CustomPacketPayload {
        public Request {if(mode<VIEW||mode>REBUILD) throw new IllegalArgumentException("Invalid atlas request mode");}
        public Request(int token,int centerX,int centerZ,int level,boolean debug,boolean rebuild) {this(token,centerX,centerZ,level,debug,rebuild?RESURVEY:VIEW);}
        public boolean rebuild() {return mode!=VIEW;}
        public static final Type<Request> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_request_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=StreamCodec.of((b,p)->{
            b.writeInt(p.token);b.writeInt(p.centerX);b.writeInt(p.centerZ);b.writeByte(p.level);b.writeBoolean(p.debug);b.writeByte(p.mode);
        },b->{
            int token=b.readInt(),x=b.readInt(),z=b.readInt(),level=b.readUnsignedByte();boolean debug=b.readBoolean();int mode=b.readUnsignedByte();
            if(mode>REBUILD) throw new IllegalArgumentException("Invalid atlas request mode");
            return new Request(token,x,z,level,debug,mode);
        });
        @Override public Type<Request> type() {return TYPE;}
    }
    /** Optional stop signal for an unfinished survey. Version 2 request and view layouts stay unchanged. */
    public record Cancel(int token) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_cancel_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Cancel> CODEC=StreamCodec.of(
                (b,p)->b.writeInt(p.token),b->new Cancel(b.readInt()));
        @Override public Type<Cancel> type() {return TYPE;}
    }
    /** Another player the server has decided this viewer may see. */
    public record PlayerMarker(String name,int x,int z) {
        public PlayerMarker {if(name==null||name.length()>16) throw new IllegalArgumentException("Invalid player marker");}
    }
    public record View(int token,String dimension,int side,int topology,int seaLevel,int level,boolean debug,boolean shared,long explored,
                       int playerX,int playerZ,int spawnX,int spawnZ,boolean spawnKnown,List<PlayerMarker> others,int page,boolean last,
                       List<AtlasStore.Cell> points) implements CustomPacketPayload {
        public View {
            points=List.copyOf(points);others=List.copyOf(others);
            if(points.size()>AtlasStore.MAX_POINTS||others.size()>MAX_OTHERS||topology<0||topology>2) throw new IllegalArgumentException("Oversized atlas view");
        }
        public View(int token,String dimension,int side,int seaLevel,int level,boolean debug,boolean shared,long explored,
                    int playerX,int playerZ,int spawnX,int spawnZ,boolean spawnKnown,int page,boolean last,List<AtlasStore.Cell> points) {
            this(token,dimension,side,0,seaLevel,level,debug,shared,explored,playerX,playerZ,spawnX,spawnZ,spawnKnown,List.of(),page,last,points);
        }
        public View withPage(int page,boolean last,List<AtlasStore.Cell> points) {
            return new View(token,dimension,side,topology,seaLevel,level,debug,shared,explored,playerX,playerZ,spawnX,spawnZ,spawnKnown,others,page,last,points);
        }
        public View withPoints(List<AtlasStore.Cell> points) {return withPage(page,last,points);}
        public static final Type<View> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_view_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf,View> CODEC=StreamCodec.of((b,p)->{
            try {
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                out.writeInt(p.token);out.writeUTF(p.dimension);out.writeInt(p.side);out.writeByte(p.topology);out.writeInt(p.seaLevel);out.writeByte(p.level);
                out.writeBoolean(p.debug);out.writeBoolean(p.shared);out.writeLong(p.explored);out.writeInt(p.playerX);out.writeInt(p.playerZ);
                out.writeInt(p.spawnX);out.writeInt(p.spawnZ);out.writeBoolean(p.spawnKnown);
                out.writeByte(p.others.size());for(var other:p.others) {out.writeUTF(other.name);out.writeInt(other.x);out.writeInt(other.z);}
                out.writeByte(p.page);out.writeBoolean(p.last);out.writeInt(p.points.size());
                if(p.points.size()>PAGE_POINTS) throw new IOException("Oversized atlas network page");
                for(var cell:p.points) {out.writeLong(cell.explored());cell.sample().write(out);}out.flush();
                if(bytes.size()>MAX_PAGE_BYTES) throw new IOException("Atlas network page exceeds "+MAX_PAGE_BYTES+" bytes");
                b.writeByteArray(bytes.toByteArray());
            } catch(IOException e) {throw new UncheckedIOException(e);}
        },b->{
            try(var in=new DataInputStream(new ByteArrayInputStream(b.readByteArray(MAX_PAGE_BYTES)))) {
                int token=in.readInt();String dimension=in.readUTF();int side=in.readInt(),topology=in.readUnsignedByte(),sea=in.readInt(),level=in.readUnsignedByte();
                boolean debug=in.readBoolean(),shared=in.readBoolean();long explored=in.readLong();
                int px=in.readInt(),pz=in.readInt(),sx=in.readInt(),sz=in.readInt();boolean known=in.readBoolean();
                int otherCount=in.readUnsignedByte();
                if(side<4096||side>1048576||topology>2||level>16||otherCount>MAX_OTHERS||dimension.length()>128||explored<0) throw new IOException("Invalid atlas metadata");
                var others=new ArrayList<PlayerMarker>(otherCount);
                for(int i=0;i<otherCount;i++) {String name=in.readUTF();if(name.length()>16) throw new IOException("Invalid player marker");others.add(new PlayerMarker(name,in.readInt(),in.readInt()));}
                int page=in.readUnsignedByte();boolean last=in.readBoolean();int count=in.readInt();
                if(page>=32||count<0||count>PAGE_POINTS) throw new IOException("Invalid atlas page");
                var points=new ArrayList<AtlasStore.Cell>(count);
                for(int i=0;i<count;i++) {long coverage=in.readLong();if(coverage<1||coverage>4294967296L) throw new IOException("Invalid coverage");points.add(new AtlasStore.Cell(AtlasSample.read(in),coverage));}
                if(in.available()!=0) throw new IOException("Trailing atlas data");
                return new View(token,dimension,side,topology,sea,level,debug,shared,explored,px,pz,sx,sz,known,others,page,last,points);
            } catch(IOException e) {throw new UncheckedIOException(e);}
        });
        @Override public Type<View> type() {return TYPE;}
    }
    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Cancel.TYPE,Cancel.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(View.TYPE,View.CODEC);
    }
}
