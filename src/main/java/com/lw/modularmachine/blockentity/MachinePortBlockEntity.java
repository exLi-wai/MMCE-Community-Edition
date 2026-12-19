package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.PortResourceAccess;
import com.lw.modularmachine.machine.component.PortAutoTransfer;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.block.MachinePortBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.MachineResourceMenu;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;
import java.math.BigInteger;
import com.lw.modularmachine.storage.TransactionalFluidTank;
import com.lw.modularmachine.storage.TransactionalChemicalTank;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

public class MachinePortBlockEntity extends BlockEntity implements MenuProvider, MachineColorable {
  private static final int ALL_AUTO_IO_FACES = 0x3F;
  private final PortKind kind;
  private final HatchTier tier;
  private final TransactionalItemStackHandler items;
  private final TransactionalFluidTank tank;
  private final TransactionalChemicalTank chemicalTank;
  private final LongEnergyBuffer energy;
  private final IItemHandler itemCapability;
  private final IFluidHandler fluidCapability;
  private final IEnergyStorage energyCapability;
  private final ExternalEnergyStorage longEnergyCapability;
  private boolean energyAccessActive;
  private final PortAutoTransfer autoTransfer = new PortAutoTransfer();

  private long resourceRevision;
  private int inputGroup = InputGroup.SHARED;
  private long groupRevision;
  private int preferredInputGroup = 1;
  private int autoIoMask;
  private CompoundTag unsupportedData;
  private final MachineColorState colorState = new MachineColorState();

  public MachinePortBlockEntity(BlockPos pos, BlockState state) {
    this(MachineRegistries.PORT_ENTITY.get(), pos, state);
  }

  protected MachinePortBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
    super(type, pos, state);
    MachinePortBlock block = (MachinePortBlock) state.getBlock();
    kind = block.kind();
    tier = block.tier();
    autoIoMask = defaultAutoIoMask();
    items = new TransactionalItemStackHandler(
        block.itemSlots(),
        block.itemSlotLimit(),
        this::assertMutationThread,
        this::beforeItemWrite,
        this::changed,
        kind == PortKind.ITEM_INPUT,
        kind.resource() == ResourceType.ITEM
            && type == MachineRegistries.PORT_ENTITY.get() ? autoTransfer::itemTransferAvailable : null);
    tank = new TransactionalFluidTank(
        block.fluidCapacity(),
        this::assertMutationThread,
        this::beforeResourceWrite,
        this::changed);
    chemicalTank = new TransactionalChemicalTank(
        block.chemicalCapacity(),
        this::assertMutationThread,
        this::beforeResourceWrite,
        this::changed);
    energy = new LongEnergyBuffer(
        kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchCapacity(tier) : 1,
        kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchTransfer(tier) : 1,
        kind.isInput(),
        () -> level == null ? 0 : level.getGameTime(),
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
        return autoTransferBusy() ? 0 : tank.getTanks();
      }

      @Override
      public FluidStack getFluidInTank(int index) {
        return autoTransferBusy() ? FluidStack.EMPTY : tank.getFluidInTank(index);
      }

      @Override
      public int getTankCapacity(int index) {
        return tank.getTankCapacity(index);
      }

      @Override
      public boolean isFluidValid(int index, FluidStack stack) {
        return kind.isInput() && !autoTransferBusy() && tank.isFluidValid(index, stack);
      }

      @Override
      public int fill(FluidStack stack, FluidAction action) {
        return unsupportedData == null && kind.isInput() && !autoTransferBusy() ? tank.fill(stack, action) : 0;
      }

      @Override
      public FluidStack drain(FluidStack stack, FluidAction action) {
        return unsupportedData == null && !kind.isInput() && !autoTransferBusy() ? tank
            .drain(stack, action) : FluidStack.EMPTY;
      }

