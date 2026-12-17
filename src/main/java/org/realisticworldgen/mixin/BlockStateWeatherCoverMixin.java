package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.InsideBlockEffectType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.fabric.AshLayerBlock;
import org.realisticworldgen.fabric.WeatherLoggedCoverAccess;
import org.realisticworldgen.fabric.WeatherLoggedCoverData;
import org.realisticworldgen.fabric.WeatherLoggedCoverGeometry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Adds an attached cover's independent geometry/effects while leaving native BlockState dispatch untouched. */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlockStateWeatherCoverMixin {
    @Inject(method="canSurvive",at=@At("RETURN"),cancellable=true)
    private void rwg$weatherCoverSnowSupport(LevelReader level,BlockPos pos,CallbackInfoReturnable<Boolean> cir) {
        if(cir.getReturnValueZ())return;
        BlockState self=(BlockState)(Object)this;
        // Empty bootstrap readers never initialize the attachment registry. Live levels can consult the loaded chunk.
        if(!(self.getBlock() instanceof SnowLayerBlock))return;
        if(AshLayerBlock.carriesSnowAbove(level.getBlockState(pos.below()))){cir.setReturnValue(true);return;}
        if(level instanceof Level&&WeatherLoggedCoverAccess.supportsAbove(level,pos.below()))cir.setReturnValue(true);
    }

    @Inject(method="getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at=@At("HEAD"),cancellable=true)
    private void rwg$weatherCoverCollision(BlockGetter level,BlockPos pos,CollisionContext context,
                                           CallbackInfoReturnable<VoxelShape> cir) {
        if(WeatherLoggedCoverGeometry.resolvingNativeShape())return;
        var entry=WeatherLoggedCoverAccess.get(level,pos);if(entry==null||entry.host()!=(Object)this)return;
        // Some native blocks implement collision by calling their outline. Resolve that call under the guard so
        // the pickable puddle/powder outline cannot silently become solid collision.
        VoxelShape nativeShape=WeatherLoggedCoverGeometry.nativeCollisionShape(level,pos,entry.host(),context);
        VoxelShape cover=WeatherLoggedCoverGeometry.collisionShape(level,pos,entry,context);
        cir.setReturnValue(cover.isEmpty()?nativeShape:Shapes.or(nativeShape,cover));
    }

    @Inject(method="getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at=@At("RETURN"),cancellable=true)
    private void rwg$weatherCoverOutline(BlockGetter level,BlockPos pos,CollisionContext context,
                                         CallbackInfoReturnable<VoxelShape> cir) {
        if(WeatherLoggedCoverGeometry.resolvingNativeShape())return;
        var entry=WeatherLoggedCoverAccess.get(level,pos);if(entry==null||entry.host()!=(Object)this)return;
        cir.setReturnValue(WeatherLoggedCoverGeometry.outlineShape(level,pos,entry,cir.getReturnValue()));
    }

    @Inject(method="getEntityInsideCollisionShape",at=@At("RETURN"),cancellable=true)
    private void rwg$weatherCoverContactShape(BlockGetter level,BlockPos pos,Entity entity,
                                              CallbackInfoReturnable<VoxelShape> cir) {
        if(WeatherLoggedCoverGeometry.resolvingNativeShape())return;
        var entry=WeatherLoggedCoverAccess.get(level,pos);
        if(entry==null||entry.host()!=(Object)this||entry.kind()!=WeatherLoggedCoverData.Kind.POWDER)return;
        VoxelShape cover=WeatherLoggedCoverGeometry.contactShape(level,pos,entry);
        if(!cover.isEmpty())cir.setReturnValue(Shapes.or(cir.getReturnValue(),cover));
    }

    @Inject(method="entityInside",at=@At("TAIL"))
    private void rwg$weatherCoverEntityInside(Level level,BlockPos pos,Entity entity,
            InsideBlockEffectApplier effects,boolean intersects,CallbackInfo ci) {
        var entry=WeatherLoggedCoverAccess.get(level,pos);
        if(entry==null||entry.host()!=(Object)this||entry.kind()!=WeatherLoggedCoverData.Kind.POWDER
                ||!WeatherLoggedCoverGeometry.intersects(level,pos,entry,entity.getBoundingBox()))return;
        entity.makeStuckInBlock(entry.host(),new Vec3(.9,1.5,.9));
        if(entry.layers()>4)effects.apply(InsideBlockEffectType.FREEZE);
        effects.apply(InsideBlockEffectType.EXTINGUISH);
    }
}
