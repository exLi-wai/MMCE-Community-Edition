package com.lw.modularmachine.network.selection;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.selection.RangedSelectionExportFile;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads.Begin;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads.Reply;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads.State;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RangedSelectionExportPayloadsTest {

    private static final UUID REQUEST = UUID.randomUUID();

    private static Begin begin(String name, boolean append) {
        return new Begin(REQUEST, ResourceLocation.parse("test:level"), name, append, MachineOrientation.IDENTITY, 1);
    }

    private static Reply saved(String name) {
        return new Reply(REQUEST, State.SAVED, 0, name, "mmcece/" + name + ".json", Component.literal("ok"));
    }

    @Test
    void oversizedWireStemsFailBeforeTheRestOfThePacketIsRead() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            String invalid = "a".repeat(117);
            buffer.writeUUID(REQUEST);
            buffer.writeResourceLocation(ResourceLocation.parse("test:level"));
            buffer.writeUtf(invalid);
            assertThrows(DecoderException.class, () -> RangedSelectionExportPayloads.BEGIN_CODEC.decode(buffer));
            buffer.clear();
            buffer.writeUUID(REQUEST);
            buffer.writeEnum(State.SAVED);
            buffer.writeVarInt(0);
            buffer.writeUtf(invalid);
            assertThrows(DecoderException.class, () -> RangedSelectionExportPayloads.REPLY_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void stemsRoundTripIndependentlyOfExtensionAndPath() {
        // Vanilla chat serialization initializes the item registry and reads mod
        // feature flags.
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (int length : new int[] { 96, 104, 105, 116 }) {
                String name = "生产线 " + "a".repeat(length - 4);
                assertEquals(name, RangedSelectionExportFile.targetName(name + ".json"));
                var request = begin(name, length > 96);
                RangedSelectionExportPayloads.BEGIN_CODEC.encode(buffer, request);
                assertEquals(request, RangedSelectionExportPayloads.BEGIN_CODEC.decode(buffer));
                var reply = saved(name);
                RangedSelectionExportPayloads.REPLY_CODEC.encode(buffer, reply);
                assertEquals(reply, RangedSelectionExportPayloads.REPLY_CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
            assertEquals("a".repeat(96), RangedSelectionExportFile.baseName("a".repeat(96) + ".JSON"));
            assertEquals("machine.json", begin("machine.json", true).name());
            assertThrows(IllegalArgumentException.class, () -> begin("a".repeat(97), false));
            assertThrows(IllegalArgumentException.class, () -> RangedSelectionExportFile.baseName("a".repeat(97) + ".json"));
            for (String invalid : new String[] { "a".repeat(117), "../path", "con", "bad.var", "dir/file", "a..b" }) {
                assertThrows(IllegalArgumentException.class, () -> RangedSelectionExportFile.targetName(invalid + ".json"));
                assertThrows(IllegalArgumentException.class, () -> begin(invalid, true));
                assertThrows(IllegalArgumentException.class, () -> saved(invalid));
            }
        } finally {
            buffer.release();
        }
    }
}
