package org.realisticworldgen.fabric;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;

/** The rubbing carries the last exposed granite a player matched. A study needs both specimens
 *  in the same modeled sheet, even if a second outcrop is only a block away. */
final class PegmatiteStudy {
    private PegmatiteStudy() {}
    static final String TAG=RealisticWorldgen.ID+":pegmatite";
    static final String KEY="message."+RealisticWorldgen.ID+".pegmatite.";
    static Component line(String key) {return Component.translatable(KEY+key);}

    static boolean eligible(ItemStack other,BlockState state) {
        return (state.is(Blocks.GRANITE)||HostOreContent.oreOf(state.getBlock())==Ore.EMERALD)
                &&StreakTesting.sample(other)==ProspectorGuide.Entry.EMERALD;
    }

    static BlockPos mark(ItemStack sample) {
        var data=sample.get(DataComponents.CUSTOM_DATA);
        if(data==null) return null;
        var t=data.copyTag().getCompoundOrEmpty(TAG);
        var x=t.getInt("x");var y=t.getInt("y");var z=t.getInt("z");
        return x.isPresent()&&y.isPresent()&&z.isPresent()?new BlockPos(x.get(),y.get(),z.get()):null;
    }

    private static void remember(ItemStack sample,BlockPos p) {
        var t=new net.minecraft.nbt.CompoundTag();
        t.putInt("x",p.getX());t.putInt("y",p.getY());t.putInt("z",p.getZ());
        CustomData.update(DataComponents.CUSTOM_DATA,sample,tag->tag.put(TAG,t));
    }

    static boolean local(BlockPos a,BlockPos b) {
        if(a==null) return false;
        double dx=(double)a.getX()-b.getX(),dy=(double)a.getY()-b.getY(),dz=(double)a.getZ()-b.getZ();
        return dx*dx+dy*dy+dz*dz<=32*32;
    }

    record Site(BlockState rock,Province province) {}
    static boolean granite(Deposit body,BlockPos p,Site site) {
        return body.type==Type.PEGMATITE_EMERALD&&site!=null&&site.rock.is(Blocks.GRANITE)
                &&(body.promoted||body.type.hosts.contains(site.province))
                &&body.part(p.getX(),p.getY(),p.getZ())==Part.GANGUE;
    }

    static Component compare(ItemStack sample,BlockPos pos,Site hit,Iterable<Deposit> bodies,
                             Function<BlockPos,Site> loaded,Runnable record) {
        if(sample.getCount()!=1) return line("split");
        boolean sheet=hit.rock.is(Blocks.GRANITE);
        var prior=mark(sample);
        boolean nearby=local(prior,pos);
        if(!sheet&&!nearby) return line("start");
        Site previous=null;
        boolean matched=false;
        for(var body:bodies) {
            if(body.type!=Type.PEGMATITE_EMERALD) continue;
            boolean fits=sheet?granite(body,pos,hit):FieldSurvey.matches(body,hit.province,pos,hit.rock,Ore.EMERALD);
            if(!fits) continue;
            matched=true;
            if(!nearby||pos.equals(prior)) break;
            if(previous==null) previous=loaded.apply(prior);
            if(previous==null) break;
            if(!granite(body,prior,previous)) continue;
            if(sheet) {
                remember(sample,pos);
                return line("continues");
            }
            record.run();
            return line("verified");
        }
        if(!matched) return line(sheet?"ordinary":"unconfirmed");
        if(!sheet) return line("start");
        if(!pos.equals(prior)) remember(sample,pos);
        return line("sheet");
    }

    // The lens has already checked the first ray hit and cooldown. Only the clicked column supplies
    // candidates. Recheck at most one previously sampled block and never request a chunk load.
    static Component inspect(ServerPlayer player,ItemStack sample,BlockPos pos,BlockState state,Runnable record) {
        if(player.isSpectator()) return line("unready");
        var level=player.level();
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen))
            return FieldSurvey.text("unsupported");
        var model=gen.model();
        var deposits=model.derived(Deposits.class);
        if(deposits==null) return line("unready");
        int x=pos.getX(),z=pos.getZ();
        return compare(sample,pos,new Site(state,model.geology.at(x+.5,z+.5)),deposits.near(x,z,x,z),p->{
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            if(chunk==null||!chunk.isInsideBuildHeight(p.getY())) return null;
            return new Site(chunk.getBlockState(p),model.geology.at(p.getX()+.5,p.getZ()+.5));
        },record);
    }
}
