package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.EnumMap;
import java.util.Map;

/** R372. The one-shots that go over a biome's loop, each placed where the thing making it is.
 *
 *  The loops are the game's own work: every biome names one in its {@code minecraft:audio/ambient_sounds} attribute and
 *  Minecraft plays it, which costs the server nothing and respects the player's sliders because it is the game's own
 *  ambient system. What the game's ambient system CANNOT do is any of the things R372 asks for beyond a loop -- it plays
 *  the same sound at the same chance whatever the hour, whatever the weather, wherever the player is standing, and from
 *  nowhere in particular. So the one-shots are played here instead, and each one is:
 *
 *  <ul>
 *  <li>PLACED WHERE ITS CAUSE IS. A geyser's gulp comes from a pool, not from the player's head: when a voice is due, a
 *      handful of columns are probed for the block that makes it -- hot water, mud, a cave roof, the sea over a vent --
 *      and the sound is played there, so it is louder when the player is near it and it comes from the right direction.
 *      A voice that cannot find its cause does not play.
 *  <li>ANSWERING THE HOUR, THE WEATHER AND THE YEAR. A bird calls over the bog at dusk in spring and summer and at no
 *      other time; ice cracks hardest at night, when the cold is deepest; kelp creaks in a storm because the surge is
 *      what works it; a mud pot is livelier when it is warm.
 *  <li>CARRYING ITS OWN ROOM. "A tail on it in a chamber" is not a filter applied here -- it is baked into the sound
 *      itself by {@code SoundscapeMain}, which renders the cave voices through a room of the right size. Choosing the
 *      salt cave's ring IS choosing the tail.
 *  <li>QUIET OUT OF THE WIND, and quiet under a roof: an open-air voice is dropped when the player is sheltered, and a
 *      wind-driven one rises with the wind {@link AirWind} carries.
 *  </ul>
 *
 *  Nothing stacks: {@link Air#speak} lets one atmosphere voice through at a time whatever is asking, and each voice here
 *  keeps a long gap of its own on top of that, so what a player hears over a minute standing in a geyser basin is two or
 *  three separated sounds, not a chorus. */
final class BiomeVoices implements AirEffect {
    /** How far a voice looks for the thing making it. */
    static final int RADIUS=26,PROBES=10;

