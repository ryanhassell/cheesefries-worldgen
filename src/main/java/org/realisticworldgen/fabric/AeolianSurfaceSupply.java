package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.AeolianDustBridge;

import java.util.ArrayList;
import java.util.List;

/** Captures one finite, source-owned mobile veneer from modeled sand that the surface pass actually generated. */
public final class AeolianSurfaceSupply {
    public static final double MOBILE_DEPTH_METERS=.005;
    public record Authority(String materialSourceId,long endStep,double cellAreaM2,double bulkDensityKgM3) {
        public Authority {if(materialSourceId==null||materialSourceId.isBlank()||materialSourceId.length()>96||endStep<0||!finite(cellAreaM2)||!finite(bulkDensityKgM3)||cellAreaM2<=0||bulkDensityKgM3<=0)throw new IllegalArgumentException("invalid aeolian surface authority");}
    }
    /** Generated sand depth is the surface pass receipt; modeled sand is its finite aeolian-layer provenance. */
    public record Surface(long cellId,double modeledSandMeters,int generatedSandDepth,boolean exposed,double erodibility) {
        public Surface {if(!finite(modeledSandMeters)||!finite(erodibility)||modeledSandMeters<0||generatedSandDepth<0||erodibility<0||erodibility>1)throw new IllegalArgumentException("invalid aeolian surface cell");}
    }
    public record Capture(AeolianDustBridge.State state,AeolianDustBridge.Wetness wetness,double capturedKg) {}
    private AeolianSurfaceSupply() {}

    /** Fails atomically unless material order, wetness selection, source and cursor all describe the same stencil. */
    public static Capture capture(SurfaceWetnessSavedData wetnessData,SurfaceWetnessAeolianAdapter.Selection selection,
                                  SurfaceWetnessAeolianAdapter.Authority wetnessAuthority,Authority authority,List<Surface> surfaces) {
        if(selection==null||wetnessAuthority==null||authority==null||surfaces==null||surfaces.size()!=selection.cellIds().size()
                ||selection.identity()!=wetnessAuthority.selectionId())throw new IllegalArgumentException("surface supply selection does not match wetness authority");
        var material=new ArrayList<AeolianDustBridge.Material>(surfaces.size());double captured=0;
        for(int i=0;i<surfaces.size();i++){var surface=surfaces.get(i);if(surface.cellId()!=selection.cellIds().get(i))throw new IllegalArgumentException("surface supply order does not match wetness selection");
            double depth=surface.exposed()&&surface.generatedSandDepth()>0?Math.min(surface.modeledSandMeters(),MOBILE_DEPTH_METERS):0;
            double loose=depth*authority.cellAreaM2()*authority.bulkDensityKgM3();captured+=loose;
            material.add(new AeolianDustBridge.Material(loose,0,loose>0?surface.erodibility():0));}
        String source=authority.materialSourceId()+"/selection/"+Long.toUnsignedString(selection.identity());
        var state=new AeolianDustBridge.State(source,wetnessAuthority.wetnessSourceId(),authority.endStep(),selection.width(),selection.height(),material);
        var wetness=SurfaceWetnessAeolianAdapter.project(wetnessData,state,selection,wetnessAuthority);
        return new Capture(state,wetness,captured);
    }
    private static boolean finite(double value){return Double.isFinite(value);}
}
