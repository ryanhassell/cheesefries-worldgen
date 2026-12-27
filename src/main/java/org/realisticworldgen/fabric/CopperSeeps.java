package org.realisticworldgen.fabric;

import java.util.BitSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;

/** Short weathering trails on exposed rock, starting one wall block out from real copper. */
final class CopperSeeps {
    private CopperSeeps() {}
    static final int LIMIT=3;
    static final String KEY="message."+RealisticWorldgen.ID+".copper_seep.";
    private static final int[] DX={1,0,-1,0},DZ={0,1,0,-1};

    static boolean stain(BlockState s) {return s.is(GossanContent.GREEN)||s.is(GossanContent.BLUE);}

    // Direction stays within one chunk, including the air cell in front of the face.
    static boolean inside(int i,int dx,int dz) {
        int x=(i&15)+dx*2,z=(i>>4)+dz*2;
        return x>=0&&z>=0&&x<16&&z<16;
    }

    static boolean intact(BlockState state) {
        return DepositBlocks.host(state)&&!state.is(Blocks.CINNABAR)&&!state.is(Blocks.CALCITE)
                &&!state.is(GreisenContent.GREISEN)&&state.getFluidState().isEmpty();
    }

    private static int height(int[] tops,int i,int x,int z,DepositBlocks.Top top) {
        if(tops[i]==Integer.MIN_VALUE) tops[i]=top.at(x,z);
        return tops[i];
    }

    /** Called only for successful shallow copper writes, after the existing surface features. */
    static boolean trail(int i,int x,int y,int z,Deposit body,int floor,int[] tops,DepositBlocks.Top top,
                         BitSet claimed,DepositBlocks.Store store,SurfaceProspecting.Dry dry,BitSet occupied) {
        if(y<=floor||body.type.ore!=Deposits.Ore.COPPER) return false;
        long draw=HillsideFloat.draw(body.seed^0x53454550L,x-(int)Math.floor(body.x),z-(int)Math.floor(body.z));
        for(int k=0;k<4;k++) {
            int d=((int)draw+k)&3,dx=DX[d],dz=DZ[d];
            if(!inside(i,dx,dz)) continue;
            int j=i+dx+16*dz,front=j+dx+16*dz;
            int wx=x+dx,wz=z+dz,fx=wx+dx,fz=wz+dz;
            if(occupied.get(j)||height(tops,front,fx,fz,top)>y-2||height(tops,j,wx,wz,top)<=y) continue;
            // The original winning ore must still be there. Nothing from a neighbouring deposit can stand in.
            if(HostOreContent.oreOf(store.get(x,y,z).getBlock())!=Deposits.Ore.COPPER
                    ||body.part(x,y,z)!=Deposits.Part.ORE) return false;
            if(stain(store.get(wx,y+1,wz))) continue;
            int length=0;
            int wanted=2+(int)((draw>>>9)&1);
            for(int n=0;n<wanted&&y-n>=floor;n++) {
                int wy=y-n;
                if(claimedAt(claimed,floor,j,wy)||!store.get(fx,wy,fz).isAir()
                        ||!intact(store.get(wx,wy,wz))||body.part(wx,wy,wz)!=Deposits.Part.NONE) break;
                length++;
            }
            if(length<2) continue;
            var block=dry.at(wx,wz)?GossanContent.BLUE:GossanContent.GREEN;
            for(int n=0;n<length;n++) store.set(wx,y-n,wz,block.defaultBlockState());
            // One trail, with a gap before another. Index guards prevent wraparound at row ends.
            occupied.set(j);
            for(int n=0;n<4;n++) {
                int u=(j&15)+DX[n],v=(j>>4)+DZ[n];
                if(u>=0&&u<16&&v>=0&&v<16) occupied.set(u+16*v);
            }
            return true;
        }
        return false;
    }
    private static boolean claimedAt(BitSet claims,int floor,int i,int y) {
        return claims!=null&&claims.get((y-floor)*256+i);
    }

    enum Mark {SINGLE,HEAD,TRAIL}

    @FunctionalInterface interface Face {BlockState get(int x,int y,int z);}

    /** Read only the contiguous, exposed stain on the clicked face. Never probe behind the wall. */
    static Mark read(BlockState state,BlockPos pos,Direction face,Face view) {
        if(!face.getAxis().isHorizontal()) return Mark.SINGLE;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ(),fx=x+face.getStepX(),fz=z+face.getStepZ();
        if((x>>4)!=(fx>>4)||(z>>4)!=(fz>>4)||!view.get(fx,y,fz).isAir()) return Mark.SINGLE;
        // If the upper edge is covered we cannot tell whether the stain continues.
        if(!view.get(fx,y+1,fz).isAir()) return Mark.SINGLE;
        if(view.get(x,y+1,z).is(state.getBlock())) return Mark.TRAIL;
        if(view.get(fx,y-1,fz).isAir()&&view.get(x,y-1,z).is(state.getBlock())) return Mark.HEAD;
        return Mark.SINGLE;
    }

    static boolean log(ItemStack lens,BlockPos pos) {
        var notes=FieldSurvey.read(lens);
        var stain=new FieldSurvey.Sample(FieldSurvey.Clue.STAIN,pos);
        if(notes==null||notes.second()!=null||FieldSurvey.conflict(notes.first(),stain)!=null) return false;
        FieldSurvey.record(lens,stain);
        return true;
    }

    static Component describe(Mark mark,BlockPos pos,ItemStack lens) {
        if(mark==Mark.HEAD&&!lens.isEmpty()&&lens.is(GoldPanContent.HAND_LENS)&&log(lens,pos))
            return Component.translatable(KEY+"logged");
        return Component.translatable(KEY+switch(mark) {case SINGLE->"single";case HEAD->"head";case TRAIL->"trail";});
    }

    static boolean brush(ItemStack stack,BlockState state,BlockPos pos,Player player,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND||!stack.is(Items.BRUSH)||!stain(state)) return false;
        if(player instanceof ServerPlayer server) {
            if(server.isSpectator()||server.isUsingItem()||server.getCooldowns().isOnCooldown(stack)) return true;
            var ray=server.pick(server.blockInteractionRange(),1f,false);
            if(!(ray instanceof BlockHitResult hit)||!HandLensItem.sees(pos,hit)) return true;
            var level=server.level();
            var mark=read(state,pos,hit.getDirection(),(x,y,z)->level.getBlockState(new BlockPos(x,y,z)));
            var lens=level.dimension()==Level.OVERWORLD&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                    ?server.getOffhandItem():ItemStack.EMPTY;
            FieldSurvey.feedback(server,pos,describe(mark,pos,lens),switch(mark) {
                case SINGLE -> LensCue.Tier.NEUTRAL;
                case TRAIL -> LensCue.Tier.TRACE;
                case HEAD -> LensCue.Tier.CLEAR;
            });
            server.getCooldowns().addCooldown(stack,10);
        }
        return true;
    }
}
