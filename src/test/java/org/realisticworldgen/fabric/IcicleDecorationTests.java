package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IcicleDecorationTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Ledge implements DecoGround {
        final Map<BlockPos,BlockState> marks=new HashMap<>();
        final Block roof;
        int depth,reads;
        int obstruction=0,protectedY=-60;
        Ledge(Block roof) {this.roof=roof;}
        public int minY() {return -64;}
        public int maxY() {return 319;}
        public int top(int x,int z) {return 96+depth;}
        public int floor(int x,int z) {return top(x,z);}
        public boolean inside(int x,int z) {return x>=-16&&x<0&&z>=16&&z<32;}
        public boolean canopied(int x,int z) {return false;}
        public boolean boxed(int x,int y,int z) {return y==protectedY;}
        public BlockState get(int x,int y,int z) {
            assertTrue(inside(x,z)&&y>=minY()&&y<=maxY());
            reads++;
            if(y>=96) return roof.defaultBlockState();
            if(y<=obstruction) return Blocks.WATER.defaultBlockState();
            return marks.getOrDefault(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState());
        }
        public void set(int x,int y,int z,BlockState state) {
            assertTrue(get(x,y,z).isAir());
            assertFalse(boxed(x,y,z));
            assertTrue(state.is(Blocks.ICICLE));
            marks.put(new BlockPos(x,y,z),state);
        }
        Ledge run(long seed,double temperature) {
            IcicleDecoration.place(this,seed,-16,16,(x,z)->temperature);
            return this;
        }
    }

    @Test void seededHangingClustersHaveVanillaRootsAndTaperedTips() {
        var lengths=new HashSet<Integer>();
        for(long seed=0;seed<8;seed++) {
            var ledge=new Ledge(Blocks.PACKED_ICE).run(seed,-.85);
            assertEquals(ledge.marks,new Ledge(Blocks.PACKED_ICE).run(seed,-.85).marks);
            int tips=0,roots=0;
            for(var entry:ledge.marks.entrySet()) {
                var pos=entry.getKey();
                var state=entry.getValue();
                assertEquals(Direction.DOWN,state.getValue(SpeleothemBlock.TIP_DIRECTION));
                assertFalse(state.getValue(SpeleothemBlock.WATERLOGGED));
                boolean root=pos.getY()==95;
                assertEquals(root,state.getValue(BlockStateProperties.ATTACHED));
                if(root) roots++;
                else assertTrue(ledge.marks.containsKey(pos.above()));
                var thickness=state.getValue(SpeleothemBlock.THICKNESS);
                if(!ledge.marks.containsKey(pos.below())) {
                    assertEquals(SpeleothemThickness.TIP,thickness);
                    lengths.add(96-pos.getY());
                    tips++;
                } else if(!ledge.marks.containsKey(pos.below(2))) assertEquals(SpeleothemThickness.FRUSTUM,thickness);
                else assertEquals(root?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE,thickness);
            }
            assertEquals(roots,tips);
            assertTrue(roots<128);
        }
        assertTrue(lengths.size()>=3);
        assertTrue(lengths.stream().allMatch(n->n>=1&&n<=4));
    }

    @Test void iceAndSnowRoofsAndOnlyShallowFrozenRockLedges() {
        var warm=new Ledge(Blocks.PACKED_ICE).run(1,.2);
        assertEquals(0,warm.reads);
        for(Block roof:new Block[]{Blocks.SNOW_BLOCK,Blocks.BLUE_ICE,Blocks.CALCITE}) {
            var ledge=new Ledge(roof);
            assertFalse(ledge.run(1,-.8).marks.isEmpty());
        }
        assertTrue(new Ledge(Blocks.CALCITE).run(1,-.35).marks.isEmpty());
        assertTrue(new Ledge(Blocks.OAK_PLANKS).run(1,-1).marks.isEmpty());
        var deep=new Ledge(Blocks.CALCITE);
        deep.depth=35;
        assertTrue(deep.run(1,-.9).marks.isEmpty());
        var ice=new Ledge(Blocks.BLUE_ICE);
        ice.depth=35;
        assertFalse(ice.run(1,-.9).marks.isEmpty());
    }

    @Test void shorteningLeavesTwoAirBlocksAndRespectsStructures() {
        var low=new Ledge(Blocks.PACKED_ICE);
        low.obstruction=92;
        assertFalse(low.run(1,-.9).marks.isEmpty());
        low.marks.forEach((p,s)->{
            assertEquals(95,p.getY());
            assertEquals(SpeleothemThickness.TIP,s.getValue(SpeleothemBlock.THICKNESS));
        });
        var tooLow=new Ledge(Blocks.SNOW_BLOCK);
        tooLow.obstruction=93;
        assertTrue(tooLow.run(1,-.9).marks.isEmpty());
        for(int y=93;y<=96;y++) {
            var boxed=new Ledge(Blocks.PACKED_ICE);
            boxed.protectedY=y;
            assertTrue(boxed.run(1,-.9).marks.isEmpty());
        }
    }
}
