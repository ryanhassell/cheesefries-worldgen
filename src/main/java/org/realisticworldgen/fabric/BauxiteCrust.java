package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.PlanetModel;

/** NO-6. A thin clay seam in the barren part of a real lateritic cap.
 * The ordinary deposit pass owns the host, province, floor and first-claim checks. */
final class BauxiteCrust {
    private BauxiteCrust() {}

    static boolean inSheet(Deposit d,Deposits.Part part,int x,int y,int z) {
        if(d.type!=Deposits.Type.LATERITE_IRON||part!=Deposits.Part.GANGUE||d.promoted||d.anchor) return false;
        // Body-local coordinates keep the same inclined band on both sides of a wrapped seam.
        double dx=x+.5-d.x,dz=z+.5-d.z;
        if(Math.abs(dx)>5||Math.abs(dz)>5) return false;
        double u=dx*d.cos+dz*d.sin,v=-dx*d.sin+dz*d.cos;
        double along=u/4,across=v/2;
        return along*along+across*across<=1&&y==(int)Math.floor(d.y+d.p0*u+d.p1*v);
    }

    static boolean ground(double temperature,double moisture,double water,int sea,int top,int y) {
        return temperature>.28&&moisture>.60&&water==Double.NEGATIVE_INFINITY&&y>sea&&top>=y+2;
    }

    static boolean at(PlanetModel model,Deposit d,Deposits.Part part,int x,int y,int z,int top) {
        if(!inSheet(d,part,x,y,z)) return false;
        // Check the actual column too. A cap's edges can be in another climate cell or below a pool.
        int cell=model.grid.cellAt(x+.5,z+.5);
        return ground(model.temperature(cell),model.moisture(cell),model.column(x,z).water(),
                model.config.seaLevel(),top,y);
    }
}
