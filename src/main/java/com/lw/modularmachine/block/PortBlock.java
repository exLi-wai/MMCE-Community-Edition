package com.lw.modularmachine.block;

import com.lw.modularmachine.machine.component.PortDefinition;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortSpec;

import net.minecraft.resources.ResourceLocation;

import java.util.Locale;

/**
 * Internal, read-only definition. Live slot counts and permissions belong to
 * the host.
 */
public interface PortBlock {

    PortDefinition portDefinition();

    /** Single-port compatibility. Never infer a primary channel for a combined block. */
    default PortSpec spec() {
        return portDefinition().singleChannel().spec();
    }

    default boolean hasChannel(PortKind kind) {
        return portDefinition().channels().stream().anyMatch(channel -> channel.spec().kind() == kind);
    }

    default boolean matchesAlias(PortKind alias) {
        return portDefinition().hasSingleChannel() && kind() == alias;
    }

    default String selectionId(ResourceLocation blockId) {
        return portDefinition().hasSingleChannel() ? kind().name().toLowerCase(Locale.ROOT) : blockId.toString();
    }

    default PortKind kind() {
        return spec().kind();
    }
}
