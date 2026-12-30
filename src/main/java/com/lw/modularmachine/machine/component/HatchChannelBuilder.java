package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.hatch.HatchTier;

/** Shared declarations for immutable definitions and deferred block registration. */
public interface HatchChannelBuilder<B> {

    /** Selects an unused ID for the whole declaration, including numbered gauge slots. */
    String nextChannelId(HatchKind kind, int slots);

    default B channel(HatchKind kind, HatchTier tier) {
        return channel(new HatchSpec(kind, tier, false));
    }

    default B channel(HatchSpec spec) {
        return channel(nextChannelId(spec.kind(), 1), spec);
    }

    B channel(String id, HatchSpec spec);

    /** Only fluid and chemical declarations can expand into multiple tanks. */
    default B gaugeSlots(HatchSpec spec, int slots) {
        return gaugeSlots(nextChannelId(spec.kind(), slots), spec, slots);
    }

    B gaugeSlots(String id, HatchSpec spec, int slots);

    private static HatchTier custom(long capacity, long transfer) {
        return new HatchTier("custom", capacity, transfer);
    }

    default B itemInput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.ITEM_INPUT, tier, false));
    }

    default B itemInput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.ITEM_INPUT, tier, false));
    }

    default B itemInput(int slots) {
        return itemInput(64, slots);
    }

    default B itemInput(String id, int slots) {
        return itemInput(id, 64, slots);
    }

    default B itemInput(int perSlot, int slots) {
        return channel(new HatchSpec(HatchKind.ITEM_INPUT, custom(slots, 0), false, perSlot));
    }

    default B itemInput(String id, int perSlot, int slots) {
        return channel(id, new HatchSpec(HatchKind.ITEM_INPUT, custom(slots, 0), false, perSlot));
    }

    default B itemOutput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.ITEM_OUTPUT, tier, false));
    }

    default B itemOutput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.ITEM_OUTPUT, tier, false));
    }

    default B itemOutput(int slots) {
        return itemOutput(64, slots);
    }

    default B itemOutput(String id, int slots) {
        return itemOutput(id, 64, slots);
    }

    default B itemOutput(int perSlot, int slots) {
        return channel(new HatchSpec(HatchKind.ITEM_OUTPUT, custom(slots, 0), false, perSlot));
    }

    default B itemOutput(String id, int perSlot, int slots) {
        return channel(id, new HatchSpec(HatchKind.ITEM_OUTPUT, custom(slots, 0), false, perSlot));
    }

    default B fluidInput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.FLUID_INPUT, tier, false));
    }

    default B fluidInput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.FLUID_INPUT, tier, false));
    }

    default B fluidInput(HatchTier tier, int slots) {
        return gaugeSlots(new HatchSpec(HatchKind.FLUID_INPUT, tier, false), slots);
    }

    default B fluidInput(String id, HatchTier tier, int slots) {
        return gaugeSlots(id, new HatchSpec(HatchKind.FLUID_INPUT, tier, false), slots);
    }

    default B fluidInput(long capacity) {
        return fluidInput(custom(capacity, 0));
    }

    default B fluidInput(String id, long capacity) {
        return fluidInput(id, custom(capacity, 0));
    }

    default B fluidInput(long capacity, int slots) {
        return fluidInput(custom(capacity, 0), slots);
    }

    default B fluidInput(String id, long capacity, int slots) {
        return fluidInput(id, custom(capacity, 0), slots);
    }

    default B fluidOutput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.FLUID_OUTPUT, tier, false));
    }

    default B fluidOutput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.FLUID_OUTPUT, tier, false));
    }

    default B fluidOutput(HatchTier tier, int slots) {
        return gaugeSlots(new HatchSpec(HatchKind.FLUID_OUTPUT, tier, false), slots);
    }

    default B fluidOutput(String id, HatchTier tier, int slots) {
        return gaugeSlots(id, new HatchSpec(HatchKind.FLUID_OUTPUT, tier, false), slots);
    }

    default B fluidOutput(long capacity) {
        return fluidOutput(custom(capacity, 0));
    }

    default B fluidOutput(String id, long capacity) {
        return fluidOutput(id, custom(capacity, 0));
    }

    default B fluidOutput(long capacity, int slots) {
        return fluidOutput(custom(capacity, 0), slots);
    }

    default B fluidOutput(String id, long capacity, int slots) {
        return fluidOutput(id, custom(capacity, 0), slots);
    }

    default B chemicalInput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.CHEMICAL_INPUT, tier, false));
    }

    default B chemicalInput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.CHEMICAL_INPUT, tier, false));
    }

    default B chemicalInput(HatchTier tier, int slots) {
        return gaugeSlots(new HatchSpec(HatchKind.CHEMICAL_INPUT, tier, false), slots);
    }

    default B chemicalInput(String id, HatchTier tier, int slots) {
        return gaugeSlots(id, new HatchSpec(HatchKind.CHEMICAL_INPUT, tier, false), slots);
    }

    default B chemicalInput(long capacity) {
        return chemicalInput(custom(capacity, 0));
    }

    default B chemicalInput(String id, long capacity) {
        return chemicalInput(id, custom(capacity, 0));
    }

    default B chemicalInput(long capacity, int slots) {
        return chemicalInput(custom(capacity, 0), slots);
    }

    default B chemicalInput(String id, long capacity, int slots) {
        return chemicalInput(id, custom(capacity, 0), slots);
    }

    default B chemicalOutput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.CHEMICAL_OUTPUT, tier, false));
    }

    default B chemicalOutput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.CHEMICAL_OUTPUT, tier, false));
    }

    default B chemicalOutput(HatchTier tier, int slots) {
        return gaugeSlots(new HatchSpec(HatchKind.CHEMICAL_OUTPUT, tier, false), slots);
    }

    default B chemicalOutput(String id, HatchTier tier, int slots) {
        return gaugeSlots(id, new HatchSpec(HatchKind.CHEMICAL_OUTPUT, tier, false), slots);
    }

    default B chemicalOutput(long capacity) {
        return chemicalOutput(custom(capacity, 0));
    }

    default B chemicalOutput(String id, long capacity) {
        return chemicalOutput(id, custom(capacity, 0));
    }

    default B chemicalOutput(long capacity, int slots) {
        return chemicalOutput(custom(capacity, 0), slots);
    }

    default B chemicalOutput(String id, long capacity, int slots) {
        return chemicalOutput(id, custom(capacity, 0), slots);
    }

    default B energyInput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.ENERGY_INPUT, tier, false));
    }

    default B energyInput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.ENERGY_INPUT, tier, false));
    }

    default B energyInput(long capacity) {
        return energyInput(capacity, capacity);
    }

    default B energyInput(String id, long capacity) {
        return energyInput(id, capacity, capacity);
    }

    default B energyInput(long capacity, long transferLimit) {
        return energyInput(custom(capacity, transferLimit));
    }

    default B energyInput(String id, long capacity, long transferLimit) {
        return energyInput(id, custom(capacity, transferLimit));
    }

    default B energyOutput(HatchTier tier) {
        return channel(new HatchSpec(HatchKind.ENERGY_OUTPUT, tier, false));
    }

    default B energyOutput(String id, HatchTier tier) {
        return channel(id, new HatchSpec(HatchKind.ENERGY_OUTPUT, tier, false));
    }

    default B energyOutput(long capacity) {
        return energyOutput(capacity, capacity);
    }

    default B energyOutput(String id, long capacity) {
        return energyOutput(id, capacity, capacity);
    }

    default B energyOutput(long capacity, long transferLimit) {
        return energyOutput(custom(capacity, transferLimit));
    }

    default B energyOutput(String id, long capacity, long transferLimit) {
        return energyOutput(id, custom(capacity, transferLimit));
    }
}
