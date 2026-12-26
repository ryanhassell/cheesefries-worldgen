package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BurrowEdgeTests {
    // One readable candidate column, a dry shelf or a vertical bank with water three below.
    // Fail on the first block read outside the loaded set, including a missing flank or back.
    private static NestSites.Terrain terrain(BlockPos at, Direction mouth, Direction missing, Direction wet) {
        var absent=missing==null?null:ChunkPos.containing(at.relative(missing));
        return (NestSites.Terrain)Proxy.newProxyInstance(NestSites.class.getClassLoader(),
                new Class<?>[]{NestSites.Terrain.class},(o,method,args)->{
                    var p=(BlockPos)args[0];
                    boolean loaded=!ChunkPos.containing(p).equals(absent);
                    if(method.getName().equals("loaded")) return loaded;
                    assertTrue(loaded,()->"Unloaded "+method.getName()+" at "+p);
                    boolean front=mouth!=null&&at.relative(mouth).atY(p.getY()).equals(p);
                    return switch(method.getName()) {
                        case "earth" -> p.equals(at)?BirdBurrowBlock.Bank.SAND:null;
                        case "solid" -> !front&&(mouth!=null||p.getY()<at.getY());
                        case "air" -> mouth==null?p.getY()>at.getY():front&&p.getY()>at.getY()-3;
                        case "water" -> front&&p.getY()==at.getY()-3||wet!=null&&p.equals(at.relative(wet));
                        case "sky" -> true;
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void anOwlCanReturnToTheSameEdgeWhenTheWaterCheckIsReadable() {
        for(var side:Direction.Plane.HORIZONTAL) {
            var p=new BlockPos(side.getStepX()>0?-1:-16,90,side.getStepZ()>0?15:0);
            var pending=terrain(p,null,side,null);
            assertFalse(NestSites.groundBurrowLegal(pending,p));
            assertNull(NestSites.groundBurrow(pending,p,RandomSource.create(847),List.of(),q->true));
            assertFalse(NestSites.groundBurrowLegal(terrain(p,null,null,side),p));
            var dry=terrain(p,null,null,null);
            assertTrue(NestSites.groundBurrowLegal(dry,p));
            assertNotNull(NestSites.groundBurrow(dry,p,RandomSource.create(847),List.of(),q->true));
        }
    }

    @Test void bankNeedsItsActualFrontBackAndBothFlanksEvenAtNegativeChunkCorners() {
        var p=new BlockPos(-16,95,-1);
        for(var mouth:Direction.Plane.HORIZONTAL) {
            for(var missing:List.of(Direction.WEST,Direction.SOUTH))
                assertNull(NestSites.bankFace(terrain(p,mouth,missing,null),p));
            assertEquals(mouth,NestSites.bankFace(terrain(p,mouth,null,null),p));
        }
    }
}
