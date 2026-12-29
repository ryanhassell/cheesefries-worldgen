package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;

class RibBearingTests {
    static final BlockPos P=new BlockPos(-16,70,15);

    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void everyGeneratedFootprintReadsTheSameFromEachEnd() {
        for(int turn=0;turn<32;turn++) {
            var d=new Deposit(Type.GOLD_LODE,72,8,8,74,32,56,1.75,turn*Math.PI/16,2,10,.23,.16,true,true,null);
            for(int left=0;left<=2;left++) for(int right=0;right<=2;right++) {
                if(left+right==0) continue;
                var row=new HashSet<BlockPos>();
                for(int n=-left;n<=right;n++) {
                    int i=QuartzRibs.step(d,136,n);
                    row.add(P.offset((i&15)-8,0,(i>>4)-8));
                }
                int lo=QuartzRibs.step(d,136,-left),hi=QuartzRibs.step(d,136,right);
                int dx=(hi&15)-(lo&15),dz=(hi>>4)-(lo>>4);
                var expected=RibBearing.measure(P,row::contains);
                assertNotNull(expected);
                assertEquals(row.size(),expected.count());
                assertTrue(expected.dx()==dx&&expected.dz()==dz||expected.dx()==-dx&&expected.dz()==-dz);
                for(var at:row) assertEquals(expected,RibBearing.measure(at,row::contains));
            }
        }
    }

    @Test void aBearingNeedsOneShortOpenRun() {
        for(var ambiguous:List.of(Set.of(P),Set.of(P,P.north().east()),Set.of(P,P.above()),
                Set.of(P,P.east(),P.west(),P.south()),Set.of(P,P.east(),P.south(),P.south().east()),
                Set.of(P,P.north(),P.north().east(),P.north().east(2),P.east(2)))) {
            assertNull(RibBearing.measure(P,ambiguous::contains));
        }
        var visits=new AtomicInteger();
        assertNull(RibBearing.measure(P,p->{visits.incrementAndGet();return p.getZ()==P.getZ();}));
        assertTrue(visits.get()<=4*QuartzRibs.MAX_RUN);
        var diagonal=RibBearing.measure(P,Set.of(P,P.east(),P.east().north())::contains);
        assertEquals(Component.translatable(RibBearing.KEY+"calcite",3,Component.translatable(SalmonReading.KEY+"north-east"),
                Component.translatable(SalmonReading.KEY+"south-west")),diagonal.line("calcite"));
    }

