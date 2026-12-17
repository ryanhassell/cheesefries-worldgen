package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlanetModel;

/** R247. The bounded biome-source search {@code /planet locate biome} falls back to for a biome no site list names, which is
 *  every vanilla biome the climate table, the shore and the ecoregions hand out.
 *
 *  Vanilla's {@code /locate biome} also works on a planet, since it asks the same biome source, but it samples every 64
 *  blocks of height at each point and so spends most of its calls in rock. This asks the planet model where the surface is
 *  and samples there and at two depths (forty blocks under the surface, and forty under zero, where vanilla's deep cave
 *  biomes are), ring by ring outward, and stops at the ring holding the nearest hit. The spacing grows with the radius so a
 *  search never costs more than about 65,000 points (three biome calls each). */
final class BiomeSearch {
    private BiomeSearch() {}
    @FunctionalInterface interface Probe {boolean at(int x,int y,int z);}
    record Outcome(PlanetSites.Hit site,boolean complete,int step,double reached) {}
    static final int MIN_STEP=32,RINGS=128,DEPTH=40;

    static int step(int radius) {return Math.max(MIN_STEP,Math.ceilDiv(radius,RINGS));}

    static Outcome nearest(PlanetModel model,Probe biome,double originX,double originZ,int radius,int minY,long deadline) {
        return nearest(model,biome,originX,originZ,radius,minY,deadline,step(radius),new int[]{0,-DEPTH},true);
    }
    /** The deep search, {@code /planet locate deep}: every {@code step} blocks, at the surface and at each of {@code depths}
     *  blocks relative to it, plus forty under zero when {@code deepCaves}. Asked for from play, to find biomes too small or
     *  too rare for the site lists' sampling or the coarse spacing above to land on, such as a bioluminescent bay. */
    static Outcome nearest(PlanetModel model,Probe biome,double originX,double originZ,int radius,int minY,long deadline,int step,int[] depths,boolean deepCaves) {
        int cx=(int)Math.floor(originX),cz=(int)Math.floor(originZ);
        PlanetSites.Hit best=null;
        for(int ring=0;(long)ring*step<=radius;ring++) {
            // A square ring's corners lie further out than the next ring's sides, so the search goes on until no ring can
            // hold anything nearer than the best hit.
            if(best!=null&&ring*step>best.distance()) break;
            if(System.nanoTime()>deadline) return new Outcome(best,best!=null,step,Math.max(0,(ring-1)*step));
            for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) {
                if(Math.max(Math.abs(dx),Math.abs(dz))!=ring) continue;
                int x=cx+dx*step,z=cz+dz*step;
                double d=Math.hypot(x+.5-originX,z+.5-originZ);
                if(d>radius||best!=null&&d>=best.distance()) continue;
                var s=model.column(x,z);
                int top=(int)Math.floor(Double.isFinite(s.water())&&s.water()>s.height()?s.water():s.height());
                int[] heights=new int[depths.length+(deepCaves?1:0)];
                for(int i=0;i<depths.length;i++) heights[i]=top+1+depths[i];
                if(deepCaves) heights[depths.length]=-DEPTH;
                for(int y:heights) {
                    if(y<minY+1||y>top+1) continue;
                    if(biome.at(x,y,z)) {
                        best=new PlanetSites.Hit(new PlanetSites.Site(x,y,z,y==top+1?"at the surface":"underground: the biome's depth, not a cleared space"),d);
                        break;
                    }
                }
            }
        }
        return new Outcome(best,true,step,radius);
    }
}
