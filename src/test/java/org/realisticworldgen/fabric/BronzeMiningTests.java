package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.mixin.BronzeMiningMixin;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.BronzeMining.submergedFactor;

class BronzeMiningTests {
    static final Path ROOT=Path.of("src/main/resources");

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void bothCraftedToolsReachNormalSpeedWithoutStackingAquaAffinity() throws Exception {
        var speed=new AttributeInstance(Attributes.SUBMERGED_MINING_SPEED,a->{});
        double base=speed.getValue();
        assertEquals(.2,base,1e-9);
        // Vanilla 26.4.1 data/minecraft/enchantment/aqua_affinity.json, head slot, level one.
        speed.addTransientModifier(new AttributeModifier(Identifier.parse("minecraft:enchantment.aqua_affinity"),
                4,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        assertEquals(1,speed.getValue(),1e-9);
        for(String tool:List.of("bronze_pickaxe","bronze_shovel")) {
            var recipe=ROOT.resolve("data/realistic_worldgen/recipe/"+tool+".json");
            var id=Identifier.parse(JsonParser.parseString(Files.readString(recipe)).getAsJsonObject()
                    .getAsJsonObject("result").get("id").getAsString());
            assertEquals(1,submergedFactor(id,base));
            assertEquals(1,submergedFactor(id,speed.getValue()));
            assertEquals(1.25,submergedFactor(id,1.25));
            assertEquals(0,submergedFactor(id,0));
        }
    }

    @Test void switchingOffBronzeEndsTheBenefitImmediately() {
        var pick=Identifier.parse("realistic_worldgen:bronze_pickaxe");
        for(String next:List.of("realistic_worldgen:bronze_axe","realistic_worldgen:bronze_hoe",
                "realistic_worldgen:bronze_sword","other:bronze_pickaxe","minecraft:iron_pickaxe",
                "minecraft:diamond_shovel","minecraft:air")) {
            assertEquals(1,submergedFactor(pick,.2));
            assertEquals(.2,submergedFactor(Identifier.parse(next),.2),next);
        }
    }

    static String signature(Method m) {
        return m.getName()+MethodType.methodType(m.getReturnType(),m.getParameterTypes()).descriptorString();
    }

    @Test void sharedMixinSelectorsResolveToTheShippedPlayerAndAttributeMethods() throws Exception {
        var config=JsonParser.parseString(Files.readString(ROOT.resolve("realistic_worldgen.river.mixins.json"))).getAsJsonObject();
        assertTrue(config.getAsJsonArray("mixins").asList().stream().anyMatch(e->e.getAsString().equals("BronzeMiningMixin")));
        var handler=BronzeMiningMixin.class.getDeclaredMethod("realisticWorldgen$bronzeUnderwater",double.class);
        var hook=handler.getAnnotation(ModifyExpressionValue.class);
        assertNotNull(hook);
        var speed=Player.class.getDeclaredMethod("getDestroySpeed",BlockState.class);
        assertArrayEquals(new String[]{signature(speed)},hook.method());
        assertThrows(NoSuchMethodException.class,()->Player.class.getDeclaredMethod(speed.getName()+"Missing",BlockState.class));
        var field=Attributes.class.getField("SUBMERGED_MINING_SPEED");
        assertEquals(Attributes.class.descriptorString()+field.getName()+":"+field.getType().descriptorString(),
                hook.slice()[0].from().target());
        assertEquals(AttributeInstance.class.descriptorString()+signature(AttributeInstance.class.getDeclaredMethod("getValue")),
                hook.at()[0].target());
        assertEquals(Player.class.descriptorString()+signature(Player.class.getMethod("onGround")),hook.slice()[0].to().target());
    }

    @Test void multiplierIsInsideTheEyeWaterGateAndBeforeTheSeparateAirborneDivision() throws Exception {
        var order=new ArrayList<String>();
        try(var in=Player.class.getResourceAsStream("Player.class")) {
            assertNotNull(in);
            for(var m:ClassFile.of().parse(in.readAllBytes()).methods()) {
                if(!m.methodName().equalsString("getDestroySpeed")) continue;
                Label dry=null,grounded=null;
                for(var op:m.code().orElseThrow()) {
                    if(op instanceof FieldInstruction f) {
                        if(f.name().equalsString("WATER")||f.name().equalsString("SUBMERGED_MINING_SPEED"))
                            order.add(f.name().stringValue());
                    } else if(op instanceof InvokeInstruction call) {
                        String name=call.name().stringValue();
                        if(name.equals("getSelectedItem")||name.equals("isEyeInFluid")||name.equals("onGround")
                                ||name.equals("getValue")&&call.owner().asInternalName().equals("net/minecraft/world/entity/ai/attributes/AttributeInstance"))
                            order.add(name);
                    } else if(op instanceof BranchInstruction branch&&!order.isEmpty()) {
                        if(order.getLast().equals("isEyeInFluid")) {
                            assertEquals(Opcode.IFEQ,branch.opcode());
                            dry=branch.target();
                        } else if(order.getLast().equals("onGround")) {
                            assertEquals(Opcode.IFNE,branch.opcode());
                            grounded=branch.target();
                        }
                    } else if(op instanceof LabelTarget target) {
                        if(target.label().equals(dry)) order.add("dry");
                        if(target.label().equals(grounded)) order.add("grounded");
                    } else if(op instanceof Instruction i&&i.opcode()==Opcode.FDIV) order.add("divide");
                }
            }
        }
        assertEquals(List.of("getSelectedItem","WATER","isEyeInFluid","SUBMERGED_MINING_SPEED","getValue","dry","onGround","divide","grounded"),order);
    }
}
