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
        // Compare every header field, including grants, markers and request
        // token. A cache switch between pages also breaks the identity match.
        if(prior!=null&&prior==current&&prior.points().size()==cells.size()
                &&prior.withPoints(List.of()).equals(last.withPoints(List.of()))) return prior;
        return last.withPage(last.page(),true,cells);
    }
}
