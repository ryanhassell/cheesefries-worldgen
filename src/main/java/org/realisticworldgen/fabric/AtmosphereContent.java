package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import java.util.LinkedHashMap;
import java.util.Map;

/** R367-R378. The particle types the atmosphere lane draws with, and nothing else.
 *
 *  They live in their own class rather than in {@link WorldgenContent} because they belong to no biome: a shaft of
 *  daylight falls wherever there is a hole in a roof and breath steams wherever it is cold, so tying them to a landform's
 *  content class would put them somewhere a reader would not look for them. The types are registered here, on both sides,
 *  because {@code BuiltInRegistries.PARTICLE_TYPE} is a common registry; every one of them is nonetheless spawned only by
 *  client code from {@link org.realisticworldgen.client.Air}'s effects, and no server ever sends one.
 *
 *  Each sprite is authored in {@code art/atmosphere/particles.py} and is greyscale: the shape is in the texture and the
 *  colour is in the particle class, so one puff is breath, dust, powder and spray depending on who tints it. */
public final class AtmosphereContent {
    private AtmosphereContent() {}
    /** R368. A speck of dust turning in a shaft of daylight, and the faint light of the beam it turns in. */
    public static final SimpleParticleType SUN_HAZE=FabricParticleTypes.simple();
    /** R368. One arc-length of a rainbow, in waterfall spray or standing in the sky after rain. */
    public static final SimpleParticleType RAINBOW=FabricParticleTypes.simple();
    /** R367. A length of falling rain in an approaching curtain, seen from outside the storm. */
    public static final SimpleParticleType RAIN_STREAK=FabricParticleTypes.simple();
    /** R371. A will-o'-the-wisp over a peat bog: marsh gas burning pale and low. */
    public static final SimpleParticleType WISP=FabricParticleTypes.simple();
    /** R373. Breath steaming in the cold, the dust or spatter a footfall throws, and the grains it sends downslope. */
    public static final SimpleParticleType BREATH=FabricParticleTypes.simple(),STEP_PUFF=FabricParticleTypes.simple(),
            STEP_GRAIN=FabricParticleTypes.simple();
    /** R369. What lives in the air: pollen off spring blossom, seed fluff off a summer meadow, and a midge in a swarm
     *  keeping station over still water or in the lee of a tree at dusk. */
    public static final SimpleParticleType POLLEN=FabricParticleTypes.simple(),SEED_FLUFF=FabricParticleTypes.simple(),
            MIDGE=FabricParticleTypes.simple();
    /** R371. An ember off fresh lava, and the air over hot ground wavering in the sun. */
    public static final SimpleParticleType EMBER=FabricParticleTypes.simple(),SHIMMER=FabricParticleTypes.simple();
    /** R370. Steam fog standing off water that is warmer than the air over it. */
    public static final SimpleParticleType FOG=FabricParticleTypes.simple(),STORM_CLOUD=FabricParticleTypes.simple(),TORNADO_DEBRIS=FabricParticleTypes.simple();
    /** VO-9. A still yellow-white mote of a volcano's sulfur gases, over a fumarole or a crater lake. */
    public static final SimpleParticleType VOLCANIC_HAZE=FabricParticleTypes.simple();
    /** R368. A flash off an ice crystal: diamond dust in bitter still air, and the halo it puts round the sun. */
    public static final SimpleParticleType GLINT=FabricParticleTypes.simple();
    /** R370 and R374. Spray off a cliff foot, and the foam a storm blows along a beach. */
    public static final SimpleParticleType SEA_FOAM=FabricParticleTypes.simple();
    /** R374. A ring spreading on still water: rain landing, or a fish rising to take something off the surface. */
    public static final SimpleParticleType RIPPLE=FabricParticleTypes.simple();
    /** R368. One fold of an aurora over a polar sky. */
    public static final SimpleParticleType AURORA=FabricParticleTypes.simple();
    /** R377. One bird in an autumn skein, crossing the sky at dawn. */
    public static final SimpleParticleType BIRD=FabricParticleTypes.simple();
    /** R378. A fragment of shell off an otter's chest. */
    public static final SimpleParticleType FRAGMENT=FabricParticleTypes.simple();
    /** R371. Ash downwind of a venting dome: a fleck of it in the air, and the bed of it lying on the ground it
     *  settled on. One is falling and one has landed, which is the whole difference between them. */
    public static final SimpleParticleType ASH=FabricParticleTypes.simple(),ASH_BED=FabricParticleTypes.simple();
    /** R375. One segment of the lightning that flickers inside an ash plume. It strikes nothing and says nothing. */
    public static final SimpleParticleType BOLT=FabricParticleTypes.simple();
    /** VO-10. A billow of an eruption's ash column (grey, big, soft), the same billow glowing from the heat of the vent (it cools to
     *  grey as it ages: the plume lit from below at night), and a clot of lava thrown up by a fountain. */
    public static final SimpleParticleType ASH_BILLOW=FabricParticleTypes.simple(),ASH_BILLOW_LIT=FabricParticleTypes.simple(),LAVA_SPATTER=FabricParticleTypes.simple();
    /** R368. One length of a sunbeam coming down through a break in the cloud. */
    public static final SimpleParticleType SUNBEAM=FabricParticleTypes.simple();
    /** R378. What the animals throw that nothing else did: a whale's or an orca's BLOW, which is also the white of a
     *  breach; the SILT a salmon lifts off the bed she is cutting, clouding the water downstream; and a WOOD CHIP off a
     *  beaver's teeth, which floats where it lands on water and goes with the current. */
    public static final SimpleParticleType BLOW=FabricParticleTypes.simple(),SILT=FabricParticleTypes.simple(),
            WOOD_CHIP=FabricParticleTypes.simple();

