package org.realisticworldgen.mixin;

import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.animal.AgeableWaterCreature;
import net.minecraft.world.entity.animal.squid.GlowSquid;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import org.realisticworldgen.fabric.SubterraneanRiver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Glow squid born in a cave river are babies for life.
 *
 *  In 26.2 a squid is an AgeableMob: a baby starts at age -24000 and AgeableMob.aiStep adds a tick every server tick
 *  while canAgeUp() holds, which is isBaby() and not isAgeLocked(). The age lock is vanilla's own -- the golden
 *  dandelion's -- a synced flag written to the entity as "AgeLocked", so it survives save and reload and follows the
 *  squid out of the cave. This sets it, once, when the world spawns a glow squid in these waters: GlowSquid inherits
 *  finalizeSpawn from Squid, so the injection is on Squid and checks for a glow squid. The mixin extends Squid's own
 *  superclass so the protected age methods it calls are in reach. */
@Mixin(Squid.class)
public abstract class PlanetCaveSquidMixin extends AgeableWaterCreature {
    protected PlanetCaveSquidMixin(EntityType<? extends AgeableWaterCreature> type,Level level) {super(type,level);}
    @Inject(method="finalizeSpawn",at=@At("RETURN"))
    private void realisticWorldgen$caveBorn(ServerLevelAccessor level,DifficultyInstance difficulty,EntitySpawnReason reason,
                                          SpawnGroupData groupData,CallbackInfoReturnable<SpawnGroupData> result) {
        if(!((Object)this instanceof GlowSquid)||!SubterraneanRiver.staysSmall(level,this.blockPosition(),reason)) return;
        this.setAge(this.getBabyStartAge());
        this.setAgeLocked(true);
    }
}
