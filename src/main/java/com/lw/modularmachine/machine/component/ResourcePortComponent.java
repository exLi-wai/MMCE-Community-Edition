package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import java.util.function.BooleanSupplier;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.block.MachinePortBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;
import java.math.BigInteger;
import com.lw.modularmachine.storage.TransactionalFluidTank;
import com.lw.modularmachine.storage.TransactionalChemicalTank;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;
import java.util.Arrays;

/**
 * Internal physical storage, configuration, capabilities and short transaction
 * leases of one port.
 */
public class ResourcePortComponent implements BlockEntityComponent {
  private final MMBaseBlockEntity owner;
  private final ResourcePortHost host;
  private final BooleanSupplier supported;
  private final Runnable writeGuard;
  private final TransactionalFluidTank[] fluids;
  private final TransactionalChemicalTank[] chemicals;
  private final boolean bulk;

  private static final int ALL_AUTO_IO_FACES = 0x3F;
  private final PortKind kind;
  private final HatchTier tier;
  private final TransactionalItemStackHandler items;
  private final LongEnergyBuffer energy;
  private final IItemHandler itemCapability;
  private final IFluidHandler fluidCapability;
  private final IEnergyStorage energyCapability;
  private final ExternalEnergyStorage longEnergyCapability;
  private boolean energyAccessActive;
  private final PortAutoTransfer autoTransfer;

  private long resourceRevision;
  private int inputGroup = InputGroup.SHARED;
  private long groupRevision;
  private int preferredInputGroup = 1;
  private int autoIoMask;
  private CompoundTag unsupportedData;

  public ResourcePortComponent(MachinePortBlockEntity owner, BlockState state) {
    this(owner, state, 1, () -> true, () -> {
    });
  }

  public <T extends MMBaseBlockEntity & ResourcePortHost> ResourcePortComponent(T owner, BlockState state, int rows, BooleanSupplier supported, Runnable writeGuard) {
    this.owner = owner;
    this.host = owner;
    this.supported = supported;
    this.writeGuard = writeGuard;
    bulk = owner.getType() != MachineRegistries.PORT_ENTITY.get();
    autoTransfer = bulk ? null : new PortAutoTransfer();
    MachinePortBlock block = (MachinePortBlock) state.getBlock();
    kind = block.kind();
    tier = block.tier();
    autoIoMask = defaultAutoIoMask();
    items = new TransactionalItemStackHandler(
        block.itemSlots(),
        block.itemSlotLimit(),
        this::assertMutationThread,
        this::beforeResourceWrite,
        this::changed,
        kind == PortKind.ITEM_INPUT,
        kind.resource() == ResourceType.ITEM && !bulk ? autoTransfer::itemTransferAvailable : null);
    fluids = new TransactionalFluidTank[kind.resource() == ResourceType.FLUID ? rows : 1];
    chemicals = new TransactionalChemicalTank[kind.resource() == ResourceType.CHEMICAL ? rows : 1];
    Arrays.setAll(
        fluids,
        index -> new TransactionalFluidTank(
            block.fluidCapacity(),
            this::assertMutationThread,
            this::beforeResourceWrite,
            this::changed));
    Arrays.setAll(
        chemicals,
        index -> new TransactionalChemicalTank(
            block.chemicalCapacity(),
            this::assertMutationThread,
            this::beforeResourceWrite,
            this::changed));
    energy = new LongEnergyBuffer(
        kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchCapacity(tier) : 1,
        kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchTransfer(tier) : 1,
        kind.isInput(),
        () -> owner.getLevel() == null ? 0 : owner.getLevel().getGameTime(),
        this::beforeResourceWrite,
        this::changed);

    longEnergyCapability = new ExternalEnergyStorage() {
      @Override
      public long receiveEnergy(long amount, boolean simulate) {
        return transferCapabilityEnergy(EnergyAmount.of(Math.max(0, amount)), simulate, true, true).floorLong();
      }

      @Override
      public long extractEnergy(long amount, boolean simulate) {
        return transferCapabilityEnergy(EnergyAmount.of(Math.max(0, amount)), simulate, false, true).floorLong();
      }

      @Override
      public EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
        return transferCapabilityEnergy(amount, simulate, true, false);
      }

      @Override
      public EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
        return transferCapabilityEnergy(amount, simulate, false, false);
      }

      @Override
      public long stored() {
        return exactStored().floorLong();
      }

