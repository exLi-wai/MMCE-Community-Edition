package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchChannelDeclaration;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchTier;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EnergyHatchDeclarationTest {

    @Test
    void invalidRatesFailAtDeclarationEvenWhenTheTierItselfAllowsZero() {
        var single = HatchBuilder.create("power");
        var combined = single.itemInput("items", 1);
        for (long rate : new long[] { -1, 0 }) {
            assertThrows(IllegalArgumentException.class, () -> single.energyInput(1000, rate));
            assertThrows(IllegalArgumentException.class, () -> combined.energyOutput("out", 1000, rate));
            for (var direction : HatchDirection.values()) {
                assertThrows(IllegalArgumentException.class, () -> external(direction, rate));
            }
        }
        var tier = new HatchTier("custom", 1000, 0);
        var error = assertThrows(IllegalArgumentException.class, () -> single.energyOutput(tier));
        assertTrue(error.getMessage().contains("energy"));
        assertTrue(error.getMessage().contains("capacity=1000"));
        assertTrue(error.getMessage().contains("transferLimit=0"));
    }

    @Test
    void explicitOneAndCapacityDefaultsRemainDistinct() {
        var single = HatchBuilder.create("power");
        assertEquals(1, single.energyInput(1000, 1).build().singleChannel().spec().energyTransfer());
        assertEquals(1000, single.energyOutput(1000).build().singleChannel().spec().energyTransfer());
        var both = single.energyInput("in", 1000).energyOutput("out", 1000, 1).build();
        assertEquals(1000, both.channel("in").orElseThrow().spec().energyTransfer());
        assertEquals(1, both.channel("out").orElseThrow().spec().energyTransfer());
        for (var direction : HatchDirection.values()) {
            assertEquals(1, HatchSpec.ordinary(external(direction, 1)).energyTransfer());
            var preset = HatchChannelDeclaration.preset("power", ResourceType.ENERGY, direction, "tiny");
            assertEquals(HatchTier.ENERGY.getFirst().transferLimit(), preset.transferLimit());
        }
    }

    @Test
    void otherResourcesStillRequireZeroTransferLimit() {
        for (var resource : List.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL)) {
            HatchTier.validateLimits(resource, 1, 0);
            assertThrows(IllegalArgumentException.class, () -> HatchTier.validateLimits(resource, 1, 1));
        }
    }

    private static HatchChannelDeclaration external(HatchDirection direction, long rate) {
        return HatchChannelDeclaration.custom("power", ResourceType.ENERGY, direction, "custom", 1000, rate);
    }
}
