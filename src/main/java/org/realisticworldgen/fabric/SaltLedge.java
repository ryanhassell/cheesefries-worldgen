package org.realisticworldgen.fabric;

import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Check the clicked halite shelf against the exposed-rock rule in Mobs' MineralLicks.
 *  Placed halite counts there too. A lick says nothing about buried salt or nearby animals. */
final class SaltLedge {
    private SaltLedge() {}
    static final int RADIUS=6, FACES=6;
    static final int INCOMPLETE=-1, COVERED=0;
    static final String KEY="message."+RealisticWorldgen.ID+".salt_ledge.";

    static boolean eligible(Player player,InteractionHand hand,BlockState state) {
        return hand==InteractionHand.MAIN_HAND&&state.is(WorldgenContent.HALITE)
                &&player.level().dimension()==Level.OVERWORLD&&!player.isSpectator()&&player.mayBuild()
                &&!player.isShiftKeyDown()&&player.getOffhandItem().isEmpty();
    }

    static Component inspect(ServerLevel level,BlockPos pos) {
        var cursor=new BlockPos.MutableBlockPos();
        int count=faces(pos,(cx,cz)->{
            var chunk=level.getChunkSource().getChunkNow(cx,cz);
            if(chunk==null) return null;
            return (x,z)->{
                int y=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);
                if(y<pos.getY()-1||y>pos.getY()+1
                        ||!chunk.getBlockState(cursor.set(x,y,z)).is(WorldgenContent.HALITE)
                        ||!chunk.getBlockState(cursor.set(x,y+1,z)).isAir()) return Integer.MIN_VALUE;
                return y;
            };
        });
        return switch(count) {
            case INCOMPLETE -> Component.translatable(KEY+"partial");
            case COVERED -> Component.translatable(KEY+"covered");
            case FACES -> Component.translatable(KEY+"ready");
            default -> Component.translatable(KEY+"count",count,FACES);
        };
    }

    /** Return the height of exposed halite or MIN_VALUE. A missing chunk supplies no reader. */
    interface Surface { IntBinaryOperator loaded(int cx,int cz); }

    // One possible centre, four loaded chunks at most. Stop as soon as six faces are witnessed.
    static int faces(BlockPos pos,Surface surface) {
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        var center=surface.loaded(x>>4,z>>4);
        if(center==null) return INCOMPLETE;
        if(center.applyAsInt(x,z)!=y) return COVERED;
        int count=1;
        boolean partial=false;
        for(int cx=(x-RADIUS)>>4;cx<=(x+RADIUS)>>4;cx++)
            for(int cz=(z-RADIUS)>>4;cz<=(z+RADIUS)>>4;cz++) {
                var top=cx==(x>>4)&&cz==(z>>4)?center:surface.loaded(cx,cz);
                for(int a=Math.max(x-RADIUS,cx*16);a<=Math.min(x+RADIUS,cx*16+15);a++)
                    for(int b=Math.max(z-RADIUS,cz*16);b<=Math.min(z+RADIUS,cz*16+15);b++) {
                        int d=(a-x)*(a-x)+(b-z)*(b-z);
                        if(d==0||d>RADIUS*RADIUS) continue;
                        if(top==null) {partial=true;continue;}
                        int h=top.applyAsInt(a,b);
                        if(h<y-1||h>y+1||d+(h-y)*(h-y)>RADIUS*RADIUS) continue;
                        if(++count==FACES) return count;
                    }
            }
        return partial?INCOMPLETE:count;
    }
}
