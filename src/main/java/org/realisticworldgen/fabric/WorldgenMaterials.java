package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.io.IOException;

/** Immutable, registry-backed rock/sediment palettes; a saved digest rejects changed worldgen materials. */
final class WorldgenMaterials {
    private final BlockState[][] rock,sediment,lithology;
    private final BlockState[][] familyRock,familyGravel;
    /** Sulfur is an accent, not a province and not a grade, so it gets its own palette rather than an enum
     *  entry: see Fumaroles for why a vapour crust is the wrong shape for either classification. */
    private final BlockState[] sulfur;
    /** R218. The rainbow mountains' band colours, one palette per RainbowMountains.Colour, from {@code rainbow/<colour>} tags. */
    private final BlockState[][] rainbow;
    private final String fingerprint;
    WorldgenMaterials() {
        this(false);
    }
    WorldgenMaterials(boolean expandedRocks) {
        rock=new BlockState[Geology.Province.values().length][];sediment=new BlockState[Sediment.values().length][];
        lithology=new BlockState[Lithology.Unit.values().length][];
        StringBuilder identities=new StringBuilder();
        for(var p:Geology.Province.values())rock[p.ordinal()]=load("geology/"+p.id(),identities);
        for(var s:Sediment.values())sediment[s.ordinal()]=load("sediment/"+s.name().toLowerCase(Locale.ROOT),identities);
        // One block per unit, deliberately. A rock unit is a NAMED rock — the point of R176 is that a player
        // can say what a region is made of — and a palette of three greys picked by noise is exactly the
        // mottle the units replaced. Variety comes from there being fifteen units in an ordered sequence.
        for(var u:Lithology.Unit.values()) if(u!=Lithology.Unit.GREYWACKE) lithology[u.ordinal()]=load("lithology/"+u.name().toLowerCase(Locale.ROOT),identities);
        // R246. Greywacke is painted as vanilla's plain stone, which is the gneiss palette. Shared rather than a tag of its
        // own so the saved material digest of every world is unchanged.
        lithology[Lithology.Unit.GREYWACKE.ordinal()]=lithology[Lithology.Unit.GNEISS.ordinal()];
        sulfur=load("accent/sulfur",identities);
        rainbow=new BlockState[RainbowMountains.Colour.values().length][];
        for(var c:RainbowMountains.Colour.values()) rainbow[c.ordinal()]=load("rainbow/"+c.id(),identities);
        familyRock=expandedRocks?new BlockState[RockFamily.values().length][]:null;
        familyGravel=expandedRocks?new BlockState[RockFamily.values().length][]:null;
        // No extra tags or digest entries for legacy saves: their material identity stays byte-for-byte stable.
        if(expandedRocks) for(var family:RockFamily.values()) {
            familyRock[family.ordinal()]=load("rock_strata/"+family.id(),identities);
            familyGravel[family.ordinal()]=load("gravel/"+family.id(),identities);
        }
        try {fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identities.toString().getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    private static BlockState[] load(String path,StringBuilder identities) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);var tag=TagKey.create(Registries.BLOCK,id);
        var states=BuiltInRegistries.BLOCK.get(tag).orElseThrow(()->new IllegalArgumentException("Missing worldgen material tag #"+id)).stream()
                .map(holder->holder.value().defaultBlockState()).sorted(Comparator.comparing(s->BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString())).toArray(BlockState[]::new);
        if(states.length==0)throw new IllegalArgumentException("Worldgen material tag #"+id+" is empty");
        identities.append(id).append('=');
        for(var state:states) {
            if(state.isAir()||!state.getFluidState().isEmpty()||!state.isSolidRender())throw new IllegalArgumentException("Worldgen material tag #"+id+" contains a non-solid or fluid block: "+state);
            identities.append(BuiltInRegistries.BLOCK.getKey(state.getBlock())).append(',');
        }
        identities.append('\n');return states;
    }
    void verifyOrCreate(Path manifest,boolean existingWorld) throws IOException {
        if(manifest==null)return;
        Path path=manifest.resolveSibling(manifest.getFileName()+".materials");String expected="RWGM1\n"+fingerprint+"\n";
        if(Files.exists(path)) {
            if(Files.size(path)>1024||!Files.readString(path).equals(expected))throw new IOException("Saved geology/sediment material tags differ. Restore the original data packs before loading "+manifest);
        } else {
            if(existingWorld)throw new IOException("Saved planet material identity is missing: "+path+". Restore it from the matching world backup; refusing to guess old palettes.");
            Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),"planet-materials-",".tmp");
            try {
                try(var channel=java.nio.channels.FileChannel.open(temporary,StandardOpenOption.WRITE)) {
                    var bytes=java.nio.ByteBuffer.wrap(expected.getBytes(StandardCharsets.UTF_8));while(bytes.hasRemaining())channel.write(bytes);channel.force(true);
                }
                Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE);
            }
            finally {Files.deleteIfExists(temporary);}
        }
    }
    BlockState rock(Geology.Province province,long seed,int x,int y,int z) {return choose(rock[province.ordinal()],seed+province.ordinal()*409L,x,y,z);}
    BlockState sediment(Sediment kind,long seed,int x,int y,int z) {return choose(sediment[kind.ordinal()],seed+kind.ordinal()*509L,x,y,z);}
    BlockState lithology(Lithology.Unit unit,long seed,int x,int y,int z) {return choose(lithology[unit.ordinal()],seed+unit.ordinal()*613L,x,y,z);}
    BlockState lithology(Lithology.Unit unit,Geology.Province province,boolean expandedBed,long seed,int x,int y,int z) {
        if(!expandedBed) return lithology(unit,seed,x,y,z);
        var family=familyRock==null?null:RockFamily.of(unit,province);
        return family==null?lithology(unit,seed,x,y,z):choose(familyRock[family.ordinal()],seed+family.ordinal()*613L,x,y,z);
    }
    /** Contact metamorphism is selected once per column, then checked against the original bed at this exact y.
     *  It is independent of the coarse regional rock-family substitution and never converts diorite to contact marble. */
    BlockState lithology(Lithology.Unit unit,Geology.Province province,boolean expandedBed,
                        org.realisticworldgen.planet.Deposits.MarbleColumn marble,long seed,int x,int y,int z) {
        if(marble==null||!marble.marbleAt(y,unit))return lithology(unit,province,expandedBed,seed,x,y,z);
        var family=RockFamily.MARBLE;
        return familyRock==null?RockContent.rock(family).defaultBlockState()
                :choose(familyRock[family.ordinal()],seed+family.ordinal()*613L,x,y,z);
    }
    BlockState sediment(Sediment kind,Lithology.Unit source,Geology.Province province,boolean expandedBed,long seed,int x,int y,int z) {
        var family=familyGravel==null||kind!=Sediment.GRAVEL?null:expandedBed?RockFamily.of(source,province):RockFamily.original(source);
        return family==null?sediment(kind,seed,x,y,z):choose(familyGravel[family.ordinal()],seed+family.ordinal()*509L,x,y,z);
    }
    BlockState sulfur(long seed,int x,int y,int z) {return choose(sulfur,seed+811L,x,y,z);}
    BlockState rainbow(RainbowMountains.Colour colour,long seed,int x,int y,int z) {return choose(rainbow[colour.ordinal()],seed+colour.ordinal()*719L,x,y,z);}
    private static BlockState choose(BlockState[] choices,long seed,int x,int y,int z) {
        // All fifteen lithology tags hold exactly ONE block by design (see the comment on the palette above),
        // and so do three of the sediment tags and the sulfur one. With one choice the clamp below pins the
        // index to 0 whatever the noise says, so the eight-corner value noise was being computed and thrown
        // away — once for every block the surface pass paints, about 11,500 in a land chunk. Flight Recorder
        // put lithology() at 14.3% of the mod's own surface pass and 0.94% of all planet generation, entirely
        // in noise inlined here. Returning the single entry is the same block by construction, not an
        // approximation, and the palettes stay datapack-driven: add a second block to a tag and the noise
        // comes back.
        if(choices.length==1) return choices[0];
        double field=(Noise.value(seed,x/120.0,y/12.0,z/120.0)+1)*.5;
        return choices[Math.clamp((int)(field*choices.length),0,choices.length-1)];
    }
}
