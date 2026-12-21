package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Entry;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Kind;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Timing;

import static org.junit.jupiter.api.Assertions.*;

class CoverGrowthSupportTests {
    private static final BlockPos POS=new BlockPos(-9,65,31);

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Entry sheet(Kind kind,int layers) {
        return new Entry(POS.asLong(),Blocks.OAK_SLAB.defaultBlockState(),kind,layers,true,Timing.NONE);
    }

    private static VoxelShape floor(Entry entry) {
        var level=EmptyBlockGetter.INSTANCE;
        var context=CollisionContext.empty();
        var slab=WeatherLoggedCoverGeometry.nativeCollisionShape(level,POS,entry.host(),context);
        var cover=WeatherLoggedCoverGeometry.collisionShape(level,POS,entry,context);
        return Shapes.or(slab,cover).move(POS);
    }

    private static boolean allowed(Entry old,Entry next,AABB body) {
        return WeatherLoggedCoverAccess.growthAllowed(EmptyBlockGetter.INSTANCE,POS,old,next,
                shape->!Shapes.joinIsNotEmpty(shape,Shapes.create(body),BooleanOp.AND));
    }

    @Test void freezingUnderFeetWouldRemoveTheOldFloor() {
        var water=sheet(Kind.PUDDLE,1);
        var ice=sheet(Kind.ICE,1);
        var body=new AABB(.2,.5,.2,.8,2.3,.8).move(POS);
        assertEquals(0,floor(water).collide(Direction.Axis.Y,body,-.08));
        assertEquals(-.08,floor(ice).collide(Direction.Axis.Y,body,-.08));
        assertFalse(allowed(water,ice,body));
        assertTrue(allowed(water,ice,body.move(1,0,0)));
        assertTrue(allowed(water,ice,body.move(0,1.0/16,0)));
    }

    @Test void slabGrowthWaitsForFeetAndResumesWhenTheyMove() {
        for(var kind:new Kind[]{Kind.SNOW,Kind.ICE}) {
            int capacity=WeatherLoggedCoverGeometry.capacityLayers(EmptyBlockGetter.INSTANCE,POS,sheet(kind,1).host(),kind);
            Entry old=sheet(Kind.PUDDLE,1);
            for(int layer=1;layer<=capacity;layer++) {
                var next=sheet(kind,layer);
                double y=floor(old).max(Direction.Axis.Y)-POS.getY();
                var feet=new AABB(.2,y,.2,.8,y+1.8,.8).move(POS);
                boolean cosmetic=kind==Kind.SNOW&&layer==1;
                assertEquals(cosmetic,allowed(old,next,feet));
                assertEquals(cosmetic,allowed(null,next,feet));
                assertTrue(allowed(old,next,feet.move(0,0,-1)));
                assertTrue(allowed(next,old,feet));
                old=next;
            }
        }
    }

    @Test void stairUsesOnlyTheNewCollisionInItsExposedHalf() {
        var ice=new Entry(POS.asLong(),Blocks.OAK_STAIRS.defaultBlockState(),Kind.ICE,1,true,Timing.NONE);
        var next=ice.withLayers(2);
        var low=new AABB(.2,.5625,.6,.8,2.3,.9).move(POS);
        assertFalse(allowed(ice,next,low));
        assertTrue(allowed(ice,next,low.move(0,0,-.5)));
        assertTrue(allowed(ice,next,new AABB(.2,.5,.6,.8,.5625,.9).move(POS)));
    }

    @Test void onlyAnIntactNaturalSnowSheetKeepsItsMarkerOnDeferredGrowth() {
        var snow=sheet(Kind.SNOW,2);
        assertTrue(SurfaceSnowProjectionService.keepsSnowMarker(snow,2,3));
        assertFalse(SurfaceSnowProjectionService.keepsSnowMarker(null,2,3));
        assertFalse(SurfaceSnowProjectionService.keepsSnowMarker(snow.withNatural(false),2,3));
        assertFalse(SurfaceSnowProjectionService.keepsSnowMarker(sheet(Kind.ICE,2),2,3));
        assertFalse(SurfaceSnowProjectionService.keepsSnowMarker(snow,1,3));
        assertFalse(SurfaceSnowProjectionService.keepsSnowMarker(snow,2,1));
    }

    @Test void noEntityQueriesForCosmeticCoverOrTimingOnlyChanges() {
        var ice=sheet(Kind.ICE,2);
        for(var next:new Entry[]{sheet(Kind.PUDDLE,1),sheet(Kind.POWDER,4),sheet(Kind.SNOW,1),
                ice.withTiming(new Timing(42,-1,0)),ice.withLayers(1),ice.withLayers(3).withNatural(false)})
            assertTrue(WeatherLoggedCoverAccess.growthAllowed(EmptyBlockGetter.INSTANCE,POS,ice,next,
                    shape->fail("no solid growth")));
    }
}
