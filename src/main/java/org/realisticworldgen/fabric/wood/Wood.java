package org.realisticworldgen.fabric.wood;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;

import java.util.List;

/** R303. Which tree a trunk is, so a hollow cut into it is cut into THAT bark -- and what that tree puts in a hollow.
 *
 *  A hollow is a place in a particular tree, and the one thing that would give it away as a painted-on block is an oak
 *  hollow in a birch. So the hollow carries the wood it was cut from and is drawn with that wood's own bark, its own end
 *  grain and -- once the bark has come away -- its own stripped wood.
 *
 *  <h2>This enum is the table</h2>
 *  Every trunk a hollow can be cut into is one constant here and nothing else: the hollow block's {@code wood} property
 *  is this enum, and the hollow's block models, blockstate and loot table are WRITTEN from it
 *  ({@code gradlew hollowAssets}), each wood's shell taking the log's own block model as its parent, so the bark and end
 *  grain are whatever that log is drawn with today. A wood added here -- vanilla's or this mod's -- is a hollow the next
 *  time the assets are written, with no art of its own; and a log whose texture is redrawn redraws its hollow with it.
 *
 *  <h2>What a tree puts in its hollows</h2>
 *  {@link #litter()} is what the TREE ITSELF leaves in a hole in it, or grows there: a birch's catkins, a cherry's petals,
 *  the moss of a wet wood. {@link #stores()} is what a squirrel's larder in it is made of when the world is made. The
 *  choices, and why each is honest, are on the two methods.
 *
 *  The blocks are resolved by METHOD rather than held in fields, so naming a wood never forces vanilla's block table to
 *  load before the game has bootstrapped it -- and the asset writer can read this table without a game at all. */
public enum Wood implements StringRepresentable {
    OAK("oak",true),SPRUCE("spruce",true),BIRCH("birch",true),JUNGLE("jungle",true),ACACIA("acacia",true),
    CHERRY("cherry",true),DARK_OAK("dark_oak",true),PALE_OAK("pale_oak",true),MANGROVE("mangrove",true),
    POPLAR("poplar",true);

    private final String name;
    private final boolean vanilla;
    Wood(String name,boolean vanilla) {this.name=name;this.vanilla=vanilla;}
    @Override public String getSerializedName() {return name;}

    /** The living log. */
    public Block log() {
        return switch(this) {
            case OAK->Blocks.OAK_LOG;case SPRUCE->Blocks.SPRUCE_LOG;case BIRCH->Blocks.BIRCH_LOG;
            case JUNGLE->Blocks.JUNGLE_LOG;case ACACIA->Blocks.ACACIA_LOG;case CHERRY->Blocks.CHERRY_LOG;
            case DARK_OAK->Blocks.DARK_OAK_LOG;case PALE_OAK->Blocks.PALE_OAK_LOG;case MANGROVE->Blocks.MANGROVE_LOG;
            case POPLAR->Blocks.POPLAR_LOG;
        };
    }
    /** The same trunk with its bark gone: what a woodpecker leaves where it has chipped for grubs, and what a dead tree
     *  stands in once the bark has sloughed off it. A wood with no stripped log keeps its bark: this is the log itself. */
    public Block stripped() {
        return switch(this) {
            case OAK->Blocks.STRIPPED_OAK_LOG;case SPRUCE->Blocks.STRIPPED_SPRUCE_LOG;case BIRCH->Blocks.STRIPPED_BIRCH_LOG;
            case JUNGLE->Blocks.STRIPPED_JUNGLE_LOG;case ACACIA->Blocks.STRIPPED_ACACIA_LOG;
            case CHERRY->Blocks.STRIPPED_CHERRY_LOG;case DARK_OAK->Blocks.STRIPPED_DARK_OAK_LOG;
            case PALE_OAK->Blocks.STRIPPED_PALE_OAK_LOG;case MANGROVE->Blocks.STRIPPED_MANGROVE_LOG;
            case POPLAR->Blocks.STRIPPED_POPLAR_LOG;
        };
    }
    /** Whether the bark can come away: whether there is a stripped log to show for it. */
    public boolean strips() {return vanilla;}
    /** The living log's id, which is also its block model's path. What the asset writer reads the log's own model by. */
    public String logId() {return (vanilla?"minecraft":"realistic_worldgen")+":"+name+"_log";}
    /** The stripped log's id, or the log's own for a wood that does not strip. */
    public String strippedId() {return strips()?"minecraft:stripped_"+name+"_log":logId();}

