package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.OceanFloor;

import static org.junit.jupiter.api.Assertions.*;

final class ManganeseNoduleTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void deepFineBedsAndOpenSourcesOnly() {
        assertTrue(ManganeseFields.bed(Blocks.CLAY.defaultBlockState(),40));
        assertTrue(ManganeseFields.bed(Blocks.GRAVEL.defaultBlockState(),84));
        assertFalse(ManganeseFields.bed(Blocks.CLAY.defaultBlockState(),39));
        for(var b:new net.minecraft.world.level.block.Block[]{Blocks.SAND,Blocks.MUD,Blocks.STONE,Blocks.ICE})
            assertFalse(ManganeseFields.bed(b.defaultBlockState(),84));
        for(var p:OceanFloor.Province.values())
            assertEquals(p==OceanFloor.Province.RISE||p==OceanFloor.Province.ABYSSAL_PLAIN,ManganeseFields.plain(p));
        var source=Blocks.WATER.defaultBlockState();
        assertTrue(ManganeseNoduleBlock.openWater(source));
        assertFalse(ManganeseNoduleBlock.openWater(source.setValue(LiquidBlock.LEVEL,1)));
        var pickle=Blocks.SEA_PICKLE.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        assertTrue(pickle.getFluidState().isSource());
        assertFalse(ManganeseNoduleBlock.openWater(pickle));
        for(var b:new net.minecraft.world.level.block.Block[]{Blocks.KELP,Blocks.SEAGRASS,Blocks.BUBBLE_COLUMN,Blocks.AIR})
            assertFalse(ManganeseNoduleBlock.openWater(b.defaultBlockState()));
    }

    private record Point(int x,int z) {}

    private static Set<Point> candidates(int x0,int z0,int dir) {
        var seen=new HashSet<Point>();
        for(int n=0;n<64;n++) {
            int i=dir>0?n:63-n;
            int minX=x0+(i%8)*16,minZ=z0+(i/8)*16;
            int before=seen.size();
            int placed=ManganeseFields.visit(847,minX,minZ,(x,z)->{
                assertEquals(minX,x&~15);
                assertEquals(minZ,z&~15);
                assertTrue(seen.add(new Point(x,z)));
                return true;
            });
            assertEquals(seen.size()-before,placed);
            assertEquals(0,ManganeseFields.visit(847,minX,minZ,(x,z)->false));
        }
        return seen;
    }

    @Test void threeAttemptsPer128SquareAndNoNeighbourWrites() {
        // Bounded Small and Medium 847. Both groups cross a chunk boundary.
        assertEquals(Set.of(new Point(-1168,2574),new Point(-1165,2573),new Point(-1171,2576)),
                candidates(-1280,2560,1));
        assertEquals(Set.of(new Point(-5103,98),new Point(-5101,97),new Point(-5105,95)),
                candidates(-5120,0,-1));
        for(int x=-256;x<=256;x+=128) for(int z=-256;z<=256;z+=128) {
            var forward=candidates(x,z,1);
            assertEquals(3,forward.size());
            assertEquals(forward,candidates(x,z,-1));
        }
    }

    @Test void deepHeapsSearchWindowReachesEveryCandidateEvenFromTheOuterStones() {
        // Any of the three may be the first find. Bed and water checks can remove any subset.
        var patch=candidates(-1280,2560,1);
        var first=new Point(-1171,2576);
        assertTrue(patch.contains(first));
        assertTrue(patch.contains(new Point(first.x+6,first.z-3)));
        for(int x=-256;x<=256;x+=128) for(int z=-256;z<=256;z+=128) {
            var group=candidates(x,z,1);
            for(var start:group) {
                assertEquals(2,group.stream().filter(p -> !p.equals(start)
                        && Math.abs(p.x-start.x)<=6 && Math.abs(p.z-start.z)<=6).count());
            }
        }
    }

    private static JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources",path+".json"))).getAsJsonObject();
    }

    @Test void bothStatesUseTheSolidPileAndTheItemUsesItsOwnSprite() throws IOException {
        String assets="assets/realistic_worldgen/",model="realistic_worldgen:block/manganese_nodule";
        var states=json(assets+"blockstates/manganese_nodule").getAsJsonObject("variants");
        for(String state:Set.of("waterlogged=true","waterlogged=false"))
            assertEquals(model,states.getAsJsonObject(state).get("model").getAsString());
        var heap=json(assets+"models/block/manganese_nodule");
        assertEquals(model,heap.getAsJsonObject("textures").get("particle").getAsString());
        assertEquals(model,heap.getAsJsonObject("textures").get("heap").getAsString());
        String sprite="realistic_worldgen:item/manganese_nodule";
        assertEquals(sprite,json(assets+"items/manganese_nodule").getAsJsonObject("model").get("model").getAsString());
        assertEquals(sprite,json(assets+"models/item/manganese_nodule").getAsJsonObject("textures").get("layer0").getAsString());
    }

    @Test void groundedStonesHaveVolumeAndUseOpaqueTexelsAtNativePitch() throws IOException {
        String assets="assets/realistic_worldgen/";
        var pile=json(assets+"models/block/manganese_nodule");
        var skin=javax.imageio.ImageIO.read(Path.of("src/main/resources",assets+"textures/block/manganese_nodule.png").toFile());
        assertEquals(16,skin.getWidth());
        assertEquals(16,skin.getHeight());
        var footprint=new HashSet<Point>();
        var heights=new HashSet<Integer>();
        for(var element:pile.getAsJsonArray("elements")) {
            var stone=element.getAsJsonObject();
            assertFalse(stone.has("rotation"));
            var from=stone.getAsJsonArray("from");
            var to=stone.getAsJsonArray("to");
            assertEquals(0,from.get(1).getAsDouble());
            for(int axis=0;axis<3;axis++) {
                double lo=from.get(axis).getAsDouble(),hi=to.get(axis).getAsDouble();
                assertTrue(lo==Math.rint(lo)&&hi==Math.rint(hi)&&lo<hi,"Solid grid-aligned volume");
            }
            int x=from.get(0).getAsInt(),z=from.get(2).getAsInt();
            int w=to.get(0).getAsInt()-x,h=to.get(1).getAsInt(),d=to.get(2).getAsInt()-z;
            assertFalse(Shapes.joinIsNotEmpty(Block.box(x,0,z,x+w,h,z+d),ManganeseNoduleBlock.SHAPE,
                    BooleanOp.ONLY_FIRST),"Part of a stone lies outside the selection");
            heights.add(h);
            for(int i=x;i<x+w;i++)for(int j=z;j<z+d;j++)
                assertTrue(footprint.add(new Point(i,j)),"Overlapping stones");
            var faces=stone.getAsJsonObject("faces");
            assertEquals(Set.of("up","down","north","south","east","west"),faces.keySet());
            for(var side:faces.keySet()) {
                var face=faces.getAsJsonObject(side);
                assertEquals("#heap",face.get("texture").getAsString());
                var uv=face.getAsJsonArray("uv");
                assertEquals(4,uv.size());
                for(var value:uv) {
                    double k=value.getAsDouble();
                    assertTrue(k==Math.rint(k)&&k>=0&&k<=16);
                }
                int u=uv.get(0).getAsInt(),v=uv.get(1).getAsInt();
                int endU=uv.get(2).getAsInt(),endV=uv.get(3).getAsInt();
                assertEquals(side.equals("east")||side.equals("west")?d:w,endU-u);
                assertEquals(side.equals("up")||side.equals("down")?d:h,endV-v);
                for(int j=v;j<endV;j++)for(int i=u;i<endU;i++)
                    assertEquals(255,skin.getRGB(i,j)>>>24,"Transparent patch on "+side);
            }
        }
        assertTrue(heights.size()>=3,"Distinct low shoulders and crowns");
    }

    @Test void outlineLeavesClearWaterAboveAndBesideThePile() {
        var shape=ManganeseNoduleBlock.SHAPE;
        assertFalse(Shapes.joinIsNotEmpty(shape,Block.column(8,0,4),BooleanOp.ONLY_FIRST));
        // A standing player looking just over the crown, or down through the empty northeast corner.
        assertNull(shape.clip(new Vec3(.5,1.62,2.5),new Vec3(.5,-.18,-.5),BlockPos.ZERO));
        assertNull(shape.clip(new Vec3(11/16.0,1.62,5/16.0),new Vec3(11/16.0,-.25,5/16.0),BlockPos.ZERO));
        // The overhead harvest and submerged side view should still pick the stone.
        var above=shape.clip(new Vec3(.5,1.62,.5),new Vec3(.5,-.25,.5),BlockPos.ZERO);
        assertNotNull(above);
        assertEquals(Direction.UP,above.getDirection());
        assertEquals(3/16.0,above.getLocation().y,1e-6);
        var side=shape.clip(new Vec3(.5,.92692,1.86),new Vec3(.5,-.56308,-1.09),BlockPos.ZERO);
        assertNotNull(side);
        assertEquals(Direction.SOUTH,side.getDirection());
        assertEquals(7/16.0,side.getLocation().z,1e-6);
    }

    @Test void aSingleSpecimenDropsOnceAndUnlocksTwoDye() throws IOException {
        String data="data/realistic_worldgen/",id="realistic_worldgen:manganese_nodule";
        var loot=json(data+"loot_table/blocks/manganese_nodule").getAsJsonArray("pools");
        assertEquals(1,loot.size());
        var pool=loot.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        assertEquals("minecraft:survives_explosion",pool.getAsJsonObject("condition").get("type").getAsString());
        assertEquals(1,pool.getAsJsonArray("entries").size());
        var entry=pool.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(id,entry.get("name").getAsString());
        assertFalse(entry.has("functions")||pool.has("functions"));
        String key="black_dye_from_manganese_nodule";
        var recipe=json(data+"recipe/"+key);
        assertEquals(1,recipe.getAsJsonArray("ingredients").size());
        assertEquals(id,recipe.getAsJsonArray("ingredients").get(0).getAsString());
        assertEquals("minecraft:black_dye",recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(2,recipe.getAsJsonObject("result").get("count").getAsInt());
        var advancement=json(data+"advancement/recipes/misc/"+key);
        assertEquals("realistic_worldgen:"+key,advancement.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var trigger=advancement.getAsJsonObject("criteria").getAsJsonObject("has_nodule");
        assertEquals("minecraft:inventory_changed",trigger.get("trigger").getAsString());
        assertEquals(id,trigger.getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
    }
}
