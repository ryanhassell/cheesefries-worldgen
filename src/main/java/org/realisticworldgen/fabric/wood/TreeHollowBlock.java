package org.realisticworldgen.fabric.wood;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import org.realisticworldgen.fabric.WorldgenContent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.fabric.bird.BirdContent;
import org.realisticworldgen.fabric.bird.BirdEggs;
import org.realisticworldgen.fabric.bird.BirdHomes;
import org.realisticworldgen.fabric.bird.LevelClock;
import org.realisticworldgen.fabric.bird.NestClaims;
import org.realisticworldgen.fabric.bird.NestEggInteraction;

/** R303. A HOLLOW: a real opening in a trunk, with a real cavity behind it, and whatever is in there.
 *
 *  "A hollow is a real place, not a texture -- a player can reach into it, and things can be inside." Three things in this
 *  class answer that sentence, and none of them is a picture:
 *
 *  <ol>
 *  <li>THE HOLE IS GEOMETRY. The model is the trunk block with a cavity cut out of it -- an opening in the bark, walls
 *      going back into the wood, a floor and a roof -- and the collision and outline shapes have the same cavity cut out of
 *      them, so a player looking into a hollow is looking into a space, and an animal's head sitting in the opening is
 *      sitting in air and not suffocating in a wall. A painted hole on a log would be seen for what it is the first time
 *      anybody looked at one from the side.</li>
 *  <li>IT IS STILL THE TREE. The block keeps the {@link Wood} it was cut from and whether that wood still has its bark,
 *      and is drawn with that trunk's own textures; it is in {@code #minecraft:logs}, so the leaves over it do not decay
 *      and every goal in this mod that asks "is this a trunk" gets the honest answer.</li>
 *  <li>WHAT IS IN IT IS A STATE. {@link #HELD} is what a player finds when they reach in: the start of a woodpecker's
 *      hole, an empty cavity, a woodpecker's bed of chips and the eggs in it, a squirrel's store of acorns, cones or
 *      berries, or what the tree itself left there -- catkins in a birch, moss in a wet wood, petals in a cherry
 *      ({@link Wood#litter()}). Each is drawn in the cavity, and reaching in with an empty hand takes it -- which is
 *      R303's "one of the places a player finds the things animals have hidden", and R306's "its caches can be
 *      robbed". Now and then it is something a person hid or lost there: a worn tool, a cache of coin.</li>
 *  </ol>
 *
 *  NO BLOCK ENTITY, for the same reason the bird framework's nest has none: everything a hollow has to REMEMBER belongs
 *  to an animal (whose den it is, whose clutch), and everything a player can SEE fits in a blockstate. Ten woods, bark
 *  or bare, four facings, forty-seven contents and four hole-nesters is 15040 states, which is a lot of block but
 *  still a block and not a table (the budget is a test: see {@link #SPECIES}). */