    /** R372. Every sound this mod ships, by name. They are authored by {@code SoundscapeMain} and listed in
     *  {@code sounds.json}; this array is what registers them, and the soundscape tool cross-checks that the two agree,
     *  so a sound cannot be shipped without being registered or registered without being shipped.
     *
     *  A biome's own loop is played by the game from its {@code minecraft:audio/ambient_sounds} attribute and needs
     *  nothing here but the registration; the one-shots are played by {@link org.realisticworldgen.client.BiomeVoices}
     *  where their cause is. */
    public static final String[] AMBIENT={
            "ambient.anchialine_cave.loop","ambient.bioluminescent_bay.loop","ambient.blue_hole.loop",
            "ambient.brine_pool.loop","ambient.crystal_caves.loop",
            "ambient.dappled_forest.fall","ambient.dappled_forest.loop","ambient.drowned_tower_karst.boom",
            "ambient.drowned_tower_karst.loop","ambient.fairy_chimneys.loop","ambient.geyser_basins.gulp",
            "ambient.geyser_basins.loop","ambient.glacier.loop","ambient.gypsum_dunes.loop",
            "ambient.hot_springs.loop","ambient.hydrothermal_vents.boom","ambient.hydrothermal_vents.loop",
            "ambient.ice_caves.crack","ambient.ice_caves.loop","ambient.kelp_forest.creak",
            "ambient.kelp_forest.loop","ambient.lava_tubes.loop","ambient.limnic_gas.loop",
            "ambient.luminescent_caves.loop","ambient.mud_volcanoes.loop","ambient.mud_volcanoes.plop",
            "ambient.natron_lakes.loop","ambient.oasis.loop","ambient.paramo.drip","ambient.paramo.loop",
            "ambient.patterned_ground.loop","ambient.peat_bog.bird","ambient.peat_bog.loop",
            "ambient.rainbow_mountains.loop","ambient.sabkha.loop","ambient.salar.crack","ambient.salar.loop",
            "ambient.salt_caves.loop","ambient.salt_caves.ring","ambient.salt_flats.loop","ambient.slot_canyon.grain",
            "ambient.slot_canyon.loop","ambient.soda_lakes.loop","ambient.stone_forest.loop",
            "ambient.subterranean_river.loop","ambient.sulfur_flats.loop","ambient.tepui_summit.loop",
            "ambient.tepui_talus.loop","ambient.tepui_wall.loop","ambient.tiankeng.drip","ambient.tiankeng.loop",
            "ambient.tower_karst.loop","ambient.tower_karst.swift","ambient.travertine_terraces.loop",
            "ambient.volcanic_depths.loop","ambient.volcanic_depths.ticks",// VU-B4: the VO-3 R1 rumble and C1 ticks, installed as the Volcanic Depths' loop and addition (no recipe: byte copies).
            "ambient.yardangs.loop",// R372. The eight biomes that landed with no loop: each place's own.
            "ambient.fynbos.loop",
            "ambient.mercury_caves.loop","ambient.mercury_caves.plink",// MC-9. The quicksilver caves.
            "ambient.hyperarid_desert.loop",
            "ambient.lomas.loop",
            "ambient.prairie_potholes.loop",
            "ambient.thermokarst.loop",
            "mob.bear.cub.bawl","mob.bear.cub.hum","mob.bear.cub.squeak","mob.bear.cub.step","mob.bear.cub.whimper",
            "mob.bear.death","mob.bear.grumble","mob.bear.huff","mob.bear.hurt","mob.bear.jawpop","mob.bear.rake",
            // MF-V1: More Fauna run 1 (red deer, wild boar, badger, raccoon, lynx), twenty-five events.
            "mob.red_deer.roar","mob.red_deer.bark","mob.red_deer.clash",
            "mob.red_deer.calf.bleat","mob.wild_boar.grunt","mob.wild_boar.root",
            "mob.wild_boar.snort","mob.wild_boar.squeal","mob.wild_boar.piglet.squeak",
            "mob.badger.churr","mob.badger.snort","mob.badger.growl",
            "mob.badger.dig","mob.badger.cub.whicker","mob.raccoon.chitter",
            "mob.raccoon.churr","mob.raccoon.hiss","mob.raccoon.growl",
            "mob.raccoon.kit.twitter","mob.raccoon.hurt","mob.raccoon.death",
            "mob.lynx.call","mob.lynx.hiss","mob.lynx.growl",
            "mob.lynx.kitten.mew",
            "mob.bear.roar","mob.bear.step","mob.bear.swipe","mob.crab.bury","mob.crab.click","mob.crab.death","mob.crab.hurt",
            "mob.crab.step","mob.crab.threat","mob.dung_beetle.death","mob.dung_beetle.hurt",
            "mob.dung_beetle.stridulate","mob.flyingfish.break","mob.flyingfish.death","mob.flyingfish.flop",
            "mob.flyingfish.hurt","mob.hermitcrab.death","mob.hermitcrab.hurt",
            "mob.hermitcrab.scrape","mob.hermitcrab.seal","mob.hermitcrab.step","mob.heron.bill","mob.heron.croak",
            "mob.heron.death","mob.heron.hurt","mob.heron.step","mob.ibex.alarm","mob.ibex.bleat","mob.ibex.clash",
            "mob.ibex.death","mob.ibex.hurt","mob.ibex.step",
            "mob.muskox.clash","mob.muskox.death","mob.muskox.grunt",
            "mob.muskox.hurt","mob.muskox.snort","mob.muskox.step","mob.narwhal.blow","mob.narwhal.click",
            "mob.narwhal.death","mob.narwhal.hurt","mob.narwhal.pod","mob.orca.blow","mob.orca.call","mob.orca.death","mob.orca.hurt",
            "mob.otter.death","mob.otter.hurt","mob.otter.knock","mob.otter.squeak","mob.pangolin.curl",
            "mob.pangolin.death","mob.pangolin.dig","mob.pangolin.hiss","mob.pangolin.hurt","mob.pangolin.snuffle",
            "mob.pangolin.step","mob.penguin.alarm","mob.penguin.bray","mob.penguin.death",
            "mob.penguin.chick.peep","mob.emperor_penguin.chick.peep","mob.emperor_penguin.trumpet",
            "mob.emperor_penguin.alarm","mob.emperor_penguin.hurt","mob.emperor_penguin.death",
            "mob.penguin.hurt","mob.penguin.slide","mob.penguin.step","mob.reindeer.death","mob.reindeer.grunt",
            "mob.reindeer.hurt","mob.reindeer.snort","mob.reindeer.step","mob.walrus.bellow","mob.walrus.death",
            "mob.walrus.grumble","mob.walrus.heap","mob.walrus.heave","mob.walrus.hurt","mob.walrus.root",
            "mob.whale.blow","mob.whale.breach","mob.whale.death","mob.whale.hurt","mob.whale.song",
            // R398. The four that borrowed a vanilla voice, each with its own now.
            "mob.beaver.death","mob.beaver.gnaw","mob.beaver.hum","mob.beaver.hurt","mob.beaver.slap",
            "mob.duck.dabble","mob.duck.death","mob.duck.flush","mob.duck.hurt","mob.duck.quack",
            "mob.river_otter.chirp","mob.river_otter.death","mob.river_otter.hurt","mob.river_otter.slide",
            // CF-6. The crayfish's six quiet voices.
            "mob.crayfish.click","mob.crayfish.crunch","mob.crayfish.death","mob.crayfish.flip","mob.crayfish.hurt","mob.crayfish.step",
            // SF-22. The small fauna's fourteen quiet voices (SMALL-FAUNA 2.0.7).
            "mob.flounder.settle","mob.catfish.grunt","mob.mudskipper.slap","mob.mudskipper.plop","mob.eel.slither",
            "mob.archerfish.spit","mob.archerfish.hit","mob.earthworm.pick","mob.lizard.step","mob.turtle.plop",
            // VU-F3. The lava lizard's one quiet step (vanilla's basalt step, played low).
            "mob.lava_lizard.step",
            "mob.sable.chuckle","mob.sable.hiss","mob.sable.hurt","mob.sable.death",
            // SF2-41a. The twelve program-2 voices (SMALL-FAUNA 2.0.6): quiet one-shots said from transitions.
            "mob.robin.song","mob.robin.tut","mob.kingfisher.whistle","mob.kingfisher.plunge","mob.hummingbird.hum",
            "mob.hummingbird.chip","mob.ptarmigan.croak","mob.ptarmigan.flush","mob.hedgehog.snuffle","mob.hedgehog.huff",
            "mob.dart_frog.buzz","mob.seahorse.click",
            // SF2-41b-i. Seven program-3 voices of the landed animals (fennec, sidewinder, pebble toad, snow monkey, chameleon).
            "mob.fennec.chitter","mob.sidewinder.rattle","mob.sidewinder.hiss","mob.pebble_toad.peep","mob.snow_monkey.coo",
            "mob.snow_monkey.bark","mob.chameleon.hiss",
            // SF2-41b-ii. Eight program-3 bird voices (flamingo, burrowing owl, canyon wren, cave swiftlet, snow bunting).
            "mob.flamingo.honk","mob.flamingo.gabble","mob.burrowing_owl.coo","mob.burrowing_owl.chatter","mob.canyon_wren.song",
            "mob.swiftlet.click","mob.swiftlet.twitter","mob.snow_bunting.trill",
            "mob.sugar_glider.bark","mob.sugar_glider.chirp","mob.sugar_glider.crab","mob.sugar_glider.death","mob.sugar_glider.hurt",
            // R306, R307. The squirrel and the woodpecker of the living wood.
            "mob.squirrel.chatter","mob.squirrel.death","mob.squirrel.dig","mob.squirrel.gnaw","mob.squirrel.hurt","mob.squirrel.squeak",
            "mob.squirrel.step","mob.woodpecker.alarm","mob.woodpecker.beg","mob.woodpecker.call","mob.woodpecker.death",
            "mob.woodpecker.drum","mob.woodpecker.hurt","mob.woodpecker.tap","vent.chimney.tick",
            "vent.field.rumble","vent.smoker.jet","water.catchment.rain","water.fall.behind","water.fall.gulp",
            "water.cave.warning","water.cave.current",
            "water.fall.roar","water.fall.rush","water.fall.trickle","water.fall.under","water.pool.boom",
            "water.rapid.distant","water.rapid.riffle","water.rapid.roar","water.rapid.run","water.sea.boom",
            "water.surf.break","water.surf.cliff",
            // R367, R374. The weather's own voices: a storm still on its way, and the wood after one has gone.
            "weather.drip.canopy","weather.drip.stone","weather.thunder.close","weather.thunder.roll",
            // R-AUDIO. The storm's own voices: the wind bed under every open sky, the two roars of a blizzard and a
            // sandstorm, and the grains they throw against the player.
            "weather.wind.bed","weather.wind.gust","weather.rain.heavy","weather.rain.roof","weather.rain.roar",
            "weather.tornado.roar","weather.hurricane.howl",
            "weather.hail.patter","weather.thunder.crack","weather.blizzard.roar","weather.blizzard.grain","weather.sandstorm.roar",
            "weather.sandstorm.grain",
            // R-AUDIO. The hail's own voices: the stones on each surface they land on, and the strike and the helmet's
            // tink that the player hears when a stone hits them.
            "weather.hail.hard","weather.hail.wood","weather.hail.leaves","weather.hail.snow","weather.hail.soft","weather.hail.water",
            "weather.hail.hit","weather.hail.tink",
            // VO-12. The volcano's warning rumble while it is RESTLESS.
            // MF-V2: More Fauna run 2 (snowshoe hare, desert tortoise, meerkat, rock hyrax, vicuna), twenty-three events.
            "mob.snowshoe_hare.thump","mob.snowshoe_hare.scream","mob.snowshoe_hare.grunt","mob.snowshoe_hare.leveret.squeak",
            "mob.desert_tortoise.hiss","mob.desert_tortoise.grunt","mob.desert_tortoise.munch","mob.desert_tortoise.young.hiss",
            "mob.meerkat.alarm","mob.meerkat.watch","mob.meerkat.chatter","mob.meerkat.pup.beg","mob.meerkat.hurt",
            "mob.rock_hyrax.alarm","mob.rock_hyrax.twitter","mob.rock_hyrax.song","mob.rock_hyrax.young.squeak","mob.rock_hyrax.hurt",
            "mob.vicuna.alarm","mob.vicuna.hum","mob.vicuna.cria.hum","mob.vicuna.snort","mob.vicuna.roll",
            // MF-V3: More Fauna run 3 (beluga, reef shark, anglerfish); the shark's hurt, death and flop are vanilla cod sounds under its own events.
            "mob.beluga.trill","mob.beluga.whistle","mob.beluga.click","mob.beluga.squeal","mob.beluga.blow","mob.beluga.calf.squeak",
            "mob.reef_shark.strike","mob.reef_shark.splash","mob.reef_shark.hurt","mob.reef_shark.death","mob.reef_shark.flop",
            "mob.anglerfish.gulp",
            // MF-V4: More Fauna run 4 (cuttlefish, freshwater mussel, manatee); the sturgeon and the pike have no voice.
            "mob.cuttlefish.squirt","mob.cuttlefish.flick","mob.cuttlefish.strike","mob.freshwater_mussel.clamp",
            "mob.manatee.breath","mob.manatee.chirp","mob.manatee.chew","mob.manatee.calf.squeak",
            // TM-V1: the giant anteater (the termite has none; vanilla's quiet sounds serve).
            "mob.giant_anteater.snuffle","mob.giant_anteater.huff","mob.giant_anteater.claw",
            "mob.giant_anteater.hurt","mob.giant_anteater.death","mob.giant_anteater.pup.squeak",
            "volcano.rumble"};
    private static final Map<String,Holder.Reference<SoundEvent>> SOUNDS=new LinkedHashMap<>();

