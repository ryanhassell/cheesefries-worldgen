package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.GaleSteppe;
import org.realisticworldgen.planet.PlanetModel;

/** Redistribute the visible seasonal cover only. The physical cell pack remains the melt and runoff authority. */
enum GaleSteppeSnow {
    OPEN, CREST, LEE;

    private static final ResourceKey<Biome> STEPPE=ResourceKey.create(Registries.BIOME,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"gale_steppe"));

    static GaleSteppeSnow at(ServerLevel level,PlanetModel model,BlockPos pos) {
        int x=pos.getX(),z=pos.getZ();
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null||pos.getY()<=chunk.getMinY())return OPEN;
        int y=pos.getY()-1;
        boolean surface=chunk.getBiome(x,y,z).is(STEPPE);
        // A raised sand cap can cross the biome's vertical edge. Only a confirmed
        // crest may use the biome inside the pile, two blocks beneath its top.
        if(!surface&&(y-2<chunk.getMinY()||!chunk.getBlockState(pos.below()).is(Blocks.SAND)
                ||!chunk.getBiome(x,y-2,z).is(STEPPE)))return OPEN;
        var cache=model.derived(Relief.class);
        if(cache==null)cache=model.derive(Relief.class,new Relief(GaleSteppe.of(model)::blowoutsIn));
        return cache.at(x,z).supported(chunk,pos.below(),surface);
    }

    // Check the live substrate, never cache blocks. Generation replaces the original top
    // with sand too, so a two-block ridge has at least three contiguous sand blocks.
    GaleSteppeSnow supported(BlockGetter chunk,BlockPos ground,boolean surfaceSteppe) {
        if(this==OPEN||this==LEE&&!surfaceSteppe)return OPEN;
        var surface=chunk.getBlockState(ground);
        if(this==CREST)return surface.is(Blocks.SAND)&&chunk.getBlockState(ground.below()).is(Blocks.SAND)
                &&chunk.getBlockState(ground.below(2)).is(Blocks.SAND)?CREST:OPEN;
        return surface.is(Blocks.GRASS_BLOCK)||surface.is(Blocks.DIRT)||surface.is(Blocks.COARSE_DIRT)
                ||surface.is(Blocks.PODZOL)||surface.is(Blocks.GRAVEL)||surface.is(Blocks.SAND)?LEE:OPEN;
    }

    int target(int natural,int existing,int maximum,boolean firstPacket) {
        if(natural<=0||this==OPEN)return natural;
        // Let an old column recede one layer at a time. A physical thaw may still be faster for powder.
        if(this==CREST)return Math.min(natural,Math.max(0,existing-1));
        // A drift needs snow already in the field. Keep an earned layer on reload, but
        // never use the pre-send recent-cell shortcut to grow the extra layer.
        if(firstPacket&&existing<=natural)return natural;
        return Math.min(maximum,natural+1);
    }

    static GaleSteppeSnow classify(List<GaleSteppe.Blowout> sites,int x,int z) {
        double bx=x+.5,bz=z+.5,heap=0,lee=0;
        for(var site:sites) {
            double dx=bx-site.x(),dz=bz-site.z();
            if(dx*dx+dz*dz>site.reach()*site.reach())continue;
            heap=Math.max(heap,site.lunetteAt(bx,bz));
            lee=Math.max(lee,site.lee(bx,bz));
        }
        // Same rounded heap as GaleSteppeBlocks. Keep the shoulders and the weak outer lee unchanged.
        if(Math.round(heap)>=2&&lee==0)return CREST;
        return Math.round(heap)==0&&lee>=.5?LEE:OPEN;
    }

    /** Cache only immutable model geometry. Compute one requested column at a time, never scan neighbouring chunks. */
    static final class Relief {
        private record Tile(List<GaleSteppe.Blowout> sites,GaleSteppeSnow[] cells) {}
        interface Sites { List<GaleSteppe.Blowout> in(int minX,int minZ,int maxX,int maxZ); }
        private final Sites source;
        private static final int LIMIT=64;
        private final Long2ObjectLinkedOpenHashMap<Tile> tiles=new Long2ObjectLinkedOpenHashMap<>(LIMIT);
        Relief(Sites source){this.source=source;}
        synchronized GaleSteppeSnow at(int x,int z) {
            int minX=x&~15,minZ=z&~15;
            long key=BlockPos.asLong(minX,0,minZ);
            Tile tile=tiles.getAndMoveToLast(key);
            if(tile==null) {
                int span=GaleSteppe.SITE_CELL,pad=200; // match the generator's search on both sides of negative coordinates
                var sites=source.in(Math.floorDiv(minX-pad,span),Math.floorDiv(minZ-pad,span),
                        Math.floorDiv(minX+16+pad,span),Math.floorDiv(minZ+16+pad,span));
                tile=new Tile(sites,sites.isEmpty()?null:new GaleSteppeSnow[256]);
                if(tiles.size()==LIMIT)tiles.removeFirst();
                tiles.put(key,tile);
            }
            if(tile.cells==null)return OPEN;
            int i=(x&15)+16*(z&15);
            if(tile.cells[i]==null)tile.cells[i]=classify(tile.sites,x,z);
            return tile.cells[i];
        }
    }
}
