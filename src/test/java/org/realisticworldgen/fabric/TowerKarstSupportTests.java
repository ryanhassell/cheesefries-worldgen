package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.realisticworldgen.planet.TowerKarst.Lay;

import static org.junit.jupiter.api.Assertions.*;

@Isolated("The moss fixture temporarily loads vanilla block tags")
class TowerKarstSupportTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Cliff implements TowerKarstBlocks.Store {
        final Map<BlockPos,BlockState> cells=new HashMap<>();
        final BlockPos at;
        Cliff(BlockPos at) {this.at=at;}
        public BlockState get(int x,int y,int z) {
            assertEquals(at.getX()>>4,x>>4);
            assertEquals(at.getZ()>>4,z>>4);
            return read(new BlockPos(x,y,z));
        }
        BlockState read(BlockPos pos) {return cells.getOrDefault(pos,Blocks.AIR.defaultBlockState());}
        public void set(int x,int y,int z,BlockState state) {
            assertEquals(at,new BlockPos(x,y,z));
            assertTrue(read(at).isAir());
            cells.put(at,state);
        }
        BlockState grow(Lay kind) {
            TowerKarstBlocks.plant(this,at.getX(),at.getY(),at.getZ(),kind);
            return read(at);
        }
        LevelReader level() {
            return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                    (proxy,method,args)->{
                        assertEquals("getBlockState",method.getName());
                        return read((BlockPos)args[0]);
                    });
        }
    }

    @Test void singleSupportsPointAtTheActualWallOrFloor() {
        for(var kind:new Lay[]{Lay.VINE,Lay.LICHEN}) for(var face:Direction.values()) {
            if(face==Direction.UP||kind==Lay.VINE&&face==Direction.DOWN) continue;
            var c=new Cliff(new BlockPos(-8,65,8));
            c.cells.put(c.at.relative(face),Blocks.STONE.defaultBlockState());
            var plant=c.grow(kind);
            assertTrue(plant.is(kind==Lay.VINE?Blocks.VINE:Blocks.GLOW_LICHEN));
            assertTrue(plant.getValue(kind==Lay.VINE?VineBlock.getPropertyForFace(face):MultifaceBlock.getFaceProperty(face)));
            assertTrue(plant.canSurvive(c.level(),c.at));
        }
    }

    @Test void noWrappedFaceAtAChunkCornerAndInwardRockStillCounts() {
        for(var kind:new Lay[]{Lay.VINE,Lay.LICHEN}) {
            var c=new Cliff(new BlockPos(-1,64,16));
            c.cells.put(new BlockPos(-16,64,16),Blocks.STONE.defaultBlockState());
            c.cells.put(new BlockPos(-1,64,31),Blocks.STONE.defaultBlockState());
            assertTrue(c.grow(kind).isAir());
            c.cells.put(c.at.west(),Blocks.CALCITE.defaultBlockState());
            c.cells.put(c.at.south(),Blocks.WATER.defaultBlockState());
            var plant=c.grow(kind);
            assertTrue(plant.getValue(MultifaceBlock.getFaceProperty(Direction.WEST)));
            assertFalse(plant.getValue(MultifaceBlock.getFaceProperty(Direction.SOUTH)));
            assertTrue(plant.canSurvive(c.level(),c.at));
        }
    }

    @Test void negativeCornerKeepsOnlyLocalFacesAndFernRoots() throws Exception {
        // Bootstrap alone has no substrate tags. Load just the vanilla block registry and restore it afterwards.
        var blocks=BuiltInRegistries.BLOCK;
        var previous=blocks.getTags().collect(Collectors.toMap(t->t.key(),t->t.stream().toList()));
        var pack=ServerPacksSource.createVanillaPackSource().fullResources();
        try(var resources=new MultiPackResourceManager(PackType.SERVER_DATA,List.of(pack))) {
            var access=new RegistryAccess.ImmutableRegistryAccess(List.of(blocks));
            for(var tags:TagLoader.loadTagsForExistingRegistries(resources,access)) tags.apply();
            for(boolean north:new boolean[]{true,false}) for(var kind:new Lay[]{Lay.LICHEN,Lay.VINE,Lay.FERN}) {
                var c=new Cliff(new BlockPos(-16,65,-1));
                // West and south would alias these two stones if read through the owning chunk.
                c.cells.put(new BlockPos(-1,65,-1),Blocks.STONE.defaultBlockState());
                c.cells.put(new BlockPos(-16,65,-16),Blocks.STONE.defaultBlockState());
                c.cells.put(c.at.below(),Blocks.MOSS_BLOCK.defaultBlockState());
                if(north) c.cells.put(c.at.north(),Blocks.CALCITE.defaultBlockState());

                var plant=c.grow(kind);
                if(kind==Lay.VINE&&!north) {
                    assertTrue(plant.isAir());
                    continue;
                }
                if(kind==Lay.FERN) assertTrue(plant.is(Blocks.FERN));
                else {
                    boolean vine=kind==Lay.VINE;
                    assertTrue(plant.is(vine?Blocks.VINE:Blocks.GLOW_LICHEN));
                    for(var face:Direction.values()) {
                        if(vine&&face==Direction.DOWN) continue;
                        var property=vine?VineBlock.getPropertyForFace(face):MultifaceBlock.getFaceProperty(face);
                        boolean expected=face==Direction.NORTH&&north||face==Direction.DOWN&&!vine;
                        assertEquals(expected,plant.getValue(property).booleanValue(),kind+" "+face+" north="+north);
                    }
                }
                assertTrue(plant.canSurvive(c.level(),c.at));
            }
        } finally {
            blocks.prepareTagReload(new TagLoader.LoadResult<>(Registries.BLOCK,previous)).apply();
        }
    }

    @Test void rejectBareRockForFernsAndLeaveOccupiedCellsAlone() {
        var c=new Cliff(new BlockPos(6,64,9));
        c.cells.put(c.at.below(),Blocks.STONE.defaultBlockState());
        assertTrue(c.grow(Lay.FERN).isAir());
        c.cells.put(c.at.north(),Blocks.FERN.defaultBlockState());
        c.cells.put(c.at.east(),Blocks.BARREL.defaultBlockState());
        assertTrue(c.grow(Lay.VINE).isAir());
        c.cells.put(c.at.west(),Blocks.STONE.defaultBlockState());
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.WATER,Blocks.CHEST,Blocks.SEAGRASS}) {
            c.cells.put(c.at,block.defaultBlockState());
            for(var kind:new Lay[]{Lay.VINE,Lay.LICHEN,Lay.FERN}) assertTrue(c.grow(kind).is(block));
        }
    }
}
