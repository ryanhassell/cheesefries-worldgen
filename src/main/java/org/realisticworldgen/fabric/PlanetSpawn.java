package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.server.level.PlayerSpawnFinder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SpawnSites;
import java.util.*;

public final class PlanetSpawn {
    private PlanetSpawn() {}
    private record Candidate(int x,int z,double score) {}
    /** How many of the best-scoring cells are kept to try. This was 16, and 16 is a number that works until
     *  the terrain moves: raising the lowlands at algorithm 32 left all sixteen of seed 847's best cells too
     *  close to water, and world creation failed outright. The candidates are cheap to rank; only the ones that
     *  pass the model's own dryness check go on to generate a chunk. */
    private static final int CANDIDATES=64;

    /** The ten starts the planet offers, 4 easy then 3 moderate then 3 hard, chosen over the whole planet from the seed
     *  ({@link SpawnSites}). The eventual block spawn is still verified by {@link #findAtSite} after the player chooses one. */
    public static List<org.realisticworldgen.planet.PlanetProgress.SpawnRecommendation> recommendations(PlanetModel model) {
        var out=new ArrayList<org.realisticworldgen.planet.PlanetProgress.SpawnRecommendation>();
        var sites=SpawnSites.of(model);
        for(var s:sites.sites())
            out.add(new org.realisticworldgen.planet.PlanetProgress.SpawnRecommendation(s.x(),s.z(),s.elevation(),s.title(),
                    s.description(),difficulty(s.tier()),s.brief(),s==sites.defaultSite()));
        return List.copyOf(out);
    }
    private static org.realisticworldgen.planet.PlanetProgress.SpawnDifficulty difficulty(SpawnSites.Tier tier) {
        return switch(tier) {
            case EASY -> org.realisticworldgen.planet.PlanetProgress.SpawnDifficulty.EASY;
            case MODERATE -> org.realisticworldgen.planet.PlanetProgress.SpawnDifficulty.MODERATE;
            case HARD -> org.realisticworldgen.planet.PlanetProgress.SpawnDifficulty.CHALLENGING;
        };
    }
    /** How far round an offered site the block search may look: about a cell and a half, so it stays in the same country. */
    private static int siteRadius(PlanetModel model) {return (int)Math.clamp(model.config.cellWidth()*1.5,192,1024);}
    private static Area areaOf(PlanetModel model,SpawnSites.Site site) {
        return new Area(site.x(),site.z(),siteRadius(model),site.elevation(),site.temperature());
    }
    /** The automatic spawn: the planet's best easy plains (else its best easy ground), found by the seed and not by the
     *  distance from the origin. The other easy and moderate sites are tried if the block search cannot stand a player on
     *  it, and the old search over the whole planet is the last resort, so a world is never left without a spawn. */
    public static BlockPos find(ServerLevel level,PlanetModel model) {
        var sites=SpawnSites.of(model);
        var areas=new ArrayList<Area>();
        for(var site:sites.defaultOrder()) areas.add(areaOf(model,site));
        areas.add(null);
        if(sites.defaultSite()!=null) RealisticWorldgen.LOGGER.info("[planet] default spawn site: {} ({}) at {}, {}{}",sites.defaultSite().title(),
                sites.defaultSite().zone(),sites.defaultSite().x(),sites.defaultSite().z(),sites.plainsAvailable()?"":" -- this planet has no plains start");
        return timed(level,model,areas).orElseThrow(()->new IllegalStateException("Planet spawn search could not establish a dry, collision-free spawn"));
    }
    /** Finds the best verified spawn inside the broad area selected on the creation map. */
    public static Optional<BlockPos> findInRegion(ServerLevel level,PlanetModel model,int centerX,int centerZ,int radius) {
        return timed(level,model,List.of(new Area(centerX,centerZ,radius)));
    }
    /** Finds a verified spawn at one of the offered sites, looking for the ground that site was chosen for. */
    public static Optional<BlockPos> findAtSite(ServerLevel level,PlanetModel model,SpawnSites.Site site) {
        return timed(level,model,List.of(areaOf(model,site)));
    }
    private static Optional<BlockPos> timed(ServerLevel level,PlanetModel model,List<Area> areas) {
        long started=System.nanoTime();long tiles=model.fineErosion().tilesComputed();
        // The stronghold rings first, timed on their own: the spawn chunk waits on them whatever else it waits on.
        var state=level.getChunkSource().getGeneratorState();
        state.ensureStructuresGenerated();
        for(var set:state.possibleStructureSets())
            if(set.value().placement() instanceof net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement rings)
                state.getRingPositionsFor(rings);
        long ringsDone=System.nanoTime();long ringTiles=model.fineErosion().tilesComputed();
        RealisticWorldgen.LOGGER.info("[planet] structure rings ready in {} ms; fine erosion tiles {} -> {}",(ringsDone-started)/1_000_000,tiles,ringTiles);
        try {
            for(var area:areas) {
                var found=search(level,model,area);
                if(found.isPresent()) return found;
            }
            return Optional.empty();
        }
        finally {
            RealisticWorldgen.LOGGER.info("[planet] spawn search {} ms; fine erosion tiles {} -> {}, mean {} ms a tile",
                    (System.nanoTime()-ringsDone)/1_000_000,ringTiles,model.fineErosion().tilesComputed(),Math.round(model.fineErosion().meanTileMillis()));
        }
    }
    /** A place to look: a centre and radius, and, for an offered site, the height and temperature it was chosen for (NaN for none). */
    private record Area(int x,int z,int radius,double height,double temperature) {
        Area(int x,int z,int radius) {this(x,z,radius,Double.NaN,Double.NaN);}
    }
    private static Optional<BlockPos> search(ServerLevel level,PlanetModel model,Area area) {
        long rankedAt=System.nanoTime();
        var best=new PriorityQueue<Candidate>(Comparator.comparingDouble(Candidate::score).reversed());
        for(int i=0;i<model.grid.count;i++) {
            double h=model.height(i),sea=model.config.seaLevel();
            double wantH=area==null||Double.isNaN(area.height)?sea+20:area.height;
            double wantT=area==null||Double.isNaN(area.temperature)?.1:area.temperature;
            if(h<sea+8||h>Math.max(sea+75,wantH+40)||model.drainage.spill(i)-h>1) continue;
            int x=(int)(model.grid.u(i)*model.config.side()*.5),z=(int)(model.grid.v(i)*model.config.side()*.5);
            if(model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.CUBE) {
                // A cube cell is on one of six tiles; its block position comes from the net, not from face 0.
                double[] at=model.grid.block(model.grid.face(i),model.grid.x(i),model.grid.z(i));x=(int)at[0];z=(int)at[1];
            }
            double dx=x-(area==null?0:area.x),dz=z-(area==null?0:area.z);
            if(area!=null&&model.config.topology()==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED) {
                dx-=model.config.side()*Math.rint(dx/model.config.side());dz-=model.config.side()*Math.rint(dz/model.config.side());
            }
            if(area!=null&&dx*dx+dz*dz>(double)area.radius*area.radius) continue;
            double score=Math.hypot(dx,dz)+Math.abs(h-wantH)*15+Math.abs(model.temperature(i)-wantT)*1500;
            var c=new Candidate(x,z,score);
            if(best.size()<CANDIDATES) best.add(c);
            else if(score<best.peek().score) {best.remove();best.add(c);}
        }
        var ordered=new ArrayList<>(best);ordered.sort(Comparator.comparingDouble(Candidate::score));
        long rankedMillis=(System.nanoTime()-rankedAt)/1_000_000;
        var tried=new HashSet<Long>();
        int duplicates=0,wet=0,generated=0;
        long dryNanos=0,chunkNanos=0;
        try {
          for(int index=0;index<ordered.size();index++) {
            var candidate=ordered.get(index);
            var chunk=new ChunkPos(Math.floorDiv(candidate.x,16),Math.floorDiv(candidate.z,16));
            // Neighbouring cells often share a chunk, and a candidate the model already knows is wet cannot pass
            // the block test below — checking both first avoids generating chunks that were never going to work.
            if(!tried.add(chunk.pack())) {duplicates++;continue;}
            var progress=org.realisticworldgen.planet.PlanetProgress.current();
            if(progress!=null&&(progress.closed()||progress.grid!=model.grid)) progress=null;
            if(progress!=null) progress.spawnStep(org.realisticworldgen.planet.PlanetProgress.SpawnStep.SEARCHING,
                    "Checking terrain candidate "+(index+1)+" of "+ordered.size());
            long started=System.nanoTime();
            boolean dry=dryNeighborhood(new BlockPos(candidate.x,0,candidate.z),model);
            dryNanos+=System.nanoTime()-started;
            if(!dry) {wet++;continue;}
            if(progress!=null) progress.spawnStep(org.realisticworldgen.planet.PlanetProgress.SpawnStep.GENERATING,
                    "Generating terrain and caves for candidate "+(index+1)+" of "+ordered.size());
            started=System.nanoTime();
            BlockPos result=PlayerSpawnFinder.getSpawnPosInChunk(level,chunk);
            chunkNanos+=System.nanoTime()-started;
            generated++;
            if(progress!=null) progress.spawnStep(org.realisticworldgen.planet.PlanetProgress.SpawnStep.VERIFYING,
                    "Checking dry ground and safe footing for candidate "+(index+1)+" of "+ordered.size());
            if(result!=null&&dryNeighborhood(result,model)&&level.getFluidState(result).isEmpty()&&level.getFluidState(result.above()).isEmpty()
                    &&noLavaAround(level,result)) return Optional.of(result);
            if(progress!=null) progress.spawnStep(org.realisticworldgen.planet.PlanetProgress.SpawnStep.SEARCHING,
                    "Searching for another suitable location");
          }
          return Optional.empty();
        } finally {
            RealisticWorldgen.LOGGER.info("[planet] spawn candidates: ranked {} in {} ms, checked {} unique chunks ({} duplicate, {} wet), generated {} chunks; preflight {} ms, chunk waits {} ms",
                    ordered.size(),rankedMillis,tried.size(),duplicates,wet,generated,dryNanos/1_000_000,chunkNanos/1_000_000);
        }
    }
    /** No lava where the player would land or the step around it. The model's fields know about water, not about the lava
     *  a lava lake, a lava tube's mouth or an obsidian flow leaves at the surface, so the blocks themselves are asked --
     *  inside the chunk already generated for this candidate, so no neighbour is generated to answer it. */
    private static boolean noLavaAround(ServerLevel level,BlockPos pos) {
        int minX=pos.getX()&~15,minZ=pos.getZ()&~15;
        for(int y=-1;y<=1;y++) for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int x=pos.getX()+dx,z=pos.getZ()+dz;
            if(x<minX||x>minX+15||z<minZ||z>minZ+15) continue;
            if(level.getFluidState(new BlockPos(x,pos.getY()+y,z)).is(FluidTags.LAVA)) return false;
        }
        return true;
    }
    private static boolean dryNeighborhood(BlockPos pos,PlanetModel model) {return SpawnSites.dryNeighborhood(pos.getX(),pos.getZ(),model);}
}
