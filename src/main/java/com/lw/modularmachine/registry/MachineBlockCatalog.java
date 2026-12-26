package com.lw.modularmachine.registry;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Internal. Creative order is captured at declaration, visual metadata when the block factory runs.
 * Script registry adapters contribute metadata through the same registrar.
 */
public final class MachineBlockCatalog {

    public record BlockPresentation(boolean machineTint, boolean visibilityModel, boolean casingModel) {

        public static final BlockPresentation COMPONENT = new BlockPresentation(true, true, false);
        public static final BlockPresentation CASING = new BlockPresentation(true, true, true);
    }

    // Static families in tab order. Dedicated controllers have their own ordered insertion point.
    public enum CreativeSection {

        CONTROLLERS(BlockPresentation.COMPONENT),
        LASER_HATCH(BlockPresentation.CASING),
        PATTERN_BLOCKS(BlockPresentation.COMPONENT),
        PARALLEL_CONTROLLERS(BlockPresentation.COMPONENT),
        UPGRADE_BUSES(BlockPresentation.COMPONENT),
        CASINGS(BlockPresentation.CASING),
        RESOURCE_HATCHES(BlockPresentation.COMPONENT),
        EMBER_HATCHES(BlockPresentation.CASING),
        TICKING_HATCHES(BlockPresentation.CASING),
        NETWORK_HATCHES(BlockPresentation.COMPONENT);

        public final BlockPresentation presentation;

        CreativeSection(BlockPresentation presentation) {
            this.presentation = presentation;
        }
    }

    private record MachineBlockEntry(ResourceLocation id, BlockPresentation presentation) {}

    private final Map<Block, MachineBlockEntry> entries = new IdentityHashMap<>();
    private final Map<Block, ResourceLocation> casingModels = new IdentityHashMap<>();
    private final Map<CreativeSection, List<DeferredBlock<?>>> sections = new EnumMap<>(CreativeSection.class);
    private final Map<CreativeSection, List<DeferredItem<?>>> items = new EnumMap<>(CreativeSection.class);

    MachineBlockCatalog() {
        for (var section : CreativeSection.values()) {
            sections.put(section, new ArrayList<>());
            items.put(section, new ArrayList<>());
        }
    }

    void declare(CreativeSection section, DeferredBlock<?> holder) {
        sections.get(section).add(holder);
    }

    List<DeferredBlock<?>> blocks(CreativeSection section) {
        return Collections.unmodifiableList(sections.get(section));
    }

    void declare(CreativeSection section, DeferredItem<?> holder) {
        items.get(section).add(holder);
    }

    List<DeferredItem<?>> items(CreativeSection section) {
        return Collections.unmodifiableList(items.get(section));
    }

    void add(Block block, ResourceLocation id, BlockPresentation presentation) {
        entries.put(block, new MachineBlockEntry(id, presentation));
        if (presentation.casingModel()) {
            casingModels.put(block, id);
        }
    }

    Map<Block, ResourceLocation> casingModels() {
        return Collections.unmodifiableMap(casingModels);
    }

    public boolean hasMachineTint(Block block) {
        var entry = entries.get(block);
        return entry != null && entry.presentation().machineTint();
    }

    public Set<ResourceLocation> visibilityModels() {
        return entries.values().stream()
                .filter(entry -> entry.presentation().visibilityModel())
                .map(MachineBlockEntry::id)
                .collect(Collectors.toUnmodifiableSet());
    }
}
