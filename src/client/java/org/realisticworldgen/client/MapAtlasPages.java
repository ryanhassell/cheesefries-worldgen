package org.realisticworldgen.client;

import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.fabric.AtlasPackets;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.util.ArrayList;
import java.util.List;

/** Assemble a survey without invalidating an identical render on every five-second refresh. */
final class MapAtlasPages {
    // The server throttles requests for 250 ms per player, including after
    // closing the book. Carry the client spacing across screen instances so a
    // rapid reopen waits a fraction of a second instead of the full retry.
    static final class RequestGate {
        private static final long SPACING=350_000_000L,REFRESH=5_000_000_000L;
        private boolean sent;
        private long previous;
        boolean ready(long now,boolean changed) {
            return !sent||now-previous>=(changed?SPACING:REFRESH);
        }
        void sent(long now) {previous=now;sent=true;}
    }

    private final List<AtlasStore.Cell> cells=new ArrayList<>();
    private AtlasPackets.View matching;
    private MapCamera focusedCamera;
    private String focusedDimension;

    // A cached chart can already be interactive before the first survey finishes.
    // Only a different dimension or a camera rebuilt for corrected geometry needs a new focus.
    boolean focusGlobeOnce(MapCamera camera,String dimension,double x,double z) {
        if(camera==focusedCamera&&dimension.equals(focusedDimension)) return false;
        camera.lookAt(x,z,false);
        focusedCamera=camera;
        focusedDimension=dimension;
        return true;
    }

    // Widget init cancels a held drag and free spin. The first header alone needs no rebuild.
    // Six-face labels can change even when both packets use the same bounded camera.
    static void refreshGlobeControls(MapCamera prior,MapCamera camera,boolean cubeLabels,int topology,Runnable rebuild) {
        if(prior!=camera||cubeLabels!=(topology==2)) rebuild.run();
    }

    // Use only the dimension's geometry to size the first survey. The atlas
    // reply still owns the topology, access and every visible terrain cell.
    static MapCamera openingCamera(MapCamera camera,SeasonWindow field) {
        return openingCamera(camera,field,null,null);
    }

    static MapCamera openingCamera(MapCamera camera,SeasonWindow field,MapAtlasReopen pocket,String dimension) {
        if(field==null||field.side()<4096||field.side()>1_048_576||field.side()%16!=0) {
            if(pocket==null) return camera;
            var known=pocket.surface(dimension);
            if(known!=null) return adopt(camera,known);
            // The loading page has no border information yet. Leave room to
            // pan beyond the largest planet, using wrapped request rounding for
            // negative blocks. The reply replaces it before printing terrain.
            return new MapCamera(MapProjection.wrapped(1_048_576+camera.side()));
        }
        return adopt(camera,field.wrapped()?MapProjection.wrapped(field.side()):MapProjection.bounded(field.side()));
    }

    static MapCamera adopt(MapCamera camera,MapProjection.Surface surface) {
        // Keep zoom and mode chosen while the pages were in flight.
        if(surface.equals(camera.surface())) return camera;
        var next=new MapCamera(surface);
        next.lookAt(camera.centerX(),camera.centerZ(),false);
        return next;
    }

    void begin(AtlasPackets.View current) {
        cells.clear();
        matching=current;
    }

    int size() {return cells.size();}

    void add(AtlasSample sample,long explored) {
        add(sample,explored,null);
    }

    void add(AtlasStore.Cell cell) {
        add(cell.sample(),cell.explored(),cell);
    }

    private void add(AtlasSample sample,long explored,AtlasStore.Cell original) {
        // Compare after any client biome tinting, one packet page at a time.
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
        cells.add(original!=null?original:new AtlasStore.Cell(sample,explored));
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

    // Player visibility, spawn and exploration count are global to this atlas.
    // Only the terrain footprint comes from the chosen window. In particular a
    // zoom back to cached ground must not restore a revoked player marker.
    static AtlasPackets.View withHeader(AtlasPackets.View ground,AtlasPackets.View live) {
        if(ground==null||live==null||!ground.last()||!live.last()
                ||!ground.dimension().equals(live.dimension())||ground.side()!=live.side()
                ||ground.topology()!=live.topology()||ground.debug()!=live.debug()||ground.shared()!=live.shared())
            return null;
        return new AtlasPackets.View(live.token(),live.dimension(),live.side(),live.topology(),
                live.seaLevel(),ground.level(),live.debug(),live.shared(),live.explored(),
                live.playerX(),live.playerZ(),live.spawnX(),live.spawnZ(),live.spawnKnown(),live.others(),
                ground.page(),true,ground.points());
    }

    // Withdraw missing players as soon as the server says so. New positions and
    // new names still wait for the complete response, as does the terrain.
    static AtlasPackets.View retainPlayers(AtlasPackets.View shown,AtlasPackets.View packet) {
        if(shown==null||shown.others().isEmpty()||shown.others().equals(packet.others())) return shown;
        var keep=shown.others().stream().filter(pin->stillTracked(shown,packet,pin)).toList();
        return keep.size()==shown.others().size()?shown:shown.withOthers(keep);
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

    // Terrain retains the latest marker set even on a header-only refresh.
    // LOD and position may change during a drag; topology and access must match.
    static AtlasPackets.View displayedMarkers(MapFramePolicy.Source uploaded,AtlasPackets.View terrain) {
        if(uploaded==null||terrain==null||!(uploaded.atlas() instanceof AtlasPackets.View shown)) return null;
        if(shown==terrain) return shown;
        return shown.side()==terrain.side()&&shown.topology()==terrain.topology()
                &&shown.debug()==terrain.debug()&&shown.shared()==terrain.shared()
                &&shown.dimension().equals(terrain.dimension())?shown:null;
    }

    static boolean stillTracked(AtlasPackets.View shown,AtlasPackets.View terrain,AtlasPackets.PlayerMarker pin) {
        if(shown==terrain) return true;
        // Only while a replacement is pending. The packet caps this list at 32.
        for(var player:terrain.others()) if(player.name().equals(pin.name())) return true;
        return false;
    }
}
