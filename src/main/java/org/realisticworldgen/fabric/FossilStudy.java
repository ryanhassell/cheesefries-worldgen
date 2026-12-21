package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Locale;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.FossilAnatomy;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Lithology;

/** Read one exposed cell. The journal stores categories, never locations or unseen anatomy. */
final class FossilStudy {
    private FossilStudy() {}
    static final String KEY="message."+RealisticWorldgen.ID+".fossil.";
    static final Identifier PAGE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/fossil_study");
    enum Group {
        HEAD,SPINE,FRAME,SHELL;
        String id() {return name().toLowerCase(Locale.ROOT);}
    }
    static final List<Group> GROUPS=List.of(Group.values());
    record Find(Group group,String animal,String part) {
        Component label() {return text("label",text("animal."+animal),text("part."+part));}
    }

    static Component text(String key,Object... values) {return Component.translatable(KEY+key,values);}

    static boolean equipped(ItemStack off,BlockState state) {
        return off.is(Items.BRUSH)&&(state.is(Blocks.BONE_BLOCK)||state.is(Blocks.CALCITE));
    }

    static Find read(Deposit d,Geology.Province province,Lithology.Unit unit,BlockPos pos,BlockState rock) {
        if(!d.type.fossil()||!d.type.units.contains(unit)||!d.promoted&&!d.type.hosts.contains(province)) return null;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        var part=d.part(x,y,z);
        if(part!=Part.GANGUE&&part!=Part.CAP) return null;
        // Match the exposed block, including the axis. Do not infer former burial depth from a mined surface.
        if(rock!=DepositBlocks.fossilBlock(d,part,rock,x,y,z)) return null;
        var bed=d.bed();
        if(bed.isPavement()) return new Find(Group.SHELL,"pavement",part==Part.CAP?"ring":"fragment");
        // Same cell transform as Deposit.bedCell, including negative origins and wrapped copies.
        var bone=bed.body.part(x-(int)Math.floor(d.x)+bed.nx/2,y-(int)Math.floor(d.y)+bed.ny/2,
                z-(int)Math.floor(d.z)+bed.nz/2);
        if(bone==FossilAnatomy.Part.NONE) return null;
        var group=switch(bone) {
            case SKULL,JAW,ORBIT -> Group.HEAD;
            case VERTEBRA,PROCESS -> Group.SPINE;
            case RIB,LIMB,GIRDLE,FLUKE -> Group.FRAME;
            case NONE -> throw new IllegalStateException();
        };
        return new Find(group,bed.body.creature.name().toLowerCase(Locale.ROOT),bone.name().toLowerCase(Locale.ROOT));
    }

    static Component report(Find find,AdvancementProgress progress) {
        int count=0;
        Group next=null;
        for(var group:GROUPS) {
            var seen=progress.getCriterion(group.id());
            if(seen!=null&&seen.isDone()) count++;
            else if(next==null) next=group;
        }
        return text("report",find.label(),count,next==null?text("complete"):text("seek."+next.id()));
    }

    static Component record(ServerPlayer player,Find find) {
        var entry=player.level().getServer().getAdvancements().get(PAGE);
        if(entry==null) return find.label();
        for(var group:GROUPS) {
            var criterion=entry.value().criteria().get(group.id());
            if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return find.label();
        }
        var book=player.getAdvancements();
        var progress=book.getOrStartProgress(entry);
        var seen=progress.getCriterion(find.group.id());
        if(seen!=null&&!seen.isDone()) book.award(entry,find.group.id());
        return report(find,progress);
    }

    // HandLensItem checked the server's first visible hit and cooldown. Never initialize a missing cache.
    static Component inspect(ServerPlayer player,BlockPos pos,BlockState state,Component ordinary) {
        var level=player.level();
        if(player.isSpectator()||level.dimension()!=Level.OVERWORLD
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen)) return ordinary;
        var model=gen.model();
        var deposits=model.derived(Deposits.class);
        if(deposits==null) return text("unready");
        int x=pos.getX(),z=pos.getZ();
        for(var d:deposits.near(x,z,x,z)) {
            if(!d.type.fossil()||pos.getY()<d.minY||pos.getY()>d.maxY) continue;
            var find=read(d,model.geology.at(x+.5,z+.5),model.lithology.unit(x,z,pos.getY()),pos,state);
            if(find!=null) return record(player,find);
        }
        return state.is(Blocks.BONE_BLOCK)?text("unmatched"):ordinary;
    }
}
