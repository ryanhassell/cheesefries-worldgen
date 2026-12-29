package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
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
    // Optional conditional read. Only the immutable terrain is reusable. Even
    // a hit returns the current player, company, spawn and exploration count.
    public record Stamp(long a,long b,long c,long d) {
        public static boolean worthwhile(View v) {return v.last && v.points.size()>Batch.PAGES*PAGE_POINTS;}

        // Worker only. Hash the ordered, access-filtered v2 wire values, not
        // store revisions, sample identities or a client-selected subset.
        public static Stamp of(View v) {
            try {
                var digest=java.security.MessageDigest.getInstance("SHA-256");
                var out=new DataOutputStream(new BufferedOutputStream(
                        new java.security.DigestOutputStream(OutputStream.nullOutputStream(),digest)));
                out.writeUTF(v.dimension);out.writeInt(v.side);out.writeByte(v.topology);out.writeInt(v.seaLevel);
                out.writeByte(v.level);out.writeBoolean(v.debug);out.writeBoolean(v.shared);
                out.writeInt(v.points.size());
                for(var cell:v.points) {out.writeLong(cell.explored());cell.sample().write(out);}
                out.flush();
                var b=java.nio.ByteBuffer.wrap(digest.digest());
                return new Stamp(b.getLong(),b.getLong(),b.getLong(),b.getLong());
            } catch(IOException e) {throw new UncheckedIOException(e);}
            catch(java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
        }
        private void write(RegistryFriendlyByteBuf buf) {buf.writeLong(a).writeLong(b).writeLong(c).writeLong(d);}
        private static Stamp read(RegistryFriendlyByteBuf buf) {
            return new Stamp(buf.readLong(),buf.readLong(),buf.readLong(),buf.readLong());
        }
    }
    public record Check(Request request,Stamp stamp) implements CustomPacketPayload {
        public Check {if(request.mode()!=VIEW) throw new IllegalArgumentException("Not a survey read");}
        public static final Type<Check> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_check_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Check> CODEC=StreamCodec.of(
                (b,p)->{Request.CODEC.encode(b,p.request);p.stamp.write(b);},
                b->new Check(Request.CODEC.decode(b),Stamp.read(b)));
        @Override public Type<Check> type() {return TYPE;}
    }
    public record Unchanged(View header,Stamp stamp) implements CustomPacketPayload {
        public Unchanged {
            if(!header.last||header.page!=0||!header.points.isEmpty()) throw new IllegalArgumentException("Invalid atlas confirmation");
        }
        static Unchanged confirm(View fresh,Stamp offered) {
            return offered!=null&&Stamp.worthwhile(fresh)&&offered.equals(Stamp.of(fresh))
                    ?new Unchanged(fresh.withPage(0,true,List.of()),offered):null;
        }
        public static final Type<Unchanged> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_unchanged_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Unchanged> CODEC=StreamCodec.of(
                (b,p)->{View.CODEC.encode(b,p.header);p.stamp.write(b);},
                b->new Unchanged(View.CODEC.decode(b),Stamp.read(b)));
        @Override public Type<Unchanged> type() {return TYPE;}
    }
    /** Previously granted terrain may no longer be used for a local preview. */
    public record ForgetSurvey() implements CustomPacketPayload {
        public static final Type<ForgetSurvey> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_forget_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,ForgetSurvey> CODEC=StreamCodec.of(
                (b,p)->{},b->new ForgetSurvey());
        @Override public Type<ForgetSurvey> type() {return TYPE;}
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
        public View withOthers(List<PlayerMarker> players) {
            return new View(token,dimension,side,topology,seaLevel,level,debug,shared,explored,playerX,playerZ,spawnX,spawnZ,spawnKnown,players,page,last,points);
        }
        public static final Type<View> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_view_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf,View> CODEC=StreamCodec.of((b,p)->{
            try {
                // These pages also feed batch preparation. Reserve a typical page once.
                var bytes=new ByteArrayOutputStream(Math.min(MAX_PAGE_BYTES,128+104*p.points.size()+58*p.others.size()));
                var out=new DataOutputStream(bytes);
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
    /** Optional envelope for consecutive, complete v2 pages. The map still commits only on the last page. */
    public static final class Batch implements CustomPacketPayload {
        static final int PAGES=4;
        private static final int MAX_WIRE=MAX_PAGE_BYTES-3; // include the byte-array length in the tick budget
        private static final int MAX_RAW=2*MAX_PAGE_BYTES;
        public static final Type<Batch> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_batch_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Batch> CODEC=StreamCodec.of(
                (b,p)->b.writeByteArray(p.compressed),b->decode(b.readByteArray(MAX_WIRE)));

        // Local connections can deliver this object directly, without a codec round trip.
        private final byte[] compressed;
        private final List<View> pages;

        private Batch(byte[] compressed,List<View> pages) {
            this.compressed=compressed;
            this.pages=List.copyOf(pages);
        }
        public List<View> pages() {return pages;}
        int budgetBytes() {return compressed.length+3;} // include the longest possible length prefix
        @Override public Type<Batch> type() {return TYPE;}

        // Prepared by the existing survey worker after public/private filtering. A poorly
        // compressing group falls back to ordinary pages before any are sent.
        static Batch[] prepare(int count,java.util.function.IntFunction<View> page) {
            var result=new Batch[Math.ceilDiv(count,PAGES)];
            var bytes=new RegistryFriendlyByteBuf(Unpooled.buffer(MAX_RAW,PAGES*(MAX_PAGE_BYTES+3)),RegistryAccess.EMPTY);
            try(var zip=new Deflater(Deflater.BEST_SPEED)) {
                byte[] dest=new byte[MAX_WIRE];
                for(int start=0;start+2<count;start+=PAGES) {
                    int slot=start/PAGES;
                    // Six pages left at a pair boundary normally mean four now and
                    // two plain pages next tick. Try two legal triples in the same
                    // budget. Keep the four-page fallback if either triple cannot fit.
                    if((slot&1)==0&&count-start==6) {
                        var first=pack(page,start,start+3,bytes,zip,dest);
                        var last=first==null?null:pack(page,start+3,count,bytes,zip,dest);
                        if(last!=null&&first.budgetBytes()+last.budgetBytes()<=MAX_PAGE_BYTES) {
                            result[slot]=first;
                            result[slot+1]=last;
                            break;
                        }
                    }
                    result[slot]=pack(page,start,Math.min(start+PAGES,count),bytes,zip,dest);
                }
            } finally {bytes.release();}
            return result;
        }

        private static Batch pack(java.util.function.IntFunction<View> page,int start,int end,
                                  RegistryFriendlyByteBuf bytes,Deflater zip,byte[] dest) {
            bytes.clear();
            var group=new ArrayList<View>(PAGES);
            for(int i=start;i<end;i++) {
                var part=page.apply(i);
                group.add(part);
                View.CODEC.encode(bytes,part);
                if(bytes.readableBytes()>MAX_RAW) return null;
            }
            zip.reset();
            zip.setInput(bytes.nioBuffer());
            zip.finish();
            int size=zip.deflate(dest);
            return zip.finished()?new Batch(Arrays.copyOf(dest,size),group):null;
        }

        private static Batch decode(byte[] data) {
            byte[] raw=new byte[MAX_RAW+1];
            int size;
            try(var zip=new Inflater()) {
                zip.setInput(data);
                size=zip.inflate(raw);
                if(!zip.finished()||zip.getRemaining()!=0||size>MAX_RAW)
                    throw new IllegalArgumentException("Invalid compressed atlas length");
            } catch(DataFormatException e) {
                throw new IllegalArgumentException("Invalid compressed atlas",e);
            }
            var bytes=new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(raw,0,size),RegistryAccess.EMPTY);
            try {
                var pages=new ArrayList<View>(PAGES);
                while(bytes.isReadable()) {
                    if(pages.size()==PAGES) throw new IllegalArgumentException("Too many atlas pages");
                    var page=View.CODEC.decode(bytes);
                    if(!pages.isEmpty()) {
                        var last=pages.getLast();
                        if(last.last()||last.page()+1!=page.page()||
                                !last.withPage(page.page(),page.last(),List.of()).equals(page.withPoints(List.of())))
                            throw new IllegalArgumentException("Unrelated atlas pages");
                    }
                    pages.add(page);
                }
                if(pages.size()<3) throw new IllegalArgumentException("Short atlas batch");
                return new Batch(data,pages);
            } finally {bytes.release();}
        }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Check.TYPE,Check.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Unchanged.TYPE,Unchanged.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ForgetSurvey.TYPE,ForgetSurvey.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Cancel.TYPE,Cancel.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(View.TYPE,View.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Batch.TYPE,Batch.CODEC);
    }
}