    /** R398. One animal's voice: {@code voice("heron","croak")} is {@code mob.heron.croak}.
     *
     *  HOW TO GIVE A NEW ANIMAL A VOICE, for the lanes building the bear, the musk ox, the reindeer, the beaver and the
     *  whale. Three steps and no new system:
     *  <ol>
     *  <li>Write the recipes in {@code SoundscapeMain}, next to the ones already there. An animal's voice is four
     *      numbers through {@code Voices.call} -- how fast its folds run, what rings in front of them, how rough it is
     *      and which way the pitch bends -- and a big chest is simply a slower train with lower formants. A bear is the
     *      heron's recipe an octave down and half the roughness; a beaver's tail slap is {@code Voices.splash} at a
     *      large size. Nothing needs a new mechanism.
     *  <li>Add the names to {@link #AMBIENT}. The soundscape task cross-checks that list against the recipes and against
     *      {@code sounds.json}, so a sound cannot be shipped unregistered or registered unshipped.
     *  <li>Call {@code AtmosphereContent.voice("bear","huff")} from the mob, at the moment the behaviour happens, the
     *      way {@code SeaOtter} plays its knock on the tick a blow lands.
     *  </ol>
     *  Every animal wants at least {@code idle}, {@code hurt}, {@code death} and, where it walks, {@code step}; past
     *  that it wants one voice per behaviour its own requirement names, which is the half that matters. */
    public static SoundEvent voice(String animal,String part) {return sound("mob."+animal+"."+part).value();}