public final class TreeHollowBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<Wood> WOOD=EnumProperty.create("wood",Wood.class);
    /** Whether the wood round the hole has lost its bark: a dead tree's, or a hollow a woodpecker chipped at first. */
    public static final BooleanProperty BARE=BooleanProperty.create("bare");

    /** What a hollow IS, as far as anything that uses one is concerned, in the order a woodpecker makes one.
     *
     *  The first three are the three stages of a woodpecker's work (R307), and they are the bird framework's own build
     *  stages: {@link #BORE} is the start of the hole, {@link #EMPTY} is the hole opened into a cavity, and {@link #CHIPS}
     *  is the cavity with the bed of wood chips a woodpecker lays its eggs on, which is a finished nest. The four
     *  {@code EGGS} are that nest with a clutch in it.
     *
     *  Then three kinds of thing a hole in a tree fills with. A STORE is an animal's larder (R306): {@link #NUTS},
     *  {@link #CONES} and {@link #BERRIES} a squirrel's, {@link #SEEDS} a wood mouse's. LITTER is nobody's: the tree's
     *  own -- what grows in the hole, falls into it or weeps into it, which depends on the tree ({@link Wood#litter()}):
     *  catkins in a birch, moss in a wet wood, petals in a cherry -- and what a roosting owl leaves, its moulted
     *  {@link #FEATHER}s and the {@link #BONES} of what it ate. An animal moving in clears litter out, a squirrel stocks
     *  over it. A FIND is a thing lost or hidden there by somebody long gone: a {@link #TOOL} dropped in a hole and never
     *  come back for, and -- rarest of everything a hollow holds -- a {@link #CACHE} of a few valuables. A find is kept:
     *  nothing moves in over it, and it is taken out by a hand, not by an animal.
     *
     *  Each carries the id of what reaching in takes out of it, where the game has an item that honestly IS it, or the
     *  loot table a reach draws from where what is in there is several things (a mouse's mixed seeds, a cache) or one
     *  thing of several (a tool). Catkins and pods have neither -- the game has no catkin and no acacia pod -- so they
     *  are seen and not taken. Which of these a hollow is made holding is ONE weighted table, {@link HollowTable}. */
    public enum Held implements StringRepresentable {
        BORE("bore",Kind.WORK,null,null),EMPTY("empty",Kind.WORK,null,null),
        CHIPS("chips",Kind.WORK,"realistic_worldgen:wood_chips",null),
        EGGS_1("eggs_1",Kind.CLUTCH,null,null,1,0,false),EGGS_2("eggs_2",Kind.CLUTCH,null,null,2,0,false),
        EGGS_3("eggs_3",Kind.CLUTCH,null,null,3,0,false),EGGS_4("eggs_4",Kind.CLUTCH,null,null,4,0,false),
        // R336, from play: "tree hollows should hold bird nests ... you should be able to find nests with eggs and a bird
        // there". A cup-nester takes a cavity as readily as a fork, so a hollow can hold the bird framework's own woven
        // nest, and a clutch in that nest is drawn in it exactly as a clutch on a woodpecker's chips is. It is a SECOND
        // BED and not a second block, because a hollow has to stay one block: NEST is to NEST_EGGS_n what CHIPS is to
        // EGGS_n, and {@link #withEggs} keeps a clutch on the bed it was laid on.
        NEST("nest",Kind.WORK,"realistic_worldgen:bird_nest",null,0,0,true),
        NEST_EGGS_1("nest_eggs_1",Kind.CLUTCH,null,null,1,0,true),NEST_EGGS_2("nest_eggs_2",Kind.CLUTCH,null,null,2,0,true),
        NEST_EGGS_3("nest_eggs_3",Kind.CLUTCH,null,null,3,0,true),NEST_EGGS_4("nest_eggs_4",Kind.CLUTCH,null,null,4,0,true),
        // BN-7. THE EGG CLOCK'S TWO CRACK STAGES, on either bed. A clutch is fresh (the sixteen above), CRACKED (stage 1)
        // or HATCHING (stage 2, "very cracked"); the next pass of the clock ({@code EggClock}) hatches the whole clutch.
        // Sixteen more values and not a second property, because a stage only means something with eggs under it.
        EGGS_1_CRACKED("eggs_1_cracked",Kind.CLUTCH,null,null,1,1,false),EGGS_2_CRACKED("eggs_2_cracked",Kind.CLUTCH,null,null,2,1,false),
        EGGS_3_CRACKED("eggs_3_cracked",Kind.CLUTCH,null,null,3,1,false),EGGS_4_CRACKED("eggs_4_cracked",Kind.CLUTCH,null,null,4,1,false),
        EGGS_1_HATCHING("eggs_1_hatching",Kind.CLUTCH,null,null,1,2,false),EGGS_2_HATCHING("eggs_2_hatching",Kind.CLUTCH,null,null,2,2,false),
        EGGS_3_HATCHING("eggs_3_hatching",Kind.CLUTCH,null,null,3,2,false),EGGS_4_HATCHING("eggs_4_hatching",Kind.CLUTCH,null,null,4,2,false),
        NEST_EGGS_1_CRACKED("nest_eggs_1_cracked",Kind.CLUTCH,null,null,1,1,true),NEST_EGGS_2_CRACKED("nest_eggs_2_cracked",Kind.CLUTCH,null,null,2,1,true),
        NEST_EGGS_3_CRACKED("nest_eggs_3_cracked",Kind.CLUTCH,null,null,3,1,true),NEST_EGGS_4_CRACKED("nest_eggs_4_cracked",Kind.CLUTCH,null,null,4,1,true),
        NEST_EGGS_1_HATCHING("nest_eggs_1_hatching",Kind.CLUTCH,null,null,1,2,true),NEST_EGGS_2_HATCHING("nest_eggs_2_hatching",Kind.CLUTCH,null,null,2,2,true),
        NEST_EGGS_3_HATCHING("nest_eggs_3_hatching",Kind.CLUTCH,null,null,3,2,true),NEST_EGGS_4_HATCHING("nest_eggs_4_hatching",Kind.CLUTCH,null,null,4,2,true),
        NUTS("nuts",Kind.STORE,"minecraft:oak_sapling",null),CONES("cones",Kind.STORE,"realistic_worldgen:spruce_cone",null),
        BERRIES("berries",Kind.STORE,"minecraft:sweet_berries",null),
        CATKINS("catkins",Kind.LITTER,null,null),MOSS("moss",Kind.LITTER,"minecraft:moss_carpet",null),
        FUNGUS("fungus",Kind.LITTER,"minecraft:brown_mushroom",null),PETALS("petals",Kind.LITTER,"minecraft:pink_petals",null),
        PODS("pods",Kind.LITTER,null,null),PROPAGULES("propagules",Kind.LITTER,"minecraft:mangrove_propagule",null),
        RESIN("resin",Kind.LITTER,"minecraft:resin_clump",null),LEAVES("leaves",Kind.LITTER,"minecraft:leaf_litter",null),
        SEEDS("seeds",Kind.STORE,null,"realistic_worldgen:hollow/seeds"),
        FEATHER("feather",Kind.LITTER,"minecraft:feather",null),BONES("bones",Kind.LITTER,"minecraft:bone",null),
        TOOL("tool",Kind.FIND,null,"realistic_worldgen:hollow/tool"),CACHE("cache",Kind.FIND,null,"realistic_worldgen:hollow/cache"),
        // ASKED FOR FROM PLAY: "we need hollows to hold more things, lets say a rare (very) chance of diamonds,
        // emeralds, nuggets, paper, a book, leather". Three more finds, and each is a STORY about how it got into a
        // hole in a tree rather than a loot roll with a texture on it. A HOARD is what some bird or other carried up there long ago --
        // nuggets, and the bright rubbish a bird cannot leave alone. SCRAPS are what somebody who sheltered under the
        // tree pushed into the hole and did not come back for: a leaf of paper, a book gone soft, a piece of leather.
        // A GEM is one cut stone, and it is the rarest thing in any wood in the world.
        HOARD("hoard",Kind.FIND,null,"realistic_worldgen:hollow/hoard"),
        SCRAPS("scraps",Kind.FIND,null,"realistic_worldgen:hollow/scraps"),
        GEM("gem",Kind.FIND,null,"realistic_worldgen:hollow/gem");
        enum Kind {WORK,CLUTCH,STORE,LITTER,FIND}
        private final String name,item,loot;
        private final Kind kind;
        private final int eggs,crack;
        private final boolean woven;
        Held(String name,Kind kind,String item,String loot) {this(name,kind,item,loot,0,0,false);}
        Held(String name,Kind kind,String item,String loot,int eggs,int crack,boolean woven) {
            this.name=name;this.kind=kind;this.item=item;this.loot=loot;this.eggs=eggs;this.crack=crack;this.woven=woven;
        }
        /** Every clutch by bed, size and crack stage: [woven][eggs-1][crack]. Built after the constants exist. */
        private static final class Clutches {
            static final Held[][][] TABLE=new Held[2][CLUTCH][3];
            static {for(var h:values()) if(h.eggs>0) TABLE[h.woven?1:0][h.eggs-1][h.crack]=h;}
        }
        @Override public String getSerializedName() {return name;}
        /** The id of the item reaching in takes, or null for a hollow that has nothing to give or draws from a table. */
        public String itemId() {return item;}
        /** The item itself, or null. */
        public net.minecraft.world.item.Item item() {
            return item==null?null:net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(item));
        }
        /** The id of the loot table a reach draws from, or null where what is in there is one item ({@link #itemId}). */
        public String lootId() {return loot;}
        /** That loot table's key, or null. */
        public net.minecraft.resources.ResourceKey<net.minecraft.world.level.storage.loot.LootTable> loot() {
            return loot==null?null:net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE,
                    net.minecraft.resources.Identifier.parse(loot));
        }
        /** Whether reaching in takes anything at all. */
        public boolean gives() {return eggs()>0||item!=null||loot!=null;}
        /** How many of it one reach takes: a larder is a handful, the tree's own litter a pinch. */
        public int takes(net.minecraft.util.RandomSource random) {
            return switch(kind) {case STORE->2+random.nextInt(3);case LITTER->1+random.nextInt(2);default->1;};
        }
        /** A direct player deposit costs one item. Only natural caches roll a handful. */
        int takes(net.minecraft.util.RandomSource random,BirdEggs.Species species) {
            return single(species)?1:takes(random);
        }
        boolean single(BirdEggs.Species species) {
            return species==SINGLE_ITEM&&item!=null&&(store()||litter());
        }
        /** Nest builders and hoarders can clear natural litter, but must leave a player's item in place. */
        public boolean kept(BirdEggs.Species species) {
            return store()||find()||single(species);
        }
        /** How many eggs are in it. */
        public int eggs() {return eggs;}
        /** Whether the bed under the clutch is a woven nest rather than a woodpecker's bed of chips. */
        public boolean woven() {return woven;}
        /** BN-7. How far the clutch's egg clock has come: 0 fresh, 1 cracked, 2 very cracked (hatching). Always 0 without eggs. */
        public int crack() {return crack;}
        /** THE SAME BED WITH THIS MANY EGGS ON IT. A clutch lies on whatever the hollow is lined with, and one taken
         *  down to none leaves that lining behind -- a woodpecker's chips, or a woven nest. Taking the eggs out of a
         *  nest must never turn the nest into a bed of chips, which is what a static table keyed only on the count did.
         *  BN-7: the crack stage stays on the eggs that are left (a stage means nothing on an empty bed, so none left
         *  means a bare bed), and the first egg laid on a bed starts a fresh clutch, stage 0. */
        public Held withEggs(int eggs) {
            int n=Math.max(0,Math.min(CLUTCH,eggs));
            if(n==0) return woven?NEST:CHIPS;
            return Clutches.TABLE[woven?1:0][n-1][this.eggs>0?crack:0];
        }
        /** BN-7. THE SAME CLUTCH AT ANOTHER CRACK STAGE (0..2), same count, same bed. A bed with no eggs has no stage to
         *  set and is returned as it is. */
        public Held withCrack(int stage) {
            if(eggs==0) return this;
            return Clutches.TABLE[woven?1:0][eggs-1][Math.max(0,Math.min(2,stage))];
        }
        /** Whether the cavity is open far enough for anything to be in it. A bore is a start, not a hollow. */
        public boolean open() {return this!=BORE;}
        /** Whether it holds a clutch or the bed a clutch is laid on: a woodpecker's nest. */
        public boolean nest() {return this==CHIPS||woven||eggs>0;}
        /** Whether an animal has stocked it. */
        public boolean store() {return kind==Kind.STORE;}
        /** Whether it holds only what nobody is keeping: the tree's own litter, or an owl's leavings. */
        public boolean litter() {return kind==Kind.LITTER;}
        /** Whether it holds a thing lost or hidden there: a tool, a cache. */
        public boolean find() {return kind==Kind.FIND;}
        /** Whether it holds something drawn in the cavity by a model of its own: a store, litter or a find. The eggs and
         *  chips are drawn by theirs, and a bore and an empty hole hold nothing. */
        public boolean drawn() {return store()||litter()||find();}
        /** Whether there is room in it for an animal's own: open, and holding nothing anybody is keeping -- empty, an
         *  old bed of chips, or only litter. What a squirrel stocks and a woodpecker moves into. */
        public boolean room() {return this==EMPTY||this==CHIPS||litter();}
        /** The store or litter an item makes when a player pushes it into a hollow, or null: every item a hollow gives
         *  up goes back into one, so a player can hide a store of their own or put the moss back. */
        public static Held of(net.minecraft.world.item.Item item) {
            for(var held:values()) if((held.store()||held.litter())&&held.item!=null&&held.item()==item) return held;
            return null;
        }
    }
    public static final EnumProperty<Held> HELD=EnumProperty.create("held",Held.class);
    /** R336, asked for from play: "make sure the eggs in a nest reflect the egg of the bird that laid them". WHOSE
     *  CLUTCH IS IN THE HOLE. Until now every egg a player found in a tree was drawn and named a woodpecker's, whatever
     *  had laid it, because the hollow carried no species at all and the framework's own nest block did.
     *
     *  IT IS THE HOLE-NESTERS ONLY, and that is a deliberate bound rather than an oversight. This block is already ten
     *  woods by two barks by four facings by FORTY-SEVEN contents (BN-7 added the sixteen crack stages to thirty-one) --
     *  3760 states before a species is on it -- and hanging all thirteen of {@link BirdEggs.Species} on it would be
     *  48880, for a distinction that only the birds which lay in a cavity can ever make. {@link BirdEggs.Species#inHollow}
     *  names those four (woodpecker, duck, robin, hummingbird), so the property carries four values and the block carries
     *  3760 x 4 = 15040 states (BIRDS-NESTS 2.3 counted 28 contents and said 14080: the three finds added since make it
     *  15040; the D2 fallback, the hummingbird off the hollow, is 3 species = 11280). The cap is a test
     *  ({@code HollowClutchTests}).
     *
     *  The colour and the speckling are NOT in the model: the clutch is one authored grey sheet a marking, tinted by
     *  the species (client side, {@code BirdNestTints}), exactly as the nest block's is. */
    public static final EnumProperty<BirdEggs.Species> SPECIES=
            EnumProperty.create("species",BirdEggs.Species.class,BirdEggs.Species::inHollow);
    // SPECIES is unused for stores and litter. Generated ones use HOLE_DEFAULT. Reserve an
    // existing non-default value for a single deposited item, without doubling the state count.
    // The tree_hollow loot table uses the same marker on its three multi-item drops.
    static final BirdEggs.Species SINGLE_ITEM=BirdEggs.Species.HUMMINGBIRD;

    /** The most eggs a hollow holds and shows: the bird framework's own clutch, so a woodpecker's eggs and a heron's are
     *  counted the same way. */
    public static final int CLUTCH=4;

    public TreeHollowBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(WOOD,Wood.OAK)
                .setValue(BARE,false).setValue(HELD,Held.EMPTY).setValue(SPECIES,BirdEggs.HOLE_DEFAULT));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,WOOD,BARE,HELD,SPECIES);
    }

    // ---------------------------------------------------------------- the cavity

    /** The cavity, as a box in a hollow that opens to the NORTH, in sixteenths. The open hole is six wide, eight tall and
     *  eleven deep -- room for a squirrel's head, an owl's face, a clutch -- and sits a little above the middle of the
     *  block, because rot works DOWN a trunk from where a limb broke and leaves a floor under it. The bore is the round
     *  start of a woodpecker's hole: four across and four deep. */
    static final double[] OPEN={5,4,0,11,12,11},BORED={6,7,0,10,11,4};
    private static final VoxelShape[] OPEN_SHAPES=new VoxelShape[4],BORED_SHAPES=new VoxelShape[4];
    static {
        for(var facing:Direction.Plane.HORIZONTAL) {
            OPEN_SHAPES[facing.get2DDataValue()]=cut(OPEN,facing);
            BORED_SHAPES[facing.get2DDataValue()]=cut(BORED,facing);
        }
    }
    /** A whole block with a cavity cut out of the face it opens on. */
    static VoxelShape cut(double[] box,Direction facing) {
        double[] r=rotate(box,facing);
        return Shapes.join(Shapes.block(),Block.box(r[0],r[1],r[2],r[3],r[4],r[5]),BooleanOp.ONLY_FIRST);
    }
    /** A box authored opening north, turned to open on the given face. The blockstate turns the model the same way. */
    static double[] rotate(double[] b,Direction facing) {
        return switch(facing) {
            case SOUTH->new double[]{16-b[3],b[1],16-b[5],16-b[0],b[4],16-b[2]};
            case EAST->new double[]{16-b[5],b[1],b[0],16-b[2],b[4],b[3]};
            case WEST->new double[]{b[2],b[1],16-b[3],b[5],b[4],16-b[0]};
            default->b;
        };
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        int facing=state.getValue(FACING).get2DDataValue();
        return state.getValue(HELD)==Held.BORE?BORED_SHAPES[facing]:OPEN_SHAPES[facing];
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}

    /** Where, in the world, the mouth of a hollow is: the middle of the opening on its face. An animal that sits in the
     *  hole sits here, and one that clings outside it clings just beyond. */
    public static net.minecraft.world.phys.Vec3 mouth(BlockPos pos,BlockState state) {
        var facing=state.getValue(FACING);
        double[] box=state.getValue(HELD)==Held.BORE?BORED:OPEN;
        double y=pos.getY()+(box[1]+box[4])/32;
        return new net.minecraft.world.phys.Vec3(pos.getX()+.5+facing.getStepX()*.5,y,pos.getZ()+.5+facing.getStepZ()*.5);
    }
    /** The floor of the cavity, in blocks above the block's own bottom. */
    public static double floor(BlockState state) {
        return (state.getValue(HELD)==Held.BORE?BORED:OPEN)[1]/16;
    }

    // ---------------------------------------------------------------- placing and turning

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        // BlockItem reapplies its entire block-state component after placement. A portable shell
        // may only specify the wood and its bark. The opening always faces its new owner.
        var shell=context.getItemInHand().getOrDefault(DataComponents.BLOCK_STATE,BlockItemStateProperties.EMPTY);
        return placedShell(defaultBlockState(),shell,context.getHorizontalDirection());
    }
    static BlockState placedShell(BlockState empty,BlockItemStateProperties shell,Direction look) {
        var facing=empty.setValue(FACING,look.getOpposite());
        if(shell.isEmpty()) return facing; // Original creative item.
        var wood=shell.get(WOOD);
        var bare=shell.get(BARE);
        if(wood==null||bare==null||shell.properties().size()!=2) return null;
        return facing.setValue(WOOD,wood).setValue(BARE,bare);
    }
    @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
        var stack=new ItemStack(this);
        stack.set(DataComponents.BLOCK_STATE,BlockItemStateProperties.EMPTY.with(WOOD,state).with(BARE,state));
        return stack;
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));
    }
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    /** A hollow cut into a trunk: the given log's wood and bark, opening on the given face, holding what is given. Null if
     *  the block is not a log this class knows. */
    public static BlockState of(BlockState log,Direction facing,Held held) {
        return of(log,facing,held,BirdEggs.HOLE_DEFAULT);
    }
    /** The same, saying whose the clutch in it is: a woodpecker's on its own chips, and a hole-nester's in the woven
     *  nest that a second-hand hole fills with. */
    public static BlockState of(BlockState log,Direction facing,Held held,BirdEggs.Species species) {
        var wood=Wood.of(log);
        if(wood==null) return null;
        return WoodlandContent.TREE_HOLLOW.defaultBlockState().setValue(FACING,facing).setValue(WOOD,wood)
                .setValue(BARE,Wood.bare(log)).setValue(HELD,held).setValue(SPECIES,species);
    }
    /** The original trunk, used when a hollow is filled in. Mining returns a portable shell. */
    public static BlockState log(BlockState hollow) {
        var wood=hollow.getValue(WOOD);
        return (hollow.getValue(BARE)?wood.stripped():wood.log()).defaultBlockState();
    }

    // ---------------------------------------------------------------- reaching in

    /** R303, R306, R336. REACHING IN WITH AN EMPTY HAND, which takes one thing out: an egg first, then whatever else is in
     *  there -- a store, the tree's own litter, the old bed of chips, a find. What is several things (a mouse's mixed
     *  seeds, a cache) or one of several (a lost tool) is drawn from its loot table, and all of it comes out of the mouth.
     *  A hollow with nothing in it, or only litter the game has no item for, has nothing to give, and says so by passing
     *  the click on. */
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        if(!level.hasChunkAt(pos)||level.getBlockState(pos)!=state) return InteractionResult.PASS;
        var held=state.getValue(HELD);
        if(!held.gives()) return InteractionResult.PASS;
        if(level instanceof ServerLevel server) {
            if(!NestEggInteraction.canEdit(server,pos,player)) return InteractionResult.FAIL;
            var mouth=mouth(pos,state);
            java.util.function.BiConsumer<ServerLevel,ItemStack> out=(l,taken)->{
                var drop=new net.minecraft.world.entity.item.ItemEntity(l,mouth.x,mouth.y,mouth.z,taken);
                drop.setDefaultPickUpDelay();
                l.addFreshEntity(drop);
            };
            int take=player!=null&&player.isShiftKeyDown()?held.eggs():1;
            var species=state.getValue(SPECIES);
            var left=held.eggs()>0?held.withEggs(held.eggs()-take):Held.EMPTY;
            var next=state.setValue(HELD,left);
            if(held.single(species)) next=next.setValue(SPECIES,BirdEggs.HOLE_DEFAULT);
            // A refused write must not leave the contents available for a second payout.
            if(!level.setBlock(pos,next,3)) return InteractionResult.FAIL;
            if(held.eggs()>0) {
                // ASKED FOR FROM PLAY: "we should be able to right click eggs in and out of nests". One egg at a time
                // with an open hand, the WHOLE CLUTCH when the player is crouching -- so a nest can be emptied in one
                // reach without the block being broken -- and every egg is the bird's own (R336), not a woodpecker's
                // whatever laid it.
                for(int i=0;i<take;i++) out.accept(server,BirdEggs.egg(species));
            } else if(held.loot()!=null) {
                Block.dropFromBlockInteractLootTable(server,held.loot(),pos,state,null,ItemStack.EMPTY,player,out);
            } else {
                out.accept(server,new ItemStack(held.item(),held.takes(level.getRandom(),species)));
            }
            if(held.find()) level.playSound(null,pos,SoundEvents.CHISELED_BOOKSHELF_PICKUP,SoundSource.BLOCKS,.5F,.9F);
            else MaterialSounds.get(level,BlockSoundSets.WOOD).hitSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.5F,1.3F));
            level.gameEvent(player,GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }
    /** A player can store oak saplings, cones or berries in a hollow one at a time, or put the
     *  tree's own litter put back. A squirrel that finds a store will treat it as any other, which is the point of hiding
     *  food in a tree. */
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player player,
                                                    InteractionHand hand,BlockHitResult hit) {
        if(!level.hasChunkAt(pos)||level.getBlockState(pos)!=state) return InteractionResult.PASS;
        var held=state.getValue(HELD);
        // Give the offhand its turn without taking a clutch or a store first.
        if(hand==InteractionHand.MAIN_HAND&&stack.isEmpty()&&player!=null
                &&(player.getOffhandItem().is(BirdContent.BIRD_NEST.asItem())
                ||player.getOffhandItem().is(WorldgenContent.WOOD_CHIPS.asItem()))) return InteractionResult.PASS;
        boolean chips=stack.is(WorldgenContent.WOOD_CHIPS.asItem());
        if(chips&&!insideCavity(hit)) return InteractionResult.PASS;
        // R336, asked for from play: "we should be able to right click eggs in and out of nests" -- and IN is the half
        // that had never existed. An egg goes back on to whatever bed is in the hole, a woodpecker's chips or a woven
        // nest, and never into a bare cavity: an egg on bare wood is an egg on the floor. The clutch takes the species
        // of whoever laid the FIRST one, so a hollow emptied and refilled with another bird's eggs becomes that bird's.
        if(stack.is(BirdContent.BIRD_EGG)&&held.nest()&&held.eggs()<CLUTCH) {
            var species=BirdEggs.speciesOf(stack);
            // A clutch is one bird's: an egg of another species does not join a clutch already begun (BN-7).
            if(!species.inHollow()||held.eggs()>0&&species!=state.getValue(SPECIES)) return InteractionResult.PASS;
            if(level instanceof ServerLevel server) {
                if(!NestEggInteraction.canDeposit(server,pos,player,hand,stack)) return InteractionResult.FAIL;
                var next=state.setValue(HELD,held.withEggs(held.eggs()+1));
                if(held.eggs()==0) next=next.setValue(SPECIES,species);
                if(!placedOne(level.setBlock(pos,next,3),stack,player!=null&&player.getAbilities().instabuild))
                    return InteractionResult.FAIL;
                level.playSound(null,pos,SoundEvents.CHICKEN_EGG,SoundSource.BLOCKS,.4F,1.5F);
                level.gameEvent(player,GameEvent.BLOCK_CHANGE,pos);
            }
            return InteractionResult.SUCCESS;
        }
        var next=chips?chipBed(state,stack):deposit(state,stack);
        // FAIL still lets ServerPlayerGameMode try the BlockItem on the adjacent ledge.
        // A refused lining consumes the click only. It never spends a chip or places a pile.
        InteractionResult denied=chips?InteractionResult.CONSUME:InteractionResult.FAIL;
        if(next==null&&(chips||stack.is(BirdContent.BIRD_NEST.asItem()))) return denied;
        if(next==null) return NestEggInteraction.fallback(hand,stack,player);
        if(level instanceof ServerLevel server) {
            if(!NestEggInteraction.canDeposit(server,pos,player,hand,stack)) return denied;
            if(chips&&(!BirdHomes.accessible(server,pos,state,BirdEggs.Species.WOODPECKER)
                    ||WoodIndex.tenants(server,pos)>0||NestClaims.claimed(server,pos)
                    ||!BirdHomes.vacant(server,pos,null,null))) return denied;
            if(!placedOne(level.setBlock(pos,next,3),stack,player.getAbilities().instabuild)) return denied;
            MaterialSounds.get(level,BlockSoundSets.WOOD).placeSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.4F,1.4F));
            level.gameEvent(player,GameEvent.BLOCK_CHANGE,pos);
        }
        return InteractionResult.SUCCESS;
    }

    /** Both eggs and stored items cost one only when the server accepted the new state. */
    static boolean placedOne(boolean changed,ItemStack stack,boolean creative) {
        if(changed&&!creative) stack.shrink(1);
        return changed;
    }

    /** A hit on the cavity floor, walls or back is inside the cube. Bark and the top
     * still allow ordinary chip placement. Ignore rounding at the outside faces. */
    static boolean insideCavity(BlockHitResult hit) {
        return !hit.isInside()&&new net.minecraft.world.phys.AABB(hit.getBlockPos()).deflate(1.0E-6).contains(hit.getLocation());
    }

    /** The bed stores a single plain chip item, with no place for a name or custom data. */
    static BlockState chipBed(BlockState state,ItemStack chips) {
        if(state.getValue(HELD)!=Held.EMPTY||chips.isEmpty()||!chips.getComponentsPatch().isEmpty()) return null;
        return state.setValue(HELD,Held.CHIPS).setValue(SPECIES,BirdEggs.HOLE_DEFAULT);
    }

    static BlockState deposit(BlockState state,ItemStack stack) {
        var held=state.getValue(HELD);
        if(stack.isEmpty()||!held.room()||held.single(state.getValue(SPECIES))) return null;
        // A hollow can represent a single plain cup. Never flatten a carried clutch, a named
        // nest or a different shape into that one state, or overwrite an existing bed.
        if(stack.is(BirdContent.BIRD_NEST.asItem())) {
            if(held!=Held.EMPTY||!ItemStack.isSameItemSameComponents(stack,stack.getItem().getDefaultInstance())) return null;
            return state.setValue(HELD,Held.NEST).setValue(SPECIES,BirdEggs.HOLE_DEFAULT);
        }
        var into=Held.of(stack.getItem());
        // A hollow records the item kind only. Never strip a custom name or other components.
        if(into==null||into==held||!ItemStack.isSameItemSameComponents(stack,stack.getItem().getDefaultInstance())) return null;
        return state.setValue(HELD,into).setValue(SPECIES,SINGLE_ITEM);
    }

    /** Listed with the wood the moment it is cut or placed, and struck off it when it goes (R401's seam asks for the
     *  nearest hollow without a world search, so the wood keeps a list: {@link WoodIndex}). */
    @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState old,boolean moved) {
        WoodIndex.placed(level,pos,WoodIndex.Kind.HOLLOW);
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState state,ServerLevel level,BlockPos pos,boolean moved) {
        if(!(level.getBlockState(pos).getBlock() instanceof TreeHollowBlock)) WoodIndex.removed(level,pos,WoodIndex.Kind.HOLLOW);
    }

    // ---------------------------------------------------------------- BN-7: the clock

    /** Only a hollow that holds a clutch is ticked at all, so the ten thousand empty hollows of a world cost nothing. */
    @Override protected boolean isRandomlyTicking(BlockState state) {return isClutch(state);}
    /** Whether a hollow state holds a clutch the egg clock moves along (the rule {@link #isRandomlyTicking} reads). */
    public static boolean isClutch(BlockState state) {return state.getValue(HELD).eggs()>0;}
    /** The egg clock ({@link org.realisticworldgen.fabric.bird.EggClock}) on this hollow's own random tick: a worldgen
     *  clutch with no parent cracks and hatches like any other. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,net.minecraft.util.RandomSource random) {
        LevelClock.tickHollow(level,pos,state,random);
    }

    /** Whether a hollow is one an animal can live in: open, and not holding somebody's clutch. */
    public static boolean vacant(BlockState state) {
        return state.getBlock() instanceof TreeHollowBlock&&state.getValue(HELD).open()&&state.getValue(HELD).eggs()==0;
    }
    /** Take one thing out of a hollow for an animal rather than a player: what a squirrel raiding a store does. Returns
     *  whether there was anything to take. */
    public static boolean empty(ServerLevel level,BlockPos pos,BlockState state) {
        if(!level.hasChunkAt(pos)||level.getBlockState(pos)!=state||!(state.getBlock() instanceof TreeHollowBlock))
            return false;
        var held=state.getValue(HELD);
        if(!held.store()) return false;
        var next=state.setValue(HELD,Held.EMPTY);
        if(held.single(state.getValue(SPECIES))) next=next.setValue(SPECIES,BirdEggs.HOLE_DEFAULT);
        if(!level.setBlock(pos,next,3)) return false;
        MaterialSounds.get(level,BlockSoundSets.WOOD).hitSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.4F,1.5F));
        return true;
    }
}
