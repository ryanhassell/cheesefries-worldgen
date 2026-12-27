package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Same suspended body, first idle, then pushing against a roofed bank, then free to climb. */
public final class QuicksandExitGameTests {
    @GameTest(maxTicks=100)
    public void climbWest(GameTestHelper h) { climb(h,Direction.WEST); }

    @GameTest(maxTicks=100)
    public void climbNorth(GameTestHelper h) { climb(h,Direction.NORTH); }

    @GameTest(maxTicks=100)
    public void climbEast(GameTestHelper h) { climb(h,Direction.EAST); }

    @GameTest(maxTicks=100)
    public void climbSouth(GameTestHelper h) { climb(h,Direction.SOUTH); }

    // Replace only steering. Vanilla AI still runs travel, gravity, collisions and inside-block effects.
    private static final class Walker extends Sheep {
        boolean press;

        Walker(Level level,Direction toward) {
            super(EntityTypes.SHEEP,level);
            removeAllGoals(g->true);
            moveControl=new MoveControl<Walker>(this) {
                @Override public void tick() {
                    mob.setShiftKeyDown(true);
                    mob.setYRot(0);
                    mob.setSpeed(.075f);
                    mob.setXxa(mob.press?toward.getStepX():0);
                    mob.setZza(mob.press?toward.getStepZ():0);
                }
            };
        }
    }

    private static void climb(GameTestHelper h,Direction side) {
        var top=new BlockPos(3,3,3);
        var bank=top.relative(side);
        var beam=bank.above(2);
        for(int i=-1;i<=2;i++) {
            var p=top.relative(side,i);
            h.setBlock(p.below(3),Blocks.STONE);
            for(int d=0;d<3;d++) h.setBlock(p.below(d),i<=0?WorldgenContent.QUICKSAND:Blocks.STONE);
            h.setBlock(p.above(3),Blocks.STONE);
        }
        var lip=h.absolutePos(bank);
        var toward=h.getAbsoluteDirection(side);
        int dx=toward.getStepX(),dz=toward.getStepZ();
        var sheep=new Walker(h.getLevel(),toward);
        double surface=lip.getY()+1;
        double offset=.5+sheep.getBbWidth()*.5;
        // Leading face flush against the bank. No part of the footprint rests on stone.
        var start=Vec3.atBottomCenterOf(lip.above()).add(-dx*offset,-.40,-dz*offset);
        sheep.snapTo(start);
        h.assertTrue(h.getLevel().addFreshEntity(sheep)&&!sheep.isBaby()&&sheep.getBbHeight()>1,
                "expected an adult at "+lip);
        h.onEachTick(new Runnable() {
            int last,stopped;
            boolean pushed,rose;

            @Override public void run() {
                int age=sheep.tickCount;
                if(age==0) return;
                double depth=surface-sheep.getY();
                double x=sheep.getX()-start.x,z=sheep.getZ()-start.z;
                double forward=dx*x+dz*z;
                String at=" "+toward+" bank "+lip+" tick "+age+" depth "+depth+" travel "+forward;
                h.assertTrue(age==last+1&&sheep.isAlive()&&sheep.isEffectiveAi()&&sheep.isShiftKeyDown()
                        &&!sheep.isNoGravity()&&!sheep.noPhysics&&!sheep.isJumping(),"invalid movement"+at);
                last=age;
                h.assertTrue(Math.abs(dx*z-dz*x)<.001&&h.getBlockState(top).is(WorldgenContent.QUICKSAND)
                        &&h.getBlockState(bank).is(Blocks.STONE),"left lane or changed substrate"+at);
                if(age<=48) {
                    h.assertTrue(!sheep.onGround()&&Math.abs(forward)<.001&&depth>=.145,
                            "escaped without intent or under obstruction"+at);
                    if(age>=30) h.assertTrue(Math.abs(depth-.15)<.005,"failed to float at lip"+at);
                    if(age==32) {
                        h.setBlock(beam,Blocks.STONE);
                        var raised=sheep.getBoundingBox().move(0,depth,0);
                        h.assertTrue(h.getLevel().noCollision(sheep,raised)
                                &&!h.getLevel().noCollision(sheep,raised.move(.1*dx,0,.1*dz)),
                                "beam must block only the step forward"+at);
                        sheep.press=true;
                    }
                    if(age>32) pushed|=sheep.horizontalCollision;
                    if(age==48) {
                        h.assertTrue(pushed,"no actual contact against bank"+at);
                        h.setBlock(beam,Blocks.AIR); // maintain the very same input
                    }
                    return;
                }
                rose|=depth>.02&&depth<.13&&!sheep.onGround();
                h.assertTrue(depth>=-.006&&depth<.16,"launched or sank back"+at);
                if(stopped==0&&forward>sheep.getBbWidth()+.01) {
                    sheep.press=false;
                    stopped=age;
                }
                if(stopped!=0) {
                    h.assertTrue(rose&&forward>sheep.getBbWidth()&&sheep.onGround()&&Math.abs(depth)<.001
                            &&sheep.mainSupportingBlockPos.filter(lip::equals).isPresent(),"not secure on bank"+at);
                    if(age-stopped==6) h.succeed();
                } else if(age>=90) h.fail("never walked fully out"+at);
            }
        });
    }
}
