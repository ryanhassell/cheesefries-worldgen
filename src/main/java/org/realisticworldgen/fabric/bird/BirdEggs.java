package org.realisticworldgen.fabric.bird;

import com.mojang.serialization.Codec;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** R336, R337. WHOSE EGG IT IS.
 *
 *  The framework shipped with one egg and said so in as many words: "eggs do not yet carry a species, which R337's
 *  cuckoo will need". This is that gap closed, and closing it is worth more than the cuckoo, because an egg without a
 *  species is the same anonymous object wherever a player finds it -- a clutch on a gannet's ledge and a clutch in a
 *  heron's treetop were, until now, literally the same four green eggs.
 *
 *  THE SHAPE IS AUTHORED AND THE COLOUR IS DATA, which is the one decision here worth defending. The obvious way to
 *  give five birds five eggs is five textures and five model files a clutch size -- forty files, and forty more when
 *  the weaver and the tailorbird arrive. The eggs in a nest are six texels across; what tells a player whose they are
 *  at that size is COLOUR and nothing else, so the texture is authored once, in a neutral grey ramp that carries only
 *  the round of an egg and its speckling, and the species supplies the colour through a tint. One texture, one model
 *  per clutch size, and a new bird is a line of this enum.
 *
 *  BN-5. THIRTEEN BIRDS, ONE EGG SYSTEM. Every species names where it lays ({@link Species#site}), how its young come
 *  ({@link Species#young}), how many of its kind one hatch may leave within 48 blocks ({@link Species#localCap}), the
 *  pitch of the crack sound ({@link Species#pitch}) and the registered entity its chicks are ({@link Species#entity}).
 *  The cuckoo and its odd egg are gone (no cuckoo entity exists; the nest block has no ODD property any more). */
public final class BirdEggs {
    private BirdEggs() {}

    /** HOW AN EGG IS MARKED, which is the half of "whose egg is this?" that a colour cannot carry.
     *
     *  Asked for from play: "make sure the eggs in a nest reflect the egg of the bird that laid them", and an egg has to
     *  read as its own bird's at the six texels a clutch is drawn at. A tint alone could not do it: a heron's blotched
     *  green egg and a mallard's plain one came out as two shades of one object, and two shades at six texels is
     *  nothing. So the SHAPE of the marking is authored -- three sheets, not nine -- and the colour is still the
     *  species'. Three is the number that earns its place: a shell with nothing on it, one freckled all over, and one
     *  with bold blotches gathered at the blunt end. The marks are drawn as DARKER GREY on the same sheet, so one tint
     *  still colours the whole egg and a dark-shelled bird's marks stay darker than its shell. */
    public enum Marking implements StringRepresentable {
        /** Glossy and unmarked: every hole-nester's, and the chalky seabirds'. */
        PLAIN("plain"),
        /** Freckled evenly all over with fine specks: the small birds. */
        FRECKLED("freckled"),
        /** Bold blotches gathered at the blunt end: a heron's. */
        BLOTCHED("blotched");
        private final String name;
        Marking(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
        /** The texture this marking's eggs are drawn from. */
        public String texture() {return this==PLAIN?"nest_eggs":"nest_eggs_"+name;}
        /** The suffix the clutch models of this marking carry. */
        public String suffix() {return this==PLAIN?"":"_"+name;}
        /** Every bird that lays a shell marked this way. */
        public java.util.List<Species> species() {
            var out=new java.util.ArrayList<Species>();
            for(var species:Species.values()) if(species.marking()==this) out.add(species);
            return out;
        }
        /** The same, of the birds that lay in a CAVITY alone: what a tree hollow's own property carries (R303).
         *
         *  It lives on the enum and not on {@link BirdEggs} so that the asset generators can ask it without waking the
         *  outer class, whose data component needs a bootstrapped game to register; a nested enum initialises on its
         *  own, and the generators run outside a game. */
        public java.util.List<Species> holeNesters() {
            var out=new java.util.ArrayList<Species>();
            for(var species:Species.values()) if(species.inHollow()&&species.marking()==this) out.add(species);
            return out;
        }
    }

    /** How a species' young come out of the egg (BN-5). */
    public enum Young {
        /** Helpless chicks that stay pinned at the nest and are fed there (heron, woodpecker, robin, kingfisher...). */
        ALTRICIAL,
        /** Chicks that leave the nest at once and follow a parent (ducklings, ptarmigan, flamingo). */
        PRECOCIAL,
        /** A flock species: nestlings drawn IN the nest block that fledge into the flock (swiftlet, snow bunting). */
        NESTLINGS
    }

    /** Whose egg it is. The colour is the egg's SHELL: the tint the authored grey egg is multiplied by, so it is a
     *  light colour by nature -- a shell is a pale object and a dark tint makes a stone. The MARKING is the other half,
     *  and the two together are what tells one bird's clutch from another's.
     *
     *  The thirteen rows are the site table of BIRDS-NESTS 2.2. {@link #onNestBlock}, {@link #inHollow} and
     *  {@link #inBurrow} say which block carries the species as a property value, so each block's state count is a
     *  test and not a hope. The tree hollow's own property carries exactly {@link #inHollow} (BN-7: woodpecker, duck, robin
     *  and hummingbird). */
    public enum Species implements StringRepresentable {
        /** R307's woodpecker: pure glossy white, as every hole-nester's is. It lies on a bed of chips in a tree hollow. */
        WOODPECKER("woodpecker",0xF6F4EE,Marking.PLAIN,BirdNestBlock.Kind.HOLLOW,Young.ALTRICIAL,6,1.2F,null),
        /** R391. Mallard: a greenish buff and unmarked, in a down-lined scrape at a pothole's edge, or a tree cavity. */
        DUCK("duck",0xD6D8B8,Marking.PLAIN,BirdNestBlock.Kind.SCRAPE,Young.PRECOCIAL,10,1.0F,null),
        /** Grey heron: pale blue-green, a few smudges at the blunt end, on a stick platform in a treetop. */
        HERON("heron",0xA8C6B4,Marking.BLOTCHED,BirdNestBlock.Kind.PLATFORM,Young.ALTRICIAL,6,1.0F,null),
        /** Robin: the pale blue that is named for it, in a woven cup or a vacant tree hollow. */
        ROBIN("robin",0x9ED6DC,Marking.PLAIN,BirdNestBlock.Kind.HOLLOW,Young.ALTRICIAL,12,1.4F,null),

        HUMMINGBIRD("hummingbird",0xFAFAF6,Marking.PLAIN,BirdNestBlock.Kind.HOLLOW,Young.ALTRICIAL,8,1.4F,null),
        /** Kingfisher: glossy white, at the end of a tunnel dug into a bank. */
        KINGFISHER("kingfisher",0xF8F8F4,Marking.PLAIN,BirdNestBlock.Kind.BURROW,Young.ALTRICIAL,4,1.3F,null),
        /** Burrowing owl: white, in a ground burrow with a spoil mound. */
        BURROWING_OWL("burrowing_owl",0xF4F2EA,Marking.PLAIN,BirdNestBlock.Kind.BURROW,Young.ALTRICIAL,8,1.2F,null),
        /** Canyon wren: white, freckled red-brown, in a cup on a canyon ledge. */
        CANYON_WREN("canyon_wren",0xF2EEE6,Marking.FRECKLED,BirdNestBlock.Kind.LEDGE,Young.ALTRICIAL,6,1.4F,null),
        /** Dipper: white and plain, in a domed nest on a ledge or in a crevice, at a stream. */
        DIPPER("dipper",0xF4F2EC,Marking.PLAIN,BirdNestBlock.Kind.LEDGE,Young.ALTRICIAL,6,1.4F,null),
        /** Ptarmigan: buff blotched with brown, in a feather-lined scrape on tundra. */
        PTARMIGAN("ptarmigan",0xD9C79A,Marking.BLOTCHED,BirdNestBlock.Kind.SCRAPE,Young.PRECOCIAL,10,1.1F,null),
        /** Cave swiftlet: two white eggs in a saliva cup glued to a cave wall; nestlings, then the flock. */
        CAVE_SWIFTLET("cave_swiftlet",0xF0EFEA,Marking.PLAIN,BirdNestBlock.Kind.WALL,Young.NESTLINGS,40,1.4F,null),
        /** Snow bunting: pale and freckled, in a rock crevice; nestlings, then the flock. */
        SNOW_BUNTING("snow_bunting",0xE8E6D8,Marking.FRECKLED,BirdNestBlock.Kind.CREVICE,Young.NESTLINGS,40,1.4F,null),
        /** Flamingo: one chalky white egg on a truncated mud cone at the water's edge. */
        FLAMINGO("flamingo",0xFAF8F2,Marking.PLAIN,BirdNestBlock.Kind.MOUND,Young.PRECOCIAL,24,1.0F,null),
        /** The Adelie penguin: white going to cream, on a scrape of stolen pebbles. The entity is the Adelie's id
         *  ({@code PenguinContent.ADELIE_PENGUIN}: "adelie_penguin"); the emperor's carried egg is on no block. */
        PENGUIN("penguin",0xE9E4D2,Marking.PLAIN,BirdNestBlock.Kind.SCRAPE,Young.ALTRICIAL,24,1.0F,"adelie_penguin"),
        ROCK_DOVE("rock_dove",0xF4F2EC,Marking.PLAIN,BirdNestBlock.Kind.LEDGE,Young.NESTLINGS,40,1.0F,null),
        MALEO("maleo",0xE3A879,Marking.PLAIN,BirdNestBlock.Kind.SCRAPE,Young.PRECOCIAL,8,1.05F,null),
        MACAW("macaw",0xF2EEDD,Marking.PLAIN,BirdNestBlock.Kind.HOLLOW,Young.NESTLINGS,40,.94F,null),
        /** Canary: pale green, freckled, in a shrub scrape or a leafy cup. Never a tree hollow. */
        CANARY("canary",0xC7DFD5,Marking.FRECKLED,BirdNestBlock.Kind.SCRAPE,Young.ALTRICIAL,6,1.4F,null),
        OSTRICH("ostrich",0xF2E6C9,Marking.PLAIN,BirdNestBlock.Kind.SCRAPE,Young.PRECOCIAL,6,.85F,null);

        private final String name,entity;
        private final int shell,localCap;
        private final float pitch;
        private final Marking marking;
        private final BirdNestBlock.Kind site;
        private final Young young;
        Species(String name,int shell,Marking marking,BirdNestBlock.Kind site,Young young,int localCap,float pitch,String entity) {
            this.name=name;this.shell=shell;this.marking=marking;this.site=site;this.young=young;
            this.localCap=localCap;this.pitch=pitch;this.entity=entity==null?name:entity;
        }
        @Override public String getSerializedName() {return name;}
        /** The colour the authored grey egg is tinted by. */
        public int shell() {return shell;}
        /** How the shell is marked, which is what tells two birds' clutches apart at six texels. */
        public Marking marking() {return marking;}
        /** Where this bird nests by default (the kind of nest, not necessarily a value of the nest block's property). */
        public BirdNestBlock.Kind site() {return site;}
        /** How its young come. */
        public Young young() {return young;}
        /** The most of this type (adults and chicks) a hatch may leave within 48 blocks. */
        public int localCap() {return localCap;}
        /** The base pitch of its crack sound: 1.0 large birds, up to 1.4 small ones. */
        public float pitch() {return pitch;}
        /** The registered entity id (path in this mod's namespace) its chicks are. Defaults to the species name. */
        public String entity() {return entity;}
        /** A leafy fork or a ready-made cup is an alternative to the species' usual site. */
        public boolean cupNester() {
            return this==ROBIN||this==HUMMINGBIRD||this==CANARY||this==CANYON_WREN;
        }
        /** Whether the species is a value of {@code bird_nest}'s SPECIES property. */
        public boolean onNestBlock() {
            return switch(this) {case HERON,PENGUIN,DUCK,DIPPER,PTARMIGAN,SNOW_BUNTING,FLAMINGO,ROCK_DOVE,OSTRICH->true;default->cupNester();};
        }
        /** Whether the species may hold a clutch in a tree hollow (BN-7 puts exactly these on the hollow). */
        public boolean inHollow() {
            return switch(this) {case WOODPECKER,DUCK,ROBIN,HUMMINGBIRD->true;default->false;};
        }
        /** Whether the species is a value of {@code bird_burrow}'s SPECIES property (BN-8). */
        public boolean inBurrow() {return this==KINGFISHER||this==BURROWING_OWL;}
        /** The key the lang file names it under. */
        public String translationKey() {return "item."+RealisticWorldgen.ID+".bird_egg."+name;}
    }

    /** Every species by its serialized name, and the codec both the blockstate property and the component read. */
    public static final Codec<Species> CODEC=StringRepresentable.fromEnum(Species::values);
    /** The default: what an egg with nothing said about it is. */
    public static final Species DEFAULT=Species.HERON;
    /** The default a hollow's clutch belongs to: the one bird that CUTS the hole it lies in. */
    public static final Species HOLE_DEFAULT=Species.WOODPECKER;

    /** WHOSE EGG AN ITEM IS. A component and not five items, for the same reason the colour is a tint and not five
     *  textures: a gannet's egg and a heron's egg are one object with one difference, and five registrations would be
     *  five loot tables, five creative entries and five things to forget. */
    public static final DataComponentType<Species> SPECIES=DataComponentType.<Species>builder()
            .persistent(CODEC).cacheEncoding().build();

    /** One egg of a species, named for the bird that laid it. The name is a component on the stack rather than five
     *  registered items, so a player who picks up a gannet's egg is told it is a gannet's egg. */
    public static ItemStack egg(Species species) {
        var stack=new ItemStack(BirdContent.BIRD_EGG);
        stack.set(SPECIES,species);
        if(species==Species.MALEO) {
            stack.set(DataComponents.FOOD,new net.minecraft.world.food.FoodProperties.Builder().nutrition(6).saturationModifier(.5F).build());
            stack.set(DataComponents.CONSUMABLE,net.minecraft.world.item.component.Consumables.DEFAULT_FOOD);
        }
        stack.set(DataComponents.ITEM_NAME,Component.translatable(species.translationKey()));
        return stack;
    }
    /** Whose egg a stack is. An egg with nothing said about it is the framework's own. */
    public static Species speciesOf(ItemStack stack) {
        var species=stack.get(SPECIES);
        return species==null?DEFAULT:species;
    }

    static void register() {
        Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"bird_species"),SPECIES);
    }
}