      @Override
      public FluidStack drain(int amount, FluidAction action) {
        return unsupportedData == null && !kind.isInput() && !autoTransferBusy() ? tank
            .drain(amount, action) : FluidStack.EMPTY;
      }

    };

  }

  protected void changed() {
    if (level instanceof ServerLevel server) {
      if (!server.getServer().isSameThread()) {
        throw new IllegalStateException("Port write outside server thread");
      }
      resourceRevision = Math.incrementExact(resourceRevision);
      setChanged();
      StructureChangeRouter.resourceChanged(server, this);
    }
  }

  private boolean energyCapabilityAvailable() {
    return level instanceof ServerLevel
        && !isRemoved()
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

  protected void assertMutationThread() {
    if (level instanceof ServerLevel server && !server.getServer().isSameThread()) {
      throw new IllegalStateException("Port write outside server thread");
    }
  }

  private void beforeItemWrite() {
    beforeResourceWrite();
  }

  protected void beforeResourceWrite() {
    assertMutationThread();
    if (level instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
      throw new IllegalStateException("Cannot mutate resources during a read-only recipe notification");
    }
    if (resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Port resource revision exhausted");
    }
  }

  /**
   * Short main-thread lease. No inventory/world notifications until every
   * participant is resolved.
   */
  public ItemStartLease acquireItemStart(long expectedRevision) {
    assertMutationThread();
    if (!(level instanceof ServerLevel)
        || isRemoved()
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
    if (!(level instanceof ServerLevel)
        || isRemoved()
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
    if (!(level instanceof ServerLevel)
        || isRemoved()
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
    if (!(level instanceof ServerLevel)
        || isRemoved()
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
    if (!(level instanceof ServerLevel)
        || isRemoved()
        || !schemaSupported()
        || kind != expectedKind
        || resourceRevision != expectedRevision
        || resourceRevision == Long.MAX_VALUE) {
      throw new IllegalStateException("Stale or unavailable chemical hatch");
    }

    return new ChemicalStartLease(chemicalTank(tankIndex).acquire());
  }

  public final class ChemicalStartLease implements AutoCloseable {
    private final TransactionalChemicalTank.Lease storage;
    private boolean resolved, modified, notify, published;

    private ChemicalStartLease(TransactionalChemicalTank.Lease storage) {
      this.storage = storage;
    }

    public boolean drainExact(ChemicalStackData required) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved chemical lease");
      }
      boolean drained = storage.drainExact(required);
      modified |= drained;

      return drained;
    }

    public boolean fillExact(ChemicalStackData required) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved chemical lease");
      }
      boolean filled = storage.fillExact(required);
      modified |= filled;

      return filled;
    }

    public void resolve(boolean commit) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved chemical transaction");
      }
      storage.resolve(commit);
      if (commit && modified) {
        resourceRevision++;
        notify = true;
      }
      resolved = true;
    }

    public void publish() {
      assertMutationThread();
      if (!resolved) {
        throw new IllegalStateException("Unresolved chemical transaction");
      }
      if (notify && !published) {
        published = true;
        setChanged();
        StructureChangeRouter.resourceChanged((ServerLevel) level, MachinePortBlockEntity.this);
      }
    }

    @Override
    public void close() {
      if (!resolved) {
        resolve(false);
      }
    }
  }

  public final class EnergyStartLease implements AutoCloseable {
    private final LongEnergyBuffer.Lease storage;
    private boolean resolved, modified, notify, published;

    private EnergyStartLease(LongEnergyBuffer.Lease storage) {
      this.storage = storage;
    }

    public boolean extractExact(long amount) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved energy lease");
      }
      boolean extracted = storage.extractExact(amount);
      modified |= extracted;

      return extracted;
    }

    public boolean insertExact(long amount) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved energy lease");
      }
      boolean inserted = storage.insertExact(amount);
      modified |= inserted;
      return inserted;
    }

    public boolean transferExternalExact(long amount) {
      return transferExternalExact(EnergyAmount.of(amount));
    }

    public boolean transferExternalExact(EnergyAmount amount) {
      assertMutationThread();
      boolean transferred = kind.isInput() ? storage.receiveExternalExact(amount) : storage
          .extractExternalExact(amount);
      modified |= transferred;
      return transferred;
    }

    public void resolve(boolean commit) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved energy transaction");
      }
      storage.resolve(commit);
      if (commit && modified) {
        resourceRevision++;
        notify = true;
      }
      resolved = true;
    }

    public void publish() {
      assertMutationThread();
      if (!resolved) {
        throw new IllegalStateException("Unresolved energy transaction");
      }
      if (notify && !published) {
        published = true;
        setChanged();
        StructureChangeRouter.resourceChanged((ServerLevel) level, MachinePortBlockEntity.this);
      }
    }

    @Override
    public void close() {
      if (!resolved) {
        resolve(false);
      }
    }
  }

  public final class FluidStartLease implements AutoCloseable {
    private final TransactionalFluidTank.Lease storage;
    private boolean resolved, modified, notify, published;

    private FluidStartLease(TransactionalFluidTank.Lease storage) {
      this.storage = storage;
    }

    /** Internal callback-free commit after an external network transfer. */
    public void replacePrepared(FluidStack prepared) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved fluid lease");
      }
      storage.replacePrepared(prepared);
      modified = true;
    }

    public boolean drainExact(FluidStack required) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved fluid lease");
      }
      boolean drained = storage.drainExact(required);
      modified |= drained;

      return drained;
    }

    public boolean fillExact(FluidStack required) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved fluid lease");
      }
      boolean filled = storage.fillExact(required);
      modified |= filled;
      return filled;
    }

    public void resolve(boolean commit) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved fluid transaction");
      }
      storage.resolve(commit);
      if (commit && modified) {
        resourceRevision++;
        notify = true;
      }
      resolved = true;
    }

    public void publish() {
      assertMutationThread();
      if (!resolved) {
        throw new IllegalStateException("Unresolved fluid transaction");
      }
      if (notify && !published) {
        published = true;
        setChanged();
        StructureChangeRouter.resourceChanged((ServerLevel) level, MachinePortBlockEntity.this);
      }
    }

    @Override
    public void close() {
      if (!resolved) {
        resolve(false);
      }
    }
  }

  public final class ItemStartLease implements AutoCloseable {
    private final TransactionalItemStackHandler.Lease storage;
    private boolean resolved, modified, notify, published;

    private ItemStartLease(TransactionalItemStackHandler.Lease storage) {
      this.storage = storage;
    }

    public void replacePrepared(NonNullList<ItemStack> contents) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved item lease");
      }
      storage.replacePrepared(contents);
      modified = true;
    }

    public void replaceSlot(int slot, ItemStack stack) {
      assertMutationThread();
      storage.replaceSlot(slot, stack);
      modified = true;
    }

    public void resolve(boolean commit) {
      assertMutationThread();
      if (resolved) {
        throw new IllegalStateException("Resolved item lease");
      }
      storage.resolve(commit);
      if (commit && modified) {
        resourceRevision++;
        notify = true;
      }
      resolved = true;
    }

    public void publish() {
      assertMutationThread();
      if (!resolved) {
        throw new IllegalStateException("Unresolved item transaction");
      }
      if (notify && !published) {
        published = true;
        setChanged();
        StructureChangeRouter.resourceChanged((ServerLevel) level, MachinePortBlockEntity.this);
      }
    }

    @Override
    public void close() {
      if (!resolved) {
        resolve(false);
      }
    }
  }

  @Override
  public void onLoad() {
    super.onLoad();
    if (level instanceof ServerLevel server) {
      StructureChangeRouter.blockChanged(server, worldPosition);
    }
  }

  @Override
  public void setRemoved() {
    if (level instanceof ServerLevel server) {
      StructureChangeRouter.blockChanged(server, worldPosition);
    }
    super.setRemoved();
  }

  @Override
  public void onChunkUnloaded() {
    if (level instanceof ServerLevel server) {
      StructureChangeRouter.blockChanged(server, worldPosition);
    }
    super.onChunkUnloaded();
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
    return autoTransfer;
  }

  /**
   * A neighboring pipe can route its capability callback back into this leased
   * port.
   */
  public boolean autoTransferBusy() {
    return autoTransfer.active() && resourceTransactionInProgress();
  }

  public boolean canConfigureAutoIo() {
    return getType() == MachineRegistries.PORT_ENTITY.get() && kind.resource() != ResourceType.ENERGY;
  }

  private int defaultAutoIoMask() {
    return kind.resource() == ResourceType.ITEM
        && getType() == MachineRegistries.PORT_ENTITY.get() ? ALL_AUTO_IO_FACES : 0;
  }

  public int autoIoMask() {
    if (getType() != MachineRegistries.PORT_ENTITY.get() || !schemaSupported()) {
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
    if (!(level instanceof ServerLevel)
        || isRemoved()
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
      setChanged();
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
      case FLUID_INPUT, FLUID_OUTPUT -> storageSignal(tank.committedAmount(), tank.getCapacity());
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
    return tank;
  }

  public int fluidTankCount() {
    return 1;
  }

  public TransactionalFluidTank fluidTank(int index) {
    if (index != 0) {
      throw new IndexOutOfBoundsException(index);
    }
    return tank;
  }

  public TransactionalChemicalTank chemicalTank() {
    return chemicalTank;
  }

  public int chemicalTankCount() {
    return 1;
  }

  public TransactionalChemicalTank chemicalTank(int index) {
    if (index != 0) {
      throw new IndexOutOfBoundsException(index);
    }
    return chemicalTank;
  }

  public boolean bulkItems() {
    return false;
  }

  public int writableItemSlots() {
    return items.writableSlots();
  }

  public boolean resourceTransactionInProgress() {
    if (items.isInTransaction()
        || tank.isInTransaction()
        || chemicalTank.isInTransaction()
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

  @Override
  public int machineColor() {
    return colorState.color();
  }

  @Override
  public boolean machineColorAssigned() {
    return colorState.assigned();
  }

  @Override
  public void setMachineColor(int color) {
    if (colorState.assign(color)) {
      MachineColorable.update(this);
      if (level instanceof ServerLevel server) {
        StructureChangeRouter.resourceChanged(server, this);
      }
    }
  }

  public IItemHandler itemCapability() {
    return itemCapability;
  }

  public IFluidHandler fluidCapability() {
    return fluidCapability;
  }

  public boolean schemaSupported() {
    return unsupportedData == null;
  }

  public boolean itemStartInProgress() {
    return items.isInTransaction();
  }

  public boolean chemicalStartInProgress() {
    return chemicalTank.isInTransaction();
  }

  @Override
  protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    super.saveAdditional(tag, registries);
    MachineColorable.save(this, tag, machineColor());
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
      data.put("fluid", tank.writeToNBT(registries, new CompoundTag()));
    }
    if (kind.resource() == ResourceType.CHEMICAL) {
      data.put("chemical", chemicalTank.save());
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
  protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
    assertMutationThread();
    if (level instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
      throw new IllegalStateException("Cannot reload resources during a read-only recipe notification");
    }
    if (resourceTransactionInProgress()) {
      throw new IllegalStateException("Cannot reload a leased input/output port");
    }
    super.loadAdditional(tag, registries);
    colorState.restore(tag);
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
      if (level instanceof ServerLevel server) {
        StructureChangeRouter.blockChanged(server, worldPosition);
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
        if (level instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, worldPosition);
        }
        return;
      }
    }
    if (kind.resource() == ResourceType.FLUID && data.contains("fluid")) {
      tank.readFromNBT(registries, data.getCompound("fluid"));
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
        chemicalTank.load(saved.save());
      } catch (IllegalArgumentException invalid) {
        unsupportedData = data.copy();
        if (level instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, worldPosition);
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
        if (level instanceof ServerLevel server) {
          StructureChangeRouter.blockChanged(server, worldPosition);
        }
        return;
      }
    }
    if (level instanceof ServerLevel server) {
      changed();
      if (!previouslySupported) {
        StructureChangeRouter.blockChanged(server, worldPosition);
      }
    }

  }

  @Override
  public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
    return saveWithoutMetadata(registries);
  }

  public Component statusMessage() {
    if (!schemaSupported()) {
      return Component.translatable("message.mmcece.unsupported_schema");
    }
    return PortResourceAccess.require(kind.resource()).status().apply(this);
  }

  @Override
  public Component getDisplayName() {
    return getBlockState().getBlock().getName();
  }

  /** Ordinary item menus receive the server's actual and writable slot counts. */
  public void openMenu(ServerPlayer player) {
    if (kind.resource() == ResourceType.ITEM && !bulkItems()) {
      player.openMenu(this, buffer -> {
        buffer.writeVarInt(MachinePortMenu.OPEN_VERSION);
        buffer.writeBlockPos(worldPosition);
        buffer.writeVarInt(items.getSlots());
        buffer.writeVarInt(items.writableSlots());
      });
    } else {
      player.openMenu(this, worldPosition);
    }
  }

  @Override
  public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
    if (player.isSpectator() || !schemaSupported()) {
      return null;
    }
    if (kind.resource() != ResourceType.ITEM && player instanceof ServerPlayer serverPlayer) {
      PacketDistributor.sendToPlayer(serverPlayer, MachinePayloads.resourceStatus(this));
    }
    return kind.resource() == ResourceType.ITEM ? new MachinePortMenu(id, inventory, this) : new MachineResourceMenu(
        id,
        inventory,
        this);
  }
}
