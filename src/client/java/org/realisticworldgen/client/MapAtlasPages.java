package org.realisticworldgen.client;

import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.fabric.AtlasPackets;

import java.util.ArrayList;
import java.util.List;

/** Assemble a survey without invalidating an identical render on every five-second refresh. */
final class MapAtlasPages {
    private final List<AtlasStore.Cell> cells=new ArrayList<>();
    private AtlasPackets.View matching;

    void begin(AtlasPackets.View current) {
        cells.clear();
        matching=current;
    }

    int size() {return cells.size();}

    void add(AtlasSample sample,long explored) {
        // Compare after client biome tinting, one packet page at a time.
        // Do not walk all 4096 cells at completion or on a render tick.
        if(matching!=null) {
            if(cells.size()<matching.points().size()) {
                var old=matching.points().get(cells.size());
                if(old.explored()==explored&&old.sample().equals(sample)) {
                    cells.add(old);
                    return;
                }
            }
            matching=null;
        }
        cells.add(new AtlasStore.Cell(sample,explored));
    }

    AtlasPackets.View finish(AtlasPackets.View current,AtlasPackets.View last) {
        var prior=matching;
        matching=null;
        // Reuse the immutable points only after every incoming cell matched.
        // Always commit the server's latest header, even on a cache hit.
        if(prior!=null&&prior.points().size()==cells.size()) {
            if(prior==current&&prior.withPoints(List.of()).equals(last.withPoints(List.of()))) return prior;
            return last.withPoints(prior.points());
        }
        return last.withPage(last.page(),true,cells);
    }

    // A cached view may seed comparisons on reopen. It never supplies an
    // unreceived sample, permission, marker or part of the response header.
    static AtlasPackets.View comparison(AtlasPackets.View cached,AtlasPackets.View packet) {
        return cached!=null&&cached.last()&&cached.dimension().equals(packet.dimension())
                &&cached.side()==packet.side()&&cached.topology()==packet.topology()
                &&cached.level()==packet.level()&&cached.debug()==packet.debug()
                &&cached.shared()==packet.shared()?cached:null;
    }

    // The worker only paints terrain and fixed markers. Token, player position
    // and global survey count are live UI data. Keep an in-flight source valid
    // when only those fields change. Never compare the cell list on a frame.
    static AtlasPackets.View raster(AtlasPackets.View previous,AtlasPackets.View next) {
        return previous!=null&&previous.points()==next.points()&&comparison(previous,next)!=null
                &&previous.seaLevel()==next.seaLevel()&&previous.spawnKnown()==next.spawnKnown()
                &&previous.spawnX()==next.spawnX()&&previous.spawnZ()==next.spawnZ()
                &&previous.others().equals(next.others())?previous:next;
    }
}
