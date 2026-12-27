package org.realisticworldgen.fabric;

import java.util.List;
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
import org.realisticworldgen.planet.SteamCaveEnvironment;
import org.realisticworldgen.planet.SteamCaves;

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
        if(chunk==null) return text("loose");
        int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);
        var model=gen.model();
        if(top!=pos.getY()) {
            // Only the exact wall cells used by SteamCaveDressing. Never build a planet's cave
            // inventory on a click, and never project an arbitrary cave onto the nearest basin.
            if(top<pos.getY()||!chunk.getBlockState(pos).is(GeyserContent.SILICEOUS_SINTER)) return text("loose");
            var steam=model.derived(SteamCaveEnvironment.class);
            if(steam==null||!steam.siliceousCrust(x,pos.getY(),z)) return text("loose");
            // A warm steam environment already owns the geyser layout.
            var body=steam.owner(x,pos.getY(),z);
            var field=source(body,model.geyserBasins().fields());
            if(field==null) return text("loose");
            // The cave can run across a province boundary. Compare from the feeder's surface
            // vent, using the basin's projected strike, not the direction of the tunnel.
            var vent=BlockPos.containing(body.ventX(),0,body.ventZ());
            return text("source",read(field.axisSource(),field.strikeX(),field.strikeZ(),
                    model.geology.at(body.ventX(),body.ventZ()),vent,metal(off),FieldSurvey.read(lens)));
        }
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

    static GeyserBasins.Field source(SteamCaves.Body body,List<GeyserBasins.Field> fields) {
        if(body==null||body.field()<0||body.field()>=fields.size()) return null;
        var field=fields.get(body.field());
        if(field.id()!=body.field()||body.geyser()<0||body.geyser()>=field.geysers().size()) return null;
        var vent=field.geysers().get(body.geyser());
        return vent.id()==body.geyser()&&vent.spouter()&&vent.fissure()==body.fissure()
                &&vent.x()==body.ventX()&&vent.z()==body.ventZ()?field:null;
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
