package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.ValidationContext;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.realisticworldgen.planet.Deposits;

/** A merchant's survey is a snapshot. Restock and multiplayer purchases share the vanilla saved map ID. */
record ProspectingMap(int level) implements LootItemFunction {
    static final MapCodec<ProspectingMap> CODEC=Codec.intRange(2,5).fieldOf("level")
            .xmap(ProspectingMap::new,ProspectingMap::level);
    private static final String KEY="map."+RealisticWorldgen.ID+".prospector.";
    static Component mineral(Deposits.Ore ore) {return Component.translatable(KEY+ore.id());}
    @Override public MapCodec<ProspectingMap> codec() {return CODEC;}
    @Override public void validate(ValidationContext context) {}

    @Override public ItemStack apply(ItemStack stack,LootContext context) {
        var world=context.getLevel();
        var point=context.getOptional(LootContextParams.ORIGIN);
        if(point==null||world==null||world.dimension()!=Level.OVERWORLD||!stack.is(Items.FILLED_MAP)
                ||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return ItemStack.EMPTY;
        var origin=BlockPos.containing(point);
        var deposits=Deposits.of(generator.model());
        int x=origin.getX(),z=origin.getZ();
        var chunks=MineralSurvey.loaded(world);
        var find=MineralSurvey.survey(origin,MineralSurvey.District.values()[level-2],
                r->deposits.near(x-r,z-r,x+r,z+r),chunks);
        return issue(stack,find,chunks,pos->{
            var data=sheet(pos.getX(),pos.getZ());
            var id=world.getFreeMapId();
            world.setMapData(id,data);
            stack.set(DataComponents.MAP_ID,id);
            return data;
        });
    }

    static MapItemSavedData sheet(int x,int z) {
        var map=MapItemSavedData.createFresh(x,z,(byte)1,true,true,Level.OVERWORLD);
        int cx=SurveySketch.center(x),cz=SurveySketch.center(z);
        if(map.centerX==cx&&map.centerZ==cz)return map;
        // Vanilla's public factory always snaps to the grid. The save codec also supports
        // off-grid centres. Keep every other vanilla default intact, including tracking.
        var ops=net.minecraft.nbt.NbtOps.INSTANCE;
        var tag=(net.minecraft.nbt.CompoundTag)MapItemSavedData.CODEC.encodeStart(ops,map).getOrThrow();
        tag.putInt("xCenter",cx);
        tag.putInt("zCenter",cz);
        return MapItemSavedData.CODEC.parse(ops,tag).getOrThrow();
    }

    // Vanilla skips an empty result. A failed district never allocates a saved map.
    static ItemStack issue(ItemStack stack,MineralSurvey.Find find,MineralSurvey.Loaded chunks,
                           Function<BlockPos,MapItemSavedData> create) {
        if(find==null||stack.has(DataComponents.MAP_ID)) return ItemStack.EMPTY;
        var data=create.apply(find.surface());
        if(data==null) return ItemStack.EMPTY;
        chart(stack,data,find,chunks);
        return stack;
    }

    static void chart(ItemStack stack,MapItemSavedData data,MineralSurvey.Find find,MineralSurvey.Loaded chunks) {
        var pos=find.surface();
        MapItemSavedData.addTargetDecoration(stack,pos,ProspectorRestock.MARKER+find.ore().id(),MapDecorationTypes.RED_X);
        stack.set(DataComponents.CUSTOM_NAME,Component.translatable(KEY+"title",mineral(find.ore())));
        // Legacy "deep" covered every depth over 12, even below the table's reach.
        boolean beyond=find.depth()>MineralSurvey.DEPTH;
        String band=beyond?"beyond":find.depth()<=12?"shallow":"buried";
        stack.set(DataComponents.LORE,new ItemLore(List.of(
                Component.translatable(KEY+band),
                beyond?Component.translatable(KEY+"limit").withStyle(ChatFormatting.GOLD)
                        :Component.translatable(KEY+"survey"))));
        // Scale 1. One actual surface reading per 4x4 pixels, at most 256 non-loading chunk lookups.
        // Unknown territory stays blank. Exploring fills in the sketch with normal map detail.
        for(int v=0;v<128;v+=8) for(int u=0;u<128;u+=8) {
            int x=data.centerX-128+u*2,z=data.centerZ-128+v*2;
            var ground=chunks.chunk(x>>4,z>>4);
            if(ground==null) continue;
            for(int j=0;j<8;j+=4) for(int i=0;i<8;i+=4) {
                int sx=x+2*i+4,sz=z+2*j+4;
                if(!ground.inside(sx,sz)) continue;
                int h=ground.height(sx,sz);
                var state=ground.state(sx,h,sz);
                if(state.isAir()) continue;
                int relief=h-pos.getY();
                var colour=state.getFluidState().is(Fluids.WATER)?MapColor.WATER:
                        relief>8?MapColor.STONE:relief< -8?MapColor.GRASS:MapColor.SAND;
                var shade=relief>3?MapColor.Brightness.HIGH:relief< -3?MapColor.Brightness.LOW:MapColor.Brightness.NORMAL;
                byte ink=colour.getPackedId(shade);
                for(int a=0;a<4;a++) for(int b=0;b<4;b++) data.setColor(u+i+a,v+j+b,ink);
            }
        }
    }
}
