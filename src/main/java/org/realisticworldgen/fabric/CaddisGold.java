package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.RiverMargins;

/** PF-W2G. Only the recovered tube records the grains. Placement, growth and rendering never sample gold. */
final class CaddisGold {
    private CaddisGold() {}
    private static final String FLAG="realistic_worldgen:gold_flecks";
    private static final String NAME="item.realistic_worldgen.caddis_case.gold";

    static boolean marked(ItemStack stack) {
        var tag=stack.get(DataComponents.CUSTOM_DATA);
        return tag!=null&&tag.copyTag().getBooleanOr(FLAG,false);
    }

    private static ItemStack mark(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.putBoolean(FLAG,true));
        stack.set(DataComponents.ITEM_NAME,Component.translatable(NAME).withStyle(ChatFormatting.GOLD));
        var lore=stack.getOrDefault(DataComponents.LORE,ItemLore.EMPTY);
        stack.set(DataComponents.LORE,lore.withLineAdded(Component.translatable(NAME+".hint")));
        return stack;
    }

    /** Respect the loot roll, including no drops, partial losses and multiple entries. A mixed cell may split one stack. */
    static List<ItemStack> drops(BlockState state,List<ItemStack> rolled,BooleanSupplier natural) {
        int left=state.getValue(CaddisBlock.TUBES);
        if(state.getValue(CaddisBlock.PLACED)) {
            left=Math.min(left,state.getValue(CaddisBlock.STORED_FLECKS));
            if(left==0) return rolled;
        } else if(!state.getValue(CaddisBlock.WATERLOGGED)
                ||rolled.stream().noneMatch(s->s.is(state.getBlock().asItem()))||!natural.getAsBoolean()) return rolled;

        return split(state.getBlock().asItem(),rolled,left);
    }

    static List<ItemStack> split(Item item,List<ItemStack> rolled,int left) {
        var out=new ArrayList<ItemStack>(rolled.size()+1);
        for(var stack:rolled) {
            if(left==0||!stack.is(item)) {out.add(stack);continue;}
            int n=Math.min(left,stack.getCount());
            out.add(mark(stack.copyWithCount(n)));
            if(n<stack.getCount()) out.add(stack.copyWithCount(stack.getCount()-n));
            left-=n;
        }
        return out;
    }

    /** The broken cell may already be water. Use the original case state and check the surviving bed and sky. */
    static boolean collect(BlockState state,LootParams.Builder params) {
        var level=params.getLevel();
        var origin=params.getOptionalParameter(LootContextParams.ORIGIN);
        if(origin==null||!(params.getOptionalParameter(LootContextParams.THIS_ENTITY) instanceof ServerPlayer)
                ||params.getOptionalParameter(LootContextParams.EXPLOSION_RADIUS)!=null
                ||level.dimension()!=Level.OVERWORLD
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return false;
        var pos=BlockPos.containing(origin);
        var bed=level.getBlockState(pos.below());
        if(CaddisContent.bedOf(bed)!=state.getValue(CaddisBlock.BED)
                ||!CaddisContent.river(level.getBiome(pos).unwrapKey().orElse(null))) return false;
        var above=level.getBlockState(pos.above());
        var air=above.isAir()?pos.above():pos.above(2);
        if(!open(above,level.getBlockState(air),level.canSeeSky(air))) return false;
        var model=generator.model();
        var in=model.deriveOnce(PlacerGold.Inputs.class,()->PlacerGold.Inputs.of(model));
        return flecks(in,pos.getX(),pos.getY()-1,pos.getZ(),GoldPanning.hostOf(bed));
    }

    static boolean open(BlockState above,BlockState air,boolean sky) {
        return sky&&air.isAir()&&(above.isAir()||above.is(Blocks.WATER)&&above.getFluidState().isSource());
    }

    /** A single bed column at the pan's coordinates. A case records potential, independent of shared pan stock. */
    static boolean flecks(PlacerGold.Inputs in,int x,int y,int z,PlacerHost host) {
        var s=GoldPanning.bed(in,x,y,z);
        if(s==null||!Double.isFinite(s.water())||Math.floor(s.water())<=Math.floor(s.height())) return false;
        var r=PlacerGold.evaluate(in,x,z,s);
        return r!=null&&r.site().gradient()>=RiverMargins.SLACK_GRADE&&good(r,host);
    }

    static boolean good(PlacerGold.Reading r,PlacerHost host) {
        if(host!=PlacerHost.SAND&&host!=PlacerHost.COARSE&&host!=PlacerHost.BLACK_SAND) return false;
        double fresh=PanYield.rEff(r,host,1);
        if(!Double.isFinite(fresh)) return false;
        return switch(PanYield.colour(fresh)) {
            case GOOD,RICH -> true;
            default -> false;
        };
    }
}
