package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.ArrayList;
import java.util.List;

/** THE SLAB, STAIRS AND WALL HELPER (MU-1): the three shapes of a base block that does not age (the first shape sets on main).
 *  Each copies the base block's properties (strength, tool rule, sound, colour), so it behaves as the rock it is cut from.
 *  A wall is for stone sets only. The files come from {@link ShapeAssets#files}; none needs a new tile.
 *
 *  <p>Building makes the blocks and registers nothing: {@link AgeingRegistry} carries the table out through a sink. */
public final class ShapeSet {
    public final String base;
    public final Block baseBlock;
    public final SlabBlock slab;
    public final PlainStairBlock stairs;
    /** Null unless the set was built with a wall. */
    public final WallBlock wall;

    private ShapeSet(String base,Block baseBlock,SlabBlock slab,PlainStairBlock stairs,WallBlock wall) {
        this.base=base;this.baseBlock=baseBlock;this.slab=slab;this.stairs=stairs;this.wall=wall;
    }

    private static BlockBehaviour.Properties props(Block baseBlock,String name) {
        return BlockBehaviour.Properties.ofFullCopy(baseBlock).setId(ResourceKey.create(Registries.BLOCK,AgeingSet.id(name)));
    }

    /** @param base the base block's name in ids, such as {@code polished_jaspilite}; the shapes are {@code base_slab}, {@code base_stairs}, {@code base_wall} */
    public static ShapeSet build(String base,Block baseBlock,boolean withWall) {
        return new ShapeSet(base,baseBlock,
                new SlabBlock(props(baseBlock,base+"_slab")),
                new PlainStairBlock(baseBlock.defaultBlockState(),props(baseBlock,base+"_stairs")),
                withWall?new WallBlock(props(baseBlock,base+"_wall")):null);
    }

    /** The shapes in registration order, with their names. */
    public List<AgeingSet.Registration> registrations() {
        var out=new ArrayList<AgeingSet.Registration>();
        add(out,base+"_slab",slab);add(out,base+"_stairs",stairs);
        if(wall!=null) add(out,base+"_wall",wall);
        return out;
    }
    private static void add(List<AgeingSet.Registration> out,String name,Block b) {
        Identifier id=AgeingSet.id(name);
        out.add(new AgeingSet.Registration(AgeingSet.Kind.BLOCK,id,b,null));
        out.add(new AgeingSet.Registration(AgeingSet.Kind.ITEM,id,b,null));
    }
    public void registerContent(AgeingSet.Sink sink) {
        for(var r:registrations()) {if(r.kind()==AgeingSet.Kind.BLOCK) sink.block(r.id(),r.block());else sink.item(r.id(),r.block());}
    }

    /** The files this set needs: {@code texture} is the base block's tile id, {@code baseModel} its block model id. */
    public java.util.Map<String,com.google.gson.JsonObject> files(String texture,String baseModel) {
        return ShapeAssets.files(org.realisticworldgen.fabric.RealisticWorldgen.ID,base,texture,wall!=null,baseModel);
    }
}
