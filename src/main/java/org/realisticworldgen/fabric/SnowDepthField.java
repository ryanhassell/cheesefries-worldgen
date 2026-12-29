package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;

import java.util.function.IntToDoubleFunction;

/**
 * The drawn snow depth as a continuous field over the planet's model cells (SX-9, S9). Per-cell depth made a straight step at
 * every cell border (on MEDIUM a line every 128 blocks); here the depth at a block is the bilinear blend of the depths of the
 * four model-cell centres around it, and the drift threshold uses ONE salt for the whole level, so the patch field is
 * continuous as well. Pure: no level, no clock; the weather projection and the thaw both call it, so they never disagree by a layer.
 *
 * <p>A neighbour that is on another cube face, or off a bounded map is replaced by the block's own cell, so
 * the blend never reads across a topology seam it cannot walk (a rare step remains there; see the S9 risk R5).
 * Missing snow records inside the map contribute no weight. A recorded zero is a measured bare patch.
 */
final class SnowDepthField {
    private SnowDepthField() {}

    /** The cell depth marking "no value for this cell"; the block's own cell then stands in. */
    static final double UNAVAILABLE=Double.NaN;

    /**
     * Bilinear blend, at the block position (blockX, blockZ), of {@code value} over the four cell centres around it.
     * At a cell centre the result is exactly that cell's value. NaN when the block's own cell has no value.
     */
    static double blend(PlanetGrid grid,double blockX,double blockZ,IntToDoubleFunction value) {
        int own=grid.cellAt(blockX,blockZ);
        double ownValue=value.applyAsDouble(own);
        if(Double.isNaN(ownValue))return Double.NaN;
        var p=grid.facePoint(blockX,blockZ);
        int n=grid.n;
        double gx=(p.u()+1)*.5*n-.5,gz=(p.v()+1)*.5*n-.5;
        int x0=(int)Math.floor(gx),z0=(int)Math.floor(gz);
        double tx=gx-x0,tz=gz-z0;
        int face=grid.face(own);
        double v00=corner(grid,face,x0,z0,own,ownValue,value),v10=corner(grid,face,x0+1,z0,own,ownValue,value),
                v01=corner(grid,face,x0,z0+1,own,ownValue,value),v11=corner(grid,face,x0+1,z0+1,own,ownValue,value);
        if(Double.isNaN(v00)||Double.isNaN(v10)||Double.isNaN(v01)||Double.isNaN(v11)) {
            // Substituting the owner for a missing corner switches that corner abruptly
            // at the cell border. Renormalize the same four weights over known records.
            // The owner is present and always has positive weight.
            double weight=0,sum=0;
            if(!Double.isNaN(v00)){double w=(1-tx)*(1-tz);weight+=w;sum+=w*v00;}
            if(!Double.isNaN(v10)){double w=tx*(1-tz);weight+=w;sum+=w*v10;}
            if(!Double.isNaN(v01)){double w=(1-tx)*tz;weight+=w;sum+=w*v01;}
            if(!Double.isNaN(v11)){double w=tx*tz;weight+=w;sum+=w*v11;}
            return sum/weight;
        }
        return (v00*(1-tx)+v10*tx)*(1-tz)+(v01*(1-tx)+v11*tx)*tz;
    }

    private static double corner(PlanetGrid grid,int face,int x,int z,int own,double ownValue,IntToDoubleFunction value) {
        int n=grid.n;int cell;
        if(x>=0&&z>=0&&x<n&&z<n)cell=grid.index(face,x,z);
        else if(grid.config.topology()==PlanetConfig.Topology.WRAPPED)cell=grid.index(face,x,z);
        else return ownValue;
        if(cell==own)return ownValue;
        return value.applyAsDouble(cell);
    }

    /** The drift threshold salt: one per level (the model fingerprint), never per cell, so the patches have no border. */
    static long salt(long levelFingerprint) {return levelFingerprint;}

    /**
     * Visible weather-snow layers (0..7) at a block: the drawn depth of each surrounding cell (the saturating
     * {@link SurfaceStormSnowVisualPolicy#drawnDepthMetres} of its pack), blended, then laid out by the level-wide drift threshold.
     * {@code packMetres} gives a cell's pack depth, or {@link #UNAVAILABLE}. Returns -1 when the block's own cell has no depth.
     */
    static int weatherLayers(PlanetGrid grid,int blockX,int blockZ,long position,long levelFingerprint,IntToDoubleFunction packMetres) {
        double drawn=blend(grid,blockX+.5,blockZ+.5,cell->{
            double pack=packMetres.applyAsDouble(cell);
            return Double.isNaN(pack)?Double.NaN:SurfaceStormSnowVisualPolicy.drawnDepthMetres(pack);
        });
        if(Double.isNaN(drawn))return -1;
        return SurfaceStormSnowVisualPolicy.sampledLayers(drawn,position,salt(levelFingerprint));
    }
}
