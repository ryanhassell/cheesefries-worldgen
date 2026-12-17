package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoClock.Style;
import org.realisticworldgen.planet.Volcanoes;

import java.util.ArrayList;
import java.util.List;

/**
 * VOLCANOES-V2 2.5, card VO-5b: what a client is told about the volcanoes near it, so the sky show (VO-10), the cooling-lava
 * look (VO-30), the warning sounds (VO-28) and the rest can draw an eruption without asking the server. The list holds every
 * edifice within {@link #RANGE} blocks of the player, nearest first, and is sent whole on join and again whenever any entry
 * changes (a state change, an override, a volcano coming into range). The packet names the dimension it is about. An entry costs under {@link #MAX_ENTRY_BYTES} bytes.
 */
public final class VolcanoStatesPayload {
    private VolcanoStatesPayload() {}

    /** Edifices within this many blocks (of the player, to the edifice centre) are sent. */
    public static final int RANGE = 2048;
    /** The most entries one packet carries (the server keeps the nearest {@link #SEND_CAP}; the decoder accepts up to this). */
    public static final int MAX_ENTRIES = 256, SEND_CAP = 64;
    /** The most bytes one entry may take on the wire. */
    public static final int MAX_ENTRY_BYTES = 40;

    /** One edifice: id, summit position, plan radius in blocks, kind, state, style and the game tick its state began. */
    public record Entry(int id, int x, int y, int z, int radius, Volcanoes.Kind kind, State state, Style style, long stateStart) {
        public Entry {
            if(id < 0 || radius < 0 || kind == null || state == null || style == null) throw new IllegalArgumentException("invalid volcano entry");
        }
        public long ticksIn(long tick) {return tick - stateStart;}
    }

    public record States(String dimension, List<Entry> entries) implements CustomPacketPayload {
        public static final Type<States> TYPE = new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "volcano_states"));
        public static final StreamCodec<FriendlyByteBuf, States> CODEC = StreamCodec.of(VolcanoStatesPayload::write, VolcanoStatesPayload::read);
        public States {
            if(dimension == null || dimension.length() > 128) throw new IllegalArgumentException("invalid dimension");
            entries = List.copyOf(entries);
        }
        @Override public Type<States> type() {return TYPE;}
    }

    /** After the dimension id and the count, an entry's layout: varint id, int x, int y, int z, varint radius, then kind, state and style in one byte each, then the long
     *  state start: at most 5 + 12 + 3 + 3 + 8 = 31 bytes (a typical id of under 128 and a radius under 128 is 28). */
    static void write(FriendlyByteBuf b, States p) {
        b.writeUtf(p.dimension, 128);
        b.writeVarInt(p.entries.size());
        for(var e : p.entries) {
            b.writeVarInt(e.id);
            b.writeInt(e.x);
            b.writeInt(e.y);
            b.writeInt(e.z);
            b.writeVarInt(e.radius);
            b.writeByte(e.kind.ordinal());
            b.writeByte(e.state.ordinal());
            b.writeByte(e.style.ordinal());
            b.writeLong(e.stateStart);
        }
    }

    static States read(FriendlyByteBuf b) {
        String dimension = b.readUtf(128);
        int n = b.readVarInt();
        if(n < 0 || n > MAX_ENTRIES) throw new IllegalArgumentException("Invalid volcano state count " + n);
        var out = new ArrayList<Entry>(n);
        var kinds = Volcanoes.Kind.values();
        var states = State.values();
        var styles = Style.values();
        for(int i = 0; i < n; i++) {
            int id = b.readVarInt(), x = b.readInt(), y = b.readInt(), z = b.readInt(), radius = b.readVarInt();
            int k = b.readUnsignedByte(), s = b.readUnsignedByte(), t = b.readUnsignedByte();
            long start = b.readLong();
            if(id < 0 || radius < 0 || k >= kinds.length || s >= states.length || t >= styles.length)
                throw new IllegalArgumentException("Invalid volcano state entry");
            out.add(new Entry(id, x, y, z, radius, kinds[k], states[s], styles[t], start));
        }
        return new States(dimension, out);
    }

    /** Registers the server-to-client payload type (call once, on both sides' common init). */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(States.TYPE, States.CODEC);
    }
}
