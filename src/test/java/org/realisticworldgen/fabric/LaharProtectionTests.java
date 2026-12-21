package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.wood.Wood;
import org.realisticworldgen.planet.LaharFill;
import org.realisticworldgen.planet.Volcanoes;

import static org.junit.jupiter.api.Assertions.*;

class LaharProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Only one succession column is active. The terrain comes from the actual surface pass. */
    static class Valley implements DecoGround,VolcanoDecoration.Site {
        final int x,z=7,y=80;
        final long seed;
        final Volcanoes.Succession site;
        final Map<BlockPos,BlockState> cells=new HashMap<>();
        BlockPos boxed;
        int writes;

        Valley(long seed,int x) {
            this.x=x;
            this.seed=seed;
            var fill=new Volcanoes.Lahar(seed,LaharFill.Tree.OAK);
            var strata=new Volcanoes.Strata(seed,.5,0,0,true,fill);
            var cover=Volcanoes.Cover.TUFF;
            var gr=new Volcanoes.Ground(cover,cover,LaharFill.DEPTH,0,-1,0,false,strata);
            site=new Volcanoes.Succession(null,null,0,gr,0,0);
            for(int k=0;k<LaharFill.DEPTH;k++)
                cells.put(at(k),VolcanoColumn.lay(gr,k,seed,x,y-k,z,Blocks.STONE.defaultBlockState()));
        }
        BlockPos at(int depth) {return new BlockPos(x,y-depth,z);}
        VolcanoDecoration.Result run() {return VolcanoDecoration.run(this,this,x&~15,0);}
        public long seed() {return seed;}
        public Volcanoes.Succession at(int bx,int bz) {return bx==x&&bz==z?site:null;}
        public Wood wood(int bx,int bz) {return Wood.OAK;}
        public boolean forest(int bx,int bz) {return false;}
        public int minY() {return -64;}
        public int maxY() {return 319;}
        public boolean inside(int bx,int bz) {return bx>>4==x>>4&&bz>>4==0;}
        public int top(int bx,int bz) {return y;}
        public int floor(int bx,int bz) {return y;}
        public boolean canopied(int bx,int bz) {return false;}
        public boolean boxed(int bx,int by,int bz) {return new BlockPos(bx,by,bz).equals(boxed);}
        public BlockState get(int bx,int by,int bz) {
            assertTrue(inside(bx,bz));
            return anywhere(bx,by,bz);
        }
        public BlockState anywhere(int bx,int by,int bz) {
            assertTrue(Math.abs(bx-x)<=1&&Math.abs(bz-z)<=1&&by>=minY()&&by<=maxY());
            return cells.getOrDefault(new BlockPos(bx,by,bz),Blocks.AIR.defaultBlockState());
        }
        public FluidState fluid(int bx,int by,int bz) {return anywhere(bx,by,bz).getFluidState();}
        public boolean wetOrFrozen(int bx,int by,int bz) {
            var s=anywhere(bx,by,bz);
            return !s.getFluidState().isEmpty()||s.is(Blocks.ICE);
        }
        public void set(int bx,int by,int bz,BlockState block) {
            assertEquals(x,bx);
            assertEquals(z,bz);
            assertFalse(boxed(bx,by,bz));
            assertTrue(by>=minY()&&by<=maxY());
            writes++;
            cells.put(new BlockPos(bx,by,bz),block);
        }
        void preserved() {
            var original=Map.copyOf(cells);
            assertEquals(0,run().hollows());
            assertEquals(0,writes);
            assertEquals(original,cells);
        }
    }

    @Test void naturalFillIncludingItsOwnBuriedWoodStillCuts() {
        for(var v:new Valley[]{new Valley(67,15),new Valley(319,8),new Valley(505,-1)}) {
            int cut=LaharFill.cut(v.seed,v.x,v.z);
            assertTrue(cut>=4&&cut<=6);
            assertTrue(v.cells.get(v.at(LaharFill.logLayer(v.seed,0))).is(Blocks.STRIPPED_OAK_LOG));
            var below=v.cells.get(v.at(cut));
            assertEquals(1,v.run().hollows());
            assertEquals(cut,v.writes);
            for(int k=0;k<cut;k++) assertTrue(v.cells.get(v.at(k)).isAir());
            assertSame(below,v.cells.get(v.at(cut)));
        }
    }

    @Test void anyForeignLayerVetoesTheWholeCutBeforeFirstWrite() {
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.OAK_LOG,Blocks.SPRUCE_LOG,Blocks.OAK_WOOD,
                Blocks.STRIPPED_OAK_LOG,Blocks.BARREL,Blocks.SUSPICIOUS_GRAVEL,Blocks.MUD,Blocks.PACKED_MUD}) {
            var v=new Valley(67,15);
            assertEquals(Direction.Axis.Z,v.cells.get(v.at(2)).getValue(BlockStateProperties.AXIS));
            v.cells.put(v.at(2),block.defaultBlockState());
            v.preserved();
        }
        var boxed=new Valley(505,-1);
        boxed.boxed=boxed.at(5);
        boxed.preserved();
    }

    @Test void aSnagExtendsOnlyItsOwnStandingTrunk() {
        var natural=new Valley(46,15);
        assertEquals(1,natural.run().mudSnags());
        assertEquals(2,natural.writes);
        for(var base:new BlockState[]{Blocks.MUD.defaultBlockState(),
                Blocks.STRIPPED_OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS,Direction.Axis.X)}) {
            var changed=new Valley(46,15);
            changed.cells.put(changed.at(0),base);
            changed.preserved();
        }
    }

    @Test void sideWaterIsCheckedToTheLastFaceIncludingAcrossTheSeam() {
        for(var s:new BlockState[]{Blocks.WATER.defaultBlockState(),Blocks.LAVA.defaultBlockState(),
                Blocks.ICE.defaultBlockState(),Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true)}) {
            for(int k=0;k<6;k++) {
                var v=new Valley(505,-1);
                v.cells.put(v.at(k).east(),s);
                v.preserved();
            }
        }
        var dry=new Valley(505,-1);
        dry.cells.put(dry.at(5).east(),Blocks.CHEST.defaultBlockState());
        assertEquals(1,dry.run().hollows());
        assertEquals(6,dry.writes);
    }
}
