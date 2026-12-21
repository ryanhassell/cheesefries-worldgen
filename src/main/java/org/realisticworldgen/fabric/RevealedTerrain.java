package org.realisticworldgen.fabric;

import net.minecraft.world.level.material.MapColor;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.BoundedCache;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.Sediment;

/** R248. A revealed chunk's map sample, read from the planet model and the biome source rather than from blocks, since a
 *  revealed chunk has usually never been generated. Never recorded: the atlas's tiles and journal hold only what a player
 *  observed, and this answers the map on demand.
 *
 *  The same fields {@code AtlasService.observe} records, with two honest differences. Height, water, rivers, lakes, depth
 *  and every scientific field are the model's own values at the chunk's centre column, which is what the generator builds
 *  from. The map colour, which an observation takes from the surface block, is chosen from the biome, the sediment and the
 *  frost line instead (sand, stone, snow, water, vegetation), because the surface block is decided by the chunk's surface
 *  pass and no chunk is generated for a map. Depth is always known: the reveal grants the sea floor too. */
final class RevealedTerrain {
    private final PlanetChunkGenerator generator;
    private final String dimension;
    final AtlasWaterfalls waterfalls;
    /** Samples are a pure function of the planet and the chunk, so one cache serves every revealed viewer of a dimension. */
    private final BoundedCache<Long,AtlasSample> cache=new BoundedCache<>(1<<16,1<<16,sample->1);
    RevealedTerrain(PlanetChunkGenerator generator,String dimension) {
        this.generator=generator;this.dimension=dimension;
        // Constructed by the server on first request. The IO and reveal workers
        // can then annotate already recorded chunks without consulting the model.
        var model=generator.model();
        waterfalls=new AtlasWaterfalls(model.grid,model.rivers.waterfalls());
    }
    String dimension() {return dimension;}
    PlanetChunkGenerator generator() {return generator;}
    AtlasSample sample(int chunkX,int chunkZ) {
        long key=((long)chunkX<<32)^(chunkZ&0xFFFFFFFFL);
        var held=cache.get(key);
        if(held!=null) return held;
        var made=make(chunkX,chunkZ);
        cache.put(key,made);
        return made;
    }
    private AtlasSample make(int chunkX,int chunkZ) {
        var model=generator.model();var config=model.config;int sea=config.seaLevel();
        int bx=chunkX*16+8,bz=chunkZ*16+8;
        var s=model.overview(bx,bz);
        int ground=clampY(Math.floor(s.height()));
        boolean water=Double.isFinite(s.water())&&Math.floor(s.water())>Math.floor(s.height());
        int surface=water?clampY(Math.floor(s.water())):ground;
        boolean frozen=s.temperature()<=Freezing.MOVING_WATER;
        boolean river=s.river(),lake=s.lake();
        String id=biome(s,water,frozen,sea);
        int color=0xff000000|colour(id,s.sediment(),water,frozen,surface-sea).col;
        int biomeColor=biomeColor(s,water,frozen);
        int flags=(water?AtlasSample.WATER|AtlasSample.DEPTH_KNOWN:0)|(frozen?AtlasSample.SNOW:0)|(river?AtlasSample.RIVER:0)|(lake?AtlasSample.LAKE:0);
        return new AtlasSample(chunkX,chunkZ,surface,ground,color,biomeColor,id,
                (float)s.temperature(),(float)s.moisture(),(float)s.age(),(float)s.uplift(),(float)s.flow(),
                s.basin(),s.plate(),s.sediment().ordinal(),(float)s.currentX(),(float)s.currentZ(),
                s.province(),s.boundary(),flags);
    }
    /** Broad, registry-stable biomes keep a revealed preview useful without running the feature-heavy biome source. */
    private static String biome(org.realisticworldgen.planet.PlanetModel.Overview s,boolean water,boolean frozen,int sea) {
        if(water) return frozen?"minecraft:frozen_ocean":sea-s.height()>28?"minecraft:deep_ocean":"minecraft:ocean";
        if(frozen||s.temperature()<-.52) return "minecraft:snowy_plains";
        if(s.temperature()<-.18) return s.moisture()>.42?"minecraft:taiga":"minecraft:plains";
        if(s.moisture()<.18) return "minecraft:desert";
        if(s.temperature()>.48&&s.moisture()>.68) return "minecraft:jungle";
        if(s.temperature()>.42&&s.moisture()<.42) return "minecraft:savanna";
        if(s.moisture()>.56) return "minecraft:forest";
        return "minecraft:plains";
    }
    private static int biomeColor(org.realisticworldgen.planet.PlanetModel.Overview s,boolean water,boolean frozen) {
        if(water) return frozen?0xff6f91ad:0xff3f76a4;
        if(frozen) return 0xffd8e2df;
        int dry=s.temperature()>.35?0xffb5a85c:0xff91a35b;
        int wet=s.temperature()>.35?0xff3f7d3f:0xff4f7544;
        return mix(dry,wet,Math.clamp((s.moisture()-.12)/.64,0,1));
    }
    private static int mix(int a,int b,double t) {
        int r=(int)Math.round(((a>>16)&255)*(1-t)+((b>>16)&255)*t);
        int g=(int)Math.round(((a>>8)&255)*(1-t)+((b>>8)&255)*t);
        int blue=(int)Math.round((a&255)*(1-t)+(b&255)*t);
        return 0xff000000|(r<<16)|(g<<8)|blue;
    }
    private static int clampY(double y) {return (int)Math.clamp(y,AtlasSample.MIN_Y,AtlasSample.MAX_Y);}
    /** The map colour a surface of this kind shows. */
    static MapColor colour(String biome,Sediment sediment,boolean water,boolean frozen,double aboveSea) {
        if(water) return frozen?MapColor.ICE:MapColor.WATER;
        if(frozen) return MapColor.SNOW;
        String path=biome.substring(biome.indexOf(':')+1);
        if(path.contains("salt_flats")||path.contains("sabkha")) return MapColor.QUARTZ;
        if(path.contains("sulfur")) return MapColor.COLOR_YELLOW;
        if(path.contains("travertine")||path.contains("stone_forest")) return MapColor.TERRACOTTA_WHITE;
        if(path.contains("badlands")) return MapColor.TERRACOTTA_ORANGE;
        if(path.contains("desert")||path.contains("beach")||sediment==Sediment.SAND&&aboveSea<4) return MapColor.SAND;
        if(path.contains("stony")||path.contains("peaks")||path.contains("gravelly")) return MapColor.STONE;
        if(path.contains("mushroom")) return MapColor.COLOR_PURPLE;
        if(path.contains("forest")||path.contains("jungle")||path.contains("taiga")||path.contains("swamp")||path.contains("grove")) return MapColor.PLANT;
        return MapColor.GRASS;
    }
}
