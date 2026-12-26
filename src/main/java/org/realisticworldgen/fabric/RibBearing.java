package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;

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
        if(rock==Blocks.CALCITE&&level.dimension()==Level.OVERWORLD
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen)
            return calcite(origin,eye,look,loaded,p->{
                var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
                return chunk==null||MineralDiscoveries.wasPlaced(chunk,p.asLong());
            },()->gen.model().derived(Deposits.class));
        var seen=new ArrayList<BlockPos>(QuartzRibs.MAX_RUN);
        var run=measure(origin,p->visible(eye,look,p,rock,loaded),seen);
        if(run==null) return Component.translatable(KEY+"unclear",rock.getName());
        var key=rock==Blocks.CALCITE?"calcite":rock==GreisenContent.GREISEN?"greisen":"quartzite";
        if(rock==TepuiContent.QUARTZITE&&level.dimension()==Level.OVERWORLD
                &&origin.getY()>=level.getSeaLevel()
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen) {
            // The player must see the contact itself, not just the crest above it.
            var foot=origin.below();
            boolean calcite=visible(eye,look,foot,Blocks.CALCITE,loaded);
            if(calcite||visible(eye,look,foot,GreisenContent.GREISEN,loaded)) {
                int x=origin.getX(),z=origin.getZ();
                var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
                if(chunk==null||!chunk.getBlockState(origin).is(rock)) return run.line(key);
                // A replaced shoulder can complete a line even with the original contact intact.
                for(var p:seen) {
                    if((p.getX()>>4)!=(x>>4)||(p.getZ()>>4)!=(z>>4)) return run.line(key);
                    if(MineralDiscoveries.wasPlaced(chunk,p.asLong())) return run.line("built");
                }
                var model=gen.model();
                var deposits=model.derived(Deposits.class);
                if(deposits!=null&&nearby(deposits,x,z,body->fits(body,foot,!calcite,seen)
                        &&(body.promoted||body.type.hosts.contains(model.geology.at(x+.5,z+.5)))))
                    return run.line(calcite?"lime_contact":"tin_contact");
            }
        }
        return run.line(key);
    }

    // A visible ore on the end of a straight calcite run can distinguish fluorspar
    // from the usual precious-metal lead. Reuse the existing sight rays. The
    // bearing describes what is in view, never an extension behind the wall.
    static Component calcite(BlockPos origin,Vec3 eye,Vec3 look,Function<BlockPos,BlockState> loaded,
                             Predicate<BlockPos> placed,Supplier<Deposits> geology) {
        var row=new ArrayList<BlockPos>(QuartzRibs.MAX_RUN);
        var ends=new ArrayList<BlockPos>(2);
        var run=measure(origin,p->visible(eye,look,p,s->{
            if(HostOreContent.oreOf(s.getBlock())==Deposits.Ore.FLUORITE) ends.add(p);
            return s.is(Blocks.CALCITE);
        },loaded),row);
        if(run==null) return Component.translatable(KEY+"unclear",Blocks.CALCITE.getName());
        return run.calciteLine(origin,ends,placed,tip->{
            var deposits=geology.get();
            int x=tip.getX(),z=tip.getZ();
            return deposits!=null&&nearby(deposits,x,z,body->fluorite(body,tip,row)
                    &&body.type.hosts.contains(deposits.model().geology.at(x+.5,z+.5)));
        });
    }

    // Of the neighbours already visited by measure, only a straight extension
    // of the line can be an end. Side contacts and bent rows keep the old reading.
    Component calciteLine(BlockPos origin,List<BlockPos> visibleOre,Predicate<BlockPos> placed,Predicate<BlockPos> verified) {
        for(var tip:visibleOre) {
            int x=tip.getX()-origin.getX(),z=tip.getZ()-origin.getZ();
            if(!(dx==0&&x==0&&z!=0||dz==0&&z==0&&x!=0)) continue;
            if(!placed.test(tip)&&verified.test(tip))
                return Component.translatable(KEY+"fluorite",count,
                        Component.translatable(SalmonReading.KEY+PlanetCommands.direction(x,z)),
                        Component.translatable(SalmonReading.KEY+PlanetCommands.direction(-x,-z)));
        }
        return line("calcite");
    }

    static boolean fluorite(Deposit body,BlockPos tip,List<BlockPos> row) {
        if(row.size()<2||body.type!=Deposits.Type.FLUORITE_VEIN
                ||body.part(tip.getX(),tip.getY(),tip.getZ())!=Deposits.Part.ORE) return false;
        for(var p:row) if(body.part(p.getX(),p.getY(),p.getZ())!=Deposits.Part.GANGUE) return false;
        return true;
    }

    // Each of these four lodes reaches at most 160 blocks (Deposit bounds).
    // On the bounded preset only the home tile and its three nearest neighbours can contribute.
    // Check home first. Unlike a general ore survey this never needs a 3x3 tile search.
    static boolean nearby(Deposits deposits,int x,int z,Predicate<Deposit> fits) {
        for(var d:deposits.guaranteed()) if(d.touches(x,z,x,z)&&fits.test(d)) return true;
        int size=Deposits.TILE,tx=Math.floorDiv(x,size),tz=Math.floorDiv(z,size);
        int dx=Math.floorMod(x,size)<size/2?-1:1,dz=Math.floorMod(z,size)<size/2?-1:1;
        for(int i=0;i<4;i++)
            for(var d:deposits.tile(tx+(i&1)*dx,tz+(i>>1)*dz))
                if(d.touches(x,z,x,z)&&fits.test(d)) return true;
        return false;
    }

    // Compare the measured line with the same short, stepped profile as the generator.
    // Do not test the grade, remaining ore or any buried block.
    static boolean fits(Deposit body,BlockPos foot,boolean greisen,List<BlockPos> row) {
        if(!CliffLodes.lode(body.type)||row.size()<2||!row.contains(foot.above())) return false;
        if(greisen!=(body.type==Deposits.Type.GREISEN_TIN)) return false;
        int rise=foot.getY()-((int)Math.floor(body.y)+2);
        if(rise<1||rise>VeinTraces.RISE) return false;
        int root=(foot.getX()&15)+16*(foot.getZ()&15);
        for(var p:row) {
            int x=p.getX()-foot.getX(),z=p.getZ()-foot.getZ();
            int n=Math.abs(x)+Math.abs(z);
            if(n>QuartzRibs.ARM||p.getY()!=foot.getY()+1
                    ||(p.getX()>>4)!=(foot.getX()>>4)||(p.getZ()>>4)!=(foot.getZ()>>4)) return false;
            int cell=root+x+16*z;
            if(cell!=QuartzRibs.step(body,root,n)&&cell!=QuartzRibs.step(body,root,-n)) return false;
        }
        return true;
    }

    // The original click passed the server pick. Check every additional specimen separately.
    // A gap, including an unloaded cell between the player and the rock, never reveals what lies behind it.
    static boolean visible(Vec3 eye,Vec3 look,BlockPos target,Block rock,Function<BlockPos,BlockState> loaded) {
        return visible(eye,look,target,state->state.is(rock),loaded);
    }

    private static boolean visible(Vec3 eye,Vec3 look,BlockPos target,Predicate<BlockState> matches,Function<BlockPos,BlockState> loaded) {
        var centre=Vec3.atCenterOf(target);
        var delta=centre.subtract(eye);
        double along=delta.dot(look);
        if(along<=0||delta.lengthSqr()>36||along*along<.25*delta.lengthSqr()) return false;
        return BlockGetter.traverseBlocks(eye,centre,target,(end,p)->{
            var state=loaded.apply(p);
            if(state==null) return Boolean.FALSE;
            if(end.equals(p)) return matches.test(state);
            return state.isAir()?null:Boolean.FALSE;
        },end->false);
    }

    // Follow face contacts including the stair steps of QuartzRibs.step. Reject forks, loops,
    // broad sheets and paths that double back. Look no farther than one generated rib.
    static RibBearing measure(BlockPos origin,Predicate<BlockPos> seen) {
        return measure(origin,seen,new ArrayList<>(QuartzRibs.MAX_RUN));
    }

    private static RibBearing measure(BlockPos origin,Predicate<BlockPos> seen,ArrayList<BlockPos> row) {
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
