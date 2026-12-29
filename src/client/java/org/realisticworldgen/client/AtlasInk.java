package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtlasWater;
import org.realisticworldgen.fabric.Heights;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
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
    // Bit 7 only affects the fill. Leave measured wetness and the six-bit biome glyph intact.
    static final int FROZEN=128;
    private final int[] sprites,special,fields,banks,wayfinders;
    static final Identifier FIELDS=asset("atlas_fields"),CASCADES=asset("atlas_cascades"),WILDLANDS=asset("atlas_wildlands"),LANDFORMS=asset("atlas_landforms");
    static final int FALLS=17,PLAINS=41;
    static final Identifier GRASSES=asset("atlas_plains");
    private final AtlasPress press;

    // Read the strips during resource preparation. Only their read-only pixels
    // are shared. Each screen's worker still owns its press and scratch buffers.
    record Sheets(int[] cascades,int[] wildlands,int[] landforms,int[] variants,int[] grasses,
                  int[] sprites,int[] special,int[] fields,int[] banks,int[] wayfinders,int[] oreSeals,int[] paw) {
        static Sheets load(ResourceManager resources) {
            return new Sheets(read(resources,CASCADES,128),read(resources,WILDLANDS,128),read(resources,LANDFORMS,128),
                    read(resources,asset("atlas_variants"),128,32),read(resources,GRASSES,48),
                    read(resources,SYMBOLS,112),read(resources,SPECIAL,112),read(resources,FIELDS,64),
                    read(resources,asset("atlas_banks"),64),read(resources,asset("atlas_wayfinders"),64),
                    read(resources,asset("atlas_oreseals"),72,24),read(resources,asset("atlas_paw"),16));
        }
    }

    static final class Library extends SimplePreparableReloadListener<Sheets> {
        private Sheets current;

        @Override protected Sheets prepare(ResourceManager resources,ProfilerFiller profiler) {
            return Sheets.load(resources);
        }
        @Override protected void apply(Sheets sheets,ResourceManager resources,ProfilerFiller profiler) {
            current=sheets;
            // The same Font instance can acquire different glyphs on a resource reload.
            AtlasLettering.WIDTHS.clear();
        }
        Sheets get(ResourceManager resources) {
            // Fallback for clients opening before the first reload callback.
            if(current==null) current=Sheets.load(resources);
            return current;
        }
    }
    static final Library LIBRARY=new Library();

    AtlasInk(ResourceManager resources) {
        var sheets=LIBRARY.get(resources);
        press=new AtlasPress(sheets.cascades,sheets.wildlands,sheets.landforms,sheets.variants,sheets.grasses);
        sprites=sheets.sprites;
        special=sheets.special;
        fields=sheets.fields;
        banks=sheets.banks;
        wayfinders=sheets.wayfinders;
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

    // These features keep their glyph over water. A land biome can share the
    // same artwork (e.g. stony shore and block field) without sharing this rule.
    private static int feature(String b) {
        if(b.startsWith("realistic_worldgen:")) {
            return switch(b.substring(b.indexOf(':')+1)) {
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
        }
        return 0;
    }

    static byte kind(AtlasSample s,int sea) {
        return kind(s,sea,feature(s.biome()));
    }

    private static byte kind(AtlasSample s,int sea,int symbol) {
        boolean wet=s.has(AtlasSample.WATER|AtlasSample.RIVER|AtlasSample.LAKE);
        if(symbol!=0) return (byte)(symbol|(wet?64:0));
        return wet?WATER:land(s,s.height()-sea,s.has(AtlasSample.SNOW));
    }

    private static byte land(AtlasSample s,int rise,boolean snow) {
        String b=s.biome();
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
                case "meadow" -> FIELD;
                case "plains","sunflower_plains" -> (byte)(snow?SNOW:PLAINS);
                case "pale_garden" -> GROVE;
                default -> 0;
            };
            if(icon!=0) return icon;
        }
        if(rise>88||b.contains("peak")||b.contains("mountain")) return PEAK;
        if(b.contains("swamp")||b.contains("bog")||b.contains("marsh")||b.contains("mangrove")) return MARSH;
        if(b.contains("desert")||b.contains("badlands")||b.contains("dune")||b.contains("beach")) return SAND;
        if(b.contains("taiga")||b.contains("spruce")||b.contains("pine_")||b.contains("boreal")) return FIR;
        if(b.contains("forest")||b.contains("grove")||b.contains("jungle")||b.contains("woodland")) return GROVE;
        if(snow||b.contains("snow")||b.contains("ice_")) return SNOW;
        if(rise>38||b.contains("hill")||b.contains("plateau")) return HILL;
        return FIELD;
    }

    // Called only by the bounded client tick, never from the map worker.
    static AtlasShores.Mask shoreWater(ClientLevel world,int chunkX,int chunkZ) {
        var chunk=world.getChunkSource().getChunk(chunkX,chunkZ,ChunkStatus.FULL,false);
        if(chunk==null) return null;
        var pos=new BlockPos.MutableBlockPos();
        long water=0,ice=0;
        for(int j=0;j<8;j++) for(int i=0;i<8;i++) {
            int u=i*2+1,v=j*2+1;
            int y=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,u,v);
            var state=chunk.getBlockState(pos.set(chunkX*16+u,y,chunkZ*16+v));
            long bit=1L<<(j*8+i);
            if(state.getFluidState().is(FluidTags.WATER)) water|=bit;
            else if(AtlasWater.isFrozen(chunk,pos,state)) {water|=bit;ice|=bit;}
        }
        return new AtlasShores.Mask(water,ice);
    }

    // Use the same pixel centres as MapRaster.unproject. Projecting each
    // chunk's two edges independently can round a shared half-pixel in
    // opposite directions, leaving a row of unexplored paper through water.
    private static int[] blocks(int n,double center,double span) {
        int[] axis=new int[n];
        for(int i=0;i<n;i++) axis[i]=(int)Math.floor(center+((i+.5)/n-.5)*span);
        return axis;
    }

    private static int first(int[] axis,int block) {
        int lo=0,hi=axis.length;
        while(lo<hi) {
            int mid=(lo+hi)>>>1;
            if(axis[mid]<block) lo=mid+1;
            else hi=mid;
        }
        return lo;
    }

    // Paint precisely the sample footprint used by the cursor. An incomplete coarse cell
    // only describes its one measured chunk, even where the page wraps at the date line.
    static byte[] survey(int n,MapRaster.Camera c,MapRaster.Scene scene) {
        return survey(n,c,scene,Map.of());
    }
    static byte[] survey(int n,MapRaster.Camera c,MapRaster.Scene scene,Map<Long,AtlasShores.Mask> shores) {
        byte[] mask=new byte[n*n];
        int step=1<<c.level(),half=(c.side()+31)/32;
        int[] columns=blocks(n,c.centerX(),c.span()),rows=blocks(n,c.centerZ(),c.span());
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
            // A custom side can end halfway through a chunk or a granted coarse cell.
            // Clip in canonical space but keep the local 8x8 mask anchored to the full chunk.
            int edge=c.side()/2;
            int west=Math.max(0,-edge-x),east=Math.min(span,edge-x);
            int north=Math.max(0,-edge-z),south=Math.min(span,edge-z);
            int nx=wrap&&u+span>c.side()*.5?2:1,nz=wrap&&v+span>c.side()*.5?2:1;
            // Keep the axes monotone across a seam by moving the chunk copy.
            if(wrap) {
                x=(int)Math.round(c.centerX()+u);
                z=(int)Math.round(c.centerZ()+v);
            }
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                int left=x-i*c.side(),top=z-j*c.side();
                int l=first(columns,left+west),r=first(columns,left+east);
                int t=first(rows,top+north),b=first(rows,top+south);
                if(l>=r||t>=b) continue;
                int symbol=feature(s.biome());
                byte k=kind(s,c.sea(),symbol);
                AtlasShores.Mask bits=c.level()==0&&!shores.isEmpty()?shores.get(AtlasShores.key(s)):null;
                if(bits==null) {
                    byte fill=k==WATER?water:k;
                    if(AtlasPress.wet(fill)&&s.has(AtlasSample.SNOW)) fill|=FROZEN;
                    for(int row=t;row<b;row++) Arrays.fill(mask,row*n+l,row*n+r,fill);
                } else {
                    // A river or lake can share a chunk with a measured dry bank. On a wet
                    // survey SNOW describes ice, and a submerged centre gives no land height.
                    byte dry=(byte)(k&63);
                    if(k==WATER&&bits.wet()!=-1L)
                        dry=land(s,s.has(AtlasSample.WATER)?0:s.height()-c.sea(),false);
                    byte wet=symbol==0?water:(byte)(symbol|64);
                    for(int row=t;row<b;row++) {
                        int sampleRow=(rows[row]-top)>>1;
                        for(int col=l;col<r;col++) {
                            int a=(columns[col]-left)>>1;
                            long bit=1L<<(sampleRow*8+a);
                            mask[row*n+col]=(bits.wet()&bit)==0?dry:(bits.ice()&bit)==0?wet:(byte)(wet|FROZEN);
                        }
                    }
                }
            }
        }
        return mask;
    }

    int[] render(int n,MapRaster.Camera c,MapRaster.Scene scene,int[] reuse,Map<Long,AtlasShores.Mask> shores) {
        return render(n,c,scene,reuse,shores,null);
    }

    int[] render(int n,MapRaster.Camera c,MapRaster.Scene scene,int[] reuse,Map<Long,AtlasShores.Mask> shores,AtlasPress.Ground ground) {
        int[] out=reuse!=null&&reuse.length==n*n?reuse:new int[n*n];
        press.print(n,c,survey(n,c,scene,shores),out,sprites,special,fields,banks,!shores.isEmpty(),scene.markers(),scene.points(),ground);
        return out;
    }
}
