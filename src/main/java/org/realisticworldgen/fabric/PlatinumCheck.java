package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;

/** Lens check of heavy residue after three otherwise quiet pans. Never a survey specimen or a payout. */
final class PlatinumCheck {
    private PlatinumCheck() {}
    static final String TAG=RealisticWorldgen.ID+":platinum_check";
    static final String KEY="message."+RealisticWorldgen.ID+".platinum_check.";
    static final int SPACING=8,RANGE=192;

    // Store only an unfinished comparison or its last conclusion, never both.
    record Pending(int reach,long first,Long second) {}

    static int separation(long a,long b) {
        long x=(long)PanStock.keyX(a)-PanStock.keyX(b),z=(long)PanStock.keyZ(a)-PanStock.keyZ(b);
        if(Math.abs(x)>RANGE||Math.abs(z)>RANGE||x*x+z*z>RANGE*RANGE) return 1;
        return x*x+z*z<SPACING*SPACING?-1:0;
    }

    static CompoundTag data(ItemStack pan) {
        var custom=pan.get(DataComponents.CUSTOM_DATA);
        return custom==null?new CompoundTag():custom.copyTag().getCompoundOrEmpty(TAG);
    }

    static Pending pending(CompoundTag tag) {
        int reach=tag.getIntOr("reach",-1);
        var first=tag.getLong("first");
        if(reach<0||first.isEmpty()||tag.contains("result")) return null;
        if(!tag.contains("second")) return new Pending(reach,first.get(),null);
        var second=tag.getLong("second");
        if(second.isEmpty()||separation(first.get(),second.get())!=0) return null;
        return new Pending(reach,first.get(),second.get());
    }

    private static void save(ItemStack pan,CompoundTag tag) {
        CustomData.update(DataComponents.CUSTOM_DATA,pan,t->t.put(TAG,tag));
    }

    static void finish(ItemStack pan,String result) {
        var tag=new CompoundTag();
        tag.putString("result",result);
        save(pan,tag);
    }

    static String status(ItemStack pan) {
        var tag=data(pan);
        var p=pending(tag);
        if(p!=null) return p.second==null?"one":"two";
        var result=tag.getStringOr("result","");
        return switch(result) {
            case "dust","clear","grains" -> result;
            default -> "idle";
        };
    }

    static void tooltip(ItemStack pan,List<Component> lines) {
        var state=status(pan);
        lines.add(3,Component.translatable(KEY+"how").withStyle(ChatFormatting.GRAY));
        if(!state.equals("idle")) lines.add(4,Component.translatable(KEY+"tip."+state).withStyle(ChatFormatting.AQUA));
    }

    static boolean testing(ItemStack pan,ItemStack lens,boolean sneak) {
        return sneak&&pan.is(GoldPanContent.GOLD_PAN)&&lens.is(GoldPanContent.HAND_LENS);
    }

    static void observed(ItemStack pan,ItemStack lens,boolean sneak,StreamPlatinum.Sign sign,boolean recovered) {
        if((sign==StreamPlatinum.Sign.TRACE||sign==StreamPlatinum.Sign.NUGGET&&recovered)&&testing(pan,lens,sneak))
            finish(pan,"grains");
    }

    // Both plain-bed exits share this check. Rewards and other minerals have already taken priority.
    static Component quiet(ItemStack pan,ItemStack lens,boolean sneak,BlockPos pos,StreamGarnet.Bed bed,
                           PlacerHost host,boolean gravel,double grade,double stock,PanYield.Pan result,Component ordinary) {
        if(result.find()||result.pannedOut()||result.colour()!=PanYield.Colour.NONE||!testing(pan,lens,sneak)) return ordinary;
        return Component.translatable(KEY+sample(pan,pos,bed,host,gravel,grade,stock));
    }

    static String sample(ItemStack pan,BlockPos pos,StreamGarnet.Bed bed,PlacerHost host,
                         boolean gravel,double grade,double stock) {
        if(!StreamPlatinum.accepts(host,gravel)) return "sediment";
        var site=bed.site();
        if(site==null||site.reach()<0||!(bed.trap()>PlacerGold.STRAIGHT_FLOOR)
                ||!Double.isFinite(site.bend())||!(grade>=0&&grade<=1)) return "shelter";
        if(site.bend()>=.5) return "outside";
        if(!(stock>=PanYield.PANNED_OUT_STOCK&&stock<=1)) return "worked";

        int reach=site.reach();
        long here=PanStock.key(pos.getX(),pos.getZ());
        var p=pending(data(pan));
        var tag=new CompoundTag();
        tag.putInt("reach",reach);
        if(p!=null&&p.reach==reach) {
            int a=separation(p.first,here),b=p.second==null?0:separation(p.second,here);
            if(a<0||b<0) return "repeat";
            if(a==0&&b==0) {
                if(p.second!=null) {
                    // Supply is fixed per feeding reach. Local sorting rescales it by a
                    // strictly positive factor at each eligible trap. Use the existing
                    // grade only here. No source query, second roll or saved hidden grade.
                    String result=grade>0?"dust":"clear";
                    finish(pan,result);
                    return result;
                }
                tag.putLong("first",p.first);
                tag.putLong("second",here);
                save(pan,tag);
                return "two";
            }
        }
        tag.putLong("first",here);
        save(pan,tag);
        return p==null?"one":"restart";
    }
}
