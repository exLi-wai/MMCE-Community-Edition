package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchFeatures;

import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable declaration for one resource channel and its physical storage
 * namespace.
 */
public record HatchChannelSpec(String id, HatchSpec spec, String storageKey, String displayGroupId) implements HatchFeatures {

    public HatchChannelSpec(String id, HatchSpec spec, String storageKey) {
        this(id, spec, storageKey, id);
    }

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern STORAGE_KEY = Pattern.compile("[a-z][a-z0-9_.-]*");
    // Channel compounds share the root tag with block entity metadata and casing tint.
    private static final Set<String> HOST_KEYS = Set.of("id", "x", "y", "z", "components", MachineColorable.COLOR_TAG);
    public static final String SINGLE_CHANNEL_ID = "main";
    static final String SINGLE_STORAGE_KEY = "mmcece";

    public HatchChannelSpec {
        requireIdentifier(id, "channel id");
        requireIdentifier(displayGroupId, "channel display group");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(spec.kind(), "kind");
        Objects.requireNonNull(spec.tier(), "tier");
        if (storageKey == null || !STORAGE_KEY.matcher(storageKey).matches() || HOST_KEYS.contains(storageKey)) {
            throw new IllegalArgumentException("Invalid port storage key: " + storageKey);
        }
    }

    /** All tanks keep their own gauges. Only the declaration ID owns the shared face settings. */
    public boolean isGroupHead() {
        return id.equals(displayGroupId);
    }

    @Override
    public boolean supportsAutoIoSettings() {
        return isGroupHead() && spec.supportsAutoIoSettings();
    }

    @Override
    public ResourceType resource() {
        return spec.resource();
    }

    @Override
    public long capacity() {
        return spec.capacity();
    }

    @Override
    public HatchDirection direction() {
        return spec.direction();
    }

    @Override
    public boolean network() {
        return spec.network();
    }

    /** The channel id is internal. Existing hatches persist only the original compound. */
    public static HatchChannelSpec single(HatchSpec spec) {
        return new HatchChannelSpec(SINGLE_CHANNEL_ID, spec, SINGLE_STORAGE_KEY);
    }

    static void requireIdentifier(String value, String label) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid " + label);
        }
    }
}
