package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SubBiomeDecoration.VillageMargin;
import org.realisticworldgen.fabric.SubBiomeDecoration.VillageMargin.CrackWall;

import static org.junit.jupiter.api.Assertions.*;

class SabkhaWallTests {
    private static final BoundingBox HALO=new BoundingBox(17222,52,10397,17302,98,10506);
    private static final BlockPos BASE=new BlockPos(17302,64,10487);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Vanilla stand-ins for the two registered materials. No model, registry mutation or world.
    private final BlockState crust=Blocks.PACKED_MUD.defaultBlockState();
    private final Map<BlockPos,BlockState> blocks=new HashMap<>();
    private final List<BlockPos> writes=new ArrayList<>();
    private final WorldGenLevel level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
            new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                var pos=(BlockPos)args[0];
                if(method.getName().equals("getBlockState")) {
                    assertTrue(blocks.containsKey(pos),pos::toString);
                    return blocks.get(pos);
                }
                assertEquals("setBlock",method.getName());
                assertSame(crust,args[1]);
                assertEquals(2,args[2]);
                writes.add(pos);
                blocks.put(pos,crust);
                return true;
            });

    @Test void sevenExposedShaleFacesAtTheSavedEastBoundaryOnly() {
        var walls=new ArrayList<CrackWall>();
        var expected=new ArrayList<BlockPos>();
        for(int z:new int[]{10432,10433,10443,10444,10485,10486,10487,10488,10489,10490,10491,10492,10493,10494,10495}) {
            var p=new BlockPos(17302,z<10444?63:64,z);
            VillageMargin.collect(walls,p,HALO,List.of());
            blocks.put(p,crust);
            blocks.put(p.below(),(z<10443?Blocks.DIRT:Blocks.STONE).defaultBlockState());
            boolean exposed=z==10443||z>=10486&&z<=10488||z>=10492&&z<=10494;
            if(exposed) expected.add(p.below());
            blocks.put(p.east().below(),exposed?Blocks.AIR.defaultBlockState():z==10444?Blocks.MUD.defaultBlockState():crust);
            blocks.put(p.east().below(2),Blocks.MUD.defaultBlockState());
        }
        assertEquals(15,walls.size());
        for(int pass=0;pass<2;pass++)
            for(var wall:walls) wall.line(level,crust,Blocks.STONE,p->fail("local wall must use actual cut"));
        assertEquals(7,expected.size());
        assertEquals(expected,writes);
    }

    @Test void protectPiecesInteriorsFluidsAndChangedCells() {
        var walls=new ArrayList<CrackWall>();
        var piece=new PoolElementStructurePiece(null,StructurePoolElement.empty().apply(
                net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool.Projection.RIGID),
                BASE,0,Rotation.NONE,BoundingBox.fromCorners(BASE.west(2),BASE.west(2).above()),LiquidSettings.IGNORE_WATERLOGGING);
        VillageMargin.collect(walls,BASE,HALO,List.of(piece));
        VillageMargin.collect(walls,BASE.west(),HALO,List.of());
        VillageMargin.collect(walls,BASE.east(),HALO,List.of());
        assertTrue(walls.isEmpty());
        var edge=new CrackWall(BASE,BASE.east());
        blocks.put(BASE,crust);
        blocks.put(BASE.east().below(),Blocks.AIR.defaultBlockState());
        blocks.put(BASE.east().below(2),Blocks.MUD.defaultBlockState());
        for(var protectedBlock:List.of(Blocks.DIAMOND_ORE,Blocks.CHEST,Blocks.SMOOTH_SANDSTONE,Blocks.WATER,Blocks.AIR)) {
            blocks.put(BASE.below(),protectedBlock.defaultBlockState());
            edge.line(level,crust,Blocks.STONE,p->true);
        }
        blocks.put(BASE.below(),Blocks.STONE.defaultBlockState());
        blocks.put(BASE.east().below(),Blocks.WATER.defaultBlockState());
        edge.line(level,crust,Blocks.STONE,p->true);
        blocks.put(BASE.east().below(),Blocks.AIR.defaultBlockState());
        blocks.put(BASE.east().below(2),Blocks.AIR.defaultBlockState());
        edge.line(level,crust,Blocks.STONE,p->true);
        blocks.put(BASE.east().below(2),Blocks.MUD.defaultBlockState());
        blocks.put(BASE,Blocks.GRASS_BLOCK.defaultBlockState());
        edge.line(level,crust,Blocks.STONE,p->true);
        assertTrue(writes.isEmpty());
    }

    @Test void neverReadOrWriteANeighbourChunk() {
        for(var d:Direction.Plane.HORIZONTAL) {
            var p=new BlockPos(d==Direction.EAST?15:0,64,d==Direction.SOUTH?15:0);
            var wall=new CrackWall(p,p.relative(d));
            blocks.clear();
            writes.clear();
            blocks.put(p,crust);
            blocks.put(p.below(),Blocks.STONE.defaultBlockState());
            wall.line(level,crust,Blocks.STONE,q->false);
            assertTrue(writes.isEmpty());
            wall.line(level,crust,Blocks.STONE,q->q.equals(p.relative(d)));
            assertEquals(List.of(p.below()),writes);
        }
    }
}
