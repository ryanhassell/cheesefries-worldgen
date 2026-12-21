package org.realisticworldgen.mixin;

import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Vanilla keeps separate codec and weighted pool lists, plus a lazily cached structure height. */
@Mixin(StructureTemplatePool.class)
public interface ProspectorPoolAccessor {
    @Mutable @Accessor("rawTemplates") void realisticWorldgen$setProspectorEntries(List<Pair<StructurePoolElement,Integer>> entries);
    @Accessor("templates") ObjectArrayList<StructurePoolElement> realisticWorldgen$weightedEntries();
    @Accessor("maxSize") void realisticWorldgen$resetPoolSize(int value);
}
