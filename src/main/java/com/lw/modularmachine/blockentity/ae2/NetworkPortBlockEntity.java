package com.lw.modularmachine.blockentity.ae2;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.PortBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.ResourcePortComponent;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;
import com.lw.modularmachine.machine.network.NetworkPortRecipePlan;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.machine.network.NetworkPortService;
import com.lw.modularmachine.machine.network.NetworkPortSnapshot;
import com.lw.modularmachine.machine.network.NetworkResourceSamples;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.menu.network.NetworkPortMenu;
import com.lw.modularmachine.menu.port.PortMenuHost;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Owned physical buffers with a narrow network adapter. A network transfer and
 * its local quantity change resolve in the same main-thread visit.
 */
public final class NetworkPortBlockEntity extends MMBaseBlockEntity implements PortMenuHost, MachineColorable {

    private final ResourcePortComponent resources;
    private final MachineColorState colorState;

    @Override
    public ResourcePortComponent resources() {
        return resources;
    }

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public Component getDisplayName() {
        return getBlockState().getBlock().getName();
    }

    @Override
    public void openMenu(ServerPlayer player) {
        player.openMenu(this, worldPosition);
    }

    private record Buffered<T extends NetworkPortResource>(T resource, long amount) {}

    /**
     * Internal dispatch over the real native buffer operations, not over value
     * codecs.
     */
    private abstract static class BufferAdapter<T extends NetworkPortResource> {

        private final Class<T> valueClass;
        private final String storageField;
        private final boolean extraBuffers;
        private final long maximumStored;

        private BufferAdapter(Class<T> valueClass, String storageField, boolean extraBuffers, long maximumStored) {
            this.valueClass = valueClass;
            this.storageField = storageField;
            this.extraBuffers = extraBuffers;
            this.maximumStored = maximumStored;
        }

        abstract Buffered<T> read(NetworkPortBlockEntity port, int index);

        abstract void transferTyped(NetworkPortBlockEntity port, int index, T resource, long stored, long maximum, boolean extracting, long expectedRevision);

        boolean available(T value) {
            return true;
        }

        final boolean accepts(NetworkPortResource value) {
            return valueClass.isInstance(value) && available(valueClass.cast(value));
        }

        final void transfer(NetworkPortBlockEntity port, int index, NetworkPortResource resource, long stored, long maximum, boolean extracting, long expectedRevision) {
            transferTyped(port, index, valueClass.cast(resource), stored, maximum, extracting, expectedRevision);
        }
    }

    private static final Map<ResourceType, BufferAdapter<?>> BUFFERS = Map.of(
            ResourceType.ITEM,
            new BufferAdapter<NetworkPortResource.Item>(NetworkPortResource.Item.class, "items", false, Integer.MAX_VALUE) {

                @Override
                Buffered<NetworkPortResource.Item> read(NetworkPortBlockEntity port, int index) {
                    var stack = port.resources.inventory().getStackInSlot(index);

                    return stack.isEmpty() ? new Buffered<>(null, 0) : new Buffered<>(
                            new NetworkPortResource.Item(stack),
                            stack.getCount());
                }

                @Override
                void transferTyped(NetworkPortBlockEntity port, int index, NetworkPortResource.Item resource, long stored, long maximum, boolean extracting, long expectedRevision) {
                    port.transferItems(index, resource, (int) stored, maximum, extracting, expectedRevision);
                }
            },

            ResourceType.FLUID,
            new BufferAdapter<NetworkPortResource.Fluid>(NetworkPortResource.Fluid.class, "fluid", true, Integer.MAX_VALUE) {

                @Override
                Buffered<NetworkPortResource.Fluid> read(NetworkPortBlockEntity port, int index) {
                    var stack = port.resources.fluidTank(index).getFluid();

                    return stack.isEmpty() ? new Buffered<>(null, 0) : new Buffered<>(
                            new NetworkPortResource.Fluid(stack),
                            stack.getAmount());
                }

                @Override
                void transferTyped(NetworkPortBlockEntity port, int index, NetworkPortResource.Fluid resource, long stored, long maximum, boolean extracting, long expectedRevision) {
                    port.transferFluid(index, resource, (int) stored, maximum, extracting, expectedRevision);
                }
            },
            ResourceType.CHEMICAL,
            new BufferAdapter<NetworkPortResource.Chemical>(
                    NetworkPortResource.Chemical.class,
                    "chemical",
                    true,
                    Long.MAX_VALUE) {

                @Override
                Buffered<NetworkPortResource.Chemical> read(NetworkPortBlockEntity port, int index) {
                    var stack = port.resources.chemicalTank(index).getStack();

                    return stack.isEmpty() ? new Buffered<>(null, 0) : new Buffered<>(
                            new NetworkPortResource.Chemical(stack.chemical()),
                            stack.amount());
                }

                @Override
                void transferTyped(NetworkPortBlockEntity port, int index, NetworkPortResource.Chemical resource, long stored, long maximum, boolean extracting, long expectedRevision) {
                    port.transferChemical(index, resource, maximum, extracting, expectedRevision);
                }

                @Override
                boolean available(NetworkPortResource.Chemical value) {
                    return ChemicalPlatform.contains(value.id());
                }
            });

