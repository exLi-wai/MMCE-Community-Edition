package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.ItemStorageComponent.HatchInventory;
import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.IItemHandler;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Internal role, configuration, structure notifications and recipe access for
 * one independently stored channel on a physical hatch.
 */
public class ResourceHatchComponent implements BlockEntityComponent, HatchChannel {

    private final MMBaseBlockEntity owner;
    private final ResourceHatchHost host;
    private final HatchChannelSpec channel;

    /** Only network hatches supply external-call guards and extra resources. */
    public record NetworkAccess(
                                BooleanSupplier supported,
                                Runnable beforeWrite,
                                IntFunction<FluidStack> extraFluid,
                                IntFunction<ChemicalStackData> extraChemical) {}

    private final @Nullable NetworkAccess network;
    private final @Nullable HatchConfigurationState ownedConfiguration;
    private final StorageComponent storage;
    private final HatchResourceAccess.Adapter adapter;
    private final @Nullable HatchAutoTransfer autoTransfer;
    private @Nullable Tag unsupportedData;

    public ResourceHatchComponent(MachineHatchBlockEntity owner, BlockState state) {
        this(owner, state, null);
    }

    public <T extends MMBaseBlockEntity & ResourceHatchHost> ResourceHatchComponent(T owner, BlockState state, @Nullable NetworkAccess network) {
        this(owner, ((HatchBlock) state.getBlock()).spec(), network);
    }

    <T extends MMBaseBlockEntity & ResourceHatchHost> ResourceHatchComponent(T owner, HatchSpec spec, @Nullable NetworkAccess network) {
        this(owner, HatchChannelSpec.single(spec), network);
    }

    /** Register each ordinary channel followed by its own {@link #storage()} on the same host. */
    public <T extends MMBaseBlockEntity & ResourceHatchHost> ResourceHatchComponent(T owner, HatchChannelSpec channel) {
        this(owner, channel, null);
    }

    private <T extends MMBaseBlockEntity & ResourceHatchHost> ResourceHatchComponent(T owner, HatchChannelSpec channel, @Nullable NetworkAccess network) {
        this.owner = Objects.requireNonNull(owner);
        this.host = owner;
        this.channel = Objects.requireNonNull(channel);
        this.network = network;
        var spec = channel.spec();
        adapter = HatchResourceAccess.require(spec.kind().resource());
        if (spec.network() != (network != null)) {
            throw new IllegalArgumentException("Network access must match the port definition");
        }
        autoTransfer = network == null ? new HatchAutoTransfer(this) : null;
        ownedConfiguration = channel.isGroupHead() ? new HatchConfigurationState(this) : null;
        var binding = new HatchStorageHost();
        var access = spec.kind().isInput() ? StorageAccess.INPUT : StorageAccess.OUTPUT;
        String storageKey = channel.storageKey();
        int rows = spec.rows();
        storage = switch (spec.kind()) {
            case ITEM_INPUT, ITEM_OUTPUT -> network == null ? new ItemStorageComponent(
                    binding,
                    storageKey,
                    spec.itemSlots(),
                    spec.itemSlotLimit(),
                    access,
                    MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS,
                    autoTransfer::itemTransferAvailable) :
                    new ItemStorageComponent(
                            binding,
                            storageKey,
                            spec.itemSlots(),
                            spec.itemSlotLimit(),
                            access);
            case FLUID_INPUT, FLUID_OUTPUT -> new FluidStorageComponent(
                    binding,
                    storageKey,
                    rows,
                    spec.fluidCapacity(),
                    access,
                    network == null ? null : network.extraFluid());
            case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> new ChemicalStorageComponent(
                    binding,
                    storageKey,
                    rows,
                    spec.chemicalCapacity(),
                    access,
                    network == null ? null : network.extraChemical());
            case ENERGY_INPUT, ENERGY_OUTPUT -> new EnergyStorageComponent(binding, storageKey, spec.energyCapacity(), spec.energyTransfer(), access);
        };
    }

    /**
     * Register after the hatch so the header is written before the storage payload.
     * On load the storage component stages both together.
     */
    public final StorageComponent storage() {
        return storage;
    }

