package org.realisticworldgen.fabric;

import java.util.function.IntToDoubleFunction;
import java.util.function.IntUnaryOperator;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlacerTraps;

/** Stream tin in ordinary river sediment. A Sample belongs to one completed pan,
 *  never to a player or to the block the player happens to carry. */
final class StreamTin {
    private StreamTin() {}
    static final ResourceKey<LootTable> TABLE=ResourceKey.create(Registries.LOOT_TABLE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"pan/pan_tin"));

    record Sample(PlacerGold.Reading gold,Grains tin) {}
    record Grains(boolean coarse,double richness) {}
    record Draw(PanYield.Pan gold,Grains tin,boolean recovered,boolean spent) {
        // Visible gold has priority over a trace, and a gold find always keeps its own roll.
        boolean showsTin() {return tin!=null&&(recovered||gold.colour()==PanYield.Colour.NONE&&!gold.pannedOut());}

        Component line() {
            String key="message."+RealisticWorldgen.ID+".";
            if(spent) return Component.translatable(key+"gold_pan.panned_out");
            return Component.translatable(key+"stream_tin."+(tin.coarse()?"coarse":"fine"));
        }
    }

    /** Read the natural four-layer bed once. A dry spot or boulder cannot trigger
     *  a tin search. Use the actual channel feeding this trap, even across a cell edge. */
    static Sample sample(PlacerGold.Inputs in,int x,int y,int z,PlacerHost host,
                         IntToDoubleFunction supply,IntUnaryOperator reach) {
        var column=GoldPanning.bed(in,x,y,z);
        if(column==null) return new Sample(null,null);
        var gold=PlacerGold.evaluate(in,x,z,column);
        if(host!=PlacerHost.COARSE&&host!=PlacerHost.SAND) return new Sample(gold,null);
        // A margin flooded by hand can have a river grade but no natural water.
        if(!Double.isFinite(column.water())||Math.floor(column.water())<=Math.floor(column.height()))
            return new Sample(gold,null);
        var site=gold!=null?gold.site():in.traps(x,z,column);
        if(site==null||site.reach()<0) return new Sample(gold,null);
        // A quiet, unsorted channel cannot retain a detectable concentrate.
        if(Math.max(Math.max(site.bar(),site.lee()),Math.max(site.plunge(),site.runout()))<=PlacerGold.STRAIGHT_FLOOR
                &&Math.max(site.braid(),Math.max(site.rapidGravel(),site.riffleTail()))<=PlacerGold.STRAIGHT_FLOOR)
            return new Sample(gold,null);
        double source=supply.applyAsDouble(site.reach());
        if(!(source>0&&source<=1)) return new Sample(gold,null);
        var trap=PlacerGold.read(in.seed(),x,z,source,reach.applyAsInt(site.reach()),site,0);
        return new Sample(gold,grains(trap,host));
    }

    // Same seven trap weights and cut-bank damping. No gold-specific junction bonus.
    private static Grains grains(PlacerGold.Reading trap,PlacerHost host) {
        if(trap.trap()==PlacerGold.Trap.STRAIGHT) return null;
        boolean coarse=trap.fining()==PlacerGold.Fining.PROXIMAL;
        // Gravel holds the heaviest grains. Sand retains finer ones downstream.
        double fit=(host==PlacerHost.COARSE)==coarse?1:.55;
        double richness=trap.rCoarse()*fit;
        return richness>=PanYield.R_FLOOR?new Grains(coarse,richness):null;
    }

    /** One draw for both minerals. Only if gold missed is the unused pocket roll
     *  available to recover tin. A colourless, unsupplied bed creates no stock rows. */
    static Draw draw(PanStock stock,Sample sample,PlacerHost host,int x,int z,long now,double u,double pocket) {
        var tin=sample.tin();
        double seen=sample.gold()==null&&tin==null?1:stock.pan(x,z,now);
        var gold=PanYield.pan(sample.gold(),host,seen,u,pocket);
        if(tin==null||gold.find()||gold.pannedOut()) return new Draw(gold,null,false,false);
        boolean spent=seen<PanYield.PANNED_OUT_STOCK;
        boolean recover=!spent&&pocket<.45*tin.richness()*seen;
        return new Draw(gold,tin,recover,spent);
    }
}
