package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** THE BLOCKS OF ONE LADDER (MU-1): block, cut, slab and stairs at every stage, each with a waxed twin. Building the set makes the
 *  blocks and fills the next-stage table the block classes read; it registers nothing. The registry calls are a table
 *  ({@link #registrations()}) that a {@link Sink} carries out, so a test can read the table and the game's sink makes the calls.
 *
 *  <p>Slabs, stairs and waxed twins need no tile of their own: a model uses its stage's block and cut tile. */
public final class AgeingSet<T extends Enum<T>> {
    private static final Map<Block,Block> NEXT=Collections.synchronizedMap(new IdentityHashMap<>());
    /** The next stage of an ageing block of ours, or empty at the last stage and for any other block. */
    public static Optional<Block> nextBlock(Block block) {return Optional.ofNullable(NEXT.get(block));}

    /** Fresh properties for one block; the set adds the id. Called once per block, so it may not return a shared instance. */
    @FunctionalInterface public interface PropertiesFactory {BlockBehaviour.Properties make(int stage,AgeShape shape,boolean waxed);}
    public record Entry(String name,AgeShape shape,int stage,boolean waxed,Block block) {
        public Identifier id() {return AgeingSet.id(name);}
    }
    public enum Kind {BLOCK,ITEM,NEXT_STAGE,WAXABLE}
    /** One registry call. {@code other} is the second block of a NEXT_STAGE or WAXABLE call. */
    public record Registration(Kind kind,Identifier id,Block block,Block other) {}
    public interface Sink {
        void block(Identifier id,Block block);
        void item(Identifier id,Block block);
        void nextStage(Block from,Block to);
        void waxable(Block unwaxed,Block waxed);
    }

    private final AgeingMetal<T> metal;
    private final List<Entry> entries=new ArrayList<>();
    private AgeingSet(AgeingMetal<T> metal) {this.metal=metal;}
    static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static <T extends Enum<T>> AgeingSet<T> build(AgeingMetal<T> metal,PropertiesFactory props) {
        var set=new AgeingSet<>(metal);
        int count=metal.stageCount();
        for(int s=0;s<count;s++) for(boolean waxed:new boolean[]{false,true}) {
            set.make(s,AgeShape.BLOCK,waxed,props,null);
            Block cut=set.make(s,AgeShape.CUT,waxed,props,null);
            set.make(s,AgeShape.SLAB,waxed,props,null);
            set.make(s,AgeShape.STAIRS,waxed,props,cut);
        }
        for(var shape:AgeShape.values()) for(int s=0;s<count-1;s++) NEXT.put(set.block(s,shape,false),set.block(s+1,shape,false));
        return set;
    }

    private Block make(int stage,AgeShape shape,boolean waxed,PropertiesFactory props,Block cut) {
        String name=metal.blockName(stage,shape,waxed);
        var p=props.make(stage,shape,waxed).setId(ResourceKey.create(Registries.BLOCK,id(name)));
        T age=metal.stages()[stage];
        Block b=switch(shape) {
            case BLOCK,CUT->waxed?new Block(p):new AgeingFullBlock<>(metal,age,p);
            case SLAB->waxed?new SlabBlock(p):new AgeingSlabBlock<>(metal,age,p);
            case STAIRS->waxed?new PlainStairBlock(cut.defaultBlockState(),p):new AgeingStairBlock<>(metal,age,cut.defaultBlockState(),p);
        };
        entries.add(new Entry(name,shape,stage,waxed,b));
        return b;
    }

    public AgeingMetal<T> metal() {return metal;}
    public List<Entry> entries() {return Collections.unmodifiableList(entries);}
    public Block block(int stage,AgeShape shape,boolean waxed) {
        for(var e:entries) if(e.stage==stage&&e.shape==shape&&e.waxed==waxed) return e.block;
        throw new IllegalArgumentException(metal.name()+" has no "+shape+" at stage "+stage);
    }

    /** Every registry call this set needs, in order: blocks and items first, then the stage and wax transitions. */
    public List<Registration> registrations() {
        var out=new ArrayList<Registration>();
        for(var e:entries) {out.add(new Registration(Kind.BLOCK,e.id(),e.block,null));out.add(new Registration(Kind.ITEM,e.id(),e.block,null));}
        for(var shape:AgeShape.values()) for(int s=0;s<metal.stageCount()-1;s++) {
            Block from=block(s,shape,false),to=block(s+1,shape,false);
            out.add(new Registration(Kind.NEXT_STAGE,id(metal.blockName(s,shape,false)),from,to));
        }
        for(var e:entries) if(!e.waxed) out.add(new Registration(Kind.WAXABLE,e.id(),e.block,block(e.stage,e.shape,true)));
        return out;
    }

    /** Blocks and items: safe for the in-memory test bootstrap. */
    public void registerContent(Sink sink) {
        for(var r:registrations()) switch(r.kind) {case BLOCK->sink.block(r.id,r.block);case ITEM->sink.item(r.id,r.block);default->{}}
    }
    /** The stage and wax maps. Vanilla's are immutable until Fabric's mixin opens them, so this belongs to the mod initializer and no test calls it. */
    public void registerTransitions(Sink sink) {
        for(var r:registrations()) switch(r.kind) {case NEXT_STAGE->sink.nextStage(r.block,r.other);case WAXABLE->sink.waxable(r.block,r.other);default->{}}
    }
}
