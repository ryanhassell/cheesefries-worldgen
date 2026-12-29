package org.realisticworldgen.fabric;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;

/** MU-11. One opening per target, shared by all attackers. Only actual health damage reaches this rule. */
public enum SilverMark {
    NONE, MARK, SPEND;

    public static boolean silverHit(DamageSource source) {
        var direct = source.getDirectEntity();
        if (direct instanceof SilverContent.SilverArrow) return source.is(DamageTypes.ARROW);
        return direct instanceof LivingEntity attacker && direct == source.getEntity()
                && attacker.getMainHandItem().getItem() instanceof SilverContent.SilverSword
                && (source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK)
                    || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO));
    }

    public static SilverMark hit(long now, long until, boolean bane, boolean silver) {
        if (!bane) return NONE;
        // A second silver hit spends the opening too. It cannot refresh and spend on the same hit.
        if (until != 0 && now < until) return SPEND;
        return silver ? MARK : NONE;
    }

    public long deadline(long now) {
        return this == MARK ? now + 120 : 0;
    }

    public float damage(float loss) {
        return this == SPEND ? Math.min(Float.MAX_VALUE, loss * 1.5F) : loss;
    }
}
