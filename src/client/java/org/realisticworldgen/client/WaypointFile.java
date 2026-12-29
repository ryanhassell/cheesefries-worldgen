package org.realisticworldgen.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import org.realisticworldgen.atlas.Waypoints;
import org.realisticworldgen.fabric.RealisticWorldgen;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Keep the write target with the screen that loaded the pins. Never look up
 *  the current save again when editing a previously opened map. */
final class WaypointFile {
    enum Notice {
        READ("Waypoints read-only","Cannot read file"),
        FORMAT("Waypoints read-only","Unsupported format"),
        DAMAGED("Waypoints read-only","Invalid or excess pins"),
        LINK("Waypoints read-only","Check legacy link"),
        CLAIM("Waypoints read-only","Check space or access"),
        BUSY("Waypoints read-only","File busy, reopen map"),
        RETRY("Pin change not saved","File busy, try again"),
        CONFLICT("Pin change not saved","File changed, reopen map"),
        WRITE("Pin change not saved","Check space or access");

        final String title,detail;
        Notice(String title,String detail) {this.title=title;this.detail=detail;}
    }
    // Keep at most one clean parse each for flags and landmark names. Never
    // retain an editor, its notice, legacy ownership or any survey data.
    private record Parsed(Path path,String text,List<Waypoints.Waypoint> points) {}
    private static Parsed flags,names;
    static void clearParsed() {flags=names=null;}

    private final Path target;
    private final List<Waypoints.Waypoint> points;
    private List<Waypoints.Waypoint> committed;
    private String expected;
    private WaypointFile legacy;
    private Path owner;
    private Notice notice;

    private WaypointFile(Path target,List<Waypoints.Waypoint> points,String expected,Notice notice) {
        this.target=target;
        this.points=new ArrayList<>(points);
        committed=List.copyOf(points);
        this.expected=expected;
        this.notice=notice;
    }
    private static WaypointFile blocked(Notice notice) {return new WaypointFile(null,List.of(),null,notice);}
    Path target() {return target;}
    List<Waypoints.Waypoint> points() {return points;}
    Notice notice() {return notice;}
    boolean writable() {return target!=null&&notice!=Notice.CONFLICT;}

    WaypointFile landmarkNames() {
        if(target==null) return blocked(Notice.READ);
        try {
            return read(target.resolveSibling(target.getFileName()+".landmarks"),
                    message->RealisticWorldgen.LOGGER.warn("Atlas names: {}",message));
        } catch(IOException|SecurityException e) {
            RealisticWorldgen.LOGGER.warn("Cannot read personal landmark names",e);
            return blocked(Notice.READ);
        }
    }

    static WaypointFile open(Minecraft client) {
        Path dir=FabricLoader.getInstance().getConfigDir().resolve("realistic-worldgen").resolve("waypoints");
        Consumer<String> warn=message->RealisticWorldgen.LOGGER.warn("Waypoints: {}",message);
        try {
            var local=client.getSingleplayerServer();
            if(local!=null) return local(dir,local.getWorldPath(LevelResource.ROOT),local.getWorldGenSettings().options().seed(),warn);
            String identity=client.getCurrentServer()==null?"unknown":"server:"+client.getCurrentServer().ip;
            return read(dir.resolve(Waypoints.worldKey(identity)+".txt"),warn);
        } catch(IOException|SecurityException e) {
            RealisticWorldgen.LOGGER.warn("Cannot read waypoints; protecting existing file",e);
            return blocked(Notice.READ);
        }
    }

    static WaypointFile local(Path dir,Path save,long seed,Consumer<String> warn) throws IOException {
        return local(dir,save,seed,warn,Files::writeString);
    }

    static WaypointFile local(Path dir,Path save,long seed,Consumer<String> warn,Writer writer) throws IOException {
        String identity="singleplayer:"+save.toAbsolutePath().normalize();
        String key=Waypoints.worldKey(identity+"\n"+seed);
        Path target=dir.resolve(key+".txt");
        var existing=readIfPresent(target,warn);
        if(existing!=null) return existing;

        // A legacy path-only file has no seed. Bind it once to the first save
        // that opens it, without editing or moving the original. Later saves
        // at that path cannot inherit the pins. Only the hash is stored.
        String old=Waypoints.worldKey(identity);
        Path legacy=dir.resolve(old+".txt");
        if(Files.notExists(legacy)) return read(target,warn);
        Path owner=dir.resolve(old+".owner");
        if(!Files.notExists(owner)) return linked(target,key,legacy,owner,warn);
        try(var channel=lockChannel(dir);var lock=channel.tryLock()) {
            if(lock==null) return blocked(Notice.BUSY);
            existing=readIfPresent(target,warn);
            if(existing!=null) return existing;
            if(!Files.notExists(owner)) return linked(target,key,legacy,owner,warn);
            var imported=read(legacy,warn);
            if(!imported.writable()) return imported;
            if(imported.expected==null) return blocked(Notice.LINK);
            replace(owner,key,writer);
            return seeded(target,imported,owner);
        } catch(OverlappingFileLockException busy) {
            return blocked(Notice.BUSY);
        } catch(IOException|SecurityException failed) {
            warn.accept("Cannot link legacy waypoints: "+failed);
            return blocked(Notice.CLAIM);
        }
    }

