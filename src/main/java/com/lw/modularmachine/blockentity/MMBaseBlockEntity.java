package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.BlockEntityVisualState;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationSource;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import com.mojang.datafixers.util.Either;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Internal host for per-instance components. Subclasses call super after their
 * load guards. Only entities with an existing full client tag should opt into
 * FULL. Visual updates never run the storage load path.
 */
public abstract class MMBaseBlockEntity extends BlockEntity implements StorageHost, MachineColorable {

    protected enum ClientSync {
        VISUAL,
        FULL
    }

    private final ClientSync clientSync;
    private final Tint casingTint;
    private final List<BlockEntityComponent> components = new ArrayList<>(2);
    private final List<BlockEntityVisualState> visualStates = new ArrayList<>(1);
    private final List<ConfigurationSource> sources = new ArrayList<>(1);
    private final List<ConfigurationTarget> targets = new ArrayList<>(1);
    private BlockEntityComponent restoring;
    private boolean loading;
    private boolean installing;

    protected MMBaseBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, ClientSync clientSync) {
        this(type, pos, state, clientSync, true);
    }

    /** A host supplying its own tint can omit the persistent casing component. */
    protected MMBaseBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, ClientSync clientSync, boolean installCasingColor) {
        super(type, pos, state);
        this.clientSync = Objects.requireNonNull(clientSync);
        indexConfiguration(this);
        casingTint = installCasingColor ? addComponent(new MachineColorState(this, this::onColorChanged)).tint() : null;
    }

    @Override
    public Tint machineTint() {
        return Objects.requireNonNull(casingTint, "A host without casing state must supply its own tint");
    }

    protected void onColorChanged() {}

    /**
     * Register once during construction and keep the typed component on the host.
     */
    protected final <T extends BlockEntityComponent> T addComponent(T component) {
        Objects.requireNonNull(component);
        if (component instanceof StorageComponent storage && !storage.ownedBy(this)) {
            throw new IllegalArgumentException("Cannot register another owner's storage");
        }
        for (var existing : components) {
            if (existing instanceof StorageComponent previous && component instanceof StorageComponent storage && previous.nbtKey().equals(storage.nbtKey())) {
                throw new IllegalArgumentException("Duplicate storage key: " + storage.nbtKey());
            }
            if (existing == component) {
                throw new IllegalArgumentException("Component already registered");
            }
        }
        components.add(component);
        indexConfiguration(component);
        if (component instanceof BlockEntityVisualState visualState) {
            visualStates.add(visualState);
        }

        return component;
    }

    /** Discover optional component capabilities in assembly order. */
    protected final <T> Stream<T> components(Class<T> capability) {
        return components.stream().filter(capability::isInstance).map(capability::cast);
    }

    private void indexConfiguration(Object owner) {
        if (owner instanceof ConfigurationSource source) {
            sources.add(source);
        }
        if (owner instanceof ConfigurationTarget target) {
            targets.add(target);
        }
    }

    /** Host-owned state comes first, followed by components in construction order. */
    public final Either<ConfigurationSnapshot, Component> copyConfiguration(ServerPlayer player) {
        var entries = new ArrayList<ConfigurationData>();
        for (var source : sources) {
            var result = source.captureConfiguration(player);
            if (result.right().isPresent()) {
                return Either.right(result.right().orElseThrow());
            }
            var contribution = result.left().orElseThrow();
            if (contribution.size() > ConfigurationSnapshot.MAX_ENTRIES - entries.size()) {
                return Either.right(ConfigurationData.feedback("unavailable"));
            }
            entries.addAll(contribution);
        }
        if (entries.isEmpty()) {
            return Either.right(ConfigurationData.feedback("unsupported"));
        }
        try {
            return Either.left(new ConfigurationSnapshot(entries));
        } catch (IllegalArgumentException invalid) {
            return Either.right(ConfigurationData.feedback("unavailable"));
        }
    }

    /** Prepare each owner once. Transactions with inline publication cannot share a commit. */
    public final Component pasteConfiguration(ServerPlayer player, ConfigurationSnapshot snapshot) {
        var staged = new ArrayList<ConfigurationTarget.Staged>();
        ConfigurationTarget.Exclusive exclusive = null;
        for (var target : targets) {
            switch (target.prepareConfiguration(player, snapshot)) {
                case ConfigurationTarget.Skip ignored -> {}
                case ConfigurationTarget.Rejected rejected -> {
                    return rejected.reason();
                }
                case ConfigurationTarget.Staged change -> staged.add(change);
                case ConfigurationTarget.Exclusive transaction -> {
                    if (exclusive != null) {
                        return ConfigurationData.incompatible();
                    }
                    exclusive = transaction;
                }
            }
        }
        if (exclusive != null) {
            return staged.isEmpty() ? exclusive.commit().get() : ConfigurationData.incompatible();
        }
        if (staged.isEmpty()) {
            return ConfigurationData.incompatible();
        }
        for (var change : staged) {
            change.install().run();
        }
        for (var change : staged) {
            change.publish().run();
        }
        return staged.size() == 1 ? staged.getFirst().message() : ComponentUtils.formatList(staged, ConfigurationTarget.Staged::message);
    }

    protected final void saveVisualState(CompoundTag tag) {
        for (var visual : visualStates) {
            visual.save(tag);
        }
    }

    private void restoreVisualState(CompoundTag tag) {
        for (var visual : visualStates) {
            visual.restore(tag);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        for (var component : components) {
            component.save(tag, registries);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (loading) {
            throw new IllegalStateException("Reentrant component load");
        }
        loading = true;
        installing = true;
        try {
            for (var component : components) {
                component.validateLoad();
            }
            var prepared = new ArrayList<BlockEntityComponent.PreparedLoad>(components.size());
            for (var component : components) {
                if (component instanceof BlockEntityComponent.Staged staged) {
                    restoring = component;
                    try {
                        prepared.add(Objects.requireNonNull(staged.prepareLoad(tag, registries)));
                    } finally {
                        restoring = null;
                    }
                }
            }
            super.loadAdditional(tag, registries);
            // Legacy components still receive their original dispatch, before any staged
            // inventory is installed.
            for (var component : components) {
                if (!(component instanceof BlockEntityComponent.Staged)) {
                    restoring = component;
                    try {
                        component.restore(tag, registries);
                    } finally {
                        restoring = null;
                    }
                }
            }
            for (var load : prepared) {
                load.install().run();
            }
            installing = false;
            for (var load : prepared) {
                load.publish().run();
            }
        } finally {
            installing = false;
            loading = false;
        }
    }

    @Override
    public final boolean loadingComponents() {
        return installing;
    }

    @Override
    public final BlockEntity storageOwner() {
        return this;
    }

    /**
     * Consume the host's dispatch before a storage component reads any NBT.
     * Reentrant calls during decoding cannot reuse the validated load.
     */
    @Override
    public final void claimComponentRestore(BlockEntityComponent component) {
        if (component == null || restoring != component) {
            throw new IllegalStateException("Component restore requires its host's validated load");
        }
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Component restore");
        }
        restoring = null;
    }

    protected enum DetachReason {
        REMOVED,
        CHUNK_UNLOADED
    }

    /** Called after all components have attached. */
    protected void afterAttach() {}

    /** Stop host dependencies before components detach, possibly more than once. */
    protected void beforeDetach(DetachReason reason) {}

    /** Notify observers that need the platform's updated removal state. */
    protected void afterDetach() {}

    @Override
    public final void onLoad() {
        super.onLoad();
        for (var component : components) {
            component.attached();
        }
        afterAttach();
    }

    @Override
    public final void setRemoved() {
        beforeDetach(DetachReason.REMOVED);
        // Dependents (network connections, automatic transfer) stop before storage.
        for (var component : components.reversed()) {
            component.removed();
        }
        super.setRemoved();
        afterDetach();
    }

    @Override
    public final void onChunkUnloaded() {
        beforeDetach(DetachReason.CHUNK_UNLOADED);
        for (var component : components.reversed()) {
            component.chunkUnloaded();
        }
        super.onChunkUnloaded();
        afterDetach();
    }

    @Override
    public final CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        if (clientSync == ClientSync.FULL) {
            return saveWithoutMetadata(registries);
        }
        var tag = new CompoundTag();
        saveVisualState(tag);
        writeClientData(tag, registries);

        return tag;
    }

    @Override
    public final void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        if (clientSync == ClientSync.FULL) {
            super.handleUpdateTag(tag, registries);
            return;
        }
        if (level == null || level.isClientSide) {
            restoreVisualState(tag);
            readClientData(tag, registries);
        }
    }

    @Override
    public final void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet, HolderLookup.Provider registries) {
        if (!packet.getTag().isEmpty()) {
            handleUpdateTag(packet.getTag(), registries);
        }
    }

    /** Additional display fields specific to a compact client tag. */
    protected void writeClientData(CompoundTag tag, HolderLookup.Provider registries) {}

    protected void readClientData(CompoundTag tag, HolderLookup.Provider registries) {}
}
