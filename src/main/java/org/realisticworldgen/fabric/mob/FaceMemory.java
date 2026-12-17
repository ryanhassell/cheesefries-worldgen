package org.realisticworldgen.fabric.mob;

import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** R308, R366. AN ANIMAL THAT KNOWS A PLAYER'S FACE.
 *
 *  R308: "They remember: a player who breaks a nest or a cache is mobbed and scolded on sight afterwards, and one who
 *  leaves food is followed." A crow really does this -- it learns an individual human and holds it for
 *  years, and it teaches its neighbours -- and it is the thing that turns a bird into a character a player has a
 *  history with. R327's crows will want exactly the same, so it is here and not in the bird.
 *
 *  Two lists, keyed by the player's UUID and not by the entity, so a grudge survives the player logging out, dying and
 *  coming back: a GRUDGE and a FRIEND, each with the game tick it lapses at. Bounded at {@link #MOST} faces a list,
 *  oldest forgotten first, so an animal carries a few bytes whatever happens around it. */
public final class FaceMemory {
    /** How many faces one animal keeps on each list. */
    public static final int MOST=8;
    private final LinkedHashMap<UUID,Long> grudges=new LinkedHashMap<>(),friends=new LinkedHashMap<>();

    /** Holds a grudge against a face until {@code until}. A friend who wrongs it stops being one. */
    public void grudge(UUID face,long until) {
        friends.remove(face);
        put(grudges,face,until);
    }
    /** Remembers a face kindly until {@code until}, unless it holds a grudge against it: food does not buy back a
     *  robbed nest. */
    public void befriend(UUID face,long now,long until) {
        if(grudgeAgainst(face,now)) return;
        put(friends,face,until);
    }
    public boolean grudgeAgainst(UUID face,long now) {return live(grudges,face,now);}
    public boolean friendOf(UUID face,long now) {return live(friends,face,now);}
    /** Every face it currently holds something against, for an animal looking about for one. */
    public Iterable<UUID> grudges(long now) {
        grudges.values().removeIf(until->until<=now);
        return java.util.List.copyOf(grudges.keySet());
    }
    public Iterable<UUID> friends(long now) {
        friends.values().removeIf(until->until<=now);
        return java.util.List.copyOf(friends.keySet());
    }
    public boolean empty() {return grudges.isEmpty()&&friends.isEmpty();}

    private static void put(LinkedHashMap<UUID,Long> list,UUID face,long until) {
        var was=list.remove(face);
        list.put(face,was==null?until:Math.max(was,until));
        while(list.size()>MOST) list.remove(list.keySet().iterator().next());
    }
    private static boolean live(Map<UUID,Long> list,UUID face,long now) {
        var until=list.get(face);
        return until!=null&&until>now;
    }

    public void save(ValueOutput output) {
        write(output.childrenList("Grudges"),grudges);
        write(output.childrenList("Friends"),friends);
    }
    private static void write(ValueOutput.ValueOutputList list,Map<UUID,Long> faces) {
        for(var entry:faces.entrySet()) {
            var child=list.addChild();
            child.putString("Face",entry.getKey().toString());
            child.putLong("Until",entry.getValue());
        }
    }
    public void load(ValueInput input) {
        read(input.childrenListOrEmpty("Grudges"),grudges);
        read(input.childrenListOrEmpty("Friends"),friends);
    }
    private static void read(ValueInput.ValueInputList list,LinkedHashMap<UUID,Long> faces) {
        faces.clear();
        for(var child:list) {
            try {put(faces,UUID.fromString(child.getStringOr("Face","")),child.getLongOr("Until",0));}
            catch(IllegalArgumentException malformed) {/* a face that cannot be read is a face forgotten */}
        }
    }
}
