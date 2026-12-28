package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.registry.ConfigurationTypes;

import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static com.lw.modularmachine.machine.configuration.ConfigurationCardService.fitsInventory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurationSnapshotTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:factory");

    @Test
    void predictedBytesMatchTheFactoryStreamIncludingUtfAndVarInts() {
        var rows = IntStream.range(0, 129)
                .mapToObj(
                        i -> new FactoryThreadPreset.Thread(
                                "通道" + i + "号".repeat(42),
                                i == 0 ? longRecipe() : i % 2 == 1 ? null : ResourceLocation.parse("mmcece:iron"),
                                i != 0,
                                -73,
                                i == 0 ? Integer.MAX_VALUE : i + 1))
                .toList();
        for (var preset : List.of(new FactoryThreadPreset(List.of()), new FactoryThreadPreset(rows))) {
            var card = ConfigurationSnapshot.of(new FactoryThreadConfigurationData(MACHINE, preset));
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                ConfigurationTypes.CARD.streamCodec().encode(buffer, card);
                assertEquals(buffer.readableBytes(), ConfigurationTypes.CARD.wireBytes(card));
                assertEquals(card, ConfigurationTypes.CARD.streamCodec().decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void aSharedMaximumLengthLockIsCountedForEveryRowWithoutBufferAllocation() {
        var recipe = longRecipe();
        var rows = IntStream.range(0, 65536).mapToObj(i -> new FactoryThreadPreset.Thread("t" + i, recipe, true, 0, 1))
                .toList();
        var large = ConfigurationSnapshot.of(new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(rows.subList(0, 4096))));
        assertTrue(ConfigurationTypes.CARD.wireBytes(large) > (128L << 20));
        var overflowing = ConfigurationSnapshot.of(new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(rows)));
        assertTrue(ConfigurationTypes.CARD.wireBytes(overflowing) > Integer.MAX_VALUE);
        assertFalse(fitsInventory(ConfigurationTypes.CARD.wireBytes(overflowing) + 64, ConfigurationTypes.CARD.wireBytes(overflowing) + 5, true, 2048));
    }

    @Test
    void directDeliveryDependsOnCompressionAndSplitSupport() {
        long component = 3_147_201;
        long stack = component + 5;
        long inventory = stack + 49;
        assertFalse(fitsInventory(inventory, stack, false, 2));
        assertTrue(fitsInventory(inventory, stack, true, 2));
        assertTrue(fitsInventory(inventory, stack, false, 4));
        assertFalse(fitsInventory(inventory, stack, false, 0));
        assertFalse(fitsInventory(9L << 20, stack, true, 0));
        assertTrue(fitsInventory(9L << 20, stack, true, 128));
    }

    @Test
    void fullInventoryAndPacketFramingMustFitTheReassemblyLimit() {
        assertFalse(fitsInventory(Long.MAX_VALUE, 1, true, 2048));
        assertFalse(fitsInventory(1024, Long.MAX_VALUE, true, 2048));
        assertFalse(fitsInventory(-1, 0, false, 0));
        long component = 134_217_727;
        assertFalse(fitsInventory(component + 54, component + 5, true, 128));
        assertFalse(fitsInventory(component, 1024, true, 128));
        assertTrue(fitsInventory(127L << 20, 1024, true, 128));
        // At 2.5 MiB the splitter sends the unused end of the 4 MiB backing array.
        assertFalse(fitsInventory(5L << 19, 1024, false, 3));
    }

    @Test
    void uncompressedFramesCannotLandOnTheUnsplitTwoMiBBoundary() {
        long limit = 2L << 20;
        assertTrue(fitsInventory(limit - 64, limit - 128, false, 0));
        assertFalse(fitsInventory(limit - 1, 1024, false, 128));
        assertFalse(fitsInventory(limit + 64, limit - 3, false, 128));
        assertFalse(fitsInventory(limit + 64, limit - 7, false, 128));
        assertTrue(fitsInventory(limit + 64, limit, false, 128));
    }

    private static ResourceLocation longRecipe() {
        return ResourceLocation.parse("mmcece:" + "a".repeat(32767 - "mmcece:".length()));
    }
}
