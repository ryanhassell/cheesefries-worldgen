package org.realisticworldgen.mixin;

import net.minecraft.world.entity.Entity;
import org.realisticworldgen.fabric.RiverEntityState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Gives every entity a lazily created {@link RiverEntityState}; the field is created only when the river push first asks. */
@Mixin(Entity.class)
public abstract class EntityRiverStateMixin implements RiverEntityState.Holder {
    @Unique private RiverEntityState realisticWorldgen$riverState;

    @Override public RiverEntityState realisticWorldgen$riverState() {
        RiverEntityState state=realisticWorldgen$riverState;
        if(state==null)realisticWorldgen$riverState=state=new RiverEntityState();
        return state;
    }
}
