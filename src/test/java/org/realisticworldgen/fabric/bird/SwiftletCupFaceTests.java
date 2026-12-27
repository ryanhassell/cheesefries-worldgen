package org.realisticworldgen.fabric.bird;

import java.lang.reflect.Proxy;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static net.minecraft.core.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class SwiftletCupFaceTests {
    // Medium 847, shale on three sides. The cup faces its support, the opening faces west.
    private static final BlockPos CUP=new BlockPos(7237,80,2471);

    private static Direction face(BlockPos at,Set<Direction> rock,Direction flooded,Direction missing,boolean dark) {
        var t=(NestSites.Terrain)Proxy.newProxyInstance(NestSites.class.getClassLoader(),
                new Class<?>[]{NestSites.Terrain.class},(o,method,args)->{
                    var p=(BlockPos)args[0];
                    assertTrue(at.distManhattan(p)<=1);
                    boolean loaded=missing==null||!p.equals(at.relative(missing));
                    if(method.getName().equals("loaded")) return loaded;
                    assertTrue(loaded,"unavailable neighbour "+p);
                    boolean stone=rock.stream().anyMatch(d->p.equals(at.relative(d)));
                    return switch(method.getName()) {
                        case "air" -> !stone&&(flooded==null||!p.equals(at.relative(flooded)));
                        case "stone","solid" -> stone;
                        case "dark" -> dark;
                        case "sky" -> false;
                        default -> throw new AssertionError(method);
                    };
                });
        return NestSites.wallFace(t,at);
    }

    @Test void turnTheOpenSideTowardsTheOnlyPassage() {
        assertEquals(EAST,face(CUP,Set.of(NORTH,EAST,SOUTH),null,null,true));
        assertEquals(WEST,face(CUP,Set.of(NORTH,SOUTH,WEST),null,null,true));
        assertEquals(SOUTH,face(CUP,Set.of(EAST,SOUTH,WEST),null,null,true));
        assertEquals(NORTH,face(CUP,Set.of(NORTH,EAST,WEST),null,null,true));
    }

    @Test void retainOriginalSupportAtOpenCornersBlindRecessesAndFloodedFaces() {
        assertEquals(NORTH,face(CUP,Set.of(NORTH,EAST),null,null,true));
        assertEquals(NORTH,face(CUP,Set.of(NORTH,SOUTH),null,null,true));
        assertEquals(NORTH,face(CUP,Set.of(NORTH,EAST,SOUTH,WEST),null,null,true));
        assertEquals(NORTH,face(CUP,Set.of(NORTH,EAST,SOUTH),WEST,null,true));
        assertNull(face(CUP,Set.of(NORTH,EAST,SOUTH),null,null,false));
        assertNull(face(CUP,Set.of(),null,null,true));
    }

    @Test void missingNeighboursAreNeitherAnOpenPassageNorAUsableSupport() {
        var edge=new BlockPos(-16,80,-1);
        assertEquals(NORTH,face(edge,Set.of(NORTH,EAST,SOUTH),null,WEST,true));
        assertEquals(NORTH,face(edge,Set.of(NORTH,EAST,SOUTH),null,SOUTH,true));
        assertNull(face(edge,Set.of(WEST),null,WEST,true));
    }
}
