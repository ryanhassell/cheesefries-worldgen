package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.bird.WrenLedge;
import org.realisticworldgen.planet.BoulderBody.Voxels;
import org.realisticworldgen.planet.Ecoregions.Zone;
import org.realisticworldgen.planet.LandBoulderRock;
import org.realisticworldgen.planet.LandBoulders.Body;
import org.realisticworldgen.planet.LandBoulders.Kind;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.LandBoulderBlocks.*;

class WrenSupportTests {
    private static BlockState rock;
    private static WrenLedge shelf;
    private static LandBoulderRock.Dressing dressing;

    private static Body body(long id,long seed) {
        return new Body(id,0,Kind.ROCKFALL,8,8,9,seed,0,0,0,15,15);
    }

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        rock=Blocks.GRANITE.defaultBlockState();
        for(int seed=0;seed<64;seed++) {
            var body=body(9,seed);
            if(!WrenLedge.selected(body)) continue;
            var vox=Voxels.of(LandBoulderRock.formOf(body));
            shelf=WrenLedge.pick(body,Zone.BADLANDS,vox,70,rock,0,0);
            if(shelf!=null) {
                dressing=new LandBoulderRock.Dressing(null,vox,null,Set.of(),Set.of(),false,0,false,false,null);
                return;
            }
        }
        fail("no rockfall shelf in fixture");
    }

    // Isolate the support column. Body 9 nominates it. Rivals lay the same granite at the same height.
    private List<WrenLedge> writes(int groundOffset,boolean deny,int... ids) {
        var at=shelf.pos().below();
        int y=at.getY(),g=y+groundOffset;
        IntBinaryOperator ground=(x,z)->x==at.getX()&&z==at.getZ()?g:-64;
        var column=new HashMap<Integer,BlockState>();
        column.put(g,rock);
        if(g>=y) column.put(y,rock);
        var plan=new Long2ObjectOpenHashMap<Cell>();
        var pending=new IdentityHashMap<Cell,WrenLedge>();
        for(int id:ids) {
            lay(plan,new Long2ObjectOpenHashMap<>(),body(id,shelf.seed()),dressing,rock,null,70,0,0,-64,319,ground,Knobs.REAL);
            if(id==9) nominate(plan,pending,id,shelf);
        }
        if(groundOffset==3) assertTrue(plan.isEmpty(),"overhang must clip the support");
        var emitted=new ArrayList<WrenLedge>();
        apply(plan,pending,0,0,-64,319,ground,new Store() {
            public BlockState get(int x,int h,int z) {return column.getOrDefault(h,Blocks.AIR.defaultBlockState());}
            public void set(int x,int h,int z,BlockState state) {if(!deny||h!=y) column.put(h,state);}
            public void ledge(WrenLedge candidate) {
                assertSame(rock,column.get(y),"support must be written first");
                emitted.add(candidate);
            }
        },Knobs.REAL);
        assertSame(deny?Blocks.AIR.defaultBlockState():rock,column.getOrDefault(y,Blocks.AIR.defaultBlockState()));
        return emitted;
    }

    @Test void clippedUnchangedAndRefusedWritesNeverNominate() {
        assertEquals(List.of(shelf),writes(-1,false,9));
        assertTrue(writes(3,false,9).isEmpty());
        assertTrue(writes(0,false,9).isEmpty());
        assertTrue(writes(-1,true,9).isEmpty());
    }

    @Test void smallerIdOwnsAnIdenticalSupportInEitherOrder() {
        assertTrue(writes(-1,false,2,9).isEmpty());
        assertTrue(writes(-1,false,9,2).isEmpty());
        assertEquals(List.of(shelf),writes(-1,false,9,12));
        assertEquals(List.of(shelf),writes(-1,false,12,9));
    }
}
