package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.AtlasPackets.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** One optional validator for an already cached pocket survey. Client thread
 * only. Completing a retired job can never republish a view or its stamp. */
final class MapAtlasReopen {
    private WeakReference<View> prior=new WeakReference<>(null);
    private WeakReference<Executor> owner=new WeakReference<>(null);
    private CompletableFuture<Stamp> stamp;

    // Reuse only geometry on a same-connection reopen without a season
    // window. Access and content still require a fresh server confirmation.
    MapProjection.Surface surface(String dimension) {
        var view=prior.get();
        if(view==null||!view.dimension().equals(dimension)) return null;
        return view.topology()==1?MapProjection.wrapped(view.side()):MapProjection.bounded(view.side());
    }

    // Keep one background without markers or artwork. The worker checks
    // the freshly measured shoreline before using its terrain colors.
    private record Opening(WeakReference<View> source,MapRaster.Camera camera,int size,AtlasPress.Ground ground) {}
    private Opening opening;

    AtlasPress.Ground ground(View view,MapRaster.Camera camera,int size) {
        if(view==null||!Stamp.worthwhile(view)) return null;
        if(opening==null||opening.size()!=size||!camera.equals(opening.camera())
                ||!sameSurvey(opening.source().get(),view))
            opening=new Opening(new WeakReference<>(view),camera,size,new AtlasPress.Ground());
        else if(!opening.source().refersTo(view))
            opening=new Opening(new WeakReference<>(view),camera,size,opening.ground());
        return opening.ground();
    }

    void clear() {prior.clear();owner.clear();stamp=null;opening=null;}

    // A preview borrows a live header. Only the cached object can be offered on reopen.
    void prepare(View shown,View cached,Executor worker) {
        if(sameSurvey(cached,shown)) prepare(cached,worker);
    }

    private static boolean sameSurvey(View cached,View view) {
        return cached!=null&&view!=null&&view.last()&&cached.points()==view.points()
                &&cached.seaLevel()==view.seaLevel()&&MapAtlasPages.comparison(cached,view)!=null;
    }

    // Start after upload, never on the path to the first useful page.
    void prepare(View view,Executor worker) {
        if(view==null||!Stamp.worthwhile(view)) return;
        // shutdownNow can discard queued work without completing its future.
        if(follow(view)&&(stamp.isDone()||owner.refersTo(worker))) return;
        prior=new WeakReference<>(view);
        owner=new WeakReference<>(worker);
        stamp=CompletableFuture.supplyAsync(()->Stamp.of(view),worker);
    }

    // A heartbeat may update player position without triggering another upload.
    boolean follow(View view) {
        var old=prior.get();
        if(!sameSurvey(old,view)||stamp.isCompletedExceptionally()) return false;
        if(old!=view) {
            prior=new WeakReference<>(view);
            if(opening!=null&&opening.source().refersTo(old))
                opening=new Opening(prior,opening.camera(),opening.size(),opening.ground());
        }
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
