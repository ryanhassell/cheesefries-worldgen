package org.realisticworldgen.fabric;

import java.util.function.IntToDoubleFunction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlacerTraps;

/** A pan can distinguish red grains carried down from a diamond pipe.
 *  A garnet item itself has no provenance and cannot be used as a detector. */
final class StreamGarnet {
    private StreamGarnet() {}

    /** Retain the gold result even if only a man-made pool covers the margin.
     *  The other heavy minerals need a trap under the river's own water. */
    record Bed(PlacerGold.Reading gold,PlacerTraps.Site site,double trap) {
        Bed(PlacerGold.Reading gold) {this(gold,null,0);}

        double heavyGrade(IntToDoubleFunction supply) {
            if(site==null||site.bend()>=.5) return 0;
            double source=supply.applyAsDouble(site.reach());
            if(!(source>0&&source<=1)) return 0;
            double sorted=trap*PlacerGold.competence(site.gradient())*PlacerGold.lag(site.grain());
            return Math.min(1,source*sorted);
        }
    }

    static Bed bed(PlacerGold.Inputs in,int x,int y,int z,PlacerHost host) {
        var column=GoldPanning.bed(in,x,y,z);
        if(column==null) return new Bed(null);
        var gold=PlacerGold.evaluate(in,x,z,column);
        if(host!=PlacerHost.COARSE&&host!=PlacerHost.SAND&&host!=PlacerHost.BLACK_SAND) return new Bed(gold);
        if(!Double.isFinite(column.water())||Math.floor(column.water())<=Math.floor(column.height()))
            return new Bed(gold);
        var site=gold!=null?gold.site():in.traps(x,z,column);
        if(site==null||site.reach()<0) return new Bed(gold);
        double weight=Math.max(Math.max(site.bar()*PlacerGold.W_BAR,site.lee()*PlacerGold.W_LEE),
                Math.max(site.plunge()*PlacerGold.W_PLUNGE,site.runout()*PlacerGold.W_RUNOUT));
        weight=Math.max(weight,Math.max(site.braid()*PlacerGold.W_BRAID,
                Math.max(site.rapidGravel()*PlacerGold.W_RAPID,site.riffleTail()*PlacerGold.W_RIFFLE)));
        return weight>PlacerGold.STRAIGHT_FLOOR?new Bed(gold,site,weight):new Bed(gold);
    }

    /** The feeding reach may differ from the cell at the player's feet. Only read the
     *  cached garnet field after gravel, water, depth, cover and local sorting pass.
     *  No direct diamond check here. The red grains travel beyond the diamond reach. */
    static double grade(Bed bed,PlacerHost host,IntToDoubleFunction supply) {
        return host==PlacerHost.COARSE?bed.heavyGrade(supply):0;
    }

    enum Sign {
        NONE,TRACE,GEM,SPENT;
        ItemStack find() {return this==GEM?new ItemStack(NewOreItems.GARNET):ItemStack.EMPTY;}
        String key() {
            return "message."+RealisticWorldgen.ID+"."+switch(this) {
                case SPENT -> "gold_pan.panned_out";
                case GEM -> "pyrope.gem";
                case TRACE -> "pyrope.trace";
                case NONE -> throw new IllegalStateException("No garnet reading");
            };
        }
    }

    record Draw(PanYield.Pan gold,Sign sign,double seen) {}

    static Draw draw(PanStock stock,PlacerGold.Reading reading,PlacerHost host,double grade,
                     int x,int z,long now,double u,double pocket) {
        return draw(stock,reading,host,grade,false,x,z,now,u,pocket);
    }

    static Draw draw(PanStock stock,PlacerGold.Reading reading,PlacerHost host,double grade,
                     boolean otherMineral,int x,int z,long now,double u,double pocket) {
        double seen=reading==null&&grade==0&&!otherMineral?1:stock.pan(x,z,now);
        var gold=PanYield.pan(reading,host,seen,u,pocket);
        return new Draw(gold,sign(gold,grade,seen,pocket),seen);
    }

    /** Only a gold miss leaves its pocket roll free. Use its upper end, leaving
     *  the lower half for other minerals. A trace is evidence, never a second item. */
    static Sign sign(PanYield.Pan gold,double grade,double stock,double pocket) {
        if(gold.find()||gold.pannedOut()||!(grade>0)) return Sign.NONE;
        if(stock<PanYield.PANNED_OUT_STOCK)
            return gold.colour()==PanYield.Colour.NONE?Sign.SPENT:Sign.NONE;
        if(pocket>=1-.12*grade*stock) return Sign.GEM;
        if(gold.colour()==PanYield.Colour.NONE&&pocket>=1-.50*Math.sqrt(grade)*stock) return Sign.TRACE;
        return Sign.NONE;
    }

    static final String CRITERION="panned_pyrope";
    static void note(ServerLevel level,ServerPlayer player) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/pyrope");
        var entry=level.getServer().getAdvancements().get(id);
        if(entry!=null&&entry.value().criteria().containsKey(CRITERION))
            player.getAdvancements().award(entry,CRITERION);
    }
}
