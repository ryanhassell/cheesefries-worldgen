package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Observe the actual travel / inside-block tick order, including gravity and stuck movement. */
public final class QuicksandGameTests {
    @GameTest(maxTicks=150)
    public void standingStillSinksToChestWithoutBouncing(GameTestHelper h) {
        var top=new BlockPos(3,3,3);
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            var column=top.offset(dx,0,dz);
            h.setBlock(column.below(3),Blocks.STONE);
            for(int d=0;d<3;d++) h.setBlock(column.below(d),WorldgenContent.QUICKSAND);
            h.setBlock(column.above(3),Blocks.STONE); // keep weather off the surface
        }
        // Start just inside, below the old 0.15 float line. No velocity writes or manual ticks.
        var sheep=h.spawn(EntityTypes.SHEEP,Vec3.atBottomCenterOf(top.above()).add(0,-.20,0));
        sheep.removeAllGoals(g->g.getFlags().contains(Goal.Flag.MOVE));
        var start=sheep.position();
        double surface=h.absolutePos(top).getY()+1;
        double chest=sheep.getEyeHeight()-.35;
        h.assertTrue(!sheep.isBaby()&&chest>.65&&Math.abs(surface-start.y-.20)<.001,"expected a shallow adult entry");
        h.onEachTick(new Runnable() {
            int last;
            double previous=surface-start.y;

            @Override public void run() {
                int age=sheep.tickCount;
                if(age==0) return;
                h.assertTrue(age==last+1&&sheep.isAlive()&&sheep.isEffectiveAi()&&!sheep.isNoGravity(),
                        "expected successive living travel ticks, saw "+last+" then "+age);
                h.assertTrue(sheep.position().subtract(start).horizontalDistance()<.02,"idle sheep left its column");
                h.assertTrue(h.getBlockState(top).is(WorldgenContent.QUICKSAND)&&h.getBlockState(top.above()).isAir(),
                        "quicksand surface changed during test");
                double depth=surface-sheep.getY();
                String failure=problem(age,previous,depth,chest);
                if(failure!=null) h.fail(failure+" at tick "+age+" depth "+previous+" -> "+depth+" cap "+chest);
                last=age;
                previous=depth;
                if(age==128) h.succeed();
            }
        });
    }

    static String problem(int age,double previous,double depth,double chest) {
        if(!Double.isFinite(depth)||depth>chest+.02) return "passed the chest limit";
        if(depth<previous-.002) return "pushed upward";
        if(age>3&&depth-previous>.05) return "fell instead of sinking";
        if(age==25&&(depth<.325||depth>.60)) return "expected gradual idle sinking";
        if(age>=110&&depth<chest-.02) return "did not settle at chest depth";
        return null;
    }
}
