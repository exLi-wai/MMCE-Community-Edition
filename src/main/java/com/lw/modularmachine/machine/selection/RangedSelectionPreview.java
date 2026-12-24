package com.lw.modularmachine.machine.selection;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.assembly.ProjectionPreparation;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;

import net.minecraft.core.BlockPos;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Internal adapter to the same bounded candidate preparation used by
 * blueprints.
 */
public final class RangedSelectionPreview {

    private final ProjectionPreparation preparation;

    public RangedSelectionPreview(DynamicDefinitionEditor.Result result, int selected, int length, long epoch) {
        var definition = result.definition();
        var lengths = new LinkedHashMap<>(definition.defaultDynamicLengths(-1));
        String id = result.segmentIds().get(Math.clamp(selected, 0, result.segmentIds().size() - 1));
        if (!id.isEmpty()) {
            var segment = definition.dynamicPatterns().stream().filter(pattern -> pattern.id().equals(id)).findFirst()
                    .orElseThrow();
            if (length < segment.minimum() || length > segment.maximum()) {
                throw RangedSelectionMessages.invalid("preview_length_out_of_range");
            }
            lengths.put(segment.id(), length);
        }
        preparation = new ProjectionPreparation(definition, epoch, BlockPos.ZERO, MachineOrientation.IDENTITY, lengths);
    }

    public List<ProjectionPayloads.Entry> advance(long deadline) {
        var ready = preparation.advance(deadline);
        return ready == null ? null : ready.entries();
    }

    public void cancel() {
        preparation.cancel();
    }
}
