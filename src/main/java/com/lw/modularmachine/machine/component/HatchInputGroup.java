package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;

import org.jetbrains.annotations.Nullable;

/** One group and one edit revision per physical hatch. Only non-energy inputs participate. */
public final class HatchInputGroup implements BlockEntityComponent.Staged {

    // ':' cannot occur in a channel's storage key.
    static final String KEY = "mmcece:input_group";
    private static final int SCHEMA = 1;

    private final ResourceHatchHost host;
    private final MMBaseBlockEntity owner;
    private int number = InputGroup.SHARED;
    private int preferred = 1;
    private long revision;
    private boolean invalidHeader;
    private @Nullable Tag unsupported;

    public <T extends MMBaseBlockEntity & ResourceHatchHost> HatchInputGroup(T host) {
        this.host = host;
        this.owner = host;
    }

    public boolean canGroupInput() {
        return host.hatchChannels().stream().anyMatch(channel -> channel.spec().supportsInputGroup());
    }

    /** A short resource transaction makes the group read-only without closing its menu. */
    public boolean valid() {
        return inputsAvailable(false);
    }

    public boolean canEdit() {
        return revision != Long.MAX_VALUE && inputsAvailable(true);
    }

    private boolean inputsAvailable(boolean editing) {
        if (invalidHeader) {
            return false;
        }
        boolean found = false;
        for (var channel : host.hatchChannels()) {
            if (!channel.spec().supportsInputGroup()) {
                continue;
            }
            var input = channel.resources();
            if (channel.host() != host || input.host() != host || input.owner() != owner || !input.schemaSupported()) {
                return false;
            }
            if (editing && (!input.storage().canTransfer() || input.resourceRevision() == Long.MAX_VALUE)) {
                return false;
            }
            found = true;
        }
        return found;
    }

    /** Project the physical setting only onto inputs that participate in recipe grouping. */
    public static int numberFor(HatchChannel channel) {
        return channel.spec().supportsInputGroup() ? channel.host().inputGroup().number() : InputGroup.SHARED;
    }

    public static long revisionFor(HatchChannel channel) {
        return channel.spec().supportsInputGroup() ? channel.host().inputGroup().revision() : 0;
    }

    public int number() {
        return number;
    }

    public int preferred() {
        return preferred;
    }

    public long revision() {
        return revision;
    }

    public boolean configureInputGroup(int group, long expectedRevision) {
        return configure(group, expectedRevision, null);
    }

    /** Validate every affected store before applying either the group or a card's face edit. */
    boolean configure(int group, long expectedRevision, @Nullable Runnable applyFaces) {
        if (owner.getLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Hatch input group edit");
        }
        InputGroup.require(group);
        if (revision != expectedRevision || !canEdit()) {
            return false;
        }
        if (number == group) {
            if (applyFaces != null) {
                applyFaces.run();
                owner.setChanged();
            }
            return true;
        }
        var inputs = host.hatchChannels().stream().filter(channel -> channel.spec().supportsInputGroup())
                .map(HatchChannel::resources).toList();
        for (var input : inputs) {
            input.storage().beforeWrite();
        }
        number = group;
        if (group > 0) {
            preferred = group;
        }
        revision++;
        for (var input : inputs) {
            input.storage().advanceRevision();
        }
        if (applyFaces != null) {
            applyFaces.run();
        }
        owner.setChanged();
        inputs.forEach(ResourceHatchComponent::notifyResourceChange);
        return true;
    }

    void writeFields(CompoundTag data) {
        data.putInt("input_group", number);
        data.putInt("preferred_input_group", preferred);
    }

    private record Values(int number, int preferred) {

        static Values read(CompoundTag data, boolean supported) {
            int group = ResourceHatchComponent.readInt(data, "input_group", InputGroup.SHARED);
            int preferred = ResourceHatchComponent.readInt(data, "preferred_input_group", Math.max(1, group));
            if (!InputGroup.valid(group) || preferred <= 0 || group > 0 && (preferred != group || !supported)) {
                throw new IllegalArgumentException("Invalid hatch input group");
            }
            return new Values(group, preferred);
        }
    }

    private Runnable install(Values values) {
        if (revision == Long.MAX_VALUE) {
            throw new IllegalStateException("Hatch group revision exhausted");
        }
        return () -> {
            number = values.number();
            preferred = values.preferred();
            revision++;
            invalidHeader = false;
            unsupported = null;
        };
    }

    private Values readSharedOrDefault(CompoundTag tag) {
        if (!tag.contains(KEY) && host.hatchChannels().stream().noneMatch(c -> c.spec().supportsInputGroup() && tag.contains(c.resources().storage().nbtKey()))) {
            return new Values(InputGroup.SHARED, 1);
        }
        if (!(tag.get(KEY) instanceof CompoundTag data) || !data.contains("schema", Tag.TAG_INT) || data.getInt("schema") != SCHEMA ||
                !data.contains("input_group") || !data.contains("preferred_input_group")) {
            throw new IllegalArgumentException("Unsupported hatch input group header");
        }
        return Values.read(data, true);
    }

    /** Reject obsolete per-channel groups and retain affected stores through their opaque load path. */
    Runnable prepareChannel(CompoundTag tag, CompoundTag data, HatchSpec spec) {
        if (host.hatchChannels().size() == 1) {
            // The single-hatch format restores its group and contents together.
            return install(Values.read(data, spec.supportsInputGroup()));
        }
        if (data.contains("input_group") || data.contains("preferred_input_group")) {
            throw new IllegalArgumentException("Unexpected channel input group");
        }
        if (spec.supportsInputGroup()) {
            readSharedOrDefault(tag);
        }
        return PreparedLoad.EMPTY.install();
    }

    @Override
    public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        owner.claimComponentRestore(this);
        if (host.hatchChannels().size() == 1 || !canGroupInput()) {
            return PreparedLoad.EMPTY;
        }
        try {
            return new PreparedLoad(install(readSharedOrDefault(tag)));
        } catch (IllegalArgumentException invalid) {
            var rejected = tag.contains(KEY) ? tag.get(KEY).copy() : null;
            return new PreparedLoad(() -> {
                invalidHeader = true;
                unsupported = rejected;
            });
        }
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        if (host.hatchChannels().size() == 1 || !canGroupInput()) {
            return;
        }
        if (invalidHeader) {
            if (unsupported != null) {
                tag.put(KEY, unsupported.copy());
            }
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", SCHEMA);
        writeFields(data);
        tag.put(KEY, data);
    }
}
