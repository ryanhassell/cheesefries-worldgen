package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.PanStock;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** GOLD-PANNING 2.3: the per-column stock of the panned river beds of one level (schema 1), on the {@link RainPuddleSavedData} codec
 *  pattern. The maths is {@link PanStock}; this class is only the file.
 *
 *  <p>Bounded: a save prunes every column recovered to {@link PanStock#PRUNE_AT} (absent means full) and then holds
 *  {@link PanStock#CAP}, evicting the most recovered first, so the file cannot grow without bound; the codec itself refuses a list longer
 *  than the cap. A file of another schema loads EMPTY (every spot full again): the stock is a convenience, never worth failing a world
 *  load for. */
public final class GoldPanSavedData extends SavedData {
    public static final int SCHEMA=1;

    /** One column's stored record. */
    public record Row(int x,int z,float stock,long lastTick,short wetTicks) {}
    private record Raw(int schema,List<Row> columns,long sweepCursor,List<Integer> beaches,List<Integer> pebbles) {}

    private static final Codec<Row> ROW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("x").forGetter(Row::x),
            Codec.INT.fieldOf("z").forGetter(Row::z),
            Codec.FLOAT.fieldOf("stock").forGetter(Row::stock),
            Codec.LONG.fieldOf("last_tick").forGetter(Row::lastTick),
            Codec.SHORT.fieldOf("wet_ticks").forGetter(Row::wetTicks)
    ).apply(i,Row::new));
    private static final Codec<Raw> RAW_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            ROW_CODEC.listOf(0,PanStock.CAP).fieldOf("columns").forGetter(Raw::columns),
            // Schema 1 saves without a cursor start at the original beginning of the sweep.
            Codec.LONG.optionalFieldOf("sweep_cursor",Long.MIN_VALUE).forGetter(Raw::sweepCursor),
            Codec.INT.listOf().optionalFieldOf("garnet_beaches",List.of()).forGetter(Raw::beaches),
            Codec.INT.listOf().optionalFieldOf("pebble_beaches",List.of()).forGetter(Raw::pebbles)
    ).apply(i,Raw::new));
    public static final Codec<GoldPanSavedData> CODEC=RAW_CODEC.flatXmap(GoldPanSavedData::decode,d->DataResult.success(d.raw()));
    public static final SavedDataType<GoldPanSavedData> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"gold_pan"),GoldPanSavedData::new,CODEC,DataFixTypes.LEVEL);

    // At most one entry per productive coastal grid cell. Independent of renewable river
    // stock, flood sweeps and evictions. Old saves have no such claims.
    private final TreeSet<Integer> beaches=new TreeSet<>();
    boolean takeBeachGarnet(int cell) {
        if(cell<0||!beaches.add(cell)) return false;
        setDirty();
        return true;
    }

    private final TreeSet<Integer> pebbles=new TreeSet<>();
    boolean takeBeachPebble(int cell) {
        if(cell<0||!pebbles.add(cell)) return false;
        setDirty();
        return true;
    }

    private final PanStock stock=new PanStock();
    /** The latest game time this file has seen (a pan or a sweep), which a save prunes against. */
    private long now;

    public PanStock stock() {return stock;}

    /** Notes the game time of a use of the stock; time only moves forward. */
    public void touch(long gameTime) {if(gameTime>now) now=gameTime;}
    public long now() {return now;}

    /** The rows a save would write: pruned, capped, in key order. Mutates the stock exactly as a save does. */
    private Raw raw() {
        stock.prune(now);
        stock.evict(now);
        var rows=new ArrayList<Row>(stock.size());
        for(var e:stock.entries().entrySet()) {
            var v=e.getValue();
            rows.add(new Row(PanStock.keyX(e.getKey()),PanStock.keyZ(e.getKey()),v.stock(),v.lastTick(),v.wetTicks()));
        }
        return new Raw(SCHEMA,rows,stock.sweepCursor(),List.copyOf(beaches),List.copyOf(pebbles));
    }

    /** The rows of a save, for tests. */
    public List<Row> rows() {return raw().columns();}

    private static DataResult<GoldPanSavedData> decode(Raw raw) {
        var data=new GoldPanSavedData();
        if(raw.schema()!=SCHEMA) return DataResult.success(data);
        data.beaches.addAll(raw.beaches());
        data.pebbles.addAll(raw.pebbles());
        for(var row:raw.columns()) {
            float s=row.stock();
            if(Float.isNaN(s)||Float.isInfinite(s)) continue;
            s=Math.max(0f,Math.min(1f,s));
            short wet=(short)Math.max(0,row.wetTicks());
            data.stock.put(PanStock.key(row.x(),row.z()),new PanStock.Entry(s,Math.max(0,row.lastTick()),wet));
            data.touch(row.lastTick());
        }
        data.stock.restoreSweepCursor(raw.sweepCursor());
        data.stock.evict(data.now);
        return DataResult.success(data);
    }
}
