package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.item.controller.DedicatedControllerItem;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Snapshot;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientMachineItemsTest {

    private static final ResourceLocation ID = ResourceLocation.parse("test:press");

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void marker(int epoch, int count, int start) {
        ClientMachineCatalog.receive(new Snapshot(epoch, count, ID, "", 0, start, 0, 0, List.of(), List.of()));
    }

    @Test
    void onlyACompleteCatalogHidesOrRestoresDedicatedItems() {
        var blueprint = mock(MachineBlueprintItem.class);
        when(blueprint.machineId()).thenReturn(ID);
        var controller = mock(DedicatedControllerItem.class);
        when(controller.entry()).thenReturn(new DedicatedControllerCatalog.Entry("press", ID, false, "", ID, ID, null));
        ClientMachineCatalog.logout(null);
        try {
            marker(1, 0, -1);
            assertFalse(ClientMachineItems.unavailable(blueprint));
            assertFalse(ClientMachineItems.unavailable(controller));
            marker(1, 0, -2);
            assertTrue(ClientMachineItems.unavailable(blueprint));
            assertTrue(ClientMachineItems.unavailable(controller));
            assertFalse(ClientMachineItems.unavailable(Items.STONE));

            marker(2, 1, -1);
            var origin = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
            ClientMachineCatalog.receive(new Snapshot(2, 1, ID, "", 0, 0, 1, 1, List.of(), List.of(origin)));
            assertTrue(ClientMachineItems.unavailable(blueprint));
            marker(2, 1, -2);
            assertFalse(ClientMachineItems.unavailable(blueprint));
            assertFalse(ClientMachineItems.unavailable(controller));
        } finally {
            ClientMachineCatalog.logout(null);
        }
    }
}
