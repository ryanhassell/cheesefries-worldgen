package org.realisticworldgen.client;

import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class PocketAtlasTests {
    private static AtlasStore.Cell cell(int x,int z,String biome,int flags,long count) {
        return new AtlasStore.Cell(new AtlasSample(x,z,66,66,0,0,biome,
                0,0,0,0,0,0,0,0,0,0,flags),count);
    }
    private static MapRaster.Camera camera(boolean wrapped,double x,double z,int level) {
        var camera=new MapCamera(wrapped?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(128,false);
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),level);
    }
    @Test void unvisitedPortionsOfAggregatedCellsStayPaper() {
        for(long count:new long[]{1,3,4}) {
            var survey=List.of(cell(1,0,"minecraft:plains",0,count));
            var mask=AtlasInk.survey(128,camera(false,0,0,1),new MapRaster.Scene(survey,List.of()));
            int n=0;
            for(int y=0;y<128;y++) for(int x=0;x<128;x++) {
                boolean known=MapInteraction.sample(survey,4096,1,x-63.5,y-63.5)!=null;
                assertEquals(known,mask[128*y+x]!=0);
                if(known) n++;
            }
            assertEquals(count==4?1024:256,n);
        }
    }
    @Test void dateLineAndCursorAgree() {
        var cam=camera(true,2040,2040,0);
        var cell=cell(-128,-128,"realistic_worldgen:volcano",0,1);
        var mask=AtlasInk.survey(128,cam,new MapRaster.Scene(List.of(cell),List.of()));
        assertEquals(10,mask[80*128+80]);
        assertEquals(0,mask[64*128+64]);
        var spot=WrappedMap.pick(128,cam,80,80);
        assertEquals(-2040,spot[0],.01);
        assertEquals(-2040,spot[1],.01);
    }
    @Test void namesUseTheRecordedTerrainAndRemainStableAsNewCellsArrive() {
        var river=cell(1,1,"realistic_worldgen:clear_river",AtlasSample.RIVER,1);
        var stream=cell(2,1,"realistic_worldgen:clear_river",AtlasSample.RIVER,1);
        var volcano=cell(-8,-6,"realistic_worldgen:volcano",0,1);
        var lake=cell(3,4,"realistic_worldgen:crater_lake",AtlasSample.LAKE,1);
        var bank=cell(3,5,"realistic_worldgen:crater_lake",AtlasSample.LAKE,1);
        assertTrue(AtlasPlaces.names(List.of(),63).isEmpty());
        String name=AtlasPlaces.names(List.of(river,stream),63).getFirst().text();
        var all=AtlasPlaces.names(List.of(volcano,river,stream,lake,bank),63);
        assertTrue(name.endsWith(" River"));
        assertTrue(all.stream().anyMatch(p->p.text().equals(name)));
        assertTrue(all.stream().anyMatch(p->p.text().startsWith("Mt. ")));
        assertTrue(all.stream().anyMatch(p->p.text().startsWith("Lake ")));
    }
    @Test void spriteStripsLoadOnceAndSwapOnlyWhenTheResourcePackIsApplied() {
        var reads=new java.util.HashMap<Identifier,Integer>();
        var loader=getClass().getClassLoader();
        var resources=(ResourceManager)Proxy.newProxyInstance(loader,new Class<?>[]{ResourceManager.class},
                (proxy,method,args)->{
                    assertEquals("open",method.getName());
                    var id=(Identifier)args[0];
                    var stream=loader.getResourceAsStream("assets/"+id.getNamespace()+"/"+id.getPath());
                    assertNotNull(stream);
                    reads.merge(id,1,Integer::sum);
                    return stream;
                });
        var library=new AtlasInk.Library();
        var original=library.prepare(resources,null);
        library.apply(original,resources,null);
        assertNotNull(original.sprites());
        for(int i=0;i<10;i++) assertSame(original,library.get(resources));
        assertEquals(72*24,original.oreSeals().length);
        assertEquals(16*16,original.paw().length);
        assertEquals(12,reads.size());
        reads.values().forEach(count->assertEquals(1,count.intValue()));
        var replacement=library.prepare(resources,null);
        assertSame(original,library.get(resources));
        library.apply(replacement,resources,null);
        assertSame(replacement,library.get(resources));
        assertNotSame(original.sprites(),replacement.sprites());
        assertNotSame(original.oreSeals(),replacement.oreSeals());
        assertNotSame(original.paw(),replacement.paw());
        assertEquals(12,reads.size());
        reads.values().forEach(count->assertEquals(2,count.intValue()));
    }

    @Test void firstDrawDoesNotWaitForNamesOrDisplayAnOlderPagesLabels() {
        var work=new java.util.ArrayDeque<Runnable>();
        var index=new AtlasPlaces.Index();
        var peak=List.of(cell(0,0,"realistic_worldgen:volcano",0,1));
        var next=List.of(cell(9,4,"realistic_worldgen:volcano",0,1));
        assertTrue(index.ready(peak,63,work::add).isEmpty());
        assertTrue(index.ready(peak,63,work::add).isEmpty());
        assertEquals(1,work.size());
        work.remove().run();
        assertFalse(index.ready(peak,63,work::add).isEmpty());
        assertEquals(AtlasPlaces.names(peak,63),index.ready(peak,63,work::add));
        assertTrue(index.ready(next,63,work::add).isEmpty());
        index.clear();
        work.remove().run();
        assertTrue(index.ready(next,63,work::add).isEmpty());
        work.remove().run();
        assertEquals(AtlasPlaces.names(next,63),index.ready(next,63,work::add));
        assertTrue(index.ready(next,71,work::add).isEmpty());
    }

    @Test void iconModesUseActualChemicalSymbolsOnlyForElements() {
        assertEquals("Cu",AtlasMinerals.symbol("copper"));
        assertEquals("Fe",AtlasMinerals.symbol("iron"));
        assertEquals("Ag",AtlasMinerals.symbol("silver"));
        assertEquals("Au",AtlasMinerals.symbol("gold"));
        assertEquals("",AtlasMinerals.symbol("ruby"));
        assertEquals("",AtlasMinerals.symbol("redstone"));
        var mode=AtlasMinerals.Mode.ELEMENTS;
        assertEquals(AtlasMinerals.Mode.OFF,mode.next().next());
        assertEquals(mode,mode.next().next().next());
    }
    @Test void smallestBookKeepsControlsAndCompassOnTheirOwnPages() {
        for(int w:new int[]{320,480,720,1280}) {
            var book=AtlasBook.fit(w,w*3/4);
            assertTrue(book.x()>=19&&book.y()>=19);
            assertTrue(book.compassX()+book.radius()<book.x()+book.size());
            int mid=book.x()+book.size()+24+book.page()/2;
            int foot=book.y()+book.size();
            assertEquals(4,book.command(mid,foot-62));
            assertEquals(1,book.command(mid,foot-22));
            assertEquals(3,book.command(mid,foot-6));
        }
    }

    @Test void personalNamesUseTheWorldKeyWithoutChangingPins(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        var save=dir.resolve("Planet");
        var pins=WaypointFile.local(dir,save,847,message->fail(message));
        var labels=pins.landmarkNames();
        labels.points().add(new Waypoints.Waypoint("Silver Bend","minecraft:overworld/atlas/river",2,-1,0xff653522));
        assertTrue(labels.save());
        assertTrue(pins.points().isEmpty());
        assertTrue(pins.landmarkNames().points().equals(labels.points()));
        assertTrue(WaypointFile.local(dir,save,848,message->fail(message)).landmarkNames().points().isEmpty());
    }

    @Test void labelSwitchPreservesGlobePreferences(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var path=dir.resolve("map.properties");
        var prefs=new MapPreferences(path);
        prefs.atlasLabels=false;
        prefs.atmosphere=true;
        prefs.labels=true;
        prefs.save();
        var copy=new MapPreferences(path);
        assertFalse(copy.atlasLabels);
        assertTrue(copy.labels);
        assertTrue(copy.atmosphere);
    }

    @Test void noInkOutsideExplorationAndNoFrameAtThePageEdge() {
        int n=128;
        var mask=new byte[n*n];
        java.util.Arrays.fill(mask,(byte)7);
        mask[64*n+33]=0;
        int[] pixels=new int[n*n];
        new AtlasPress().print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        assertEquals(0,pixels[64*n+33]>>>24);
        for(int i=0;i<n;i++) {
            assertEquals(0,pixels[i]>>>24);
            assertEquals(0,pixels[n*i]>>>24);
            assertEquals(0,pixels[n*i+n-1]>>>24);
            assertEquals(0,pixels[n*(n-1)+i]>>>24);
        }
        for(int x=0;x<14;x++) assertTrue((pixels[64*n+x]>>>24)<=(pixels[64*n+x+1]>>>24));
        assertEquals(255,pixels[64*n+64]>>>24);
    }

    @Test void mutedPigmentsBlendWithoutBiomeOutlinesAndKeepWaterContours() {
        int n=128;
        var mask=new byte[n*n];
        for(int i=0;i<mask.length;i++) mask[i]=(byte)(i%n<64?1:6);
        int[] pixels=new int[n*n];
        var press=new AtlasPress();
        press.print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        int peak=pixels[64*n+20],sand=pixels[64*n+108];
        assertNotEquals(peak,sand);
        var tints=new java.util.HashSet<Integer>();
        for(int x=20;x<108;x++) {
            int color=pixels[64*n+x];
            assertEquals(255,color>>>24);
            tints.add(color);
            for(int shift:new int[]{0,8,16}) {
                int a=peak>>shift&255,b=sand>>shift&255,v=color>>shift&255;
                assertTrue(v>=Math.min(a,b)&&v<=Math.max(a,b),"a biome outline interrupted the wash");
                assertEquals(0,v&3,"pigment left the four-step palette");
            }
        }
        assertTrue(tints.size()>=4,"the boundary needs intermediate tints");
        for(int y=56;y<72;y++) java.util.Arrays.fill(mask,y*n+56,y*n+72,(byte)7);
        press.print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        assertNotEquals(pixels[64*n+64],pixels[64*n+20]);
        assertNotEquals(pixels[56*n+56],pixels[56*n+64]);
        assertNotEquals(pixels[56*n+64],pixels[64*n+64]);
    }

    @Test void terrainSymbolsBecomeDenserAtCloserScales() {
        assertTrue(AtlasPress.density(128)>AtlasPress.density(384));
        assertTrue(AtlasPress.density(384)>AtlasPress.density(1440));
        assertTrue(AtlasPress.density(1440)>AtlasPress.density(4096));
    }

    @Test void zoomAloneKeepsTheSummitNextToAnAlreadyPrintedMeadow() {
        int n=216;
        var cells=new java.util.ArrayList<AtlasStore.Cell>();
        for(int z=-10;z<=10;z++) for(int x=-10;x<=10;x++)
            cells.add(cell(x,z,x==1&&z==2?"minecraft:meadow":"minecraft:jagged_peaks",0,1));
        var scene=new MapRaster.Scene(cells,List.of());
        int[] peaks=new int[112*16],fields=new int[64*16];
        peaks[8*112+8]=0xffcc2244;
        fields[8*64+8]=0xff22cc44;
        var press=new AtlasPress();
        for(double span:new double[]{128,128.01,128}) {
            var c=page(0,span);
            var out=new int[n*n];
            press.print(n,c,AtlasInk.survey(n,c,scene),out,peaks,null,fields,null,false,List.of(),cells);
            // The surveyed meadow is already visible. Crossing the band by
            // less than a pixel must not replace the adjacent summit.
            assertEquals(1,java.util.Arrays.stream(out).filter(p->p==0xff22cc44).count());
            assertEquals(0xffcc2244,out[177*n+162]);
        }
    }

    @Test void lateMeadowGetsItsFirstPickEvenAfterPeaksWerePrinted() {
        int n=AtlasBook.fit(720,420).size();
        var known=new java.util.ArrayList<AtlasStore.Cell>();
        for(int z=-10;z<=10;z++) for(int x=-10;x<=10;x++)
            if(x!=4||z!=-3) known.add(cell(x,z,"minecraft:jagged_peaks",0,1));
        var complete=new java.util.ArrayList<>(known);
        complete.add(cell(4,-3,"minecraft:meadow",0,1));
        var player=new MapRaster.Marker(0,0,0,MapRaster.Marker.Shape.PLAYER,0);
        var partial=new MapRaster.Scene(known,List.of(player));
        var full=new MapRaster.Scene(complete,List.of(player));
        var pin=new MapRaster.Marker(72,-40,0,MapRaster.Marker.Shape.WAYPOINT,0);
        var pinned=new MapRaster.Scene(complete,List.of(player,pin));
        int[] peaks=new int[112*16],fields=new int[64*16];
        peaks[8*112+8]=0xffcc2244;
        fields[8*64+8]=0xff22cc44;
        for(double span:new double[]{384,640,Math.nextUp(640.0)}) {
            var c=page(0,span);
            var press=new AtlasPress();
            var before=new int[n*n];
            var mask=AtlasInk.survey(n,c,full);
            press.print(n,c,AtlasInk.survey(n,c,partial),before,peaks,null,fields,null,false,partial.markers(),known);
            assertTrue(java.util.Arrays.stream(before).anyMatch(p->p==0xffcc2244));
            assertFalse(java.util.Arrays.stream(before).anyMatch(p->p==0xff22cc44));
            var after=new int[n*n];
            press.print(n,c,mask,after,peaks,null,fields,null,false,full.markers(),complete);
            var fresh=new int[n*n];
            new AtlasPress().print(n,c,mask,fresh,peaks,null,fields,null,false,full.markers(),complete);
            int at=java.util.stream.IntStream.range(0,n*n).filter(i->fresh[i]==0xff22cc44).findFirst().orElseThrow();
            assertEquals(8,mask[at]);
            assertEquals(fresh[at],after[at],"cached peaks hid the meadow at span "+span);
            for(int i=0;i<before.length;i++) if(before[i]==0xffcc2244
                    &&Math.max(Math.abs(i%n-at%n),Math.abs(i/n-at/n))*span/AtlasPress.band(span)>=16)
                assertEquals(before[i],after[i],"unrelated summit moved");
            var repeat=new int[n*n];
            press.print(n,c,mask,repeat,peaks,null,fields,null,false,full.markers(),complete);
            assertArrayEquals(after,repeat);
            press.print(n,c,mask,repeat,peaks,null,fields,null,false,pinned.markers(),complete);
            assertFalse(java.util.Arrays.stream(repeat).anyMatch(p->p==0xff22cc44));
        }
    }

    @Test void tinyMeadowKeepsItsOwnMarkAmongRepeatedPeaks() {
        int n=256;
        byte peak=AtlasInk.kind(cell(0,0,"minecraft:jagged_peaks",0,1).sample(),63);
        byte meadow=AtlasInk.kind(cell(0,0,"minecraft:meadow",0,1).sample(),63);
        assertEquals(1,peak);
        assertEquals(8,meadow);
        byte[] mask=new byte[n*n];
        java.util.Arrays.fill(mask,peak);
        for(int y=124;y<130;y++) java.util.Arrays.fill(mask,y*n+125,y*n+131,meadow);
        int[] peaks=new int[112*16],fields=new int[64*16],out=new int[n*n];
        peaks[8*112+8]=0xffcc2244;
        fields[8*64+8]=0xff22cc44;
        new AtlasPress().print(n,camera(false,0,0,0),mask,out,peaks,null,fields,null);
        int marks=0;
        for(int p=0;p<out.length;p++) if(out[p]==0xff22cc44) {
            assertEquals(meadow,mask[p]);
            marks++;
        }
        assertEquals(1,marks);
        assertTrue(java.util.Arrays.stream(out).anyMatch(pixel->pixel==0xffcc2244));
    }

    @Test void repeatedPeaksLeaveMorePaperThanMixedTerrain() {
        int n=256,ink=0xffde2266;
        byte[] mask=new byte[n*n];
        int[] sheet=new int[112*16],out=new int[n*n];
        sheet[8*112+8]=sheet[8*112+24]=ink;
        var press=new AtlasPress();
        var cam=camera(false,0,0,0);
        java.util.Arrays.fill(mask,(byte)1);
        press.print(n,cam,mask,out,sheet,null,null,null);
        long repeated=java.util.Arrays.stream(out).filter(pixel->pixel==ink).count();
        for(int p=0;p<mask.length;p++) mask[p]=(byte)(1+(p%n/12)%2);
        press.print(n,cam,mask,out,sheet,null,null,null);
        long mixed=java.util.Arrays.stream(out).filter(pixel->pixel==ink).count();
        assertTrue(repeated>0&&repeated<mixed,"repeated="+repeated+" mixed="+mixed);
    }

    // Tag the centres of both rows so the rendered marks identify their source tile.
    private static int[] variantTags() {
        int[] tags=new int[128*32];
        for(int i=0;i<16;i++) tags[(8+16*(i/8))*128+8+16*(i%8)]=0xffec1200+i;
        return tags;
    }

    private static MapRaster.Camera page(double center,double span) {
        return new MapRaster.Camera(true,0,0,1,center,center,span,4096,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.wrapped(4096));
    }
    private static int[] peakLayout(AtlasPress press,MapRaster.Camera camera,byte[] mask,List<MapRaster.Marker> markers) {
        var peaks=new int[112*16];
        peaks[8*112+8]=0xffec1210;
        var image=new int[384*384];
        press.print(384,camera,mask,image,peaks,null,null,null,false,markers);
        return image;
    }

    // Compare the actual variant RGB, allowing only rounding to page pixels.
    // The same mark can have a different alpha as the page edge moves over it.
    private static int checkAnchors(int[] before,int[] after,double scale,double shift) {
        int visible=0,retained=0;
        for(int y=32;y<352;y++) for(int x=32;x<352;x++) {
            int tag=before[y*384+x]&0xffffff;
            if((tag&0xffff00)!=0xec1200) continue;
            int u=(int)Math.floor(192+(x+.5-192+shift)*scale);
            int v=(int)Math.floor(192+(y+.5-192+shift)*scale);
            if(u<32||v<32||u>=352||v>=352) continue;
            visible++;
            boolean found=false;
            for(int j=v-1;j<=v+1;j++) for(int i=u-1;i<=u+1;i++)
                found|=(after[j*384+i]&0xffffff)==tag;
            if(found) retained++;
        }
        assertTrue(visible>40&&retained>=visible*.95,"retained "+retained+" of "+visible);
        return visible;
    }

    @Test void zoomAddsDetailInBandsAndKeepsTheOriginalWorldAnchors() {
        assertEquals(AtlasPress.band(384),AtlasPress.band(352));
        assertTrue(AtlasPress.band(320)<AtlasPress.band(352));
        var press=new AtlasPress(null,null,null,variantTags());
        var mask=new byte[384*384];
        java.util.Arrays.fill(mask,(byte)1);
        var original=peakLayout(press,page(0,384),mask,List.of());
        int initial=checkAnchors(original,original,1,0);
        assertTrue(initial>155,"opening page has only "+initial+" interior marks");
        for(int width:new int[]{352,320,308,256,308,320,352,384}) {
            var next=peakLayout(press,page(0,width),mask,List.of());
            int kept=checkAnchors(original,next,384.0/width,0);
            if(width==256) {
                long marks=java.util.Arrays.stream(next).filter(x->(x&0xffff00)==0xec1200).count();
                assertTrue(marks>kept*1.5,"closer view should add marks in the gaps");
            }
        }
    }

    @Test void anchorsWrapAndYieldToPinsWaterAndRevokedSurveyCells() {
        var press=new AtlasPress(null,null,null,variantTags());
        var mask=new byte[384*384];
        java.util.Arrays.fill(mask,(byte)1);
        var start=peakLayout(press,page(2040,384),mask,List.of());
        var next=peakLayout(press,page(-2040,320),mask,List.of());
        checkAnchors(start,next,384.0/320,-16);
        int at=java.util.stream.IntStream.range(0,start.length).filter(i->Math.abs(i%384-192)<40
                &&Math.abs(i/384-192)<40&&(start[i]&0xffff00)==0xec1200).findFirst().orElseThrow();
        var pin=new MapRaster.Marker(2040+at%384-192,2040+at/384-192,0,MapRaster.Marker.Shape.PLAYER,0);
        var pinned=peakLayout(press,page(2040,384),mask,List.of(pin));
        assertNotEquals(start[at],pinned[at]);
        for(byte changed:new byte[]{7,0}) {
            java.util.Arrays.fill(mask,changed);
            var cleared=peakLayout(press,page(2040,384),mask,List.of());
            assertFalse(java.util.Arrays.stream(cleared).anyMatch(x->(x&0xffff00)==0xec1200));
        }
    }

    @Test void editionsFollowWorldLocationsAcrossAPan() {
        int n=256;
        byte[] mask=new byte[n*n];
        java.util.Arrays.fill(mask,(byte)1);
        int[] peaks=new int[112*16],before=new int[n*n],after=new int[n*n];
        peaks[8*112+8]=0xffec1210;
        var press=new AtlasPress(null,null,null,variantTags());
        press.print(n,camera(false,0,0,0),mask,before,peaks,null,null,null);
        press.print(n,camera(false,16,0,0),mask,after,peaks,null,null,null);
        var common=new java.util.HashSet<Integer>();
        // A 16-block pan at span 128 moves shared anchors left 32 pixels.
        for(int y=32;y<n-32;y++) for(int x=64;x<n-32;x++) {
            int a=before[y*n+x],b=after[y*n+x-32];
            if((a&0xffffff00)==0xffec1200&&(b&0xffffff00)==0xffec1200) {
                assertEquals(a,b,"edition changed at "+x+","+y);
                common.add(a);
            }
        }
        assertEquals(java.util.Set.of(0xffec1210,0xffec1200,0xffec1208),common);
    }

    @Test void bothRowsOfRealVariantsPrintInTerrainOrder() throws java.io.IOException {
        int[] art;
        try(var stream=getClass().getResourceAsStream("/assets/realistic_worldgen/textures/gui/atlas_variants.png")) {
            assertNotNull(stream,"missing atlas_variants.png");
            var image=javax.imageio.ImageIO.read(stream);
            assertEquals(128,image.getWidth());
            assertEquals(32,image.getHeight());
            art=image.getRGB(0,0,128,32,null,0,128);
        }
        var tagged=new AtlasPress(null,null,null,variantTags());
        var actual=new AtlasPress(null,null,null,art);
        int n=384;
        int[] sprites=new int[112*16],fields=new int[64*16],tags=new int[n*n],out=new int[n*n];
        byte[] mask=new byte[n*n];
        int[] kinds={1,2,3,4,5,6,8,9};
        var cam=camera(false,0,0,0);
        for(int slot=0;slot<kinds.length;slot++) {
            java.util.Arrays.fill(mask,(byte)kinds[slot]);
            tagged.print(n,cam,mask,tags,sprites,null,fields,null);
            actual.print(n,cam,mask,out,sprites,null,fields,null);
            boolean[] seen=new boolean[2];
            for(int y=56;y<n-56;y++) for(int x=56;x<n-56;x++) {
                int tag=tags[y*n+x];
                if((tag&0xffffff00)!=0xffec1200) continue;
                assertEquals(slot,tag&7,"wrong variant column for "+kinds[slot]);
                int row=(tag&15)/8;
                if(seen[row]) continue;
                int ink=0;
                for(int v=0;v<16;v++) for(int u=0;u<16;u++) {
                    int pixel=art[(row*16+v)*128+slot*16+u];
                    if((pixel>>>24)<128) continue;
                    assertEquals(pixel&0xffffff,out[(y-8+v)*n+x-8+u]&0xffffff);
                    ink++;
                }
                assertTrue(ink>0,"empty variant for "+kinds[slot]);
                seen[row]=true;
            }
            assertTrue(seen[0]&&seen[1],"missing edition for "+kinds[slot]);
        }
    }

    @Test void diagonalWaterKeepsAnOpenChannelAndTheSurveyEndsInOnePixelOfInk() {
        int n=128;
        var mask=new byte[n*n];
        for(int y=0;y<n;y++) {
            for(int x=24;x<n;x++) mask[y*n+x]=(byte)(x/16==y/16?7:1);
        }
        int[] pixels=new int[n*n];
        new AtlasPress().print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        for(int i=48;i<80;i++) assertEquals(pixels[55*n+55],pixels[i*n+i]);
        assertEquals(0,pixels[64*n+23]>>>24);
        assertEquals(255,pixels[64*n+24]>>>24);
        assertNotEquals(pixels[64*n+24],pixels[64*n+25]);
        assertEquals(pixels[64*n+25],pixels[64*n+32]);
    }

    @Test void internalGapsStayClearWithCrispEdgesAndNoTintFromBlankPaper() {
        int n=128;
        var mask=new byte[n*n];
        java.util.Arrays.fill(mask,(byte)3);
        for(int y=40;y<80;y++) java.util.Arrays.fill(mask,y*n+40,y*n+80,(byte)0);
        int[] pixels=new int[n*n];
        var press=new AtlasPress();
        press.print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        int forest=pixels[20*n+20];
        for(int i=44;i<76;i++) {
            for(int p:new int[]{i*n+39,i*n+80,39*n+i,80*n+i}) {
                assertEquals(255,pixels[p]>>>24);
                assertNotEquals(forest,pixels[p]);
            }
            for(int p:new int[]{i*n+38,i*n+81,38*n+i,81*n+i}) assertEquals(forest,pixels[p]);
            for(int j=40;j<80;j++) assertEquals(0,pixels[i*n+j]);
        }
    }

    @Test void windingChannelsStayConnectedAndRepeatExactly() {
        int n=256;
        byte[] mask=new byte[n*n];
        for(int i=0;i<mask.length;i++) mask[i]=(byte)(i%n>=112&&i%n<144?7:4);
        var press=new AtlasPress();
        int[] pixels=new int[n*n],repeat=new int[n*n];
        var c=camera(false,0,0,0);
        press.print(n,c,mask,pixels,null,null,null,null);
        press.print(n,c,mask,repeat,null,null,null,null);
        assertArrayEquals(pixels,repeat);
        var starts=new java.util.HashSet<Integer>();
        int last=-1;
        for(int y=32;y<n-32;y++) {
            int x=80;
            while(x<176&&pixels[y*n+x]!=0xff68a29b) x++;
            assertTrue(x<160);
            if(last!=-1) assertTrue(Math.abs(x-last)<18);
            starts.add(x);
            last=x;
        }
        assertTrue(starts.size()>=4,"a straight survey must still have hand-inked bends");
    }

    @Test void metalsHaveDistinctFinishes() {
        assertEquals(0,AtlasMinerals.seal("iron"));
        assertEquals(1,AtlasMinerals.seal("copper"));
        assertEquals(2,AtlasMinerals.seal("gold"));
    }

    @Test void noPartialStampsAlongCurvingRiversOrUnknownCells() {
        int n=256;
        var press=new AtlasPress();
        var c=camera(false,0,0,0);
        int[] out=new int[n*n];
        byte[] mask=new byte[out.length];
        int testInk=0xffde2266;
        var strip=new int[112*16];
        for(int kind:new int[]{1,2,3,4,5,6,7,10,11,12,13,14,15,16}) {
            for(int i=0;i<mask.length;i++) {
                int x=i%n,y=i/n;
                mask[i]=(byte)(x<27&&y%11<6?0:Math.abs(x-y)<39?7:kind);
            }
            java.util.Arrays.fill(strip,0);
            int slot=kind>=10?kind-10:kind-1;
            for(int row=0;row<16;row++) {
                int left=row*112+16*slot;
                java.util.Arrays.fill(strip,left,left+16,testInk);
            }
            press.print(n,c,mask,out,kind<10?strip:null,kind>=10?strip:null,null,null);
            int total=0;
            for(int rgb:out) if((rgb&0xffffff)==(testInk&0xffffff)) total++;
            assertTrue(total>0);
            assertEquals(0,total%(16*16),"partial symbol for "+kind);
        }
    }

    @Test void zoomReadsActualShoreColumnsOnlyInsideSurveyedChunks() {
        var view=new MapRaster.Scene(List.of(cell(0,0,"minecraft:river",AtlasSample.RIVER,1)),List.of());
        var cam=camera(false,0,0,0);
        var normal=AtlasInk.survey(128,cam,view);
        var close=AtlasInk.survey(128,cam,view,java.util.Map.of(0L,new AtlasShores.Mask(0x1818181818181818L,0),1L,new AtlasShores.Mask(-1L,0)));
        for(int y=0;y<128;y++) for(int x=0;x<128;x++) {
            int p=y*128+x;
            if(x>=64&&x<80&&y>=64&&y<80) {
                assertEquals(7,normal[p]);
                assertEquals(x>=70&&x<74?7:8,close[p]);
            } else assertEquals(0,close[p]);
        }
        assertArrayEquals(normal,AtlasInk.survey(128,cam,view,java.util.Map.of()));
    }

    private static MapRaster.Scene reach(String biome,int flags) {
        var observed=cell(0,0,biome,flags,1).sample().publicView();
        return new MapRaster.Scene(List.of(new AtlasStore.Cell(observed,1),
                cell(1,0,"minecraft:river",AtlasSample.RIVER,1)),List.of());
    }

    @Test void frozenWaterKeepsTheSurveyedOutlineWithoutColoringDrySnow() {
        var c=camera(false,0,0,0);
        for(int flag:new int[]{AtlasSample.WATER,AtlasSample.LAKE,AtlasSample.RIVER}) {
            var open=reach("minecraft:river",flag);
            var frozen=reach("minecraft:river",flag|AtlasSample.SNOW);
            var a=AtlasInk.survey(128,c,open);
            var b=AtlasInk.survey(128,c,frozen);
            for(int p=0;p<a.length;p++) {
                assertEquals(a[p],b[p]&127);
                assertEquals(AtlasPress.wet(a[p]),AtlasPress.wet(b[p]));
                boolean first=p%128>=64&&p%128<80&&p/128>=64&&p/128<80;
                assertEquals(first,(b[p]&AtlasInk.FROZEN)!=0);
            }
        }
        var land=AtlasInk.survey(128,c,reach("minecraft:snowy_plains",AtlasSample.SNOW));
        assertFalse(AtlasPress.wet(land[72*128+72]));
        assertEquals(0,land[72*128+72]&AtlasInk.FROZEN);
    }

    @Test void localThawOverridesFrozenSurveyOnlyAtMeasuredWaterPixels() {
        var c=camera(false,0,0,0);
        var lake=reach("minecraft:lake",AtlasSample.LAKE|AtlasSample.SNOW);
        var partial=new AtlasShores.Mask(0x3c3c3c3c3c3c3c3cL,0x0c0c0c0c0c0c0c0cL);
        var bits=AtlasInk.survey(128,c,lake,java.util.Map.of(0L,partial));
        for(int y=64;y<80;y++) for(int x=64;x<80;x++) {
            assertEquals(x>=68&&x<76,AtlasPress.wet(bits[y*128+x]));
            assertEquals(x>=68&&x<72,(bits[y*128+x]&AtlasInk.FROZEN)!=0);
        }
    }

    @Test void iceUsesTheSameBanksAndSuppressesRipples() {
        int n=256;
        byte[] lake=new byte[n*n];
        java.util.Arrays.fill(lake,(byte)4);
        for(int y=48;y<208;y++) java.util.Arrays.fill(lake,y*n+48,y*n+208,(byte)7);
        var ice=lake.clone();
        for(int p=0;p<ice.length;p++) if(ice[p]==7) ice[p]|=AtlasInk.FROZEN;
        int[] a=new int[n*n],b=new int[n*n];
        var press=new AtlasPress();
        var c=camera(false,0,0,0);
        press.print(n,c,lake,a,null,null,null,null);
        press.print(n,c,ice,b,null,null,null,null);
        int blue=0;
        for(int p=0;p<a.length;p++) {
            int ink=a[p]&0xffffff;
            if(ink==0x68a29b||ink==0xa7c9aa||ink==0x57948b) {
                assertNotEquals(a[p],b[p]);
                blue++;
            } else assertEquals(a[p],b[p],"dry shoreline moved");
        }
        assertTrue(blue>10000);
        assertTrue(java.util.Arrays.stream(b).anyMatch(x->x==0xffe0eee1),"missing ice glints");
        int[] waves=new int[112*16];
        waves[8*112+6*16+8]=0xffcc2277;
        press.print(n,c,lake,a,waves,null,null,null);
        press.print(n,c,ice,b,waves,null,null,null);
        assertTrue(java.util.Arrays.stream(a).anyMatch(x->x==0xffcc2277));
        assertFalse(java.util.Arrays.stream(b).anyMatch(x->x==0xffcc2277));
    }

    @Test void clearInkOnlyChangesWaterFillAndPreservesEveryBank() {
        var cam=camera(false,0,0,0);
        var clear=reach("realistic_worldgen:clear_river",AtlasSample.RIVER);
        var plain=reach("minecraft:river",AtlasSample.RIVER);
        for(boolean local:new boolean[]{false,true}) {
            var shores=local?java.util.Map.of(0L,new AtlasShores.Mask(0x3c3c3c3c3c3c3c3cL,0)):java.util.Map.<Long,AtlasShores.Mask>of();
            var before=AtlasInk.survey(128,cam,plain,shores);
            var after=AtlasInk.survey(128,cam,clear,shores);
            var press=new AtlasPress();
            int[] a=new int[before.length],b=new int[after.length];
            press.print(128,cam,before,a,null,null,null,null,local,List.of());
            press.print(128,cam,after,b,null,null,null,null,local,List.of());
            int tinted=0,banks=0;
            for(int p=0;p<a.length;p++) {
                int rgb=a[p]&0xffffff;
                assertEquals(before[p]&63,after[p]&63);
                if(rgb==0x68a29b&&a[p]!=b[p]) {
                    assertEquals(a[p]>>>24,b[p]>>>24);
                    assertTrue((b[p]&255)>(a[p]&255)&&(b[p]&255)<=0xb2);
                    if((b[p]>>>24)>0) tinted++;
                } else assertEquals(a[p],b[p]);
                if(rgb==0xa7c9aa||rgb==0x57948b) banks++;
            }
            assertTrue(tinted>0);
            if(local) assertTrue(banks>0);
        }
    }

    @Test void isolatedClearChunksDoNotPaintSquaresInOpenWater() {
        int n=256;
        var c=camera(false,0,0,0);
        var press=new AtlasPress();
        for(boolean local:new boolean[]{true,false}) {
            var mask=new byte[n*n];
            java.util.Arrays.fill(mask,(byte)7);
            for(int y=96;y<128;y++) java.util.Arrays.fill(mask,y*n+96,y*n+128,AtlasInk.CLEAR_RIVER);
            var pixels=new int[n*n];
            press.print(n,c,mask,pixels,null,null,null,null,local,List.of());
            for(int y=40;y<216;y++) for(int x=40;x<216;x++)
                assertEquals(0xff68a29b,pixels[y*n+x]);
        }
    }

    @Test void twoWaterColorsJoinGraduallyWithoutDisplacingIce() {
        int n=256;
        var c=camera(false,0,0,0);
        for(boolean local:new boolean[]{true,false}) {
            var press=new AtlasPress();
            var plain=new byte[n*n];
            var clear=new byte[n*n];
            for(int p=0;p<n*n;p++) {
                plain[p]=7;
                clear[p]=p%n<128?AtlasInk.CLEAR_RIVER:7;
                if(p/n<76) {plain[p]|=AtlasInk.FROZEN;clear[p]|=AtlasInk.FROZEN;}
            }
            int[] a=new int[n*n],b=new int[n*n];
            press.print(n,c,plain,a,null,null,null,null,local,List.of());
            press.print(n,c,clear,b,null,null,null,null,local,List.of());
            for(int p=0;p<a.length;p++) if((a[p]&0xffffff)!=0x68a29b)
                assertEquals(a[p],b[p],"ice moved");
            assertEquals(0xff60b5b2,b[n*128+40]);
            assertEquals(0xff68a29b,b[n*128+216]);
            var colors=new java.util.HashSet<Integer>();
            for(int x=41;x<216;x++) {
                int p=n*128+x;
                colors.add(b[p]);
                assertTrue(Math.abs((b[p]&255)-(b[p-1]&255))<10,"hard tint step");
            }
            assertTrue(colors.size()>=6);
        }
    }

    @Test void clearRiverInkRequiresTheExactBiomeAndFineWaterEvidence() {
        var fine=camera(false,0,0,0);
        var coarse=camera(false,0,0,1);
        var clear=reach("realistic_worldgen:clear_river",AtlasSample.WATER);
        var ordinary=reach("minecraft:river",AtlasSample.WATER);
        assertArrayEquals(AtlasInk.survey(128,coarse,ordinary),AtlasInk.survey(128,coarse,clear));
        for(String id:List.of("minecraft:ocean","other:clear_river"))
            assertArrayEquals(AtlasInk.survey(128,fine,ordinary),AtlasInk.survey(128,fine,reach(id,AtlasSample.WATER)));
        assertArrayEquals(AtlasInk.survey(128,fine,reach("minecraft:river",0)),
                AtlasInk.survey(128,fine,reach("realistic_worldgen:clear_river",0)));
        assertArrayEquals(AtlasInk.survey(128,fine,ordinary,java.util.Map.of(0L,new AtlasShores.Mask(0,0))),
                AtlasInk.survey(128,fine,clear,java.util.Map.of(0L,new AtlasShores.Mask(0,0))));
    }

    @Test void navigationLeavesWholeTreeStampsOutsideItsFootprint() {
        int n=192,color=0xffde2266;
        byte[] mask=new byte[n*n];
        java.util.Arrays.fill(mask,(byte)4);
        int[] sheet=new int[112*16],out=new int[n*n];
        java.util.Arrays.fill(sheet,color);
        var arrow=new MapRaster.Marker(0,0,0,MapRaster.Marker.Shape.PLAYER,0);
        new AtlasPress().print(n,camera(false,0,0,0),mask,out,sheet,null,null,null,false,List.of(arrow));
        int total=0;
        for(int y=0;y<n;y++) for(int x=0;x<n;x++) if((out[y*n+x]&0xffffff)==(color&0xffffff)) {
            total++;
            assertFalse(x>=86&&x<106&&y>=86&&y<106);
        }
        assertTrue(total>0);
        assertEquals(0,total%256);
    }

    @Test void headingRotatesOnTheSameGridWithoutBleedingIntoTheDot() {
        var sheet=new int[64*16];
        for(int y=0;y<16;y++) {
            for(int x=0;x<16;x++) sheet[y*64+x]=1+y*16+x;
            java.util.Arrays.fill(sheet,y*64+16,y*64+64,9999);
        }
        for(int y=-8;y<8;y++) for(int x=-8;x<8;x++) {
            assertEquals(sheet[(8+y)*64+8+x],AtlasInk.headingInk(sheet,x,y,1,0));
            assertEquals(sheet[(7-x)*64+8+y],AtlasInk.headingInk(sheet,x,y,0,1));
            assertEquals(sheet[(7-y)*64+7-x],AtlasInk.headingInk(sheet,x,y,-1,0));
        }
        double diagonal=Math.sqrt(.5);
        for(int y=-11;y<11;y++) for(int x=-11;x<11;x++)
            assertTrue(AtlasInk.headingInk(sheet,x,y,diagonal,diagonal)<=256);
    }

    @Test void zoomChangesDensityWithinThePageBudget() {
        assertEquals(366,AtlasBook.fit(720,420).size());
        assertEquals(512,AtlasBook.fit(3840,2160).size());
        assertTrue(AtlasPress.density(128)>AtlasPress.density(768));
        assertTrue(AtlasPress.density(768)>AtlasPress.density(3072));
    }

    @Test void aWaterfallIsOneRealSiteAndOutranksTheRiverLabel() {
        var fall=cell(0,0,"realistic_worldgen:cascade_gorge",AtlasSample.WATERFALL|AtlasSample.RIVER,1);
        var names=AtlasPlaces.names(List.of(fall),63);
        assertEquals(1,names.size());
        assertTrue(names.getFirst().text().endsWith(" Falls"));
        var mask=new byte[128*128];
        java.util.Arrays.fill(mask,(byte)7);
        var pixels=new int[mask.length];
        int[] art=new int[128*16];
        for(int y=0;y<16;y++) java.util.Arrays.fill(art,y*128,y*128+16,0xffcc3388);
        var press=new AtlasPress(art,null,null);
        for(int i=0;i<2;i++) {
            press.print(128,camera(false,0,0,0),mask,pixels,null,null,null,null,false,List.of(),i==0?List.of():List.of(fall));
            assertEquals(i*256,java.util.Arrays.stream(pixels).filter(x->x==0xffcc3388).count());
        }
    }

    @Test void wetBiomesNeverFlattenTheUnderlyingShore() {
        String[] wet={"blue_hole","bioluminescent_bay","kelp_forest","blackwater_river","bubble_lakes","meltwater_river","tufa_river"};
        for(int i=0;i<wet.length;i++) {
            var id="realistic_worldgen:"+wet[i];
            byte k=AtlasInk.kind(cell(0,0,id,AtlasSample.WATER,1).sample(),63);
            assertEquals(18+i,k&63);
            assertTrue(AtlasPress.wet(k));
            assertFalse(AtlasPress.wet(AtlasInk.kind(cell(0,0,id,0,1).sample(),63)));
        }
    }

    @Test void plainsMarkOnlySurveyedDryGrassland() {
        var cam=camera(false,0,0,0);
        for(String biome:List.of("minecraft:plains","minecraft:sunflower_plains")) {
            assertEquals(41,AtlasInk.kind(cell(0,0,biome,0,1).sample(),63));
            assertEquals(9,AtlasInk.kind(cell(0,0,biome,AtlasSample.SNOW,1).sample(),63));
            for(int flags:new int[]{0,AtlasSample.RIVER}) {
                var site=cell(0,0,biome,flags,1);
                assertEquals(flags==0?41:7,AtlasInk.kind(site.sample(),63));
                var scene=new MapRaster.Scene(List.of(site),List.of());
                byte[] mask=AtlasInk.survey(128,cam,scene,java.util.Map.of(0L,new AtlasShores.Mask(0x1818181818181818L,0)));
                for(int y=0;y<128;y++) for(int x=0;x<128;x++) {
                    boolean surveyed=x>=64&&x<80&&y>=64&&y<80;
                    assertEquals(!surveyed?0:x>=70&&x<74?7:41,mask[y*128+x]);
                }
            }
        }
        assertEquals(8,AtlasInk.kind(cell(0,0,"minecraft:meadow",0,1).sample(),63));
        assertEquals(9,AtlasInk.kind(cell(0,0,"minecraft:snowy_plains",0,1).sample(),63));
    }

    @Test void plainsUseAllThreeGrassStamps() throws java.io.IOException {
        try(var stream=getClass().getResourceAsStream("/assets/realistic_worldgen/textures/gui/atlas_plains.png")) {
            assertNotNull(stream);
            var image=javax.imageio.ImageIO.read(stream);
            assertEquals(48,image.getWidth());
            assertEquals(16,image.getHeight());
            var tiles=new java.util.HashSet<Integer>();
            for(int i=0;i<3;i++) {
                int[] tile=image.getRGB(i*16,0,16,16,null,0,16);
                assertTrue(java.util.Arrays.stream(tile).anyMatch(p->(p>>>24)>=128));
                assertTrue(tiles.add(java.util.Arrays.hashCode(tile)));
            }
        }
        int n=384;
        var mask=new byte[n*n];
        java.util.Arrays.fill(mask,(byte)AtlasInk.PLAINS);
        int[] tags=new int[48*16],out=new int[n*n];
        for(int i=0;i<3;i++) tags[48*8+8+16*i]=0xffbc2310+i;
        var press=new AtlasPress(null,null,null,null,tags);
        press.print(n,camera(false,0,0,0),mask,out,null,null,null,null);
        for(int ink:new int[]{0xffbc2310,0xffbc2311,0xffbc2312})
            assertTrue(java.util.Arrays.stream(out).anyMatch(p->p==ink));
    }

    @Test void allFortyOneLegendEntriesCanBeReached() {
        var all=AtlasBook.KEY.clone();
        java.util.Arrays.sort(all);
        assertArrayEquals(java.util.stream.IntStream.rangeClosed(1,41).toArray(),all);
        var book=AtlasBook.fit(720,420);
        assertEquals(4,book.pages());
        assertEquals(11,book.firstKey(1));
        assertTrue(java.util.Arrays.stream(AtlasBook.KEY,0,book.firstKey(1)).anyMatch(k->k==41));
        assertTrue(java.util.Arrays.stream(AtlasBook.KEY,0,book.firstKey(1)).anyMatch(k->k==8));
        for(int size=212;size<=512;size++) {
            var layout=new AtlasBook(0,0,size,140);
            assertEquals(0,layout.firstKey(0));
            assertEquals(41,layout.firstKey(layout.pages()));
            for(int p=0;p<layout.pages();p++) {
                int rows=layout.firstKey(p+1)-layout.firstKey(p);
                assertTrue(rows>=41/layout.pages()&&rows<=(41+layout.pages()-1)/layout.pages());
                assertTrue((size>245?105:97)+16*rows<=size-85);
            }
        }
        assertEquals(6,book.command(book.x()+book.size()+24+book.page()/2-38,book.y()+96));
        assertEquals(7,book.command(book.x()+book.size()+24+book.page()/2+38,book.y()+96));
    }
}
