package com.lw.modularmachine.blockentity.ae2;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.machine.network.pattern.PatternProviderConfigurationData;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Optional;
import java.util.UUID;

/**
 * Internal reference-only machine component. It owns no AE node or physical
 * cache.
 */
public final class PatternMirrorBlockEntity extends MMBaseBlockEntity implements MachineColorable, ConfigurationTarget {

    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    public static final String DATA_TAG = "pattern_mirror";
    private final UUID instance = UUID.randomUUID();
    private PatternProviderReference target;
    private long bindingRevision;
    private Tag opaque;

    public PatternMirrorBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.PATTERN_MIRROR_ENTITY.get(), position, state, ClientSync.VISUAL);
    }

    @Override
    public final MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    public UUID instanceId() {
        return instance;
    }

    public long bindingRevision() {
        return bindingRevision;
    }

    public Optional<PatternProviderReference> binding() {
        return Optional.ofNullable(target);
    }

    public boolean schemaSupported() {
        return opaque == null;
    }

    public Optional<PatternProviderBlockEntity> resolveProvider() {
        if (!(level instanceof ServerLevel server)) {
            return Optional.empty();
        }
        ServerThreadGuard.require(server, "Pattern mirror resolution");
        if (opaque != null || target == null || isRemoved() || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this || !target.dimension().equals(server.dimension().location()) || !server.hasChunkAt(target.position())) {
            return Optional.empty();
        }
        var entity = server.getBlockEntity(target.position());
        return entity instanceof PatternProviderBlockEntity provider && !provider.isRemoved() && provider.schemaSupported() && provider.providerId().equals(target.provider()) ? Optional.of(provider) : Optional.empty();
    }

    public boolean bind(Player player, long expectedRevision, PatternProviderReference reference) {
        if (!(level instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Pattern mirror binding");
        if (opaque != null || isRemoved() || expectedRevision != bindingRevision || bindingRevision == Long.MAX_VALUE || !reference.dimension().equals(server.dimension().location()) || player.level() != server || !player.isAlive() || player.isSpectator() || !player.mayBuild() || !player.canInteractWithBlock(worldPosition, 0) || !server.mayInteract(player, worldPosition) || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this || UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching()) {
            return false;
        }
        // A missing chunk pauses an existing binding; a new binding requires a live
        // identity proof.
        if (!server.hasChunkAt(reference.position()) || !(server.getBlockEntity(reference.position()) instanceof PatternProviderBlockEntity provider) || !provider.canMutate() || !provider.providerId().equals(reference.provider())) {
            return false;
        }
        if (reference.equals(target)) {
            return true;
        }
        var previous = resolveProvider().orElse(null);
        target = reference;
        bindingRevision++;
        setChanged();
        notifyStructure();
        notifyProviders(previous);
        return true;
    }

    @Override
    protected void afterAttach() {
        notifyStructure();
    }

    @Override
    protected void beforeDetach(DetachReason reason) {
        disconnect();
    }

    private void disconnect() {
        if (level instanceof ServerLevel server) {
            var previous = resolveProvider().orElse(null);
            StructureChangeRouter.blockChanged(server, worldPosition);
            PatternProductionService.gatewayChanged(this, false);
            if (previous != null) {
                previous.connection().patternsChanged();
            }
        }
    }

    private void notifyStructure() {
        if (level instanceof ServerLevel server) {
            PatternProductionService.gatewayChanged(this, true);
            StructureChangeRouter.blockChanged(server, worldPosition);
        }
    }

    private void notifyProviders(PatternProviderBlockEntity previous) {
        // Resolve the old target before rebinding: structure invalidation can only
        // discover the new target once the binding has changed.
        if (previous != null) {
            previous.connection().patternsChanged();
        }
        var current = resolveProvider().orElse(null);
        if (current != null && current != previous) {
            current.connection().patternsChanged();
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (opaque != null) {
            tag.put(DATA_TAG, opaque.copy());
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", 1);
        data.putLong("revision", bindingRevision);
        if (target != null) {
            data.put("target", target.save());
        }
        tag.put(DATA_TAG, data);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Pattern mirror load");
            if (UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching()) {
                throw new IllegalStateException("Cannot reload mirror during a read-only callback");
            }
        }
        super.loadAdditional(tag, registries);
        long previousRevision = bindingRevision;
        boolean live = level instanceof ServerLevel && level.hasChunkAt(worldPosition) && level.getBlockEntity(worldPosition) == this;
        var previous = live ? resolveProvider().orElse(null) : null;
        if (level != null && level.isClientSide) {
            return;
        }
        target = null;
        bindingRevision = 0;
        opaque = null;
        if (tag.contains(DATA_TAG)) {
            try {
                if (!tag.contains(DATA_TAG, Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException();
                }
                var data = tag.getCompound(DATA_TAG);
                if (!data.contains("schema", Tag.TAG_INT) || data.getInt("schema") != 1 || !data.contains("revision", Tag.TAG_LONG) || data.getLong("revision") < 0 || data.contains("target") && !data.contains("target", Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException();
                }
                bindingRevision = data.getLong("revision");
                if (data.contains("target")) {
                    target = PatternProviderReference.load(data.getCompound("target"));
                }
            } catch (RuntimeException invalid) {
                opaque = tag.get(DATA_TAG).copy();
                target = null;
            }
        }
        if (live) {
            bindingRevision = Math.max(bindingRevision, previousRevision == Long.MAX_VALUE ? Long.MAX_VALUE : previousRevision + 1);
        }
        notifyStructure();
        if (live) {
            notifyProviders(previous);
        }
    }

    @Override
    public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot saved) {
        var providerData = saved.find(PatternProviderConfigurationData.TYPE).orElse(null);
        if (providerData == null) {
            return Skip.INSTANCE;
        }
        var reference = providerData.reference();
        if (!reference.dimension().equals(player.serverLevel().dimension().location())) {
            return new Rejected(ConfigurationData.feedback("cross_dimension"));
        }
        long expected = bindingRevision();
        return new Exclusive(() -> bind(player, expected, reference) ? ConfigurationData.applied(providerData) : ConfigurationData.incompatible());
    }
}
