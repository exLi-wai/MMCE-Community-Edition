package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.PortBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;
import com.lw.modularmachine.machine.component.ItemStorageComponent.PortInventory;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.IItemHandler;

import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Internal role, configuration, structure notifications and recipe access for
 * one physical port.
 */
public class ResourcePortComponent implements BlockEntityComponent {

    private static final String KEY = "mmcece";
    private final MMBaseBlockEntity owner;
    private final ResourcePortHost host;
    private final PortKind kind;
    private final HatchTier tier;

    /** Only network ports supply external-call guards and extra resources. */
    public record NetworkAccess(
                                BooleanSupplier supported,
                                Runnable beforeWrite,
                                IntFunction<FluidStack> extraFluid,
                                IntFunction<ChemicalStackData> extraChemical) {}

    private final @Nullable NetworkAccess network;
    private final PortConfigurationState configuration;
    private final StorageComponent storage;
    private final @Nullable PortAutoTransfer autoTransfer;
    private @Nullable Tag unsupportedData;

    public ResourcePortComponent(MachinePortBlockEntity owner, BlockState state) {
        this(owner, state, null);
    }

    public <T extends MMBaseBlockEntity & ResourcePortHost> ResourcePortComponent(T owner, BlockState state, @Nullable NetworkAccess network) {
        this.owner = owner;
        this.host = owner;
        this.network = network;
        autoTransfer = network == null ? new PortAutoTransfer() : null;
        var spec = ((PortBlock) state.getBlock()).spec();
        if (spec.network() != (network != null)) {
            throw new IllegalArgumentException("Network access must match the port definition");
        }
        kind = spec.kind();
        tier = spec.tier();
        configuration = new PortConfigurationState(this, network != null);
        var binding = new PortStorageHost();
        var access = kind.isInput() ? StorageAccess.INPUT : StorageAccess.OUTPUT;
        int rows = spec.rows();
        storage = switch (kind) {
            case ITEM_INPUT, ITEM_OUTPUT -> network == null ? new ItemStorageComponent(
                    binding,
                    KEY,
                    spec.itemSlots(),
                    spec.itemSlotLimit(),
                    access,
                    MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS,
                    autoTransfer::itemTransferAvailable) :
                    new ItemStorageComponent(
                            binding,
                            KEY,
                            spec.itemSlots(),
                            spec.itemSlotLimit(),
                            access);
            case FLUID_INPUT, FLUID_OUTPUT -> new FluidStorageComponent(
                    binding,
                    KEY,
                    rows,
                    spec.fluidCapacity(),
                    access,
                    network == null ? null : network.extraFluid());
            case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> new ChemicalStorageComponent(
                    binding,
                    KEY,
                    rows,
                    spec.chemicalCapacity(),
                    access,
                    network == null ? null : network.extraChemical());
            case ENERGY_INPUT, ENERGY_OUTPUT -> new EnergyStorageComponent(binding, KEY, spec.energyCapacity(), spec.energyTransfer(), access);
        };
    }

    /**
     * Register after the port so the header is written before the storage payload.
     * On load the storage component stages both together.
     */
    public final StorageComponent storage() {
        return storage;
    }

    private final class PortStorageHost implements StorageComponent.SharedTag {

        @Override
        public MMBaseBlockEntity storageOwner() {
            return owner;
        }

        @Override
        public void claimComponentRestore(BlockEntityComponent component) {
            owner.claimComponentRestore(component);
        }

        @Override
        public boolean loadingComponents() {
            return owner.loadingComponents();
        }

        @Override
        public boolean enabled() {
            return schemaSupported();
        }

        @Override
        public void beforeStorageWrite() {
            if (network != null) {
                network.beforeWrite().run();
            }
        }

        @Override
        public void storageChanged() {
            owner.setChanged();
            notifyResourceChange();
        }

        @Override
        public PreparedLoad prepareHeader(CompoundTag tag, CompoundTag data) {
            if (data.getInt("schema") > schema() || data.contains("energy_fraction") && (kind.resource() != ResourceType.ENERGY || data.getInt("schema") != 2)) {
                throw new IllegalArgumentException("Unsupported resource port schema");
            }
            boolean previouslySupported = schemaSupported();
            var apply = configuration.prepareLoad(data, tag.contains(KEY, Tag.TAG_COMPOUND));
            return new PreparedLoad(() -> {
                apply.run();
                unsupportedData = null;
            }, () -> {
                if (!previouslySupported) {
                    publishSchemaChange();
                }
            });
        }