    private final class HatchStorageHost implements StorageComponent.SharedTag {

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
            int savedSchema = readInt(data, "schema", 0);
            if (savedSchema < 0 || savedSchema > schema() || data.contains("energy_fraction") && (kind().resource() != ResourceType.ENERGY || savedSchema != 2)) {
                throw new IllegalArgumentException("Unsupported resource port schema");
            }
            boolean previouslySupported = schemaSupported();
            var restoreGroup = host.inputGroup().prepareChannel(tag, data, spec());
            // Secondary tanks restore contents only. Their old per-tank masks must never override the declaration.
            var restoreFaces = ownedConfiguration == null ? null : ownedConfiguration.prepareLoad(data, tag.contains(channel.storageKey(), Tag.TAG_COMPOUND));
            return new PreparedLoad(() -> {
                restoreGroup.run();
                if (restoreFaces != null) {
                    restoreFaces.run();
                }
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
            return new PreparedLoad(() -> unsupportedData = rejected, ResourceHatchComponent.this::publishSchemaChange);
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

    @Override
    public String id() {
        return channel.id();
    }

    @Override
    public ResourceHatchHost host() {
        return host;
    }

    @Override
    public ResourceHatchComponent resources() {
        return this;
    }

    @Override
    public HatchSpec spec() {
        return channel.spec();
    }

    @Override
    public HatchKind kind() {
        return channel.spec().kind();
    }

    public HatchTier tier() {
        return channel.spec().tier();
    }

    public long resourceRevision() {
        return storage.revision();
    }

    public HatchAutoTransfer autoTransfer() {
        if (autoTransfer == null) {
            throw new IllegalStateException("Automatic IO requires an ordinary port");
        }
        return autoTransfer;
    }

    public HatchConfigurationState configuration() {
        if (ownedConfiguration != null) {
            return ownedConfiguration;
        }
        // Resolve after host assembly so an explicit member may precede its declaration.
        return host.resources(channel.displayGroupId()).configuration();
    }

    private <T extends StorageComponent> T requireStorage(Class<T> type) {
        if (!type.isInstance(storage)) {
            throw new IllegalStateException("Unexpected storage for " + kind());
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

    public HatchInventory inventory() {
        return items().inventory();
    }

    /** Only the ordinary hatch's menu factory may request live stacks. */
    public final MenuInventory menuInventory(MachineHatchBlockEntity.ItemMenuAccess access) {
        Objects.requireNonNull(access);
        if (!(owner instanceof MachineHatchBlockEntity) || !schemaSupported()) {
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

    /** Shared by world use and addressed menu actions. Revalidate after the item capability probe. */
    public boolean interact(Player player, InteractionHand hand) {
        assertMutationThread();
        var container = spec().supportsContainer() ? adapter.container() : null;
        if (container == null || player.isSpectator() || player.level() != owner.getLevel() || !storage.canTransfer()) {
            return false;
        }
        var held = player.getItemInHand(hand);
        long revision = resourceRevision();
        return !held.isEmpty() && container.accepts().test(held) && held == player.getItemInHand(hand) && revision == resourceRevision() && storage.canTransfer() && host.hatchChannel(id()).orElse(null) == this && container.transfer().interact(player, hand, this);
    }

    public boolean resourceTransactionInProgress() {
        return storage.inTransaction();
    }

    /** Comparator reads can reenter during a neighbouring transfer. */
    public int comparatorSignal() {
        return spec().supportsComparator() && storage instanceof StorageComponent.ComparatorSource source && storage.attachedToOwner() ? source.comparatorSignal() : 0;
    }

    public void notifyResourceChange() {
        if (owner.getLevel() instanceof ServerLevel server) {
            StructureChangeRouter.resourceChanged(server, this);
        }
    }

    public boolean schemaSupported() {
        return unsupportedData == null && (network == null || network.supported().getAsBoolean());
    }

    private int schema() {
        return kind().resource() == ResourceType.ENERGY ? 2 : 1;
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unsupportedData != null) {
            tag.put(channel.storageKey(), unsupportedData.copy());
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", schema());
        if (host.hatchChannels().size() == 1) {
            host.inputGroup().writeFields(data);
        }
        if (ownedConfiguration != null) {
            ownedConfiguration.save(data);
        }
        tag.put(channel.storageKey(), data);
    }

    /** Item slots are captured together as one inventory with per-slot limits. */
    public int tankCount() {
        return storage instanceof StorageGauge gauge ? gauge.count() : 1;
    }

    public long tankCapacity(int index) {
        return storage instanceof StorageGauge gauge ? gauge.capacity(index) : 0;
    }

    public boolean gaugeAvailable() {
        return schemaSupported() && storage instanceof StorageGauge && storage.available();
    }

    public StorageGauge.Snapshot displayContents() {
        if (!(storage instanceof StorageGauge gauge) || !storage.available()) {
            throw new IllegalStateException("Resource gauge unavailable");
        }
        return gauge.snapshot();
    }

    public long displayAmount() {
        return storage instanceof StorageGauge gauge && storage.available() ? gauge.amount() : 0;
    }

    public Component statusMessage() {
        if (!schemaSupported()) {
            return Component.translatable("message.mmcece.unsupported_schema");
        }
        return adapter.status().apply(this);
    }

    static int readInt(CompoundTag data, String key, int fallback) {
        if (!data.contains(key)) {
            return fallback;
        }
        if (!data.contains(key, Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid port field " + key);
        }
        return data.getInt(key);
    }
}
