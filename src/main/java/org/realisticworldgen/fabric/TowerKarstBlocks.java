package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.TowerKarst;

/** R382. Turns {@link TowerKarst.Column}'s codes into block states and lays them into a chunk in the two passes the
 *  generator gives it: the CARVE, which eats the undercut into a tower's foot and opens the cave storey through the rock
 *  under it, and the BUILD, which lays the black band at the waterline, strips the soil off the sheer faces the surface
 *  pass would otherwise have turfed, puts the silt and clay in the wet hollows of the plain, and stands the water that has
 *  nowhere to go.
 *
 *  Nothing decides anything here. Every choice is the rule's, so the report draws exactly what the game builds. */
public final class TowerKarstBlocks {
    private TowerKarstBlocks() {}

    public interface Ground {int height(int x,int z);}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** THE CARVE, run with the other cave carves before the surface pass: the undercut and the cave storey. A chunk no
     *  field reaches costs one bin lookup.
     *
     *  Nothing is held out of the ordinary carvers afterwards, unlike the tepui, and that is deliberate: R382 asks for
     *  towers HONEYCOMBED with caves, so the cave work the planet already has is meant to meet them. */
    public static void carve(TowerKarst karst,int minX,int minZ,int minY,int maxY,Store store) {
        if(!karst.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=karst.column(bx,bz);
            if(column==null||!column.undercut()&&!column.hasCave()) continue;
            int lo=Math.max(minY,column.lo()),hi=Math.min(maxY,column.hi());
            for(int y=lo;y<=hi;y++) {
                var cut=column.carve(y);
                if(cut==TowerKarst.Lay.KEEP) continue;
                var old=store.get(bx,y,bz);
                if(cut==TowerKarst.Lay.AIR) {if(!old.isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());}
                // Water only where there was rock or air to put it in: a block already carrying a fluid is left alone, so
                // this can never overwrite the sea or a river the fill has already settled.
                else if(old.isAir()||old.getFluidState().isEmpty()) store.set(bx,y,bz,Blocks.WATER.defaultBlockState());
            }
        }
    }

    /** THE BUILD, run after the surface pass and before the carvers, as the stone forests' and the tepuis' are: the pass
     *  lays soil on every column's top block, and on a tower's wall that top block IS the wall, so this is where a tower
     *  stops wearing a coat of turf down its side. */
    public static void build(TowerKarst karst,int minX,int minZ,int minY,int maxY,Ground ground,
                             TiankengBlocks.Rock rock,Store store) {
        if(!karst.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=karst.column(bx,bz);
            if(column==null) continue;
            int surface=ground.height(bx,bz);
            int lo=Math.max(minY,Math.min(column.lo(),surface-2));
            int hi=Math.min(maxY,Math.max(column.hi(),surface+2));
            for(int y=lo;y<=hi;y++) {
                var lay=column.lay(y,surface);
                if(lay!=TowerKarst.Lay.KEEP) {
                    var old=store.get(bx,y,bz);
                    // Only rock and soil are repainted: air stays air, so the black band does not fill the undercut back
                    // in, and water stays water.
                    if(!old.isAir()&&old.getFluidState().isEmpty()) store.set(bx,y,bz,switch(lay) {
                        case BLACKENED->TowerKarstContent.BLACKENED_LIMESTONE.defaultBlockState();
                        // The REGION'S own limestone at this bed, not a block picked here: a tower is the same rock as
                        // the ground it stands on, bed for bed, which is what R177 asks of every wall the mod cuts.
                        case ROCK->rock.at(bx,y,bz);
                        case MOSS->Blocks.MOSS_BLOCK.defaultBlockState();
                        case MUD->Blocks.MUD.defaultBlockState();
                        case CLAY->Blocks.CLAY.defaultBlockState();
                        case SOIL->Blocks.DIRT.defaultBlockState();
                        default->old;
                    });
                }
                var over=column.above(y,surface);
                if(over!=TowerKarst.Lay.KEEP) {
                    var old=store.get(bx,y,bz);
                    switch(over) {
                        // The water the plain has nowhere to put: a paddy standing in a hollow of the corrosion surface,
                        // laid only into air, so it can never drown a cave the carve has opened under it.
                        case WATER->{if(old.isAir()) store.set(bx,y,bz,Blocks.WATER.defaultBlockState());}
                        case VINE->plant(store,bx,y,bz,vine(bx,y,bz,store));
                        case LICHEN->plant(store,bx,y,bz,lichen(bx,y,bz,store));
                        case FERN->plant(store,bx,y,bz,Blocks.FERN.defaultBlockState());
                        default->{}
                    }
                }
                var hang=column.hanging(y);
                if(hang==TowerKarst.Lay.CALCITE&&store.get(bx,y,bz).isAir()&&!store.get(bx,y+1,bz).isAir())
                    store.set(bx,y,bz,dripstone());
            }
        }
    }

    /** One tip of calcite, hanging from the roof of a passage or of the undercut. */
    private static BlockState dripstone() {
        return SpeleoContent.speleothem(org.realisticworldgen.planet.Speleothems.Family.CALCITE).defaultBlockState()
                .setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.DOWN)
                .setValue(BlockStateProperties.SPELEOTHEM_THICKNESS,SpeleothemThickness.TIP);
    }
    /** Growth only ever stands in air, and only where something holds it. */
    private static void plant(Store store,int x,int y,int z,BlockState state) {
        if(state==null||!store.get(x,y,z).isAir()) return;
        store.set(x,y,z,state);
    }
    /** A vine hangs off a wall, so it needs a wall: the first solid side of this block, or nothing. */
    private static BlockState vine(int x,int y,int z,Store store) {
        var state=Blocks.VINE.defaultBlockState();boolean any=false;
        for(var face:Direction.Plane.HORIZONTAL) {
            var against=store.get(x+face.getStepX(),y,z+face.getStepZ());
            if(against.isAir()||!against.getFluidState().isEmpty()) continue;
            state=state.setValue(MultifaceBlock.getFaceProperty(face.getOpposite()),true);any=true;
        }
        return any?state:null;
    }
    /** Glow lichen is a mat on the rock, so it takes the faces a vine would and the one under it as well. */
    private static BlockState lichen(int x,int y,int z,Store store) {
        var state=Blocks.GLOW_LICHEN.defaultBlockState();boolean any=false;
        for(var face:Direction.values()) {
            if(face==Direction.UP) continue;
            var against=store.get(x+face.getStepX(),y+face.getStepY(),z+face.getStepZ());
            if(against.isAir()||!against.getFluidState().isEmpty()) continue;
            state=state.setValue(MultifaceBlock.getFaceProperty(face.getOpposite()),true);any=true;
        }
        return any?state:null;
    }
}
