package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.blueprint.MachineBlueprint;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.factory.FactoryDropState;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredHolder;

import com.mojang.serialization.Codec;

public final class MachineDataComponents {

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<FactoryDropState>> FACTORY_DROP = component(
            "factory_drop_v1", FactoryDropState.CODEC, FactoryDropState.STREAM_CODEC);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ConfigurationSnapshot>> CONFIGURATION_CARD = component(
            "configuration_card", ConfigurationTypes.CARD.codec(), ConfigurationTypes.CARD.streamCodec());
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<MachineBlueprint>> BLUEPRINT = component(
            "blueprint_orientation", MachineBlueprint.CODEC, MachineBlueprint.STREAM_CODEC);

    /** Projector layers only; the tool does not carry a machine identity. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> PROJECTION_LAYERS = component(
            "projection_layers",
            Codec.intRange(0, Integer.MAX_VALUE),
            ByteBufCodecs.VAR_INT.map(MachineDataComponents::validProjectionLayers, MachineDataComponents::validProjectionLayers));

    /** Ranged construct tool corners; the second one is absent until both are set. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<BlockPos>> SELECTION_FIRST = component(
            "selection_first", BlockPos.CODEC, BlockPos.STREAM_CODEC);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<BlockPos>> SELECTION_SECOND = component(
            "selection_second", BlockPos.CODEC, BlockPos.STREAM_CODEC);

    private MachineDataComponents() {}

    private static <T> DeferredHolder<DataComponentType<?>, DataComponentType<T>> component(
                                                                                            String name,
                                                                                            Codec<T> codec,
                                                                                            StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec) {
        return MachineRegistrar.REGISTRATE.<T>dataComponent(name)
                .persistent(codec)
                .networkSynchronized(streamCodec)
                .register();
    }

    private static int validProjectionLayers(int layers) {
        if (layers < 0) {
            throw new IllegalArgumentException("Projection layers must be nonnegative");
        }

        return layers;
    }

    /** Loads and validates each typed declaration before the registrar attaches its deferred register. */
    static void prepareRegistration() {
        requireId(FACTORY_DROP, "factory_drop_v1");
        requireId(CONFIGURATION_CARD, "configuration_card");
        requireId(BLUEPRINT, "blueprint_orientation");
        requireId(PROJECTION_LAYERS, "projection_layers");
        requireId(SELECTION_FIRST, "selection_first");
        requireId(SELECTION_SECOND, "selection_second");
    }

    private static void requireId(DeferredHolder<DataComponentType<?>, ?> holder, String path) {
        ResourceLocation expected = ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, path);
        if (!holder.getId().equals(expected)) {
            throw new IllegalStateException("Unexpected data component ID " + holder.getId() + ", expected " + expected);
        }
    }
}
