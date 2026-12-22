package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** A compass measures the ends of a visible horizontal run, never the axis of a hidden deposit. */
record RibBearing(int count,int dx,int dz) {
    static final String KEY="message."+RealisticWorldgen.ID+".rib.";

    static boolean rock(Block b) {
        return b==Blocks.CALCITE||b==GreisenContent.GREISEN||b==TepuiContent.QUARTZITE;
    }

    static Component inspect(ServerPlayer player,BlockPos origin,Block rock) {
        var level=player.level();
        var eye=player.getEyePosition();
        var look=player.getLookAngle();
        Function<BlockPos,BlockState> loaded=p->{
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            return chunk==null?null:chunk.getBlockState(p);
        };
        var run=measure(origin,p->visible(eye,look,p,rock,loaded));
        if(run==null) return Component.translatable(KEY+"unclear",rock.getName());
        var key=rock==Blocks.CALCITE?"calcite":rock==GreisenContent.GREISEN?"greisen":"quartzite";
        return run.line(key);
    }

    // The original click passed the server pick. Check every additional specimen separately.
    // A gap, including an unloaded cell between the player and the rock, never reveals what lies behind it.
    static boolean visible(Vec3 eye,Vec3 look,BlockPos target,Block rock,Function<BlockPos,BlockState> loaded) {
        var centre=Vec3.atCenterOf(target);
        var delta=centre.subtract(eye);
        double along=delta.dot(look);
        if(along<=0||delta.lengthSqr()>36||along*along<.25*delta.lengthSqr()) return false;
        return BlockGetter.traverseBlocks(eye,centre,target,(end,p)->{
            var state=loaded.apply(p);
            if(state==null) return Boolean.FALSE;
            if(end.equals(p)) return state.is(rock);
            return state.isAir()?null:Boolean.FALSE;
        },end->false);
    }

    // Follow face contacts including the stair steps of QuartzRibs.step. Reject forks, loops,
    // broad sheets and paths that double back. Look no farther than one generated rib.
    static RibBearing measure(BlockPos origin,Predicate<BlockPos> seen) {
        var row=new ArrayList<BlockPos>(QuartzRibs.MAX_RUN);
        row.add(origin);
        BlockPos a=null,b=null;
        for(int i=0;i<row.size();i++) {
            var at=row.get(i);
            int contacts=0;
            for(var dir:Direction.Plane.HORIZONTAL) {
                var next=at.relative(dir);
                if(!row.contains(next)) {
                    if(!seen.test(next)) continue;
                    if(row.size()==QuartzRibs.MAX_RUN) return null;
                    row.add(next);
                }
                if(++contacts>2) return null;
            }
            if(contacts==1) {
                if(a==null) a=at;
                else b=at;
            }
        }
        if(b==null) return null;
        int dx=b.getX()-a.getX(),dz=b.getZ()-a.getZ();
        if(Math.abs(dx)+Math.abs(dz)!=row.size()-1) return null;
        if(dz>0||dz==0&&dx<0) {dx=-dx;dz=-dz;}
        return new RibBearing(row.size(),dx,dz);
    }

    Component line(String key) {
        return Component.translatable(KEY+key,count,
                Component.translatable(SalmonReading.KEY+PlanetCommands.direction(dx,dz)),
                Component.translatable(SalmonReading.KEY+PlanetCommands.direction(-dx,-dz)));
    }
}
