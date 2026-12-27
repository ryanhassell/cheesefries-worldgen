package org.realisticworldgen.fabric.bird;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.bird.BirdNestBlock.*;

class BirdHomeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void cupsHaveTheirOwnSpeciesAndNeverResetAnOccupiedBed() {
        var cup=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE)
                .add(KIND,EGGS,BUILT,HATCH,SPECIES).create(Block::defaultBlockState,BlockState::new).any()
                .setValue(KIND,Kind.CUP).setValue(EGGS,0).setValue(HATCH,0).setValue(BUILT,STAGES)
                .setValue(SPECIES,BirdEggs.DEFAULT);
        var expected=EnumSet.of(Species.CANARY,Species.CANYON_WREN,Species.HUMMINGBIRD,Species.ROBIN);
        for(var s:Species.values()) {
            assertEquals(expected.contains(s),BirdHomes.accepts(s,Kind.CUP),s.name());
            assertEquals(expected.contains(s),BirdHomes.cupAvailable(s,cup),s.name());
            assertEquals(s.inHollow(),BirdHomes.accepts(s,Kind.HOLLOW));
            if(!expected.contains(s)) continue;
            assertTrue(SPECIES.getPossibleValues().contains(s));
            var first=BirdNestBlock.laid(cup,s);
            assertNotNull(first);
            assertEquals(s,first.getValue(SPECIES));
            assertFalse(BirdHomes.cupAvailable(s,first));
            assertFalse(BirdHomes.cupAvailable(s,cup.setValue(HATCH,EggClock.NESTLINGS)));
            assertFalse(BirdHomes.cupAvailable(s,cup.setValue(BUILT,1)));
            assertTrue(BirdHomes.cupAvailable(s,cup.setValue(BUILT,1).setValue(SPECIES,s)));
            for(var other:expected) if(s!=other) assertNull(BirdNestBlock.laid(first,other));
        }
    }

    @Test void hollowLardersSingleDepositsAndYoungAreAlwaysProtected() {
        assertEquals(Set.of(Species.ROBIN,Species.HUMMINGBIRD,Species.WOODPECKER,Species.DUCK),
                Set.copyOf(TreeHollowBlock.SPECIES.getPossibleValues()));
        for(var held:Held.values()) {
            if(held.store()||held.find()||held.eggs()>0||held==Held.BORE)
                assertFalse(BirdHomes.cavityAvailable(held,BirdEggs.HOLE_DEFAULT),held.name());
            for(var owner:TreeHollowBlock.SPECIES.getPossibleValues())
                if(held.kept(owner)) assertFalse(BirdHomes.cavityAvailable(held,owner),held.name());
        }
        for(var held:List.of(Held.EMPTY,Held.NEST,Held.CHIPS))
            assertTrue(BirdHomes.cavityAvailable(held,BirdEggs.HOLE_DEFAULT),held.name());
    }

    @Test void aRoofCanShelterASideEntranceButASealedBoxIsRejected() {
        var p=new BlockPos(15,64,-16);
        assertTrue(BirdHomes.entrance(p,null,Set.of(p.above(),p.north(),p.north().above())::contains));
        assertTrue(BirdHomes.entrance(p,null,Set.of(p.above(),p.above(2))::contains));
        assertFalse(BirdHomes.entrance(p,null,Set.of(p.above())::contains));
        assertFalse(BirdHomes.entrance(p,Direction.EAST,Set.of(p.east())::contains));
        assertTrue(BirdHomes.entrance(p,Direction.EAST,Set.of(p.east(),p.east().below())::contains));
        assertFalse(BirdHomes.entrance(p,Direction.EAST,at->at.getX()<16));
    }

    @Test void aClaimedOrObstructedFirstChoiceDoesNotHideTheNextHome() {
        var layer=new LevelChunkSection(new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
                Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)),null);
        for(int x=0;x<3;x++) layer.setBlockState(x,3,1,Blocks.OAK_LOG.defaultBlockState());
        var seen=new ArrayList<BlockPos>();
        var found=Nests.nearLoaded(new BlockPos(0,3,1),8,1,0,s->s.is(Blocks.OAK_LOG),
                key->key==ChunkPos.pack(0,0)?new LevelChunkSection[]{layer}:null,
                pos->{seen.add(pos);return pos.getX()==2;});
        assertEquals(3,seen.size());
        assertEquals(List.of(new BlockPos(2,3,1)),found);
    }
}
