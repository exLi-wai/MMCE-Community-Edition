package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.IsolatedModClasses;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.ExternalHatchSpec;
import com.lw.modularmachine.api.hatch.HatchChannelDeclaration;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class HatchDeclarationTest {

    @Test
    void allPresetNamesAndValuesRoundTripThroughPublicDeclarations() {
        var names = List.of("tiny", "small", "normal", "reinforced", "big", "huge", "ludicrous");
        for (var kind : HatchKind.values()) {
            var resource = kind.resource();
            var tiers = HatchTier.forResource(resource);
            long[] capacities = resource == ResourceType.ITEM ? new long[] { 1, 4, 6, 9, 12, 16, 32 } : resource == ResourceType.ENERGY ? new long[] { 2048, 4096, 8192, 16384, 32768, 131072, 524288, 2097152 } : new long[] { 100, 400, 1000, 2000, 4500, 8000, 16000, 32000 };
            long[] transfers = resource == ResourceType.ENERGY ? new long[] { 128, 512, 512, 2048, 8192, 32768, 131072, 131072 } : new long[capacities.length];
            assertEquals(capacities.length, tiers.size());
            for (int i = 0; i < tiers.size(); i++) {
                String name = i < names.size() ? names.get(i) : resource == ResourceType.ENERGY ? "ultimate" : "vacuum";
                var spec = new HatchSpec(kind, tiers.get(i), false);
                var channel = HatchChannelDeclaration.preset("test", resource, kind.isInput() ? HatchDirection.INPUT : HatchDirection.OUTPUT, name);
                assertEquals(capacities[i], channel.capacity());
                assertEquals(transfers[i], channel.transferLimit());
                assertEquals(spec, HatchSpec.ordinary(channel));
                assertEquals(spec.modules(), channel.modules());
                assertEquals(spec.supportsContainer(), channel.supportsContainer());
                assertEquals(spec.supportsComparator(), channel.supportsComparator());
                assertEquals(spec.containerPriority(), channel.containerPriority());
            }
        }
    }

    @Test
    void nativeValidationHonorsTheSameMenuAndCapacityBounds() {
        assertEquals(ModuleDescriptor.MAX_MODULES, HatchFeatures.MAX_MODULES);
        assertEquals(ModuleDescriptor.MAX_NAME_LENGTH, HatchFeatures.MAX_MODULE_NAME_LENGTH);
        assertEquals(SlotPlan.MAX_SEGMENTS, HatchFeatures.MAX_SLOT_SEGMENTS);
        var fluid = new HatchSpec(HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst(), false);
        assertThrows(IllegalArgumentException.class, () -> new HatchSpec(HatchKind.ITEM_INPUT, new HatchTier("large", 1025, 0), false));
        assertThrows(IllegalArgumentException.class, () -> new HatchSpec(HatchKind.FLUID_OUTPUT, new HatchTier("large", 1L + Integer.MAX_VALUE, 0), false));
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("name").channel("a".repeat(59), fluid).build());
        int limit = HatchFeatures.MAX_MODULES / 2 - 1;
        var channels = IntStream.range(0, limit + 1).mapToObj(i -> new HatchChannelSpec("water_" + i, fluid, "tank_" + i)).toList();
        assertThrows(IllegalArgumentException.class, () -> new HatchDefinition("too_many", channels));
        assertEquals(limit, new HatchDefinition("allowed", channels.subList(0, limit)).channels().size());
    }

    @Test
    void declarationDoesNotLoadAdaptersOrCloseRegistration() throws Exception {
        // The normal test worker may already have opened a menu or decoded a packet.
        try (var isolated = new IsolatedModClasses() {

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("com.lw.modularmachine.client.") || name.startsWith("com.lw.modularmachine.blockentity.") || name.endsWith(".HatchResourceAccess") || name.endsWith(".ChemicalPlatform") || name.endsWith(".FluidUtil") || name.endsWith(".MachineConfig")) {
                    throw new AssertionError("Unexpected declaration dependency " + name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            var probe = isolated.loadClass(DeclarationProbe.class.getName()).getConstructor().newInstance();
            ((Runnable) probe).run();
        }
    }

    public static final class DeclarationProbe implements Runnable {

        @Override
        public void run() {
            var channel = HatchChannelDeclaration.preset("gas", ResourceType.CHEMICAL, HatchDirection.INPUT, "tiny");
            ExternalHatchSpec.builder(ResourceLocation.parse("example:port")).channel(channel).build();
            var spec = HatchSpec.ordinary(channel);
            assertTrue(spec.supportsContainer());
            assertFalse(spec.supportsComparator());
            assertTrue(spec.hasGauge());
            new HatchResourceAccess.Containers(HatchDefinition.single("gas", spec));
            var id = ResourceLocation.parse("example:additional");
            assertEquals(id, ResourceType.register(id).id());
        }
    }
}
