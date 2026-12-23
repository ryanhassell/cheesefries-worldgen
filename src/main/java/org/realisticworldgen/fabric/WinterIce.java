package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import org.realisticworldgen.planet.Year;

import java.util.List;
import java.util.Locale;

/** Only naturally frozen water gets a clock. Block identity alone never establishes ownership. */
record WinterIce(int column,int y,Stage stage,long since) {
    enum Stage implements StringRepresentable {
        FREEZING, SOLID, SOFTENING, THAWING;
        boolean solid() {return this==SOLID||this==SOFTENING;}
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    private static final Codec<WinterIce> ENTRY=RecordCodecBuilder.create(instance->instance.group(
            Codec.intRange(0,255).fieldOf("column").forGetter(WinterIce::column),
            Codec.intRange(-2048,2047).fieldOf("y").forGetter(WinterIce::y),
            StringRepresentable.fromEnum(Stage::values).fieldOf("stage").forGetter(WinterIce::stage),
            ExtraCodecs.NON_NEGATIVE_LONG.fieldOf("since").forGetter(WinterIce::since)
    ).apply(instance,WinterIce::new));
    static final Codec<List<WinterIce>> CODEC=ENTRY.listOf(0,256);
    static final long DEEP_FREEZE=Year.TICKS_A_DAY/12, FREEZE=Year.TICKS_A_DAY/6;
    static final long SOFTEN=Year.TICKS_A_DAY/12, MELT=Year.TICKS_A_DAY/24;

    static int column(BlockPos pos) {return (pos.getZ()&15)*16+(pos.getX()&15);}
    BlockPos position(ChunkPos chunk) {
        return new BlockPos(chunk.getMinBlockX()+(column&15),y,chunk.getMinBlockZ()+(column>>4));
    }
    boolean at(BlockPos pos) {return column==column(pos)&&y==pos.getY();}
    static boolean starts(double temperature) {return Double.isFinite(temperature)&&temperature<=-1;}

    /** Return null for open water. Even after a time skip, never skip the brittle stage.
     * A change of direction starts a new clock, so one mild afternoon cannot erase lake ice. */
    WinterIce advance(long now,double temperature,boolean deepFreeze) {
        if(!Double.isFinite(temperature))return this;
        if(now<since)return new WinterIce(column,y,stage,now);
        boolean warm=temperature>0;
        long age=now-since;
        Stage next=switch(stage) {
            case FREEZING -> warm?Stage.THAWING:
                    starts(temperature)&&age>=(deepFreeze?DEEP_FREEZE:FREEZE)?Stage.SOLID:stage;
            case SOLID -> warm?Stage.SOFTENING:stage;
            case SOFTENING -> !warm?Stage.SOLID:age>=SOFTEN?Stage.THAWING:stage;
            case THAWING -> !warm?Stage.FREEZING:age>=MELT?null:stage;
        };
        if(next==null)return null;
        return next==stage?this:new WinterIce(column,y,next,now);
    }
}
