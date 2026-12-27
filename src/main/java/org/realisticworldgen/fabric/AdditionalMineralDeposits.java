package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.Lithology.Unit;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RockFamily;

/** Small primary-rock lenses and two ancient heavy-mineral sands. Every trial reads only
 * the current chunk. No changes to the planet's material palette or saved deposit list. */
final class AdditionalMineralDeposits {
    private AdditionalMineralDeposits() {}

    enum Setting {
        SCHIST(Unit.GNEISS), CARBONATE(Unit.DOLOMITE), MANTLE(Unit.PERIDOTITE),
        PLACER(Unit.SANDSTONE), VEIN(Unit.GRANITE), FELSIC(Unit.TUFF), PEGMATITE(Unit.GRANITE);

        final Unit unit;
        Setting(Unit unit) {this.unit=unit;}

        boolean province(Province p) {
            return switch(this) {
                case SCHIST -> p==Province.METAMORPHIC;
                case CARBONATE -> p==Province.CARBONATE;
                case MANTLE -> p==Province.ULTRAMAFIC;
                case PLACER -> p==Province.SANDSTONE||p==Province.SEDIMENTARY;
                case VEIN,PEGMATITE -> p==Province.CRATON;
                case FELSIC -> p==Province.VOLCANIC;
            };
        }

        // The unit AND the actual rock have to agree. The unexpanded gneiss palette
        // shows plain stone. Admit it only in that facies, never greywacke or generic fill.
        boolean accepts(Unit bed,boolean expanded,Block block) {
            if(bed!=unit) return false;
            return switch(this) {
                case SCHIST -> expanded?block==RockContent.rock(RockFamily.GNEISS):block==Blocks.STONE;
                case CARBONATE -> block==RockContent.rock(RockFamily.LIMESTONE);
                case MANTLE -> block==OphioliteContent.PERIDOTITE;
                case PLACER -> block==Blocks.SANDSTONE;
                case VEIN,PEGMATITE -> block==Blocks.GRANITE;
                case FELSIC -> block==Blocks.TUFF;
            };
        }
    }

    enum Mineral {
        COBALTITE(Setting.SCHIST), GRAPHITE(Setting.SCHIST), KYANITE(Setting.SCHIST),
        BARITE(Setting.CARBONATE), CELESTINE(Setting.CARBONATE),
        RHODOCHROSITE(Setting.CARBONATE), PYROLUSITE(Setting.CARBONATE),
        MAGNESITE(Setting.MANTLE), ZIRCON(Setting.PLACER), MONAZITE(Setting.PLACER),
        MOLYBDENITE(Setting.VEIN), BISMUTHINITE(Setting.VEIN), TOPAZ(Setting.FELSIC),
        SPODUMENE(Setting.PEGMATITE), COLUMBITE(Setting.PEGMATITE), TOURMALINE(Setting.PEGMATITE);

        final Setting setting;
        final String id;
        Mineral(Setting setting) {this.setting=setting;this.id=name().toLowerCase(Locale.ROOT);}
        Block ore() {return AdditionalMinerals.ore(id);}
        Block rock() {
            return switch(setting) {
                case PLACER -> Blocks.SANDSTONE;
                case VEIN -> Blocks.GRANITE;
                default -> AdditionalMinerals.rock(AdditionalMinerals.host(id));
            };
        }

        int depth() {return this==PYROLUSITE?10:24;}
    }

    // Earlier field specimens take only even keys. Divide the other half by province.
    // This is one draw per chunk, irrespective of how many specimens share a setting.
    static Mineral select(Province province,long key) {
        if((key&3)!=1) return null;
        int n=(int)(key>>>8&255);
        return switch(province) {
            case METAMORPHIC -> n<72?Mineral.COBALTITE:n<176?Mineral.GRAPHITE:Mineral.KYANITE;
            case ULTRAMAFIC -> Mineral.MAGNESITE;
            case CARBONATE -> (key&4)!=0?null:n<80?Mineral.BARITE:n<144?Mineral.CELESTINE:
                    n<192?Mineral.RHODOCHROSITE:Mineral.PYROLUSITE;
            case CRATON -> (key&4)!=0?null:n<56?Mineral.MOLYBDENITE:n<96?Mineral.BISMUTHINITE:
                    n<152?Mineral.SPODUMENE:n<192?Mineral.COLUMBITE:Mineral.TOURMALINE;
            case SANDSTONE,SEDIMENTARY -> (key&12)!=0?null:n<160?Mineral.ZIRCON:Mineral.MONAZITE;
            case VOLCANIC -> (key&28)==0?Mineral.TOPAZ:null;
            default -> null;
        };
    }

