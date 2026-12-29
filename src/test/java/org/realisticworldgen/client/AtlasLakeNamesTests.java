package org.realisticworldgen.client;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.atlas.AtlasSample.*;

class AtlasLakeNamesTests {
    private static AtlasSample reading(int x,int z,int flags,String biome) {
        return new AtlasSample(x,z,(flags&WATER)==0?82:80,75,0,0,biome,
                0,0,0,0,0,0,0,0,0,0,flags).publicView();
    }

    static AtlasSample bank(int x,int z,int flags) {
        return reading(x,z,flags,"realistic_worldgen:glacial_flour_lakes");
    }

    static void survey(AtlasStore book,boolean ice) throws Exception {
        for(int z=-4;z<8;z++) for(int x=0;x<12;x++) {
            if(x==2&&z==2) continue;
            book.record(x<4?reading(x,z,0,"minecraft:plains"):
                    reading(x,z,WATER|LAKE|(ice?SNOW:0),"minecraft:snowy_plains"));
        }
    }

    static AtlasPlaces.Place lake(List<AtlasStore.Cell> page) {
        var labels=AtlasPlaces.names(page,63).stream().filter(p->p.type().equals("lake")).toList();
        assertEquals(1,labels.size());
        return labels.getFirst();
    }

    @Test void completingADryBankCannotPullTheLabelOffSurveyedIce(@TempDir Path dir) throws Exception {
        try(var book=new AtlasStore(dir,16384,m->fail(m))) {
            survey(book,true);
            var partial=book.view(0,0,2);
            var prior=lake(partial);
            assertEquals(143,book.explored());
            book.record(bank(2,2,SNOW));
            var full=book.view(0,0,2);
            assertEquals(144,book.explored());
            assertEquals(partial.size(),full.size());
            assertTrue(full.stream().allMatch(c->c.explored()==16));
            var camera=new MapCamera(MapProjection.bounded(16384));
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.lookAt(0,0,false);
            camera.zoomTo(2560,false);
            var view=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),camera.atlasLevel());
            assertEquals(2,view.level());
            var mask=AtlasInk.survey(306,view,new MapRaster.Scene(full,List.of()));
            for(var points:List.of(full,full.reversed())) {
                var label=lake(points);
                var p=WrappedMap.screen(306,view,label.x(),label.z());
                byte at=mask[(int)p[1]*306+(int)p[0]];
                assertTrue(AtlasPress.wet(at)&&(at&AtlasInk.FROZEN)!=0,"Lake name moved onto dry ground");
                assertEquals(prior,label);
            }
        }
    }

    private static AtlasStore.Cell cell(int x,int flags) {
        return new AtlasStore.Cell(bank(x,0,flags),1);
    }

    @Test void preferMeasuredLakeThenWaterAndKeepBiomeOnlyNames() {
        var dry=cell(0,SNOW);
        var old=lake(List.of(dry,cell(1,0)));
        assertEquals(8,old.x());
        assertTrue(AtlasPlaces.names(List.of(dry),63).isEmpty());
        var water=cell(2,WATER);
        assertEquals(40,lake(List.of(dry,water)).x());
        for(int flags:new int[]{LAKE,LAKE|WATER,LAKE|SNOW,LAKE|WATER|SNOW}) {
            var page=List.of(dry,water,cell(4,flags),cell(6,flags));
            for(var points:List.of(page,page.reversed())) {
                var name=lake(points);
                assertEquals(72,name.x());
                assertEquals(old.text(),name.text());
                assertTrue(name.water());
            }
        }
    }
}
