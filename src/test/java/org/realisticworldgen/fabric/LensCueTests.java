package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.fabric.LensCue.Tier;

import static org.junit.jupiter.api.Assertions.*;

class LensCueTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void theLensStillUnlocksTheGeigerCounterWithoutARecipeToast() throws IOException {
        var data=Path.of("src/main/resources/data/realistic_worldgen");
        var note=JsonParser.parseString(Files.readString(
                data.resolve("advancement/recipes/tools/geiger_counter.json"))).getAsJsonObject();
        assertTrue(note.getAsJsonObject("criteria").has(HandLensItem.OBSERVED));
        assertEquals("realistic_worldgen:geiger_counter",
                note.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var recipe=JsonParser.parseString(Files.readString(data.resolve("recipe/geiger_counter.json"))).getAsJsonObject();
        var codec=Recipe.CommonInfo.MAP_CODEC.codec();
        assertFalse(codec.parse(JsonOps.INSTANCE,recipe).getOrThrow().showNotification());
        recipe.remove("show_notification");
        assertTrue(codec.parse(JsonOps.INSTANCE,recipe).getOrThrow().showNotification());
    }

    private record Slab(BlockPos pos,boolean covered) implements BlockGetter {
        @Override public int getHeight() {return 384;}
        @Override public int getMinY() {return -64;}
        @Override public BlockEntity getBlockEntity(BlockPos cell) {return null;}
        @Override public FluidState getFluidState(BlockPos cell) {return getBlockState(cell).getFluidState();}
        @Override public BlockState getBlockState(BlockPos cell) {
            if(cell.equals(pos)) return Blocks.STONE_SLAB.defaultBlockState();
            return (covered&&cell.equals(pos.above())?Blocks.STONE:Blocks.AIR).defaultBlockState();
        }
        BlockHitResult ray(Vec3 eye,Vec3 end) {
            return clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,CollisionContext.empty()));
        }
    }

    @Test void vanillaOutlineRaysStopAtCoverBeforeARealHalfSlab() {
        var pos=new BlockPos(-8,63,12);
        var exposed=new Slab(pos,false);
        var covered=new Slab(pos,true);
        var top=Vec3.atCenterOf(pos);
        var eye=top.add(.4,2.5,-.3);
        var into=top.add(0,-.2,0);
        var hit=LensCue.first(pos,exposed.ray(eye,into));
        assertNotNull(hit);
        assertEquals(Direction.UP,hit.getDirection());
        assertEquals(top.y,hit.getLocation().y,1e-10);
        var wall=covered.ray(eye,into);
        assertEquals(pos.above(),wall.getBlockPos());
        assertFalse(HandLensItem.sees(pos,wall));
        for(int i=1;i<Tier.RICH.points;i++) {
            var target=LensCue.target(hit,i);
            assertTrue(LensCue.sameFace(hit,exposed.ray(eye,target)));
            assertFalse(LensCue.sameFace(hit,covered.ray(eye,target)));
        }
    }

    @Test void onlyAnExteriorFirstHitCanRespond() {
        var pos=new BlockPos(-9,54,35);
        var at=Vec3.atBottomCenterOf(pos);
        var hit=new BlockHitResult(at,Direction.DOWN,pos,false);
        assertSame(hit,LensCue.first(pos,hit));
        assertNull(LensCue.first(pos,null));
        assertNull(LensCue.first(pos.above(),hit));
        assertNull(LensCue.first(pos,BlockHitResult.miss(at,Direction.DOWN,pos)));
        assertNull(LensCue.first(pos,new BlockHitResult(at,Direction.DOWN,pos,true)));
        assertNull(LensCue.first(pos,new BlockHitResult(at,Direction.DOWN,pos,false,true)));
        assertFalse(LensCue.show(null,pos,Tier.RICH));
    }

    @Test void eachFaceKeepsItsCentreOnTheViewRayAndItsProbesInsideTheCell() {
        for(var pos:List.of(new BlockPos(-11,-4,32),new BlockPos(10,100,-8))) for(var face:Direction.values()) {
            var normal=face.getUnitVec3();
            var at=Vec3.atCenterOf(pos).add(normal.scale(.5));
            var eye=at.add(normal.scale(3)).add(.2,-.3,.15);
            var hit=new BlockHitResult(at,face,pos,false);
            var glint=LensCue.glint(eye,hit);
            assertNotNull(glint);
            assertEquals(.035,glint.distanceTo(at),1e-10);
            assertTrue(glint.subtract(at).dot(normal)>0);
            assertEquals(0,glint.subtract(at).cross(eye.subtract(at)).length(),1e-10);
            var points=new HashSet<Vec3>();
            for(int i=1;i<Tier.RICH.points;i++) {
                var probe=LensCue.target(hit,i);
                assertTrue(points.add(probe));
                assertEquals(pos,BlockPos.containing(probe));
                assertTrue(probe.distanceTo(at)<.12);
                assertEquals(-.025,probe.subtract(at).dot(normal),1e-10);
            }
        }
    }

    @Test void thinShapesStayOnTheirActualFaceAndOtherMotesCannotCrossAnEdge() {
        var pos=new BlockPos(-2,12,8);
        var at=new Vec3(-1.99999,12.1875,8.99999);
        var hit=new BlockHitResult(at,Direction.UP,pos,false);
        var centre=LensCue.glint(at.add(0,1.5,0),hit);
        assertNotNull(centre);
        assertEquals(12.2225,centre.y,1e-10);
        assertNull(LensCue.glint(at,hit));
        assertNull(LensCue.glint(at.add(0,.08,0),hit));
        assertNull(LensCue.glint(at.add(1,0,0),hit));
        assertNull(LensCue.glint(at.add(1,-1,0),hit));
        assertNull(LensCue.glint(at.add(0,Double.NaN,0),hit));
        for(int i=1;i<Tier.RICH.points;i++) assertEquals(pos,BlockPos.containing(LensCue.target(hit,i)));
        var near=at.add(.05,0,-.03);
        assertTrue(LensCue.sameFace(hit,new BlockHitResult(near,Direction.UP,pos,false)));
        assertFalse(LensCue.sameFace(hit,new BlockHitResult(near,Direction.SOUTH,pos,false)));
        assertFalse(LensCue.sameFace(hit,new BlockHitResult(near,Direction.UP,pos.above(),false)));
        assertFalse(LensCue.sameFace(hit,new BlockHitResult(at.add(.2,0,0),Direction.UP,pos,false)));
        assertFalse(LensCue.sameFace(hit,BlockHitResult.miss(near,Direction.UP,pos)));
    }

    @Test void onlyExplicitRichSedimentGetsTheStrongestCluster() {
        assertArrayEquals(new Tier[]{Tier.NEUTRAL,Tier.TRACE,Tier.CLEAR,Tier.RICH},Tier.values());
        int[] counts={1,2,3,5};
        for(var tier:Tier.values()) {
            assertEquals(counts[tier.ordinal()],tier.points);
            assertSame(ParticleTypes.DUST,tier.dust.getType());
        }
        assertNull(HandLensItem.gravel(Blocks.GRAVEL.defaultBlockState()));
        assertSame(Tier.RICH,HandLensItem.placer(true));
        assertSame(Tier.TRACE,HandLensItem.placer(false));
        for(int i=0;i<=OreFloatBlock.MAX+1;i++) {
            assertSame(Tier.TRACE,HandLensItem.pile(true,i));
            assertSame(i>=3&&i<=OreFloatBlock.MAX?Tier.CLEAR:Tier.TRACE,HandLensItem.pile(false,i));
        }
    }

    @Test void noNamesCoordinatesOrUnknownResultsCanSupplyAQuality() {
        assertSame(Tier.RICH,HandLensItem.comparison(null,Tier.RICH));
        assertSame(Tier.NEUTRAL,HandLensItem.comparison(Component.literal("rich"),Tier.RICH));
        for(var key:List.of(OutcropCheck.KEY+"placed",RibBearing.KEY+"built",RibBearing.KEY+"unknown",
                FieldSurvey.KEY+"different",FieldSurvey.KEY+"unconfirmed",FieldSurvey.KEY+"apart","unknown"))
            assertSame(Tier.NEUTRAL,HandLensItem.comparison(Component.translatable(key,"rich"),Tier.RICH));
        for(var key:List.of(OutcropCheck.KEY+"fits",SaltLedge.KEY+"ready",PegmatiteStudy.KEY+"verified",
                StreakTesting.KEY+"fits",FossilStudy.KEY+"report",PipeStudy.KEY+"record",RiverBearings.KEY+"bank"))
            for(var name:List.of("?", "other", "x=30 y=22", "rich")) {
                var status=Component.translatable(key,Component.literal(name));
                assertSame(Tier.CLEAR,HandLensItem.comparison(status,Tier.NEUTRAL));
            }
    }

    @Test void riverEvidenceStaysOnTheStackAndChangesOnlyOnEligibleComparisons() {
        var lens=FieldSurveyTests.blank();
        var pan=new Sample(Clue.PAN_RUBY,10,100);
        var bank=new Sample(Clue.MARBLE,15,101);
        assertSame(Tier.TRACE,HandLensItem.comparison(FieldSurvey.record(lens,pan),Tier.NEUTRAL));
        assertEquals(pan,RiverSamples.active(FieldSurvey.read(lens)));
        var saved=lens.copy();
        for(var bad:List.of(new Sample(Clue.BASALT,17,101),new Sample(Clue.MARBLE,-500,101))) {
            assertSame(Tier.NEUTRAL,HandLensItem.comparison(FieldSurvey.record(lens,bad),Tier.TRACE));
            assertTrue(ItemStack.matches(saved,lens));
        }
        assertSame(Tier.CLEAR,HandLensItem.comparison(FieldSurvey.record(lens,bank),Tier.TRACE));
        var copy=lens.copy();
        assertEquals(pan,FieldSurvey.read(copy).first());
        assertEquals(bank,FieldSurvey.read(copy).second());
        assertNull(RiverSamples.active(FieldSurvey.read(copy)));
        FieldSurvey.clear(lens);
        assertNull(FieldSurvey.read(lens));
        assertNotNull(FieldSurvey.read(copy));
    }
}
