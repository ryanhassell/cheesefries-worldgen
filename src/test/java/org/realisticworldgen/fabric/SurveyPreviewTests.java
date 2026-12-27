package org.realisticworldgen.fabric;

import java.util.Arrays;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CubeAtlas;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class SurveyPreviewTests {
    @Test void shiftedChartsOverprintOnlyTheLoadedSamplesInsideTheBorder() {
        ProspectorTests.setup();
        check(64,64);       // ordinary sheet
        check(191,192);     // formerly sampled chunk 4 through chunk 3
        check(-321,59);     // negative seam on just one axis
        check(1983,-2113);  // crosses the corner of a 4096-block cube face
    }

    // Leave alternating chunks and the gap outside the cube net unavailable.
    private static boolean loaded(int cx,int cz) {
        return ((cx^cz)&1)==0&&CubeAtlas.faceAt(4096,cx*16+.5,cz*16+.5)>=0;
    }

    private static void check(int x,int z) {
        var bag=new Inventory(null,new EntityEquipment());
        bag.setItem(0,new ItemStack(Items.EMERALD,26));
        bag.setItem(1,new ItemStack(Items.COMPASS));
        var hit=new MineralSurvey.Find(Ore.DIAMOND,new BlockPos(x,83,z),24);
        byte[] sketch=new byte[128*128];
        Arrays.fill(sketch,(byte)52);
        int border=z+37; // cuts through a chunk
        var seen=new HashSet<Long>();
        MineralSurvey.Loaded chunks=(cx,cz)->{
            assertTrue(seen.add(((long)cx<<32)^(cz&0xffffffffL)));
            if(!loaded(cx,cz)) return null;
            return new MineralSurvey.Ground() {
                public boolean inside(int sx,int sz){return sz<border;}
                public int height(int sx,int sz) {
                    assertEquals(cx,sx>>4);
                    assertEquals(cz,sz>>4);
                    assertTrue(inside(sx,sz));
                    return 83;
                }
                // Keep every preview sample water. A loaded order also needs its buried target.
                public BlockState state(int sx,int y,int sz){
                    if(sx==x&&sz==z&&y==hit.surface().getY()-hit.depth())return Blocks.DIAMOND_ORE.defaultBlockState();
                    assertEquals(83,y);
                    return Blocks.WATER.defaultBlockState();
                }
                public Ore ore(BlockState state){return state.is(Blocks.DIAMOND_ORE)?Ore.DIAMOND:null;}
            };
        };
        var sale=ProspectorOrders.complete(bag,16,new ProspectorOrders.Draft(hit,sketch),chunks,()->true,map->{
            assertEquals(SurveySketch.center(x),map.centerX);
            assertEquals(SurveySketch.center(z),map.centerZ);
            assertEquals(256,seen.size());
            var expected=sketch.clone();
            byte water=MapColor.WATER.getPackedId(MapColor.Brightness.NORMAL);
            for(int v=0;v<128;v+=4) for(int u=0;u<128;u+=4) {
                int sx=map.centerX-128+u*2+4,sz=map.centerZ-128+v*2+4;
                if(sz<border&&loaded(sx>>4,sz>>4))
                    for(int row=v;row<v+4;row++) Arrays.fill(expected,row*128+u,row*128+u+4,water);
            }
            assertArrayEquals(expected,map.colors);
            return new MapId(37);
        });
        assertEquals(new SurveyTable.Lead(Ore.DIAMOND,x,z),SurveyTable.lead(sale.chart()));
    }
}
