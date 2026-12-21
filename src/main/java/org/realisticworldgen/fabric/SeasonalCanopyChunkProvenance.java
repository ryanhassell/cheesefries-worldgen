package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Lossless chunk-local provenance captured after decoration, before a player can place a leaf in the chunk. */
final class SeasonalCanopyChunkProvenance {
    static final int SCHEMA=2,MAX_PER_CHUNK=65_536;
    record Leaf(long position,SeasonalCanopySavedData.Leaf original,int distance,boolean persistent,boolean waterlogged,
                org.realisticworldgen.planet.SeasonalCanopyPhenology.Appearance appearance) {
        Leaf(long position,SeasonalCanopySavedData.Leaf original){this(position,original,7,false,false,org.realisticworldgen.planet.SeasonalCanopyPhenology.Appearance.ORIGINAL);}
        Leaf {if(original==null||distance<1||distance>7||appearance==null)throw new IllegalArgumentException("invalid generated leaf provenance");}
    }
    record State(int schema,long modelFingerprint,List<Leaf> leaves,int projectionCursor,Set<Long> playerEdits) {
        State(int schema,long modelFingerprint,List<Leaf> leaves){this(schema,modelFingerprint,leaves,0,Set.of());}
        State(int schema,long modelFingerprint,List<Leaf> leaves,int projectionCursor){this(schema,modelFingerprint,leaves,projectionCursor,Set.of());}
        State {
            if(schema!=SCHEMA||modelFingerprint==0||leaves==null||playerEdits==null
                    ||leaves.size()>MAX_PER_CHUNK||playerEdits.size()>MAX_PER_CHUNK)
                throw new IllegalArgumentException("invalid chunk canopy provenance");
            var copy=new ArrayList<>(leaves);copy.sort(java.util.Comparator.comparingLong(Leaf::position));
            for(int n=1;n<copy.size();n++)if(copy.get(n-1).position()==copy.get(n).position())
                throw new IllegalArgumentException("duplicate chunk canopy provenance");
            leaves=Collections.unmodifiableList(copy);
            var edits=new TreeSet<>(playerEdits);
            for(var leaf:leaves)if(edits.contains(leaf.position()))
                throw new IllegalArgumentException("player-edited leaf retains generated ownership");
            playerEdits=Collections.unmodifiableSet(edits);
            if(projectionCursor<0||projectionCursor>(leaves.isEmpty()?0:leaves.size()-1))
                throw new IllegalArgumentException("invalid chunk canopy projection cursor");
        }
    }
    private static final Codec<Leaf> LEAF_CODEC=RecordCodecBuilder.create(i->i.group(
            Codec.LONG.fieldOf("position").forGetter(Leaf::position),Codec.STRING.fieldOf("original").xmap(
                    SeasonalCanopySavedData.Leaf::valueOf,Enum::name).forGetter(Leaf::original),
            Codec.INT.fieldOf("distance").forGetter(Leaf::distance),Codec.BOOL.fieldOf("persistent").forGetter(Leaf::persistent),
            Codec.BOOL.fieldOf("waterlogged").forGetter(Leaf::waterlogged),Codec.STRING.fieldOf("appearance").xmap(
                    org.realisticworldgen.planet.SeasonalCanopyPhenology.Appearance::valueOf,Enum::name).forGetter(Leaf::appearance)).apply(i,Leaf::new));
    static final Codec<State> CODEC=RecordCodecBuilder.create(i->i.group(Codec.INT.fieldOf("schema").forGetter(State::schema),
            Codec.LONG.fieldOf("model_fingerprint").forGetter(State::modelFingerprint),
            LEAF_CODEC.listOf().fieldOf("leaves").forGetter(State::leaves),
            Codec.INT.optionalFieldOf("projection_cursor",0).forGetter(State::projectionCursor),
            Codec.LONG.listOf().optionalFieldOf("player_edits",List.of()).xmap(Set::copyOf,edits->List.copyOf(edits))
                    .forGetter(State::playerEdits)).apply(i,State::new));
    private SeasonalCanopyChunkProvenance() {}

    static State capture(ChunkAccess chunk,long modelFingerprint) {
        if(chunk==null||modelFingerprint==0)throw new IllegalArgumentException("missing chunk canopy capture input");
        var leaves=new ArrayList<Leaf>();var pos=new BlockPos.MutableBlockPos();var cp=chunk.getPos();
        for(int y=chunk.getMinY();y<chunk.getMaxY();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            int wx=cp.getMinBlockX()+x,wz=cp.getMinBlockZ()+z;var kind=kind(chunk.getBlockState(pos.set(wx,y,wz)));
            if(kind!=null) {
                if(leaves.size()==MAX_PER_CHUNK)throw new IllegalStateException("chunk canopy provenance exceeds lossless bound");
                leaves.add(leaf(pos.asLong(),chunk.getBlockState(pos)));
            }
        }
        return new State(SCHEMA,modelFingerprint,leaves);
    }

    static SeasonalCanopySavedData.Leaf kind(BlockState state) {
        if(state.is(Blocks.OAK_LEAVES))return SeasonalCanopySavedData.Leaf.OAK;
        if(state.is(Blocks.BIRCH_LEAVES))return SeasonalCanopySavedData.Leaf.BIRCH;
        if(state.is(Blocks.DARK_OAK_LEAVES))return SeasonalCanopySavedData.Leaf.DARK_OAK;
        if(state.is(Blocks.RED_POPLAR_LEAVES))return SeasonalCanopySavedData.Leaf.RED_POPLAR;
        if(state.is(Blocks.ORANGE_POPLAR_LEAVES))return SeasonalCanopySavedData.Leaf.ORANGE_POPLAR;
        if(state.is(Blocks.YELLOW_POPLAR_LEAVES))return SeasonalCanopySavedData.Leaf.YELLOW_POPLAR;
        return null;
    }
    static Leaf leaf(long position,BlockState state) {
        var kind=kind(state);if(kind==null)return null;
        return new Leaf(position,kind,state.getValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE),
                state.getValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT),
                state.getValue(net.minecraft.world.level.block.LeavesBlock.WATERLOGGED),
                org.realisticworldgen.planet.SeasonalCanopyPhenology.Appearance.ORIGINAL);
    }

    // State sorts signed packed positions and rejects duplicates at construction.
    static boolean owned(State state,long position) {
        if(state==null)return false;
        var leaves=state.leaves();
        int low=0,high=leaves.size()-1;
        while(low<=high) {
            int middle=(low+high)>>>1;
            long found=leaves.get(middle).position();
            if(found<position)low=middle+1;
            else if(found>position)high=middle-1;
            else return true;
        }
        return false;
    }

    static State playerEdit(State state,long position) {
        if(!owned(state,position))return state;
        var leaves=state.leaves().stream().filter(leaf->leaf.position()!=position).toList();
        var edits=new TreeSet<>(state.playerEdits());edits.add(position);
        int cursor=leaves.isEmpty()?0:Math.min(state.projectionCursor(),leaves.size()-1);
        return new State(SCHEMA,state.modelFingerprint(),leaves,cursor,edits);
    }
}
