package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.hatch.ExternalHatchSpec;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchSpec;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/** Internal lifecycle owner for add-on block holders bound to the shared hatch entity type. */
public final class ExternalHatchRegistrationRegistry {

    private static final ExternalHatchRegistrationRegistry INSTANCE = new ExternalHatchRegistrationRegistry();
    private final Map<ResourceLocation, DeferredBlock<MachineHatchBlock>> contributions = new LinkedHashMap<>();
    private final BiFunction<DeferredRegister.Blocks, ExternalHatchSpec, DeferredBlock<MachineHatchBlock>> blockRegistrar;
    private boolean frozen;

    ExternalHatchRegistrationRegistry() {
        this((blocks, spec) -> externalHatch(blocks, spec, translate(spec)));
    }

    ExternalHatchRegistrationRegistry(
                                      BiFunction<DeferredRegister.Blocks, ExternalHatchSpec, DeferredBlock<MachineHatchBlock>> blockRegistrar) {
        this.blockRegistrar = Objects.requireNonNull(blockRegistrar);
    }

    public static DeferredBlock<? extends Block> register(DeferredRegister.Blocks blocks, ExternalHatchSpec spec) {
        return INSTANCE.add(blocks, spec);
    }

    private static DeferredBlock<MachineHatchBlock> externalHatch(
                                                                  DeferredRegister.Blocks blocks, ExternalHatchSpec spec, HatchDefinition definition) {
        return MachineRegistrar.REGISTRATE.block(spec.id(), properties -> MachineHatchBlock.external(properties, definition))
                .strength(3F, 10F)
                .tooltips(MachineHatchBlock::registrationTooltipLines)
                .registerInto(blocks);
    }

    static List<DeferredBlock<MachineHatchBlock>> freeze() {
        return INSTANCE.freezeContributions();
    }

    static List<DeferredBlock<MachineHatchBlock>> registeredBlocks() {
        return INSTANCE.snapshot();
    }

    synchronized DeferredBlock<MachineHatchBlock> add(DeferredRegister.Blocks blocks, ExternalHatchSpec spec) {
        if (frozen) {
            throw new IllegalStateException("External port registration is closed because HATCH_FAMILY registration has started");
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

    synchronized List<DeferredBlock<MachineHatchBlock>> freezeContributions() {
        frozen = true;

        return List.copyOf(contributions.values());
    }

    static HatchDefinition translate(ExternalHatchSpec spec) {
        var builder = HatchBuilder.create("external_port");
        for (var channel : spec.channels()) {
            builder = builder.channel(channel.id(), HatchSpec.ordinary(channel));
        }

        return builder
                .uiTemplate(spec.uiTemplate())
                .build();
    }

    private synchronized List<DeferredBlock<MachineHatchBlock>> snapshot() {
        return List.copyOf(contributions.values());
    }
}
