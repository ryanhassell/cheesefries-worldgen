package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerTraps;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverFeatures;

/** The transported gold, its fining distance and its silver must all come from the
 *  channel under the bed. A bend can leave its drainage cell halfway through a bar. */
record RiverGold(PlanetModel model,PlacerGold.Inputs grid) implements PlacerGold.Inputs {
    static PlacerGold.Inputs of(PlanetModel model) {
        return model.deriveOnce(PlacerGold.Inputs.class,()->new RiverGold(model,PlacerGold.Inputs.of(model)));
    }

    @Override public int cell(int x,int z) {return feeder(x,z,grid.cell(x,z));}

    int feeder(int x,int z,int local) {
        // The terrain pass already cached the owner with the column. No search upstream.
        long key=model.channelOwner(x,z);
        if(key==ChannelLayer.NO_OWNER||RiverFeatures.isRill(key)) return local;
        int reach=ChannelLayer.reachOf(key);
        if(reach==local) return local;
        var s=column(x,z);
        if(!(s.channelDistance()<1)||!Double.isFinite(s.water())||Math.floor(s.water())<=Math.floor(s.height())
                ||!PlacerGold.wet(seaLevel(),s)||RiverTypes.standingWater(model,x,z,s)) return local;
        return reach;
    }

    @Override public long seed() {return grid.seed();}
    @Override public int seaLevel() {return grid.seaLevel();}
    @Override public double gold(int cell) {return grid.gold(cell);}
    @Override public int reach(int cell) {return grid.reach(cell);}
    @Override public double diamond(int cell) {return grid.diamond(cell);}
    @Override public PlanetModel.Sample column(int x,int z) {return grid.column(x,z);}
    @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s) {return grid.traps(x,z,s);}
    @Override public double confluence(int cell) {return grid.confluence(cell);}
    @Override public boolean boulder(int x,int z,PlanetModel.Sample s) {return grid.boulder(x,z,s);}
}
