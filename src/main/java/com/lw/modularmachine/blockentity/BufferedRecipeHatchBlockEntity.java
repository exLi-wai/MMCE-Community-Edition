package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Owns one local buffer. Adapter units, direction and capacities are supplied
 * by the hatch role.
 */
public abstract class BufferedRecipeHatchBlockEntity extends MMBaseBlockEntity implements MachineColorable {
  private final MachineColorState colorState = addVisualState(new MachineColorState(this));
  private final LongEnergyBuffer buffer;
  private final java.util.UUID recipeBufferIdentity = java.util.UUID.randomUUID();
  private final String nbtKey;
  private final Set<Runnable> recipeBufferObservers = Collections.newSetFromMap(new WeakHashMap<>());
  private long observedStorageLimit = Long.MIN_VALUE;

  /**
   * Amount available now, and the next tick at which its transfer allowance can
   * recover.
   */
  public record RecipeBufferSnapshot(long amount, long recoveryTick) {
  }

  protected BufferedRecipeHatchBlockEntity(BlockEntityType<?> type, BlockPos position, BlockState state, long capacity, String nbtKey) {
    this(type, position, state, capacity, nbtKey, true);
  }

  protected BufferedRecipeHatchBlockEntity(BlockEntityType<?> type, BlockPos position, BlockState state, long capacity, String nbtKey, boolean input) {
    super(type, position, state, ClientSync.VISUAL);
    this.nbtKey = nbtKey;
    buffer = new LongEnergyBuffer(
        capacity,
        capacity,
        input,
        () -> level == null ? 0L : level.getGameTime(),
        this::requireMutation,
        this::setChanged);
  }

  @Override
  public final MachineColorable.Tint machineTint() {
    return colorState.tint();
  }

  public final java.util.UUID recipeBufferIdentity() {
    return recipeBufferIdentity;
  }

  public final long receive(long amount, boolean simulate) {
    return live() && !RecipeLifecyclePublisher.isDispatching() ? buffer.receiveEnergyLong(amount, simulate) : 0;
  }

  public final long available() {
    return live() && storageLimit() > 0 ? buffer.extractableNow() : 0;
  }

  public final long space() {
    return live() ? Math.min(Math.max(0, storageLimit() - buffer.stored()), buffer.receivableNow()) : 0;
  }

  protected long storageLimit() {
    return buffer.capacity();
  }

  protected final long extract(long amount) {
    return live() && !RecipeLifecyclePublisher.isDispatching() ? buffer.extractEnergyLong(amount, false) : 0;
  }

  public final long stored() {
    return live() ? buffer.stored() : 0;
  }

  public final long capacity() {
    return buffer.capacity();
  }

  public final LongEnergyBuffer.Lease acquireRecipeBuffer() {
    if (!live()) {
      throw new IllegalStateException("Buffered hatch is not live");
    }
    return buffer.acquire();
  }

  public final RecipeBufferSnapshot recipeBufferSnapshot(boolean output) {
    if (!live()) {
      return new RecipeBufferSnapshot(0, Long.MAX_VALUE);
    }
    long limit = storageLimit();
    long stored = buffer.stored();
    long amount = output ? Math
        .min(Math.max(0, limit - stored), buffer.receivableNow()) : limit > 0 ? buffer.extractableNow() : 0;
    long recovered = output ? Math.max(
        0,
        Math.min(Math.min(limit - stored, buffer.capacity() - stored), buffer.transferLimit())) : limit > 0 ? Math
            .min(stored, buffer.transferLimit()) : 0;
    return new RecipeBufferSnapshot(amount, amount < recovered ? level.getGameTime() + 1 : Long.MAX_VALUE);
  }

  /**
   * Weak subscriptions belong to planning; close explicitly detaches their
   * callbacks.
   */
  public final void watchRecipeBuffer(Runnable observer) {
    if (live()) {
      observedStorageLimit = storageLimit();
      recipeBufferObservers.add(observer);
    }
  }

  public final void stopObservingRecipeBuffer(Runnable observer) {
    recipeBufferObservers.remove(observer);
  }

  private void recipeBufferChanged() {
    for (var observer : new ArrayList<>(recipeBufferObservers)) {
      observer.run();
    }
  }

  @Override
  public void setChanged() {
    super.setChanged();
    // Inventory-backed limits (life-essence orbs) change independently of the
    // buffer.
    // Cosmetic dirty marks must not repeatedly restart otherwise stable
    // observations.
    if (buffer != null && !buffer.isInTransaction() && !recipeBufferObservers.isEmpty() && live()) {
      long limit = storageLimit();
      if (limit != observedStorageLimit) {
        observedStorageLimit = limit;
        recipeBufferChanged();
      }
    }
  }

  @Override
  public void setRemoved() {
    recipeBufferChanged();
    super.setRemoved();
  }

  @Override
  public void onChunkUnloaded() {
    recipeBufferChanged();
    super.onChunkUnloaded();
  }

  protected final boolean live() {
    if (!(level instanceof ServerLevel server)) {
      return false;
    }
    ServerThreadGuard.require(server, "Buffered input hatch resource access");
    return !isRemoved() && server.hasChunkAt(worldPosition) && server.getBlockEntity(worldPosition) == this;
  }

  protected final void requireMutation() {
    if (level instanceof ServerLevel server) {
      ServerThreadGuard.require(server, "Buffered input hatch resource mutation");
      if (RecipeLifecyclePublisher.isDispatching()) {
        throw new IllegalStateException("Buffered input hatch mutation during recipe callbacks");
      }
      // Covers external transfers, NBT replacement and leases, including rollback.
      // Callbacks only enqueue a later capture, so no observer reads a live lease.
      recipeBufferChanged();
    }
  }

  @Override
  protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.saveAdditional(tag, registries);
    tag.putLong(nbtKey, buffer.stored());
  }

  @Override
  protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    requireMutation();
    buffer.loadPreservingExcess(Math.min(tag.getLong(nbtKey), savedAmountLimit()));
    super.loadAdditional(tag, registries);
  }

  protected long savedAmountLimit() {
    return Long.MAX_VALUE;
  }
}
