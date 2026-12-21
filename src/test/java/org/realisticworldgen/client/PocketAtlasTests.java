package org.realisticworldgen.client;

import java.util.List;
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

    @Test void landIsOnePageAndWaterCornersFollowAContour() {
        int n=128;
        var mask=new byte[n*n];
        for(int i=0;i<mask.length;i++) mask[i]=(byte)(i%n<64?1:6);
        int[] pixels=new int[n*n];
        var press=new AtlasPress();
        press.print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        for(int x=20;x<108;x++) assertEquals(pixels[64*n+20],pixels[64*n+x]);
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

    @Test void diagonalWaterKeepsAnOpenChannelAndTheExplorationFrontFades() {
        int n=128;
        var mask=new byte[n*n];
        for(int y=0;y<n;y++) {
            for(int x=24;x<n;x++) mask[y*n+x]=(byte)(x/16==y/16?7:1);
        }
        int[] pixels=new int[n*n];
        new AtlasPress().print(n,camera(false,0,0,0),mask,pixels,null,null,null,null);
        for(int i=48;i<80;i++) assertEquals(pixels[55*n+55],pixels[i*n+i]);
        assertEquals(0,pixels[64*n+23]>>>24);
        assertTrue((pixels[64*n+24]>>>24)<32);
        assertTrue((pixels[64*n+26]>>>24)<(pixels[64*n+32]>>>24));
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
        var close=AtlasInk.survey(128,cam,view,java.util.Map.of(0L,0x1818181818181818L,1L,-1L));
        for(int y=0;y<128;y++) for(int x=0;x<128;x++) {
            int p=y*128+x;
            if(x>=64&&x<80&&y>=64&&y<80) {
                assertEquals(7,normal[p]);
                assertEquals(x>=70&&x<74?7:8,close[p]);
            } else assertEquals(0,close[p]);
        }
        assertArrayEquals(normal,AtlasInk.survey(128,cam,view,java.util.Map.of()));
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
}
