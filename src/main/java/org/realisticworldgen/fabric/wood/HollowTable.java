package org.realisticworldgen.fabric.wood;

import net.minecraft.util.RandomSource;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** R303. WHAT A HOLLOW HOLDS WHEN THE WORLD IS MADE: one weighted table, every content in it, each row a weight that
 *  reads the hole it would be in.
 *
 *  A hollow is one of two holes, and they fill differently. A ROT HOLE low on a living trunk is where a squirrel keeps
 *  its larder, the tree sheds its litter, an owl roosts, a mouse stores its seed, and where, once in a long while,
 *  somebody lost a tool or hid something they meant to come back for. A WOODPECKER'S HOLE high on a dead snag is that
 *  bird's work: a bed of chips, a start it gave up, an empty cavity -- and now and then a feather, because an owl will
 *  take over a woodpecker's old hole.
 *
 *  <h2>Weighted by rarity, and by the wood</h2>
 *  A row that does not fit the hole weighs nothing there -- a squirrel's acorns in a wood with no nut trees, a birch's
 *  catkins in an oak -- and the rest share its place, so a wood's own contents always come first. In a birch in a nut
 *  wood, where every row of a rot hole is live, the weights are parts in a thousand: 330 a squirrel's store, 350 the
 *  tree's catkins, 130 an old bed of chips, 110 empty, 30 a mouse's seed, 25 an owl's feathers, 18 its bones, 6 a lost
 *  tool and 3 a cache. An oak sheds no litter of its own, so in an oak the same rows come to 510 acorns, 200 chips, 170
 *  empty, 46 seed, 38 feathers, 28 bones, 9 a tool and 5 a cache: a cache is one rot hole in two or three hundred,
 *  which in an old wood is a find a player makes in an afternoon's looking and not twice in the same stand.
 *
 *  <h2>One line a content</h2>
 *  A new content is a row here and nothing else in this class: a weight, and the holes it can be in. The rows are
 *  read in order and none depends on another, so adding one only thins the rest in proportion. (Foxfire, a fungus that
 *  glows on wet rotting wood, goes in as one row: {@code row(Held.FOXFIRE,w->w.low()&&w.wet()>.6?20:0)}.)
 *
 *  Pure: it reads nothing but what it is given, draws exactly one number, and so a chunk's sequence of draws is the
 *  same whatever the table holds. */
public final class HollowTable {
    private HollowTable() {}

    /** The hole a content would be in: its wood, whether the wood feeds a squirrel, whether it is a woodpecker's hole
     *  high on a snag rather than a rot hole low on a living trunk, and how wet the wood is (the column's moisture). */
    public record Where(Wood wood,boolean nutWood,boolean high,double wet) {
        public boolean low() {return !high;}
        /** Whether this tree sheds this litter. */
        public boolean sheds(Held litter) {return wood.litter().contains(litter);}
        /** Whether this tree's squirrel store is this. */
        public boolean stores(Held store) {return nutWood&&wood.stores().contains(store);}
        /** A share of a weight split between the tree's litters or stores, so a tree with two litters has half of each. */
        double split(List<Held> of) {return of.isEmpty()?0:1.0/of.size();}
    }
    /** One content and its weight in a hole. */
    public record Row(Held held,ToDoubleFunction<Where> weight) {}
    static Row row(Held held,ToDoubleFunction<Where> weight) {return new Row(held,weight);}

