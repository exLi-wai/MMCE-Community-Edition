package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.port.ExternalPortSpec;
import com.lw.modularmachine.api.port.PortChannelDeclaration;
import com.lw.modularmachine.api.port.PortDirection;
import com.lw.modularmachine.block.mmcece.MachinePortBlock;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.PortBuilder;
import com.lw.modularmachine.machine.component.PortDefinition;
import com.lw.modularmachine.machine.component.PortKind;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/** Internal lifecycle owner for add-on block holders bound to the shared port entity type. */
public final class ExternalPortRegistrationRegistry {

    private static final ExternalPortRegistrationRegistry INSTANCE = new ExternalPortRegistrationRegistry();
    private final Map<ResourceLocation, DeferredBlock<MachinePortBlock>> contributions = new LinkedHashMap<>();
    private final BiFunction<DeferredRegister.Blocks, ExternalPortSpec, DeferredBlock<MachinePortBlock>> blockRegistrar;
    private boolean frozen;

    ExternalPortRegistrationRegistry() {
        this((blocks, spec) -> MachineContentRegistration.externalPort(blocks, spec, translate(spec)));
    }

    ExternalPortRegistrationRegistry(
                                     BiFunction<DeferredRegister.Blocks, ExternalPortSpec, DeferredBlock<MachinePortBlock>> blockRegistrar) {
        this.blockRegistrar = Objects.requireNonNull(blockRegistrar);
    }

    public static DeferredBlock<? extends Block> register(DeferredRegister.Blocks blocks, ExternalPortSpec spec) {
        return INSTANCE.add(blocks, spec);
    }

    static List<DeferredBlock<MachinePortBlock>> freeze() {
        return INSTANCE.freezeContributions();
    }

    static List<DeferredBlock<MachinePortBlock>> registeredBlocks() {
        return INSTANCE.snapshot();
    }

    synchronized DeferredBlock<MachinePortBlock> add(DeferredRegister.Blocks blocks, ExternalPortSpec spec) {
        if (frozen) {
            throw new IllegalStateException("External port registration is closed because PORT_ENTITY registration has started");
        }
        if (blocks == null || spec == null) {
            throw new IllegalArgumentException("External port block register and declaration are required");
        }
        ResourceLocation id = spec.id();
        if (!blocks.getNamespace().equals(id.getNamespace())) {
            throw new IllegalArgumentException(
                    "External port " + id + " must use the namespace owned by its DeferredRegister.Blocks ('" + blocks.getNamespace() + "')");
        }
        if (ModularMachine.MODID.equals(id.getNamespace())) {
            throw new IllegalArgumentException("External port " + id + " must use the add-on's namespace");
        }
        if (contributions.containsKey(id)) {
            throw new IllegalArgumentException("Duplicate external port block ID: " + id);
        }
        if (blocks.getEntries().stream().anyMatch(holder -> holder.getId().equals(id))) {
            throw new IllegalArgumentException("External port ID is already declared in its DeferredRegister: " + id);
        }

        var holder = Objects.requireNonNull(blockRegistrar.apply(blocks, spec), "External port registration returned no holder");
        contributions.put(id, holder);

        return holder;
    }

    synchronized List<DeferredBlock<MachinePortBlock>> freezeContributions() {
        frozen = true;

        return List.copyOf(contributions.values());
    }

    static PortDefinition translate(ExternalPortSpec spec) {
        var builder = PortBuilder.create("external_port");
        for (var channel : spec.channels()) {
            var kind = kind(channel);
            var tier = new HatchTier(channel.tier(), channel.capacity(), channel.transferLimit());
            builder = builder.channel(channel.id(), kind, tier);
        }

        return builder.build();
    }

    private static PortKind kind(PortChannelDeclaration channel) {
        boolean input = channel.direction() == PortDirection.INPUT;
        if (channel.resource() == ResourceType.ITEM) {
            return input ? PortKind.ITEM_INPUT : PortKind.ITEM_OUTPUT;
        }
        if (channel.resource() == ResourceType.FLUID) {
            return input ? PortKind.FLUID_INPUT : PortKind.FLUID_OUTPUT;
        }
        if (channel.resource() == ResourceType.ENERGY) {
            return input ? PortKind.ENERGY_INPUT : PortKind.ENERGY_OUTPUT;
        }
        if (channel.resource() == ResourceType.CHEMICAL) {
            return input ? PortKind.CHEMICAL_INPUT : PortKind.CHEMICAL_OUTPUT;
        }
        throw new IllegalArgumentException("Unsupported external port resource: " + channel.resource().id());
    }

    private synchronized List<DeferredBlock<MachinePortBlock>> snapshot() {
        return List.copyOf(contributions.values());
    }
}
