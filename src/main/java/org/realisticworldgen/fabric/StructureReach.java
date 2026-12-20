package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The structures round a decorating chunk, read only from chunks its generation region can hand out.
 *
 *  <p>26.3's FEATURES step asks for STRUCTURE_STARTS out to 8 chunks and TERRAIN out to 1 ({@code ChunkPyramid}), and
 *  {@code WorldGenRegion.getChunk} throws "Requested chunk unavailable during world generation" for any chunk past the
 *  step's direct dependencies: chessboard distance 0..1 up to TERRAIN, 2..8 up to STRUCTURE_STARTS, 9 and beyond nothing.
 *  {@code StructureManager.startsForStructure} on a NEIGHBOUR walks that neighbour's references, and a reference may name
 *  a start 8 chunks from the neighbour, so 9 from the chunk being decorated: that fetch crashed the game (2026-10-20,
 *  travertine at SubBiomeDecoration.java:401).
 *
 *  <p>So a neighbour's references are read directly and each start is fetched only when its chunk lies within
 *  {@link #START_REACH} of the decorating chunk. A neighbour with a reference beyond that is BLIND: its structure may
 *  cover any of it, so the whole neighbour column is protected. A start within reach of the centre is always found, so
 *  wherever the old lookup did not crash this one returns the same boxes, and where it crashed it protects more. The
 *  rule is pure distance, never timing, so a chunk decorates the same every time. */
final class StructureReach {
    /** FEATURES' reach for STRUCTURE_STARTS, in chunks (chessboard) from the decorating chunk. */
    static final int START_REACH=8;
    private StructureReach() {}

    /** The structure references a chunk holds, by structure (a chunk's {@code getAllReferences}). */
    interface References<K> {Map<K,LongSet> at(int chunkX,int chunkZ);}
    /** The start of one structure in one chunk, or null. Only ever asked for a chunk within reach. */
    interface Starts<K,T> {T at(K structure,int chunkX,int chunkZ);}
    /** What the scan finds: a start within reach, or a neighbour holding a reference beyond it (reported once). */
    interface Sink<T> {
        void start(T start);
        void blind(int chunkX,int chunkZ);
    }

    /** True if a start in chunk (x, z) may be fetched while decorating (cx, cz). */
    static boolean reachable(int cx,int cz,int x,int z) {return Math.max(Math.abs(x-cx),Math.abs(z-cz))<=START_REACH;}

    /** The pure rule. Every chunk in the 3x3 ring round (cx, cz) (the centre itself only if {@code centre}) has its
     *  references read; each referenced start within {@link #START_REACH} of the centre is fetched and handed on, and a
     *  neighbour with any reference beyond it is handed on as blind. Nothing out of reach is ever fetched. */
    static <K,T> void gather(int cx,int cz,boolean centre,References<K> refs,Starts<K,T> starts,Sink<T> sink) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if((dx|dz)==0&&!centre) continue;
            int nx=cx+dx,nz=cz+dz;
            boolean blind=false;
            for(var e:refs.at(nx,nz).entrySet()) for(long ref:e.getValue()) {
                int sx=ChunkPos.getX(ref),sz=ChunkPos.getZ(ref);
                if(!reachable(cx,cz,sx,sz)) {blind=true;continue;}
                T start=starts.at(e.getKey(),sx,sz);
                if(start!=null) sink.start(start);
            }
            if(blind) sink.blind(nx,nz);
        }
    }

    /** The boxes no decoration may build into round {@code chunk}: every valid structure start referenced by the chunks
     *  round it (its whole box, or its pieces' boxes if {@code pieces}), and the full column of every blind neighbour. */
    static List<BoundingBox> boxesAround(WorldGenLevel level,ChunkAccess chunk,StructureManager structures,boolean centre,boolean pieces) {
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        var boxes=new ArrayList<BoundingBox>();
        gather(cx,cz,centre,
                (x,z)->level.getChunk(x,z,ChunkStatus.STRUCTURE_REFERENCES).getAllReferences(),
                (structure,x,z)->structures.getStartForStructure(structure,level.getChunk(x,z,ChunkStatus.STRUCTURE_STARTS)),
                new Sink<StructureStart>() {
                    @Override public void start(StructureStart start) {
                        if(start.getPieces().isEmpty()) return;
                        if(pieces) for(var piece:start.getPieces()) boxes.add(piece.getBoundingBox());
                        else boxes.add(start.getBoundingBox());
                    }
                    @Override public void blind(int x,int z) {boxes.add(column(level,x,z));}
                });
        return boxes;
    }

    /** A chunk's whole column, top to bottom of the world. */
    static BoundingBox column(WorldGenLevel level,int chunkX,int chunkZ) {
        int minX=chunkX<<4,minZ=chunkZ<<4;
        return new BoundingBox(minX,level.getMinY(),minZ,minX+15,level.getMaxY(),minZ+15);
    }
}
