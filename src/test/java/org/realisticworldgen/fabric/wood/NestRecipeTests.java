package org.realisticworldgen.fabric.wood;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.wood.TreeHollowBlock.*;

class NestRecipeTests {
    private static final String DATA="/data/realistic_worldgen/";
    private static final String ART="/assets/realistic_worldgen/";
    private static BlockState empty;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        empty=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE).add(WOOD,BARE,FACING)
                .create(Block::defaultBlockState,BlockState::new).any().setValue(WOOD,Wood.OAK).setValue(BARE,false);
    }

    private static JsonObject read(String path) throws IOException {
        var stream=NestRecipeTests.class.getResourceAsStream(path+".json");
        assertNotNull(stream,path);
        try(var reader=new InputStreamReader(stream,StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static JsonObject recipe(String name,String ingredient,String result) throws IOException {
        var unlock=read(DATA+"advancement/recipes/misc/"+name);
        var requirements=unlock.getAsJsonArray("requirements");
        assertEquals(1,requirements.size());
        var criteria=unlock.getAsJsonObject("criteria");
        var items=criteria.getAsJsonObject(requirements.get(0).getAsJsonArray().get(0).getAsString())
                .getAsJsonObject("conditions").getAsJsonArray("items");
        assertEquals(ingredient,items.get(0).getAsJsonObject().get("items").getAsString());
        assertEquals("realistic_worldgen:"+name,unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var recipe=read(DATA+"recipe/"+name);
        assertEquals("realistic_worldgen:"+result,recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1,recipe.getAsJsonObject("result").get("count").getAsInt());
        return recipe;
    }

    @Test void sticksAndWheatYieldOnePlainCup() throws IOException {
        var recipe=recipe("bird_nest","minecraft:wheat","bird_nest");
        var pattern=recipe.getAsJsonArray("pattern");
        assertEquals(2,pattern.size());
        assertEquals("SWS",pattern.get(0).getAsString());
        assertEquals(" S ",pattern.get(1).getAsString());
        assertEquals("minecraft:stick",recipe.getAsJsonObject("key").get("S").getAsString());
        assertEquals("minecraft:wheat",recipe.getAsJsonObject("key").get("W").getAsString());
        assertFalse(recipe.getAsJsonObject("result").has("components"));
    }

    @Test void allLogRecipesPreserveBarkAndOpenTowardsThePlacer() throws IOException {
        var selector=read(ART+"items/tree_hollow").getAsJsonObject("model");
        for(var wood:Wood.values()) for(boolean bare:new boolean[]{false,true}) {
            String log=bare?wood.strippedId():wood.logId();
            String name=log.equals("minecraft:oak_log")?"tree_hollow":"tree_hollow_from_"+log.split(":")[1];
            var recipe=recipe(name,log,"tree_hollow");
            var ingredients=recipe.getAsJsonArray("ingredients");
            assertEquals(2,ingredients.size());
            assertEquals(log,ingredients.get(0).getAsString());
            assertEquals("minecraft:flint",ingredients.get(1).getAsString());
            var json=recipe.getAsJsonObject("result").getAsJsonObject("components").get("minecraft:block_state");
            var shell=BlockItemStateProperties.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
            assertEquals(Map.of("wood",wood.getSerializedName(),"bare",Boolean.toString(bare)),shell.properties());
            for(var look:Direction.Plane.HORIZONTAL) {
                var placed=placedShell(empty,shell,look);
                assertEquals(look.getOpposite(),placed.getValue(FACING));
                assertEquals(wood,placed.getValue(WOOD));
                assertEquals(bare,placed.getValue(BARE));
                assertEquals(bare?wood.stripped():wood.log(),log(placed).getBlock());
            }
            var block=select(select(selector,"bare",Boolean.toString(bare)),"wood",wood.getSerializedName());
            String model=block.get("model").getAsString().split(":")[1];
            if(model.startsWith("item/"))model=read(ART+"models/"+model).get("parent").getAsString().split(":")[1];
            assertEquals("block/tree_hollow_open_"+wood.getSerializedName()+(bare?"_bare":""),model);
            // Vanilla cherry has separate models for the three log axes.
            String trunk=log.replace(":",":block/")+(wood==Wood.CHERRY?"_y":"");
            assertEquals(trunk,read(ART+"models/"+model).get("parent").getAsString());
        }
    }

    private static JsonObject select(JsonObject model,String property,String value) {
        assertEquals("minecraft:block_state",model.get("property").getAsString());
        assertEquals(property,model.get("block_state_property").getAsString());
        for(var option:model.getAsJsonArray("cases")) {
            var branch=option.getAsJsonObject();
            if(branch.get("when").getAsString().equals(value))return branch.getAsJsonObject("model");
        }
        return model.getAsJsonObject("fallback");
    }

    @Test void shellCannotSmuggleLootEggsOrOldFacingIntoAPlacement() {
        for(var key:new String[]{"held","species","facing"}) {
            var forged=new BlockItemStateProperties(Map.of("wood","oak",key,"cache"));
            assertNull(placedShell(empty,forged,Direction.SOUTH),key);
        }
        assertEquals(Wood.OAK,placedShell(empty,BlockItemStateProperties.EMPTY,Direction.WEST).getValue(WOOD));
    }
}
