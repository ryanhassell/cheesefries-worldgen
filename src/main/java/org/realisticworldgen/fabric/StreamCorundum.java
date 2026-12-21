package org.realisticworldgen.fabric;

import java.util.function.IntToDoubleFunction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerHost;

/** A gravel sample can carry corundum from a marble lens, basalt or both at a fork. */
final class StreamCorundum {
    private StreamCorundum() {}

    record Grains(double ruby,double sapphire) {
        static final Grains EMPTY=new Grains(0,0);
        boolean present() {return ruby>0||sapphire>0;}
    }

    static Grains sample(StreamGarnet.Bed bed,PlacerHost host,boolean gravel,
                         IntToDoubleFunction red,IntToDoubleFunction blue) {
        if(host!=PlacerHost.COARSE||!gravel||bed.site()==null) return Grains.EMPTY;
        return new Grains(bed.heavyGrade(red),bed.heavyGrade(blue));
    }

    enum Gem {
        RUBY("ruby"),SAPPHIRE("sapphire");
        final String name;
        final ResourceKey<LootTable> table;
        Gem(String name) {
            this.name=name;
            table=ResourceKey.create(Registries.LOOT_TABLE,id("pan/pan_"+name));
        }
        String criterion() {return "panned_"+name;}
        boolean matches(ItemStack stack) {
            return !stack.isEmpty()&&stack.is(this==RUBY?NewOreItems.RUBY:NewOreItems.SAPPHIRE);
        }
        void note(ServerLevel level,ServerPlayer player) {
            var entry=level.getServer().getAdvancements().get(id("prospecting/stream_"+name));
            if(entry!=null&&entry.value().criteria().containsKey(criterion()))
                player.getAdvancements().award(entry,criterion());
        }
    }

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    enum Sign {
        NONE(null,false),SPENT(null,false),RED(Gem.RUBY,false),BLUE(Gem.SAPPHIRE,false),
        RUBY(Gem.RUBY,true),SAPPHIRE(Gem.SAPPHIRE,true);
        final Gem gem;
        final boolean recovered;
        Sign(Gem gem,boolean recovered) {this.gem=gem;this.recovered=recovered;}
        String key(boolean lens) {
            if(this==NONE) throw new IllegalStateException("No corundum");
            String prefix="message."+RealisticWorldgen.ID+".";
            return this==SPENT?prefix+"gold_pan.panned_out":
                    prefix+"stream_"+gem.name+"."+(recovered?"gem":lens?"lens":"trace");
        }
    }

    /** Use a salted permutation of the pan's existing random input. Fixed subranges keep
     *  one colour from moving the other colour's odds. One reward across all minerals. */
    static Sign sign(Grains grains,StreamGarnet.Draw gravel,StreamTin.Draw tin,StreamPlatinum.Sign grey,double pocket) {
        if(!grains.present()||gravel.gold().find()||gravel.gold().pannedOut()||gravel.sign()==StreamGarnet.Sign.GEM
                ||tin.recovered()||grey==StreamPlatinum.Sign.NUGGET) return Sign.NONE;
        boolean quiet=gravel.gold().colour()==PanYield.Colour.NONE&&gravel.sign()==StreamGarnet.Sign.NONE
                &&!tin.showsTin()&&grey==StreamPlatinum.Sign.NONE;
        double stock=gravel.seen();
        if(stock<PanYield.PANNED_OUT_STOCK) return quiet?Sign.SPENT:Sign.NONE;
        double roll=Noise.unit(Double.doubleToLongBits(pocket)^0x434F52554E44L);
        if(roll<.04*grains.ruby()*stock) return Sign.RUBY;
        if(roll>=.04&&roll<.04+.04*grains.sapphire()*stock) return Sign.SAPPHIRE;
        if(!quiet) return Sign.NONE;
        if(roll>=.08&&roll<.08+.25*Math.sqrt(grains.ruby())*stock) return Sign.RED;
        if(roll>=.33&&roll<.33+.25*Math.sqrt(grains.sapphire())*stock) return Sign.BLUE;
        return Sign.NONE;
    }
}
