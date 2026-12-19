package org.realisticworldgen.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** SPR-5. The spring vent is a sand boil in four tiles, and a wall of it does not repeat. A pure image test on the resources.
 *
 *  <ul>
 *  <li>WALL REPEAT (FIRM). A 12x12 wall built with the blockstate's weights and rotations, every position picked by a hash;
 *      the dark-texel mask (luma under vanilla sand's mean minus two sigma); the normalised autocorrelation of that mask at
 *      the lags (16,0), (0,16) and (16,16) is at most .25. The RR-8c single tile (a pit at the same texel in every block)
 *      scores about 1.0, and the test proves the metric still sees that: {@link #theMetricStillSeesTheOldLattice}.</li>
 *  <li>PALETTE (FIRM). Every texel is within RGB distance 18 of a texel of vanilla sand or gravel (the constants below are
 *      the texel colours of the 26.3 client jar's {@code block/sand.png} and {@code block/gravel.png}).</li>
 *  <li>SHAPE. Pits are OFF centre, the plain variant has none, so the four y rotations of a vent really differ.</li>
 *  </ul> */
class SpringVentTextureTests {
    private static final String TEX="/assets/realistic_worldgen/textures/block/";
    private static final String[] VARIANTS={"spring_vent","spring_vent_b","spring_vent_c","spring_vent_d"};
    private static final int[] WEIGHTS={3,2,2,1};
    /** Vanilla sand: texel colour and count of its 256 texels (26.3 client jar, block/sand.png). */
    private static final int[][] SAND={{0xD1BA8A,10},{0xD5C496,67},{0xDACFA3,108},{0xE3DBB0,58},{0xE7E4BB,8},{0xEDEBCB,5}};
    /** Vanilla gravel's texel colours (26.3 client jar, block/gravel.png). */
    private static final int[] GRAVEL={0x645B5B,0x726B69,0x817F7F,0x89817E,0x968E8E,0x979797,0xB1A2A2,0xB0AEAE};
    private static final double MAX_REPEAT=.25;

    private static double luma(int rgb) {return .299*((rgb>>16)&255)+.587*((rgb>>8)&255)+.114*(rgb&255);}

    /** Vanilla sand's mean luma minus two standard deviations, from its histogram. */
    static double darkThreshold() {
        double n=0,sum=0,sq=0;
        for(int[] s:SAND) {double l=luma(s[0]);n+=s[1];sum+=l*s[1];sq+=l*l*s[1];}
        double mean=sum/n;
        return mean-2*Math.sqrt(sq/n-mean*mean);
    }

    private static BufferedImage image(String name) throws Exception {
        try(InputStream in=SpringVentTextureTests.class.getResourceAsStream(name)) {
            assertNotNull(in,name);
            return ImageIO.read(new ByteArrayInputStream(in.readAllBytes()));
        }
    }
    private static int[][] pixels(String name) throws Exception {
        var im=image(name);
        assertEquals(16,im.getWidth(),name);assertEquals(16,im.getHeight(),name);
        var px=new int[16][16];
        for(int y=0;y<16;y++) for(int x=0;x<16;x++) {
            int argb=im.getRGB(x,y);
            assertEquals(255,argb>>>24,name+" is opaque");
            px[y][x]=argb&0xFFFFFF;
        }
        return px;
    }
    private static int[][] tile(int variant) throws Exception {return pixels(TEX+VARIANTS[variant]+".png");}

    /** The blockstate's entries: {variant index, quarter turns, weight}. */
    private static List<int[]> entries() throws Exception {
        try(InputStream in=SpringVentTextureTests.class.getResourceAsStream("/assets/realistic_worldgen/blockstates/spring_vent.json")) {
            assertNotNull(in);
            JsonArray arr=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject()
                    .getAsJsonObject("variants").getAsJsonArray("");
            var out=new ArrayList<int[]>();
            for(var e:arr) {
                JsonObject o=e.getAsJsonObject();
                String model=o.get("model").getAsString();
                int v=Arrays.asList(VARIANTS).indexOf(model.substring(model.lastIndexOf('/')+1));
                assertTrue(v>=0,"unknown model "+model);
                out.add(new int[]{v,(o.has("y")?o.get("y").getAsInt():0)/90,o.has("weight")?o.get("weight").getAsInt():1});
            }
            return out;
        }
    }

    private static int[][] rotate(int[][] px,int quarter) {
        for(int q=0;q<quarter%4;q++) {
            var r=new int[16][16];
            for(int y=0;y<16;y++) for(int x=0;x<16;x++) r[y][x]=px[15-x][y];
            px=r;
        }
        return px;
    }

    private static long mix(long z) {
        z+=0x9E3779B97F4A7C15L;
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L;
        z=(z^(z>>>27))*0x94D049BB133111EBL;
        return z^(z>>>31);
    }

    /** size x size blocks, each block's entry picked by a hash of its position over the entries' weights. */
    static int[][] wall(int[][][] tiles,List<int[]> ents,int size,long seed) {
        int total=0;for(var e:ents) total+=e[2];
        var px=new int[size*16][size*16];
        for(int bz=0;bz<size;bz++) for(int bx=0;bx<size;bx++) {
            long h=mix(mix(bx*0x9E3779B97F4A7C15L+seed)^(bz*0xC2B2AE3D27D4EB4FL));
            long r=Long.remainderUnsigned(h,total);
            int[] pick=null;
            for(var e:ents) {if(r<e[2]) {pick=e;break;} r-=e[2];}
            var t=rotate(tiles[pick[0]],pick[1]);
            for(int y=0;y<16;y++) for(int x=0;x<16;x++) px[bz*16+y][bx*16+x]=t[y][x];
        }
        return px;
    }

    /** Normalised autocorrelation of the dark-texel mask at the lag (dx,dy), over the pairs that lie inside the wall. */
    static double autocorrelation(int[][] px,int dx,int dy) {
        int h=px.length,w=px[0].length;
        double thr=darkThreshold(),mean=0;
        var m=new double[h][w];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {m[y][x]=luma(px[y][x])<thr?1:0;mean+=m[y][x];}
        mean/=h*w;
        double var=0;
        for(var row:m) for(double v:row) var+=(v-mean)*(v-mean);
        var/=h*w;
        if(var==0) return 0;
        double num=0;long cnt=0;
        for(int y=0;y<h-dy;y++) for(int x=0;x<w-dx;x++) {num+=(m[y][x]-mean)*(m[y+dy][x+dx]-mean);cnt++;}
        return num/cnt/var;
    }

    private static final int[][] LAGS={{16,0},{0,16},{16,16}};

    @Test void aTwelveByTwelveWallDoesNotRepeatAtTheBlockLag() throws Exception {
        var tiles=new int[4][][];
        for(int v=0;v<4;v++) tiles[v]=tile(v);
        var ents=entries();
        for(long seed:new long[]{0x5EED,1,2,3}) {
            var wall=wall(tiles,ents,12,seed);
            for(var lag:LAGS) {
                double c=autocorrelation(wall,lag[0],lag[1]);
                assertTrue(c<=MAX_REPEAT,"wall seed "+seed+" repeats at lag ("+lag[0]+","+lag[1]+"): "+c+" > "+MAX_REPEAT);
            }
        }
    }

    @Test void theMetricStillSeesTheOldLattice() throws Exception {
        // Revert proof. The RR-8c tile (one pit at the same texel in every block). With no rotation its wall repeats at about 1.0.
        var old=pixels("/org/realisticworldgen/fabric/old_spring_vent_rr8c.png");
        var tiles=new int[][][]{old,old,old,old};
        var unrotated=wall(tiles,List.of(new int[]{0,0,1}),12,0x5EED);
        for(var lag:LAGS) {
            double c=autocorrelation(unrotated,lag[0],lag[1]);
            assertTrue(c>.9,"the old single tile in an unrotated wall must read as a lattice at lag ("+lag[0]+","+lag[1]+"), got "+c);
        }
        // With the old blockstate's four rotations the exact-lag figure falls to about .22-.31 (the pit turns about the centre), so
        // the lag test alone barely sees it; the folded test does: one texel position is dark in every block.
        var rotated=wall(tiles,List.of(new int[]{0,0,1},new int[]{0,1,1},new int[]{0,2,1},new int[]{0,3,1}),12,0x5EED);
        assertTrue(autocorrelation(rotated,16,16)>MAX_REPEAT,"the old tile with its four rotations fails the floor at lag (16,16)");
        assertTrue(foldedPeak(rotated)>.9,"the old tile's pit stands at the same texel in nearly every block: "+foldedPeak(rotated));
        // and one variant of the new set, one rotation, is a lattice too, so the weights and rotations are what break it
        var wallOne=wall(new int[][][]{tile(1),tile(1),tile(1),tile(1)},List.of(new int[]{0,0,1}),12,0x5EED);
        assertTrue(autocorrelation(wallOne,16,0)>.9,"one variant, one rotation, is a lattice");
    }

    /** The largest share of blocks in which one texel position (x,y within the block) is dark: 1.0 is a pit in every block.
     *  ADDED beyond the card's lag test: rotation about the centre keeps a central pit in place, which the exact-lag figure
     *  under-reads. Limit {@link #MAX_FOLDED} is PROVISIONAL (the new set measures .17-.21, the old tile 1.0). */
    static double foldedPeak(int[][] wall) {
        double thr=darkThreshold();int blocks=wall.length/16;int best=0;
        for(int y=0;y<16;y++) for(int x=0;x<16;x++) {
            int n=0;
            for(int bz=0;bz<blocks;bz++) for(int bx=0;bx<blocks;bx++) if(luma(wall[bz*16+y][bx*16+x])<thr) n++;
            best=Math.max(best,n);
        }
        return best/(double)(blocks*blocks);
    }
    private static final double MAX_FOLDED=.35;

    @Test void noTexelPositionIsDarkInMostBlocksOfAWall() throws Exception {
        var tiles=new int[4][][];
        for(int v=0;v<4;v++) tiles[v]=tile(v);
        for(long seed:new long[]{0x5EED,1,2,3}) {
            double peak=foldedPeak(wall(tiles,entries(),12,seed));
            assertTrue(peak<=MAX_FOLDED,"wall seed "+seed+": one texel position is dark in "+peak+" of the blocks (limit "+MAX_FOLDED+")");
        }
    }

    @Test void everyTexelIsAVanillaSandOrGravelColour() throws Exception {
        var vanilla=new ArrayList<Integer>();
        for(var s:SAND) vanilla.add(s[0]);
        for(int g:GRAVEL) vanilla.add(g);
        for(int v=0;v<4;v++) {
            var px=tile(v);
            var colours=new HashSet<Integer>();
            for(var row:px) for(int c:row) colours.add(c);
            assertTrue(colours.size()<=8,VARIANTS[v]+" has "+colours.size()+" colours");
            for(int c:colours) {
                double best=1e9;
                for(int g:vanilla) {
                    int dr=((c>>16)&255)-((g>>16)&255),dg=((c>>8)&255)-((g>>8)&255),db=(c&255)-(g&255);
                    best=Math.min(best,Math.sqrt(dr*dr+dg*dg+db*db));
                }
                assertTrue(best<=18,String.format("%s colour %06X is %.1f from vanilla sand and gravel (limit 18)",VARIANTS[v],c,best));
            }
        }
    }

    /** Centroid and size of the LARGEST 4-connected clump of dark texels (the pit; grains round it do not count). */
    private static double[] pit(int[][] px) {
        double thr=darkThreshold();
        var seen=new boolean[16][16];
        double[] best={7.5,7.5,0};
        for(int y0=0;y0<16;y0++) for(int x0=0;x0<16;x0++) {
            if(seen[y0][x0]||luma(px[y0][x0])>=thr) continue;
            var stack=new ArrayDeque<int[]>();stack.push(new int[]{x0,y0});seen[y0][x0]=true;
            double sx=0,sy=0;int n=0;
            while(!stack.isEmpty()) {
                var p=stack.pop();sx+=p[0];sy+=p[1];n++;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                    int x=p[0]+d[0],y=p[1]+d[1];
                    if(x<0||y<0||x>15||y>15||seen[y][x]||luma(px[y][x])>=thr) continue;
                    seen[y][x]=true;stack.push(new int[]{x,y});
                }
            }
            if(n>best[2]) best=new double[]{sx/n,sy/n,n};
        }
        return best;
    }
    private static int darkTexels(int[][] px) {
        double thr=darkThreshold();int n=0;
        for(var row:px) for(int c:row) if(luma(c)<thr) n++;
        return n;
    }

    @Test void pitsAreOffCentreAndTheVariantsAreDifferent() throws Exception {
        // b, c: a real pit (at least 4 dark texels in one clump) whose centre is well away from the tile centre (7.5, 7.5);
        // a has no pit (no clump over 2); d has two pinholes (at most 8 dark texels, no clump over 3). The old pit sat at the centre.
        for(int v:new int[]{1,2}) {
            var c=pit(tile(v));
            assertTrue(c[2]>=4,VARIANTS[v]+" holds a pit of at least 4 dark texels, found "+c[2]);
            double off=Math.hypot(c[0]-7.5,c[1]-7.5);
            assertTrue(off>=3.0,VARIANTS[v]+" pit is "+off+" texels from the centre; it must sit off centre");
        }
        assertTrue(pit(tile(0))[2]<=2,"a is plain: no pit");
        assertTrue(pit(tile(3))[2]<=3&&darkTexels(tile(3))>=2&&darkTexels(tile(3))<=8,"d is two pinholes, not a pit");
        var oldPit=pit(pixels("/org/realisticworldgen/fabric/old_spring_vent_rr8c.png"));
        assertTrue(Math.hypot(oldPit[0]-7.5,oldPit[1]-7.5)<3.0&&oldPit[2]>=4,"the old tile's pit was central (so this check means something)");
        var set=new HashSet<String>();
        for(int v=0;v<4;v++) set.add(Arrays.deepToString(tile(v)));
        assertEquals(4,set.size(),"four different tiles");
        // the y rotations are real: a rotated pit is a different image
        for(int v=1;v<4;v++) assertFalse(Arrays.deepEquals(tile(v),rotate(tile(v),1)),VARIANTS[v]+" rotated a quarter turn looks the same");
    }

    @Test void theBlockstateWeightsTheFourVariantsThreeTwoTwoOneAndRotatesEach() throws Exception {
        var ents=entries();
        assertEquals(16,ents.size(),"4 variants x 4 rotations");
        for(int v=0;v<4;v++) {
            var turns=new TreeSet<Integer>();
            for(var e:ents) if(e[0]==v) {assertEquals(WEIGHTS[v],e[2],VARIANTS[v]+" weight");turns.add(e[1]);}
            assertEquals(new TreeSet<>(List.of(0,1,2,3)),turns,VARIANTS[v]+" has all four y rotations");
            JsonObject model;
            try(InputStream in=SpringVentTextureTests.class.getResourceAsStream("/assets/realistic_worldgen/models/block/"+VARIANTS[v]+".json")) {
                assertNotNull(in,"model of "+VARIANTS[v]);
                model=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
            }
            assertEquals("minecraft:block/cube_all",model.get("parent").getAsString());
            assertEquals("realistic_worldgen:block/"+VARIANTS[v],model.getAsJsonObject("textures").get("all").getAsString());
        }
    }
}