    private final int rows;
    private final NetworkPortResource[] configured = new NetworkPortResource[9];
    private final int[] targets = new int[9];
    private MachineNetworkPlatform.Connection connection;
    private long configRevision;
    private int nextRow;
    private boolean externalCall;
    private CompoundTag unsupportedNetwork;
    // Validated, detached contents only for the duration of the authorized host
    // restore.
    private List<NetworkPortSnapshot.Row> restoringTanks = List.of();

    public NetworkPortBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.NETWORK_PORT_ENTITY.get(), pos, state, ClientSync.VISUAL);
        rows = ((PortBlock) state.getBlock()).spec().rows();
        resources = new ResourcePortComponent(
                this,
                state,
                new ResourcePortComponent.NetworkAccess(
                        () -> unsupportedNetwork == null,
                        this::checkNetworkWrite,
                        this::extraFluid,
                        this::extraChemical));
        colorState = addComponent(new MachineColorState(this, resources::notifyResourceChange));
        addComponent(resources);
        addComponent(resources.storage());
        bufferAdapter();
    }

    private BufferAdapter<?> bufferAdapter() {
        var adapter = BUFFERS.get(resources.kind().resource());
        if (adapter == null) {
            throw new IllegalStateException("Unsupported native network buffer: " + resources.kind().resource().id());
        }

        return adapter;
    }

    public MachineNetworkPlatform.Connection connection() {
        if (connection == null) {
            connection = MachineNetworkPlatform.create(this);
        }
        return connection;
    }

    private void checkNetworkWrite() {
        if (externalCall || readOnlyCallback()) {
            throw new IllegalStateException("Cannot reenter a network port transfer");
        }
    }

    public boolean networkReadyToEdit() {
        resources.assertMutationThread();
        return level instanceof ServerLevel && !isRemoved() && level.hasChunkAt(worldPosition) && level.getBlockEntity(worldPosition) == this && resources.schemaSupported() && !externalCall && !resources.resourceTransactionInProgress() && !readOnlyCallback() && resources.resourceRevision() < Long.MAX_VALUE && configRevision < Long.MAX_VALUE;
    }

    public long configRevision() {
        return configRevision;
    }

    private static boolean readOnlyCallback() {
        return RecipeLifecyclePublisher.isDispatching() || UpgradeLifecyclePublisher.isDispatchingAny();
    }

    /**
     * Internal proof for the adapter: network writes require the owning buffer
     * lease.
     */
    public boolean networkTransferInProgress() {
        return externalCall && !readOnlyCallback() && resources.resourceTransactionInProgress();
    }

    public Optional<NetworkPortResource> sampleConfiguration(ItemStack carried) {
        if (!networkReadyToEdit() || carried.isEmpty()) {
            return Optional.empty();
        }
        externalCall = true;
        try {
            return NetworkResourceSamples.sample(resources.kind().resource(), carried);
        } finally {
            externalCall = false;
        }
    }

    public boolean configure(int slot, NetworkPortResource resource, int amount, long expectedRevision) {
        if (!networkReadyToEdit() || !resources.kind().isInput() || slot < 0 || slot >= 9 || expectedRevision != configRevision || resource != null && (resource.kind() != resources.kind().resource() || amount < 1 || !bufferAdapter().accepts(resource)) || resource == null && amount != 0) {
            return false;
        }
        NetworkPortResource replacement;
        boolean same;
        externalCall = true;
        try {
            replacement = copyResource(resource);
            same = Objects.equals(configured[slot], replacement) && targets[slot] == amount;
        } finally {
            externalCall = false;
        }
        if (!networkReadyToEdit() || expectedRevision != configRevision) {
            return false;
        }
        if (same) {
            return true;
        }
        configured[slot] = replacement;
        targets[slot] = amount;
        configRevision++;
        resources.changed();
        return true;
    }

    public boolean configureRecipe(NetworkPortRecipePlan plan, long expectedRevision) {
        if (!networkReadyToEdit() || !resources.kind().isInput() || expectedRevision != configRevision || plan.error() != NetworkPortRecipePlan.Error.NONE) {
            return false;
        }
        var newResources = new NetworkPortResource[configured.length];
        var amounts = new int[targets.length];
        long expectedResourceRevision = resources.resourceRevision();
        boolean same;
        externalCall = true;
        try {
            var layout = arrangeRecipeTargets(plan.targets());
            for (int slot = 0; slot < layout.length; slot++) {
                var target = layout[slot];
                if (target == null) {
                    continue;
                }
                if (target.resource().kind() != resources.kind().resource() || !bufferAdapter().accepts(target.resource())) {
                    return false;
                }
                newResources[slot] = copyResource(target.resource());
                amounts[slot] = target.amount();
            }
            same = Arrays.equals(newResources, configured) && Arrays.equals(amounts, targets);
        } finally {
            externalCall = false;
        }
        if (!networkReadyToEdit() || expectedRevision != configRevision || expectedResourceRevision != resources.resourceRevision()) {
            return false;
        }
        if (!same) {
            System.arraycopy(newResources, 0, configured, 0, configured.length);
            System.arraycopy(amounts, 0, targets, 0, targets.length);
            configRevision++;
            resources.changed();
        }
        return true;
    }

    private NetworkPortRecipePlan.Target[] arrangeRecipeTargets(List<NetworkPortRecipePlan.Target> recipeTargets) {
        var remaining = new LinkedHashMap<NetworkPortResource, NetworkPortRecipePlan.Target>();
        for (var target : recipeTargets) {
            remaining.put(target.resource(), target);
        }
        var layout = new NetworkPortRecipePlan.Target[rows];
        var availableSlots = new ArrayList<Integer>();
        var occupiedSlots = new ArrayList<Integer>();
        var adapter = bufferAdapter();
        for (int slot = 0; slot < rows; slot++) {
            var buffered = adapter.read(this, slot).resource();
            if (buffered == null) {
                availableSlots.add(slot);
            } else {
                layout[slot] = remaining.remove(buffered);
                if (layout[slot] == null) {
                    occupiedSlots.add(slot);
                }
            }
        }
        availableSlots.addAll(occupiedSlots);
        var slots = availableSlots.iterator();
        for (var target : remaining.values()) {
            layout[slots.next()] = target;
        }
        return layout;
    }

    private NetworkPortSnapshot.Row row(int index) {
        return row(index, level.registryAccess());
    }

    private NetworkPortSnapshot.Row row(int index, HolderLookup.Provider registries) {
        var buffered = bufferAdapter().read(this, index);

        return new NetworkPortSnapshot.Row(
                resources.kind().isInput() ? copyResource(configured[index], registries) : null,
                resources.kind().isInput() ? targets[index] : 0,
                copyResource(buffered.resource(), registries),
                buffered.amount());
    }

    private NetworkPortResource copyResource(NetworkPortResource resource) {
        return copyResource(resource, level.registryAccess());
    }

    private static NetworkPortResource copyResource(NetworkPortResource resource, HolderLookup.Provider registries) {
        if (resource == null) {
            return null;
        }
        return NetworkPortResource.load(registries, resource.save(registries).copy());
    }

    public NetworkPortSnapshot snapshot() {
        resources.assertMutationThread();
        if (externalCall || resources.resourceTransactionInProgress()) {
            throw new IllegalStateException("Cannot snapshot a busy network port");
        }
        var result = new ArrayList<NetworkPortSnapshot.Row>();
        externalCall = true;
        try {
            for (int index = 0; index < rows; index++) {
                result.add(row(index));
            }
        } finally {
            externalCall = false;
        }
        return new NetworkPortSnapshot(
                resources.kind().resource(),
                resources.kind().isInput(),
                configRevision,
                level instanceof ServerLevel && connection().active(),
                resources.schemaSupported(),
                result);
    }

    /** One bounded visit; an inactive network does not spin over every buffer. */
    public void networkStep() {
        if (!networkReadyToEdit() || !connection().active()) {
            return;
        }
        int index = nextRow;
        nextRow = (nextRow + 1) % rows;
        long expectedRevision = resources.resourceRevision();
        long expectedConfig = configRevision;
        NetworkPortSnapshot.Row row;
        boolean same;
        externalCall = true;
        try {
            row = row(index);
            same = Objects.equals(row.buffered(), row.configured());
        } finally {
            externalCall = false;
        }
        if (!networkReadyToEdit() || resources.resourceRevision() != expectedRevision || configRevision != expectedConfig) {
            return;
        }
        boolean extracting = resources.kind().isInput() && (row.buffered() == null || same) && row.target() > row.stored();
        long requested = extracting ? row.target() - row.stored() : row.stored() - (same ? row.target() : 0);
        requested = Math.min(Integer.MAX_VALUE, requested);
        var resource = extracting ? row.configured() : row.buffered();
        if (resource == null || requested <= 0) {
            return;
        }
        bufferAdapter().transfer(this, index, resource, row.stored(), requested, extracting, expectedRevision);
    }

    private void transferItems(int index, NetworkPortResource.Item resource, int stored, long maximum, boolean extracting, long expectedRevision) {
        var prepared = NonNullList.withSize(rows, ItemStack.EMPTY);
        externalCall = true;
        try {
            for (int slot = 0; slot < rows; slot++) {
                prepared.set(slot, resources.inventory().getStackInSlot(slot));
            }
        } finally {
            externalCall = false;
        }
        var prototype = resource.stack();
        try (var lease = resources.items().acquire(expectedRevision)) {
            externalCall = true;
            try {
                int actual = actual(
                        extracting ? connection().extractItem(prototype, maximum) : connection().insertItem(prototype, maximum),
                        maximum);
                if (actual > 0) {
                    prepared.set(index, prototype.copyWithCount(extracting ? stored + actual : stored - actual));
                    lease.replacePrepared(prepared);
                }
                lease.resolve(true);
            } finally {
                externalCall = false;
            }
            lease.publish();
        }
    }

    private void transferFluid(int index, NetworkPortResource.Fluid resource, int stored, long maximum, boolean extracting, long expectedRevision) {
        var prototype = resource.stack();
        var prepared = prototype.copyWithAmount(stored);
        try (var lease = resources.fluids().acquire(expectedRevision, index)) {
            externalCall = true;
            try {
                int actual = actual(
                        extracting ? connection().extractFluid(prototype, maximum) : connection().insertFluid(prototype, maximum),
                        maximum);
                if (actual > 0) {
                    prepared.setAmount(extracting ? stored + actual : stored - actual);
                    lease.replacePrepared(prepared.isEmpty() ? FluidStack.EMPTY : prepared);
                }
                lease.resolve(true);
            } finally {
                externalCall = false;
            }
            lease.publish();
        }
    }

    private void transferChemical(int index, NetworkPortResource.Chemical resource, long maximum, boolean extracting, long expectedRevision) {
        var prototype = new ChemicalStackData(resource.id(), 1);
        try (var lease = resources.chemicals().acquire(expectedRevision, index)) {
            externalCall = true;
            try {
                int actual = actual(
                        extracting ? connection().extractChemical(prototype, maximum) : connection()
                                .insertChemical(prototype, maximum),
                        maximum);
                if (actual > 0 && !(extracting ? lease.fillExact(prototype.withAmount(actual)) : lease
                        .drainExact(prototype.withAmount(actual)))) {
                    throw new IllegalStateException("Leased chemical buffer changed during network transfer");
                }
                lease.resolve(true);
            } finally {
                externalCall = false;
            }
            lease.publish();
        }
    }

    private static int actual(long actual, long maximum) {
        if (actual < 0 || actual > maximum || actual > Integer.MAX_VALUE) {
            throw new IllegalStateException("Network adapter returned an invalid transfer amount");
        }
        return (int) actual;
    }

    @Override
    protected void afterAttach() {
        if (level instanceof ServerLevel) {
            connection().onLoad();
            NetworkPortService.add(this);
        }
    }

    @Override
    protected void beforeDetach(DetachReason reason) {
        NetworkPortService.remove(this);
        if (connection == null) {
            return;
        }
        if (reason == DetachReason.REMOVED) {
            connection.destroy();
        } else {
            connection.onChunkUnloaded();
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (externalCall || resources.resourceTransactionInProgress()) {
            throw new IllegalStateException("Cannot save a leased network port");
        }
        if (unsupportedNetwork != null) {
            tag.merge(unsupportedNetwork.copy());
            saveVisualState(tag);
            return;
        }
        super.saveAdditional(tag, registries);
        var data = new CompoundTag();
        data.putInt("schema", 1);
        data.putString("kind", resources.kind().name());
        var configs = new ListTag();
        if (resources.kind().isInput()) {
            for (int index = 0; index < 9; index++) {
                var entry = new CompoundTag();
                if (configured[index] != null) {
                    entry.put("resource", configured[index].save(registries));
                    entry.putInt("amount", targets[index]);
                }
                configs.add(entry);
            }
        }
        data.put("config", configs);
        var extra = new ListTag();
        for (int index = 1; index < rows && bufferAdapter().extraBuffers; index++) {
            var row = row(index, registries);
            var entry = new CompoundTag();
            if (row.buffered() != null) {
                entry.put("resource", row.buffered().save(registries));
                entry.putLong("amount", row.stored());
            }
            extra.add(entry);
        }
        data.put("extra_buffers", extra);
        tag.put("network_port", data);
        var network = new CompoundTag();
        connection().save(network, registries);
        tag.put("network_connection", network);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        resources.assertMutationThread();
        if (externalCall || resources.resourceTransactionInProgress() || level instanceof ServerLevel && readOnlyCallback()) {
            throw new IllegalStateException("Cannot replace a busy network port");
        }
        if (level != null && level.isClientSide && tag.getBoolean("network_client")) {
            handleUpdateTag(tag, registries);
            return;
        }
        unsupportedNetwork = null;
        try {
            var data = tag.getCompound("network_port");
            if (data.isEmpty()) {
                // Only a freshly created block may lack the network save envelope.
                if (tag.contains("mmcece") || tag.contains("network_connection")) {
                    throw new IllegalArgumentException("Missing network port state");
                }
                super.loadAdditional(tag, registries);
                return;
            }
            if (data.getInt("schema") != 1 || !data.getString("kind").equals(resources.kind().name()) || !data.contains("config", Tag.TAG_LIST) || !data.contains("extra_buffers", Tag.TAG_LIST)) {
                throw new IllegalArgumentException("Invalid network port state");
            }
            var configs = data.getList("config", Tag.TAG_COMPOUND);
            var extra = data.getList("extra_buffers", Tag.TAG_COMPOUND);
            requireCompoundList((ListTag) data.get("config"));
            requireCompoundList((ListTag) data.get("extra_buffers"));
            if (configs.size() != (resources.kind().isInput() ? 9 : 0) || extra.size() != (bufferAdapter().extraBuffers ? rows - 1 : 0)) {
                throw new IllegalArgumentException("Wrong network buffer count");
            }
            var newConfig = new NetworkPortResource[9];
            var newTargets = new int[9];
            var buffers = new ArrayList<NetworkPortSnapshot.Row>();
            for (int index = 0; index < configs.size(); index++) {
                var entry = configs.getCompound(index);
                if (!entry.isEmpty()) {
                    newConfig[index] = readResource(entry, registries);
                    newTargets[index] = entry.getInt("amount");
                }
            }
            for (int index = 0; index < extra.size(); index++) {
                var entry = extra.getCompound(index);
                NetworkPortResource resource = null;
                long amount = 0;
                if (!entry.isEmpty()) {
                    if (!entry.contains("amount", Tag.TAG_LONG) || entry.getLong("amount") <= 0 || !entry.contains("resource", Tag.TAG_COMPOUND)) {
                        throw new IllegalArgumentException("Invalid stored network quantity");
                    }
                    amount = entry.getLong("amount");
                    resource = readIdentity(entry.getCompound("resource"), registries);
                    if (amount > bufferAdapter().maximumStored) {
                        throw new IllegalArgumentException("Network quantity exceeds native buffer capacity");
                    }
                }
                buffers.add(new NetworkPortSnapshot.Row(null, 0, resource, amount));
            }
            validateBaseStorage(tag);
            restoringTanks = buffers;
            try {
                super.loadAdditional(tag, registries);
            } finally {
                restoringTanks = List.of();
            }
            if (!resources.schemaSupported()) {
                unsupportedNetwork = tag.copy();
                return;
            }
            for (int index = 0; index < 9; index++) {
                configured[index] = newConfig[index];
                targets[index] = newTargets[index];
            }
            configRevision = Math.incrementExact(configRevision);
            boolean loaded = level instanceof ServerLevel && !isRemoved();
            if (connection != null) {
                connection.destroy();
            }
            connection().load(tag.getCompound("network_connection"), registries);
            if (loaded) {
                connection.onLoad();
            }
        } catch (RuntimeException invalid) {
            unsupportedNetwork = tag.copy();
        }
    }

    private FluidStack extraFluid(int index) {
        if (restoringTanks.isEmpty()) {
            return FluidStack.EMPTY;
        }
        var buffer = restoringTanks.get(index - 1);
        return buffer.buffered() == null ? FluidStack.EMPTY : NetworkPortResource.Fluid.class.cast(buffer.buffered())
                .stack().copyWithAmount((int) buffer.stored());
    }

    private ChemicalStackData extraChemical(int index) {
        if (restoringTanks.isEmpty()) {
            return ChemicalStackData.EMPTY;
        }
        var buffer = restoringTanks.get(index - 1);
        return buffer.buffered() == null ? ChemicalStackData.EMPTY : new ChemicalStackData(
                NetworkPortResource.Chemical.class.cast(buffer.buffered()).id(),
                buffer.stored());
    }

    private static void requireCompoundList(ListTag list) {
        if (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Network data requires compound entries");
        }
    }

    private void validateBaseStorage(CompoundTag tag) {
        if (!tag.contains("mmcece", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Missing physical network buffers");
        }
        var data = tag.getCompound("mmcece");
        if (!data.contains("schema", Tag.TAG_INT) || data.getInt("schema") != 1) {
            throw new IllegalArgumentException("Invalid physical network buffer schema");
        }
        var adapter = bufferAdapter();
        String field = adapter.storageField;
        if (!data.contains(field, Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Missing physical network buffer");
        }
    }

    private NetworkPortResource readResource(CompoundTag entry, HolderLookup.Provider registries) {
        if (!entry.contains("amount", Tag.TAG_INT) || entry.getInt("amount") < 1 || !entry.contains("resource", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid network buffer quantity");
        }
        return readIdentity(entry.getCompound("resource"), registries);
    }

    private NetworkPortResource readIdentity(CompoundTag tag, HolderLookup.Provider registries) {
        var resource = NetworkPortResource.load(registries, tag.copy());
        if (resource.kind() != resources.kind().resource() || !bufferAdapter().accepts(resource)) {
            throw new IllegalArgumentException("Unavailable or mixed network resource");
        }
        return resource;
    }

    public CompoundTag portableData(HolderLookup.Provider registries) {
        var data = saveWithoutMetadata(registries);
        data.put("network_connection", new CompoundTag());
        return data;
    }

    @Override
    protected void writeClientData(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("network_client", true);
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return player.isSpectator() || !resources.schemaSupported() ? null : new NetworkPortMenu(id, inventory, this);
    }
}
