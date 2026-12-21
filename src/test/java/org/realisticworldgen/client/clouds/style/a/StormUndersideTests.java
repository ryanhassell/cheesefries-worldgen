package org.realisticworldgen.client.clouds.style.a;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FaceLightTerms;

import static org.junit.jupiter.api.Assertions.*;

class StormUndersideTests {
    // Only mesh the west column. Its east neighbour starts one layer higher
    // and ends early, exposing both a shaded step and a sunlit upper wall.
    private static StyleAMesh mesh(int kind, boolean styleB, int rise) {
        var cloud = new StyleAEnvelope(kind, 0, 200, 416, 0, 0, 24, 12, 90, .74, 0, 30, .62, 600) {
            @Override int[] compute(double x, double z) {
                if (z >= 12 || x >= 24) return EMPTY;
                if (x < 12) return new int[]{0, 32};
                return new int[]{rise, rise + 20};
            }
        }.build();
        var frame = StyleAMesher.Frame.at(6000, .9, 0, 100, 0);
        return new StyleAMesher.Scene(List.of(cloud), styleB ? frame.forStyleB() : frame).mesh(0, 0, 12, 12);
    }

    private static int face(StyleAMesh mesh, int direction, double y) {
        for (int i = 0; i < mesh.count(); i++)
            if (mesh.direction(i) == direction && mesh.corner(i, 0, 1) == y) return mesh.rgb(i);
        throw new AssertionError("Missing face " + direction + " at " + y);
    }

    @Test void shelteredStepsKeepReliefWithoutFullFlankBrightness() {
        var m = mesh(StyleAEnvelope.KIND_STORM, false, 1);
        int underside = face(m, StyleAMesher.FACE_DOWN, 200);
        int step = face(m, StyleAMesher.FACE_EAST, 200);
        int open = face(m, StyleAMesher.FACE_WEST, 200);
        int base = FaceLightTerms.ambientByte(underside);
        int side = FaceLightTerms.ambientByte(step);
        assertTrue(side > base && side - base < (FaceLightTerms.ambientByte(open) - base) / 2);
        assertTrue(FaceLightTerms.bounceByte(step) > 0);
        assertEquals(0, FaceLightTerms.bounceByte(open));
        assertEquals(0, FaceLightTerms.bounceByte(face(m, StyleAMesher.FACE_EAST, 284)));
        assertTrue(FaceLightTerms.ambientByte(face(mesh(StyleAEnvelope.KIND_STORM, false, 8),
                StyleAMesher.FACE_EAST, 200)) > side);
    }

    @Test void openFlanksDetachedCanopyAndOtherCloudsKeepTheirSideLight() {
        var detached = mesh(StyleAEnvelope.KIND_STORM, false, 33);
        assertEquals(face(detached, StyleAMesher.FACE_WEST, 200), face(detached, StyleAMesher.FACE_EAST, 200));
        for (var cloud : List.of(mesh(StyleAEnvelope.KIND_STORM, true, 1),
                mesh(StyleAEnvelope.KIND_CUMULUS, false, 1), mesh(StyleAEnvelope.KIND_DECK, false, 1))) {
            assertEquals(face(cloud, StyleAMesher.FACE_WEST, 200), face(cloud, StyleAMesher.FACE_EAST, 200));
        }
    }
}
