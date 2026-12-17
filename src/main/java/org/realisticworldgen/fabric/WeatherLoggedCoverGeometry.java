package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/** Pure shape policy for a weather sheet sharing a palette cell with an unchanged structural block. */
public final class WeatherLoggedCoverGeometry {
    private static final double EPSILON=1.0e-7;
    private static final ThreadLocal<Integer> NATIVE_SHAPE_DEPTH=ThreadLocal.withInitial(()->0);

    public static boolean resolvingNativeShape(){return NATIVE_SHAPE_DEPTH.get()>0;}

    /** Resolve the host itself, excluding an attached snow/puddle outline added by our shape mixin. */
    public static VoxelShape nativeOutlineShape(BlockGetter level,BlockPos pos,BlockState host) {
        NATIVE_SHAPE_DEPTH.set(NATIVE_SHAPE_DEPTH.get()+1);
        try{return host.getShape(level,pos);}
        finally {int depth=NATIVE_SHAPE_DEPTH.get()-1;if(depth==0)NATIVE_SHAPE_DEPTH.remove();else NATIVE_SHAPE_DEPTH.set(depth);}
    }

    public static VoxelShape nativeCollisionShape(BlockGetter level,BlockPos pos,BlockState host,CollisionContext context) {
        NATIVE_SHAPE_DEPTH.set(NATIVE_SHAPE_DEPTH.get()+1);
        try{return host.getCollisionShape(level,pos,context);}
        finally {int depth=NATIVE_SHAPE_DEPTH.get()-1;if(depth==0)NATIVE_SHAPE_DEPTH.remove();else NATIVE_SHAPE_DEPTH.set(depth);}
    }

    /**
     * The volume a cover must sit outside of: the host's collision shape joined with its visual shape. Several blocks draw
     * more than they collide with (mud and soul sand collide at 14/16 but draw a whole cube, vanilla and mod snow and ash
     * collide one layer short of what they draw), and a cover built from the collision shape alone overlapped the drawn
     * host, so its top and sides shared planes with the host's faces and z-fought.
     */
    public static VoxelShape hostShape(BlockGetter level,BlockPos pos,BlockState host,CollisionContext context) {
        NATIVE_SHAPE_DEPTH.set(NATIVE_SHAPE_DEPTH.get()+1);
        try {
            VoxelShape collision=host.getCollisionShape(level,pos,context),visual=host.getVisualShape(level,pos,context);
            return visual.isEmpty()?collision:collision.isEmpty()?visual:Shapes.or(collision,visual).optimize();
        } finally {int depth=NATIVE_SHAPE_DEPTH.get()-1;if(depth==0)NATIVE_SHAPE_DEPTH.remove();else NATIVE_SHAPE_DEPTH.set(depth);}
    }

    /**
     * True when the host's drawn top face fills the whole cell, so a cover would have nowhere to sit but on that plane.
     * Snow for such a host is an ordinary snow layer in the cell above, never a cover. Excluded hosts (snow, ice, puddles)
     * and fluids are not candidates.
     */
    public static boolean fullTopHost(BlockGetter level,BlockPos pos,BlockState host) {
        if(host==null||host.isAir()||!host.getFluidState().isEmpty()||excludedHost(host))return false;
        return Block.isFaceFull(hostShape(level,pos,host,CollisionContext.empty()),Direction.UP);
    }

