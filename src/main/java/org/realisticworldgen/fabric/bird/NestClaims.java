package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.realisticworldgen.fabric.mob.Spots;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** BIRDS-NESTS 2.5 and 2.7 (BN-9). WHO OWNS WHICH NEST, across every species. The old rule looked only at birds of the
 *  asking bird's own class, so a robin and a woodpecker could take one hollow; this is one claim a cell, held by a PAIR.
 *
 *  It is {@link Spots.Claims} (kind {@link #KIND}, capacity {@link #CAPACITY}) with a longer life than a perch's: a nest
 *  claim lasts {@link #TTL} ticks without a refresh, and the nesting goal refreshes it as it runs, so a bird that dies or
 *  is unloaded frees its nest in about five minutes and a bird that is merely away foraging keeps it. The holder is the
 *  pair: {@link #holder} is the bird's own id until it has a mate and a symmetric id of the two after, so both of a pair
 *  hold the one claim and a third bird is refused. Pure over a {@link Spots.Claims} and a clock, so it is tested without
 *  a world; the {@link Level} overloads use the level's own table. */
public final class NestClaims {
    private NestClaims() {}

    public static final byte KIND=(byte)'N';
    public static final int CAPACITY=1,TTL=6000;
    private static final Map<Level,Spots.Claims> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());

    public static Spots.Claims of(Level level) {return LEVELS.computeIfAbsent(level,l->new Spots.Claims(TTL));}
    /** A fresh table with the nest life, for a test. */
    public static Spots.Claims table() {return new Spots.Claims(TTL);}

    /** The id the claim is held under: the bird itself when it is single, else one id both of the pair give. */
    public static UUID holder(UUID self,UUID mate) {
        if(mate==null) return self;
        var lo=self.compareTo(mate)<=0?self:mate;
        var hi=lo==self?mate:self;
        return new UUID((lo.getMostSignificantBits()*31+hi.getMostSignificantBits())^0x4E455354L,
                (lo.getLeastSignificantBits()*31+hi.getLeastSignificantBits())^0x50414952L);
    }

    /** Takes (or keeps) the nest for the pair; false when another pair holds it. A single bird that has since found a mate
     *  hands its own claim over to the pair's. */
    public static boolean claim(Spots.Claims claims,BlockPos pos,UUID self,UUID mate,long now) {
        if(mate!=null) {claims.release(pos,KIND,self);claims.release(pos,KIND,mate);}
        return claims.claim(pos,KIND,holder(self,mate),CAPACITY,now);
    }
    /** Whether the nest is free for this pair (unclaimed, or already theirs). */
    public static boolean free(Spots.Claims claims,BlockPos pos,UUID self,UUID mate,long now) {
        if(claims.free(pos,KIND,holder(self,mate),CAPACITY,now)) return true;
        // A single bird whose mate arrived since: its own earlier claim still counts as the pair's.
        return mate!=null&&(claims.free(pos,KIND,self,CAPACITY,now)||claims.free(pos,KIND,mate,CAPACITY,now));
    }
    public static void release(Spots.Claims claims,BlockPos pos,UUID self,UUID mate) {
        claims.release(pos,KIND,holder(self,mate));
        claims.release(pos,KIND,self);
        if(mate!=null) claims.release(pos,KIND,mate);
    }
    public static boolean claimed(Spots.Claims claims,BlockPos pos,long now) {return claims.held(pos,KIND,now);}
    /** Every claimed nest cell within {@code r} (blocks, horizontally) of the centre. */
    public static List<BlockPos> heldNear(Spots.Claims claims,BlockPos centre,int r,long now) {
        return claims.cells(KIND,now).stream().filter(c->Math.abs(c.getX()-centre.getX())<=r&&Math.abs(c.getZ()-centre.getZ())<=r).toList();
    }

    // ------------------------------------------------------------------------------------------ the live level

    public static boolean claim(Level level,BlockPos pos,UUID self,UUID mate) {return claim(of(level),pos,self,mate,level.getGameTime());}
    public static boolean free(Level level,BlockPos pos,UUID self,UUID mate) {return free(of(level),pos,self,mate,level.getGameTime());}
    public static void release(Level level,BlockPos pos,UUID self,UUID mate) {release(of(level),pos,self,mate);}
    public static boolean claimed(Level level,BlockPos pos) {return claimed(of(level),pos,level.getGameTime());}
    public static List<BlockPos> heldNear(Level level,BlockPos centre,int r) {return heldNear(of(level),centre,r,level.getGameTime());}

    /** Hooks the burrow block's collapse rule to the claims: a claimed burrow never ages (BN-8 left the hook). */
    public static void install() {
        BirdBurrowBlock.CLAIMED=(level,pos)->claimed(level,pos);
    }
}