    /** THE TABLE. */
    public static final List<Row> ROWS=List.of(
            // A woodpecker's hole on a snag: its bed of chips, a start it gave up, the cavity, an owl's feather.
            row(Held.CHIPS,w->w.high()?440:130),
            row(Held.BORE,w->w.high()?150:0),
            row(Held.EMPTY,w->w.high()?390:110),
            // A squirrel's larder: acorns in an oak or anything it carries acorns to, a spruce's cones or its berries.
            row(Held.NUTS,w->w.low()&&w.stores(Held.NUTS)?330*w.split(w.wood().stores()):0),
            row(Held.CONES,w->w.low()&&w.stores(Held.CONES)?330*w.split(w.wood().stores()):0),
            row(Held.BERRIES,w->w.low()&&w.stores(Held.BERRIES)?330*w.split(w.wood().stores()):0),
            // The tree's own litter.
            row(Held.CATKINS,w->w.low()&&w.sheds(Held.CATKINS)?350*w.split(w.wood().litter()):0),
            row(Held.MOSS,w->w.low()&&w.sheds(Held.MOSS)?350*w.split(w.wood().litter()):0),
            row(Held.FUNGUS,w->w.low()&&w.sheds(Held.FUNGUS)?350*w.split(w.wood().litter()):0),
            row(Held.PETALS,w->w.low()&&w.sheds(Held.PETALS)?350*w.split(w.wood().litter()):0),
            row(Held.PODS,w->w.low()&&w.sheds(Held.PODS)?350*w.split(w.wood().litter()):0),
            row(Held.PROPAGULES,w->w.low()&&w.sheds(Held.PROPAGULES)?350*w.split(w.wood().litter()):0),
            row(Held.RESIN,w->w.low()&&w.sheds(Held.RESIN)?350*w.split(w.wood().litter()):0),
            row(Held.LEAVES,w->w.low()&&w.sheds(Held.LEAVES)?350*w.split(w.wood().litter()):0),
            // R336, from play: "tree hollows should hold bird nests ... you should be able to find nests with eggs and a
            // bird there". A cup-nester lines a cavity with a woven nest, in a rot hole low down and in a woodpecker's
            // old hole on a snag alike -- the second-hand hole is the classic hole-nester's. A share of those nests has a
            // clutch in it, and a clutch of three is the likeliest. In an oak rot hole the live rows come to 764 (754
            // before the three finds below), of which 102 are a nest and 42 a nest with eggs; on a snag 1113, of which
            // 118 and 48. So
            // about one hollow in eight holds a nest and one in twenty a clutch -- at 0.7 hollows a chunk that is a nest
            // every eleven chunks of old wood and a clutch every twenty-five, a find in an afternoon's looking and never
            // the thing every hole holds. Measured: the world smoke at seed 847 on SMALL cut 81 hollows and found 14
            // nests in them, 7 of those with eggs.
            row(Held.NEST,w->w.low()?60:70),
            row(Held.NEST_EGGS_2,w->w.low()?14:16),
            row(Held.NEST_EGGS_3,w->w.low()?20:23),
            row(Held.NEST_EGGS_4,w->w.low()?8:9),
            // A wood mouse's store of seed from the wood's edge, in any wood it can reach the ground from.
            row(Held.SEEDS,w->w.low()?30:0),
            // An owl's roost: its moulted feathers, and the small bones of what it ate. An owl takes over a woodpecker's
            // old hole as readily as a rot hole, so a feather can be high too.
            row(Held.FEATHER,w->w.low()?25:12),
            row(Held.BONES,w->w.low()?18:0),
            // ASKED FOR FROM PLAY: "we need hollows to hold more things, lets say a rare (very) chance of diamonds,
            // emeralds, nuggets, paper, a book, leather". Three more finds, weighted so they stay FINDS. Against an oak
            // rot hole's 764 they are: an old hoard of nuggets 5 (one hole in 153), somebody's scraps of paper and
            // leather 4 (one in 191), and one cut stone 1.2 -- one rot hole in 637, which at 0.7 hollows a chunk is a
            // diamond or an emerald once in about nine hundred chunks of old wood. A hoard can be high on a snag too,
            // because that is where a bird roosts; scraps and a stone cannot, because both got there from the ground.
            row(Held.HOARD,w->w.low()?5:3),
            row(Held.SCRAPS,w->w.low()?4:0),
            row(Held.GEM,w->w.low()?1.2:0),
            // Lost and hidden: a worn tool, and the rarest thing a hollow holds, a cache of a few valuables.
            row(Held.TOOL,w->w.low()?6:0),
            row(Held.CACHE,w->w.low()?3:0));

    // ------------------------------------------------------------------------------------------------ BN-13: whose

    /** BN-13. WHO A GENERATED CLUTCH BELONGS TO. A woodpecker's bed of chips (CHIPS, EGGS_n) is a woodpecker's whatever
     *  the climate. A WOVEN clutch (NEST_EGGS_n, the second-hand hole a cup-nester lined) belongs to the bird the wood
     *  breeds: a DUCK where the hollow stands within {@link #DUCK_WATER} of water (a wood duck takes a cavity by the
     *  pond), else by the band of the stand -- the ROBIN in the boreal fringe and the cool temperate broadleaf wood
     *  (bands 1 and 2), the HUMMINGBIRD in the warm and the tropical (3 and 4). A species whose chick type is not
     *  registered ({@code exists} says no) is placed as a WOODPECKER's, so no generated clutch waits at HATCH 2 for a
     *  chick that cannot be made. Pure, and it draws nothing: the chunk's sequence of random numbers is unchanged. */
    public static Species clutchSpecies(Held held,int band,boolean nearWater,Predicate<Species> exists) {
        if(held==null||!held.woven()||held.eggs()<=0) return Species.WOODPECKER;
        Species want=nearWater?Species.DUCK:band>=3?Species.HUMMINGBIRD:Species.ROBIN;
        return exists.test(want)?want:Species.WOODPECKER;
    }
    /** How far from water a wood duck's hollow may be (the design's 12, NestSites.DUCK_WATER). */
    public static final int DUCK_WATER=12;
    /** The clutch a species lays: a hummingbird's is two eggs, never more. */
    public static Held sized(Held held,Species species) {
        return species==Species.HUMMINGBIRD&&held.eggs()>2?held.withEggs(2):held;
    }

    /** The content a hole is made holding, from ONE draw of the chunk's random. */
    public static Held pick(RandomSource random,Where where) {
        return pick(random.nextDouble(),where);
    }
    /** The same, given the draw: the content whose share of the total weight the draw falls in. */
    public static Held pick(double roll,Where where) {
        double total=0;
        for(var row:ROWS) total+=Math.max(0,row.weight().applyAsDouble(where));
        if(total<=0) return Held.EMPTY;
        double at=roll*total;
        Held last=Held.EMPTY;
        for(var row:ROWS) {
            double w=Math.max(0,row.weight().applyAsDouble(where));
            if(w<=0) continue;
            last=row.held();
            if(at<w) return row.held();
            at-=w;
        }
        return last;
    }
    /** A content's share of a hole's weight: the chance a hole of this kind is made holding it. */
    public static double chance(Held held,Where where) {
        double total=0,mine=0;
        for(var row:ROWS) {
            double w=Math.max(0,row.weight().applyAsDouble(where));
            total+=w;
            if(row.held()==held) mine+=w;
        }
        return total<=0?0:mine/total;
    }
}
