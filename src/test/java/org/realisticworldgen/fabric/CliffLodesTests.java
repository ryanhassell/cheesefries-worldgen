package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;

class CliffLodesTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static class Face implements DepositBlocks.Store,DepositBlocks.Top {
        int level=78,reads;
        BlockState upper=Blocks.AIR.defaultBlockState(),lower=upper;
        private void bounds(int x,int z) {
            assertTrue(x>=-16&&x<0&&z>=16&&z<32,"outside target chunk");
        }
        public int at(int x,int z) {bounds(x,z);return level;}
        public BlockState get(int x,int y,int z) {
            bounds(x,z);reads++;
            assertTrue(y==79||y==80);
            return y==80?upper:lower;
        }
        public void set(int x,int y,int z,BlockState s) {fail("read only");}
        public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> key) {fail("no placer");}
        boolean open(int i) {return CliffLodes.ledge(i,-16+(i&15),80,16+(i>>4),this,this);}
    }

    @Test void seamsAndCornersStayInsideThisChunk() {
        var face=new Face();
        for(int i=0;i<256;i++) assertTrue(face.open(i));
        face.lower=Blocks.WATER.defaultBlockState();
        for(int i=0;i<256;i++) assertFalse(face.open(i));
    }

    @Test void aCavitySingleStepWaterAndOccupiedFacesAreNotCliffs() {
        var face=new Face();
        for(int level:new int[]{79,80,81,100}) {
            face.level=level;
            assertFalse(face.open(129));
        }
        assertEquals(0,face.reads);
        face.level=78;
        assertTrue(face.open(129));
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.WATER,Blocks.LAVA,Blocks.SNOW,Blocks.STONE}) {
            face.upper=block.defaultBlockState();
            assertFalse(face.open(129));
            face.upper=Blocks.AIR.defaultBlockState();
            face.lower=block.defaultBlockState();
            assertFalse(face.open(129));
            face.lower=Blocks.AIR.defaultBlockState();
        }
    }

    @Test void onlyGoldSilverAndTinVeinsCanReachTheCap() {
        for(var type:Type.values())
            assertEquals(type==Type.GOLD_LODE||type==Type.EPITHERMAL_GOLD||type==Type.GREISEN_TIN,CliffLodes.lode(type));
    }

    @Test void exactCapPartRequiresContinuityAndRepeatsAcrossWrappedImages() {
        var body=new Deposit(Type.EPITHERMAL_GOLD,73,8,8,80,29,55,1.7,.34,1,15,.21,.16,true,true,null);
        var image=body.shifted(-4096,4096);
        int gold=0,silver=0,gangue=0,blank=0;
        for(int x=-14;x<=30;x++) for(int z=-10;z<28;z++) for(int y=74;y<=82;y++) {
            var lower=body.part(x,y,z);
            var actual=body.part(x,y+1,z);
            var tip=CliffLodes.continuation(body,x,y,z,lower);
            assertEquals(tip,CliffLodes.continuation(image,x-4096,y,z+4096,lower));
            assertEquals(Part.NONE,CliffLodes.continuation(body,x,y,z,Part.NONE));
            if(lower==Part.NONE||actual==Part.NONE||lower==Part.GANGUE&&actual==Part.GANGUE) {
                assertEquals(Part.NONE,tip);blank++;
            } else {
                assertEquals(actual,tip);
                if(tip==Part.ORE) gold++;
                if(tip==Part.SECOND) silver++;
                if(tip==Part.GANGUE) gangue++;
            }
        }
        assertTrue(gold>0&&silver>0&&gangue>0&&blank>0);
    }
}
