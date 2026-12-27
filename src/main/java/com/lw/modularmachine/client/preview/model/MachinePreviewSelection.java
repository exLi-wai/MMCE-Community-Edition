package com.lw.modularmachine.client.preview.model;

import net.minecraft.world.item.Item;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Internal client-only display choices. Inclusion affects the bill of
 * materials, not geometry.
 */
public final class MachinePreviewSelection {

    private final MachinePreviewDefinition definition;
    private final int color;
    private final int[] lengths;
    private final boolean[] included;
    @Nullable
    private Map<Item, Integer> materials = Map.of();
    private PreviewLayout layout;
    private MachinePreviewDefinition.Layout requested;
    private PreviewLayout.Builder draft;
    private boolean failed;

    public MachinePreviewSelection(MachinePreviewDefinition definition, int color) {
        this(definition, color, definition.segments().stream().mapToInt(segment -> segment.minimum()).toArray());
    }

    public void discardLayout() {
        layout = null;
        materials = Map.of();
        if (requested == null && !failed) {
            requested = definition.layout(lengths);
        }
    }

    /** Seeds all desired lengths before creating the first incremental layout. */
    public MachinePreviewSelection(MachinePreviewDefinition definition, int color, int[] initialLengths) {
        this.definition = definition;
        this.color = color;
        if (initialLengths.length != definition.segments().size()) {
            throw new IllegalArgumentException("Missing initial display lengths");
        }
        lengths = initialLengths.clone();
        included = new boolean[lengths.length + 1];
        Arrays.fill(included, true);
        try {
            requested = definition.layout(lengths);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            failed = true;
        }
    }

    public int length(int segment) {
        return lengths[segment];
    }

    public boolean setLength(int segment, int value) {
        var bounds = definition.segments().get(segment);
        if (value < bounds.minimum() || value > bounds.maximum()) {
            return false;
        }
        if (lengths[segment] == value && !failed) {
            return true;
        }
        var next = lengths.clone();
        next[segment] = value;
        try {
            var source = definition.layout(next);
            lengths[segment] = value;
            requested = source;
            draft = null;
            failed = false;
            return true;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return false;
        }
    }

    public boolean included(int group) {
        return included[group];
    }

    public void toggleIncluded(int group) {
        included[group] = !included[group];
        materials = null;
    }

    public boolean building() {
        return requested != null;
    }

    public boolean failed() {
        return failed;
    }

    public MachinePreviewDefinition.Layout requested() {
        return requested;
    }

    public void publish(PreviewLayout complete) {
        layout = complete;
        materials = null;
        requested = null;
        draft = null;
        failed = false;
    }

    public void reject() {
        requested = null;
        draft = null;
        failed = true;
    }

    /** Only world-selection drafts are advanced incrementally on the client. */
    public int advance(int budget, long deadline) {
        if (requested == null) {
            return 0;
        }
        int used = 0;
        try {
            if (draft == null) {
                draft = new PreviewLayout.Builder(requested);
            }
            while (used < budget && !draft.complete() && System.nanoTime() < deadline) {
                draft.append();
                used++;
            }
            if (draft.complete()) {
                publish(draft.finish(color));
            }
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            reject();
        }
        return used;
    }

    public Map<Item, Integer> materials() {
        if (materials != null) {
            return materials;
        }
        if (layout == null) {
            return Map.of();
        }
        var groupCounts = layout.groups();
        var counts = new LinkedHashMap<Item, Integer>();
        for (int group = 0; group < groupCounts.size(); group++) {
            if (included[group]) {
                groupCounts.get(group).forEach((item, count) -> counts.merge(item, count, Integer::sum));
            }
        }
        materials = Collections.unmodifiableMap(counts);
        return materials;
    }

    public PreviewLayout layout() {
        return layout;
    }
}
