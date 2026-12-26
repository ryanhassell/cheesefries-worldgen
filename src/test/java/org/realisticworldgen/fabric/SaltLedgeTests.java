package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SaltLedge.*;

class SaltLedgeTests {
    private static final BlockPos AT=new BlockPos(-1,71,0);

    private static final class Shelf implements Surface {
        final Set<BlockPos> stone=new HashSet<>();
        final Set<BlockPos> inspected=new HashSet<>();
        final Set<String> chunks=new HashSet<>();
        boolean missing;
        @Override public IntBinaryOperator loaded(int cx,int cz) {
            assertTrue(chunks.add(cx+","+cz));
            if(missing&&cx==0) return null;
            return (x,z)->{
                assertEquals(cx,x>>4);
                assertEquals(cz,z>>4);
                var p=new BlockPos(x,AT.getY(),z);
                assertTrue(inspected.add(p));
                assertTrue(p.distSqr(AT)<=36);
                for(int dy=-2;dy<=2;dy++) if(stone.contains(p.above(dy))) return p.getY()+dy;
                return Integer.MIN_VALUE;
            };
        }
        int count() {
            inspected.clear();
            chunks.clear();
            return faces(AT,this);
        }
    }

    @Test void sixOpenFacesNearTheClickedCentre() {
        var shelf=new Shelf();
        shelf.stone.addAll(Set.of(AT,AT.west(),AT.north(),AT.south().below(),AT.east().above()));
        assertEquals(5,shelf.count());
        assertEquals(113,shelf.inspected.size());
        assertEquals(4,shelf.chunks.size());
        shelf.stone.add(AT.west(6).above()); // just outside the sphere
        shelf.stone.add(AT.south(2).above(2)); // wrong ledge height
        shelf.stone.add(AT.north(7));
        assertEquals(5,shelf.count());
        shelf.stone.add(AT.east(6));
        assertEquals(6,shelf.count());
        shelf.stone.remove(AT.west());
        assertEquals(5,shelf.count());
    }

    @Test void missingChunksDoNotInventANegativeOrHideSixVisibleFaces() {
        var shelf=new Shelf();
        shelf.missing=true;
        shelf.stone.addAll(Set.of(AT,AT.west(),AT.north(),AT.south(),AT.south(2),AT.east()));
        assertEquals(INCOMPLETE,shelf.count());
        shelf.stone.add(AT.west(2));
        assertEquals(6,shelf.count());
        assertEquals(INCOMPLETE,faces(AT,(x,z)->null));
    }

    @Test void requireTheExactExposedFaceBeforeInspectingNeighbours() {
        var shelf=new Shelf();
        assertEquals(COVERED,shelf.count());
        shelf.stone.add(AT.above());
        assertEquals(COVERED,shelf.count());
        assertEquals(1,shelf.inspected.size());
        assertEquals(1,shelf.chunks.size());
        assertEquals(FACES,faces(AT,(cx,cz)->(x,z)->AT.getY()));
    }

    @Test void inspectableHaliteHasInstructionsAndNoOrePromise() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve(
                "assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var tip=lang.get("tooltip.realistic_worldgen.salt_ledge").getAsString();
        assertTrue(tip.contains("lens")&&tip.contains("empty offhand"));
        for(String key:Set.of("ready","covered","partial","count"))
            assertFalse(lang.get(KEY+key).getAsString().isBlank());
        assertTrue(lang.get(KEY+"ready").getAsString().contains("Possible salt lick"));
        var drop=Files.readString(root.resolve("data/realistic_worldgen/loot_table/blocks/halite.json"));
        assertTrue(drop.contains("realistic_worldgen:halite"));
    }
}
