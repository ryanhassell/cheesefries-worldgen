package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.Deposits.Ore;

/** A bounded, private history of confirmed finds. Contains neither depth nor reserve estimates. */
public record ProspectingLog(List<Site> sites) implements CustomPacketPayload {
    static final int LIMIT=256, RADIUS=64;

    // The chart preview and the saved log must agree at the edge of a district.
    public static boolean withinRadius(int x,int z,int otherX,int otherZ) {
        double dx=(double)x-otherX,dz=(double)z-otherZ;
        return dx*dx+dz*dz<=RADIUS*RADIUS;
    }

    static final ProspectingLog EMPTY=new ProspectingLog(List.of());
    public record Site(String ore,String dimension,int x,int z) {
        static final Codec<Site> CODEC=RecordCodecBuilder.create(i->i.group(
                Codec.STRING.fieldOf("ore").forGetter(Site::ore),
                Codec.STRING.fieldOf("dimension").forGetter(Site::dimension),
                Codec.INT.fieldOf("x").forGetter(Site::x),
                Codec.INT.fieldOf("z").forGetter(Site::z)
        ).apply(i,Site::new));
        public Site {
            if(Ore.byId(ore)==null||dimension.length()>128||Identifier.tryParse(dimension)==null)
                throw new IllegalArgumentException("Invalid mineral site");
        }
        boolean covers(Site other) {
            if(!ore.equals(other.ore)||!dimension.equals(other.dimension)) return false;
            return withinRadius(x,z,other.x,other.z);
        }
    }
    public ProspectingLog {
        if(sites.size()>LIMIT) throw new IllegalArgumentException("Too many mineral sites");
        sites=List.copyOf(sites);
    }

    ProspectingLog discover(Site site) {
        for(var known:sites) if(known.covers(site)) return this;
        var next=new ArrayList<>(sites.size()==LIMIT?sites.subList(1,LIMIT):sites);
        next.add(site);
        return new ProspectingLog(next);
    }

    static final Codec<ProspectingLog> CODEC=Site.CODEC.listOf(0,LIMIT).xmap(ProspectingLog::new,ProspectingLog::sites);
    public static final Type<ProspectingLog> TYPE=new Type<>(Identifier.fromNamespaceAndPath("realistic_worldgen","mineral_sites_v1"));
    static final StreamCodec<FriendlyByteBuf,ProspectingLog> STREAM=StreamCodec.of((b,p)->{
        b.writeVarInt(p.sites.size());
        for(var site:p.sites) {
            b.writeUtf(site.ore,32);
            b.writeUtf(site.dimension,128);
            b.writeInt(site.x);
            b.writeInt(site.z);
        }
    },b->{
        int size=b.readVarInt();
        if(size<0||size>LIMIT) throw new IllegalArgumentException("Invalid mineral site count");
        var sites=new ArrayList<Site>(size);
        for(int i=0;i<size;i++) sites.add(new Site(b.readUtf(32),b.readUtf(128),b.readInt(),b.readInt()));
        return new ProspectingLog(sites);
    });

    @Override public Type<ProspectingLog> type() {return TYPE;}
}
