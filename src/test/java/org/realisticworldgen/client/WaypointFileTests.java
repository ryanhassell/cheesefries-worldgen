package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.Waypoints;
import static org.junit.jupiter.api.Assertions.*;

class WaypointFileTests {
    @TempDir Path dir;
    private static final Waypoints.Waypoint PIN=new Waypoints.Waypoint("Bay","minecraft:overworld",41,-7,0xffca8424);
    private static final Waypoints.Waypoint SECOND=new Waypoints.Waypoint("Hill","minecraft:overworld",-70,29,0xff034783);

    private WaypointFile open(Path save,long seed) throws IOException {
        return WaypointFile.local(dir,save,seed,message->fail(message));
    }

    @Test void samePathDifferentSeedsAndLateEditsRemainIsolated() throws IOException {
        Path save=dir.resolve("same-world-name");
        var first=open(save,847);
        first.points().add(PIN);
        first.save();
        var second=open(save,99);
        assertNotEquals(first.target(),second.target());
        assertTrue(second.points().isEmpty());
        second.points().add(SECOND);
        second.save();
        first.points().clear();
        first.save();
        assertEquals(List.of(SECOND),open(save,99).points());
        assertTrue(open(save,847).points().isEmpty());
        assertTrue(open(dir.resolve("another-folder"),99).points().isEmpty());
        assertEquals(second.target(),open(dir.resolve("x/../same-world-name"),99).target());
    }

    @Test void legacyPinsAreAssignedOnceWithoutChangingTheOriginal() throws IOException {
        Path save=dir.resolve("World");
        String old=Waypoints.worldKey("singleplayer:"+save.toAbsolutePath().normalize());
        Path file=dir.resolve(old+".txt");
        Files.write(file,Waypoints.format(List.of(PIN)));
        byte[] before=Files.readAllBytes(file);
        var first=open(save,Long.MIN_VALUE);
        assertEquals(List.of(PIN),first.points());
        assertEquals(List.of(PIN),open(save,Long.MIN_VALUE).points());
        assertEquals(List.of(),open(save,Long.MAX_VALUE).points());
        assertTrue(Files.readString(dir.resolve(old+".owner")).matches("[a-f0-9]{24}"));
        first.points().clear();
        first.save();
        assertTrue(open(save,Long.MIN_VALUE).points().isEmpty());
        assertArrayEquals(before,Files.readAllBytes(file));
    }

    @Test void unsupportedAndMalformedVersionsCannotBeOverwritten() throws IOException {
        Path save=dir.resolve("World");
        var file=open(save,847).target();
        for(String format:List.of("999","broken")) {
            String raw="format="+format+"\nprivate future fields\n";
            Files.writeString(file,raw);
            var warnings=new ArrayList<String>();
            var held=WaypointFile.local(dir,save,847,warnings::add);
            assertFalse(warnings.isEmpty());
            assertFalse(held.writable());
            held.points().add(PIN);
            held.save();
            assertEquals(raw,Files.readString(file));
        }
    }

    @Test void openingCleanMapsDoesNotWriteAndDiskKeysContainNoRawPath() throws IOException {
        var pins=open(dir.resolve("Private name"),12345);
        assertTrue(pins.target().getFileName().toString().matches("[a-f0-9]{24}[.]txt"));
        try(var files=Files.list(dir)) {assertEquals(0,files.count());}
    }

    @Test void staleWriterCannotOverwriteFirstCreationOrExistingEdits() throws IOException {
        var save=dir.resolve("World");
        var a=open(save,11);
        var b=open(save,11);
        a.points().add(PIN);
        assertTrue(a.save());
        b.points().add(SECOND);
        assertFalse(b.save());
        assertEquals(WaypointFile.Notice.CONFLICT,b.notice());
        assertFalse(b.writable());
        assertTrue(b.points().isEmpty());
        assertEquals(List.of(PIN),open(save,11).points());
        var stale=open(save,11);
        a.points().add(SECOND);
        assertTrue(a.save());
        stale.points().clear();
        assertFalse(stale.save());
        assertEquals(List.of(PIN),stale.points());
        assertEquals(List.of(PIN,SECOND),open(save,11).points());
    }

    @Test void partialWriteAndAccessDenialRollBackAddAndDeleteThenAllowRetry() throws IOException {
        var file=open(dir.resolve("World"),1);
        var shown=file.points();
        shown.add(PIN);
        assertTrue(file.save());
        byte[] original=Files.readAllBytes(file.target());
        Path unrelated=dir.resolve(file.target().getFileName()+".tmp");
        Files.writeString(unrelated,"other client");
        shown.clear();
        assertFalse(file.save(WaypointFileTests::diskFull));
        assertEquals(WaypointFile.Notice.WRITE,file.notice());
        assertEquals(List.of(PIN),shown);
        assertArrayEquals(original,Files.readAllBytes(file.target()));
        shown.add(SECOND);
        assertFalse(file.save((path,data)->{throw new java.nio.file.AccessDeniedException(path.toString());}));
        assertEquals(List.of(PIN),shown);
        assertArrayEquals(original,Files.readAllBytes(file.target()));
        assertEquals("other client",Files.readString(unrelated));
        try(var files=Files.list(dir)) {assertEquals(1,files.filter(p->p.toString().endsWith(".tmp")).count());}
        shown.add(SECOND);
        assertTrue(file.save());
        assertNull(file.notice());
        assertEquals(List.of(PIN,SECOND),open(dir.resolve("World"),1).points());
    }