    /** The one-shots, and what each of them needs before it will speak. */
    enum Voice {
        /** R222. A basin's pool taking a slug of gas: from the water, at any hour, less in rain. */
        GEYSER_GULP("ambient.geyser_basins.gulp",org.realisticworldgen.fabric.GeyserContent.GEYSER_BASINS_BIOME,
                Cause.HOT_WATER,340,1100,.75F),
        /** R224. A mud pot bursting: livelier when it is warm, because the pot is. */
        MUD_PLOP("ambient.mud_volcanoes.plop",WorldgenContent.MUD_VOLCANOES_BIOME,Cause.HOT_WATER,220,760,.7F),
        /** R232. A bird somewhere out over the bog, at dusk, in the half of the year it is here for. */
        BOG_BIRD("ambient.peat_bog.bird",Air.PEAT_BOG,Cause.OPEN_AIR,520,1700,.85F),
        /** R270. Ice letting go of itself, hardest in the deep cold of the night. */
        ICE_CRACK("ambient.ice_caves.crack",WorldgenContent.ICE_CAVES_BIOME,Cause.NEAR_ROCK,300,980,.8F),
        /** R209. A holdfast working against its rock, which the surge does, so a storm is when it happens. */
        KELP_CREAK("ambient.kelp_forest.creak",org.realisticworldgen.fabric.KelpForestContent.KELP_FOREST_BIOME,
                Cause.UNDER_WATER,240,820,.8F),
        /** R213. The salt cave's own note, with the cave's room already on it. */
        SALT_RING("ambient.salt_caves.ring",WorldgenContent.SALT_CAVES_BIOME,Cause.NEAR_ROCK,420,1500,.7F),
        /** R268. One drip, arriving across the biggest roofed space in the mod. */
        TIANKENG_DRIP("ambient.tiankeng.drip",org.realisticworldgen.fabric.TiankengContent.TIANKENG_BIOME,
                Cause.ROOF,200,640,.75F),
        /** R216. The sea over a vent taking a pulse from below. */
        VENT_BOOM("ambient.hydrothermal_vents.boom",WorldgenContent.HYDROTHERMAL_VENTS_BIOME,Cause.UNDER_WATER,380,1250,.85F),
        /** R383. Grit off a slot's wall, from the rock beside the player: the wind above is what shakes it loose. */
        SLOT_GRAIN("ambient.slot_canyon.grain",WorldgenContent.SLOT_CANYON_BIOME,Cause.NEAR_ROCK,260,900,.8F),
        /** The salt crust lifting, off the crust itself, in the heat of the day when it is growing fastest. */
        SALAR_CRACK("ambient.salar.crack",WorldgenContent.SALAR_BIOME,Cause.OPEN_AIR,300,1050,.75F),
        /** A swift past a tower wall, out in the air between the stacks, at either end of the day. */
        KARST_SWIFT("ambient.tower_karst.swift",org.realisticworldgen.fabric.TowerKarstContent.TOWER_KARST_BIOME,
                Cause.OPEN_AIR,420,1400,.8F),
        /** The swell in the notch at a tower's foot: from the water, and up with the weather. */
        KARST_BOOM("ambient.drowned_tower_karst.boom",
                org.realisticworldgen.fabric.TowerKarstContent.DROWNED_TOWER_KARST_BIOME,Cause.OPEN_WATER,260,900,.9F),
        /** R372. Water off a frailejon's wool, from the ground it is standing in, once the rain has filled it. */
        PARAMO_DRIP("ambient.paramo.drip",org.realisticworldgen.fabric.ParamoContent.PARAMO_BIOME,
                Cause.OPEN_AIR,240,820,.7F),
        /** R266. A gust taking the leaves off the poplars: autumn, wind, and the canopy over the player's head. */
        LEAF_FALL("ambient.dappled_forest.fall",net.minecraft.world.level.biome.Biomes.DAPPLED_FOREST,
                Cause.CANOPY,300,1100,.8F);

        final String sound;final ResourceKey<Biome> biome;final Cause cause;
        final int shortest,longest;final float volume;
        Voice(String sound,ResourceKey<Biome> biome,Cause cause,int shortest,int longest,float volume) {
            this.sound=sound;this.biome=biome;this.cause=cause;this.shortest=shortest;this.longest=longest;this.volume=volume;
        }
    }
    /** What a voice needs to find before it will speak.
     *
     *  {@code UNDER_WATER} wants the player IN the water and speaks from the water round them; {@code OPEN_WATER} wants
     *  the surface of it seen from above, which is what a boat between drowned towers is. {@code CANOPY} is the
     *  underside of a wood's leaves over the player's head -- the same probe as {@code ROOF} with a much shorter reach
     *  and a leaf block at the end of it instead of stone. */
    enum Cause {HOT_WATER,OPEN_AIR,NEAR_ROCK,UNDER_WATER,OPEN_WATER,ROOF,CANOPY}

    private final Map<Voice,Long> due=new EnumMap<>(Voice.class);

    @Override public String name() {return "biome voices";}
    @Override public double want(Air.State s) {return 0;}
    @Override public void emit(Air.State s,double share) {}