    /** One of the mod's sounds by name, for client code that plays it where its cause is. */
    public static Holder<SoundEvent> sound(String name) {
        var held=SOUNDS.get(name);
        if(held==null) throw new IllegalArgumentException("No such sound: "+name);
        return held;
    }

    public static void register() {
        for(String name:AMBIENT) {
            var key=id(name);
            SOUNDS.put(name,Registry.registerForHolder(BuiltInRegistries.SOUND_EVENT,key,
                    SoundEvent.createVariableRangeEvent(key)));
        }
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("sun_haze"),SUN_HAZE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("rainbow"),RAINBOW);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("rain_streak"),RAIN_STREAK);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("wisp"),WISP);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("breath"),BREATH);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("step_puff"),STEP_PUFF);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("step_grain"),STEP_GRAIN);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("pollen"),POLLEN);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("seed_fluff"),SEED_FLUFF);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("midge"),MIDGE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ember"),EMBER);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("shimmer"),SHIMMER);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("fog"),FOG);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("volcanic_haze"),VOLCANIC_HAZE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("storm_cloud"),STORM_CLOUD);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("tornado_debris"),TORNADO_DEBRIS);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("glint"),GLINT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("sea_foam"),SEA_FOAM);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ripple"),RIPPLE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("aurora"),AURORA);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("bird"),BIRD);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("fragment"),FRAGMENT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ash"),ASH);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ash_bed"),ASH_BED);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("bolt"),BOLT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ash_billow"),ASH_BILLOW);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("ash_billow_lit"),ASH_BILLOW_LIT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("lava_spatter"),LAVA_SPATTER);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("sunbeam"),SUNBEAM);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("blow"),BLOW);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("silt"),SILT);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("wood_chip"),WOOD_CHIP);
    }

    /** R266, R372. The one biome of this mod's that has no biome file of its own to carry a loop.
     *
     *  R372 asks every biome this mod adds for a soundscape, and every one of them names its loop in its own
     *  {@code minecraft:audio/ambient_sounds} attribute. The Dappled Forest is the exception: R266 PLACES vanilla's
     *  biome by this planet's ecoregions rather than adding a biome, so there is no file here to put the attribute in,
     *  and shipping a copy of vanilla's would freeze its features, its spawns and everything else Mojang changes about
     *  it next version for the sake of one sound. So the attribute is set on vanilla's biome at load instead, through
     *  Fabric's own biome modification API, which touches that one attribute and nothing else.
     *
     *  Nothing is lost by setting rather than merging: no Overworld biome sets {@code AMBIENT_SOUNDS} at all -- only
     *  the Nether's do -- so the value being replaced here is {@code AmbientSounds.EMPTY}. */
    public static void registerBiomeVoices() {
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.create(id("dappled_forest_voice")).add(
                net.fabricmc.fabric.api.biome.v1.ModificationPhase.ADDITIONS,
                net.fabricmc.fabric.api.biome.v1.BiomeSelectors.includeByKey(
                        net.minecraft.world.level.biome.Biomes.DAPPLED_FOREST),
                context->context.getAttributes().set(
                        net.minecraft.world.attribute.EnvironmentAttributes.AMBIENT_SOUNDS,
                        new net.minecraft.world.attribute.AmbientSounds(
                                java.util.Optional.of(sound("ambient.dappled_forest.loop")),
                                java.util.Optional.empty(),java.util.List.of())));
    }
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
}
