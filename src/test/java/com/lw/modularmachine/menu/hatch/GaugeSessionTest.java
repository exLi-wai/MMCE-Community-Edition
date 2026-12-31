package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.menu.hatch.HatchMenuModules.Reading;
import com.lw.modularmachine.menu.module.MenuModule;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.ModuleCodecRegistry;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue.FluidValue;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class GaugeSessionTest {

    private static RegistryAccess registries;
    private MenuModuleSession server;
    private MenuModuleView client;
    private MenuModule.Snapshot<Reading> state;
    private long tick;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var fluids = spy(BuiltInRegistries.FLUID);
        var components = spy(BuiltInRegistries.DATA_COMPONENT_TYPE);
        doReturn(true).when(fluids).doesSync();
        doReturn(true).when(components).doesSync();
        registries = new RegistryAccess.ImmutableRegistryAccess(List.of(fluids, components));
    }

    @BeforeEach
    void open() {
        var plan = SlotPlan.itemHatch(1, 1, true);
        var type = HatchMenuModules.gauge(new ModuleCodecRegistry(), registries);
        var module = type.bind("port", 0, () -> state, () -> false, (revision, action) -> false);
        server = new MenuModuleSession(1, 1, List.of(module), plan);
        var codecs = new ModuleCodecRegistry();
        HatchMenuModules.gauge(codecs, registries);
        client = new MenuModuleView(codecs, server.open().modules(), plan);
        client.accept(server.open());
    }

    private void send(Reading reading, boolean full) {
        state = new MenuModule.Snapshot<>(++tick, reading);
        var messages = new ArrayList<ModuleStateUpdate>();
        server.broadcast(tick, messages::add);
        assertEquals(1, messages.size());
        var update = messages.getFirst();
        if (!full) {
            // All delta cases here use a one-byte base revision and a two-byte amount.
            assertEquals(3, update.payload().length);
        }
        assertEquals(full, update.fullSnapshot());
        assertNull(client.accept(update));
        for (var property : List.of("amount", "capacity", "label", "resource", "transfer_limit", "ratio")) {
            assertEquals(reading.get(property), client.get("port." + property));
        }
        var fluid = (FluidValue) client.get("port.fluid");
        if (reading.fluid().value().isEmpty()) {
            assertTrue(fluid.value().isEmpty());
        } else {
            assertTrue(reading.fluid().sameFluid(fluid));
        }
        server.broadcast(tick, ignored -> fail("unchanged snapshot"));
    }

    @Test
    void energy() {
        send(new Reading(1000, 2000, "energy", "", 100), true);
        send(new Reading(1001, 2000, "energy", "", 100), false);
        send(new Reading(1002, 500, "energy", "", 100), true);
        send(new Reading(900, 500, "energy", "", 100), false);
        send(new Reading(899, 500, "energy", "", 99), true);
        send(new Reading(898, 500, "other", "", 99), true);
        send(new Reading(0, 500, "other", "", 99), true);
        send(new Reading(1, 500, "other", "", 99), true);
    }

    @Test
    void chemical() {
        send(new Reading(1000, 2000, "chemical", "mekanism:oxygen", 100), true);
        send(new Reading(1001, 2000, "chemical", "mekanism:oxygen", 100), false);
        send(new Reading(1002, 2000, "chemical", "mekanism:hydrogen", 100), true);
        assertTrue(server.resync(new ModuleResyncRequest(1, server.open().session(), 1, 0, tick), tick));
        send(new Reading(1003, 2000, "chemical", "mekanism:hydrogen", 100), true);
    }

    @Test
    void fluidAndComponents() {
        var water = new FluidStack(Fluids.WATER, 1);
        send(new Reading(1000, 2000, "tank", "minecraft:water", 100, new FluidValue(water)), true);
        send(new Reading(1001, 2000, "tank", "minecraft:water", 100, new FluidValue(water)), false);
        water.set(DataComponents.CUSTOM_NAME, Component.literal("fresh"));
        send(new Reading(1002, 2000, "tank", "minecraft:water", 100, new FluidValue(water)), true);
        send(new Reading(1003, 2000, "tank", "minecraft:water", 100), true);
        send(new Reading(1004, 2000, "tank", "minecraft:water", 100, new FluidValue(water)), true);
    }
}
