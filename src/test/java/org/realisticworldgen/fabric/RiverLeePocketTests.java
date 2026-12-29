package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverLeePocketTests {
    @BeforeAll static void init() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Channel implements BlockGetter {
        final BlockPos from = new BlockPos(4346, 84, -2446);
        final int ux, uz;
        final String[] rows;
        int reads;

        Channel(int ux, int uz, String... rows) {
            this.ux = ux;
            this.uz = uz;
            this.rows = rows;
        }

        BlockPos at(int d, int side) {
            return from.offset(ux*d-uz*side, 0, uz*d+ux*side);
        }

        long pocket() {
            long found = RiverLee.pocketNear(this, from, ux, uz, -uz, ux);
            assertTrue(reads <= 15, "exceeded the lee search budget");
            return found;
        }

        @Override public BlockState getBlockState(BlockPos p) {
            reads++;
            assertEquals(from.getY(), p.getY());
            int x = p.getX()-from.getX(), z = p.getZ()-from.getZ();
            int d = ux*x+uz*z, side = ux*z-uz*x;
            return switch (rows[d-1].charAt(2+side)) {
                case '#' -> Blocks.TUFF.defaultBlockState();
                case '.' -> Blocks.AIR.defaultBlockState();
                case '~' -> Blocks.WATER.defaultBlockState();
                default -> throw new AssertionError(p);
            };
        }

        @Override public FluidState getFluidState(BlockPos p) {return getBlockState(p).getFluidState();}
        @Override public BlockEntity getBlockEntity(BlockPos p) {throw new AssertionError(p);}
        @Override public int getMinY() {return -64;}
        @Override public int getHeight() {return 384;}
    }

    @Test void aTwoDeepBoulderIsNotItsOwnShelter() {
        for (int ux : new int[]{-1,0,1}) for (int uz : new int[]{-1,0,1}) {
            if (Math.abs(ux)+Math.abs(uz)!=1) continue;
            var channel = new Channel(ux,uz,"~~##~","~~##~","~~~~~","~~~~~");
            assertEquals(Long.MIN_VALUE,channel.pocket());
        }
    }

    @Test void skipAnOccupiedCellAndKeepTheNearestOpenSide() {
        var channel = new Channel(0,-1,"~~#~~","~###~","~~~~~","~~~~~");
        assertEquals(channel.at(1,1).asLong(),channel.pocket());
    }

    @Test void dryAirIsNotAStationEvenWhenItHasNoCollision() {
        var dry = new Channel(0,-1,"~~.~~","~~#~~","~~~~~","~~~~~");
        assertEquals(Long.MIN_VALUE,dry.pocket());
        var highBank = new Channel(0,-1,"~~~~~","~~.~~","~~#~~","~~~~~");
        assertEquals(Long.MIN_VALUE,highBank.pocket());
    }

    @Test void rejectedPocketDoesNotSendTheFallbackAcrossAnUnloadedEdge() {
        var from = new BlockPos(8, 84, 0);
        var channel = (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "hasChunk" -> (int)args[1] == 0;
                    case "getBlockState" -> {
                        var p = (BlockPos)args[0];
                        assertTrue(p.getZ() >= 0, "unloaded read");
                        yield (p.getZ() == 0 && p.getX() <= 7 ? Blocks.TUFF : Blocks.WATER).defaultBlockState();
                    }
                    default -> throw new AssertionError(method);
                });
        assertEquals(Long.MIN_VALUE, RiverLee.pocketNear(channel, from, -1, 0, 0, -1));
    }

    @Test void ordinaryOpenPocketsKeepTheirSearchOrderAndReach() {
        var open = new Channel(0,-1,"~~~~~","~~~~~","~~~~~","~~~~~");
        assertEquals(Long.MIN_VALUE,open.pocket());
        assertEquals(15,open.reads);
        var far = new Channel(0,-1,"~~~~~","~~~~~","~~~~~","#~~~~");
        assertEquals(far.at(3,-2).asLong(),far.pocket());
        var single = new Channel(0,-1,"~~~~~","~~#~~","~~~~~","~~~~~");
        assertEquals(single.at(1,0).asLong(),single.pocket());
    }
}
