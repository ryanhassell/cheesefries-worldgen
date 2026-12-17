package org.realisticworldgen.fabric.fauna;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** SMALL FAUNA 2 (SF2-2, design 2.0.3). THE ENTITY-TYPE TAGS THAT DECIDE WHO MAY EAT A PREY THAT DECIDES FOR ITSELF, AND WHO
 *  IS HARDY IN SODA WATER.
 *
 *  <h2>Why a tag</h2>
 *  P1's earthworm, lizard tail, lizard and shrimp swarm each decided {@code takeableBy} with a hardcoded class test ("a corvid or a
 *  duck"). A new hunter was then a code change in the prey. Now the prey asks {@code #realistic_worldgen:eats/<prey id>} (data under
 *  {@code data/realistic_worldgen/tags/entity_type/eats/}), so a new hunter is ONE LINE of data, written by that hunter's own card:
 *  {@code {"id": "realistic_worldgen:robin", "required": false}} where the hunter's type may not be registered yet.
 *  {@code #realistic_worldgen:soda_hardy} is the same device for {@code SodaLakeWater}: an entity type in it is not poisoned by
 *  soda water.
 *
 *  <h2>The one fallback, which logs</h2>
 *  If the tag is not bound (no data loaded: a bare unit-test registry, or a datapack that deleted the file), the answer is the
 *  PRE-SF2 hunter list in {@link #DEFAULTS} -- exactly the old hunters -- and the reason is logged once per tag. A tag that IS
 *  bound is the whole truth, even when empty: a datapack can empty it.
 *
 *  <h2>Test seam</h2>
 *  {@link #useSource} swaps the registry for a map read from the JSON files, so a test can prove that removing a line removes
 *  the permission. It is for tests; the game never calls it. */
public final class FaunaTags {
    private FaunaTags() {}

    /** The tag paths a test or a card may name besides the {@code eats/} ones. */
    public static final String SODA_HARDY="soda_hardy";

    /** Where the values of a tag come from when a test installs its own: type ids listed under {@code entity_type/<tagPath>}. */
    @FunctionalInterface public interface Source {Set<String> values(String tagPath);}
    private static volatile Source source;
    /** TEST ONLY: answer every question from {@code replacement}; null returns to the registry. */
    public static void useSource(Source replacement) {source=replacement;}

    /** The hunters of each tag (the pre-SF2 ones, plus each animal card's own line as it lands, as the file lists them), used only when the tag is not bound (see the class comment). Keyed by tag path. */
    static final Map<String,Set<String>> DEFAULTS=Map.ofEntries(
            Map.entry("eats/earthworm",Set.of(FoodWeb.DUCK,FoodWeb.GARTER_SNAKE,FoodWeb.HEDGEHOG,FoodWeb.ROBIN,FoodWeb.MEERKAT,FoodWeb.BURROWING_OWL,FoodWeb.BADGER,FoodWeb.RACCOON)),   // + SF2-14, SF2-11, SF2-10, SF2-18 (the file lists them too; BN-3 removed the corvids)
            Map.entry("eats/lizard_tail",Set.of(FoodWeb.BURROWING_OWL,FoodWeb.MEERKAT)),   // SF2-18's owl; MF-B8: the meerkat takes a dropped tail
            Map.entry("eats/lizard",Set.of(FoodWeb.SIDEWINDER,FoodWeb.BURROWING_OWL,FoodWeb.MEERKAT)),   // SF2-35, SF2-18 (the file lists them too; BN-3 removed the raven)
            Map.entry("eats/shrimp_swarm",Set.of(FoodWeb.DUCK,FoodWeb.BROOK_TROUT,FoodWeb.PERCH,FoodWeb.BLUEGILL,FoodWeb.CATFISH,FoodWeb.EEL,
                    FoodWeb.SCULPIN,FoodWeb.FLOUNDER,FoodWeb.ARCHERFISH,FoodWeb.NEWT,FoodWeb.TURTLE,
                    FoodWeb.STURGEON)),   // MF-B17
            // SF2-13: the snails' hunters that exist in P1 (the hedgehog's line is SF2-11's: registered now, so the file lists it plainly)
            Map.entry("eats/garden_snail",Set.of(FoodWeb.DUCK,FoodWeb.HEDGEHOG,FoodWeb.BADGER)),
            Map.entry("eats/pond_snail",Set.of(FoodWeb.DUCK,FoodWeb.TURTLE,FoodWeb.BLUEGILL,FoodWeb.CATFISH,FoodWeb.NEWT,
                    FoodWeb.STURGEON,FoodWeb.RACCOON)),   // MF-B17
            // SF2-22 and SF2-40: the whale (a lunge takes whole swarms) and the adelie and emperor penguins (a strike takes 4 to 8).
            Map.entry("eats/krill_swarm",Set.of("realistic_worldgen:whale",FoodWeb.ADELIE,FoodWeb.EMPEROR,FoodWeb.MANTA_RAY)),   // + MORE FAUNA MF-B12 (the file lists it too)
            // SF2-40: the sea otter takes a starfish off the floor.
            Map.entry("eats/starfish",Set.of(FoodWeb.SEA_OTTER)),
            // SF2-25: the duck takes a surfaced mole crab on the shore (A2: BN-3 removed the corvids).
            Map.entry("eats/mole_crab",Set.of(FoodWeb.DUCK)),
            // SF2-23: the flamingo filter-feeds on brine shrimp swarms (the flamingo is the next bird run's; the file lists it as optional)
            Map.entry("eats/brine_shrimp_swarm",Set.of(FoodWeb.FLAMINGO)),
            // SF2-24: the snow bunting flock takes an ice worm (the file lists the table's id and the stock row's id, bunting_flock, as optional lines until the bird card registers whichever it uses).
            Map.entry("eats/ice_worm",Set.of(FoodWeb.SNOW_BUNTING,"realistic_worldgen:bunting_flock")),
            // PF-D2c: the badger and the burrowing owl take a pocket gopher that shows its head.
            Map.entry("eats/pocket_gopher",Set.of(FoodWeb.BADGER,FoodWeb.BURROWING_OWL)),
            Map.entry(SODA_HARDY,Set.of()));

    private static final Map<String,TagKey<EntityType<?>>> KEYS=new ConcurrentHashMap<>();
    private static final Set<String> LOGGED=ConcurrentHashMap.newKeySet();

    /** The tag path of a prey's hunter list: {@code eats/<path of the prey id>}. */
    public static String eatsPath(String preyId) {
        int colon=preyId==null?-1:preyId.indexOf(':');
        return "eats/"+(colon<0?preyId:preyId.substring(colon+1));
    }
    public static TagKey<EntityType<?>> key(String tagPath) {
        return KEYS.computeIfAbsent(tagPath,p->TagKey.create(Registries.ENTITY_TYPE,
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,p)));
    }

    // ---------------------------------------------------------------- the questions

    /** Whether {@code hunterId} may eat {@code preyId}, by the prey's eats tag. */
    public static boolean eats(String preyId,String hunterId) {return listed(eatsPath(preyId),hunterId);}
    /** The same for an entity (reads its type holder when the tag is bound). */
    public static boolean eats(String preyId,Entity hunter) {return hunter!=null&&listed(eatsPath(preyId),hunter);}
    /** Whether an entity type is hardy in soda water (not poisoned by it). */
    public static boolean sodaHardy(String typeId) {return listed(SODA_HARDY,typeId);}
    public static boolean sodaHardy(Entity entity) {return entity!=null&&listed(SODA_HARDY,entity);}

    /** Whether the type id is in the tag. */
    public static boolean listed(String tagPath,String typeId) {
        if(typeId==null||typeId.isEmpty()) return false;
        var replaced=source;
        if(replaced!=null) return replaced.values(tagPath).contains(typeId);
        var key=key(tagPath);
        if(bound(key)) {
            var id=Identifier.tryParse(typeId);
            return id!=null&&BuiltInRegistries.ENTITY_TYPE.get(id).map(holder->holder.is(key)).orElse(false);
        }
        return fallback(tagPath,typeId);
    }
    /** Whether the entity's type is in the tag. */
    public static boolean listed(String tagPath,Entity entity) {
        var replaced=source;
        if(replaced!=null) return replaced.values(tagPath).contains(FoodWeb.id(entity));
        var key=key(tagPath);
        if(bound(key)) return entity.typeHolder().is(key);
        return fallback(tagPath,FoodWeb.id(entity));
    }

    private static boolean bound(TagKey<EntityType<?>> key) {return BuiltInRegistries.ENTITY_TYPE.get(key).isPresent();}

    private static boolean fallback(String tagPath,String typeId) {
        if(LOGGED.add(tagPath)) {
            RealisticWorldgen.LOGGER.warn("Entity-type tag #{}:{} is not loaded; using the built-in hunter list for it "
                    +"(expected only in a bare test registry, or after a datapack removed the file)",RealisticWorldgen.ID,tagPath);
        }
        return DEFAULTS.getOrDefault(tagPath,Set.of()).contains(typeId);
    }
}