    // Use the same half-open interval as PlanetGrid when a repeated wrapped
    // chunk is checked against the older physical-coordinate chromite sampler.
    static int origin(PlanetConfig config,int coordinate) {
        if(config.topology()!=PlanetConfig.Topology.WRAPPED) return coordinate;
        int side=config.side(),r=Math.floorMod(coordinate,side);
        return r>=side/2?r-side:r;
    }

    static Mineral district(PlanetModel model,int x,int z,long key) {
        if((key&3)!=1) return null;
        x=origin(model.config,x);
        z=origin(model.config,z);
        var kind=select(model.geology.at(x+8,z+8),key);
        if(kind==null) return null;
        // Keep the previous mantle pods and the later volcanic pass, including its
        // thundereggs. Rhyolite is a local body in tuff beyond the modern edifices.
        if(kind==Mineral.MAGNESITE&&ChromitePod.sample(model.seed,x,z)) return null;
        return model.volcanoes!=null&&VolcanicOres.reaches(model,x,z)?null:kind;
    }

    static void lay(PlanetModel model,Deposits deposits,int x0,int z0,int floor,DepositBlocks.Top top,
                    DepositBlocks.Store store,List<Deposit> nearby) {
        long key=FieldMineralDeposits.key(model,x0,z0);
        var kind=district(model,x0,z0,key);
        if(kind==null) return;
        if(kind==Mineral.MAGNESITE) for(var body:nearby)
            if(body.type==Deposits.Type.KIMBERLITE_PIPE) return;

        long shape=Noise.mix(key^0x574944454C454E53L);
        int base=Math.max(floor+2,model.config.seaLevel()+2);
        int tries=0;
        // Sample a quarter of the interior columns in a seeded order. Start a lens
        // behind an existing dry face with enough room for a player to stand.
        for(int i=0;i<25&&tries<5;i++) {
            int cell=(7*i+(int)(shape>>>32&255))%25;
            int x=x0+3+2*(cell%5)+(int)(shape>>>8&1);
            int z=z0+3+2*(cell/5)+(int)(shape>>>9&1);
            int roof=top.at(x,z);
            if(roof<=base||!store.openForRib(x,roof,z)) continue;
            for(var dir:Direction.Plane.HORIZONTAL) {
                int dx=dir.getStepX(),dz=dir.getStepZ(),a=x-dx,b=z-dz;
                if(!inside(x0,z0,x+dx*3,z+dz*3)) continue;
                int low=Math.max(base,roof-kind.depth());
                for(int y=Math.min(roof-1,top.at(a,b)+1);y>=low;y--) {
                    if(!store.get(a,y,b).isAir()||!store.get(a,y+1,b).isAir()
                            ||!store.get(a,y-1,b).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)) continue;
                    var bed=model.lithology.profile(x,z);
                    if(!kind.setting.accepts(bed.at(y),bed.expanded(y),store.get(x,y,z).getBlock())) continue;
                    var lens=new Lens(kind,x,y,z,dx,dz,Noise.mix(shape+tries));
                    if(place(model,deposits,lens,top,store,nearby)) return;
                    if(++tries>=5) break;
                }
                if(tries>=5) break;
            }
        }
        // Most contacts are still buried. Keep manganese oxide close to the weathered zone.
        for(int i=0;i<4;i++) {
            long roll=Noise.mix(shape+32+i);
            int x=x0+4+(int)(roll&7),z=z0+4+(int)(roll>>>3&7);
            int dx=(roll&64)==0?(x<x0+8?1:-1):0,dz=dx==0?(z<z0+8?1:-1):0;
            int depth=kind==Mineral.PYROLUSITE?4+(int)(roll>>>7&3):6+(int)(roll>>>7&15);
            int roof=top.at(x,z);
            if(roof-depth<base||!store.openForRib(x,roof,z)) continue;
            if(place(model,deposits,new Lens(kind,x,roof-depth,z,dx,dz,roll>>>12),top,store,nearby)) return;
        }
    }

    private static boolean inside(int x0,int z0,int x,int z) {
        return x>x0&&x<x0+15&&z>z0&&z<z0+15;
    }

    // A bed of heavy sand stays flat. Other lenses can step down one block.
    // At least one side of each rich cell is barren host in this same cross section.
    record Lens(Mineral kind,int x,int y,int z,int dx,int dz,long shape) {
        int length() {return 4+(int)(shape&3);}
        int width(int d) {return d==0||d==length()-1?1:1+(int)(shape>>>(d+3)&1);}
        int dip(int d) {return kind.setting!=Setting.PLACER&&(shape&4)!=0&&d>=length()/2?-1:0;}
        int height(int d,int w) {
            return kind.setting==Setting.PLACER||d==0||d==length()-1||Math.abs(w)==2?0:1;
        }
        boolean rich(int d,int w,int h) {
            if(d==0) return w==0&&h==0;
            if(d==length()-1||Math.abs(w)==2) return false;
            int pattern=(int)(shape>>>(12+4*d)&15);
            int side=(pattern&1)==0?-1:1;
            return switch(kind) {
                case GRAPHITE,ZIRCON,MONAZITE -> h==0&&(w==0||width(d)==2&&w==side&&pattern<6);
                case COBALTITE,COLUMBITE,TOPAZ,CELESTINE -> (d==2||pattern<7)
                        &&(w==0&&h==0||w==side&&width(d)==2&&h==0&&pattern<4);
                case SPODUMENE,KYANITE,BARITE -> w==0&&(d==2||pattern<10)&&(h==0||h==side&&pattern<6);
                default -> h==0&&(w==0||pattern<5&&w==side&&width(d)==2);
            };
        }
    }

    // Conserve earlier body envelopes, including barren gangue and rising lode traces.
    private static boolean reserved(List<Deposit> nearby,int x,int y,int z) {
        for(var d:nearby) {
            if(y+1<d.minY||y-1>d.maxY+VeinTraces.RISE) continue;
            if(CliffLodes.lode(d.type)||x>=d.minX&&x<=d.maxX&&z>=d.minZ&&z<=d.maxZ) return true;
        }
        return false;
    }

    /** The full lens must be in dry, unmodified country rock below the surface.
     * Refuse a partial contact before the first write. Even bare ends retain a rim. */
    static boolean place(PlanetModel model,Deposits deposits,Lens l,DepositBlocks.Top top,
                         DepositBlocks.Store store,List<Deposit> nearby) {
        int x0=l.x&~15,z0=l.z&~15;
        if(!inside(x0,z0,l.x+l.dx*(l.length()-1),l.z+l.dz*(l.length()-1))) return false;
        var rock=l.kind.rock();
        var ore=l.kind.ore();
        for(int pass=0;pass<2;pass++) for(int d=0;d<l.length();d++) {
            int span=l.width(d),y=l.y+l.dip(d);
            for(int w=-span;w<=span;w++) {
                int a=l.x+l.dx*d+l.dz*w,b=l.z+l.dz*d-l.dx*w,h=l.height(d,w);
                if(pass==0) {
                    if(!inside(x0,z0,a,b)) return false;
                    int roof=top.at(a,b);
                    if(roof<=y+h||!store.openForRib(a,roof,b)||reserved(nearby,a,y,b)
                            ||!l.kind.setting.province(model.geology.at(a,b))||deposits.zoneAt(a,b)!=null) return false;
                    var profile=model.lithology.profile(a,b);
                    for(int u=-h;u<=h;u++) {
                        var state=store.get(a,y+u,b);
                        if(!state.getFluidState().isEmpty()||!l.kind.setting.accepts(
                                profile.at(y+u),profile.expanded(y+u),state.getBlock())) return false;
                    }
                } else for(int u=-h;u<=h;u++) {
                    if(l.rich(d,w,u)) store.set(a,y+u,b,ore.defaultBlockState());
                    else if(rock!=Blocks.GRANITE&&rock!=Blocks.SANDSTONE) store.set(a,y+u,b,rock.defaultBlockState());
                }
            }
        }
        return true;
    }
}
