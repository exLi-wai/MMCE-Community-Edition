package com.lw.modularmachine.network.catalog;

import com.lw.modularmachine.api.preview.PreviewBlockData;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Segment;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Snapshot;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MachineJeiPayloadsTest {

    private static final ResourceLocation ID = ResourceLocation.parse("test:catalog");

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Standalone JUnit skips NeoForge's block registry bake.
        if (Block.BLOCK_STATE_REGISTRY.size() == 0) {
            for (var block : BuiltInRegistries.BLOCK) {
                block.getStateDefinition().getPossibleStates().forEach(Block.BLOCK_STATE_REGISTRY::add);
            }
        }
    }

    @Test
    void fixedPartsAndDynamicTemplatesRetainFullOffsetsAndCandidateTags() {
        var tag = new CompoundTag();
        tag.putString("label", "second candidate");
        var tags = List.of(PreviewBlockData.EMPTY, PreviewBlockData.of(tag));
        var states = List.of(Blocks.STONE.defaultBlockState(), Blocks.IRON_BLOCK.defaultBlockState());
        var offsets = List.of(
                BlockPos.ZERO,
                new BlockPos(33_554_431, 2047, -33_554_432),
                new BlockPos(33_554_432, 2048, -33_554_433),
                new BlockPos(1, 2, 3),
                new BlockPos(-33_554_433, -2048, 33_554_432),
                new BlockPos(Integer.MIN_VALUE, -2049, Integer.MAX_VALUE),
                new BlockPos(Integer.MAX_VALUE, 4096, Integer.MIN_VALUE),
                new BlockPos(-1, 0, 1));
        var parts = offsets.stream().map(offset -> new Part(offset, states, tags)).toList();
        var segment = new Segment("layers", 1, 2, new BlockPos(0, 2048, 0), new BlockPos(0, 1, 0), 1, 1, 1);
        var packet = new Snapshot(1, 1, ID, "", 0, 0, parts.size(), 5, List.of(segment), parts);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            MachineJeiPayloads.CODEC.encode(buffer, packet);
            buffer.writeInt(0x12345678);
            assertEquals(packet, MachineJeiPayloads.CODEC.decode(buffer));
            assertEquals(0x12345678, buffer.readInt());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void truncatedContinuationCannotPublishAnIncompleteGeneration() {
        var origin = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
        var next = new Part(new BlockPos(1, 2048, 3), List.of(Blocks.IRON_BLOCK.defaultBlockState()));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ClientMachineCatalog.receive(marker(1, -1));
            ClientMachineCatalog.receive(new Snapshot(1, 1, ID, "", 0, 0, 1, 1, List.of(), List.of(origin)));
            ClientMachineCatalog.receive(marker(1, -2));
            var published = ClientMachineCatalog.machines();
            assertEquals(List.of(origin), published.get(ID).parts());

            ClientMachineCatalog.receive(marker(2, -1));
            ClientMachineCatalog.receive(new Snapshot(2, 1, ID, "", 0, 0, 2, 2, List.of(), List.of(origin)));
            MachineJeiPayloads.CODEC.encode(buffer, new Snapshot(2, 1, ID, "", 0, 1, 2, 2, List.of(), List.of()));
            int headerBytes = buffer.readableBytes();
            buffer.clear();
            MachineJeiPayloads.CODEC.encode(buffer, new Snapshot(2, 1, ID, "", 0, 1, 2, 2, List.of(), List.of(next)));
            buffer.writerIndex(headerBytes + 2 * Integer.BYTES);
            assertThrows(IndexOutOfBoundsException.class, () -> MachineJeiPayloads.CODEC.decode(buffer));
            assertThrows(IllegalArgumentException.class, () -> ClientMachineCatalog.receive(marker(2, -2)));
            assertSame(published, ClientMachineCatalog.machines());
        } finally {
            ClientMachineCatalog.logout(null);
            buffer.release();
        }
    }

    @Test
    void onlyCompleteGenerationsReplaceTheControllerTint() {
        var origin = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
        try {
            for (int epoch = 1; epoch <= 2; epoch++) {
                ClientMachineCatalog.receive(marker(epoch, -1));
                ClientMachineCatalog.receive(new Snapshot(epoch, 1, ID, "", epoch, 0, 1, 1, List.of(), List.of(origin)));
                if (epoch == 2) {
                    assertEquals(1, ClientMachineCatalog.color(ID));
                }
                ClientMachineCatalog.receive(marker(epoch, -2));
                assertEquals(epoch, ClientMachineCatalog.color(ID));
            }
        } finally {
            ClientMachineCatalog.logout(null);
        }
    }

    private static Snapshot marker(long epoch, int start) {
        return new Snapshot(epoch, 1, ID, "", 0, start, 0, 0, List.of(), List.of());
    }

    private static MachineJeiPayloads.Snapshot snapshot(String key) {
        return new MachineJeiPayloads.Snapshot(1, 1, ID, key, 0, 0, 0, 0, List.of(), List.of());
    }

    @Test
    void catalogKeepsTheEntireTranslationKeyAndRejectsOversizedPackets() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (int length : new int[] { 1, 511, 512 }) {
                var packet = snapshot("机".repeat(length));
                MachineJeiPayloads.CODEC.encode(buffer, packet);
                assertEquals(packet, MachineJeiPayloads.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
            String invalid = "a".repeat(513);
            assertThrows(IllegalArgumentException.class, () -> snapshot(invalid));
            buffer.writeVarLong(1);
            buffer.writeVarInt(1);
            buffer.writeResourceLocation(ID);
            buffer.writeUtf(invalid);
            var failure = assertThrows(DecoderException.class, () -> MachineJeiPayloads.CODEC.decode(buffer));
            for (String expected : List.of(ID.toString(), "$.translation_key", "513", "512")) {
                assertTrue(failure.getMessage().contains(expected), failure.getMessage());
            }
        } finally {
            buffer.release();
        }
    }
}
