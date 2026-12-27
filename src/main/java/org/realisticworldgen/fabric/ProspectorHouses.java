package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.realisticworldgen.mixin.ProspectorPoolAccessor;

/** Append before spawn generation. Respect the world's own pool, processors, weights and fallback. */
final class ProspectorHouses {
    private ProspectorHouses() {}
    static final List<String> STYLES=List.of("plains","taiga","snowy","savanna","desert");

    static void install(RegistryAccess access) {
        var pools=access.lookupOrThrow(Registries.TEMPLATE_POOL);
        for(String style:STYLES) {
            String village="village/"+style+"/";
            install(pools,village);
            install(pools,village+"zombie/");
        }
    }

    private static void install(Registry<StructureTemplatePool> pools,String village) {
        var houses=pools.getValue(Identifier.withDefaultNamespace(village+"houses"));
        var extension=pools.getValue(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,village+"prospector"));
        if(houses!=null&&extension!=null&&houses!=extension&&houses.size()>0&&extension.size()>0)
            append(houses,extension,(ProspectorPoolAccessor)houses);
    }

    static void append(StructureTemplatePool houses,StructureTemplatePool extension,ProspectorPoolAccessor access) {
        var entries=new ArrayList<>(houses.getTemplates());
        int before=entries.size();
        for(var entry:extension.getTemplates()) {
            if(entries.contains(entry)) continue;
            if(entry.getFirst() instanceof SinglePoolElement addition&&addition.getTemplateLocation()!=null
                    &&entries.stream().anyMatch(e->e.getFirst() instanceof SinglePoolElement existing
                        &&addition.getTemplateLocation().equals(existing.getTemplateLocation()))) continue;
            entries.add(entry);
            for(int i=0;i<entry.getSecond();i++) access.realisticWorldgen$weightedEntries().add(entry.getFirst());
        }
        if(before!=entries.size()) {
            access.realisticWorldgen$setProspectorEntries(entries);
            access.realisticWorldgen$resetPoolSize(Integer.MIN_VALUE);
        }
    }
}
