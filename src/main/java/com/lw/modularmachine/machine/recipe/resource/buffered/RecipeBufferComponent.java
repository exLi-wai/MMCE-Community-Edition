package com.lw.modularmachine.machine.recipe.resource.buffered;

import net.minecraft.world.level.block.entity.BlockEntity;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import java.util.function.LongSupplier;
import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import java.util.UUID;

/**
 * Owns one local buffer. Adapter units, direction and capacities are supplied
 * by the hatch role.
 */
public final class RecipeBufferComponent implements BlockEntityComponent {
  /** Internal access for the six local resource adapters. */
  public interface Host {
    RecipeBufferComponent recipeBuffer();
  }

  private final MMBaseBlockEntity owner;
  private final LongSupplier storageLimit;
  private final long savedAmountLimit;
  private final LongEnergyBuffer buffer;
  private final UUID recipeBufferIdentity = UUID.randomUUID();
  private final String nbtKey;
  private final Set<Runnable> recipeBufferObservers = Collections.newSetFromMap(new WeakHashMap<>());
  private long observedStorageLimit = Long.MIN_VALUE;

  /**
   * Amount available now, and the next tick at which its transfer allowance can
   * recover.
   */
  public record RecipeBufferSnapshot(long amount, long recoveryTick) {
  }

  public RecipeBufferComponent(MMBaseBlockEntity owner, long capacity, String nbtKey, boolean input, long savedAmountLimit, LongSupplier storageLimit) {
    this.owner = owner;
    this.storageLimit = storageLimit == null ? () -> capacity : storageLimit;
    this.savedAmountLimit = savedAmountLimit;
    this.nbtKey = nbtKey;
    buffer = new LongEnergyBuffer(
        capacity,
        capacity,
        input,
        () -> owner.getLevel() == null ? 0L : owner.getLevel().getGameTime(),
        this::requireMutation,
        owner::setChanged);
  }

  public UUID recipeBufferIdentity() {
    return recipeBufferIdentity;
  }

  public long receive(long amount, boolean simulate) {
    return live() && !RecipeLifecyclePublisher.isDispatching() ? buffer.receiveEnergyLong(amount, simulate) : 0;
  }

  public long available() {
    return live() && storageLimit() > 0 ? buffer.extractableNow() : 0;
  }

  public long space() {
    return live() ? Math.min(Math.max(0, storageLimit() - buffer.stored()), buffer.receivableNow()) : 0;
  }

  private long storageLimit() {
    return storageLimit.getAsLong();
  }

  public long extract(long amount) {
    return live() && !RecipeLifecyclePublisher.isDispatching() ? buffer.extractEnergyLong(amount, false) : 0;
  }

  public long stored() {
    return live() ? buffer.stored() : 0;
  }

  public long capacity() {
    return buffer.capacity();
  }

  public LongEnergyBuffer.Lease acquireRecipeBuffer() {
    if (!live()) {
      throw new IllegalStateException("Buffered hatch is not live");
    }
    return buffer.acquire();
  }

  public RecipeBufferSnapshot recipeBufferSnapshot(boolean output) {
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
    return new RecipeBufferSnapshot(amount, amount < recovered ? owner.getLevel().getGameTime() + 1 : Long.MAX_VALUE);
  }

  /**
   * Weak subscriptions belong to planning; close explicitly detaches their
   * callbacks.
   */
  public void watchRecipeBuffer(Runnable observer) {
    if (live() && recipeBufferObservers.add(observer)) {
      observedStorageLimit = storageLimit();
    }
  }

  public void stopObservingRecipeBuffer(Runnable observer) {
    recipeBufferObservers.remove(observer);
  }

  private void recipeBufferChanged() {
    for (var observer : new ArrayList<>(recipeBufferObservers)) {
      observer.run();
    }
  }

  public void checkStorageLimit() {
    // Inventory-backed limits (life-essence orbs) change independently of the
    // buffer.
    // Cosmetic dirty marks must not repeatedly restart otherwise stable
    // observations.
    if (!buffer.isInTransaction() && !recipeBufferObservers.isEmpty() && live()) {
      long limit = storageLimit();
      if (limit != observedStorageLimit) {
        observedStorageLimit = limit;
        recipeBufferChanged();
      }
    }
  }

  @Override
  public void detach() {
    recipeBufferChanged();
    recipeBufferObservers.clear();
  }

  public BlockEntity owner() {
    return owner;
  }

  public boolean live() {
    if (!(owner.getLevel() instanceof ServerLevel server)) {
      return false;
    }
    ServerThreadGuard.require(server, "Buffered input hatch resource access");
    return !owner.isRemoved()
        && server.hasChunkAt(owner.getBlockPos())
        && server.getBlockEntity(owner.getBlockPos()) == owner;
  }

  public void requireMutation() {
    if (owner.getLevel() instanceof ServerLevel server) {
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
  public void save(CompoundTag tag, HolderLookup.Provider registries) {
    tag.putLong(nbtKey, buffer.stored());
  }

  @Override
  public void validateLoad() {
    requireMutation();
    if (buffer.isInTransaction()) {
      throw new IllegalStateException("Cannot replace a leased buffer");
    }
  }

  @Override
  public void restore(CompoundTag tag, HolderLookup.Provider registries) {
    owner.claimComponentRestore(this);
    buffer.loadPreservingExcess(Math.min(tag.getLong(nbtKey), savedAmountLimit));
  }

}
