package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.BlockEntityVisualState;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Internal host for per-instance visual components. Subclasses call super after
 * their load guards. Only entities with an existing full client tag should opt
 * into FULL. Visual updates never run the storage load path.
 */
public abstract class MMBaseBlockEntity extends BlockEntity {
  protected enum ClientSync {
    VISUAL,
    FULL
  }

  private final ClientSync clientSync;
  private final List<BlockEntityVisualState> visuals = new ArrayList<>(1);

  protected MMBaseBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, ClientSync clientSync) {
    super(type, pos, state);
    this.clientSync = Objects.requireNonNull(clientSync);
  }

  /**
   * Register once during construction and keep the typed component on the host.
   */
  protected final <T extends BlockEntityVisualState> T addVisualState(T component) {
    visuals.add(Objects.requireNonNull(component));

    return component;
  }

  protected final void saveVisualState(CompoundTag tag) {
    for (var component : visuals) {
      component.save(tag);
    }
  }

  private void restoreVisualState(CompoundTag tag) {
    for (var component : visuals) {
      component.restore(tag);
    }
  }

  @Override
  protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.saveAdditional(tag, registries);
    saveVisualState(tag);
  }

  @Override
  protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.loadAdditional(tag, registries);
    restoreVisualState(tag);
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
  protected void writeClientData(CompoundTag tag, HolderLookup.Provider registries) {
  }

  protected void readClientData(CompoundTag tag, HolderLookup.Provider registries) {
  }
}