        @Override
        public PreparedLoad reject(Tag data) {
            var rejected = data.copy();
            return new PreparedLoad(() -> unsupportedData = rejected, ResourcePortComponent.this::publishSchemaChange);
        }
    }

    public void changed() {
        storage.changed();
    }

    public void assertMutationThread() {
        storage.checkThread();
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

    private void publishSchemaChange() {
        if (network == null && owner.getLevel() instanceof ServerLevel server) {
            server.invalidateCapabilities(owner.getBlockPos());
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
        return storage.revision();
    }

    public PortAutoTransfer autoTransfer() {
        if (autoTransfer == null) {
            throw new IllegalStateException("Automatic IO requires an ordinary port");
        }
        return autoTransfer;
    }

    public PortConfigurationState configuration() {
        return configuration;
    }

    private <T extends StorageComponent> T requireStorage(Class<T> type) {
        if (!type.isInstance(storage)) {
            throw new IllegalStateException("Unexpected storage for " + kind);
        }
        return type.cast(storage);
    }

    public final ItemStorageComponent items() {
        return requireStorage(ItemStorageComponent.class);
    }

    public final FluidStorageComponent fluids() {
        return requireStorage(FluidStorageComponent.class);
    }

    public final ChemicalStorageComponent chemicals() {
        return requireStorage(ChemicalStorageComponent.class);
    }

    public final EnergyStorageComponent energyStorage() {
        return requireStorage(EnergyStorageComponent.class);
    }

    public PortInventory inventory() {
        return items().inventory();
    }

    /** Only the ordinary port's menu factory may request live stacks. */
    public final MenuInventory menuInventory(MachinePortBlockEntity.ItemMenuAccess access) {
        java.util.Objects.requireNonNull(access);
        if (!(owner instanceof MachinePortBlockEntity) || !schemaSupported()) {
            throw new IllegalStateException("Item menu requires an ordinary supported port");
        }
        return items().menuInventory();
    }

    public IItemHandler itemCapability() {
        return items().capability();
    }

    public FluidStorageComponent.TankView fluidTank() {
        return fluidTank(0);
    }

    public FluidStorageComponent.TankView fluidTank(int index) {
        return fluids().tank(index);
    }

    public ChemicalStorageComponent.TankView chemicalTank() {
        return chemicalTank(0);
    }

    public ChemicalStorageComponent.TankView chemicalTank(int index) {
        return chemicals().tank(index);
    }

    public EnergyStorageComponent energy() {
        return energyStorage();
    }

    public boolean resourceTransactionInProgress() {
        return storage.inTransaction();
    }

    /** Comparator reads can reenter during a neighbouring transfer. */
    public int comparatorSignal() {
        if (!schemaSupported()) {
            return 0;
        }
        return switch (kind) {
            case ITEM_INPUT, ITEM_OUTPUT -> {
                double fill = items().committedFillRatio();
                yield fill > 0 ? 1 + (int) (14 * fill) : 0;
            }
            case FLUID_INPUT, FLUID_OUTPUT -> storageSignal(fluidTank().committedAmount(), fluidTank().getCapacity());
            case ENERGY_INPUT, ENERGY_OUTPUT -> storageSignal(energy().committedAmount(), energy().capacity());
            default -> 0;
        };
    }

    private static int storageSignal(long amount, long capacity) {
        return capacity <= 0 ? 0 : (int) Math.round(15 * ((double) Math.clamp(amount, 0L, capacity) / capacity));
    }

    public void notifyResourceChange() {
        if (owner.getLevel() instanceof ServerLevel server) {
            StructureChangeRouter.resourceChanged(server, host);
        }
    }

    public boolean schemaSupported() {
        return unsupportedData == null && (network == null || network.supported().getAsBoolean());
    }

    private int schema() {
        return kind.resource() == ResourceType.ENERGY ? 2 : 1;
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unsupportedData != null) {
            tag.put(KEY, unsupportedData.copy());
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", schema());
        configuration.save(data);
        tag.put(KEY, data);
    }

    public Component statusMessage() {
        if (!schemaSupported()) {
            return Component.translatable("message.mmcece.unsupported_schema");
        }
        return PortResourceAccess.require(kind.resource()).status().apply(host);
    }
}
