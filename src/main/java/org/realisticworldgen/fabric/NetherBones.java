package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.structures.NetherFossilPieces.NetherFossilPiece;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.realisticworldgen.fabric.FossilStudy.Find;
import org.realisticworldgen.fabric.FossilStudy.Group;

/** Check a visible bone against its original structure. Never search for the next fossil. */
final class NetherBones {
    private NetherBones() {}

    // Use the template, not the current neighbours. Mining the top cannot turn a shaft into a new top.
    static Group feature(Direction.Axis axis,boolean above,boolean below) {
        if(axis!=Direction.Axis.Y) return Group.SHELL;
        if(!above) return Group.HEAD;
        return below?Group.SPINE:Group.FRAME;
    }

    static Find read(StructureTemplate template,StructurePlaceSettings settings,BlockPos origin,
                     BlockPos pos,BlockState rock) {
        if(!rock.is(Blocks.BONE_BLOCK)) return null;
        var size=template.getSize();
        if(size.getX()>16||size.getY()>16||size.getZ()>16) return null;
        // A piece's last generation clip can belong to another chunk. Work on a private copy.
        var full=settings.copy().setBoundingBox(template.getBoundingBox(settings,origin));
        boolean hit=false,above=false,below=false;
        var top=pos.above();
        var base=pos.below();
        for(var bone:template.filterBlocks(origin,full,Blocks.BONE_BLOCK)) {
            if(pos.equals(bone.pos())) hit=bone.state()==rock;
            if(top.equals(bone.pos())) above=true;
            if(base.equals(bone.pos())) below=true;
        }
        if(!hit) return null;
        var slot=feature(rock.getValue(RotatedPillarBlock.AXIS),above,below);
        return new Find(slot,"nether",slot.alternative);
    }

    static Find match(StructureStart start,BlockPos pos,BlockState rock) {
        if(start==null) return null;
        for(var piece:start.getPieces()) {
            if(!(piece instanceof NetherFossilPiece fossil)||!piece.getBoundingBox().isInside(pos)) continue;
            var hit=read(fossil.template(),fossil.placeSettings(),fossil.templatePosition(),pos,rock);
            if(hit!=null) return hit;
        }
        return null;
    }

    static Find inspect(ServerLevel level,BlockPos pos,BlockState rock) {
        var type=level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.NETHER_FOSSIL);
        if(type==null) return null;
        var source=level.getChunkSource();
        var here=source.getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(here==null) return null;
        var local=match(here.getStartForStructure(type),pos,rock);
        if(local!=null) return local;
        // Vanilla fossils span at most adjacent chunks. Follow existing references only.
        for(long id:here.getReferencesForStructure(type)) {
            int x=ChunkPos.getX(id),z=ChunkPos.getZ(id);
            if(id==ChunkPos.pack(pos)||Math.abs((long)x-(pos.getX()>>4))>1||Math.abs((long)z-(pos.getZ()>>4))>1) continue;
            var owner=source.getChunkNow(x,z);
            if(owner==null) continue;
            var hit=match(owner.getStartForStructure(type),pos,rock);
            if(hit!=null) return hit;
        }
        return null;
    }
}
