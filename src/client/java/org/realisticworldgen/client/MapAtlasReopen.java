package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.fabric.AtlasPackets.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** One optional validator for an already cached pocket survey. Client thread
 * only. Completing a retired job can never republish a view or its stamp. */
final class MapAtlasReopen {
    private WeakReference<View> prior=new WeakReference<>(null);
    private CompletableFuture<Stamp> stamp;

    // Reuse only geometry on a same-connection reopen without a season
    // window. Access and content still require a fresh server confirmation.
    MapProjection.Surface surface(String dimension) {
        var view=prior.get();
        if(view==null||!view.dimension().equals(dimension)) return null;
        return view.topology()==1?MapProjection.wrapped(view.side()):MapProjection.bounded(view.side());
    }

    void clear() {prior.clear();stamp=null;}

    // Start after upload, never on the path to the first useful page.
    void prepare(View view,Executor worker) {
        if(view==null||!Stamp.worthwhile(view)) return;
        var old=prior.get();
        if(old==view||follow(view)) return;
        prior=new WeakReference<>(view);
        stamp=CompletableFuture.supplyAsync(()->Stamp.of(view),worker);
    }

    // A heartbeat may update player position without triggering another upload.
    boolean follow(View view) {
        var old=prior.get();
        if(old==null||old.points()!=view.points()||old.seaLevel()!=view.seaLevel()
                ||MapAtlasPages.comparison(old,view)==null||!stamp.isDone()||stamp.isCompletedExceptionally()) return false;
        prior=new WeakReference<>(view);
        return true;
    }

    Check offer(Request request,View cached) {
        if(request.rebuild()||cached==null||cached!=prior.get()||stamp.isCompletedExceptionally()) return null;
        var ready=stamp.getNow(null);
        return ready==null?null:new Check(request,ready);
    }

    View restore(Check check,Unchanged reply,View cached) {
        var header=reply.header();
        if(check==null||cached==null||cached!=prior.get()||check.request().token()!=header.token()
                ||!check.stamp().equals(reply.stamp())||!check.stamp().equals(stamp.getNow(null))
                ||cached.seaLevel()!=header.seaLevel()||MapAtlasPages.comparison(cached,header)==null) return null;
        return header.withPage(cached.page(),true,cached.points());
    }
}
