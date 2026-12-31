package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.menu.TestMenuTypes;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.ResourceHatchStatusPayload;
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.storage.energy.EnergyAmount;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigInteger;
import java.util.List;

import static com.lw.modularmachine.machine.component.MultiChannelHostAndCapabilitiesTest.host;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnergyHatchStatusTest {

    @BeforeAll
    static void bootstrap() {
        MultiChannelHostAndCapabilitiesTest.bootstrap();
    }

    private static MachineHatchBlockEntity reload(MachineHatchBlockEntity source, HatchDefinition definition) {
        var registries = source.getLevel().registryAccess();
        var restored = host(definition);
        restored.loadWithComponents(source.saveWithoutMetadata(registries), registries);
        return restored;
    }

    private static void checkStatus(MachineHatchBlockEntity hatch, long amount) {
        var snapshot = MachinePayloads.resourceStatus(hatch);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), hatch.getLevel().registryAccess());
        try {
            MachinePayloads.RESOURCE_STATUS_CODEC.encode(buffer, snapshot);
            var decoded = MachinePayloads.RESOURCE_STATUS_CODEC.decode(buffer);
            assertEquals(hatch.resources().kind(), decoded.kind());
            assertEquals(amount, decoded.amount());
            assertEquals(2048, decoded.capacity());
            assertEquals(hatch.resources().energy().transferLimit(), decoded.transferLimit());
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }

    private static void consume(ResourceHatchComponent channel, long amount) {
        try (var lease = channel.energy().acquire(channel.resourceRevision())) {
            assertTrue(lease.extractExact(amount));
            lease.resolve(true);
            lease.publish();
        }
    }

    @Test
    void inputReportsTheWholeBalanceWhileTheStoreRetainsTheFraction() {
        var builder = HatchBuilder.create("battery");
        var smaller = builder.energyInput("power", 2048, 4096).build();
        for (var total : List.of(EnergyAmount.of(4096), new EnergyAmount(BigInteger.valueOf(8191), BigInteger.TWO))) {
            var original = host(builder.energyInput("power", 4096).build());
            assertEquals(total, original.resources().energy().receiveEnergyAmount(total, false));
            var hatch = reload(reload(original, smaller), smaller);
            var energy = hatch.resources().energy();
            assertEquals(total, energy.exactStored());
            assertEquals(0, energy.receiveEnergy(1, false));
            checkStatus(hatch, total.floorLong());
            consume(hatch.resources(), 2049);
            assertEquals(1, energy.receiveEnergy(1, false));
            var balance = total.subtract(EnergyAmount.of(2048));
            checkStatus(hatch, balance.floorLong());
            assertEquals(balance, reload(hatch, smaller).resources().energy().exactStored());
        }
    }

    @Test
    void outputRejectsNewProductionUntilTheExcessIsDrained() {
        var builder = HatchBuilder.create("battery");
        var original = host(builder.energyOutput("power", 4096).build());
        try (var lease = original.resources().energy().acquire(original.resources().resourceRevision())) {
            assertTrue(lease.insertExact(4096));
            lease.resolve(true);
            lease.publish();
        }
        var smaller = builder.energyOutput("power", 2048, 4096).build();
        var hatch = reload(original, smaller);
        checkStatus(hatch, 4096);
        var channel = hatch.resources();
        try (var lease = channel.energy().acquire(channel.resourceRevision())) {
            assertFalse(lease.insertExact(1));
        }
        assertEquals(2049, channel.energy().extractEnergy(2049, false));
        checkStatus(hatch, 2047);
        try (var lease = channel.energy().acquire(channel.resourceRevision())) {
            assertTrue(lease.insertExact(1));
            lease.resolve(true);
            lease.publish();
        }
        checkStatus(reload(hatch, smaller), 2048);
    }

    @Test
    void currentMenuReceivesInitialExcessAndOneUpdatePerChange() throws ReflectiveOperationException {
        var builder = HatchBuilder.create("battery");
        var original = host(builder.energyInput(4096).build());
        assertEquals(4096, original.resources().energy().receiveEnergy(4096, false));
        var hatch = reload(original, builder.energyInput(2048).build());
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(hatch.getLevel());
        var menu = TestMenuTypes.construct(MachineMenu.RESOURCE, () -> new MachineResourceMenu(5, new Inventory(viewer), hatch));
        // Initialize the message types before mocking their factory.
        var type = MachinePayloads.RESOURCE_STATUS_TYPE;
        try (var network = mockStatic(MachineNetwork.class)) {
            menu.broadcastChanges();
            network.verifyNoInteractions();
            viewer.containerMenu = menu;
            menu.broadcastChanges();
            menu.broadcastChanges();
            consume(hatch.resources(), 1);
            menu.broadcastChanges();
            menu.broadcastChanges();

            var sent = ArgumentCaptor.forClass(ResourceHatchStatusPayload.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), sent.capture()), times(2));
            menu.acceptStatus(sent.getAllValues().getFirst());
            assertEquals(4096, menu.status().amount());
            assertEquals(2048, menu.status().capacity());
            menu.acceptStatus(sent.getAllValues().getLast());
            assertEquals(4095, menu.status().amount());
            assertEquals(2048, menu.status().capacity());
        }
    }

    @Test
    void combinedGaugeKeepsBothInitialAndUpdatedExcess() {
        var builder = HatchBuilder.create("battery").energyOutput("supply", 2048);
        var original = host(builder.energyInput("power", 4096).build());
        assertEquals(4096, original.resources("power").energy().receiveEnergy(4096, false));
        var hatch = reload(original, builder.energyInput("power", 2048).build());
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(hatch.getLevel());
        var plan = HatchItemSlots.capture(hatch).plan();
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, hatch.definition(), hatch.getLevel().registryAccess());
        client.accept(server.open());
        server.broadcast(1, update -> assertNull(client.accept(update)));
        assertEquals(4096, client.integer("gauge_power.amount"));
        assertEquals(2048, client.integer("gauge_power.capacity"));
        consume(hatch.resources("power"), 1);
        server.broadcast(2, update -> assertNull(client.accept(update)));
        assertEquals(4095, client.integer("gauge_power.amount"));
        assertEquals(2048, client.integer("gauge_power.capacity"));
    }

    @Test
    void excessDoesNotBypassStatusValidation() {
        var energy = HatchKind.ENERGY_INPUT;
        assertThrows(IllegalArgumentException.class, () -> status(energy, "a".repeat(33), 4096, 2048, 1, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(energy, "tiny", -1, 2048, 1, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(energy, "tiny", 4096, 0, 1, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(energy, "tiny", 4096, 2048, -1, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(energy, "tiny", 4096, 2048, 0, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(energy, "tiny", 4096, 2048, 1, new FluidStack(Fluids.WATER, 1)));
        assertThrows(IllegalArgumentException.class, () -> status(HatchKind.ITEM_INPUT, "tiny", 2, 1, 0, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(HatchKind.FLUID_INPUT, "tiny", 2, 1, 0, FluidStack.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> status(HatchKind.CHEMICAL_OUTPUT, "tiny", 2, 1, 0, FluidStack.EMPTY));
    }

    private static ResourceHatchStatusPayload status(HatchKind kind, String tier, long amount, long capacity, long rate, FluidStack fluid) {
        return new ResourceHatchStatusPayload(1, BlockPos.ZERO, kind, tier, amount, capacity, rate, fluid, ChemicalStackData.EMPTY);
    }
}
