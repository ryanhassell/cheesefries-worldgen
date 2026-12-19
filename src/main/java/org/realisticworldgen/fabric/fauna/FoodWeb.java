package org.realisticworldgen.fabric.fauna;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Bucketable;
import net.minecraft.world.entity.Mob;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** SMALL FAUNA 2.0.3. WHO EATS WHAT, in one table keyed by entity type id (strings), so a hunter never needs the prey's
 *  class and a type that does not exist yet simply never matches.
 *
 *  <h2>The rule that keeps the old game the old game</h2>
 *  The table knows only the new small animals (and the crayfish). {@link #known} says whether a prey is one of them. For
 *  anything else -- a vanilla cod, a salmon, a tropical fish, another mod's fish -- {@link #allows}, {@link #fits} and
 *  {@link #bottomBound} answer "yes, as before" and every hunter keeps the rule it already had, bit for bit. The table
 *  narrows only for the new animals.
 *
 *  <h2>Pure core, thin entity layer</h2>
 *  Every rule is a function of strings and numbers ({@link #eats(String,String)}, {@link #fits(String,String,double)}), so a
 *  test needs no level. The {@link Entity} overloads only read the type id and the {@code SCALE} and delegate.
 *
 *  <h2>Size gate</h2>
 *  {@code WIDTH(prey) * scale <= MOUTH(hunter)}. WIDTH is the unscaled hitbox width of 2.1; the entity overload multiplies
 *  by {@link LivingEntity#getScale} (so a giant catfish at scale 2.2 is {@code .8*2.2=1.76}, refused by an otter at 1.0 and
 *  a heron at .8). One deliberate departure: an eel's gate width is its GIRTH (.45), not its .9 length, because the table
 *  has a heron swallowing an eel and a heron swallows by the girth; likewise the earthworm (.05 thick) and a lizard tail. */
public final class FoodWeb {
    private FoodWeb() {}

    private static final String NS="realistic_worldgen:";
    private static String rw(String path) {return NS+path;}

    // ---------------------------------------------------------------- hunters
    public static final String OTTER=rw("river_otter"),HERON=rw("heron"),
            ADELIE=rw("adelie_penguin"),EMPEROR=rw("emperor_penguin"),DUCK=rw("duck"),
            /** BN-1: the vanilla dolphin works bait balls in temperate and warm seas (the gannet and pelican are gone). */
            DOLPHIN="minecraft:dolphin",
            SABLE=rw("sable"),ORCA=rw("orca"),SEA_OTTER=rw("sea_otter");
    /** BIG FAUNA BF-B1: the bison. Never hunted by a mouth of this web (a width past every mouth, no worth). */
    public static final String BISON=rw("bison");
    /** BIG FAUNA BF-B3: the snow leopard, a land hunter of the crags (ibex, goat, rabbit); itself never hunted by a mouth of this web. */
    public static final String SNOW_LEOPARD=rw("snow_leopard"),IBEX=rw("ibex"),GOAT="minecraft:goat",RABBIT="minecraft:rabbit";
    /** BIG FAUNA BF-B4: the grey seal. It takes herring; an orca takes it (one, then it is sated: OrcaSealChaseGoal). */
    public static final String GREY_SEAL=rw("grey_seal");
    /** BIG FAUNA BF-B5: the saiga. Small, but never hunted by a mouth of this web (no worth): a wolf pack takes it through {@code PackHunt}. */
    public static final String SAIGA=rw("saiga");
    /** BIG FAUNA BF-B8: the crocodile. A hunter of the water edge by its own {@code AmbushGoal} (a size and {@code WildPrey}, not a mouth of this web); nothing here takes it. */
    public static final String CROCODILE=rw("crocodile");
    /** BIG FAUNA BF-B7: the hippo. A 1.7 wide animal no mouth of this web takes (no worth). */
    public static final String HIPPO=rw("hippo");
    /** BIG FAUNA BF-B10: the marine iguana. A weed grazer of the shore; nothing in this web takes it (no worth). */
    public static final String MARINE_IGUANA=rw("marine_iguana");
    /** BIG FAUNA BF-B6: the elephant. A width past every mouth of this web (1.9), no worth: never hunted. */
    public static final String ELEPHANT=rw("elephant");
    /** BIG FAUNA BF-B9: the Andean condor. No hunter of this web takes it (no worth): it is a scavenger and nothing hunts it here. */
    public static final String ANDEAN_CONDOR=rw("andean_condor");
    // ---------------------------------------------------------------- prey (and the fish hunters among them)
    public static final String MINNOW=rw("minnow"),BROOK_TROUT=rw("brook_trout"),PERCH=rw("yellow_perch"),
            BLUEGILL=rw("bluegill"),CATFISH=rw("catfish"),HERRING=rw("herring"),MUDSKIPPER=rw("mudskipper"),
            EEL=rw("eel"),SCULPIN=rw("sculpin"),ARCHERFISH=rw("archerfish"),FLOUNDER=rw("flounder"),
            SHRIMP=rw("shrimp_swarm"),NEWT=rw("newt"),TURTLE=rw("painted_turtle"),EARTHWORM=rw("earthworm"),
            LIZARD=rw("lizard"),LIZARD_TAIL=rw("lizard_tail"),SQUIRREL=rw("squirrel"),CRAYFISH=rw("crayfish");

    // ---------------------------------------------------------------- SMALL FAUNA 2 (SF2-2): the new mouths and the new prey
    /** The new hunters (2.0.3). Their types are registered by their own cards; a string never needs the class. */
    public static final String ROBIN=rw("robin"),HEDGEHOG=rw("hedgehog"),GARTER_SNAKE=rw("garter_snake"),
            KINGFISHER=rw("kingfisher"),BURROWING_OWL=rw("burrowing_owl"),SIDEWINDER=rw("sidewinder"),
            FENNEC=rw("fennec"),SNOW_BUNTING=rw("snow_bunting"),FLAMINGO=rw("flamingo"),OCTOPUS=rw("octopus");
    /** The new prey the hunters above (and the P1 hunters) take. */
    public static final String GARDEN_SNAIL=rw("garden_snail"),POND_SNAIL=rw("pond_snail"),PUPFISH=rw("pupfish"),
            MOLE_CRAB=rw("mole_crab"),ICE_WORM=rw("ice_worm"),BRINE_SHRIMP=rw("brine_shrimp_swarm"),KRILL=rw("krill_swarm"),
            STARFISH=rw("starfish"),CRAB=rw("crab"),HERMIT_CRAB=rw("hermit_crab");
    /** TOXIC, refused by every hunter: nothing lists them. */
    public static final String DART_FROG=rw("dart_frog"),SEA_SLUG=rw("sea_slug"),COMB_JELLY=rw("comb_jelly");
    /** NEVER HUNTED (2.0.3): no row anywhere. Known to the table so the legacy "unknown prey: yes" never reaches them. */
    public static final String HUMMINGBIRD=rw("hummingbird"),CANYON_WREN=rw("canyon_wren"),DIPPER=rw("dipper"),SWIFTLET=rw("cave_swiftlet"),
            PTARMIGAN=rw("ptarmigan"),SNOW_MONKEY=rw("snow_monkey"),CHAMELEON=rw("dwarf_chameleon"),
            PEBBLE_TOAD=rw("pebble_toad"),SEAHORSE=rw("seahorse"),YETI_CRAB=rw("yeti_crab"),MOLE=rw("mole"),
            /** BF-B2: a big animal no small hunter takes (a 1.4 wide gate, no worth). */
            MOOSE=rw("moose"),
            /** PF-D2c: the pocket gopher that shows its head at a fresh mound; the badger and the burrowing owl take it. */
            POCKET_GOPHER=rw("pocket_gopher");

    // ---------------------------------------------------------------- MORE FAUNA (design/more-fauna/G0.md 1.2, MF-G0b)
    /** The ids of the twenty MORE FAUNA animals (each entity's registry path equals its id here). Ids only: no row, so {@link #known}
     *  and {@link #allows} are unchanged until a B card writes its rows in its own block below. */
    public static final String RED_DEER=rw("red_deer"),WILD_BOAR=rw("wild_boar"),BADGER=rw("badger"),RACCOON=rw("raccoon"),
            LYNX=rw("lynx"),SNOWSHOE_HARE=rw("snowshoe_hare"),DESERT_TORTOISE=rw("desert_tortoise"),MEERKAT=rw("meerkat"),
            ROCK_HYRAX=rw("rock_hyrax"),VICUNA=rw("vicuna"),BELUGA=rw("beluga"),MANTA_RAY=rw("manta_ray"),
            REEF_SHARK=rw("reef_shark"),MIDNIGHT_PARROTFISH=rw("midnight_parrotfish"),HAGFISH=rw("hagfish"),ANGLERFISH=rw("anglerfish"),CUTTLEFISH=rw("cuttlefish"),
            STURGEON=rw("sturgeon"),PIKE=rw("pike"),MUSSEL=rw("freshwater_mussel"),MANATEE=rw("manatee");
    /** The twenty ids, in the order of G0 1.2. */
    public static final java.util.List<String> MORE_FAUNA=java.util.List.of(RED_DEER,WILD_BOAR,BADGER,RACCOON,LYNX,SNOWSHOE_HARE,
            DESERT_TORTOISE,MEERKAT,ROCK_HYRAX,VICUNA,BELUGA,MANTA_RAY,REEF_SHARK,HAGFISH,ANGLERFISH,CUTTLEFISH,STURGEON,PIKE,MUSSEL,
            MANATEE);

    /** LARGE FAUNA 2 (LF2-G0): the ids of the fifteen large animals, DECLARED IDS-ONLY. No row, no worth, no width: {@link #known} and
     *  {@link #allows} are unchanged until a B card writes its rows. Each entity's registry path will equal its id here. */
    public static final String GIRAFFE=rw("giraffe"),WHITE_RHINOCEROS=rw("white_rhinoceros"),WILDEBEEST=rw("wildebeest"),LION=rw("lion"),
            OSTRICH=rw("ostrich"),CAPYBARA=rw("capybara"),ANACONDA=rw("anaconda"),KOMODO_DRAGON=rw("komodo_dragon"),YAK=rw("yak"),
            WHALE_SHARK=rw("whale_shark"),KANGAROO=rw("kangaroo"),TIGER=rw("tiger"),GORILLA=rw("gorilla"),OKAPI=rw("okapi"),TAPIR=rw("tapir");
    /** The fifteen ids, in the order of LARGE-FAUNA-2 section 1. */
    public static final java.util.List<String> LARGE_FAUNA_2=java.util.List.of(GIRAFFE,WHITE_RHINOCEROS,WILDEBEEST,LION,OSTRICH,CAPYBARA,
            ANACONDA,KOMODO_DRAGON,YAK,WHALE_SHARK,KANGAROO,TIGER,GORILLA,OKAPI,TAPIR);

    /** What a fish is worth when nothing says otherwise (R365's .34). */
    public static final float DEFAULT_WORTH=.34F;

    /** WORTH of a meal of this prey, by prey (2.0.3). The same for every hunter that eats it. */
    private static final Map<String,Float> WORTH=new HashMap<>();
    /** Unscaled gate width of each KNOWN prey (2.1). */
    private static final Map<String,Float> WIDTH=new HashMap<>();
    /** MOUTH of each hunter (2.0.3): the widest prey it takes. */
    private static final Map<String,Float> MOUTH=new HashMap<>();
    /** hunter -> the prey ids it eats. */
    private static final Map<String,Set<String>> EATS=new HashMap<>();
    /** Prey that sit on the bed whatever they are doing (an ambush hunter or a bed-crawler). */
    private static final Set<String> BED_BOUND=new HashSet<>();
    /** What a meal is worth to ONE hunter when that differs from the prey's own worth (2.0.3's table), keyed {@code hunter>prey}. */
    private static final Map<String,Float> PAIR_WORTH=new HashMap<>();
    /** Pairs that refuse a strike now and then (the roll is the caller's): {@code hunter>prey} to the chance. */
    private static final Map<String,Float> REFUSALS=new HashMap<>();
    /** Hunters whose take DISCARDS the prey and so never touch a kept animal (custom name or persistence required). */
    private static final Set<String> DISCARDERS=new HashSet<>();
    /** The only hunters that take an eft, which every other hunter refuses (P1 D7; SF2-2 exempts the garter snake only). */
    private static final Set<String> EFT_TAKERS=new HashSet<>();

    /** MORE FAUNA (G0 1.2): vanilla fish a hunter takes, keyed {@code hunter>vanillaId} to {gate width, worth}. Its own map, never
     *  {@link #WIDTH}: a vanilla id must stay {@link #known} false, so every old hunter keeps the legacy "unknown prey: yes". */
    private static final Map<String,float[]> VANILLA=new HashMap<>();
    /** Vanilla animals no MORE FAUNA hunter may be given a row for (G0 1.2): they have rules of their own. */
    private static final Set<String> NO_VANILLA_ROW=Set.of("minecraft:pufferfish","minecraft:squid","minecraft:glow_squid",
            "minecraft:dolphin","minecraft:axolotl","minecraft:turtle","minecraft:salmon");

    private static void prey(String id,float width,float worth) {WIDTH.put(id,width);WORTH.put(id,worth);}
    /** A vanilla prey row for one hunter (the reef shark's cod, the cuttlefish's tropical fish). Throws for the animals in
     *  {@link #NO_VANILLA_ROW}, and for an id outside the vanilla namespace. */
    static void vanillaPrey(String hunter,String vanillaId,float width,float worth) {
        if(NO_VANILLA_ROW.contains(vanillaId)) throw new IllegalArgumentException("no vanilla prey row for "+vanillaId);
        if(!vanillaId.startsWith("minecraft:")) throw new IllegalArgumentException("not a vanilla id: "+vanillaId);
        VANILLA.put(hunter+">"+vanillaId,new float[]{width,worth});
    }
    private static void hunter(String id,float mouth,String... eats) {
        MOUTH.put(id,mouth);
        EATS.computeIfAbsent(id,k->new HashSet<>()).addAll(Set.of(eats));
    }

    static {
        prey(MINNOW,.30F,.10F);       prey(BROOK_TROUT,.55F,.34F);   prey(PERCH,.45F,.30F);
        prey(BLUEGILL,.40F,.25F);     prey(CATFISH,.80F,.40F);       prey(HERRING,.40F,.25F);
        prey(MUDSKIPPER,.35F,.10F);   prey(EEL,.45F,.40F);           prey(SCULPIN,.35F,.08F);
        prey(ARCHERFISH,.45F,.25F);   prey(FLOUNDER,.70F,.30F);      prey(SHRIMP,.10F,.08F);
        prey(NEWT,.35F,.10F);         prey(TURTLE,.60F,.30F);        prey(EARTHWORM,.05F,.05F);
        prey(LIZARD,.35F,.10F);       prey(LIZARD_TAIL,.10F,.05F);   prey(SQUIRREL,.40F,.30F);
        prey(CRAYFISH,.30F,.20F);
        // LF2-B1: the giraffe. Worth .60 (worth 0 would mean never hunted). The gate width stays 1.40 although the box is 1.2 (`fits` is the gate width times
        // the scale against the mouth), so the lion's 1.2 mouth refuses every adult (1.40 x 1.08 bull / 1.40 cow) and takes the calf (1.40 x .42 = .59).
        prey(GIRAFFE,1.40F,.60F);
        // The lion takes calves, but adult giraffes exceed the mouth limit.
        prey(LION,.90F,0F);
        hunter(LION,1.2F,GIRAFFE,WILDEBEEST,OSTRICH);
        // SF2-2. A newt's gate width is its GIRTH (.30), as the eel's is, so the garter snake's .3 mouth can swallow it.
        WIDTH.put(NEWT,.30F);
        // The new prey, widths from 2.1 (a swarm's or a worm's is a member's / its girth); crab and hermit crab by the carapace
        // (.70) rather than the .9 leg span, so the octopus's .8 mouth takes both.
        prey(GARDEN_SNAIL,.25F,.15F);  prey(POND_SNAIL,.20F,.10F);  prey(GARTER_SNAKE,.40F,.30F);
        prey(PUPFISH,.25F,.15F);       prey(MOLE_CRAB,.40F,.15F);   prey(ICE_WORM,.10F,.10F);
        prey(BRINE_SHRIMP,.10F,.08F);  prey(KRILL,.10F,.08F);       prey(STARFISH,.60F,.20F);
        prey(CRAB,.70F,.40F);          prey(HERMIT_CRAB,.70F,.30F); prey(OCTOPUS,.80F,.40F);
        prey(DART_FROG,.20F,.0F);      prey(SEA_SLUG,.25F,.0F);     prey(COMB_JELLY,.35F,.0F);
        // Never hunted: a width and no worth, and no hunter lists them.
        prey(HUMMINGBIRD,.20F,0F);     prey(CANYON_WREN,.25F,0F);   prey(DIPPER,.25F,0F);   prey(SWIFTLET,.25F,0F);
        prey(PTARMIGAN,.45F,0F);       prey(SNOW_MONKEY,.60F,0F);   prey(CHAMELEON,.30F,0F);
        prey(PEBBLE_TOAD,.20F,0F);     prey(SEAHORSE,.25F,0F);      prey(YETI_CRAB,.40F,0F);
        prey(MOLE,.35F,0F);            prey(FLAMINGO,.60F,0F);      prey(SIDEWINDER,.40F,0F);
        prey(MOOSE,1.40F,0F);          // BF-B2
        prey(ROBIN,.35F,0F);           prey(KINGFISHER,.30F,0F);    prey(BURROWING_OWL,.35F,0F);
        prey(HEDGEHOG,.45F,0F);        prey(FENNEC,.45F,0F);        prey(SNOW_BUNTING,.20F,0F);
        prey(BISON,1.40F,0F);
        // BF-B3: the leopard's three (a gate width past the small mouths, a worth of a good meal), and the leopard itself, which nothing here takes.
        prey(IBEX,.62F,.60F);          prey(GOAT,.90F,.60F);        prey(RABBIT,.40F,.40F);
        prey(SNOW_LEOPARD,.60F,0F);
        prey(GREY_SEAL,.90F,.80F);     // BF-B4: a hitbox .9 wide, a big meal
        prey(SAIGA,.60F,0F);           // BF-B5
        prey(CROCODILE,1.45F,0F);      // BF-B8: a hitbox 1.45 wide, never a meal of this web
        prey(WHITE_RHINOCEROS,1.70F,0F); // LF2-B2: a hitbox 1.7 wide, never hunted (a calf, .68, fits the crocodile; no hunter lists it)
        prey(HIPPO,1.70F,0F);          // BF-B7
        prey(MARINE_IGUANA,.45F,0F);   // BF-B10: a hitbox .45 wide, never a meal of this web
        prey(ELEPHANT,1.90F,0F);       // BF-B6
        prey(ANDEAN_CONDOR,.80F,0F);   // BF-B9
        prey(WILDEBEEST,1.00F,.90F);   // LF2-B3: a hitbox 1.0 wide; the lion's mouth 1.2 takes it, the crocodile's width-1.1 rule takes it at the water
        prey(OSTRICH,.90F,.70F);       // LF2-B5: a hitbox .9 wide, a big meal; the lion (LF2-B4) hunts it
        BED_BOUND.addAll(Set.of(SCULPIN,CATFISH,EEL,SHRIMP));
        hunter(GREY_SEAL,.5F,HERRING);   // BF-B4: the vanilla cod and salmon come by SealFishGoal's legacy rule
        hunter(ORCA,2.0F,GREY_SEAL);     // BF-B4: the orca's seal chase (OrcaSealChaseGoal); herring stays on its line below

        hunter(OTTER,1.0F,MINNOW,BROOK_TROUT,PERCH,BLUEGILL,CATFISH,EEL,SCULPIN,CRAYFISH);
        hunter(HERON,.8F,MINNOW,BROOK_TROUT,PERCH,BLUEGILL,CATFISH,EEL,SCULPIN,FLOUNDER,ARCHERFISH,NEWT,MUDSKIPPER,CRAYFISH);
        hunter(DOLPHIN,.7F,HERRING);
        hunter(ADELIE,.5F,HERRING,KRILL);                            // SF2-40: + a krill swarm (4-8 krill a strike)
        hunter(EMPEROR,.5F,HERRING,KRILL);
        hunter(ORCA,2.0F,HERRING);
        hunter(DUCK,.3F,SHRIMP,EARTHWORM);
        hunter(SABLE,1.0F,SQUIRREL);
        hunter(SNOW_LEOPARD,1.0F,IBEX,GOAT,RABBIT);       // BF-B3
        // The new fish (SnapPreyGoal): as each animal's section says. Their mouths are generous; the lists are the limit.
        hunter(BROOK_TROUT,.5F,MINNOW,SCULPIN,SHRIMP);
        hunter(PERCH,.45F,MINNOW,SHRIMP);
        hunter(BLUEGILL,.35F,SHRIMP,MINNOW);
        hunter(CATFISH,.6F,MINNOW,SHRIMP,CRAYFISH,BLUEGILL,SCULPIN);
        hunter(EEL,.5F,CRAYFISH,SHRIMP,MINNOW,SCULPIN);
        hunter(SCULPIN,.2F,SHRIMP);
        hunter(FLOUNDER,.45F,HERRING,SHRIMP);
        hunter(ARCHERFISH,.2F,SHRIMP);
        hunter(NEWT,.2F,SHRIMP);
        hunter(TURTLE,.3F,SHRIMP);

        // SMALL FAUNA 2.0.3 (SF2-2). New mouths and their rows. The gannet, pelican, magpie and raven are gone (BN-3) and have none.
        hunter(ROBIN,.25F,EARTHWORM);
        hunter(HEDGEHOG,.3F,EARTHWORM,GARDEN_SNAIL);                 // refuses the pond snail (in water) and the dart frog
        hunter(GARTER_SNAKE,.3F,NEWT,EARTHWORM,MINNOW);              // the ONE hunter of newts and efts; refuses dart frog, pebble toad
        hunter(KINGFISHER,.3F,MINNOW,SCULPIN);                       // no pupfish: its thermal never meets an oasis
        hunter(BURROWING_OWL,.35F,LIZARD,LIZARD_TAIL,EARTHWORM);     // SF2-18: the tail it makes a lizard drop is the owl's too; refuses snakes
        hunter(SIDEWINDER,.35F,LIZARD);
        hunter(FENNEC,.5F,LIZARD);                                   // vanilla fox targets stay; this is the one line
        hunter(SNOW_BUNTING,.15F,ICE_WORM);
        hunter(FLAMINGO,.15F,BRINE_SHRIMP);                          // filter feed, swarms only
        hunter(SEA_OTTER,1.0F,STARFISH,OCTOPUS);                     // SF2-40: floor prey beside the urchin, clam and crab
        hunter(OCTOPUS,.8F,CRAB,HERMIT_CRAB);                        // refuses starfish and sea slug
        // P1 hunters, new prey. Heron: a garter snake in water, a desert pupfish, a mole crab on wet sand; never a dart frog.
        // Duck: the pond snail. Painted turtle, bluegill, catfish, adult newt (SnapPreyGoal): the pond snail.
        hunter(HERON,.8F,GARTER_SNAKE,PUPFISH,MOLE_CRAB);
        hunter(DUCK,.3F,POND_SNAIL,MOLE_CRAB,GARDEN_SNAIL);                        // SF2-25: a surfaced mole crab on the shore (A2: the duck and the heron, not the corvids)
        hunter(TURTLE,.3F,POND_SNAIL);
        hunter(BLUEGILL,.35F,POND_SNAIL);
        hunter(CATFISH,.6F,POND_SNAIL);
        hunter(NEWT,.2F,POND_SNAIL);

        // What a meal is worth to each new hunter (2.0.3's table), where it differs from the prey's own worth.
        pairWorth(ROBIN,EARTHWORM,.10F);
        pairWorth(HEDGEHOG,EARTHWORM,.10F);   pairWorth(HEDGEHOG,GARDEN_SNAIL,.15F);
        pairWorth(GARTER_SNAKE,NEWT,.30F);    pairWorth(GARTER_SNAKE,EARTHWORM,.10F);  pairWorth(GARTER_SNAKE,MINNOW,.15F);
        pairWorth(KINGFISHER,MINNOW,.20F);    pairWorth(KINGFISHER,SCULPIN,.10F);
        pairWorth(BURROWING_OWL,LIZARD,.30F); pairWorth(BURROWING_OWL,EARTHWORM,.10F);
        pairWorth(SIDEWINDER,LIZARD,.30F);    pairWorth(FENNEC,LIZARD,.25F);
        // The adult newt takes a pond snail rarely: one strike in three is refused. (The heron's newt quarter and the
        // bluegill's minnow third are in refusalChance.)
        REFUSALS.put(NEWT+">"+POND_SNAIL,1F/3F);

        // The hunters that discard what they take never touch a kept animal (2.0.3): the robin's, hedgehog's, owl's and
        // bunting's prey, the kingfisher's and snake's fish, the octopus's crabs, the sidewinder's and fennec's lizards, the
        // sea otter's starfish and octopus (SF2-40 lists them; the id is here so its card needs no change to this check).
        DISCARDERS.addAll(Set.of(ROBIN,HEDGEHOG,GARTER_SNAKE,KINGFISHER,BURROWING_OWL,SIDEWINDER,FENNEC,SNOW_BUNTING,OCTOPUS,
                SEA_OTTER));
        EFT_TAKERS.add(GARTER_SNAKE);
        DISCARDERS.add(GREY_SEAL);       // BF-B4: a seal never takes a kept (named) fish


        // MF-B3 badger (badger.md 6): eats earthworms and garden snails, never the hedgehog (no row lists it); never hunted itself.
        prey(BADGER,.40F,0F);
        hunter(BADGER,.45F,EARTHWORM,GARDEN_SNAIL);
        pairWorth(BADGER,EARTHWORM,.10F);
        DISCARDERS.add(BADGER);
        // PF-D2c: the pocket gopher (a head out of its plug) is prey for the badger and the burrowing owl
        prey(POCKET_GOPHER,.20F,.20F);
        hunter(BADGER,.45F,POCKET_GOPHER);
        hunter(BURROWING_OWL,.35F,POCKET_GOPHER);
    }
    // MF-B4 raccoon (design/more-fauna/raccoon.md 6): it eats a crayfish, an earthworm and a pond snail (a mouth of .45 refuses a
    // catfish); itself listed with a width and no worth (never hunted); it discards its take, so a kept crayfish is refused.
    static {
        prey(RACCOON,.30F,0F);
        hunter(RACCOON,.45F,CRAYFISH,EARTHWORM,POND_SNAIL);
        DISCARDERS.add(RACCOON);
    }
    static {
        // MORE FAUNA MF-B8 (meerkat). It eats a lizard (only a tailless one: Lizard.takeableBy), a lizard's dropped tail and a surfaced
        // earthworm; a lizard or a tail is worth .6 of a meal to it, a worm .25 (MeerkatForageGoal). It DISCARDS what it takes, so it never
        // touches a kept animal. A prey row lets a later hunter list it: nothing on main hunts a meerkat.
        prey(MEERKAT,.20F,.20F);
        hunter(MEERKAT,.35F,LIZARD,LIZARD_TAIL,EARTHWORM);
        pairWorth(MEERKAT,LIZARD,.60F);       pairWorth(MEERKAT,LIZARD_TAIL,.60F);   pairWorth(MEERKAT,EARTHWORM,.25F);
        DISCARDERS.add(MEERKAT);
    }
    static {
        // SLOT rock_hyrax (MF-B9). NEVER HUNTED: a width and no worth, and no hunter lists it, so the legacy "unknown prey: yes" never
        // lets a fennec or an owl take a hyrax pup. The wolves meet it through Herd (PackHuntGoal), not through this table.
        prey(ROCK_HYRAX,.28F,0F);
        // MORE FAUNA MF-B14 (hagfish): never hunted (the slime is why): a width and no worth, and no hunter lists it.
        prey(HAGFISH,.20F,0F);
        // MORE FAUNA MF-B11 (beluga). It eats herring and a krill swarm; its mouth is the whale's (.45). Nothing hunts it through the
        // table: the orca's harry is its own goal, and a never-hunted row (a width, no worth) keeps every older hunter off it.
        hunter(BELUGA,.45F,HERRING,KRILL);
        prey(BELUGA,1.10F,0F);
        DISCARDERS.add(BELUGA);
        // MORE FAUNA run 3 (MF-B12).
        // SLOT manta_ray (MF-B12): a filter feeder that takes krill swarms (1 to 3 a pass), never fish; and a width nothing on main can swallow
        // (a 1.4 adult, a .63 pup): the orca's mouth is 2.0 but the orca lists herring only. It discards what it takes, so it refuses a kept swarm.
        hunter(MANTA_RAY,1.0F,KRILL);
        prey(MANTA_RAY,1.4F,0F);
        DISCARDERS.add(MANTA_RAY);
        // MORE FAUNA MF-B15 (anglerfish.md 6): a small fish of the dark water. It takes krill (1 to 3 a take) and herring, wild only
        // (a discarder, so SnapPreyGoal refuses a kept or bucket fish); a later deep hunter may take it (width .40, worth .25).
        prey(ANGLERFISH,.40F,.25F);
        hunter(ANGLERFISH,.45F,HERRING,KRILL);
        DISCARDERS.add(ANGLERFISH);
    }
    static {
        // MORE FAUNA reef shark (MF-B13). A hunter with no mod prey (it takes wild vanilla tropical fish and cod through its two vanilla
        // rows, read only by it); a width and no worth as PREY, so every older hunter's legacy rule ("unknown prey: yes", FoodWeb.allows)
        // is shut on it; and a discarder, so it never takes a kept animal.
        hunter(REEF_SHARK,.6F);
        prey(REEF_SHARK,.60F,0F);
        DISCARDERS.add(REEF_SHARK);
        vanillaPrey(REEF_SHARK,"minecraft:tropical_fish",.5F,.25F);
        vanillaPrey(REEF_SHARK,"minecraft:cod",.5F,.30F);
        // MF-B16 (cuttlefish, design/more-fauna/cuttlefish.md 6). It eats wild herring (the cool half where both live) and, through the
        // vanilla rows, a wild cod and a tropical fish; only a hunter that lists it may take it (none on main: the grey seal and the reef
        // shark are other cards' calls). It discards its take, so it never touches a kept animal.
        prey(CUTTLEFISH,.45F,.30F);
        hunter(CUTTLEFISH,.45F,HERRING);
        vanillaPrey(CUTTLEFISH,"minecraft:cod",.45F,.25F);
        vanillaPrey(CUTTLEFISH,"minecraft:tropical_fish",.45F,.20F);
        DISCARDERS.add(CUTTLEFISH);
        // MORE FAUNA MF-B19 (freshwater mussel): a bed-bound filter feeder, .30 wide, worth .15 (a pond snail .10, a crayfish .20).
        // Its hunters list it in their own blocks (the sturgeon, MF-B17, merges after this); no hunter on main does.
        prey(MUSSEL,.30F,.15F);
        BED_BOUND.add(MUSSEL);
    }

    // MORE FAUNA MF-I16 (cuttlefish install; user decision 2026-11-03: "Reef sharks hunting cuttlefish is a good idea"). The reef shark lists the
    // cuttlefish: ADDITIVE (`hunter` merges the lists, the mouth passed unchanged), so no shark file, goal or look is edited. The shark's mouth is
    // .6 and the cuttlefish's gate width .45, so every adult fits; ReefStrikeGoal keeps its own gates (wild, not kept, not a player, a pup never
    // strikes) and its satiety after every take, which is how this predator stops.
    static {
        // Measured across the shoulder. The stock hitbox includes the long axis.
        prey(MIDNIGHT_PARROTFISH,.35F,.30F);
        hunter(REEF_SHARK,.6F,CUTTLEFISH,MIDNIGHT_PARROTFISH);
    }

    // MORE FAUNA MF-B18 (design/more-fauna/pike.md 6): the northern pike. Its own block; the otter and heron lines are ADDITIVE
    // (`hunter` merges the lists, the mouths passed unchanged), so no otter or heron file, goal or look is edited (D-R4-1).
    static {
        prey(PIKE,.75F,.40F);                                    // width = the hitbox (.75), worth as an eel or a catfish
        hunter(PIKE,.5F,MINNOW,PERCH,BLUEGILL);                  // mouth .5 takes all three (.30, .45, .40); not a cod, a crayfish, a trout
        hunter(OTTER,1.0F,PIKE);                                 // the otter takes every pike (up to SCALE 1.33)
        hunter(HERON,.8F,PIKE);                                  // the heron the smaller ones (up to SCALE 1.07)
        DISCARDERS.add(PIKE);                                    // a kept fish (named, bucketed back) is never taken
        // MF-B17 (sturgeon): it sucks small bed animals off the bed at night (SnapPreyGoal, bottom only; the freshwater mussel's own
        // prey row and BED_BOUND are MF-B19's). Nothing eats it: a prey row makes it KNOWN and no hunter lists it, so the river
        // otter (mouth 1.0), the heron (.8) and the pike all refuse an adult (the lists are the limit).
        prey(STURGEON,.60F,.50F);
        hunter(STURGEON,.35F,CRAYFISH,SHRIMP,POND_SNAIL,MUSSEL);
        DISCARDERS.add(STURGEON);
        // MF-B6 snowshoe hare: fox prey (the vanilla fox, through HareHuntGoal) and, in MF-B5, the lynx's. Nothing else lists it, so a
        // fennec, a wolf or a cat is never given a hare. The fox's mouth is .4 (a hare's gate width is .25).
        prey(SNOWSHOE_HARE,.25F,.6F);
        hunter("minecraft:fox",.4F,SNOWSHOE_HARE);
    }
    private static void pairWorth(String hunter,String prey,float worth) {PAIR_WORTH.put(hunter+">"+prey,worth);}

    // ---------------------------------------------------------------- MF-B5 lynx (lynx.md 6)
    static {
        // A squirrel, and a snowshoe hare (its id has no prey row until MF-B6: an unknown prey is allowed). The vanilla rabbit has its
        // own row (width and worth as prey() takes them). A lynx discards what it takes, so it never touches a kept animal.
        hunter(LYNX,.6F,SQUIRREL,SNOWSHOE_HARE);
        vanillaPrey(LYNX,"minecraft:rabbit",.40F,.50F);
        DISCARDERS.add(LYNX);
    }

    // ---------------------------------------------------------------- pure rules

    /** Whether the table has a row for this prey (a new small animal or the crayfish). */
    public static boolean known(String preyId) {return WIDTH.containsKey(preyId);}
    /** MORE FAUNA: whether this hunter has a vanilla prey row for the vanilla id. False for every other hunter. */
    public static boolean takesVanilla(String hunterId,String preyId) {return VANILLA.containsKey(hunterId+">"+preyId);}
    /** MORE FAUNA: what a meal of that vanilla prey is worth to this hunter; 0 when it has no row. */
    public static float vanillaWorth(String hunterId,String preyId) {
        var row=VANILLA.get(hunterId+">"+preyId);
        return row==null?0F:row[1];
    }
    /** MORE FAUNA: the gate width of that vanilla prey for this hunter; 0 when it has no row. */
    public static float vanillaWidth(String hunterId,String preyId) {
        var row=VANILLA.get(hunterId+">"+preyId);
        return row==null?0F:row[0];
    }
    /** Whether this hunter has a row. */
    public static boolean hasHunter(String hunterId) {return EATS.containsKey(hunterId);}

    /** The 2.0.3 table: whether {@code hunter} lists {@code prey}. False for any prey it does not list, including the
     *  earthworm for every hunter in water and the turtle and the giant for everyone. A pair the table has no row for
     *  is false. */
    public static boolean eats(String hunterId,String preyId) {
        var row=EATS.get(hunterId);
        return row!=null&&row.contains(preyId);
    }
    /** What a meal of the prey feeds this hunter; 0 when it does not eat it, {@link #DEFAULT_WORTH} for an unknown prey. */
    /** What this prey is worth to whoever eats it, whoever that is (a lizard has no hunter listed from BN-3). */
    public static float preyWorth(String preyId) {return WORTH.getOrDefault(preyId,DEFAULT_WORTH);}
    public static float worth(String hunterId,String preyId) {
        if(!known(preyId)) return DEFAULT_WORTH;
        if(!eats(hunterId,preyId)) return 0F;
        return PAIR_WORTH.getOrDefault(hunterId+">"+preyId,WORTH.get(preyId));
    }
    /** The widest prey this hunter takes. Unknown hunters get 0 (a known prey is then refused). */
    public static float mouth(String hunterId) {return MOUTH.getOrDefault(hunterId,0F);}
    /** SIZE GATE, pure: the prey's gate width times its scale at most the hunter's mouth. An unknown prey fits (the old
     *  rule stands for it). */
    public static boolean fits(String hunterId,String preyId,double scale) {
        var width=WIDTH.get(preyId);
        if(width==null) return true;
        return width*scale<=mouth(hunterId)+1e-6;
    }
    /** WHETHER THIS HUNTER MAY TAKE THIS PREY AT ALL, pure: an unknown prey is allowed (legacy), a known one must be
     *  listed for the hunter and fit its mouth. */
    public static boolean allows(String hunterId,String preyId,double scale) {
        if(!known(preyId)) return true;
        return eats(hunterId,preyId)&&fits(hunterId,preyId,scale);
    }
    /** Prey that sit on the bed all the time (sculpin, catfish, eel, shrimp). A settled flounder is bed-bound through
     *  {@link BottomBound}. */
    public static boolean bottomBoundType(String preyId) {return BED_BOUND.contains(preyId);}
    /** Pure bottomBound: a bed-bound type, or a flounder that has settled. */
    public static boolean bottomBound(String preyId,boolean settled) {
        return bottomBoundType(preyId)||settled&&FLOUNDER.equals(preyId);
    }
    /** Hunters that dive or scoop and so can only take what is not on the bed. */
    public static boolean divesOrScoops(String hunterId) {
        return ADELIE.equals(hunterId)||EMPEROR.equals(hunterId);
    }
    /** How often a hunter refuses a strike on this prey: the heron and an adult newt 1 in 4; a bluegill and a minnow 1 in 3
     *  (2.5: only the smallest minnows, the mouth gate does the rest). */
    public static float refusalChance(String hunterId,String preyId) {
        if(HERON.equals(hunterId)&&NEWT.equals(preyId)) return .25F;
        if(BLUEGILL.equals(hunterId)&&MINNOW.equals(preyId)) return 1F/3F;
        return REFUSALS.getOrDefault(hunterId+">"+preyId,0F);
    }
    /** Pure form of the refusal: {@code roll} is a uniform draw in [0,1). */
    public static boolean refuses(String hunterId,String preyId,float roll) {
        return roll<refusalChance(hunterId,preyId);
    }
    /** HERON REACH, pure (2.0.3): everything is taken in water at most 1.5 deep; a mudskipper is also taken on mud within
     *  one block of water. */
    public static boolean heronReaches(String preyId,boolean inWater,double depth,boolean waterWithinOne,boolean onMud) {
        if(MUDSKIPPER.equals(preyId)&&!inWater) return onMud&&waterWithinOne;
        return depth<=1.5;
    }
    /** SF2-2: HERON REACH with the mole crab. A mole crab out of the water is taken only on wet sand within one block of water. */
    public static boolean heronReaches(String preyId,boolean inWater,double depth,boolean waterWithinOne,boolean onMud,boolean onWetSand) {
        if(MOLE_CRAB.equals(preyId)&&!inWater) return onWetSand&&waterWithinOne;
        return heronReaches(preyId,inWater,depth,waterWithinOne,onMud);
    }
    /** Prey that may be seen and taken out of the water by a wader. */
    public static boolean landPrey(String preyId) {return MUDSKIPPER.equals(preyId)||MOLE_CRAB.equals(preyId);}

    // ---------------------------------------------------------------- kept animals and efts (SF2-2)

    /** Whether this hunter's take discards the prey, so that it must refuse a kept animal (2.0.3). */
    public static boolean discards(String hunterId) {return DISCARDERS.contains(hunterId);}
    /** Pure: a kept animal is one with a custom name, or whose persistence is required (name-tagged, bucketed back). */
    public static boolean kept(boolean hasCustomName,boolean persistenceRequired) {return hasCustomName||persistenceRequired;}
    /** The only hunter ids that take an eft. */
    public static Set<String> eftTakers() {return java.util.Collections.unmodifiableSet(EFT_TAKERS);}
    /** Whether this prey is edible for THIS hunter: an eft is not, except for the garter snake, which resists the toxin. */
    public static boolean edibleFor(String hunterId,String preyId,boolean edible) {
        return edible||NEWT.equals(preyId)&&EFT_TAKERS.contains(hunterId);
    }

    /** How many shrimp a take removes from a swarm of {@code count}: a duck 1 to 2, anything else 1 to 3, never more than
     *  there are. {@code roll} is a uniform draw in [0,1). The caller discards the swarm only when this leaves 0. */
    public static int swarmLoss(String hunterId,int count,float roll) {
        int most=DUCK.equals(hunterId)?2:3;
        int loss=1+(int)(roll*most);
        if(loss>most) loss=most;
        return Math.max(0,Math.min(loss,count));
    }

    // ---------------------------------------------------------------- the eaten-meal counter (the proof counts these)

    private static final int MAX_PAIRS=1024;
    private static final Map<String,LongAdder> ATE=new ConcurrentHashMap<>();
    /** Reports a meal. Bounded: a pair outside the table is counted under one shared key once the map is full. */
    public static void ate(String hunterId,String preyId) {
        String key=hunterId+">"+preyId;
        if(ATE.size()>=MAX_PAIRS&&!ATE.containsKey(key)) key="other";
        ATE.computeIfAbsent(key,k->new LongAdder()).increment();
    }
    public static long meals(String hunterId,String preyId) {
        var adder=ATE.get(hunterId+">"+preyId);
        return adder==null?0:adder.sum();
    }
    public static long mealsTotal() {long total=0;for(var a:ATE.values()) total+=a.sum();return total;}
    public static void resetMeals() {ATE.clear();}
    /** Distinct pairs counted (bounded by {@link #MAX_PAIRS} plus the shared "other" key). */
    public static int pairCount() {return ATE.size();}
    public static final int PAIR_CAP=MAX_PAIRS;
    /** Every prey id the table knows (read only; the tests look for forbidden kinds in it). */
    public static Set<String> preyIds() {return java.util.Collections.unmodifiableSet(WIDTH.keySet());}
    /** Every hunter id the table has a row for. */
    public static Set<String> hunterIds() {return java.util.Collections.unmodifiableSet(EATS.keySet());}

    // ---------------------------------------------------------------- entity layer

    /** An animal that can be bed-bound right now (a flounder that has settled). */
    public interface BottomBound {boolean bottomBound();}
    /** An animal that is not always edible (an eft is toxic, so nothing takes it): the newt answers {@code false} then. */
    public interface Edibility {boolean edible();}

    /** The registry id of an entity's type, "" for none. */
    public static String id(Entity entity) {
        if(entity==null||entity.getType()==null) return "";
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }
    private static double scale(Entity entity) {return entity instanceof LivingEntity living?living.getScale():1D;}

    /** Whether the table lists this prey for this hunter, ignoring size. */
    public static boolean eats(Entity hunter,Entity prey) {return eats(id(hunter),id(prey));}
    public static float worth(Entity hunter,Entity prey) {return worth(id(hunter),id(prey));}
    public static boolean fits(Entity hunter,Entity prey) {return fits(id(hunter),id(prey),scale(prey));}
    public static boolean bottomBound(Entity prey) {
        boolean settled=prey instanceof BottomBound bound&&bound.bottomBound();
        return settled||bottomBound(id(prey),false);
    }
    /** Whether this prey is food right now at all (an eft is not). */
    public static boolean edible(Entity prey) {return !(prey instanceof Edibility e)||e.edible();}
    /** Whether the prey is a kept animal (a custom name, or persistence required, or a fish let go from a bucket: MORE FAUNA
     *  D-G0-1, so a discarding hunter takes wild fish only), read from the entity. */
    public static boolean kept(Entity prey) {
        return prey!=null&&(kept(prey.hasCustomName(),prey instanceof Mob mob&&mob.isPersistenceRequired())
                ||prey instanceof Bucketable bucketed&&bucketed.fromBucket());
    }
    /** THE ONE QUESTION A HUNTER ASKS: may it take this prey? Unknown prey: yes (legacy). Known prey: listed for the hunter,
     *  fits its mouth, edible, and a diving or scooping bird never takes a bed-bound one. */
    public static boolean allows(Entity hunter,Entity prey) {return allowsFor(id(hunter),prey);}
    /** The same for a hunter known only by its type id (a static prey test such as a penguin's). */
    public static boolean allowsFor(String hunterId,Entity prey) {
        if(discards(hunterId)&&kept(prey)) return false;
        return allows(hunterId,id(prey),scale(prey),edible(prey),bottomBound(prey));
    }
    /** THE WHOLE RULE, pure. Not edible right now (an eft): no. An unknown prey: yes, as always. A known one must be listed
     *  for the hunter, fit its mouth, and a diving or scooping bird never takes one that is bed-bound. An eft is food only
     *  for the garter snake ({@link #edibleFor}). */
    public static boolean allows(String hunterId,String preyId,double scale,boolean edible,boolean bedBound) {
        if(!edibleFor(hunterId,preyId,edible)) return false;
        if(!known(preyId)) return true;
        if(!allows(hunterId,preyId,scale)) return false;
        return !(divesOrScoops(hunterId)&&bedBound);
    }
    /** Convenience for a hunter that is itself the subject. */
    public static void ate(Entity hunter,Entity prey) {ate(id(hunter),id(prey));}
    public static boolean refuses(Entity hunter,Entity prey,RandomSource random) {
        float chance=refusalChance(id(hunter),id(prey));
        return chance>0F&&random.nextFloat()<chance;
    }
}
