package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.CaveRiverStages.Cell;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Graph;
import org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex.Registration;

/** Only the level server thread reads the per-cell index. */
public final class CaveRiverBackwaterSpread {
    interface Owner {
        boolean source(Cell cell);
        boolean flowing(Cell cell);
        boolean spread(Cell from,Cell to,int level);
    }

    private static final Map<ServerLevel,Map<Cell,Owner>> LEVELS=new ConcurrentHashMap<>();
    private CaveRiverBackwaterSpread() {}

    static Registration watch(ServerLevel level,Graph graph,CaveRiverBackwaterService service) {
        var all=new HashSet<>(graph.sources());
        all.addAll(graph.flowCells());
        return watch(level,all,service);
    }

    static Registration watch(ServerLevel level,Set<Cell> all,Owner service) {
        if(!level.getServer().isSameThread())throw new IllegalStateException("off-thread registration");
        var index=LEVELS.computeIfAbsent(level,k->new HashMap<>());
        if(all.stream().anyMatch(index::containsKey))throw new IllegalArgumentException("overlapping basins");
        for(var c:all)index.put(c,service);
        return ()->{
            for(var c:all)index.remove(c,service);
            if(index.isEmpty())LEVELS.remove(level,index);
        };
    }

    private static Cell cell(BlockPos pos){return new Cell(pos.getX(),pos.getY(),pos.getZ());}

    public static boolean holds(ServerLevel level,BlockPos pos,FluidState state) {
        if(!CaveRiverBackwaterMutationRegistry.active()||!level.getServer().isSameThread()
                ||state.getType()!=Fluids.FLOWING_WATER)return false;
        var index=LEVELS.get(level);
        if(index==null)return false;
        var c=cell(pos);
        var basin=index.get(c);
        return basin!=null&&basin.flowing(c);
    }

    public static boolean intercept(ServerLevel level,BlockPos pos,BlockState before,Direction dir,FluidState state) {
        if(!CaveRiverBackwaterMutationRegistry.active()||!level.getServer().isSameThread())return false;
        var index=LEVELS.get(level);
        if(index==null||!state.getType().isSame(Fluids.WATER))return false;
        var from=cell(pos.relative(dir.getOpposite()));
        var basin=index.get(from);
        if(basin==null)return false;
        if(basin.flowing(from))return true;
        if(!basin.source(from))return false;
        // Multiple adjacent sources can make vanilla propose another permanent source.
        // At a surveyed lip, cap that offer at level 1. Never claim existing water,
        // waterlog a block, destroy a block or travel beyond the proven parent edge.
        if(before.isAir()&&FloodToggles.pushEnabled(level))
            basin.spread(from,cell(pos),state.isSource()?1:state.createLegacyBlock().getValue(LiquidBlock.LEVEL));
        return true;
    }
}
