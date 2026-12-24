package com.lw.modularmachine.menu.upgrade;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UpgradeBusOpenDataTest {

    private static final BlockPos POSITION = new BlockPos(-3012, 207, 4096);

    @Test
    void serverLayoutSurvivesEveryPhysicalAndWritableCombination() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int slots = 1; slots <= 18; slots++) {
                for (int writable = 1; writable <= slots; writable++) {
                    var server = new UpgradeBusMenu.OpenData(POSITION, slots, writable);
                    server.write(buffer);
                    assertEquals(server, UpgradeBusMenu.OpenData.read(buffer));
                    assertFalse(buffer.isReadable());
                    buffer.clear();
                }
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsLegacyPositionOnlyAndMalformedLayouts() {
        assertThrows(IllegalArgumentException.class, () -> UpgradeBusMenu.OpenData.read(null));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeBlockPos(POSITION);
            assertThrows(IllegalArgumentException.class, () -> UpgradeBusMenu.OpenData.read(buffer));
            for (int[] header : new int[][] { { 2, 3, 2 }, { 1, 0, 0 }, { 1, 3, 0 }, { 1, 2, 3 }, { 1, 19, 1 }, { 1, 255, 1 } }) {
                buffer.clear();
                buffer.writeByte(header[0]);
                buffer.writeBlockPos(POSITION);
                buffer.writeByte(header[1]);
                buffer.writeByte(header[2]);
                assertThrows(IllegalArgumentException.class, () -> UpgradeBusMenu.OpenData.read(buffer));
            }
            buffer.clear();
            new UpgradeBusMenu.OpenData(POSITION, 18, 1).write(buffer);
            buffer.writeByte(0);
            assertThrows(IllegalArgumentException.class, () -> UpgradeBusMenu.OpenData.read(buffer));
            buffer.writerIndex(buffer.writerIndex() - 2);
            assertThrows(IllegalArgumentException.class, () -> UpgradeBusMenu.OpenData.read(buffer));
        } finally {
            buffer.release();
        }
    }
}
