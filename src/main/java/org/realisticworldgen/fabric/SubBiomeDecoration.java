package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.PotentSulfurState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.*;
import java.util.List;

/** Chunk-local accents after vanilla features. All writes stay inside the owning chunk. */
final class SubBiomeDecoration {
    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome> SALT_FLATS=
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"salt_flats"));
    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome> SODA_LAKES=WorldgenContent.SODA_LAKES_BIOME;
    /** R229. The hot soda lakes' biome: the same lake and shore as {@link #SODA_LAKES}, split by SodaLakes.hot. */
    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome> NATRON_LAKES=WorldgenContent.NATRON_LAKES_BIOME;
    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome> SABKHA=
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"sabkha"));
    private SubBiomeDecoration() {}

    /** A desert village's adapted start includes a rectangular halo and the empty space
     *  between its pieces. Keep all actual house, foundation and path columns protected. */
    record VillageMargin(List<BoundingBox> pieces,List<BoundingBox> others) {
        // The vanilla streets leave large air margins around sandstone and terracotta.
        // Only their exposed grass may take the flat's skin. Keep unknown templates fully protected.
        static boolean street(StructurePoolElement element) {
            if(!(element instanceof LegacySinglePoolElement single)
                    ||single.getProjection()!=StructureTemplatePool.Projection.TERRAIN_MATCHING) return false;
            var id=single.getTemplateLocation();
            if(id==null||!id.getNamespace().equals("minecraft")) return false;
            return switch(id.getPath()) {
                case "village/desert/streets/straight_01","village/desert/streets/straight_02",
                     "village/desert/streets/corner_01","village/desert/streets/corner_02",
                     "village/desert/streets/crossroad_01","village/desert/streets/crossroad_02",
                     "village/desert/streets/crossroad_03","village/desert/streets/turn_01",
                     "village/desert/streets/square_01","village/desert/streets/square_02" -> true;
                default -> false;
            };
        }

        // Legacy pieces ignore template air. A full rectangular guard left turf inside
        // the cactus court and at two sandy entrances. Dots are empty for the full
        // height of the template. Check the loaded template before opening any column.
        enum Yard {
            COURT(5,274,"########","########","########","#...####","#.#.####","#...####","########"),
            DOOR(6,180,".#####",".#####","######",".#####",".#####"),
            SMITH(7,342,"..#####","#######","#######","#######","#######","#######","..#####");

            private final int height,count;
            private final String[] rows;
            Yard(int height,int count,String... rows) {this.height=height;this.count=count;this.rows=rows;}

            static Yard of(StructurePoolElement element) {
                if(!(element instanceof LegacySinglePoolElement single)
                        ||single.getProjection()!=StructureTemplatePool.Projection.RIGID) return null;
                var id=single.getTemplateLocation();
                if(id==null||!id.getNamespace().equals("minecraft")) return null;
                return switch(id.getPath()) {
                    case "village/desert/houses/desert_small_house_7" -> COURT;
                    case "village/desert/houses/desert_small_house_1" -> DOOR;
                    case "village/desert/houses/desert_armorer_1" -> SMITH;
                    default -> null;
                };
            }

            boolean protect(List<BoundingBox> pieces,StructureTemplate template,BlockPos origin,Rotation rotation,BoundingBox box) {
                var size=template.getSize();
                int width=rows[0].length();
                if(size.getX()!=width||size.getY()!=height||size.getZ()!=rows.length
                        ||!box.equals(template.getBoundingBox(origin,rotation,BlockPos.ZERO,Mirror.NONE))) return false;
                var data=template.save(new CompoundTag());
                var blocks=data.getListOrEmpty("blocks");
                if(blocks.size()!=count||!data.getListOrEmpty("entities").isEmpty()||data.contains("palettes")) return false;
                var palette=data.getListOrEmpty("palette");
                int air=-1;
                for(int i=0;i<palette.size();i++)
                    if(palette.getCompoundOrEmpty(i).getStringOr("id","").equals("minecraft:air")) air=i;
                if(air<0) return false;
                for(int i=0;i<count;i++) {
                    var entry=blocks.getCompoundOrEmpty(i);
                    var pos=entry.getListOrEmpty("pos");
                    int x=pos.getIntOr(0,-1),z=pos.getIntOr(2,-1);
                    if(x<0||x>=width||z<0||z>=rows.length) return false;
                    if(rows[z].charAt(x)=='.'&&(entry.getIntOr("state",-1)!=air||entry.contains("nbt"))) return false;
                }
                // Merge identical rows, keeping all solid columns and their foundations protected.
                for(int z=0;z<rows.length;) {
                    String row=rows[z];
                    int end=z+1;
                    while(end<rows.length&&rows[end].equals(row)) end++;
                    for(int x=row.indexOf('#');x>=0;) {
                        int stop=row.indexOf('.',x);
                        if(stop<0) stop=width;
                        pieces.add(BoundingBox.fromCorners(origin.offset(new BlockPos(x,0,z).rotate(rotation)),
                                origin.offset(new BlockPos(stop-1,height-1,end-1).rotate(rotation))));
                        x=row.indexOf('#',stop);
                    }
                    z=end;
                }
                return true;
            }
        }

        // desert_farm_2 is T-shaped. Its empty back corners trapped two 2x3 turf rectangles
        // on the salt pan. Check the actual template once per intersecting chunk, never per column.
        static boolean farm(StructurePoolElement element) {
            if(!(element instanceof LegacySinglePoolElement single)
                    ||single.getProjection()!=StructureTemplatePool.Projection.RIGID) return false;
            var id=single.getTemplateLocation();
            return id!=null&&id.getNamespace().equals("minecraft")
                    &&id.getPath().equals("village/desert/houses/desert_farm_2");
        }

        static boolean protectFarm(List<BoundingBox> pieces,StructureTemplate template,BlockPos origin,
                                   Rotation rotation,BoundingBox box) {
            var size=template.getSize();
            if(size.getX()!=7||size.getY()!=7||size.getZ()!=10
                    ||!box.equals(template.getBoundingBox(origin,rotation,BlockPos.ZERO,Mirror.NONE))) return false;
            // Keep the original full box for overrides that use either corner, even above the soil.
            var data=template.save(new CompoundTag());
            var blocks=data.getListOrEmpty("blocks");
            if(blocks.size()!=90||!data.getListOrEmpty("entities").isEmpty()||data.contains("palettes")) return false;
            for(int i=0;i<blocks.size();i++) {
                var pos=blocks.getCompoundOrEmpty(i).getListOrEmpty("pos");
                int x=pos.getIntOr(0,-1),z=pos.getIntOr(2,-1);
                if(x<0||x>6||z<0||z>9||z>=7&&(x<2||x>4)) return false;
            }
            pieces.add(BoundingBox.fromCorners(origin,origin.offset(new BlockPos(6,6,6).rotate(rotation))));
            pieces.add(BoundingBox.fromCorners(origin.offset(new BlockPos(2,0,7).rotate(rotation)),
                    origin.offset(new BlockPos(4,6,9).rotate(rotation))));
            return true;
        }


        // Even a single tuft used to leave a square of turf in an otherwise sandy village gap.
        // Only clear short grass once the flat's skin was accepted. Leave other cover alone.
        static void skin(WorldGenLevel level,BlockPos base,BlockState top) {
            var above=base.above();
            var cover=level.getBlockState(above);
            if(!cover.isAir()&&(!cover.is(Blocks.SHORT_GRASS)||cover.is(EruptionWritesLevel.PLAYER_BUILT))) return;
            if(level.setBlock(base,top,2)&&!cover.isAir()) SurfacePlants.clear(level,above,cover);
        }

        // The village halo stops a crack, but the two-deep cut just outside it can expose
        // a straight stripe of raw shale under the one-layer village skin. Only inspect
        // the outermost cells of the halo, well clear of real pieces (including roads).
        static void collect(List<CrackWall> walls,BlockPos base,BoundingBox box,List<StructurePiece> pieces) {
            int x=base.getX(),z=base.getZ();
            if(!box.isInside(base)||x!=box.minX()&&x!=box.maxX()&&z!=box.minZ()&&z!=box.maxZ()) return;
            for(var piece:pieces) if(piece.getBoundingBox().intersects(x-2,z-2,x+2,z+2)) return;
            for(var d:Direction.Plane.HORIZONTAL) {
                var out=base.relative(d);
                if(!box.isInside(out)) walls.add(new CrackWall(base,out));
            }
        }

        record CrackWall(BlockPos base,BlockPos outside) {
            // Wait for the pass to finish so east and south cuts are visible too. Across a
            // chunk border consult only the model, never a neighbour's decoration state.
            void line(WorldGenLevel level,BlockState crust,Block shale,java.util.function.Predicate<BlockPos> cut) {
                var wall=base.below();
                if(level.getBlockState(base)!=crust) return;
                var rock=level.getBlockState(wall);
                if(!rock.is(shale)||rock.hasBlockEntity()||!rock.getFluidState().isEmpty()
                        ||rock.is(EruptionWritesLevel.PLAYER_BUILT)) return;
                if((base.getX()>>4)==(outside.getX()>>4)&&(base.getZ()>>4)==(outside.getZ()>>4)) {
                    if(!level.getBlockState(outside.below()).isAir()
                            ||!level.getBlockState(outside.below(2)).is(Blocks.MUD)) return;
                } else if(!cut.test(outside)) return;
                level.setBlock(wall,crust,2);
            }

            static boolean planned(PlanetModel model,BlockPos outside) {
                int x=outside.getX(),z=outside.getZ();
                var s=model.column(x,z);
                if(s.top(model.config.seaLevel())!=outside.getY()||!GroundCover.sabkhaFringe(s)
                        ||!SubBiomes.sabkha(model,s,x,z)) return false;
                var g=Sabkhas.of(model).ground(s,x,z);
                return g.feature()==Sabkhas.Feature.CRACK&&g.layers()==2;
            }
        }

        boolean open(BoundingBox column,BlockState surface) {
            if(!surface.is(Blocks.GRASS_BLOCK)) return false;
            int x=column.minX(),z=column.minZ();
            for(var piece:pieces) if(piece.intersects(x,z,x,z)) return false;
            for(var other:others) if(other.intersects(column)) return false;
            return true;
        }
    }

    private static VillageMargin villageMargin(WorldGenLevel level,ChunkAccess chunk,List<StructureStart> starts) {
        if(starts.isEmpty()) return null;
        var registry=level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
        var desert=registry.get(BuiltinStructures.VILLAGE_DESERT);
        if(desert.isEmpty()||starts.stream().noneMatch(s->s.getStructure()==desert.get().value())) return null;
        var pieces=new java.util.ArrayList<BoundingBox>();
        var others=new java.util.ArrayList<BoundingBox>();
        for(var start:starts) {
            if(start.getStructure()==desert.get().value()) {
                for(var piece:start.getPieces()) {
                    if(piece instanceof PoolElementStructurePiece pool) {
                        if(VillageMargin.street(pool.getElement())) continue;
                        var yard=VillageMargin.Yard.of(pool.getElement());
                        if((yard!=null||VillageMargin.farm(pool.getElement()))&&piece.getBoundingBox().intersects(
                                chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ(),
                                chunk.getPos().getMaxBlockX(),chunk.getPos().getMaxBlockZ())) {
                            var id=((LegacySinglePoolElement)pool.getElement()).getTemplateLocation();
                            var template=level.getLevel().getStructureTemplateManager().get(id);
                            if(template.isPresent()) {
                                var origin=pool.getPosition();
                                var rotation=pool.getRotation();
                                var box=piece.getBoundingBox();
                                if(yard!=null?yard.protect(pieces,template.get(),origin,rotation,box)
                                        :VillageMargin.protectFarm(pieces,template.get(),origin,rotation,box)) continue;
                            }
                        }
                    }
                    pieces.add(piece.getBoundingBox());
                }
            } else others.add(start.getBoundingBox());
        }
        return new VillageMargin(pieces,others);
    }

    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures) {
        // ChunkStatusTasks already supplies a manager bound to this generation region.
        var starts=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),structure->true).stream()
                .filter(start->!start.getPieces().isEmpty()).toList();
        var protectedBoxes=starts.stream().map(StructureStart::getBoundingBox).toList();
        var village=villageMargin(level,chunk,starts);
        var walls=village==null?null:new java.util.ArrayList<VillageMargin.CrackWall>();
        int sea=model.config.seaLevel();
        var terraces=TravertineTerraces.of(model);
        var springs=HotSprings.of(model);
        var springClaims=springColumns(springs,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
        var basins=GeyserBasins.of(model);
        TufaTowers bedTowers=null;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=chunk.getPos().getMinBlockX()+x,bz=chunk.getPos().getMinBlockZ()+z;
            var s=model.column(bx,bz);
            // R206. A travertine apron's column is built whole by its own pass below, from the model's ground up.
            var apron=terraces.nearest(bx,bz);
            if(apron!=null&&terraces.claims(apron,s,bx,bz)) continue;
            // R231. A hot spring cluster's column is built whole by its own pass below, from the model's ground up.
            if(springClaims!=null&&springClaims[z*16+x]!=null) continue;
            // R222. A geyser basin's floor is built whole by its own pass below, for the same reason.
            var basin=basins.nearest(bx,bz);
            if(basin!=null&&basins.claims(basin,bx,bz)) continue;
            int y=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            if(y<=level.getMinY()+6||y>=level.getMaxY()-6) continue;
            var base=new BlockPos(bx,y,bz);
            if(!protectedBoxes.isEmpty()) {
                var column=new BoundingBox(bx,y-3,bz,bx,y+5,bz);
                if(protectedBoxes.stream().anyMatch(box->box.intersects(column))) {
                    if(village!=null&&village.open(column,chunk.getBlockState(base))
                            &&(SubBiomes.sabkha(model,s,bx,bz)||GroundCover.sabkhaFringe(s)&&chunk.getBiome(bx,y,bz).is(SABKHA))) {
                        // Only the exposed skin. Never excavate a crack, raise a dune, or touch a foundation.
                        var ground=Sabkhas.of(model).ground(s,bx,bz);
                        var sand=WorldgenContent.sand(GroundCover.sand(Sands.of(model),sea,bx,bz,s)).defaultBlockState();
                        var skin=sabkhaSkin(ground,sand);
                        VillageMargin.skin(level,base,skin);
                        if(skin.is(WorldgenContent.DRIED_MUD)) {
                            for(var start:starts) VillageMargin.collect(walls,base,start.getBoundingBox(),start.getPieces());
                        }
                    }
                    continue;
                }
            }
            // Heightmaps can include trees and features. Only explicit natural substrates may be repainted.
            var substrate=level.getBlockState(base);
            if(!natural(substrate)) {
                // Only the exposed tidal skin. Do not make packed mud a general decoration substrate.
                if(GroundCover.tidalSilt(model,s,bx,y,bz,substrate)&&!substrate.is(EruptionWritesLevel.PLAYER_BUILT)) {
                    var cover=level.getBlockState(base.above());
                    if(cover.isAir()||cover.is(Blocks.WATER)) set(level,base,Blocks.MUD.defaultBlockState());
                }
                // R230. A lake's own fine sediment is not repainted, but salt settles on it as on any bed.
                if(Double.isFinite(s.water())&&lakeSediment(substrate)) drift(level,base,SodaDressing.drift(model,s,bx,bz));
                continue;
            }
            double roll=SubBiomes.roll(model.seed,bx,bz,0x624DB913L);
            // R229. A soda lake's own ground first: its cone islands, then its shore. The salt flat gives way to both,
            // by the same rule the biome source applies (SubBiomes.saltFlat with a position). Each is painted where its
            // rule holds OR the zoomed biome says soda lake, for the reason the salt flat's comment below gives; where
            // only the biome holds, the ground gets the shore's floor, since that is the band the biome was placed on.
            var soda=SodaLakes.of(model);var sulfurFlats=SulfurFlats.of(model);
            double onCone=soda.cone(bx,bz);
            SodaShore.Place shore=onCone<=SodaLakes.CONE_ROCK?null:soda.shore().at(s,bx,bz);
            boolean flat=shore==null&&onCone>SodaLakes.CONE_ROCK&&SubBiomes.saltFlat(s,sea);
            // R205. A sulfur field takes the salt flat's ground inside its outline, by the rule the biome source applies.
            var field=flat?sulfurFlats.nearest(bx,bz):null;
            double fieldT=field==null?Double.POSITIVE_INFINITY:SulfurFlats.t(field,bx,bz);
            boolean sulfur=fieldT<=1;
            if(sulfur) flat=false;
            // Read only where no rule has claimed the column, which is where the salt flat test always read it.
            var biome=shore==null&&!flat&&!sulfur&&onCone>SodaLakes.CONE_ROCK?level.getBiome(base):null;
            if(roll<.31&&SubBiomes.sulfurRiver(s,sea)&&SubBiomes.patch(model.seed,bx,bz,0x91EE37L,64)>.05
                    &&hasSulfurCave(level,base)) {
                river(level,base,roll,model.seed);
            } else if(onCone<=SodaLakes.CONE_ROCK) {
                cone(level,base,onCone,model.seed,bx,bz);
            } else if(shore!=null||biome!=null&&!Double.isFinite(s.water())&&WorldgenContent.sodaLakeBiome(biome)) {
                var floor=shore==null?SodaDressing.Floor.LAKEBED:SodaDressing.floor(model,shore,bx,bz);
                shore(level,base,shore,floor,shore==null?SodaDressing.Plant.NONE:SodaDressing.plant(model,shore,floor,bx,bz),
                        s.sediment(),model.seed,bx,bz);
            } else if(sulfur||biome!=null&&!Double.isFinite(s.water())&&biome.is(WorldgenContent.SULFUR_FLATS_BIOME)) {
                // Painted where the rule or the zoomed biome holds, for the salt flat's reason; where only the biome holds the
                // column is the zoom's edge and takes the field's margin floor, with no pool, terrace or chimney.
                if(!sulfur) {field=sulfurFlats.nearest(bx,bz);fieldT=field==null?1:Math.max(1,SulfurFlats.t(field,bx,bz));}
                sulfur(level,base,model,field,fieldT,sulfur,bx,bz);
            } else if(GroundCover.saltFlatCrust(s,flat,biome!=null&&biome.is(SALT_FLATS))) {
                // Either test alone left grass: the biome is zoomed between quarts, so its edge and the rule's edge
                // never coincide, and every column where one held and the other did not kept a grassland's soil.
                crust(level,base,model.seed,bx,bz);
                double patch=SubBiomes.patch(model.seed,bx,bz,0x5A17L,19);
                if(flat&&patch>-.2&&roll<.65&&level.getBlockState(base.above()).isAir()) {
                    int layers=Math.clamp(1+(int)((patch+.2)*4+roll*2),1,5);
                    var salt=WorldgenContent.SALT_PILE.defaultBlockState().setValue(SnowLayerBlock.LAYERS,layers);
                    if(salt.canSurvive(level,base.above())) set(level,base.above(),salt);
                }
            } else if(SubBiomes.sabkha(model,s,bx,bz)||biome!=null&&biome.is(SABKHA)&&GroundCover.sabkhaFringe(s)) {
                // R204. Keep the dry zoom fringe ahead of the volcanic shore. A label alone
                // cannot establish that a flooded bed is connected to the open sea.
                sabkha(level,base,Sabkhas.of(model).ground(s,bx,bz),WorldgenContent.sand(GroundCover.sand(Sands.of(model),sea,bx,bz,s)).defaultBlockState(),model.seed,bx,bz);
            } else if(biome!=null&&!Double.isFinite(s.water())&&biome.is(WorldgenContent.HOT_SPRINGS_BIOME)) {
                // R231. Where only the zoomed biome holds, the rule's own columns being built by the pass below: the zoom's
                // edge, whose plants are cleared so the warm ground does not end in a line of grass against bare earth.
                springSkin(level,base,model.seed,bx,bz);
            } else if(biome!=null&&!Double.isFinite(s.water())&&biome.is(WorldgenContent.TRAVERTINE_TERRACES_BIOME)) {
                // R206. Where only the zoomed biome holds, the rule's own columns being built by the pass below: the zoom's
                // edge, a skin of old deposit on the ground rather than the hillside's grass.
                travertineSkin(level,base,model.seed,bx,bz);
            } else if(biome!=null&&!Double.isFinite(s.water())&&biome.is(GeyserContent.GEYSER_BASINS_BIOME)) {
                // R222. Where only the zoomed biome holds, the rule's own columns being built by the pass below: the zoom's
                // edge, the same ragged skin of old sinter the outline gives out in rather than the country's grass.
                GeyserBasinDecoration.skin(level,model,bx,y,bz);
            } else if(SubBiomes.volcanicShore(s,Shores.sediment(model,bx,bz,s),sea)
                    &&(Double.isFinite(s.water())||GroundCover.shore(biome))) {
                // R227. On dry ground only where the zoomed biome IS the stony shore the surface pass laid that basalt
                // for: the height band alone reaches every low plain behind a volcanic coast, and repainted black rock
                // into the grass-less gaps of a snowy plain a hundred blocks from the sea.
                double patch=SubBiomes.patch(model.seed,bx,bz,0xB1AC5L,90);
                // VO-16b. Two rocks in wide patches, not three in speckle.
                set(level,base,(patch>0?Blocks.BLACKSTONE:Blocks.BASALT).defaultBlockState());
            }
            // The abyssal vent patches used to be painted here: sulfur, cinnabar and magma crusts and two-to-four-block basalt
            // chimneys under a noise field over every ridge column deeper than 35 blocks. R216 replaced them with the vent fields
            // sited on the spreading axis (HydrothermalVents, built by the generator after the surface pass): one vent system.
            // The ashen barrens used to be painted here: tuff, basalt, sulfur and bare magma over every column of a
            // 37-block noise pocket on VOLCANIC or CINNABAR provinces. Reported from play as random patches on the
            // surface, and rightly: the province covers most crust with continental < .3, the pockets are noise with no
            // vent in them, and they only became visible when natural() began to accept #grass_blocks, before which the
            // pass skipped every grassy column of a pocket. Withdrawn until hot ground is tied to the vents that heat it;
            // the fumarole springs below and the crust over real voids (PlanetChunkGenerator.placeSulfurCrust) remain.
            // R230. Salt drifts on a hot soda lake's deep bed, after the bed's own rock (a cone's drowned skirt included).
            if(Double.isFinite(s.water())) {
                drift(level,base,SodaDressing.drift(model,s,bx,bz));
                // R229 and R230. Springs through the bare bed, and a few bones lying on it.
                if(bedTowers==null) bedTowers=new TufaTowers(model);
                switch(SodaDressing.bed(model,bedTowers,s,bx,bz)) {
                    case VENT -> {
                        // A running spring keeps its throat open through a drift, as at a tower's foot.
                        for(var up=base.above();level.getBlockState(up).is(WorldgenContent.SALT_PILE);up=up.above())
                            set(level,up,Blocks.WATER.defaultBlockState());
                        if(level.getFluidState(base.above()).isSourceOfType(Fluids.WATER)) set(level,base,WorldgenContent.TUFA_VENT.defaultBlockState());
                    }
                    case BONE -> {
                        var above=base.above();
                        if(level.getFluidState(above).isSourceOfType(Fluids.WATER)&&!level.getBlockState(above).is(WorldgenContent.SALT_PILE)) {
                            var axis=Direction.Axis.values()[(int)(SubBiomes.roll(model.seed,bx,bz,0xA715L)*3)];
                            set(level,above,Blocks.BONE_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis));
                        }
                    }
                    case NONE -> {}
                }
            }
        }
        if(walls!=null&&!walls.isEmpty()) {
            var shale=RockContent.rock(RockFamily.SHALE);
            var crust=WorldgenContent.DRIED_MUD.defaultBlockState();
            for(var wall:walls) wall.line(level,crust,shale,outside->VillageMargin.CrackWall.planned(model,outside));
        }
        // R297. The white a seabird cliff is caked in. Its own pass rather than a branch of the chain above, because
        // it is the only thing here that paints a FACE rather than a ground: every other rule decides what the top
        // block of a column is, and this one runs down the side of one.
        seabirdCliffs(level,chunk,model,protectedBoxes);
        quicksand(level,chunk,model,protectedBoxes);
        RiverMarginDecoration.place(level,chunk,model,protectedBoxes);
        spring(level,chunk,model,protectedBoxes);
        tufa(level,chunk,model,protectedBoxes);
        travertine(level,chunk,model,structures,protectedBoxes);
        if(springClaims!=null) hotSprings(level,chunk,structures,springs,springClaims);
        // R222. And the geyser basins' sinter floor, its cones, vents, pools and bands.
        GeyserBasinDecoration.place(level,chunk,model,structures,protectedBoxes);
    }

    /** R297. GUANO ON A SEABIRD CLIFF: the white below the ledges, and the fertiliser a player comes to gather.
     *
     *  R297 asks for a cliff that is "white with guano" below crowded ledges, and the two things that make it read
     *  are both refusals:
     *  <ul>
     *  <li>ONLY ON AN EXPOSED FACE. Guano is on the OUTSIDE of a cliff. A column is painted only where the rock has
     *      air beside it, so the inside of the hill is untouched and a player who tunnels in finds stone.</li>
     *  <li>IN STREAKS, NOT A COAT. {@link SeabirdCliffs#guano} is a vertical streak field -- narrow runs under where
     *      birds actually sit, fading with every block they fall and stopping at the waterline where the sea washes
     *      the foot clean. A cliff painted evenly white reads as a cliff somebody painted.</li>
     *  </ul>
     *
     *  Chunk-local like everything else in this pass: only the column at (bx, bz) is written, and only downward from
     *  its own top, so two chunks either side of a seam build the same face from the same model without seeing each
     *  other. */
    static void seabirdCliffs(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,List<BoundingBox> protectedBoxes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        int sea=model.config.seaLevel();
        var cursor=new BlockPos.MutableBlockPos();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            // The cheap gate first and by a long way: the colony rule is a handful of column reads and everything
            // below it is a walk down a face, so a chunk with no cliff in it costs two hundred and fifty-six of those
            // and nothing else at all.
            if(!SeabirdCliffs.colony(model,bx,bz)) continue;
            int ledge=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            if(ledge<=sea+SeabirdCliffs.LEAST) continue;
            for(int y=ledge;y>Math.max(sea,ledge-SeabirdCliffs.RUN-SeabirdCliffs.UNDER);y--) {
                double white=SeabirdCliffs.guano(model,bx,bz,ledge,y);
                if(white<=0) continue;
                cursor.set(bx,y,bz);
                if(protectedBoxes.stream().anyMatch(box->box.isInside(cursor))) continue;
                if(!rock(level.getBlockState(cursor))) continue;
                // ON THE OUTSIDE ONLY. Guano is weather, and weather does not reach into a hill.
                if(!exposed(level,cursor)) continue;
                // The streak's own strength is the CHANCE this block is caked rather than a shade of paint on it:
                // the block is one thing or the other, so the fade has to be in how many of them there are.
                if(SubBiomes.roll(model.seed,bx*31+y,bz,0x9A7E017AL)>white) continue;
                set(level,cursor.immutable(),WorldgenContent.GUANO.defaultBlockState());
            }
        }
    }
    /** Whether a block has open air beside it: the test for being on the outside of a cliff rather than inside it. */
    private static boolean exposed(WorldGenLevel level,BlockPos at) {
        for(var side:Direction.Plane.HORIZONTAL) {
            var beside=at.relative(side);
            if(sideAvailable(level,at,beside)&&level.getBlockState(beside).isAir()) return true;
        }
        return false;
    }
    /** Bare rock a cliff is actually made of. Soil, sand and ore are left alone: guano cakes a rock face. */
    private static boolean rock(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.GRANITE)||state.is(Blocks.DIORITE)
                ||state.is(Blocks.ANDESITE)||state.is(Blocks.CALCITE)||state.is(Blocks.TUFF)
                ||state.is(Blocks.BASALT)||state.is(Blocks.SMOOTH_BASALT)||state.is(Blocks.COBBLESTONE);
    }

    /** Both decoration passes use the same model claims. HotSprings.nearest tests the integer
     *  coordinates against these inclusive group bounds. Off-site chunks need no column probes
     *  or array, and overlapping groups still use the model's own distance and tie rules. */
    static HotSprings.Group[] springColumns(HotSprings springs,int minX,int minZ) {
        if(!springs.mayClaimChunk(minX,minZ)) return null;
        int x0=minX+16,z0=minZ+16,x1=minX-1,z1=minZ-1;
        for(var g:springs.groups()) {
            if(g.maxX()<minX||g.minX()>minX+15||g.maxZ()<minZ||g.minZ()>minZ+15) continue;
            x0=Math.min(x0,(int)Math.ceil(g.minX()));
            x1=Math.max(x1,(int)Math.floor(g.maxX()));
            z0=Math.min(z0,(int)Math.ceil(g.minZ()));
            z1=Math.max(z1,(int)Math.floor(g.maxZ()));
        }
        HotSprings.Group[] claims=null;
        for(int z=Math.max(minZ,z0);z<=Math.min(minZ+15,z1);z++) {
            for(int x=Math.max(minX,x0);x<=Math.min(minX+15,x1);x++) {
                var g=springs.nearest(x,z);
                if(g==null||!springs.claims(g,x,z)) continue;
                if(claims==null) claims=new HotSprings.Group[256];
                claims[(z-minZ)*16+x-minX]=g;
            }
        }
        return claims;
    }

    /** R231. A hot spring cluster over this chunk's share of it. Every block is decided by {@link HotSprings} from the model,
     *  so a column across a chunk seam is built to the same plan whichever chunk decorates first, and a pool laid in one chunk
     *  is held by a rim its neighbour raises. Nothing is written inside a structure or over a hole a carver opened. */
    private static void hotSprings(WorldGenLevel level,ChunkAccess chunk,StructureManager structures,
                                   HotSprings springs,HotSprings.Group[] claims) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        // A structure's PIECES, not its start's box. A village's start box is the rectangle round every house and street
        // it has, and a cluster beside one lay inside it and was built only where the box happened to end: on SMALL at
        // seed 847 the cluster at [580, 170] had 83 of its 161 pool columns left as grass and dirt, its pools cut off
        // square at the box's edge. The pieces are the houses and the streets themselves, and the pools lie round them.
        // Read through StructureReach: a neighbour's reference may name a start the region cannot hand out.
        var boxes=StructureReach.boxesAround(level,chunk,structures,true,true);
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var g=claims[z*16+x];
            if(g!=null) springColumn(level,springs,g,bx,bz,boxes);
        }
    }
    /** One cluster column. A pool is cut from its bed up to its surface and filled with still water, its bed lined with the
     *  spring's own deposit or the mat that grows on it; a rim is raised from the ground to its lip in deposit; the sinter
     *  apron and the warm ground take their top block; and plants and snow are cleared off all of it, which is what keeps a
     *  spring's ground bare in cold country. A pool's water is held by construction: the rule raises every column round it
     *  that stands under its surface, so a neighbour is either water of the same pool, ground already at that surface, or a
     *  rim its own chunk raises to it. */
    static void springColumn(WorldGenLevel level,HotSprings springs,HotSprings.Group g,int x,int z,List<BoundingBox> boxes) {
        int ground=springs.ground(g,x,z),top=springs.top(g,x,z),bed=springs.bed(g,x,z);
        var kind=springs.kind(g,x,z);
        int low=Math.min(ground,Math.min(bed,top));
        if(!springBuildable(level,boxes,x,low,Math.max(ground,top),z)) return;
        var floor=block(springs.floor(g,x,z));
        var deposit=WorldgenContent.TRAVERTINE.defaultBlockState();
        switch(kind) {
            case WATER,VENT->{
                // Under the bed: the basin's lining, so a pool cut into soil stands on the spring's deposit and never on
                // loose dirt that would slump into it.
                for(int d=1;d<=2;d++) {
                    var below=new BlockPos(x,bed-d,z);
                    var state=level.getBlockState(below);
                    if(!soil(state)||state.hasBlockEntity()||state.is(EruptionWritesLevel.PLAYER_BUILT)) break;
                    set(level,below,deposit);
                }
                // Water only where this column's four sides will really hold it. The rule guarantees every one of them is
                // water of the same pool or stands at the surface, but a structure or a carver's hole can stop a neighbour
                // being built; where that happens the column is filled with deposit to the water's own level instead, so it
                // is an island in the pool and never a hole in its side.
                boolean held=springHeld(level,springs,g,boxes,x,z,top,bed);
                for(int y=Math.min(ground,bed);y<=top;y++)
                    set(level,new BlockPos(x,y,z),!held?deposit:y>bed?Blocks.WATER.defaultBlockState():y==bed?floor:deposit);
                for(int y=top+1;y<=Math.max(top,ground);y++) set(level,new BlockPos(x,y,z),Blocks.AIR.defaultBlockState());
                // The model's ground is the density's top block on all but a few columns, where the four-block interpolation
                // leaves the real surface a block or two higher: that ground would roof the pool. Open it, up to air.
                if(held) for(int y=Math.max(top,ground)+1;y<=Math.max(top,ground)+2;y++) {
                    var lid=new BlockPos(x,y,z);var state=level.getBlockState(lid);
                    if(state.isAir()||!natural(state)||state.is(EruptionWritesLevel.PLAYER_BUILT)) break;
                    set(level,lid,Blocks.AIR.defaultBlockState());
                }
            }
            case RIM->{
                for(int d=1;d<=2;d++) {
                    var below=new BlockPos(x,ground-d,z);
                    var state=level.getBlockState(below);
                    if(!soil(state)||state.hasBlockEntity()||state.is(EruptionWritesLevel.PLAYER_BUILT)) break;
                    set(level,below,deposit);
                }
                for(int y=ground;y<=top;y++) set(level,new BlockPos(x,y,z),y==top?floor:deposit);
            }
            case SINTER,SCALD->{
                // A null floor is the ground's own cover, left alone: the warm ground is bare in patches, not a painted disc.
                if(floor==null) break;
                var base=new BlockPos(x,ground,z);
                if(!natural(level.getBlockState(base))||!level.getFluidState(base.above()).isEmpty()) break;
                set(level,base,floor);
            }
            case NONE->{}
        }
        var above=new BlockPos(x,Math.max(top,ground)+1,z);
        var cover=level.getBlockState(above);
        if(SurfacePlants.springDryCover(level,above,cover)) return;
        if(!cover.getFluidState().isEmpty()||!cover.isAir()&&!springMaterial(cover)&&!SurfacePlants.flower(cover)) return;
        clearPlants(level,above,cover);
        if(level.getBlockState(above).is(Blocks.SNOW)) set(level,above,Blocks.AIR.defaultBlockState());
        // R231, R222. THE RARE GEYSER: in about one cluster in fourteen, one column of the dry deposit carries a small
        // geyserite cone with R222's own orifice in its crest, four blocks clear of any water a player could bathe in.
        // One block and a mound of sinter under it; nothing else about the cluster changes.
        if(kind!=HotSprings.Kind.SINTER&&kind!=HotSprings.Kind.SCALD) return;
        var spout=springs.spout(g);
        if(spout.isPresent()&&spout.get().x()==x&&spout.get().z()==z) {
            int crest=Math.max(top,ground)+spout.get().cone();
            if(crest<level.getMaxY()-4&&springBuildable(level,boxes,x,ground,crest+2,z)) {
                for(int y=ground;y<crest;y++) set(level,new BlockPos(x,y,z),GeyserContent.SILICEOUS_SINTER.defaultBlockState());
                set(level,new BlockPos(x,crest,z),GeyserContent.GEYSER_VENT.defaultBlockState());
                for(int y=crest+1;y<=crest+2;y++) {
                    var open=new BlockPos(x,y,z);
                    if(!level.getBlockState(open).isAir()&&level.getBlockState(open).getFluidState().isEmpty())
                        set(level,open,Blocks.AIR.defaultBlockState());
                }
            }
        }
    }
    /** A neighbour must pass the same checks as its own writer. Check the full cut before
     *  changing the lining, including any ground removed above the waterline. */
    private static boolean springBuildable(WorldGenLevel level,List<BoundingBox> boxes,int x,int low,int high,int z) {
        if(low<=level.getMinY()+6||high>=level.getMaxY()-3||!buildable(level,boxes,x,low,high,z)) return false;
        var pos=new BlockPos.MutableBlockPos();
        for(int y=low;y<=high;y++) {
            var state=level.getBlockState(pos.set(x,y,z));
            if(state.isAir()||state.is(Blocks.WATER)) continue;
            if(!springMaterial(state)) return false;
        }
        return true;
    }

    private static boolean springMaterial(BlockState state) {
        if(state.hasBlockEntity()||state.is(EruptionWritesLevel.PLAYER_BUILT)) return false;
        return natural(state)||state.is(Blocks.SNOW)||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.TALL_GRASS)
                ||state.is(Blocks.FERN)||state.is(Blocks.LARGE_FERN);
    }

    /** A pool may touch the neighbouring chunk. Never request it to test a bank. */
    static boolean sideAvailable(LevelReader level,int x,int z,int nx,int nz) {
        return ((x>>4)==(nx>>4)&&(z>>4)==(nz>>4))||level.hasChunk(nx>>4,nz>>4);
    }

    static boolean sideAvailable(LevelReader level,BlockPos from,BlockPos to) {
        return sideAvailable(level,from.getX(),from.getZ(),to.getX(),to.getZ());
    }

    /** R231. Whether a pool column's water is really held on all four sides here. The rule already says it is — every
     *  neighbour is the same pool's water or is raised to the surface — so this only asks whether the WORLD will let each
     *  neighbour be built: a neighbour the rule raises must be one its own chunk can build (no structure in this chunk or the
     *  eight round it, ground under it), and one it does not raise must already be solid from the bed up to the surface. The
     *  travertine terraces' {@code held} in a different shape, and for its reason: the answer must not depend on which chunk
     *  decorates first. */
    static boolean springHeld(WorldGenLevel level,HotSprings springs,HotSprings.Group g,List<BoundingBox> boxes,int x,int z,int top,int bed) {
        for(var side:Direction.Plane.HORIZONTAL) {
            int nx=x+side.getStepX(),nz=z+side.getStepZ();
            if(!SpringWall.available(level,x,z,nx,nz,bed,top)) return false;
            var kind=springs.kind(g,nx,nz);
            int ground=springs.ground(g,nx,nz),raised=springs.top(g,nx,nz);
            // The same pool's water: water holds water, and the rule keeps two pools two blocks apart, so it can be no other --
            // provided that column will really be built. One a structure's piece stops is not water, and the world's own
            // blocks there must hold this column's water as any other neighbour's do.
            if(kind==HotSprings.Kind.WATER||kind==HotSprings.Kind.VENT) {
                int low=Math.min(ground,springs.bed(g,nx,nz));
                if(springBuildable(level,boxes,nx,low,Math.max(ground,raised),nz)) {
                    if(!SpringWall.holdsBelow(level,nx,nz,bed,low)) return false;
                    continue;
                }
                for(int y=bed+1;y<=top;y++) if(!WorldgenContent.blocksMotion(level.getBlockState(new BlockPos(nx,y,nz)))) return false;
                continue;
            }
            if(raised<top) return false;
            if(raised>ground) {
                if(!springBuildable(level,boxes,nx,ground,raised,nz)||!SpringWall.holdsBelow(level,nx,nz,bed,ground)) return false;
                continue;
            }
            for(int y=bed+1;y<=top;y++) {
                var state=level.getBlockState(new BlockPos(nx,y,nz));
                if(state.getFluidState().isSourceOfType(Fluids.WATER)) continue;
                if(!WorldgenContent.blocksMotion(state)||!state.getFluidState().isEmpty()) return false;
            }
        }
        return true;
    }
    /** A shallow pool or raised lip only fills from its own base upwards. A deeper
     *  vent can expose water below that base, even under a solid supporting block.
     *  Check the untouched side before either chunk relies on it. */
    static final class SpringWall {
        // A neighbouring column may still build its bank, but an existing chunk will
        // not run decoration again. In that case the entire wet face must hold as-is.
        static boolean available(WorldGenLevel level,int x,int z,int nx,int nz,int bed,int top) {
            if((x>>4)==(nx>>4)&&(z>>4)==(nz>>4)) return true;
            if(!level.hasChunk(nx>>4,nz>>4)) return false;
            // Only query the generation region's dependency cache. Other level types
            // may load a chunk even for a status query.
            return !(level instanceof WorldGenRegion)||bank(level,nx,nz,bed,top);
        }

        static boolean bank(LevelReader region,int x,int z,int bed,int top) {
            var chunk=region.getChunk(x>>4,z>>4,ChunkStatus.EMPTY,false);
            return chunk!=null&&(chunk.getPersistedStatus().isBefore(ChunkStatus.FEATURES)
                    ||holdsBelow(region,x,z,bed,top+1));
        }

        static boolean holdsBelow(BlockGetter level,int x,int z,int bed,int fillFrom) {
            for(int y=bed+1;y<fillFrom;y++) {
                var pos=new BlockPos(x,y,z);
                var state=level.getBlockState(pos);
                if(state.is(Blocks.WATER)&&state.getFluidState().isSource()) continue;
                if(!state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,pos)) return false;
            }
            return true;
        }
    }

    /** The block a {@link HotSprings.Floor} is, or null where the ground keeps its own cover. */
    static BlockState block(HotSprings.Floor floor) {
        return switch(floor) {
            case TRAVERTINE->WorldgenContent.TRAVERTINE.defaultBlockState();
            case CALCITE->Blocks.CALCITE.defaultBlockState();
            case CINNABAR->Blocks.CINNABAR.defaultBlockState();
            case SULFUR->Blocks.SULFUR.defaultBlockState();
            case GRAVEL->Blocks.GRAVEL.defaultBlockState();
            case DIRT->Blocks.COARSE_DIRT.defaultBlockState();
            case NATIVE->null;
        };
    }
    /** R231. The zoom's edge of the hot springs biome: bare warm ground in patches, plants and snow cleared off it, so the
     *  biome's edge is not a line of grass against the cluster's own bare earth. Nothing under water. */
    static void springSkin(WorldGenLevel level,BlockPos base,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        if(!cover.getFluidState().isEmpty()) return;
        if(SubBiomes.patch(seed,x,z,0x57E4L,9)>.2&&natural(level.getBlockState(base)))
            set(level,base,Blocks.COARSE_DIRT.defaultBlockState());
        clearPlants(level,above,cover);
        if(level.getBlockState(above).is(Blocks.SNOW)) set(level,above,Blocks.AIR.defaultBlockState());
    }

    /** R206. Travertine terraces over this chunk's share of an apron. Every block is decided by {@link TravertineTerraces}
     *  from the model, so the column across a chunk seam is built to the same plan whichever chunk decorates first. A
     *  column is skipped inside a structure, over a carver's hole or where its deposit would replace protected blocks.
     *  A pool is laid only where each neighbour will hold it:
     *  a neighbour the rule raises must be one its own chunk can build (no structure in this chunk or the eight round it,
     *  ground under it), and one it does not raise must already be solid at the water's height in the world. */
    static void travertine(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures,List<BoundingBox> protectedBoxes) {
        var terraces=TravertineTerraces.of(model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        boolean touches=false;
        for(var f:terraces.fields()) if(f.maxX()>=minX-1&&f.minX()<=minX+16&&f.maxZ()>=minZ-1&&f.minZ()<=minZ+16) touches=true;
        if(!touches) return;
        // Read through StructureReach: a neighbour's reference may name a start the region cannot hand out.
        var boxes=new java.util.ArrayList<>(protectedBoxes);
        boxes.addAll(StructureReach.boxesAround(level,chunk,structures,false,false));
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var f=terraces.nearest(bx,bz);
            if(f==null||!terraces.claims(f,model.column(bx,bz),bx,bz)) continue;
            terraceColumn(level,terraces,f,bx,bz,boxes);
        }
    }
    /** One apron column: soil under the deposit turned to travertine, the deposit from the ground to the tread, a calcite
     *  tread or rim on top or, on a held pool, calcite under one block of water (two at the spring), and plants, snow and
     *  fallen leaves cleared off it. The tread's top is fresh calcite or old travertine as {@link TravertineTerraces#floor}
     *  says. */
    static void terraceColumn(WorldGenLevel level,TravertineTerraces terraces,TravertineTerraces.Field f,int x,int z,List<BoundingBox> boxes) {
        int ground=terraces.ground(x,z),top=terraces.top(f,x,z);
        if(ground<=level.getMinY()+6||top>=level.getMaxY()-3||!buildable(level,boxes,x,ground,top,z)) return;
        int depth=terraces.pool(f,x,z)?(terraces.deep(f,x,z)?2:1):0;
        if(!TerraceBlocks.open(level,x,z,ground,top,depth)) return;
        boolean pool=depth>0&&held(level,terraces,f,boxes,x,top,z,1);
        boolean deep=pool&&depth==2&&held(level,terraces,f,boxes,x,top,z,2);
        var travertine=WorldgenContent.TRAVERTINE.defaultBlockState();
        for(int d=1;d<=4;d++) {
            var below=new BlockPos(x,ground-d,z);
            var state=level.getBlockState(below);
            if(!soil(state)||TerraceBlocks.protectedAt(level,below,state)) break;
            set(level,below,travertine);
        }
        int bed=pool?top-(deep?2:1):top;
        var tread=pool?Blocks.CALCITE.defaultBlockState():(terraces.floor(f,x,z)==TravertineTerraces.Floor.CALCITE?Blocks.CALCITE:WorldgenContent.TRAVERTINE).defaultBlockState();
        // From the bed where a pool sits in the ground's own top block, so its floor is calcite and not the soil turned below.
        for(int y=Math.min(ground,bed);y<=top;y++) set(level,new BlockPos(x,y,z),y>bed?Blocks.WATER.defaultBlockState():y==bed?tread:travertine);
        var above=new BlockPos(x,top+1,z);
        clearPlants(level,above,level.getBlockState(above));
        var cover=level.getBlockState(above);
        if(cover.is(Blocks.SNOW)) set(level,above,Blocks.AIR.defaultBlockState());
    }
    static final class TerraceBlocks {
        // Check the deepest planned bed even when a missing bank might later reduce
        // the water depth. A neighbour must be able to predict this decision.
        static boolean open(WorldGenLevel level,int x,int z,int ground,int top,int depth) {
            var pos=new BlockPos.MutableBlockPos();
            for(int y=Math.min(ground,top-depth);y<=top;y++) {
                pos.set(x,y,z);
                if(protectedAt(level,pos,level.getBlockState(pos))) return false;
            }
            return true;
        }

        static boolean protectedAt(WorldGenLevel level,BlockPos pos,BlockState state) {
            if(state.isAir()||state.is(Blocks.WATER)) return false;
            return state.hasBlockEntity()||state.is(EruptionWritesLevel.PLAYER_BUILT)
                    ||state.is(Blocks.STRUCTURE_VOID)||!state.getFluidState().isEmpty()
                    ||state.getDestroySpeed(level,pos)<0;
        }
    }

    /** Whether a column can be built: outside every structure near by, over ground a carver has not opened. */
    static boolean buildable(WorldGenLevel level,List<BoundingBox> boxes,int x,int ground,int top,int z) {
        for(var box:boxes) if(box.intersects(new BoundingBox(x,ground-4,z,x,top+4,z))) return false;
        var under=level.getBlockState(new BlockPos(x,ground-1,z));
        return WorldgenContent.blocksMotion(under)&&under.getFluidState().isEmpty();
    }
    /** Whether water {@code depth} blocks deep with its surface at {@code top} is held on all four sides: by a neighbour the
     *  rule raises to at least that height and that its own chunk can build, or by ground or still water already there. */
    static boolean held(WorldGenLevel level,TravertineTerraces terraces,TravertineTerraces.Field f,List<BoundingBox> boxes,int x,int top,int z,int depth) {
        for(var side:Direction.Plane.HORIZONTAL) {
            int nx=x+side.getStepX(),nz=z+side.getStepZ();
            if(!SpringWall.available(level,x,z,nx,nz,top-depth,top)) return false;
            int ground=terraces.ground(nx,nz),raised=terraces.top(f,nx,nz);
            if(raised<top) return false;
            if(raised>ground) {
                // Only a two-deep pool raised one block can cut below this bank's ground.
                int cut=raised==ground+1&&terraces.deep(f,nx,nz)?2:0;
                if(ground<=level.getMinY()+6||raised>=level.getMaxY()-3
                        ||!buildable(level,boxes,nx,ground,raised,nz)
                        ||!TerraceBlocks.open(level,nx,nz,ground,raised,cut)) return false;
                continue;
            }
            for(int d=0;d<depth;d++) {
                var state=level.getBlockState(new BlockPos(nx,top-d,nz));
                if(state.getFluidState().isSourceOfType(Fluids.WATER)) continue;
                if(!WorldgenContent.blocksMotion(state)||!state.getFluidState().isEmpty()) return false;
            }
        }
        return true;
    }
    /** R206. The zoom's edge of the travertine biome: the top turned to old travertine, fresh calcite in patches, soil under it
     *  travertine, plants cleared. Nothing under water. */
    static void travertineSkin(WorldGenLevel level,BlockPos base,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        if(!cover.getFluidState().isEmpty()) return;
        var travertine=WorldgenContent.TRAVERTINE.defaultBlockState();
        set(level,base,SubBiomes.patch(seed,x,z,0x7EA7L,7)>.45?Blocks.CALCITE.defaultBlockState():travertine);
        for(int d=1;d<=3;d++) {
            var below=base.below(d);
            if(!soil(level.getBlockState(below))) break;
            set(level,below,travertine);
        }
        clearPlants(level,above,cover);
    }

    /** R205. A sulfur flat's column: its crust, and where the rule holds ({@code rule}) the pools, terraces, fumaroles and
     *  spikes {@link SulfurDressing} decides. {@code t} is how far out in {@code field} the column stands (1 or more where
     *  only the biome holds, which is the margin). Soil beneath the crust becomes the basin's calcite and plants are
     *  cleared, so no grass is ever left on the flat. Nothing is written under standing water. */
    static void sulfur(WorldGenLevel level,BlockPos base,PlanetModel model,SulfurFlats.Field field,double t,boolean rule,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        if(!cover.getFluidState().isEmpty()||!SulfurPools.ground(level.getBlockState(base))) return;
        long seed=field==null?model.seed:field.seed();
        int depth=rule&&field!=null?SulfurDressing.pool(seed,t,x,z):0;
        var vent=rule&&field!=null?SulfurDressing.vent(field,x,z):null;
        if(vent!=null) depth=0;
        boolean rim=rule&&field!=null&&vent==null&&depth==0&&SulfurDressing.poolRim(seed,t,x,z);
        var top=crust(rim?SulfurDressing.rimFloor(seed,x,z):SulfurDressing.floor(seed,Math.min(t,1.2),x,z));
        set(level,base,top);
        for(int d=1;d<=4;d++) {
            var below=base.below(d);var state=level.getBlockState(below);
            if(!soil(state)||!SulfurPools.ground(state)) break;
            set(level,below,Blocks.CALCITE.defaultBlockState());
        }
        SurfacePlants.clear(level,above,cover);
        if(!rule||field==null) return;
        if(vent!=null&&vent.kind()==SulfurDressing.Kind.TERRACE) {terrace(level,base,model,vent,x,z);return;}
        if(vent!=null) {chimney(level,base,vent,x,z);return;}
        if(depth>0) {acidPool(level,base,depth,seed,x,z);return;}
        boolean nearChimney=false;
        for(var v:field.vents()) if(v.kind()==SulfurDressing.Kind.CHIMNEY&&Math.hypot(x+.5-v.x(),z+.5-v.z())<v.radius()+3) nearChimney=true;
        int spike=SulfurDressing.spike(seed,nearChimney,x,z);
        if(spike>0&&top.is(Blocks.SULFUR)) spike(level,base,spike);
    }
    static BlockState crust(SulfurDressing.Floor floor) {
        return (switch(floor) {
            case SULFUR -> Blocks.SULFUR;
            case GYPSUM -> WorldgenContent.GYPSUM;
            case HALITE -> WorldgenContent.HALITE;
        }).defaultBlockState();
    }
    /** An acid pool on the field's open ground: water in the column's own top block, and a block under it where the pool
     *  is deep, each level only where all four neighbours hold the water at that level (solid ground, or the same pool's
     *  water), read from the world, so a pool never spills where the ground beside it falls away. The bed is pale gypsum,
     *  which the green water shows through, or vanilla's potent sulfur where the pool bubbles. */
    static void acidPool(WorldGenLevel level,BlockPos base,int depth,long seed,int x,int z) {
        int held=0;
        for(int d=0;d<depth;d++) {
            if(!holds(level,base.below(d))) break;
            held++;
        }
        if(held==0) return;
        var floor=SulfurDressing.bubbling(seed,x,z)
                ?Blocks.POTENT_SULFUR.defaultBlockState().setValue(PotentSulfurBlock.STATE,PotentSulfurState.WET)
                :WorldgenContent.GYPSUM.defaultBlockState();
        SulfurPools.fill(level,base,held,floor);
    }

    static final class SulfurPools {
        static boolean ground(BlockState state) {
            return !state.isAir()&&!state.hasBlockEntity()&&state.getFluidState().isEmpty()
                    &&!state.is(EruptionWritesLevel.PLAYER_BUILT)
                    &&(state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE)||natural(state));
        }

        static boolean seal(BlockState state) {
            return state.isSolidRender()&&ground(state);
        }

        // A sound bank says nothing about buried containers. Validate the whole
        // cut first, then work upwards so a refused bed never leaves a source.
        static boolean fill(WorldGenLevel level,BlockPos top,int depth,BlockState floor) {
            for(int d=0;d<=depth;d++) if(!ground(level.getBlockState(top.below(d)))) return false;
            for(int d=depth;d>=0;d--) {
                var pos=top.below(d);
                var next=d==depth?floor:Blocks.WATER.defaultBlockState();
                var current=level.getBlockState(pos);
                if(current==next) continue;
                if(!ground(current)||!level.setBlock(pos,next,2)||!level.getBlockState(pos).is(next.getBlock())) return false;
            }
            return true;
        }
    }
    /** Whether water at {@code pos} is held on all four sides: by ground, or by standing water at the same level. */
    static boolean holds(WorldGenLevel level,BlockPos pos) {
        for(var side:Direction.Plane.HORIZONTAL) {
            var beside=pos.relative(side);
            if(!sideAvailable(level,pos,beside)) return false;
            var state=level.getBlockState(beside);
            if(state.getFluidState().isSourceOfType(Fluids.WATER)) continue;
            if(!WorldgenContent.blocksMotion(state)||!state.getFluidState().isEmpty()) return false;
        }
        return true;
    }
    /** A salt terrace column: the basin floor built up to its tread in halite, the tread's top stained by the spring's
     *  water, and on a tread's pool, water behind the rim. A terrace pool is held by construction
     *  ({@link SulfurDressing#terracePool}) wherever the neighbours are built; a neighbour not yet built must be terrace
     *  ground the rule decorates, and one already built must hold the water. The spring's bed is potent sulfur, erupting
     *  where lava lies sealed beneath it, which is vanilla's own cause of a periodic geyser. */
    static void terrace(WorldGenLevel level,BlockPos base,PlanetModel model,SulfurDressing.Vent vent,int x,int z) {
        int top=SulfurDressing.terraceTop(model,vent,x,z),ground=base.getY();
        if(ground>top||top>=level.getMaxY()-2) return;
        for(int y=ground+1;y<=top;y++) if(!level.getBlockState(new BlockPos(x,y,z)).isAir()) return;
        var salt=WorldgenContent.HALITE.defaultBlockState();
        for(int y=ground+1;y<top;y++) set(level,new BlockPos(x,y,z),salt);
        if(ground<top) set(level,base,salt);
        var at=new BlockPos(x,top,z);
        set(level,at,crust(SulfurDressing.treadFloor(vent,x,z)));
        if(!SulfurDressing.terracePool(model,vent,x,z)) return;
        for(var side:Direction.Plane.HORIZONTAL) {
            var n=at.relative(side);
            if(!sideAvailable(level,at,n)) return;
            var state=level.getBlockState(n);
            if(state.getFluidState().isSourceOfType(Fluids.WATER)||WorldgenContent.blocksMotion(state)&&state.getFluidState().isEmpty()) continue;
            if(!state.isAir()||SulfurDressing.terraceTop(model,vent,n.getX(),n.getZ())<top) return;
            var column=model.column(n.getX(),n.getZ());
            if(!SulfurFlats.of(model).claims(column,n.getX(),n.getZ())) return;
        }
        var heat=at.below(2);
        boolean spring=SulfurDressing.spring(vent,x,z);
        boolean lava=spring&&vent.geyser()&&SulfurPools.ground(level.getBlockState(heat))&&sealed(level,heat);
        var floor=spring?Blocks.POTENT_SULFUR.defaultBlockState().setValue(PotentSulfurBlock.STATE,
                lava?PotentSulfurState.DORMANT:PotentSulfurState.WET):crust(SulfurDressing.treadBed(vent,x,z));
        if(!SulfurPools.fill(level,at,1,floor)) return;
        if(lava&&level.getBlockState(at.below())==floor&&SulfurPools.ground(level.getBlockState(heat)))
            set(level,heat,Blocks.LAVA.defaultBlockState());
    }
    /** Solid on four sides and below: lava put there stays sealed under the spring. */
    private static boolean sealed(WorldGenLevel level,BlockPos pos) {
        if(!SulfurPools.seal(level.getBlockState(pos.below()))) return false;
        for(var side:Direction.Plane.HORIZONTAL) {
            var beside=pos.relative(side);
            if(!sideAvailable(level,pos,beside)) return false;
            var state=level.getBlockState(beside);
            if(!SulfurPools.seal(state)) return false;
        }
        return true;
    }
    /** A fumarole chimney: sulfur stacked on the ground, a dry potent sulfur orifice at the top, into open air only. */
    static void chimney(WorldGenLevel level,BlockPos base,SulfurDressing.Vent vent,int x,int z) {
        int h=SulfurDressing.chimney(vent,x,z);
        if(base.getY()+h>=level.getMaxY()-2) return;
        for(int i=1;i<=h;i++) {
            var pos=base.above(i);
            if(!level.getBlockState(pos).isAir()) return;
            boolean orifice=i==h&&SulfurDressing.orifice(vent,x,z);
            set(level,pos,(orifice?Blocks.POTENT_SULFUR:SubBiomes.roll(vent.seed(),x,z+i,0xC41L)<.18?WorldgenContent.GYPSUM:Blocks.SULFUR).defaultBlockState());
        }
    }

    /** R203. Tufa towers in and around a soda lake. {@link TufaTowers} decides every block from the spire's own
     *  centre, so this only writes them: from each column's ground up, through lake water and air, never into
     *  anything else. After the salt pass, because the exposed shore IS the salt flat and a pile of salt at the
     *  foot of a spire is under it rather than beside it. */
    static void tufa(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,List<BoundingBox> protectedBoxes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var spires=new TufaTowers(model).near(minX,minZ,minX+15,minZ+15);
        if(spires.isEmpty()) return;
        var tufa=WorldgenContent.TUFA.defaultBlockState();var sandTufa=WorldgenContent.SAND_TUFA.defaultBlockState();
        var here=new java.util.ArrayList<TufaTowers.Spire>();
        // R229. The vents first, read off the bed as it stands before any tower is written, so a vent is laid only where
        // its column really is open water over the bed; one that a neighbouring spire then builds over is dropped.
        var towers=new TufaTowers(model);var vents=new java.util.ArrayList<BlockPos>();
        for(var s:spires) {
            int[] v=towers.vent(s);
            if(v==null||v[0]<minX||v[0]>minX+15||v[1]<minZ||v[1]>minZ+15) continue;
            int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,v[0]-minX,v[1]-minZ);
            // R230. A running spring keeps its throat open through a salt drift: its fresher water dissolves the salt that
            // would settle there. So the drift over a vent is taken back to the water it lay in.
            int bed=ground;
            while(bed>level.getMinY()+6&&level.getBlockState(new BlockPos(v[0],bed,v[1])).is(WorldgenContent.SALT_PILE)) bed--;
            var pos=new BlockPos(v[0],bed,v[1]);
            if(bed<=level.getMinY()+6||!natural(level.getBlockState(pos))||!level.getFluidState(pos.above()).isSourceOfType(Fluids.WATER)) continue;
            if(protectedBoxes.stream().anyMatch(box->box.isInside(pos))) continue;
            // Up from the bed, since a one-layer pile does not block motion and so is under the heightmap, not in it.
            for(var up=pos.above();level.getBlockState(up).is(WorldgenContent.SALT_PILE);up=up.above()) set(level,up,Blocks.WATER.defaultBlockState());
            vents.add(pos);
        }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z,top=Integer.MIN_VALUE;here.clear();
            for(var s:spires) {
                double e=TufaTowers.extent(s);
                if(Math.abs(bx+.5-s.x())<=e&&Math.abs(bz+.5-s.z())<=e) {here.add(s);top=Math.max(top,s.top());}
            }
            if(here.isEmpty()) continue;
            int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            // A salt flat's pile, or the one or two piles of a drift (R230), lie over the ground the tower stands on.
            while(ground>level.getMinY()+6&&level.getBlockState(new BlockPos(bx,ground,bz)).is(WorldgenContent.SALT_PILE)) ground--;
            if(ground<=level.getMinY()+6||top>=level.getMaxY()-2||top<=ground) continue;
            if(!natural(level.getBlockState(new BlockPos(bx,ground,bz)))) continue;
            int floor=ground,ceiling=top;
            if(protectedBoxes.stream().anyMatch(box->box.intersects(new BoundingBox(bx,floor,bz,bx,ceiling,bz)))) continue;
            for(int y=ground+1;y<=top;y++) {
                TufaTowers.Spire hit=null;
                for(var s:here) if(TufaTowers.solid(s,bx,y,bz)) {hit=s;break;}
                if(hit==null) continue;
                var pos=new BlockPos(bx,y,bz);var old=level.getBlockState(pos);
                if(old.isAir()||old.is(Blocks.WATER)||old.is(WorldgenContent.SALT_PILE)||smallPlant(old)) set(level,pos,hit.sand()?sandTufa:tufa);
            }
        }
        var vent=WorldgenContent.TUFA_VENT.defaultBlockState();
        for(var pos:vents) if(level.getBlockState(pos.above()).is(Blocks.WATER)) set(level,pos,vent);
    }

    /** A real void in the native sulfur-cave biome, not simply any cave beneath volcanic rock. */
    static boolean hasSulfurCave(WorldGenLevel level,BlockPos surface) {
        var probe=surface.mutable();
        int bottom=Math.max(level.getMinY()+1,surface.getY()-Fumaroles.VENT_REACH);
        for(int y=surface.getY()-4;y>=bottom;y--) {
            probe.setY(y);var state=level.getBlockState(probe);
            if((state.isAir()||state.is(Blocks.WATER))&&level.getBiome(probe).is(Biomes.SULFUR_CAVES)) return true;
        }
        return false;
    }

    static void river(WorldGenLevel level,BlockPos base,double roll,long seed) {
        if(!level.getFluidState(base.above()).isSourceOfType(Fluids.WATER)) return;
        if(roll<.008&&geyserWaterDepth(level,base)>0&&natural(level.getBlockState(base.below()))) {
            // Worldgen bypasses placement callbacks: initialise DORMANT so the native block-entity ticker
            // can start the periodic eruption. The magma is buried, so it cannot consume the source above.
            set(level,base.below(),Blocks.MAGMA_BLOCK.defaultBlockState());
            set(level,base,Blocks.POTENT_SULFUR.defaultBlockState().setValue(PotentSulfurBlock.STATE,PotentSulfurState.DORMANT));
        } else if(roll<.25) {
            set(level,base,Blocks.SULFUR.defaultBlockState());
            if(roll<.065) spike(level,base,1+(int)(SubBiomes.roll(seed,base.getX(),base.getZ(),0x5F1CEL)*3));
        } else if(roll<.31) set(level,base,Blocks.CINNABAR.defaultBlockState());
    }

    /** Vanilla eruptions require one to four source-water blocks with open air above. */
    static int geyserWaterDepth(WorldGenLevel level,BlockPos base) {
        for(int depth=1;depth<=PotentSulfurBlock.ALLOWED_WATER_BLOCKS_ABOVE+1;depth++) {
            var state=level.getBlockState(base.above(depth));
            if(state.isAir()) return depth>1?depth-1:0;
            if(!state.is(Blocks.WATER)||!state.getFluidState().isSource()) return 0;
        }
        return 0;
    }

    private static void spike(WorldGenLevel level,BlockPos base,int wanted) {
        int height=0;
        for(int i=1;i<=wanted;i++) {
            var state=level.getBlockState(base.above(i));
            if(!state.isAir()&&!state.is(Blocks.WATER)) break;
            height++;
        }
        for(int i=1;i<=height;i++) {
            var pos=base.above(i);
            var thickness=i==height?SpeleothemThickness.TIP:i==height-1?SpeleothemThickness.FRUSTUM:
                    i==1?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE;
            set(level,pos,Blocks.SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION,Direction.UP)
                    .setValue(SpeleothemBlock.THICKNESS,thickness)
                    .setValue(SpeleothemBlock.WATERLOGGED,level.getBlockState(pos).is(Blocks.WATER)));
        }
    }

    /** R473, R474. THE RIVER'S MARGINS: the reed beds, the lily pads and the flowering ones among them, the duckweed and
     *  the frogs on the bank, all of it laid by {@link RiverMarginDecoration} from what the river is doing at the column.
     *
     *  What was here before was the lily pads and the duckweed alone, on a per-column roll over a patch field wherever a
     *  channel's water was calm and not frozen. That put pads down the whole length of every river in mild country,
     *  including the fast reaches where a pad would be torn out by the first spate, and it had nothing to say about which
     *  side of a bend it was on. The rule is now the reach's own speed, shelter and pool-riffle rhythm (RiverMargins), and
     *  the pads keep the clusters they had because a lily grows in rafts off one rootstock.
     *
     *  Kept as this method so the pass reads in the order it runs and the in-memory heightmap test keeps its entry. */
    static void riverPlants(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        RiverMarginDecoration.place(level,chunk,model);
    }

    private static void spring(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,List<BoundingBox> protectedBoxes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var pool=SubBiomes.springCandidate(model.seed,model.grid,minX,minZ);
        if(pool==null) return;
        int x=pool.x,z=pool.z,localX=x-minX,localZ=z-minZ;
        var s=model.column(x,z);
        if(TravertineTerraces.of(model).nearest(x,z)!=null) return;// R206: an apron's own spring, not a second one
        if(HotSprings.of(model).nearest(x,z)!=null) return;// R231: a cluster's own pools, not a concentric one cut among them
        if(!Fumaroles.dryGround(model.config.seaLevel(),s.height(),s.water())||s.channelDistance()<2
                ||!model.fumaroles.hydrothermalSurface(x,z,s.temperature())) return;
        int base=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,localX,localZ);
        if(base<level.getMinY()+8||base>level.getMaxY()-8) return;
        int r=SubBiomes.SpringPool.RADIUS;
        var footprint=new BoundingBox(x-r,base-3,z-r,x+r,base+3,z+r);
        if(protectedBoxes.stream().anyMatch(box->box.intersects(footprint))) return;
        // Validate every bank and bed column before the first write.
        for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
            if(!pool.contains(dx,dz)) continue;
            var column=model.column(x+dx,z+dz);
            if(Double.isFinite(column.water())||column.channelDistance()<1.5) return;
            int ground=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,localX+dx,localZ+dz);
            if(Math.abs(ground-base)>2) return;
            for(int y=base-3;y<=base+3;y++) {
                var state=level.getBlockState(new BlockPos(x+dx,y,z+dz));
                if(y<=base-2?!natural(state):!natural(state)&&!state.isAir()&&!smallPlant(state)) return;
            }
        }
        // Sink the floor one block so the water meets the surrounding ground.
        SpringBlocks.place(level,pool,base-1);
    }

    static final class SpringBlocks {
        static void place(WorldGenLevel level,SubBiomes.SpringPool pool,int base) {
            int r=SubBiomes.SpringPool.RADIUS;
            // Finish the whole mineral shell and hot vent before placing any sources.
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++) {
                if(!pool.contains(dx,dz)) continue;
                int top=pool.springTop(base,dx,dz);
                for(int y=base-2;y<=base+4;y++) {
                    if(y==top&&pool.springWater(dx,dz)) continue;
                    level.setBlock(new BlockPos(pool.x+dx,y,pool.z+dz),
                            y>top?Blocks.AIR.defaultBlockState():Blocks.CALCITE.defaultBlockState(),2);
                }
            }
            var vent=new BlockPos(pool.x,base,pool.z);
            level.setBlock(vent.below(),Blocks.MAGMA_BLOCK.defaultBlockState(),2);
            level.setBlock(vent,Blocks.POTENT_SULFUR.defaultBlockState().setValue(PotentSulfurBlock.STATE,PotentSulfurState.DORMANT),2);
            for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++)
                if(pool.springWater(dx,dz)) level.setBlock(vent.offset(dx,1,dz),Blocks.WATER.defaultBlockState(),2);
        }
    }

    private static boolean smallPlant(BlockState state) {
        return state.is(Blocks.SHORT_GRASS)||state.is(Blocks.FERN)||state.is(Blocks.DEAD_BUSH)||state.is(Blocks.SHORT_DRY_GRASS);
    }
    /** R229. A soda lake's shore floor, on dry ground only: the lakebed the water has left, never a grassland's soil.
     *
     *  {@code floor} is {@link SodaDressing#floor}, which reads the bathtub rings off the lake's old stands. Sandy shore
     *  stays sand, with halite drying out of it by the water, its strandlines drawn in halite and its benches in halite
     *  and gypsum patches. The rest is the basin's carbonate mud, laid as calcite: at the wet margin mud and the salts the
     *  water only just left, then halite strandlines with halite and gypsum on the benches below them, and between
     *  them pale lakebed with scattered halite, gravel and volcanic sediment showing through in patches where the
     *  transport model left them. {@code place} is null where only the zoomed biome holds, which is the edge of the
     *  band, and gets the plain lakebed and no plant. Soil beneath is replaced with the same material; plants are
     *  cleared, and {@code plant} ({@link SodaDressing#plant}) stands in their place: a dead bush or dry grass, on
     *  sand, which on the carbonate shore is the little mound of blown sand a desert shrub gathers round its stem, since
     *  a plant roots in sand and not in a mineral crust. */
    static void shore(WorldGenLevel level,BlockPos base,SodaShore.Place place,SodaDressing.Floor floor,SodaDressing.Plant plant,
                      Sediment sediment,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        if(!cover.getFluidState().isEmpty()) return;
        var ground=level.getBlockState(base);
        boolean sandy=place!=null?place.sandy():sediment==Sediment.SAND;
        double patch=SubBiomes.patch(seed,x,z,0x50DA5L,6),mottle=SubBiomes.patch(seed,x,z,0x50DA6L,19);
        var sand=ground.is(BlockTags.SAND)?ground:Blocks.SAND.defaultBlockState();
        BlockState top,under;
        if(sandy) {
            top=switch(floor) {
                case STRANDLINE -> WorldgenContent.HALITE.defaultBlockState();
                case BENCH -> (mottle>.1?WorldgenContent.GYPSUM:WorldgenContent.HALITE).defaultBlockState();
                default -> place!=null&&place.above()<2.5&&patch>.4?WorldgenContent.HALITE.defaultBlockState():sand;
            };
            under=sand;
        } else {
            top=(switch(floor) {
                case WET_MARGIN -> patch>.3?WorldgenContent.HALITE:patch>-.3?Blocks.MUD:mottle>0?WorldgenContent.GYPSUM:Blocks.CALCITE;
                case STRANDLINE -> WorldgenContent.HALITE;
                case BENCH -> mottle>.1?WorldgenContent.GYPSUM:WorldgenContent.HALITE;
                case LAKEBED -> patch>.55?WorldgenContent.HALITE:sediment==Sediment.GRAVEL&&mottle>.15?Blocks.GRAVEL
                        :sediment==Sediment.VOLCANIC&&mottle>.1?Blocks.TUFF:Blocks.CALCITE;
            }).defaultBlockState();
            under=Blocks.CALCITE.defaultBlockState();
        }
        if(plant!=SodaDressing.Plant.NONE&&!top.is(BlockTags.SAND)) top=sand;
        set(level,base,top);
        for(int d=1;d<=4;d++) {
            var below=base.below(d);var state=level.getBlockState(below);
            if(!soil(state)||state.is(under.getBlock())) break;
            set(level,below,under);
        }
        clearPlants(level,above,cover);
        if(plant!=SodaDressing.Plant.NONE&&level.getBlockState(above).isAir()) {
            var stem=(plant==SodaDressing.Plant.DEAD_BUSH?Blocks.DEAD_BUSH:Blocks.SHORT_DRY_GRASS).defaultBlockState();
            if(stem.canSurvive(level,above)) set(level,above,stem);
        }
    }
    /** R229. A volcanic cone island's ground, and the drowned skirt around it: basalt flows, blackstone cinders and
     *  tuff ash in patches of their own sizes, reworked ash and rubble toward and below the waterline. {@code t} is
     *  how far out on the cone the column stands as a share of its waterline radius. */
    static void cone(WorldGenLevel level,BlockPos base,double t,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        // VO-16b. Wide patches (a flow unit's size), two rocks at most per zone, never gravel speckle.
        double patch=SubBiomes.patch(seed,x,z,0xC0DEL,48),flow=SubBiomes.patch(seed,x,z,0xC0DFL,64);
        BlockState rock;
        if(t>1.05) rock=(patch>0?Blocks.TUFF:Blocks.BLACKSTONE).defaultBlockState();
        else if(flow>.2) rock=Blocks.BASALT.defaultBlockState();
        else rock=(patch>.1?Blocks.TUFF:Blocks.BLACKSTONE).defaultBlockState();
        set(level,base,rock);
        for(int d=1;d<=3;d++) {
            var below=base.below(d);var state=level.getBlockState(below);
            if(!natural(state)) break;
            set(level,below,(d==1&&!rock.is(Blocks.GRAVEL)?rock:Blocks.TUFF.defaultBlockState()));
        }
        if(cover.getFluidState().isEmpty()) clearPlants(level,above,cover);
    }
    /** Clears a plant standing on the ground, both halves of a tall one, and leaves a dead bush. */
    private static void clearPlants(WorldGenLevel level,BlockPos above,BlockState cover) {
        if(!cover.is(Blocks.DEAD_BUSH)) SurfacePlants.clear(level,above,cover);
    }

    /** A wild indicator is an ordinary, non-replaceable FlowerBlock. Recheck it on the
     *  finished ground, including mud that still supports it. Restrict the survival
     *  callback to that exact vanilla class so it only reads this column. */
    static final class SurfacePlants {
        static boolean flower(BlockState state) {return state.getBlock().getClass()==FlowerBlock.class;}

        // The spring may have replaced sand under dry vegetation with open water or
        // mineral crust. Keep supported plants and the existing veto on a geyser here.
        static boolean springDryCover(WorldGenLevel level,BlockPos above,BlockState cover) {
            if(!cover.is(Blocks.DEAD_BUSH)&&!cover.is(Blocks.SHORT_DRY_GRASS)&&!cover.is(Blocks.TALL_DRY_GRASS)) return false;
            if(!cover.canSurvive(level,above)) clear(level,above,cover);
            return true;
        }

        // Vanilla vegetation precedes the sabkha skin. Preserve a bush only on a
        // surviving substrate, and leave valid dry grass on an undisturbed flat.
        static void sabkha(WorldGenLevel level,BlockPos above,BlockState cover,Sabkhas.Feature feature) {
            boolean grass=cover.is(Blocks.SHORT_DRY_GRASS)||cover.is(Blocks.TALL_DRY_GRASS);
            if((cover.is(Blocks.DEAD_BUSH)||grass&&feature==Sabkhas.Feature.NONE)
                    &&cover.canSurvive(level,above)) return;
            clear(level,above,cover);
        }

        // The dry skin clears replaceable plants. Bulrush has its own multi-block stem,
        // and cane must keep a compatible soil even beside open water.
        static boolean keepBankRoot(BlockState cover,BlockState top) {
            return BulrushBlock.foot(cover)||cover.is(Blocks.SUGAR_CANE)&&!top.is(BlockTags.SUPPORTS_SUGAR_CANE);
        }

        // Quicksand has no collision face. Keep the bed under submerged plants and
        // rooted cover the cleanup below cannot remove, including entire cane stacks.
        static boolean quicksandCover(BlockState cover) {
            if(cover.isAir()||cover.is(Blocks.WATER)) return true;
            if(!cover.getFluidState().isEmpty()||cover.hasBlockEntity()||cover.is(Blocks.DEAD_BUSH)
                    ||BulrushBlock.foot(cover)||cover.is(EruptionWritesLevel.PLAYER_BUILT)) return false;
            return cover.canBeReplaced()||flower(cover)||cover.is(Blocks.SNOW)||cover.getBlock() instanceof SaltPileBlock;
        }

        static void clear(WorldGenLevel level,BlockPos above,BlockState cover) {
            if(cover.isAir()||cover.hasBlockEntity()||!cover.getFluidState().isEmpty()||cover.is(EruptionWritesLevel.PLAYER_BUILT)) return;
            if(!cover.canBeReplaced()&&(!flower(cover)||cover.canSurvive(level,above))) return;
            if(level.getBlockState(above)!=cover||!level.setBlock(above,Blocks.AIR.defaultBlockState(),2)) return;
            var half=BlockStateProperties.DOUBLE_BLOCK_HALF;
            if(!cover.hasProperty(half)||cover.getValue(half)!=DoubleBlockHalf.LOWER) return;
            var upper=level.getBlockState(above.above());
            if(upper.is(cover.getBlock())&&upper.getValue(half)==DoubleBlockHalf.UPPER
                    &&upper.getFluidState().isEmpty()&&!upper.hasBlockEntity())
                level.setBlock(above.above(),Blocks.AIR.defaultBlockState(),2);
        }
    }
    /** R230. A salt drift of {@code layers} ({@link SodaDressing#drift}) laid on the bed at {@code base} as waterlogged salt
     *  piles: one pile of up to eight layers, and the rest of the drift in a second pile on a full one. Only into still lake
     *  water, source blocks, and only on a bed the pile can stand on; the second pile only where the water goes on above. */
    static void drift(WorldGenLevel level,BlockPos base,int layers) {
        if(layers<=0) return;
        var above=base.above();
        if(!still(level.getBlockState(above))) return;
        var pile=WorldgenContent.SALT_PILE.defaultBlockState().setValue(SaltPileBlock.WATERLOGGED,true);
        var first=pile.setValue(SnowLayerBlock.LAYERS,Math.min(8,layers));
        if(!first.canSurvive(level,above)) return;
        set(level,above,first);
        if(layers>8&&still(level.getBlockState(above.above()))) set(level,above.above(),pile.setValue(SnowLayerBlock.LAYERS,layers-8));
    }
    private static boolean still(BlockState state) {return state.is(Blocks.WATER)&&state.getFluidState().isSource();}
    /** The fine sediment a lake lays that the decoration does not repaint: clay and silt. */
    private static boolean lakeSediment(BlockState state) {
        return state.is(Blocks.CLAY)||state.is(Blocks.PACKED_MUD)||state.is(WorldgenContent.DRIED_MUD)||state.is(Blocks.MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }
    /** A salt flat's floor: halite, with calcite in patches ({@link SubBiomes#saltFlatCalcite}), over evaporite rather than
     *  soil. Surface rules lay grass and dirt by climate before this runs, so the soil beneath is replaced down to the first
     *  thing that is not soil, and a plant left on top is cleared. A bed under standing water is left alone. */
    static void crust(WorldGenLevel level,BlockPos base,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        if(!cover.getFluidState().isEmpty()) return;
        set(level,base,(SubBiomes.saltFlatCalcite(seed,x,z)?Blocks.CALCITE:WorldgenContent.HALITE).defaultBlockState());
        for(int d=1;d<=4;d++) {
            var below=base.below(d);var state=level.getBlockState(below);
            if(!soil(state)) break;
            set(level,below,Blocks.CALCITE.defaultBlockState());
        }
        SurfacePlants.clear(level,above,cover);
    }
    private static BlockState sabkhaSkin(Sabkhas.Ground ground,BlockState sand) {
        var feature=ground.feature();
        return switch(ground.floor()) {
            case MUD->Blocks.MUD.defaultBlockState();
            case PACKED->(feature==Sabkhas.Feature.SHELLS?Blocks.CALCITE:Blocks.PACKED_MUD).defaultBlockState();
            case DRIED->(feature==Sabkhas.Feature.SHELLS?Blocks.CALCITE:WorldgenContent.DRIED_MUD).defaultBlockState();
            case SAND->sand;
        };
    }

    /** R204. A sabkha's column, as {@link Sabkhas#ground} describes it: up the grade from the sea, wet mud, packed sediment, the dried mud of the supratidal flat and blown sand ({@code sand}, the shore's own grain, R228), with calcite
     *  where a stranded shell line crosses; every one over mud, because a sabkha's surface is a skin over the wet mud the sea
     *  keeps soaked from below. The dried flat is this mod's cracked dried mud, {@link Sabkhas#DRIED_DEPTH} blocks of
     *  it, over that wet mud. Soil and sand the surface rules laid by climate are replaced down to the first thing that is
     *  neither. Dry cover is checked on the finished skin. Then what the floor carries: a desiccation crack cut into it (see
     *  {@link #crack}), or sand heaped into a ripple or a dune. Under water the bed is mud whatever the grade says, since
     *  that ground IS the flooded edge or a creek. No salt: see {@link Sabkhas.Floor}. */
    static void sabkha(WorldGenLevel level,BlockPos base,Sabkhas.Ground ground,BlockState sand,long seed,int x,int z) {
        var above=base.above();var cover=level.getBlockState(above);
        boolean flooded=!cover.getFluidState().isEmpty();
        var floor=ground.floor();var feature=ground.feature();
        boolean dried=!flooded&&floor==Sabkhas.Floor.DRIED;
        BlockState top=flooded?Blocks.MUD.defaultBlockState():sabkhaSkin(ground,sand);
        if(!flooded&&SurfacePlants.keepBankRoot(cover,top)) return;
        set(level,base,top);
        for(int d=1;d<=3;d++) {
            var below=base.below(d);
            var state=level.getBlockState(below);
            // On the dried flat the dried layer and the wet mud under it are laid whole even where the flat is a thin skin
            // over the country's rock (a coast planed down to its mudstone), so a crack always splits dried mud and a crack
            // two deep reaches mud; deeper, and under every other band, only soil is turned to mud.
            // Ore is already laid here, sometimes directly under its indicator flower.
            // Only extend the skin into natural rock, never through a vein or a build.
            if(state.hasBlockEntity()||state.is(EruptionWritesLevel.PLAYER_BUILT)||!state.getFluidState().isEmpty()) break;
            boolean skin=dried&&d<=Sabkhas.DRIED_DEPTH&&WorldgenContent.blocksMotion(state)
                    &&(natural(state)||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE));
            if(!soil(state)&&!skin) break;
            set(level,below,(dried&&d<Sabkhas.DRIED_DEPTH?WorldgenContent.DRIED_MUD:Blocks.MUD).defaultBlockState());
        }
        if(flooded) return;
        SurfacePlants.sabkha(level,above,cover,feature);
        if(!level.getBlockState(above).isAir()) return;
        switch(feature) {
            case CRACK -> crack(level,base,ground.layers());
            case DUNE -> {
                for(int i=1;i<=ground.layers();i++) {
                    if(!level.getBlockState(base.above(i)).isAir()) break;
                    set(level,base.above(i),sand);
                }
            }
            default -> {}
        }
    }
    /** A desiccation crack, {@code depth} blocks deep (one or two), cut down from the dried flat's top at {@code base}: open
     *  air, a block wide, its floor the dried mud a one-block crack stops in or the wet mud a two-block crack reaches. Cut
     *  only where it stays dry: never where water stands beside any block it would open, or over it, so the sea's edge, a
     *  creek or a neighbour's standing water never runs into a crack; and only down through the flat's own mud, so a crack
     *  never opens onto a cave or a hollow under it. A crack cut shallower than the rule asks is still a crack. */
    static void crack(WorldGenLevel level,BlockPos base,int depth) {
        int cut=0;
        for(int d=0;d<Math.clamp(depth,1,2);d++) {
            var at=base.below(d);
            var state=level.getBlockState(at);
            if(!state.is(WorldgenContent.DRIED_MUD)&&!state.is(Blocks.PACKED_MUD)&&!state.is(Blocks.MUD)) break;
            // The floor under the deepest cut must hold: mud or ground, never air or water.
            var under=level.getBlockState(at.below());
            if(!under.getFluidState().isEmpty()||!WorldgenContent.blocksMotion(under)) break;
            boolean wet=false;
            for(var side:Direction.Plane.HORIZONTAL) {
                var beside=at.relative(side);
                if(!sideAvailable(level,at,beside)||!level.getFluidState(beside).isEmpty()) {wet=true;break;}
            }
            if(wet) break;
            cut++;
        }
        for(int d=0;d<cut;d++) set(level,base.below(d),Blocks.AIR.defaultBlockState());
    }
    private static boolean soil(BlockState state) {
        return state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)||state.is(BlockTags.SAND)||state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.MYCELIUM)||state.is(Blocks.DIRT)
                ||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.PODZOL)||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.MUD)
                ||state.is(Blocks.SAND)||state.is(Blocks.RED_SAND);
    }
    static boolean natural(BlockState state) {
        return !state.hasBlockEntity()&&(state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)
                ||state.is(BlockTags.SAND)||state.is(BlockTags.TERRACOTTA)||state.is(Blocks.GRAVEL)
                ||state.is(RockContent.GRAVELS_TAG)||state.is(WorldgenContent.HALITE)||state.is(WorldgenContent.GYPSUM)||state.is(WorldgenContent.TRAVERTINE)
                ||state.is(Blocks.CALCITE)||state.is(Blocks.SMOOTH_QUARTZ)||state.is(Blocks.BASALT)
                ||state.is(Blocks.SMOOTH_BASALT)||state.is(Blocks.BLACKSTONE)||state.is(Blocks.SULFUR)
                ||state.is(Blocks.CINNABAR)||state.is(Blocks.MAGMA_BLOCK));
    }
    /** R273. Quicksand, over this chunk's share of every patch {@link Quicksand} puts here. It runs LAST of the surface
     *  accents and after every vanilla feature, for two reasons. It is the last word on a column: a patch may lie on a
     *  river bar, a delta, a seep, a tidal flat, a sabkha, a playa floor or a dune hollow, and whichever of those
     *  dressed the ground first, the ground that is quicksand is quicksand. And a patch carries NO PLANT -- that is half
     *  of what makes it readable from a distance -- which can only be true of a pass that runs after the features have
     *  put their plants down.
     *
     *  Every write is inside its own column and inside its own chunk. The loose ground is replaced from the top down for
     *  as many blocks as the patch is deep there, one at the ragged rim and up to {@link Quicksand#MAX_DEPTH} in the
     *  middle, and the replacement STOPS at the first thing under it that is not loose ground -- rock, a carver's hole,
     *  a structure, a bog's peat, an obsidian flow's glass -- so a patch can never open a hole in anything or hang over
     *  one. Nothing is written inside a structure, under water deeper than {@link Quicksand#DROWN} blocks, or on a
     *  column whose top block is not the loose ground the rule says is there. */
    static void quicksand(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,List<BoundingBox> protectedBoxes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            var patch=Quicksand.at(model,s,bx,bz);
            if(patch==null) continue;
            int y=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
            if(y<=level.getMinY()+6||y>=level.getMaxY()-6) continue;
            var base=new BlockPos(bx,y,bz);
            if(protectedBoxes.stream().anyMatch(box->box.intersects(new BoundingBox(bx,y-Quicksand.MAX_DEPTH,bz,bx,y+2,bz)))) continue;
            if(!loose(level.getBlockState(base))) continue;
            var above=base.above();var cover=level.getBlockState(above);
            if(!SurfacePlants.quicksandCover(cover)) continue;
            // Never a drowning trap: a patch under more than a couple of blocks of water is not laid at all, which the
            // rule says too, but the WORLD's water is what a player would swim in and so the world's is what is asked.
            int water=0;
            for(var up=base.above();water<=Quicksand.DROWN&&!level.getFluidState(up).isEmpty();up=up.above()) water++;
            if(water>Quicksand.DROWN) continue;
            // How deep the patch may really go here: down through loose ground only, and NEVER over a hole. A carver
            // opens its passages before this pass runs, so the soil under a patch can have nothing beneath it, and
            // quicksand laid over that would be the hidden fall the requirement forbids -- a body would sink through
            // the patch and out of the bottom of the world's ground. So the block under the deepest quicksand must be
            // one that stops a body; where it is not, the patch is laid a block shallower, standing on the ground that
            // does.
            int deep=0;
            while(deep<patch.depth()&&loose(level.getBlockState(base.below(deep)))) deep++;
            while(deep>0&&!WorldgenContent.blocksMotion(level.getBlockState(base.below(deep)))) deep--;
            if(deep==0) continue;
            var sand=WorldgenContent.QUICKSAND.defaultBlockState();
            for(int d=0;d<deep;d++) set(level,base.below(d),sand);
            // Nothing grows on it, and no snow lies on it: a patch is wet, moving ground.
            if(!cover.getFluidState().isEmpty()) continue;
            clearPlants(level,above,cover);
            if(level.getBlockState(above).is(Blocks.SNOW)||level.getBlockState(above).is(WorldgenContent.SALT_PILE))
                set(level,above,Blocks.AIR.defaultBlockState());
        }
    }
    /** The loose ground quicksand may take, and the ground it may stand on: soil, sand, gravel, clay and the crusts a
     *  salt flat, a playa and a sabkha carry. Never rock and never anything another landform built, which is what stops
     *  a patch eating a bog's peat, a flow's glass or a terrace's travertine, and what stops it hanging over a hole a
     *  carver opened. */
    static boolean loose(BlockState state) {
        return !state.hasBlockEntity()&&(state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)||state.is(BlockTags.SAND)
                ||state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG)||state.is(Blocks.MUD)||state.is(Blocks.CLAY)
                ||state.is(WorldgenContent.HALITE)||state.is(WorldgenContent.GYPSUM)||state.is(Blocks.PACKED_MUD)
                ||state.is(Blocks.CALCITE));
    }
    private static void set(WorldGenLevel level,BlockPos pos,BlockState state) {level.setBlock(pos,state,2);}
}
