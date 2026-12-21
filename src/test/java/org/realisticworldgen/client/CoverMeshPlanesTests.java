package org.realisticworldgen.client;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CoverMeshPlanesTests {
    @Test void slabAndSplitSlabHaveTheSameOrderedSkin() {
        var full=WeatherLoggedCoverMesh.skin(List.of(new AABB(0,.5,0,1,.5625,1)));
        assertEquals(List.of(Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST),
                full.stream().map(WeatherLoggedCoverMesh.Face::direction).toList());
        assertEquals(full,WeatherLoggedCoverMesh.skin(List.of(
                new AABB(0,.5,0,.5,.5625,1),new AABB(.5,.5,0,1,.5625,1))));
        assertEquals(full,WeatherLoggedCoverMesh.skin(List.of(
                new AABB(.25,.5,0,1,.5625,1),new AABB(0,.5,0,.75,.5625,1))));
        assertTrue(WeatherLoggedCoverMesh.skin(List.of()).isEmpty());
        assertTrue(WeatherLoggedCoverMesh.skin(List.of(new AABB(1,.5,0,2,.625,1))).isEmpty());
    }

    @Test void tallAndRecessedFacesKeepTheirPlanesAndUvAxes() {
        var left=new AABB(.25,.125,.5,.5,.375,.875);
        var right=new AABB(.5,.125,.5,.75,.25,.875);
        var faces=WeatherLoggedCoverMesh.skin(List.of(left,right));
        assertEquals(new WeatherLoggedCoverMesh.Face(Direction.UP,.5,.25,.5,.75,.25,.875),faces.get(0));
        assertEquals(new WeatherLoggedCoverMesh.Face(Direction.UP,.25,.375,.5,.5,.375,.875),faces.get(1));
        assertEquals(List.of(new WeatherLoggedCoverMesh.Face(Direction.EAST,.5,.25,.5,.5,.375,.875),
                             new WeatherLoggedCoverMesh.Face(Direction.EAST,.75,.125,.5,.75,.25,.875)),
                faces.stream().filter(f->f.direction()==Direction.EAST).toList());
        assertEquals(faces,WeatherLoggedCoverMesh.skin(List.of(right,left,left)));
    }
}