    /** The TREE a trunk of this wood belongs to: what a dead standing trunk in its stand is built of. Every wood is a
     *  tree of its own today; a wood that is a stretch of another tree's trunk would name that tree here. */
    public Wood tree() {return this;}

    /** R306. What a squirrel takes from this tree to cache, or null for a tree that drops nothing it keeps. Oaks of every
     *  kind drop acorns; a spruce drops cones. Birch, poplar and the tropical woods drop seed a squirrel does not hoard. */
    public Nut nut() {
        return switch(this) {
            case OAK,DARK_OAK,PALE_OAK->Nut.ACORN;
            case SPRUCE->Nut.CONE;
            default->null;
        };
    }

    /** R303. WHAT THE TREE ITSELF PUTS IN A HOLLOW IN IT: what grows there, falls there or weeps into it. Each is the
     *  thing a person looking into a hole in that tree would most likely find, and nothing an animal carried in.
     *  <ul>
     *  <li>BIRCH: CATKINS. A birch hangs its catkins all winter and sheds them in spring, and the seed catkins break up
     *      into scales and winged seed that drift into every crack in the bark; a hole in a birch collects them.</li>
     *  <li>JUNGLE and MANGROVE: MOSS. A wet forest's trunks are clothed in moss, and a hollow
     *      in one is the dampest place on the tree: it greens over inside and moss creeps over the lip of the mouth.
     *      A mangrove also catches its own PROPAGULES, which drop from the crown and lodge where they land.</li>
     *  <li>ACACIA: PODS. A savanna acacia drops its twisted seed pods in the dry season, and they lodge in forks and
     *      holes; they are what the animals of a dry wood live on through the drought.</li>
     *  <li>CHERRY: PETALS. A cherry drops its blossom all at once, and the petals drift into anything hollow.</li>
     *  <li>DARK OAK: FUNGUS. A hollow in an oak IS a fungus eating the heartwood, and in the dark forest's shade and damp
     *      it fruits there: a bracket on the wall and caps on the rotten floor.</li>
     *  <li>PALE OAK: RESIN. The pale oak is the one tree in the game that makes resin, and a wound in it weeps.</li>
     *  <li>POPLAR: LEAVES. The game's poplar is the autumn tree, gold and orange and red; its fallen leaves blow into
     *      a hole in it, and a squirrel dens on exactly such a bed.</li>
     *  <li>OAK and SPRUCE: nothing of their own. An oak's hollow holds a squirrel's acorns or an old nest, and a spruce's
     *      holds its cones or berries, both of which are {@link #stores()}.</li>
     *  </ul> */
    public List<Held> litter() {
        return switch(this) {
            case BIRCH->List.of(Held.CATKINS);
            case JUNGLE->List.of(Held.MOSS);
            case MANGROVE->List.of(Held.MOSS,Held.PROPAGULES);
            case ACACIA->List.of(Held.PODS);
            case CHERRY->List.of(Held.PETALS);
            case DARK_OAK->List.of(Held.FUNGUS);
            case PALE_OAK->List.of(Held.RESIN);
            case POPLAR->List.of(Held.LEAVES);
            case OAK,SPRUCE->List.of();
        };
    }
    /** R306. WHAT A SQUIRREL'S STORE IN THIS TREE IS, when the world is made in a wood that feeds one. A spruce's is its
     *  own cones, or the berries of the forest floor under it -- a boreal larder. Every other tree's is acorns: a squirrel
     *  carries acorns to whatever hollow it lives in, and an oak's own are acorns anyway. */
    public List<Held> stores() {
        return this==SPRUCE?List.of(Held.CONES,Held.BERRIES):List.of(Held.NUTS);
    }

    /** The wood a log or a stripped log is, or null for anything that is not one of these trunks. */
    public static Wood of(BlockState state) {
        var block=state.getBlock();
        for(var wood:values()) if(block==wood.log()||block==wood.stripped()) return wood;
        return null;
    }
    /** Whether a log has had its bark taken off. A wood that does not strip never has. */
    public static boolean bare(BlockState state) {
        var wood=of(state);
        return wood!=null&&wood.strips()&&state.getBlock()==wood.stripped();
    }

    /** R306. What a squirrel caches, and what a forgotten cache comes up as. */
    public enum Nut implements StringRepresentable {
        ACORN("acorn"),CONE("cone");
        private final String name;
        Nut(String name) {this.name=name;}
        @Override public String getSerializedName() {return name;}
        /** The sapling a forgotten one grows into: an acorn is an oak, a cone is a spruce. */
        public Block sapling() {return this==ACORN?Blocks.OAK_SAPLING:Blocks.SPRUCE_SAPLING;}
    }
}
