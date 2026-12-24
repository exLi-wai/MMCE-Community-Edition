package com.lw.modularmachine.registry;

import com.lw.modularmachine.machine.blueprint.MachineBlueprint;
import com.lw.modularmachine.machine.configuration.ConfigurationCardData;
import com.lw.modularmachine.machine.factory.FactoryDropState;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.mojang.serialization.Codec;

public final class MachineDataComponents {

    private static final DeferredRegister<DataComponentType<?>> TYPES = DeferredRegister
            .create(Registries.DATA_COMPONENT_TYPE, "mmcece");
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<FactoryDropState>> FACTORY_DROP = TYPES
            .register("factory_drop_v1", () -> DataComponentType.<FactoryDropState>builder()
                    .persistent(FactoryDropState.CODEC)
                    .networkSynchronized(FactoryDropState.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ConfigurationCardData>> CONFIGURATION_CARD = TYPES
            .register("configuration_card", () -> DataComponentType.<ConfigurationCardData>builder()
                    .persistent(ConfigurationCardData.CODEC)
                    .networkSynchronized(ConfigurationCardData.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<MachineBlueprint>> BLUEPRINT = TYPES
            .register("blueprint_orientation", () -> DataComponentType.<MachineBlueprint>builder()
                    .persistent(MachineBlueprint.CODEC)
                    .networkSynchronized(MachineBlueprint.STREAM_CODEC)
                    .build());

    /** Projector layers only; the tool does not carry a machine identity. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> PROJECTION_LAYERS = TYPES
            .register("projection_layers", () -> DataComponentType.<Integer>builder()
                    .persistent(Codec.intRange(0, Integer.MAX_VALUE))
                    .networkSynchronized(ByteBufCodecs.VAR_INT.map(MachineDataComponents::validProjectionLayers, MachineDataComponents::validProjectionLayers))
                    .build());

    /**
     * Ranged construct tool corners; the second one is absent until both are set.
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<BlockPos>> SELECTION_FIRST = TYPES
            .register("selection_first", () -> DataComponentType.<BlockPos>builder()
                    .persistent(BlockPos.CODEC)
                    .networkSynchronized(BlockPos.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<BlockPos>> SELECTION_SECOND = TYPES
            .register("selection_second", () -> DataComponentType.<BlockPos>builder()
                    .persistent(BlockPos.CODEC)
                    .networkSynchronized(BlockPos.STREAM_CODEC)
                    .build());

    private MachineDataComponents() {}

    private static int validProjectionLayers(int layers) {
        if (layers < 0) {
            throw new IllegalArgumentException("Projection layers must be nonnegative");
        }

        return layers;
    }

    public static void register(IEventBus bus) {
        TYPES.register(bus);
    }
}