    @Test void noTraceThroughWallsOrMissingCellsOrBehindThePlayer() {
        var eye=Vec3.atCenterOf(P.north(3));
        var look=new Vec3(0,0,1);
        var stone=Blocks.CALCITE.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        assertTrue(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->p.equals(P)?stone:air));
        assertFalse(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->p.equals(P)?Blocks.IRON_ORE.defaultBlockState():air));
        for(boolean missing:List.of(true,false)) {
            assertFalse(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->{
                assertNotEquals(P,p,"reached hidden cell");
                if(p.equals(P.north())) return missing?null:Blocks.STONE.defaultBlockState();
                return air;
            }));
        }
        for(var distant:List.of(P.north(4),P.south(4),P.north(2).east(4)))
            assertFalse(RibBearing.visible(eye,look,distant,Blocks.CALCITE,p->fail("out of view")));
    }

    @Test void aCoveredEndCannotLengthenTheVisibleRun() {
        var eye=Vec3.atCenterOf(P.north(3));
        var look=new Vec3(0,0,1);
        var seam=Set.of(P.west(),P,P.east());
        var wall=P.east().north();
        var air=Blocks.AIR.defaultBlockState();
        var stone=Blocks.CALCITE.defaultBlockState();
        for(boolean covered:List.of(false,true)) {
            var bearing=RibBearing.measure(P,p->RibBearing.visible(eye,look,p,Blocks.CALCITE,q->{
                if(covered&&q.equals(wall)) return Blocks.STONE.defaultBlockState();
                return seam.contains(q)?stone:air;
            }));
            assertEquals(covered?new RibBearing(2,1,0):new RibBearing(3,2,0),bearing);
        }
    }

    @Test void aVisibleContactNeedsTheRightVeinRockDepthAndSameChunkShoulders() {
        var foot=new BlockPos(-8,82,8);
        var cap=foot.above();
        for(var type:List.of(Type.GOLD_LODE,Type.EPITHERMAL_GOLD,Type.GREISEN_TIN,Type.FLUORITE_VEIN)) {
            var d=new Deposit(type,72,-8,8,74,32,56,1.75,0,2,10,.23,.16,true,true,null);
            boolean tin=type==Type.GREISEN_TIN;
            var row=List.of(cap,cap.west(),cap.east(),cap.east(2));
            assertEquals(type!=Type.FLUORITE_VEIN,RibBearing.fits(d,foot,tin,row));
            assertFalse(RibBearing.fits(d,foot,!tin,row));
            assertFalse(RibBearing.fits(d,foot,tin,List.of(cap)));
            assertFalse(RibBearing.fits(d,foot,tin,List.of(cap,cap.north())));
            assertFalse(RibBearing.fits(d,foot,tin,List.of(cap,cap.east(),cap.east(2),cap.east(3))));
            var edge=new BlockPos(-1,82,8);
            assertFalse(RibBearing.fits(d,edge,tin,List.of(edge.above(),edge.above().east())));
            for(int rise:new int[]{0,1,6,7}) {
                var root=new BlockPos(-8,76+rise,8);
                assertEquals(type!=Type.FLUORITE_VEIN&&rise>=1&&rise<=6,
                        RibBearing.fits(d,root,tin,List.of(root.above(),root.above().east())));
            }
        }
    }

    @Test void seeingTheQuartzDoesNotRevealAnObscuredFoot() {
        var eye=Vec3.atCenterOf(P.south(3));
        var look=new Vec3(0,0,-1);
        var air=Blocks.AIR.defaultBlockState();
        for(boolean missing:List.of(false,true)) {
            java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> loaded=p->{
                assertNotEquals(P.below(),p,"the foot is not in sight");
                if(p.equals(P.below().south())) return missing?null:Blocks.STONE.defaultBlockState();
                return p.equals(P)?Blocks.QUARTZ_BLOCK.defaultBlockState():air;
            };
            assertTrue(RibBearing.visible(eye,look,P,Blocks.QUARTZ_BLOCK,loaded));
            assertFalse(RibBearing.visible(eye,look,P.below(),Blocks.CALCITE,loaded));
        }
        assertTrue(RibBearing.visible(eye,look,P.below(),Blocks.CALCITE,
                p->p.equals(P.below())?Blocks.CALCITE.defaultBlockState():air));
    }

    @Test void aCheckedFootStandsOutFromAnOrdinaryRibWithoutNamingTheMetal() {
        var run=RibBearing.measure(P,Set.of(P,P.east())::contains);
        assertNotNull(run);
        var quiet=LensCue.Tier.NEUTRAL;
        for(String key:List.of("quartzite","calcite","greisen","fluorite"))
            assertSame(LensCue.Tier.TRACE,HandLensItem.comparison(run.line(key),quiet),key);
        for(String key:List.of("lime_contact","tin_contact"))
            assertSame(LensCue.Tier.CLEAR,HandLensItem.comparison(run.line(key),quiet),key);
        for(String key:List.of("built","unclear","unknown_contact"))
            assertSame(quiet,HandLensItem.comparison(run.line(key),quiet),key);
    }

    @Test void contactReadingsKeepTheBearingAndTreatPlacedRockSeparately() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:List.of("lime_contact","tin_contact","built")) {
            var line=lang.get(RibBearing.KEY+key).getAsString();
            for(String param:List.of("%1$s","%2$s","%3$s")) assertTrue(line.contains(param));
            if(key.equals("built")) assertFalse(line.contains("gold")||line.contains("tin"));
            else assertTrue(line.contains(key.equals("tin_contact")?"tin":"gold"));
        }
    }

    @Test void newShoulderChecksOnlyItsOwnChunkAndOneRibArm() {
        var pos=new BlockPos(-1,80,-16);
        var calls=new AtomicInteger();
        assertFalse(MineralDiscoveries.nearContact(pos,p->{
            assertEquals(-1,p.getX()>>4);
            assertEquals(-1,p.getZ()>>4);
            assertTrue(Math.abs(p.getX()+1)+Math.abs(p.getZ()+16)<=QuartzRibs.ARM);
            calls.incrementAndGet();
            return false;
        }));
        assertEquals(6,calls.get());
        assertTrue(MineralDiscoveries.nearContact(pos,pos.west()::equals));
        assertTrue(MineralDiscoveries.nearContact(pos,pos.west().south()::equals));
        assertFalse(MineralDiscoveries.nearContact(pos,pos.west(3)::equals));
        assertFalse(MineralDiscoveries.nearContact(pos,pos.east()::equals));
    }

    @Test void endsOnTheBoundedRimStillGiveTheSameWorldDirections() {
        for(int x:new int[]{-8192,8191}) for(int z:new int[]{-8192,8191}) {
            var end=new BlockPos(x,108,z);
            var across=x<0?end.east():end.west();
            var along=z<0?end.south():end.north();
            for(var p:List.of(end,across))
                assertEquals(new RibBearing(2,1,0),RibBearing.measure(p,Set.of(end,across)::contains));
            for(var p:List.of(end,along))
                assertEquals(new RibBearing(2,0,-1),RibBearing.measure(p,Set.of(end,along)::contains));
            var corner=new BlockPos(across.getX(),108,along.getZ());
            var expected=Component.translatable(RibBearing.KEY+"lime_contact",3,
                    Component.translatable(SalmonReading.KEY+((x<0)==(z<0)?"north-west":"north-east")),
                    Component.translatable(SalmonReading.KEY+((x<0)==(z<0)?"south-east":"south-west")));
            for(var p:List.of(end,across,corner))
                assertEquals(expected,RibBearing.measure(p,Set.of(end,across,corner)::contains).line("lime_contact"));
        }
    }

    @Test void onlyAVisibleNaturalEndMayChangeThePreciousMetalLead() {
        var run=new RibBearing(2,1,0);
        var ordinary=run.line("calcite");
        var tip=P.east();
        assertEquals(ordinary,run.calciteLine(P,List.of(),p->fail(),p->fail()));
        assertEquals(ordinary,run.calciteLine(P,List.of(P.north()),p->fail(),p->fail()));
        assertEquals(ordinary,run.calciteLine(P,List.of(tip),tip::equals,p->fail("placed")));
        assertEquals(ordinary,run.calciteLine(P,List.of(tip),p->false,p->false));
        var bent=new RibBearing(3,1,-1);
        assertEquals(bent.line("calcite"),bent.calciteLine(P,List.of(tip),p->fail(),p->fail()));
        for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var row=RibBearing.measure(P,Set.of(P,P.relative(dir))::contains);
            var end=P.relative(dir,2);
            var text=Component.translatable(RibBearing.KEY+"fluorite",2,
                    Component.translatable(SalmonReading.KEY+dir.getName()),
                    Component.translatable(SalmonReading.KEY+dir.getOpposite().getName()));
            for(var from:List.of(P,P.relative(dir)))
                assertEquals(text,row.calciteLine(from,List.of(end),p->false,end::equals));
        }
    }

    @Test void limestoneFluorsparAndTheCalciteMustBelongToOneVein() {
        // Small 104, above a limestone wall. Removing three grass blocks exposes this row.
        var d=new Deposit(Type.FLUORITE_VEIN,-16804700182274448L,5659.998422112544,2930.4127315302967,
                90.48347799541791,44.63222783949655,62.228417303048595,2.2204177401871568,
                .5865730807990592,4,23.535779862043277,.12425457043683973,.1171473400964863,false,false,null);
        var p=new BlockPos(5659,89,2942);
        var row=List.of(p.west(),p);
        assertTrue(RibBearing.fluorite(d,p.east(),row));
        assertFalse(RibBearing.fluorite(d,p.east(),List.of(p)));
        assertFalse(RibBearing.fluorite(d,p.west(),row));
        assertFalse(RibBearing.fluorite(d,p.east(),List.of(p.north(),p)));
        var gold=new Deposit(Type.GOLD_LODE,d.seed,d.x,d.z,d.y,d.a,d.b,d.c,d.phi,d.p0,d.p1,d.p2,d.p3,false,false,null);
        assertFalse(RibBearing.fluorite(gold,p.east(),row));
    }

    @Test void teachTheCompassAndAvoidClaimingOre() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String rock:List.of("calcite","greisen","quartzite")) {
            var reading=lang.get(RibBearing.KEY+rock).getAsString();
            for(String param:List.of("%1$s","%2$s","%3$s")) assertTrue(reading.contains(param));
            assertTrue(lang.get("message.realistic_worldgen.hand_lens."+rock).getAsString().contains("Compass"));
        }
        var fluorite=lang.get(RibBearing.KEY+"fluorite").getAsString();
        for(String arg:List.of("%1$s","%2$s","%3$s","Fluorite")) assertTrue(fluorite.contains(arg));
        assertTrue(lang.get(RibBearing.KEY+"unclear").getAsString().contains("No clear"));
    }
}
