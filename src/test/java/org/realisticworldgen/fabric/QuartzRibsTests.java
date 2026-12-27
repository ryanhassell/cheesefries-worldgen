package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Type;
import static org.junit.jupiter.api.Assertions.*;

class QuartzRibsTests {
    private static Deposit body(double angle) {
        return new Deposit(Type.GOLD_LODE,72,8,8,74,32,56,1.75,angle,2,10,.23,.16,true,true,null);
    }

    @Test void bothArmsFollowStrikeAndNeverJumpDiagonally() {
        int root=8+8*16;
        for(int turn=0;turn<32;turn++) {
            var d=body(turn*Math.PI/16);
            var visited=new HashSet<Integer>();
            for(int n=-QuartzRibs.ARM;n<=QuartzRibs.ARM;n++) {
                int i=QuartzRibs.step(d,root,n);
                assertTrue(visited.add(i));
                int x=(i&15)-8,z=(i>>4)-8;
                assertEquals(Math.abs(n),Math.abs(x)+Math.abs(z));
                assertTrue(Math.abs(z*d.cos-x*d.sin)<.75);
                if(n!=0) {
                    int prev=QuartzRibs.step(d,root,n-Integer.signum(n));
                    assertEquals(1,Math.abs((i&15)-(prev&15))+Math.abs((i>>4)-(prev>>4)));
                }
            }
        }
    }

    @Test void everyBoundaryStopsAtTheGeneratingChunk() {
        for(int i=0;i<16;i++) {
            assertEquals(-1,QuartzRibs.step(body(0),i*16,-1));
            assertEquals(-1,QuartzRibs.step(body(0),i*16+15,1));
            assertEquals(-1,QuartzRibs.step(body(Math.PI/2),i,-1));
            assertEquals(-1,QuartzRibs.step(body(Math.PI/2),240+i,1));
        }
    }

    @Test void shortBrokenProfilesKeepTheHighCrestsSupported() {
        var peaks=new HashSet<Integer>();
        assertEquals(5,QuartzRibs.MAX_RUN);
        assertEquals(3,QuartzRibs.MAX_RIBS);
        for(int k=0;k<32;k++) for(int left=0;left<=2;left++) for(int right=0;right<=2;right++) {
            int peak=QuartzRibs.profile(k,0,left,right);
            if(left+right==0) {assertEquals(0,peak);continue;}
            peaks.add(peak);
            for(int i=-3;i<=3;i++) {
                int h=QuartzRibs.profile(k,i,left,right);
                if(i< -left||i>right) assertEquals(0,h);
                else assertTrue(h>=1&&h<=peak);
            }
            if(peak==3) {
                assertEquals(2,QuartzRibs.profile(k,-1,left,right));
                assertEquals(2,QuartzRibs.profile(k,1,left,right));
            }
        }
        assertEquals(java.util.Set.of(1,2,3),peaks);
    }

    @Test void fieldAdvicePointsToTheVisibleSeamAndAllowsBarrenRock() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var line=lang.get("message.realistic_worldgen.hand_lens.quartzite").getAsString();
        assertTrue(line.contains("calcite")&&line.contains("greisen"));
        var note=lang.get("advancements.realistic_worldgen.field_notes.broken_ribs.description").getAsString();
        assertTrue(note.contains("ribs")&&note.contains("barren"));
    }
}