    private static void diskFull(Path temp,String data) throws IOException {
        Files.writeString(temp,data.substring(0,4));
        throw new java.nio.file.FileSystemException(temp.toString(),null,"No space left on device");
    }

    @Test void competingLockNeverBlocksOrPublishesPartialData() throws IOException {
        Path save=dir.resolve("World");
        var file=open(save,1);
        file.points().add(PIN);
        try(var channel=java.nio.channels.FileChannel.open(dir.resolve(".waypoints.lock"),
                java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.WRITE);
                var lock=channel.lock()) {
            assertFalse(file.save());
            assertEquals(WaypointFile.Notice.RETRY,file.notice());
            assertTrue(file.points().isEmpty());
            assertFalse(Files.exists(file.target()));
            String old=Waypoints.worldKey("singleplayer:"+save.toAbsolutePath().normalize());
            Files.write(dir.resolve(old+".txt"),Waypoints.format(List.of(SECOND)));
            assertEquals(WaypointFile.Notice.BUSY,open(save,2).notice());
            assertFalse(Files.exists(dir.resolve(old+".owner")));
        }
        assertEquals(List.of(SECOND),open(save,2).points());
    }

    @Test void interruptedClaimIsRetryableAndDoesNotPublishAnEmptySeedFile() throws IOException {
        Path save=dir.resolve("World");
        String old=Waypoints.worldKey("singleplayer:"+save.toAbsolutePath().normalize());
        Path legacy=dir.resolve(old+".txt"),owner=dir.resolve(old+".owner");
        Files.write(legacy,Waypoints.format(List.of(PIN)));
        var raw=Files.readAllBytes(legacy);
        var blocked=WaypointFile.local(dir,save,6,message->{},WaypointFileTests::diskFull);
        assertFalse(blocked.writable());
        assertEquals(WaypointFile.Notice.CLAIM,blocked.notice());
        assertTrue(Files.notExists(owner));
        try(var files=Files.list(dir)) {assertEquals(1,files.filter(p->p.toString().endsWith(".txt")).count());}
        var recovered=open(save,6);
        assertEquals(List.of(PIN),recovered.points());
        recovered.points().add(SECOND);
        assertFalse(recovered.save(WaypointFileTests::diskFull));
        assertFalse(Files.exists(recovered.target()));
        assertEquals(List.of(PIN),open(save,6).points());
        assertEquals(List.of(),open(save,7).points());
        assertArrayEquals(raw,Files.readAllBytes(legacy));
    }

    @Test void damagedClaimOrChangedLegacyNeverSilentlyBranchesFromEmptyPins() throws IOException {
        Path save=dir.resolve("World");
        String old=Waypoints.worldKey("singleplayer:"+save.toAbsolutePath().normalize());
        Path legacy=dir.resolve(old+".txt"),owner=dir.resolve(old+".owner");
        Files.write(legacy,Waypoints.format(List.of(PIN)));
        var imported=open(save,7);
        Files.write(legacy,Waypoints.format(List.of(SECOND)));
        imported.points().clear();
        assertFalse(imported.save());
        assertEquals(List.of(SECOND),open(save,7).points());
        Files.writeString(owner,"aba7");
        var blocked=open(save,7);
        assertEquals(WaypointFile.Notice.LINK,blocked.notice());
        assertFalse(blocked.writable());
        assertFalse(blocked.save());
        assertTrue(Files.notExists(imported.target()));
        assertEquals("aba7",Files.readString(owner));
        assertEquals(Waypoints.format(List.of(SECOND)),Files.readAllLines(legacy));
    }

    @Test void unsupportedAndPartiallyReadableFilesHaveVisibleReadOnlyReasons() throws IOException {
        Path path=dir.resolve("remote.txt");
        Files.writeString(path,"format=999\n");
        assertEquals(WaypointFile.Notice.FORMAT,WaypointFile.read(path,msg->{}).notice());
        Files.write(path,Waypoints.format(List.of(PIN)));
        Files.writeString(path,"bad line\n",java.nio.file.StandardOpenOption.APPEND);
        byte[] original=Files.readAllBytes(path);
        var blocked=WaypointFile.read(path,msg->{});
        assertEquals(List.of(PIN),blocked.points());
        assertEquals(WaypointFile.Notice.DAMAGED,blocked.notice());
        assertFalse(blocked.save());
        assertArrayEquals(original,Files.readAllBytes(path));
        Files.write(path,Waypoints.format(List.of(PIN)).subList(2,3));
        assertTrue(WaypointFile.read(path,msg->{}).writable());
    }
}
