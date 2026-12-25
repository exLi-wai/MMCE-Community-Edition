package com.lw.modularmachine.machine.network;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchSpec;

import java.util.List;
import java.util.Objects;

/**
 * Internal immutable menu snapshot; quantities never live in prototype stacks.
 */
public record NetworkHatchSnapshot(
                                   ResourceType resource,
                                   boolean input,
                                   long configRevision,
                                   boolean active,
                                   boolean supported,
                                   List<Row> rows) {

    public NetworkHatchSnapshot {
        Objects.requireNonNull(resource, "resource");
        rows = List.copyOf(rows);
        if (resource == ResourceType.ENERGY || configRevision < 0 || rows.size() != HatchSpec.networkRows(input)) {
            throw new IllegalArgumentException("Invalid network port snapshot");
        }
        // A value codec alone cannot grant access through the current physical hatches.
        if (resource.ordinal() < 0 && (active || supported)) {
            throw new IllegalArgumentException("Unsupported physical network port resource: " + resource.id());
        }
        for (var row : rows) {
            if (row.configured() != null && (!input || row.configured().kind() != resource) || row.buffered() != null && row.buffered().kind() != resource) {
                throw new IllegalArgumentException("Mixed network port resource types");
            }
        }
    }

    public record Row(NetworkHatchResource configured, int target, NetworkHatchResource buffered, long stored) {

        public Row {
            if (target < 0 || (configured == null) != (target == 0) || stored < 0 || (buffered == null) != (stored == 0)) {
                throw new IllegalArgumentException("Invalid network port row");
            }
        }
    }
}
