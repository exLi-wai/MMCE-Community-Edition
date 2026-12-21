package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.BlockEntityVisualState;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Internal host for per-instance components. Subclasses call super after their
 * load guards. Only entities with an existing full client tag should opt into
 * FULL. Visual updates never run the storage load path.
 */
public abstract class MMBaseBlockEntity extends BlockEntity {
  protected enum ClientSync {
    VISUAL,
    FULL
  }

  private final ClientSync clientSync;
  private final List<BlockEntityComponent> components = new ArrayList<>(2);
  private BlockEntityComponent restoring;

  protected MMBaseBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, ClientSync clientSync) {
    super(type, pos, state);
    this.clientSync = Objects.requireNonNull(clientSync);
  }

  /**
   * Register once during construction and keep the typed component on the host.
   */
  protected final <T extends BlockEntityComponent> T addComponent(T component) {
    Objects.requireNonNull(component);
    for (var existing : components) {
      if (existing == component) {
        throw new IllegalArgumentException("Component already registered");
      }
    }
    components.add(component);

    return component;
  }

  protected final void saveVisualState(CompoundTag tag) {
    for (var component : components) {
      if (component instanceof BlockEntityVisualState visual) {
        visual.save(tag);
      }
    }
  }

  private void restoreVisualState(CompoundTag tag) {
    for (var component : components) {
      if (component instanceof BlockEntityVisualState visual) {
        visual.restore(tag);
      }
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
    for (var component : components) {
      component.validateLoad();
    }
    super.loadAdditional(tag, registries);
    for (var component : components) {
      restoring = component;
      try {
        component.restore(tag, registries);
      } finally {
        restoring = null;
      }
    }
  }

  /**
   * Consume the host's dispatch before a storage component reads any NBT.
   * Reentrant calls during decoding cannot reuse the validated load.
   */
  public final void claimComponentRestore(BlockEntityComponent component) {
    if (component == null || restoring != component) {
      throw new IllegalStateException("Component restore requires its host's validated load");
    }
    if (level instanceof ServerLevel server) {
      ServerThreadGuard.require(server, "Component restore");
    }
    restoring = null;
  }

  @Override
  public void onLoad() {
    super.onLoad();
    for (var component : components) {
      component.attached();
    }
  }

  @Override
  public void setRemoved() {
    for (var component : components) {
      component.detach();
    }
    super.setRemoved();
  }

  @Override
  public void onChunkUnloaded() {
    for (var component : components) {
      component.detach();
    }
    super.onChunkUnloaded();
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
