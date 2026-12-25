package com.lw.modularmachine.block;

import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;

import net.minecraft.resources.ResourceLocation;

import java.util.Locale;

/**
 * Internal, read-only definition. Live slot counts and permissions belong to
 * the host.
 */
public interface HatchBlock {

    HatchDefinition hatchDefinition();

    /** Single-hatch compatibility. Never infer a primary channel for a combined block. */
    default HatchSpec spec() {
        return hatchDefinition().singleChannel().spec();
    }

    default boolean hasChannel(HatchKind kind) {
        return hatchDefinition().channels().stream().anyMatch(channel -> channel.spec().kind() == kind);
    }

    default boolean matchesAlias(HatchKind alias) {
        return hatchDefinition().hasSingleChannel() && kind() == alias;
    }

    default String selectionId(ResourceLocation blockId) {
        return hatchDefinition().hasSingleChannel() ? kind().name().toLowerCase(Locale.ROOT) : blockId.toString();
    }

    default HatchKind kind() {
        return spec().kind();
    }
}
