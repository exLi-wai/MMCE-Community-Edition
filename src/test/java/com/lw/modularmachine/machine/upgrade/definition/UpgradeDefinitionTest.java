package com.lw.modularmachine.machine.upgrade.definition;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradeDefinitionTest {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("test", "parallel");

    private static final ResourceLocation ITEM = ResourceLocation.parse("minecraft:paper");

    private static UpgradeEntry entry(int parallel) {
        return new UpgradeEntry(ID, parallel, 1, 1, 1, 1, 1, 1);
    }

    @Test
    void preservesIdentityAndFullParallelRange() {
        var definition = new UpgradeDefinition(ITEM, entry(Integer.MAX_VALUE - 1));
        assertEquals(ITEM, definition.item());
        assertEquals(ID, definition.effect().id());
        assertEquals(Integer.MAX_VALUE, definition.effect().snapshot(0).parallelLimit());
        assertThrows(ArithmeticException.class, () -> new UpgradeDefinition(ITEM, entry(Integer.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> entry(-1));
    }

    @Test
    void largeFixedSpeedCanBePublishedAndCancelledByAnotherDefinition() {
        var boost = new UpgradeEntry(ID, 0, 257, 1, Integer.MAX_VALUE, 3, 1, 1);
        var inverse = new UpgradeEntry(ID, 0, 1, 257, 3, Integer.MAX_VALUE, 1, 1);
        assertEquals(257, boost.snapshot(0).speedNumerator());
        assertEquals(UpgradeSnapshot.identity(0), UpgradeSnapshot.fromEntries(List.of(boost, inverse), 0));
        assertEquals(UpgradeSnapshot.identity(0), UpgradeSnapshot.fromEntries(List.of(inverse, boost), 0));
    }

    @Test
    void rejectsConflictingMachineAndUpgradeRules() {
        assertThrows(IllegalArgumentException.class, () -> new UpgradeCompatibility(Set.of(ID), Set.of(ID)));
        var self = new UpgradeRestrictions(Set.of(ID), Optional.empty(), 1);
        assertThrows(
                IllegalArgumentException.class,
                () -> new UpgradeDefinition(
                        ITEM,
                        entry(0),
                        UpgradeCompatibility.unrestricted(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        self));
    }

    @Test
    void emptyAndOmittedComponentsHaveDifferentMatchModes() {
        var generic = new UpgradeDefinition(ITEM, entry(1));
        assertFalse(generic.exactComponents());
        assertTrue(generic.forItem(ITEM, Map.of()).exactComponents());
    }

    @Test
    void ownsNestedComponents() {
        var nested = new HashMap<String, Object>();
        nested.put("count", 1);
        var definition = new UpgradeDefinition(
                ITEM,
                entry(1),
                UpgradeCompatibility.unrestricted(),
                Map.of("test:data", List.of(nested)));
        nested.clear();
        assertEquals(List.of(Map.of("count", 1)), definition.components().get("test:data"));
        assertThrows(UnsupportedOperationException.class, definition.components()::clear);
    }

    @Test
    void handlersAndCostsSurviveItemBinding() {
        var start = new UpgradeStartCost(0, Integer.MAX_VALUE);
        var tick = new UpgradeStartCost(Integer.MAX_VALUE, 0);
        var original = new UpgradeDefinition(
                ITEM,
                entry(0),
                UpgradeCompatibility.unrestricted(),
                null,
                ID,
                ID.withPrefix("life/"),
                ID.withPrefix("check/"),
                start,
                ID.withPrefix("start/"),
                ID.withPrefix("bus/"),
                UpgradeRestrictions.NONE,
                tick,
                ID.withPrefix("tick/"),
                ID.withPrefix("finish/"),
                ID.withPrefix("notify/"));
        assertEquals(original, original.forItem(ID, Map.of()).forItem(ITEM, null));
        assertEquals(start, original.startCost());
        assertEquals(tick, original.tickCost());
        assertThrows(IllegalArgumentException.class, () -> new UpgradeStartCost(1, 1));
        assertThrows(IllegalArgumentException.class, () -> new UpgradeStartCost(-1, 0));
    }

    @Test
    void rejectsOversizedHandlers() {
        var id = ResourceLocation.parse("test:" + "x".repeat(256));
        for (int index = 0; index < 8; index++) {
            var handlers = new ResourceLocation[8];
            handlers[index] = id;
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new UpgradeDefinition(
                            ITEM,
                            entry(0),
                            UpgradeCompatibility.unrestricted(),
                            null,
                            handlers[0],
                            handlers[1],
                            handlers[2],
                            null,
                            handlers[3],
                            handlers[4],
                            UpgradeRestrictions.NONE,
                            null,
                            handlers[5],
                            handlers[6],
                            handlers[7]));
        }
    }
}