    /** Lowest horizontal sixteenth exposed to the sky inside this cell, or -1 when cover belongs above the cell. */
    public static int surfaceFloor16(BlockGetter level,BlockPos pos,BlockState host) {
        if(host==null||host.isAir()||!host.getFluidState().isEmpty()||excludedHost(host))return -1;
        VoxelShape nativeShape=hostShape(level,pos,host,CollisionContext.empty());
        List<AABB> boxes=nativeShape.toAabbs();int floor=16;
        boolean belowSupports=supportsFromBelow(level,pos);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
            double px=(x+.5)/16.0,pz=(z+.5)/16.0,top=0;boolean occupied=false;
            for(var box:boxes)if(box.minX<EPSILON+px&&box.maxX>px+EPSILON&&box.minZ<EPSILON+pz&&box.maxZ>pz+EPSILON) {
                occupied=true;top=Math.max(top,box.maxY);
            }
            if(occupied&&top>=1-EPSILON)continue;
            if(!occupied&&!belowSupports)continue;
            int candidate=occupied?Math.clamp((int)Math.ceil(top*16-EPSILON),0,15):0;
            floor=Math.min(floor,candidate);
        }
        if(floor==16)return -1;
        VoxelShape test=clippedSheet(nativeShape,floor,Math.min(16,floor+1));
        return test.isEmpty()?-1:floor;
    }

    public static int capacityLayers(BlockGetter level,BlockPos pos,BlockState host,WeatherLoggedCoverData.Kind kind) {
        int floor=surfaceFloor16(level,pos,host);if(floor<0)return 0;
        int sixteenths=16-floor;
        return switch(kind){case SNOW,POWDER->(sixteenths+1)/2;case PUDDLE->sixteenths>0?1:0;case ICE->sixteenths;};
    }

    public static int capacityLayers(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        return capacityLayers(level,pos,entry.host(),entry.kind());
    }

    public static VoxelShape visualShape(BlockGetter level,BlockPos pos,BlockState host,
                                         WeatherLoggedCoverData.Kind kind,int layers) {
        int floor=surfaceFloor16(level,pos,host);if(floor<0)return Shapes.empty();
        int depth=sixteenths(kind,layers);if(depth<=0)return Shapes.empty();
        return clippedSheet(hostShape(level,pos,host,CollisionContext.empty()),floor,Math.min(16,floor+depth));
    }

    public static VoxelShape visualShape(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        return visualShape(level,pos,entry.host(),entry.kind(),entry.layers());
    }

    public static List<AABB> boxes(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        return visualShape(level,pos,entry).toAabbs();
    }

    /** Player picking sees the same cover volume that the renderer draws around the unchanged host. */
    public static VoxelShape outlineShape(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry,
                                          VoxelShape nativeOutline) {
        VoxelShape cover=visualShape(level,pos,entry);
        return cover.isEmpty()?nativeOutline:Shapes.or(nativeOutline,cover);
    }

    /** Movement collision: vanilla snow is one layer shorter; powder is conditional; puddles are cosmetic. */
    public static VoxelShape collisionShape(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry,
                                            CollisionContext context) {
        return switch(entry.kind()) {
            case PUDDLE->Shapes.empty();
            case ICE->visualShape(level,pos,entry);
            case SNOW->entry.layers()==1?Shapes.empty():visualShape(level,pos,entry.host(),entry.kind(),entry.layers()-1);
            case POWDER->powderCollision(level,pos,entry,context);
        };
    }

    /** Entity-overlap volume, including pass-through powder. */
    public static VoxelShape contactShape(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        return visualShape(level,pos,entry);
    }

    public static boolean intersects(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry,AABB worldBox) {
        for(var box:contactShape(level,pos,entry).toAabbs())if(worldBox.intersects(box.move(pos)))return true;
        return false;
    }

    /** Horizontal overlap plus feet at the cover's top, excluding a taller bare part of the same stair/fence cell. */
    public static boolean supportsFeet(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry,AABB worldBox) {
        final double tolerance=1.0e-3;
        for(var local:contactShape(level,pos,entry).toAabbs()) {
            AABB box=local.move(pos);
            if(worldBox.maxX>box.minX+EPSILON&&worldBox.minX<box.maxX-EPSILON
                    &&worldBox.maxZ>box.minZ+EPSILON&&worldBox.minZ<box.maxZ-EPSILON
                    &&Math.abs(worldBox.minY-box.maxY)<=tolerance)return true;
        }
        return false;
    }

    /** True only when native host plus cover closes the complete top face for a block at {@code pos.above()}. */
    public static boolean supportsAbove(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry) {
        if(entry==null||entry.kind()==WeatherLoggedCoverData.Kind.PUDDLE
                ||entry.layers()<capacityLayers(level,pos,entry))return false;
        VoxelShape nativeShape=hostShape(level,pos,entry.host(),CollisionContext.empty());
        return Block.isFaceFull(Shapes.or(nativeShape,visualShape(level,pos,entry)),Direction.UP);
    }

    private static VoxelShape powderCollision(BlockGetter level,BlockPos pos,WeatherLoggedCoverData.Entry entry,
                                              CollisionContext context) {
        VoxelShape volume=visualShape(level,pos,entry);
        if(context.isPlacement())return volume;
        if(context instanceof EntityCollisionContext entityContext) {
            Entity entity=entityContext.getEntity();
            if(entity!=null&&(entity.fallDistance>2.5||entity instanceof FallingBlockEntity))return volume;
            if(entity!=null&&PowderSnowBlock.canEntityWalkOnPowderSnow(entity)
                    &&context.isAbove(volume,pos,false)&&!context.isDescending())return volume;
        }
        return Shapes.empty();
    }

    private static int sixteenths(WeatherLoggedCoverData.Kind kind,int layers) {
        return switch(kind){case SNOW,POWDER->Math.clamp(layers,1,8)*2;case PUDDLE->1;case ICE->Math.clamp(layers,1,16);};
    }

    private static VoxelShape clippedSheet(VoxelShape nativeShape,int bottom16,int top16) {
        if(bottom16<0||top16<=bottom16)return Shapes.empty();
        VoxelShape sheet=Block.box(0,bottom16,0,16,top16,16);
        return Shapes.joinUnoptimized(sheet,nativeShape,BooleanOp.ONLY_FIRST).optimize();
    }

    private static boolean excludedHost(BlockState host) {
        Block block=host.getBlock();
        return block instanceof SurfaceSnowBlock||block instanceof PowderSnowLayerBlock||block instanceof RainPuddleBlock
                ||block instanceof IceSheetBlock||block instanceof SnowloggedVegetationBlock
                ||block instanceof PuddleloggedVegetationBlock||block instanceof SnowLayerBlock;
    }

    private static boolean supportsFromBelow(BlockGetter level,BlockPos pos) {
        BlockPos belowPos=pos.below();BlockState below=level.getBlockState(belowPos);
        return below.isFaceSturdy(level,belowPos,Direction.UP);
    }

    private WeatherLoggedCoverGeometry() {}
}
