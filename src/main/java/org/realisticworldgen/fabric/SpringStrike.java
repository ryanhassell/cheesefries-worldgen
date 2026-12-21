package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.GeyserBasins;
import org.realisticworldgen.planet.GeyserBasins.AxisSource;

/** PS-7. Read the basin's regional fissure guide at a visible sinter sheet or vent.
 *  A bearing is a line to walk. It never certifies ore or counts as a second survey clue. */
final class SpringStrike {
    private SpringStrike() {}
    static final String KEY="message."+RealisticWorldgen.ID+".spring_strike.";

    static boolean rock(Block block) {
        return block==GeyserContent.SILICEOUS_SINTER||block==GeyserContent.GEYSER_VENT;
    }

    static Ore metal(ItemStack off) {
        var entry=ProspectorGuide.sample(off);
        return entry==ProspectorGuide.Entry.GOLD?Ore.GOLD:entry==ProspectorGuide.Entry.SILVER?Ore.SILVER:null;
    }

    static boolean eligible(InteractionHand hand,boolean sneak,boolean spectator,Block block,ItemStack off) {
        return hand==InteractionHand.MAIN_HAND&&!sneak&&!spectator&&rock(block)&&(off.isEmpty()||metal(off)!=null);
    }

    static Component inspect(ServerLevel level,BlockPos pos,ItemStack lens,ItemStack off) {
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen))
            return text("loose");
        int x=pos.getX(),z=pos.getZ();
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null||chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x&15,z&15)!=pos.getY()) return text("loose");
        var model=gen.model();
        // A cold geyserBasins() would build all fields. Never start that work from a lens.
        if(!model.landformsBuilt().contains("geyser basins")) return text("cold");
        var basins=model.geyserBasins();
        var basin=basins.nearest(x,z);
        // Use the static double overload. The per-column cover query can build fine terrain.
        if(basin==null||!basins.silicaAt(x+.5,z+.5)
                ||!inside(GeyserBasins.t(basin,(double)x,(double)z),basin.level(),pos.getY()))
            return text("loose");
        return read(basin.axisSource(),basin.strikeX(),basin.strikeZ(),model.geology.at(x+.5,z+.5),
                pos,metal(off),FieldSurvey.read(lens));
    }

    static boolean inside(double radius,double level,int y) {
        return Double.isFinite(radius)&&radius<=1&&Math.abs(level-y)<=24;
    }

    // Follow the existing coarser bar or on-land anchor. Calcite alone cannot distinguish the metals.
    static FieldSurvey.Sample reference(FieldSurvey.Notes notes) {
        if(notes==null) return null;
        var sample=notes.second()==null?notes.first():notes.anchor();
        if(definite(sample)) return sample;
        var other=sample==notes.first()?notes.second():notes.first();
        return other!=null&&definite(other)?other:null;
    }

    private static boolean definite(FieldSurvey.Sample sample) {
        return switch(sample.clue()) {
            case PAN_GOLD,PAN_SILVER,BED_SILVER,GOLD,SILVER,FLAKY,WIRY -> true;
            default -> false;
        };
    }

    static Component read(AxisSource source,double dx,double dz,Geology.Province province,BlockPos pos,
                          Ore held,FieldSurvey.Notes notes) {
        if(source==null||!Double.isFinite(dx)||!Double.isFinite(dz)||Math.hypot(dx,dz)<.5) return text("loose");
        var sample=held==null?reference(notes):null;
        Component advice;
        if(sample==null&&held==null) advice=text("compare");
        else if(!Deposits.Type.EPITHERMAL_GOLD.hosts.contains(province)) advice=text("country");
        else if(sample==null) advice=text(held==Ore.SILVER?"silver":"gold");
        else if(!sample.within(pos.getX(),pos.getZ(),FieldSurvey.PAN_SPAN)) advice=text("far",FieldSurvey.PAN_SPAN);
        else {
            int x=sample.x()-pos.getX(),z=sample.z()-pos.getZ();
            double along=x*dx+z*dz,across=x*dz-z*dx;
            if(x*x+z*z<FieldSurvey.PAN_SPACING*FieldSurvey.PAN_SPACING)
                advice=text(sample.clue().ore==Ore.SILVER?"silver":"gold");
            else if(Math.abs(across)>Math.abs(along)*Math.tan(Math.PI/8)) advice=text("across");
            else advice=text("aligned",ProspectingMap.mineral(sample.clue().ore),bearing(x,z));
        }
        return text(source==AxisSource.FAULT?"fault":"bed",bearing(dx,dz),bearing(-dx,-dz),advice);
    }

    private static Component bearing(double dx,double dz) {
        return Component.translatable(SalmonReading.KEY+PlanetCommands.direction(dx,dz));
    }

    private static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}
}
