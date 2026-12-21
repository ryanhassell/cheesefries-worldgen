package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.Heights;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Printed on the map worker. The unprinted paper never uses the world seed. */
final class AtlasInk {
    static final Identifier SYMBOLS=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/gui/atlas_symbols.png");
    static final Identifier SPECIAL=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/gui/atlas_biomes.png");
    static final int PAPER=0xffebce91;
    private static final int PEAK=1,HILL=2,FIR=3,GROVE=4,MARSH=5,SAND=6,WATER=7,FIELD=8,SNOW=9;
    // Plain water already implies wetness. Its explicit wet bit selects clear ink with the same ripple sprite.
    static final byte CLEAR_RIVER=WATER|64;
    private final int[] sprites,special,fields,banks,wayfinders;
    static final Identifier FIELDS=asset("atlas_fields"),CASCADES=asset("atlas_cascades"),WILDLANDS=asset("atlas_wildlands"),LANDFORMS=asset("atlas_landforms");
    static final int FALLS=17,PLAINS=41;
    static final Identifier GRASSES=asset("atlas_plains");
    private final AtlasPress press;

    AtlasInk(ResourceManager resources) {
        press=new AtlasPress(read(resources,CASCADES,128),read(resources,WILDLANDS,128),read(resources,LANDFORMS,128),
                read(resources,asset("atlas_variants"),128,32),read(resources,GRASSES,48));
        sprites=read(resources,SYMBOLS,112);
        special=read(resources,SPECIAL,112);
        fields=read(resources,FIELDS,64);
        banks=read(resources,asset("atlas_banks"),64);
        wayfinders=read(resources,asset("atlas_wayfinders"),64);
    }
    private static Identifier asset(String name) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/gui/"+name+".png");
    }

    private static int[] read(ResourceManager resources,Identifier asset,int width) {
        return read(resources,asset,width,16);
    }

    private static int[] read(ResourceManager resources,Identifier asset,int width,int height) {
        int[] strip=null;
        try(var stream=resources.open(asset);var img=NativeImage.read(stream)) {
            if(img.getWidth()==width&&img.getHeight()==height) strip=img.getPixels();
        } catch(IOException e) {
            RealisticWorldgen.LOGGER.warn("Atlas symbols unavailable",e);
        }
        return strip;
    }

    // Rotate the source in page pixels. Rotating a GUI quad would draw slanted subpixels
    // at non-cardinal headings. Sample only the first cell, even at its diagonal corners.
    static int headingInk(int[] sheet,int x,int y,double cos,double sin) {
        int u=(int)Math.floor(8+(x+.5)*cos+(y+.5)*sin);
        int v=(int)Math.floor(8+(y+.5)*cos-(x+.5)*sin);
        return u>=0&&u<16&&v>=0&&v<16?sheet[v*64+u]:0;
    }
    void heading(GuiGraphicsExtractor g,int cx,int cy,double yaw) {
        if(wayfinders==null) return;
        double cos=-Math.cos(yaw),sin=-Math.sin(yaw);
        for(int y=-11;y<11;y++) {
            int start=-11,last=0;
            for(int x=-11;x<=11;x++) {
                int color=x==11?0:headingInk(wayfinders,x,y,cos,sin);
                if(color==last) continue;
                if((last>>>24)!=0) g.fill(cx+start,cy+y,cx+x,cy+y+1,last);
                last=color;
                start=x;
            }
        }
    }

    private static byte grassland(AtlasSample s) {
        return switch(s.biome()) {
            case "minecraft:plains","minecraft:sunflower_plains" -> (byte)(s.has(AtlasSample.SNOW)?SNOW:PLAINS);
            default -> FIELD;
        };
    }

    static byte kind(AtlasSample s,int sea) {
        String b=s.biome();
        boolean wet=s.has(AtlasSample.WATER|AtlasSample.RIVER|AtlasSample.LAKE);
        if(b.startsWith("realistic_worldgen:")) {
            int symbol=switch(b.substring(b.indexOf(':')+1)) {
                case "volcano","caldera","mud_volcanoes","malpais","obsidian_flow" -> 10;
                case "geyser_basins","hot_springs","travertine_terraces","hydrothermal_vents" -> 11;
                case "oasis","lomas" -> 12;
                case "tower_karst","drowned_tower_karst","stone_forest","slot_canyon","yardangs","tiankeng" -> 13;
                case "ice_shelf","glacier","glacial_flour_lakes" -> 14;
                case "heather_moor","fynbos","paramo","gale_steppe" -> 15;
                case "hyperarid_desert","stony_desert","dry_valleys","gypsum_dunes" -> 16;
                case "blue_hole","brine_pool" -> 18;
                case "bioluminescent_bay" -> 19;
                case "kelp_forest" -> 20;
                case "blackwater_river","muddy_river" -> 21;
                case "bubble_lakes","natron_lakes","limnic_gas","soda_lakes","crater_lake" -> 22;
                case "meltwater_river" -> 23;
                case "tufa_river" -> 24;
                case "cascade_gorge" -> 33;
                case "rainbow_mountains" -> 34;
                case "tepui_wall","tepui_summit","tepui_talus" -> 35;
                case "salt_flats","salar","sabkha","sulfur_flats" -> 36;
                case "patterned_ground","thermokarst" -> 37;
                case "peat_bog","prairie_potholes" -> 38;
                case "block_field" -> 39;
                case "inland_delta" -> 40;
                default -> 0;
            };
            if(symbol!=0) return (byte)(symbol|(wet?64:0));
        }
        if(wet) return WATER;
        if(b.startsWith("minecraft:")) {
            byte icon=switch(b.substring(10)) {
                case "badlands","wooded_badlands","eroded_badlands" -> 25;
                case "savanna","savanna_plateau","windswept_savanna" -> 26;
                case "jungle","sparse_jungle" -> 27;
                case "mangrove_swamp" -> 28;
                case "birch_forest","old_growth_birch_forest" -> 29;
                case "cherry_grove" -> 30;
                case "mushroom_fields" -> 31;
                case "bamboo_jungle" -> 32;
                case "windswept_gravelly_hills","stony_shore" -> 39;
                case "ice_spikes" -> 14;
                case "snowy_slopes","frozen_peaks","jagged_peaks","stony_peaks" -> PEAK;
                case "grove","snowy_taiga","old_growth_pine_taiga","old_growth_spruce_taiga" -> FIR;
                case "wooded_badlands_plateau","windswept_hills" -> HILL;
                case "meadow","plains","sunflower_plains" -> grassland(s);
                case "pale_garden" -> GROVE;
                default -> 0;
            };
            if(icon!=0) return icon;
        }
        if(s.height()>sea+88||b.contains("peak")||b.contains("mountain")) return PEAK;
        if(b.contains("swamp")||b.contains("bog")||b.contains("marsh")||b.contains("mangrove")) return MARSH;
        if(b.contains("desert")||b.contains("badlands")||b.contains("dune")||b.contains("beach")) return SAND;
        if(b.contains("taiga")||b.contains("spruce")||b.contains("pine_")||b.contains("boreal")) return FIR;
        if(b.contains("forest")||b.contains("grove")||b.contains("jungle")||b.contains("woodland")) return GROVE;
        if(s.has(AtlasSample.SNOW)||b.contains("snow")||b.contains("ice_")) return SNOW;
        if(s.height()>sea+38||b.contains("hill")||b.contains("plateau")) return HILL;
        return FIELD;
    }

    // More precise shorelines live only for this opening. Client chunks
    // never leave the render thread. Never query an unsurveyed chunk, force
    // a load, ask for a hidden layer, or treat a missing chunk as dry land.
    private final Map<Long,Long> shoreCache=new HashMap<>();
    private static long key(AtlasSample s) {
        return ((long)s.chunkX()<<32)^(s.chunkZ()&0xffffffffL);
    }
    Map<Long,Long> shores(ClientLevel world,MapRaster.Camera c,MapRaster.Scene scene) {
        if(c.level()!=0||c.span()>512||world==null) return Map.of();
        if(shoreCache.size()>4096) shoreCache.clear();
        var visible=new HashMap<Long,Long>();
        var pos=new BlockPos.MutableBlockPos();
        double limit=c.span()*.5+8;
        for(var cell:scene.points()) {
            var s=cell.sample();
            int x=s.chunkX()*16,z=s.chunkZ()*16;
            if(Math.abs(WrappedMap.offset(c,x+8-c.centerX()))>limit
                    ||Math.abs(WrappedMap.offset(c,z+8-c.centerZ()))>limit) continue;
            long id=key(s);
            Long bits=shoreCache.get(id);
            if(bits==null) {
                var chunk=world.getChunkSource().getChunk(s.chunkX(),s.chunkZ(),ChunkStatus.FULL,false);
                if(chunk==null) continue;
                long water=0;
                for(int j=0;j<8;j++) for(int i=0;i<8;i++) {
                    int u=i*2+1,v=j*2+1;
                    int y=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,u,v);
                    var state=chunk.getBlockState(pos.set(x+u,y,z+v));
                    if(state.getFluidState().is(FluidTags.WATER)) water|=1L<<(j*8+i);
                }
                bits=water;
                shoreCache.put(id,bits);
            }
            visible.put(id,bits);
        }
        return visible;
    }

    // Paint precisely the sample footprint used by the cursor. An incomplete coarse cell
    // only describes its one measured chunk, even where the page wraps at the date line.
    static byte[] survey(int n,MapRaster.Camera c,MapRaster.Scene scene) {
        return survey(n,c,scene,Map.of());
    }
    static byte[] survey(int n,MapRaster.Camera c,MapRaster.Scene scene,Map<Long,Long> shores) {
        byte[] mask=new byte[n*n];
        int step=1<<c.level(),half=(c.side()+31)/32;
        double scale=n/c.span();
        boolean wrap=c.surface().latitudeLongitude()&&c.surface().wrapsX()&&c.surface().wrapsZ();
        for(var cell:scene.points()) {
            var s=cell.sample();
            // A coarse cell's representative biome cannot describe the whole reach.
            byte water=c.level()==0&&s.biome().equals("realistic_worldgen:clear_river")?CLEAR_RIVER:WATER;
            int stride=cell.explored()==(long)step*step?step:1;
            int x=(Math.floorDiv(s.chunkX()+half,stride)*stride-half)*16;
            int z=(Math.floorDiv(s.chunkZ()+half,stride)*stride-half)*16;
            double u=WrappedMap.offset(c,x-c.centerX()),v=WrappedMap.offset(c,z-c.centerZ());
            int span=16*stride;
            int nx=wrap&&u+span>c.side()*.5?2:1,nz=wrap&&v+span>c.side()*.5?2:1;
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                double left=n*.5+(u-i*c.side())*scale,top=n*.5+(v-j*c.side())*scale;
                int l=Math.max(0,(int)Math.ceil(left-.5)),r=Math.min(n,(int)Math.ceil(left+span*scale-.5));
                int t=Math.max(0,(int)Math.ceil(top-.5)),b=Math.min(n,(int)Math.ceil(top+span*scale-.5));
                if(l>=r||t>=b) continue;
                byte k=kind(s,c.sea());
                Long bits=c.level()==0&&!shores.isEmpty()?shores.get(key(s)):null;
                if(bits==null) {
                    byte fill=k==WATER?water:k;
                    for(int row=t;row<b;row++) Arrays.fill(mask,row*n+l,row*n+r,fill);
                } else {
                    byte dry=k==WATER?grassland(s):(byte)(k&63);
                    byte wet=dry>=10&&dry!=PLAINS?(byte)(dry|64):water;
                    for(int row=t;row<b;row++) {
                        int sampleRow=Math.clamp((int)((row+.5-top)/(2*scale)),0,7);
                        for(int col=l;col<r;col++) {
                            int a=Math.clamp((int)((col+.5-left)/(2*scale)),0,7);
                            mask[row*n+col]=(bits&(1L<<(sampleRow*8+a)))==0?dry:wet;
                        }
                    }
                }
            }
        }
        return mask;
    }

    int[] render(int n,MapRaster.Camera c,MapRaster.Scene scene,int[] reuse,Map<Long,Long> shores) {
        int[] out=reuse!=null&&reuse.length==n*n?reuse:new int[n*n];
        press.print(n,c,survey(n,c,scene,shores),out,sprites,special,fields,banks,!shores.isEmpty(),scene.markers(),scene.points());
        return out;
    }
}
