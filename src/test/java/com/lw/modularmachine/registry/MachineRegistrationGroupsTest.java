package com.lw.modularmachine.registry;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class MachineRegistrationGroupsTest {

    @Test
    @SuppressWarnings("unchecked")
    void liveViewsPreserveRoleOrderAndRejectWrites() {
        var groups = new MachineRegistries.Groups();
        var controllers = groups.DEDICATED_CONTROLLERS;
        var factories = groups.DEDICATED_FACTORIES;
        var blueprints = groups.BLUEPRINTS;
        var machine = ResourceLocation.parse("test:both");
        var controller = mock(MMDefinition.EntityBlockEntry.class);
        var factory = mock(MMDefinition.EntityBlockEntry.class);
        var blueprint = mock(MMDefinition.ItemEntry.class);
        assertNull(groups.controllerId(machine));
        assertNull(groups.factoryId(machine));
        groups.controller(machine, "both_controller", controller);
        assertEquals("both_controller", groups.controllerId(machine));
        assertNull(groups.factoryId(machine));
        groups.factory(machine, "both_factory", factory);
        groups.blueprint(machine, blueprint);
        groups.controller(ResourceLocation.parse("test:ordinary"), "ordinary", controller);
        groups.factory(ResourceLocation.parse("test:factory"), "only_factory", factory);
        assertEquals("both_controller", groups.controllerId(machine));
        assertEquals("both_factory", groups.factoryId(machine));
        assertEquals(List.of("both_controller", "ordinary"), List.copyOf(controllers.keySet()));
        assertEquals(List.of("both_factory", "only_factory"), List.copyOf(factories.keySet()));
        assertSame(controller, controllers.get(groups.controllerId(machine)));
        assertSame(factory, factories.get(groups.factoryId(machine)));
        assertSame(blueprint, blueprints.get(machine));
        assertEquals("ordinary", groups.controllerId(ResourceLocation.parse("test:ordinary")));
        assertNull(groups.factoryId(ResourceLocation.parse("test:ordinary")));
        assertNull(groups.controllerId(ResourceLocation.parse("test:factory")));
        assertEquals("only_factory", groups.factoryId(ResourceLocation.parse("test:factory")));
        immutable(controllers);
        immutable(factories);
        immutable(blueprints);
        immutable(groups.CASINGS);
        immutable(groups.HATCHES);
        immutable(groups.NETWORK_HATCHES);
        immutable(groups.EMBER_INPUT_HATCHES);
        immutable(groups.TICKING_RECIPE_HATCHES);
        immutable(groups.UPGRADE_BUSES);
        immutable(groups.PARALLEL_CONTROLLERS);
    }

    private static <K, V> void immutable(Map<K, V> entries) {
        var before = Map.copyOf(entries);
        assertThrows(UnsupportedOperationException.class, () -> entries.put(null, null));
        assertThrows(UnsupportedOperationException.class, () -> entries.remove(null));
        assertThrows(UnsupportedOperationException.class, entries::clear);
        for (var entry : entries.entrySet()) {
            assertThrows(UnsupportedOperationException.class, () -> entry.setValue(null));
        }
        assertEquals(before, entries);
    }
}