    @Override public void voice(Air.State s) {
        for(var voice:Voice.values()) {
            long at=due.computeIfAbsent(voice,v->s.time+v.shortest);
            if(s.time<at) continue;
            // Re-arm whether or not it speaks, so a voice whose cause has gone does not retry every tick.
            due.put(voice,s.time+voice.shortest+s.random.nextInt(voice.longest-voice.shortest));
            if(!s.nearby(voice.biome)) continue;
            float chance=likelihood(s,voice);
            if(chance<=0||s.random.nextFloat()>chance) continue;
            var at3=place(s,voice);
            if(at3==null) continue;
            Air.speak(s,voice.sound,at3[0],at3[1],at3[2],voice.volume*volume(s,voice),
                    .92F+s.random.nextFloat()*.16F);
        }
    }

    /** How likely this voice is now: the hour, the weather and the year, as each one answers them. */
    private float likelihood(Air.State s,Voice voice) {
        return switch(voice) {
            // A pool gulps whatever the weather, but rain on the water hides it.
            case GEYSER_GULP->1-s.rain*.6F;
            // Mud is a fluid whose stiffness is its temperature: a cold pot barely moves.
            case MUD_PLOP->(float)Math.clamp(.25+s.temperature,0,1);
            // Dusk, and the half of the year a bird is here for. Nothing calls over a bog in a winter downpour.
            case BOG_BIRD->s.night>.25F&&s.night<.80F&&s.rain<.2F
                    ?Math.max(AirWind.spring(s.season),AirWind.summer(s.season)):0;
            // Ice cracks as it cools, so the night is when it happens.
            case ICE_CRACK->.25F+.75F*s.night;
            // The surge works the holdfasts; the storm is the surge.
            case KELP_CREAK->.3F+.7F*Math.max(s.rain,s.thunder);
            // R383. What shakes grain off a slot's wall is the wind over the top of it, and rain on the rim does the
            // rest -- but never in a downpour, because that is the flood's own warning's moment and this must not be
            // mistaken for it.
            case SLOT_GRAIN->s.rain>.7F?0:(float)Math.clamp(.25+s.wind/AirWind.STORM*.75+s.rain*.4,0,1);
            // A crust lifts when it is growing, which is when the sun is pulling water up through it: midday, dry.
            case SALAR_CRACK->s.rain>.15F?0:.2F+.8F*(1-s.night);
            // A swift hunts the air at either end of the day and sits out the rain, like everything that eats flies.
            case KARST_SWIFT->s.rain>.35F?0:(s.night>.15F&&s.night<.42F||s.night>.72F&&s.night<.95F)?1:.15F;
            // The notch booms on the swell, and the swell is the weather.
            case KARST_BOOM->.35F+.65F*Math.max(s.rain,s.thunder);
            // A rosette sheds what it has caught, so it needs to have caught something: after rain, or in the cloud
            // a paramo sits inside for half the day, and hardly at all in a dry spell.
            case PARAMO_DRIP->(float)Math.clamp(.15+s.rain*.85,0,1);
            // R266. Autumn, and a gust: dry leaves come off in wind and the wood is only dry in the turning half of
            // the year. Out of the wind a poplar wood is one of the quietest places there is.
            case LEAF_FALL->AirWind.autumn(s.season)*(float)Math.clamp(s.wind/AirWind.STORM*1.6,0,1);
            case SALT_RING,TIANKENG_DRIP,VENT_BOOM->1;
        };
    }

    /** How loud, beyond the voice's own level: quiet under a roof for what belongs in the open, and up with the wind for
     *  what the wind drives. */
    private float volume(Air.State s,Voice voice) {
        return switch(voice) {
            case BOG_BIRD->s.skyOpen?1:.35F;
            case KELP_CREAK->(float)Math.clamp(.6+s.wind/AirWind.STORM*.6,.6,1.3);
            // Both of these ARE the wind: the note over a slot and the leaves in a poplar wood get louder with it and
            // are nothing without it.
            case SLOT_GRAIN,LEAF_FALL->(float)Math.clamp(.5+s.wind/AirWind.STORM*.7,.5,1.35);
            case KARST_BOOM->(float)Math.clamp(.7+Math.max(s.rain,s.thunder)*.5,.7,1.25);
            default->1;
        };
    }

