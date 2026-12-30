package com.lw.modularmachine.network.gui;

import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ResultCode;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.lw.modularmachine.network.gui.MenuModulePayloads.*;
import static org.junit.jupiter.api.Assertions.*;

final class MenuModulePayloadsTest {

    private final UUID id = UUID.randomUUID();
    private final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());

    @AfterEach
    void release() {
        buffer.release();
    }

    private <T> T roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T message) {
        codec.encode(buffer, message);
        var decoded = codec.decode(buffer);
        assertFalse(buffer.isReadable());
        return decoded;
    }

    @Test
    void opensWithPhysicalPlanAndResyncKeepsSessionIdentity() {
        var descriptor = new ModuleDescriptor(ResourceLocation.parse("mmcece:auto_io"), "main", 0, 1);
        var open = new MenuOpenData(48, id, 9, List.of(descriptor), SlotPlan.itemHatch(8192, 256, true));
        assertEquals(open, roundTrip(OPEN_CODEC, open));
        var request = new ModuleResyncRequest(48, id, 9, 0, Long.MAX_VALUE);
        assertEquals(request, roundTrip(RESYNC_CODEC, request));
        assertEquals(1, VERSION);
    }

    @Test
    void maximumStateAndActionAndEveryResultCodeRoundTrip() {
        byte[] state = new byte[8192];
        byte[] bytes = new byte[1024];
        state[8191] = 19;
        bytes[1023] = 42;
        var update = roundTrip(STATE_CODEC, new ModuleStateUpdate(72, id, 11, ModuleDescriptor.MAX_MODULES - 1, 123, true, state));
        assertEquals(72, update.containerId());
        assertEquals(id, update.session());
        assertEquals(11, update.generation());
        assertEquals(ModuleDescriptor.MAX_MODULES - 1, update.moduleIndex());
        assertEquals(123, update.revision());
        assertTrue(update.fullSnapshot());
        assertArrayEquals(state, update.payload());
        var action = roundTrip(ACTION_CODEC, new ModuleActionRequest(99, id, 9, 16, 65535, 4, 7, bytes));
        assertEquals(99, action.containerId());
        assertEquals(id, action.session());
        assertEquals(9, action.generation());
        assertEquals(16, action.moduleIndex());
        assertEquals(65535, action.actionId());
        assertEquals(4, action.expectedRevision());
        assertEquals(7, action.sequence());
        assertArrayEquals(bytes, action.payload());
        for (var code : ResultCode.values()) {
            var result = roundTrip(RESULT_CODEC, new ModuleActionResult(99, id, 9, 16, 7, code, 5, bytes));
            assertEquals(99, result.containerId());
            assertEquals(id, result.session());
            assertEquals(9, result.generation());
            assertEquals(16, result.moduleIndex());
            assertEquals(7, result.sequence());
            assertEquals(code, result.code());
            assertEquals(5, result.revision());
            assertArrayEquals(bytes, result.receipt());
        }
    }

    private void header(int indexOrCount) {
        buffer.clear();
        buffer.writeVarInt(2);
        buffer.writeUUID(id);
        buffer.writeVarLong(0);
        buffer.writeVarInt(indexOrCount);
    }

    @Test
    void rejectsOversizedOrNegativeLengthsBeforeReadingAnyBody() {
        for (int size : new int[] { -1, 8193, Integer.MAX_VALUE }) {
            header(0);
            buffer.writeVarLong(0);
            buffer.writeBoolean(true);
            buffer.writeVarInt(size);
            assertThrows(IllegalArgumentException.class, () -> STATE_CODEC.decode(buffer));
        }
        header(0);
        buffer.writeVarInt(1);
        buffer.writeVarLong(2);
        buffer.writeVarLong(3);
        buffer.writeVarInt(1025);
        assertThrows(IllegalArgumentException.class, () -> ACTION_CODEC.decode(buffer));
        header(0);
        buffer.writeVarLong(1);
        buffer.writeEnum(ResultCode.CONFLICT);
        buffer.writeVarLong(2);
        buffer.writeVarInt(1025);
        assertThrows(IllegalArgumentException.class, () -> RESULT_CODEC.decode(buffer));
    }

    @Test
    void rejectsUnknownEnumAndOutOfRangeIndicesAndLists() {
        header(ModuleDescriptor.MAX_MODULES + 1);
        assertThrows(IllegalArgumentException.class, () -> OPEN_CODEC.decode(buffer));
        header(0);
        buffer.writeVarInt(SlotPlan.MAX_SEGMENTS + 1);
        assertThrows(IllegalArgumentException.class, () -> OPEN_CODEC.decode(buffer));
        header(ModuleDescriptor.MAX_MODULES);
        buffer.writeVarLong(0);
        assertThrows(IllegalArgumentException.class, () -> RESYNC_CODEC.decode(buffer));
        header(0);
        buffer.writeVarLong(1);
        buffer.writeVarInt(4);
        assertThrows(IllegalArgumentException.class, () -> RESULT_CODEC.decode(buffer));
        assertThrows(IllegalArgumentException.class, () -> new ModuleActionRequest(1, id, 0, 0, 0, 0, 0, new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> new ModuleResyncRequest(1, id, -1, 0, 0));
    }
}