    private static WaypointFile linked(Path target,String key,Path legacy,Path owner,Consumer<String> warn) throws IOException {
        String claimed=Files.readString(owner);
        if(!claimed.matches("[a-f0-9]{24}")) return blocked(Notice.LINK);
        if(!claimed.equals(key)||!Files.notExists(target)) return read(target,warn);
        var imported=read(legacy,warn);
        if(!imported.writable()) return imported;
        return imported.expected==null?blocked(Notice.LINK):seeded(target,imported,owner);
    }

    private static WaypointFile seeded(Path target,WaypointFile imported,Path owner) {
        var result=new WaypointFile(target,imported.points,null,null);
        result.legacy=imported;
        result.owner=owner;
        return result;
    }

    static WaypointFile read(Path file,Consumer<String> warn) throws IOException {
        var existing=readIfPresent(file,warn);
        return existing!=null?existing:new WaypointFile(file,List.of(),null,null);
    }

    // Probe once per attempt. Only absence permits a legacy lookup, even if the
    // seeded file is empty, damaged or from a newer version.
    private static WaypointFile readIfPresent(Path file,Consumer<String> warn) throws IOException {
        if(Files.notExists(file)) return null;
        String data=Files.readString(file);
        // Always read the file: an external edit can preserve both size and
        // timestamp. Each screen still gets a fresh, independently editable list.
        boolean labels=file.getFileName().toString().endsWith(".landmarks");
        var prior=labels?names:flags;
        if(prior!=null&&prior.path.equals(file)&&prior.text.equals(data))
            return new WaypointFile(file,prior.points,data,null);
        var lines=data.lines().toList();
        var warnings=new ArrayList<String>();
        var points=Waypoints.parse(lines,warnings::add);
        warnings.forEach(warn);
        if(!warnings.isEmpty()) {
            for(String raw:lines) {
                String line=raw.strip();
                if(!line.startsWith("format=")) continue;
                try {if(Integer.parseInt(line.substring(7).strip())==Waypoints.FORMAT) continue;}
                catch(NumberFormatException ignored) {}
                return new WaypointFile(null,points,null,Notice.FORMAT);
            }
            // Headerless legacy files remain importable if every record was understood.
            long records=lines.stream().map(String::strip)
                    .filter(l->!l.isEmpty()&&!l.startsWith("#")&&!l.startsWith("format=")).count();
            if(records!=points.size()) return new WaypointFile(null,points,null,Notice.DAMAGED);
        } else if(data.length()<=32768&&!points.isEmpty()) {
            var parsed=new Parsed(file,data,List.copyOf(points));
            if(labels) names=parsed; else flags=parsed;
        }
        return new WaypointFile(file,points,data,null);
    }

    // Keep the lock on a stable inode, independent of the file being replaced.
    private static FileChannel lockChannel(Path dir) throws IOException {
        return FileChannel.open(dir.resolve(".waypoints.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
    }

    private boolean unchanged() throws IOException {
        if(expected!=null) return Files.exists(target)&&expected.equals(Files.readString(target));
        if(!Files.notExists(target)) return false;
        return legacy==null||(legacy.unchanged()&&target.getFileName().toString().equals(Files.readString(owner)+".txt"));
    }

    boolean save() {return save(Files::writeString);}

    boolean save(Writer writer) {
        if(!writable()) return rollback(notice);
        boolean published=false;
        try {
            Files.createDirectories(target.getParent());
            try(var channel=lockChannel(target.getParent());var lock=channel.tryLock()) {
                if(lock==null) return rollback(Notice.RETRY);
                if(!unchanged()) return rollback(Notice.CONFLICT);
                String data=String.join("\n",Waypoints.format(points))+"\n";
                replace(target,data,writer);
                published=true;
                expected=data;
                legacy=null;
                committed=List.copyOf(points);
                notice=null;
                return true;
            }
        } catch(OverlappingFileLockException busy) {
            return rollback(Notice.RETRY);
        } catch(IOException|SecurityException failed) {
            // A lock release error after the rename cannot undo a committed edit.
            return published||rollback(Notice.WRITE);
        }
    }

    private boolean rollback(Notice reason) {
        points.clear();
        points.addAll(committed);
        notice=reason;
        return false;
    }

    @FunctionalInterface interface Writer {void write(Path temp,String data) throws IOException;}

    private static void replace(Path target,String data,Writer writer) throws IOException {
        Path temp=Files.createTempFile(target.getParent(),".waypoints-",".tmp");
        try {
            writer.write(temp,data);
            try(var file=FileChannel.open(temp,StandardOpenOption.WRITE)) {file.force(true);}
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } catch(IOException|SecurityException failure) {
            try {Files.deleteIfExists(temp);} catch(IOException|SecurityException cleanup) {failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
}