    /** Where the thing making this sound is, or null if it is not within reach. A handful of probes, and only at the
     *  moment a voice is due -- once every few hundred ticks -- so the cost of all of this is nothing. */
    private double[] place(Air.State s,Voice voice) {
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            switch(voice.cause) {
                case HOT_WATER->{
                    int top=s.top(x,z);                              // R399: past the canopy
                    if(!s.level.getBiome(pos.set(x,top,z)).is(voice.biome)) continue;
                    var state=s.level.getBlockState(pos.set(x,top,z));
                    boolean pool=state.getFluidState().is(FluidTags.WATER)||state.is(net.minecraft.world.level.block.Blocks.MUD);
                    if(pool) return new double[]{x+.5,top+1.0,z+.5};
                }
                case OPEN_AIR->{
                    // Not on anything: a bird is out over the bog, well off, and high enough to be over the sedge -- and
                    // over the trees, if there are any, which is why this one keeps the canopy in the read (R399).
                    int top=org.realisticworldgen.fabric.Heights.free(s.level,Heightmap.Types.MOTION_BLOCKING,x,z);
                    if(!s.level.getBiome(pos.set(x,top,z)).is(voice.biome)) continue;
                    if(Math.abs(x-px)<12&&Math.abs(z-pz)<12) continue;
                    return new double[]{x+.5,top+2.5+random.nextDouble()*4,z+.5};
                }
                case NEAR_ROCK->{
                    int y=py+random.nextInt(9)-4;
                    if(!s.level.getBiome(pos.set(x,y,z)).is(voice.biome)) continue;
                    if(s.level.getBlockState(pos.set(x,y,z)).isAir()) continue;
                    return new double[]{x+.5,y+.5,z+.5};
                }
                case UNDER_WATER->{
                    if(!s.player.isUnderWater()) return null;
                    int y=py+random.nextInt(11)-5;
                    if(!s.level.getBiome(pos.set(x,y,z)).is(voice.biome)) continue;
                    if(!s.level.getFluidState(pos.set(x,y,z)).is(FluidTags.WATER)) continue;
                    return new double[]{x+.5,y+.5,z+.5};
                }
                case OPEN_WATER->{
                    // The surface, seen from above it: a player in a boat between the towers, not a diver. The notch
                    // is AT the waterline, so the sound is put on the surface and not in the depths.
                    double surface=s.waterSurface(x,z);
                    if(surface==Air.DRY) continue;
                    if(!s.level.getBiome(pos.set(x,(int)surface,z)).is(voice.biome)) continue;
                    if(Math.abs(x-px)<5&&Math.abs(z-pz)<5) continue;
                    return new double[]{x+.5,surface,z+.5};
                }
                case ROOF->{
                    // The drip comes off the roof over the player, which is what makes a tiankeng's drip arrive from
                    // above rather than from the side.
                    for(int up=2;up<48;up++) {
                        if(s.level.getBlockState(pos.set(x,py+up,z)).isAir()) continue;
                        if(!s.level.getBiome(pos.set(x,py+up,z)).is(voice.biome)) break;
                        return new double[]{x+.5,py+up-.5,z+.5};
                    }
                }
                case CANOPY->{
                    // Leaves over the player's head, and only leaves: a poplar's own crown. R399's fault in reverse --
                    // the rest of this lane has to read PAST the canopy, and this one voice is the canopy.
                    for(int up=2;up<26;up++) {
                        var state=s.level.getBlockState(pos.set(x,py+up,z));
                        if(state.isAir()) continue;
                        if(!state.is(net.minecraft.tags.BlockTags.LEAVES)) break;
                        if(!s.level.getBiome(pos.set(x,py+up,z)).is(voice.biome)) break;
                        return new double[]{x+.5,py+up+.5,z+.5};
                    }
                }
            }
        }
        return null;
    }
}
