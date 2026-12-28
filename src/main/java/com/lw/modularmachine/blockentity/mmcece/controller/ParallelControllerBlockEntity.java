package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationSource;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;
import com.lw.modularmachine.machine.parallel.ParallelControllerTier;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;

import com.mojang.datafixers.util.Either;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Parallel contribution; editable tiers use server configuration, fixed tiers
 * retain their declared value.
 */
public final class ParallelControllerBlockEntity extends MMBaseBlockEntity implements MenuProvider, MachineColorable, ConfigurationSource, ConfigurationTarget {

    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    private final ParallelControllerTier tier;
    private UUID instance = UUID.randomUUID();
    private Integer configured;
    private long revision;
    private Tag opaque;

    public ParallelControllerBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.PARALLEL_CONTROLLER_ENTITY.get(), position, state, ClientSync.FULL);
        tier = ((ParallelControllerBlock) state.getBlock()).tier();
    }

    @Override
    public final MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    public ParallelControllerTier tier() {
        return tier;
    }

    public UUID instance() {
        return instance;
    }

    public long revision() {
        return revision;
    }

    public boolean schemaSupported() {
        return opaque == null;
    }

    public int maximum() {
        return tier.maximum();
    }

    public int parallelism() {
        return !tier.configurable() || configured == null ? maximum() : Math.min(configured, maximum());
    }

    public boolean update(Player player, long expectedRevision, int value) {
        if (!tier.configurable() || !(level instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Parallel controller update");
        if (!schemaSupported() || isRemoved() || RecipeLifecyclePublisher.isDispatching() || revision == Long.MAX_VALUE || revision != expectedRevision || value < 0 || value > maximum() || player.level() != server || player.isSpectator() || !player.mayBuild() || player.distanceToSqr(worldPosition.getCenter()) > 64 || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this || !server.mayInteract(player, worldPosition)) {
            return false;
        }
        if (parallelism() == value) {
            return true;
        }
        configured = value;
        revision++;
        setChanged();

        return true;
    }

    @Override
    protected void afterAttach() {
        notifyStructure();
    }

    @Override
    protected void beforeDetach(DetachReason reason) {
        notifyStructure();
    }

    private void notifyStructure() {
        if (level instanceof ServerLevel server) {
            StructureChangeRouter.blockChanged(server, worldPosition);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (opaque != null) {
            tag.put("parallel_controller", opaque.copy());
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", 1);
        data.putUUID("instance", instance);
        data.putLong("revision", revision);
        if (configured != null) {
            data.putInt("value", configured);
        }
        tag.put("parallel_controller", data);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Parallel controller load");
            if (RecipeLifecyclePublisher.isDispatching()) {
                throw new IllegalStateException("Cannot reload parallel controls during a read-only notification");
            }
        }
        super.loadAdditional(tag, registries);
        configured = null;
        opaque = null;
        revision = 0;
        if (!tag.contains("parallel_controller")) {
            return;
        }
        var data = tag.getCompound("parallel_controller");
        if (!tag.contains("parallel_controller", Tag.TAG_COMPOUND) || !Set.of("schema", "instance", "revision", "value").containsAll(data.getAllKeys()) || !data.contains("schema", Tag.TAG_INT) || data.getInt("schema") != 1 || !data.hasUUID("instance") || !data.contains("revision", Tag.TAG_LONG) || data.getLong("revision") < 0 || data.contains("value") && (!data.contains("value", Tag.TAG_INT) || data.getInt("value") < 0)) {
            opaque = tag.get("parallel_controller").copy();
            notifyStructure();
            return;
        }
        instance = data.getUUID("instance");
        revision = data.getLong("revision");
        configured = tier.configurable() && data.contains("value") ? data.getInt("value") : null;
        notifyStructure();
    }

    @Override
    public Component getDisplayName() {
        return getBlockState().getBlock().getName();
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return !player.isSpectator() && tier.configurable() && schemaSupported() ? new ParallelControllerMenu(id, inventory, this) : null;
    }

    @Override
    public Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player) {
        if (!schemaSupported()) {
            return Either.right(ConfigurationData.feedback("unsupported"));
        }
        return Either.left(List.of(new ParallelConfigurationData(parallelism())));
    }

    @Override
    public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot saved) {
        var parallel = saved.find(ParallelConfigurationData.TYPE).orElse(null);
        if (parallel == null) {
            return Skip.INSTANCE;
        }
        if (parallel.value() > maximum()) {
            return new Rejected(ConfigurationData.feedback("out_of_range"));
        }
        long expected = revision();
        return new Exclusive(() -> update(player, expected, parallel.value()) ? ConfigurationData.applied(parallel) : ConfigurationData.incompatible());
    }
}