      @Override
      public EnergyAmount exactStored() {
        assertMutationThread();
        return energyCapabilityAvailable() ? energy.exactStored() : EnergyAmount.ZERO;
      }

      @Override
      public long capacity() {
        return energy.capacity();
      }

      @Override
      public boolean canReceive() {
        assertMutationThread();
        return energyCapabilityAvailable() && kind.isInput();
      }

      @Override
      public boolean canExtract() {
        assertMutationThread();
        return energyCapabilityAvailable() && !kind.isInput();
      }
    };

    energyCapability = new IEnergyStorage() {

      @Override
      public int receiveEnergy(int amount, boolean simulate) {
        return (int) longEnergyCapability.receiveEnergy(amount, simulate);
      }

      @Override
      public int extractEnergy(int amount, boolean simulate) {
        return (int) longEnergyCapability.extractEnergy(amount, simulate);
      }

      @Override
      public int getEnergyStored() {
        return (int) Math.min(Integer.MAX_VALUE, longEnergyCapability.stored());
      }

      @Override
      public int getMaxEnergyStored() {
        return energy.getMaxEnergyStored();
      }

      @Override
      public boolean canExtract() {
        return longEnergyCapability.canExtract();
      }

      @Override
      public boolean canReceive() {
        return longEnergyCapability.canReceive();
      }
    };

    itemCapability = new IItemHandler() {
      @Override
      public int getSlots() {
        return autoTransferBusy() ? 0 : items.getSlots();
      }

      @Override
      public ItemStack getStackInSlot(int slot) {
        return autoTransferBusy() ? ItemStack.EMPTY : items.getStackInSlot(slot);
      }

      @Override
      public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return unsupportedData == null && kind.isInput() && !autoTransferBusy() ? items
            .insertItem(slot, stack, simulate) : stack;

      }

      @Override
      public ItemStack extractItem(int slot, int amount, boolean simulate) {
        return unsupportedData == null
            && !autoTransferBusy()
            && (!kind.isInput() || slot >= items.writableSlots()) ? items
                .extractItem(slot, amount, simulate) : ItemStack.EMPTY;
      }

      @Override
      public int getSlotLimit(int slot) {
        return autoTransferBusy() ? 0 : items.getSlotLimit(slot);
      }

      @Override
      public boolean isItemValid(int slot, ItemStack stack) {
        return kind.isInput() && !autoTransferBusy() && items.isItemValid(slot, stack);
      }
    };

    fluidCapability = new IFluidHandler() {

      @Override
      public int getTanks() {
        return autoTransferBusy() ? 0 : fluids[0].getTanks();
      }

      @Override
      public FluidStack getFluidInTank(int index) {
        return autoTransferBusy() ? FluidStack.EMPTY : fluids[0].getFluidInTank(index);
      }

      @Override
      public int getTankCapacity(int index) {
        return fluids[0].getTankCapacity(index);
      }

      @Override
      public boolean isFluidValid(int index, FluidStack stack) {
        return kind.isInput() && !autoTransferBusy() && fluids[0].isFluidValid(index, stack);
      }

      @Override
      public int fill(FluidStack stack, FluidAction action) {
        return unsupportedData == null && kind.isInput() && !autoTransferBusy() ? fluids[0].fill(stack, action) : 0;
      }

      @Override
      public FluidStack drain(FluidStack stack, FluidAction action) {
        return unsupportedData == null && !kind.isInput() && !autoTransferBusy() ? fluids[0]
            .drain(stack, action) : FluidStack.EMPTY;
      }

      @Override
      public FluidStack drain(int amount, FluidAction action) {
        return unsupportedData == null && !kind.isInput() && !autoTransferBusy() ? fluids[0]
            .drain(amount, action) : FluidStack.EMPTY;
      }

    };

  }

  public void changed() {
    if (owner.getLevel() instanceof ServerLevel server) {
      if (!server.getServer().isSameThread()) {
        throw new IllegalStateException("Port write outside server thread");
      }
      resourceRevision = Math.incrementExact(resourceRevision);
      owner.setChanged();
      StructureChangeRouter.resourceChanged(server, host);
    }
  }

  private boolean energyCapabilityAvailable() {
    return owner.getLevel() instanceof ServerLevel
        && !owner.isRemoved()
        && schemaSupported()
        && kind.resource() == ResourceType.ENERGY
        && !energyAccessActive
        && !resourceTransactionInProgress()
        && !RecipeLifecyclePublisher.isDispatching();
  }

  private EnergyAmount transferCapabilityEnergy(EnergyAmount requested, boolean simulate, boolean receive, boolean wholeFe) {
    assertMutationThread();
    if (!energyCapabilityAvailable() || receive != kind.isInput() || requested.isZero()) {
      return EnergyAmount.ZERO;
    }
    EnergyAmount available = receive ? energy.receivableAmount() : energy.extractableAmount();
    EnergyAmount moved = requested.min(available);
    if (wholeFe) {
      moved = EnergyAmount.of(moved.floorLong());
    }
    if (simulate || moved.isZero()) {
      return moved;
    }
    energyAccessActive = true;
    try (var lease = acquireEnergyStart(resourceRevision)) {
      if (!lease.transferExternalExact(moved)) {
        throw new IllegalStateException("Energy capability allowance changed");
      }
      lease.resolve(true);
      lease.publish();
      return moved;
    } finally {
      energyAccessActive = false;
    }
  }

  public void assertMutationThread() {
    if (owner.getLevel() instanceof ServerLevel server && !server.getServer().isSameThread()) {
      throw new IllegalStateException("Port write outside server thread");
    }
  }

  private void beforeResourceWrite() {
    assertMutationThread();
    if (owner.getLevel() instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
      throw new IllegalStateException("Cannot mutate resources during a read-only recipe notification");
    }
    if (resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Port resource revision exhausted");
    }
    writeGuard.run();
  }

  /**
   * Short main-thread lease. No inventory/world notifications until every
   * participant is resolved.
   */
  public ItemStartLease acquireItemStart(long expectedRevision) {
    assertMutationThread();
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || kind.resource() != ResourceType.ITEM
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable item bus");
    }
    return new ItemStartLease(items.acquire());
  }

  public EnergyStartLease acquireEnergyStart(long expectedRevision) {
    assertMutationThread();
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || kind != PortKind.ENERGY_INPUT && kind != PortKind.ENERGY_OUTPUT
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable energy hatch");
    }

    return new EnergyStartLease(energy.acquire());
  }

  public FluidStartLease acquireFluidStart(long expectedRevision) {
    return acquireFluidStart(expectedRevision, 0);
  }

  public FluidStartLease acquireFluidStart(long expectedRevision, int tankIndex) {
    assertMutationThread();
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || kind != PortKind.FLUID_INPUT
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable fluid input hatch");
    }

    return new FluidStartLease(fluidTank(tankIndex).acquire());
  }

  public FluidStartLease acquireFluidOutputStart(long expectedRevision) {
    return acquireFluidOutputStart(expectedRevision, 0);
  }

  public FluidStartLease acquireFluidOutputStart(long expectedRevision, int tankIndex) {
    assertMutationThread();
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || kind != PortKind.FLUID_OUTPUT
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable fluid output hatch");
    }
    return new FluidStartLease(fluidTank(tankIndex).acquire());
  }

  public ChemicalStartLease acquireChemicalStart(long expectedRevision) {
    return acquireChemicalStart(expectedRevision, 0);
  }

  public ChemicalStartLease acquireChemicalStart(long expectedRevision, int tankIndex) {
    return acquireChemical(expectedRevision, PortKind.CHEMICAL_INPUT, tankIndex);
  }

  public ChemicalStartLease acquireChemicalOutputStart(long expectedRevision) {
    return acquireChemicalOutputStart(expectedRevision, 0);
  }

  public ChemicalStartLease acquireChemicalOutputStart(long expectedRevision, int tankIndex) {
    return acquireChemical(expectedRevision, PortKind.CHEMICAL_OUTPUT, tankIndex);
  }

  private ChemicalStartLease acquireChemical(long expectedRevision, PortKind expectedKind, int tankIndex) {
    assertMutationThread();
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || kind != expectedKind
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable chemical hatch");
    }

    return new ChemicalStartLease(chemicalTank(tankIndex).acquire());
  }

  /**
   * Internal. Each acquisition owns its storage and a single publication
   * decision.
   */
  public abstract class StartLease implements AutoCloseable {
    private boolean resolved;
    private boolean modified;
    private boolean pendingNotification;

    private StartLease() {
    }

    final void requireOpen() {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved port lease");
      }
    }

    final boolean changed(boolean success) {
      modified |= success;
      return success;
    }

    abstract void resolveStorage(boolean commit);

    public final void resolve(boolean commit) {
      requireOpen();
      resolveStorage(commit);
      resolved = true;
      if (commit && modified) {
        resourceRevision++;
        pendingNotification = true;
      }
    }

    public final void publish() {
      assertMutationThread();
      if (!resolved) {
        throw new IllegalStateException("Unresolved port transaction");
      }
      if (pendingNotification) {
        pendingNotification = false;
        owner.setChanged();
        StructureChangeRouter.resourceChanged((ServerLevel) owner.getLevel(), host);
      }
    }

    @Override
    public final void close() {
      if (!resolved) {
        resolve(false);
      }
    }
  }

  public final class ChemicalStartLease extends StartLease {
    private final TransactionalChemicalTank.Lease storage;

    private ChemicalStartLease(TransactionalChemicalTank.Lease storage) {
      this.storage = storage;
    }

    public boolean drainExact(ChemicalStackData required) {
      requireOpen();
      boolean drained = storage.drainExact(required);
      return changed(drained);
    }

    public boolean fillExact(ChemicalStackData required) {
      requireOpen();
      boolean filled = storage.fillExact(required);
      return changed(filled);
    }

    @Override
    void resolveStorage(boolean commit) {
      storage.resolve(commit);
    }
  }

  public final class EnergyStartLease extends StartLease {
    private final LongEnergyBuffer.Lease storage;

    private EnergyStartLease(LongEnergyBuffer.Lease storage) {
      this.storage = storage;
    }

    public boolean extractExact(long amount) {
      requireOpen();
      boolean extracted = storage.extractExact(amount);
      return changed(extracted);
    }

    public boolean insertExact(long amount) {
      requireOpen();
      boolean inserted = storage.insertExact(amount);
      return changed(inserted);
    }

    public boolean transferExternalExact(long amount) {
      return transferExternalExact(EnergyAmount.of(amount));
    }

    public boolean transferExternalExact(EnergyAmount amount) {
      requireOpen();
      boolean transferred = kind.isInput() ? storage.receiveExternalExact(amount) : storage
          .extractExternalExact(amount);
      return changed(transferred);
    }

    @Override
    void resolveStorage(boolean commit) {
      storage.resolve(commit);
    }
  }

  public final class FluidStartLease extends StartLease {
    private final TransactionalFluidTank.Lease storage;

    private FluidStartLease(TransactionalFluidTank.Lease storage) {
      this.storage = storage;
    }

    /** Internal callback-free commit after an external network transfer. */
    public void replacePrepared(FluidStack prepared) {
      requireOpen();
      storage.replacePrepared(prepared);
      changed(true);
    }

    public boolean drainExact(FluidStack required) {
      requireOpen();
      boolean drained = storage.drainExact(required);
      return changed(drained);
    }

    public boolean fillExact(FluidStack required) {
      requireOpen();
      boolean filled = storage.fillExact(required);
      return changed(filled);
    }

    @Override
    void resolveStorage(boolean commit) {
      storage.resolve(commit);
    }
  }

  public final class ItemStartLease extends StartLease {
    private final TransactionalItemStackHandler.Lease storage;

    private ItemStartLease(TransactionalItemStackHandler.Lease storage) {
      this.storage = storage;
    }

    public void replacePrepared(NonNullList<ItemStack> contents) {
      requireOpen();
      storage.replacePrepared(contents);
      changed(true);
    }

    public void replaceSlot(int slot, ItemStack stack) {
      requireOpen();
      storage.replaceSlot(slot, stack);
      changed(true);
    }

    @Override
    void resolveStorage(boolean commit) {
      storage.resolve(commit);
    }
  }

  @Override
  public void attached() {
    routeBlockChange();
  }

  @Override
  public void detach() {
    if (autoTransfer != null) {
      autoTransfer.detach();
    }
    routeBlockChange();
  }

  private void routeBlockChange() {
    if (owner.getLevel() instanceof ServerLevel server) {
      StructureChangeRouter.blockChanged(server, owner.getBlockPos());
    }
  }

  public MMBaseBlockEntity owner() {
    return owner;
  }

  public PortKind kind() {
    return kind;
  }

  public HatchTier tier() {
    return tier;
  }

  public long resourceRevision() {
    return resourceRevision;
  }

  public PortAutoTransfer autoTransfer() {
    if (autoTransfer == null) {
      throw new IllegalStateException("Automatic IO requires an ordinary port");
    }
    return autoTransfer;
  }

  /**
   * A neighboring pipe can route its capability callback back into this leased
   * port.
   */
  public boolean autoTransferBusy() {
    return autoTransfer != null && autoTransfer.active() && resourceTransactionInProgress();
  }

  public boolean canConfigureAutoIo() {
    return !bulk && kind.resource() != ResourceType.ENERGY;
  }

  private int defaultAutoIoMask() {
    return kind.resource() == ResourceType.ITEM && !bulk ? ALL_AUTO_IO_FACES : 0;
  }

  public int autoIoMask() {
    if (bulk || !schemaSupported()) {
      return 0;
    }
    return kind.resource() == ResourceType.ENERGY ? ALL_AUTO_IO_FACES : autoIoMask;
  }

  public boolean autoIoEnabled(Direction face) {
    return (autoIoMask() & (1 << face.get3DDataValue())) != 0;
  }

  public boolean setAutoIoEnabled(Direction face, boolean enabled) {
    assertMutationThread();
    int bit = 1 << face.get3DDataValue();
    return configurePortSettings(enabled ? autoIoMask | bit : autoIoMask & ~bit, null, groupRevision);
  }

  public boolean canGroupInput() {
    return kind == PortKind.ITEM_INPUT || kind == PortKind.FLUID_INPUT || kind == PortKind.CHEMICAL_INPUT;
  }

  public int inputGroup() {
    return inputGroup;
  }

  public long groupRevision() {
    return groupRevision;
  }

  public int preferredInputGroup() {
    return preferredInputGroup;
  }

  public boolean configureInputGroup(int group, long expectedRevision) {
    return configurePortSettings(null, group, expectedRevision);
  }

  /**
   * Applies the supplied settings together before notifying any resource
   * observers.
   */
  public boolean configurePortSettings(@Nullable Integer faces, @Nullable Integer group, long expectedGroupRevision) {
    assertMutationThread();
    if (group != null) {
      InputGroup.require(group);
    }
    if (!(owner.getLevel() instanceof ServerLevel)
        || owner.isRemoved()
        || !schemaSupported()
        || RecipeLifecyclePublisher.isDispatching()
        || resourceTransactionInProgress()
        || faces == null && group == null
        || faces != null && (!canConfigureAutoIo() || (faces & ~ALL_AUTO_IO_FACES) != 0)
        || group != null
            && (!canGroupInput() || groupRevision != expectedGroupRevision || groupRevision == Long.MAX_VALUE)) {
      return false;
    }
    boolean groupChanged = group != null && inputGroup != group;
    boolean facesChanged = faces != null && autoIoMask != faces;
    if (groupChanged) {
      beforeResourceWrite();
      inputGroup = group;
      if (group > 0) {
        preferredInputGroup = group;
      }
      groupRevision++;
    }
    if (facesChanged) {
      autoIoMask = faces;
    }
    if (groupChanged) {
      changed();
    } else if (facesChanged) {
      owner.setChanged();
    }
    return true;
  }

  public ItemStackHandler inventory() {
    return items;
  }

  /**
   * Comparator reads can reenter from a neighbouring transfer during an active
   * lease.
   */
  public int comparatorSignal() {
    if (!schemaSupported()) {
      return 0;
    }
    return switch (kind) {
      case ITEM_INPUT, ITEM_OUTPUT -> {
        double fill = items.committedFillRatio();
        yield fill > 0 ? 1 + (int) (14 * fill) : 0;
      }
      case FLUID_INPUT, FLUID_OUTPUT -> storageSignal(fluids[0].committedAmount(), fluids[0].getCapacity());
      case ENERGY_INPUT, ENERGY_OUTPUT -> storageSignal(energy.committedAmount(), energy.capacity());
      default -> 0;
    };
  }

  private static int storageSignal(long amount, long capacity) {
    if (capacity <= 0) {
      return 0;
    }
    return (int) Math.round(15 * ((double) Math.clamp(amount, 0L, capacity) / capacity));
  }

  public TransactionalFluidTank fluidTank() {
    return fluids[0];
  }

  public int fluidTankCount() {
    return fluids.length;
  }

  public TransactionalFluidTank fluidTank(int index) {
    return fluids[index];
  }

  public TransactionalChemicalTank chemicalTank() {
    return chemicals[0];
  }

  public int chemicalTankCount() {
    return chemicals.length;
  }

  public TransactionalChemicalTank chemicalTank(int index) {
    return chemicals[index];
  }

  public boolean bulkItems() {
    return bulk;
  }

  public int writableItemSlots() {
    return items.writableSlots();
  }

  public boolean resourceTransactionInProgress() {
    if (items.isInTransaction()
        || fluids[0].isInTransaction()
        || chemicals[0].isInTransaction()
        || energy.isInTransaction()) {
      return true;
    }
    for (int index = 1; index < fluidTankCount(); index++) {
      if (fluidTank(index).isInTransaction()) {
        return true;
      }
    }
    for (int index = 1; index < chemicalTankCount(); index++) {
      if (chemicalTank(index).isInTransaction()) {
        return true;
      }
    }
    return false;
  }

  public LongEnergyBuffer energy() {
    return energy;
  }

  public IEnergyStorage energyCapability() {
    return energyCapability;
  }

  /** Internal shared FE-unit view used by all optional energy capabilities. */
  public ExternalEnergyStorage longEnergyCapability() {
    return longEnergyCapability;
  }

  public void onMachineColorChanged() {
    if (owner.getLevel() instanceof ServerLevel server) {
      StructureChangeRouter.resourceChanged(server, host);
    }
  }

  public IItemHandler itemCapability() {
    return itemCapability;
  }

  public IFluidHandler fluidCapability() {
    return fluidCapability;
  }

  public boolean schemaSupported() {
    return unsupportedData == null && supported.getAsBoolean();
  }

  public boolean itemStartInProgress() {
    return items.isInTransaction();
  }

  public boolean chemicalStartInProgress() {
    return chemicals[0].isInTransaction();
  }

  @Override
  public void save(CompoundTag tag, HolderLookup.Provider registries) {
    if (unsupportedData != null) {
      tag.put("mmcece", unsupportedData.copy());
      return;
    }
    CompoundTag data = new CompoundTag();
    data.putInt("schema", kind.resource() == ResourceType.ENERGY ? 2 : 1);
    data.putInt("input_group", inputGroup);
    data.putInt("preferred_input_group", preferredInputGroup);
    if (canConfigureAutoIo()) {
      data.putInt("auto_io_faces", autoIoMask);
    }
    if (kind.resource() == ResourceType.ITEM) {
      data.put("items", items.serializeNBT(registries));
    }
    if (kind.resource() == ResourceType.FLUID) {
      data.put("fluid", fluids[0].writeToNBT(registries, new CompoundTag()));
    }
    if (kind.resource() == ResourceType.CHEMICAL) {
      data.put("chemical", chemicals[0].save());
    }
    if (kind.resource() == ResourceType.ENERGY) {
      data.putLong("energy", energy.stored());
      if (!energy.fraction().isZero()) {
        CompoundTag fraction = new CompoundTag();
        fraction.putString("numerator", energy.fraction().numerator().toString());
        fraction.putString("denominator", energy.fraction().denominator().toString());
        data.put("energy_fraction", fraction);
      }
    }
    tag.put("mmcece", data);
  }

  @Override
  public void validateLoad() {
    assertMutationThread();
    if (owner.getLevel() instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
      throw new IllegalStateException("Cannot reload resources during a read-only recipe notification");
    }
    if (resourceTransactionInProgress()) {
      throw new IllegalStateException("Cannot reload a leased input/output port");
    }
  }

  @Override
  public void restore(CompoundTag tag, HolderLookup.Provider registries) {
    owner.claimComponentRestore(this);
    boolean previouslySupported = schemaSupported();
    CompoundTag data = tag.getCompound("mmcece");
    if (data.getInt("schema") > (kind.resource() == ResourceType.ENERGY ? 2 : 1)
        || data.contains("energy_fraction") && (kind.resource() != ResourceType.ENERGY || data.getInt("schema") != 2)
        || data.getInt("input_group") > 0
            && data.contains("preferred_input_group")
            && data.getInt("input_group") != data.getInt("preferred_input_group")
        || data.contains("preferred_input_group")
            && (!data.contains("preferred_input_group", Tag.TAG_INT) || data.getInt("preferred_input_group") <= 0)
        || data.contains("input_group")
            && (!data.contains("input_group", Tag.TAG_INT)
                || data.getInt("input_group") != -1 && data.getInt("input_group") <= 0)
        || !canGroupInput() && data.contains("input_group") && data.getInt("input_group") != -1) {
      unsupportedData = data.copy();
      if (owner.getLevel() instanceof ServerLevel server) {
        StructureChangeRouter.blockChanged(server, owner.getBlockPos());
      }
      return;
    }
    unsupportedData = null;
    // Existing port data omitted the mask when all faces were off.
    autoIoMask = defaultAutoIoMask();
    if (canConfigureAutoIo() && tag.contains("mmcece", Tag.TAG_COMPOUND)) {
      autoIoMask = data.getInt("auto_io_faces") & ALL_AUTO_IO_FACES;
    }
    inputGroup = data.contains("input_group") ? data.getInt("input_group") : -1;
    preferredInputGroup = data.contains("preferred_input_group") ? data.getInt("preferred_input_group") : Math
        .max(1, inputGroup);
    if (groupRevision == Long.MAX_VALUE) {
      unsupportedData = data.copy();
      return;
    }
    groupRevision++;
    if (kind.resource() == ResourceType.ITEM && data.contains("items")) {
      CompoundTag inventoryData = data.getCompound("items");
      try {
        if (!bulkItems()) {
          items.deserializeConfiguredSlots(
              registries,
              inventoryData,
              MachineConfig.MAX_ITEM_BUS_SLOTS,
              MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS);
        } else {
          if (inventoryData.getInt("Size") != items.getSlots()) {
            throw new IllegalArgumentException("Saved item slot count differs");
          }
          items.deserializeNBT(registries, inventoryData);
        }
      } catch (IllegalArgumentException invalid) {
        unsupportedData = data.copy();
        if (owner.getLevel() instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, owner.getBlockPos());
        }
        return;
      }
    }
    if (kind.resource() == ResourceType.FLUID && data.contains("fluid")) {
      fluids[0].readFromNBT(registries, data.getCompound("fluid"));
    }
    if (kind.resource() == ResourceType.CHEMICAL) {
      try {
        if (data.contains("chemical") && !data.contains("chemical", Tag.TAG_COMPOUND)) {
          throw new IllegalArgumentException("Invalid chemical storage tag");
        }
        var saved = ChemicalStackData.load(data.getCompound("chemical"));
        if (!saved.isEmpty() && !ChemicalPlatform.contains(saved.chemical())) {
          throw new IllegalArgumentException("Unavailable saved chemical");
        }
        chemicals[0].load(saved.save());
      } catch (IllegalArgumentException invalid) {
        unsupportedData = data.copy();
        if (owner.getLevel() instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, owner.getBlockPos());
        }
        return;
      }
    }
    if (kind.resource() == ResourceType.ENERGY) {
      try {
        EnergyAmount fraction = EnergyAmount.ZERO;
        if (data.contains("energy_fraction")) {
          if (!data.contains("energy_fraction", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid fractional energy tag");
          }
          CompoundTag saved = data.getCompound("energy_fraction");
          if (!saved.contains("numerator", Tag.TAG_STRING) || !saved.contains("denominator", Tag.TAG_STRING)) {
            throw new IllegalArgumentException("Invalid fractional energy value");
          }
          fraction = new EnergyAmount(
              new BigInteger(saved.getString("numerator")),
              new BigInteger(saved.getString("denominator")));
          if (fraction.compareTo(EnergyAmount.of(1)) >= 0) {
            throw new IllegalArgumentException("Energy fraction is not below one FE");
          }
        }
        energy.loadPreservingExcess(data.getLong("energy"));
        energy.loadFraction(fraction);
      } catch (IllegalArgumentException invalid) {
        unsupportedData = data.copy();
        if (owner.getLevel() instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, owner.getBlockPos());
        }
        return;
      }
    }
    if (owner.getLevel() instanceof ServerLevel server) {
      changed();
      if (!previouslySupported) {
        StructureChangeRouter.blockChanged(server, owner.getBlockPos());
      }
    }

  }

  public Component statusMessage() {
    if (!schemaSupported()) {
      return Component.translatable("message.mmcece.unsupported_schema");
    }
    return PortResourceAccess.require(kind.resource()).status().apply(host);
  }

}
