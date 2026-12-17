package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.List;

/** Clear glaze changes footing only where feet actually touch the coated native top surface. */
public final class WeatherSurfaceCoatingContact {
    private WeatherSurfaceCoatingContact() {}

    public static boolean icyFooting(BlockGetter level,BlockPos pos,AABB body) {
        var entry=WeatherSurfaceCoatingAccess.get(level,pos);
        if(entry==null||entry.kind()!=WeatherSurfaceCoatingData.Kind.GLAZE||entry.layers(Direction.UP)==0)return false;
        var nativeShape=WeatherLoggedCoverGeometry.nativeCollisionShape(level,pos,entry.host(),CollisionContext.empty());
        return touchesTop(nativeShape.toAabbs(),body.move(-pos.getX(),-pos.getY(),-pos.getZ()));
    }

    static boolean touchesTop(List<AABB> nativeBoxes,AABB localBody) {
        for(var box:nativeBoxes)if(Math.abs(localBody.minY-box.maxY)<=.015625
                &&localBody.maxX>box.minX+1e-7&&localBody.minX<box.maxX-1e-7
                &&localBody.maxZ>box.minZ+1e-7&&localBody.minZ<box.maxZ-1e-7)return true;
        return false;
    }
}
