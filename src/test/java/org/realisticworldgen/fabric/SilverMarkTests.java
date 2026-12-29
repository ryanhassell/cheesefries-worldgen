package org.realisticworldgen.fabric;

import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.mixin.SilverMarkMixin;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import static org.junit.jupiter.api.Assertions.*;

class SilverMarkTests {
    @Test void onlySilverAgainstBaneOpensAndOnlyOneHitBenefits() {
        assertEquals(SilverMark.NONE, SilverMark.hit(4, 0, false, true));
        assertEquals(SilverMark.NONE, SilverMark.hit(4, 0, true, false));
        var first = SilverMark.hit(4, 0, true, true);
        assertEquals(SilverMark.MARK, first);
        assertEquals(5F, first.damage(5F));
        assertEquals(124L, first.deadline(4));
        for (boolean silver : new boolean[]{false, true}) {
            var second = SilverMark.hit(123, first.deadline(4), true, silver);
            assertEquals(SilverMark.SPEND, second);
            assertEquals(3.75F, second.damage(2.5F));
            assertEquals(0L, second.deadline(123));
            assertEquals(2F, SilverMark.hit(124, second.deadline(123), true, false).damage(2F));
        }
    }

    @Test void exactExpiryRearmingAndTagRemoval() {
        long now = 4_500_000_000L;
        long until = SilverMark.MARK.deadline(now);
        assertEquals(SilverMark.NONE, SilverMark.hit(now + 1, until, false, true));
        assertEquals(SilverMark.NONE, SilverMark.hit(now + 120, until, true, false));
        var next = SilverMark.hit(now + 120, until, true, true);
        assertEquals(SilverMark.MARK, next);
        assertEquals(now + 240, next.deadline(now + 120));
        assertEquals(0L, SilverMark.NONE.deadline(now));
        assertEquals(Float.MAX_VALUE, SilverMark.SPEND.damage(Float.MAX_VALUE));
    }

    @Test void hookAndWeaponHintsShipTogether() throws Exception {
        var base = "/assets/realistic_worldgen/lang/en_us.json";
        try (var in = getClass().getResourceAsStream(base)) {
            assertNotNull(in);
            var lang = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(lang.get("tooltip.realistic_worldgen.silver_mark").getAsString().contains("6 seconds"));
            assertTrue(lang.get("tooltip.realistic_worldgen.silver_followup").getAsString().contains("50%"));
        }
        try (var in = getClass().getResourceAsStream("/realistic_worldgen.prospector.mixins.json")) {
            assertNotNull(in);
            var config = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(config.getAsJsonArray("mixins").contains(new com.google.gson.JsonPrimitive("SilverMarkMixin")));
        }
    }

    private static String signature(Method method) {
        return method.getName() + MethodType.methodType(method.getReturnType(),
                method.getParameterTypes()).descriptorString();
    }

    @Test void hookMatchesTheHealthDamageArgumentAndVanillaTracker() throws Exception {
        var hook = SilverMarkMixin.class.getDeclaredMethod("realisticWorldgen$silver", float.class,
                ServerLevel.class, DamageSource.class).getAnnotation(ModifyVariable.class);
        assertNotNull(hook);
        var target = LivingEntity.class.getDeclaredMethod("actuallyHurt", ServerLevel.class, DamageSource.class, float.class);
        assertArrayEquals(new String[]{signature(target)}, hook.method());
        assertTrue(hook.argsOnly());
        assertEquals(0, hook.ordinal());
        assertEquals(1, hook.require());
        assertEquals(1, hook.allow());
        assertEquals("INVOKE", hook.at()[0].value());
        assertEquals(LivingEntity.class.descriptorString() + signature(LivingEntity.class.getMethod("getCombatTracker")),
                hook.at()[0].target());
    }

    @Test void zeroReturnsAfterAbsorptionAndBothLogAndHealthReadTheSameArgument() throws Exception {
        var sequence = new ArrayList<String>();
        try (var in = LivingEntity.class.getResourceAsStream("LivingEntity.class")) {
            assertNotNull(in);
            var method = ClassFile.of().parse(in.readAllBytes()).methods().stream()
                    .filter(m -> m.methodName().equalsString("actuallyHurt")).findFirst().orElseThrow();
            boolean afterGate = false;
            for (var op : method.code().orElseThrow()) {
                if (op instanceof InvokeInstruction call) {
                    var name = call.name().stringValue();
                    if (name.equals("getCombatTracker")) afterGate = true;
                    if (List.of("getDamageAfterArmorAbsorb", "getDamageAfterMagicAbsorb", "setAbsorptionAmount",
                            "getCombatTracker", "recordDamage", "getHealth", "setHealth").contains(name)) sequence.add(name);
                    if (name.equals("setHealth")) break;
                } else if (op instanceof java.lang.classfile.Instruction insn) {
                    if (insn.opcode() == Opcode.RETURN) sequence.add("return");
                    if (afterGate && insn instanceof LoadInstruction load && load.slot() == 3) sequence.add("loss");
                }
            }
        }
        assertEquals(List.of("return", "getDamageAfterArmorAbsorb", "getDamageAfterMagicAbsorb", "setAbsorptionAmount",
                "return", "getCombatTracker", "loss", "recordDamage", "getHealth", "loss", "setHealth"), sequence);
    }
}
