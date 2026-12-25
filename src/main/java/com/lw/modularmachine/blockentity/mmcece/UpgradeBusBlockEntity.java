package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeBusBinding;
import com.lw.modularmachine.machine.upgrade.UpgradeBusContext;
import com.lw.modularmachine.machine.upgrade.UpgradeBusDataHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalog;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeItemDataHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeNotificationPublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeRuntimeDataHandlers;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Multiple binding intents and catalog interpretations, but exactly one
 * physical inventory.
 */
public final class UpgradeBusBlockEntity extends MMBaseBlockEntity implements MenuProvider, MachineColorable, ServerTicking {

    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    public static final String DATA_KEY = "mmcece_upgrade_bus";
    public static final int DATA_SCHEMA = 2;
    private final UpgradeBusTier tier;
    private final UpgradeBusInventory inventory;
    private final Map<BlockPos, UpgradeBusBinding> bindings = new LinkedHashMap<>();
    // Transient notification proofs retain ABA history only while their owner is
    // live.
    private final Map<UpgradeBusOwner, Long> ownerBindingRevisions = new WeakHashMap<>();
    private final Map<ResourceLocation, UpgradeBusContext> contexts = new HashMap<>();
    private UpgradeBusContext auditedRuntimeContext;
    private Item[] auditedRuntimeItems;
    // A failed interpretation also needs withdrawals, but a bus can outlive
    // its controller (including during server shutdown).
    private final Map<BlockPos, OwnerLink> owners = new HashMap<>();
    private long upgradeRevision, bindingRevision;
    private long definitionsEpoch = -1, lastBindingCheck = Long.MIN_VALUE;
    private UpgradeBusDataHandlers.State customData = UpgradeBusDataHandlers.State.empty();
    private boolean contextsDirty = true;
    private boolean loading, rebuildingCatalog, lifecycleNotification;
    private CompoundTag unsupportedData;

    public UpgradeBusBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.UPGRADE_BUS_ENTITY.get(), pos, state, ClientSync.FULL);
        tier = ((UpgradeBusBlock) state.getBlock()).tier();
        inventory = new UpgradeBusInventory(
                MachineConfig.upgradeBusSlots(tier),
                this::requireMutationThread,
                this::beforeInventoryChange,
                this::onInventoryChanged);
        rebuildContexts();
    }

    @Override
    public final MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    private record OwnerLink(WeakReference<UpgradeBusOwner> reference, boolean published) {

        OwnerLink(UpgradeBusOwner owner, boolean published) {
            this(new WeakReference<>(owner), published);
        }

        UpgradeBusOwner owner() {
            return reference.get();
        }
    }

    public UpgradeBusTier tier() {
        return tier;
    }

    public int slotCount() {
        return inventory.getSlots();
    }

    public int writableSlots() {
        return inventory.writableSlots();
    }

    public IItemHandlerModifiable inventory() {
        return inventory;
    }

    /** Internal: vanilla merges stacks in place before notifying the menu slot. */
    public void menuSlotChanged(int slot) {
        inventory.menuSlotChanged(slot);
    }

    public boolean schemaSupported() {
        return unsupportedData == null;
    }

    public long upgradeRevision() {
        return upgradeRevision;
    }

    public long bindingRevision() {
        return bindingRevision;
    }

    /**
     * Internal: capture a per-owner notification proof without establishing a
     * binding.
     */
    public long captureOwnerBindingRevision(UpgradeBusOwner owner) {
        requireServer();
        return ownerBindingRevisions.computeIfAbsent(owner, ignored -> 0L);
    }

    /**
     * Internal: other owners sharing this inventory do not invalidate this proof.
     */
    public long ownerBindingRevision(UpgradeBusOwner owner) {
        requireServer();
        return ownerBindingRevisions.getOrDefault(owner, 0L);
    }

    public List<UpgradeBusBinding> bindings() {
        return UpgradeBusBinding.ordered(bindings.values());
    }

    public Optional<ResourceLocation> boundMachine() {
        return bindings().stream().findFirst().map(UpgradeBusBinding::machine);
    }

    public Optional<BlockPos> boundOwner() {
        return bindings().stream().findFirst().map(UpgradeBusBinding::controller);
    }

    private UpgradeBusContext context(ResourceLocation machine) {
        requireMutationThread();
        var result = contexts.get(machine);
        return result != null ? result : UpgradeBusContext
                .unavailable(machine, upgradeRevision, UpgradeCatalogService.snapshot().epoch());
    }

    private UpgradeBusContext context(UpgradeBusOwner factory) {
        requireServer();
        return context(factory == null ? null : factory.machineId());
    }

    private UpgradeBusContext displayContext() {
        return context(boundMachine().orElse(null));
    }

    private boolean current(UpgradeBusContext context) {
        return schemaSupported() && !loading && !rebuildingCatalog && !inventory.isInTransaction() && context.epoch() == UpgradeCatalogService.snapshot().epoch() && context.revision() == upgradeRevision;
    }

    /**
     * Internal passive source proof. A failed interpretation can still carry
     * restriction diagnostics. An unbound or busy bus supplies no proof at all.
     */
    public UpgradeBusContext staticSource(UpgradeBusOwner owner) {
        requireServer();
        var context = contexts.get(owner.machineId());

        if (context == null || !current(context) || !hasOwnerBinding(owner)) {
            return null;
        }

        return !context.valid() || publishedTo(owner) ? context : null;
    }

    /** Internal: binding intent alone does not mean the owner accepted this bus. */
    public boolean publishedTo(UpgradeBusOwner owner) {
        requireServer();
        var link = owners.get(owner.getBlockPos());

        return link != null && link.owner() == owner && link.published();
    }

    public UpgradeCatalog upgradeCatalog() {
        return displayContext().catalog();
    }

    public UpgradeCatalog upgradeCatalog(UpgradeBusOwner factory) {
        return context(factory).catalog();
    }

    public boolean upgradeCatalogValid() {
        var context = displayContext();
        return current(context) && context.valid();
    }

    public boolean upgradeCatalogValid(UpgradeBusOwner factory) {
        var context = context(factory);
        return current(context) && context.valid() && hasOwnerBinding(factory);
    }

    public List<ResourceLocation> incompatibleUpgrades() {
        return displayContext().incompatible();
    }

    public List<ResourceLocation> incompatibleUpgrades(ResourceLocation machine) {
        return context(machine).incompatible();
    }

    public boolean upgradeRestrictionSourcesValid(UpgradeBusOwner factory) {
        requireServer();
        var context = context(factory);
        return current(context) && context.restrictionsCaptured() && hasOwnerBinding(factory);
    }

    public boolean upgradeRestrictionSourcesValid() {
        requireServer();
        var context = displayContext();
        return current(context) && context.restrictionsCaptured();
    }

    public List<UpgradeRestrictions.Installed> upgradeRestrictions(UpgradeBusOwner factory) {
        return upgradeRestrictionSourcesValid(factory) ? context(factory).restrictions() : List.of();
    }

    /**
     * Captured installed definitions for read-only controller callbacks; no lease
     * authority.
     */
    public List<UpgradeRestrictions.Installed> observedUpgradeRestrictions(UpgradeBusOwner owner) {
        var server = requireServer();
        var registration = owner.structureRegistration();
        var binding = bindings.get(owner.getBlockPos());
        var context = context(owner);
        if (!current(context) || !context.restrictionsCaptured() || binding == null || !binding.machine().equals(owner.machineId()) || !liveBus(server) || !liveFactory(server, owner) || registration == null || !registration.currentForObservation(server)) {
            return List.of();
        }

        return context.restrictions();
    }

    public List<UpgradeRestrictions.Installed> upgradeRestrictions() {
        return upgradeRestrictionSourcesValid() ? displayContext().restrictions() : List.of();
    }

    public UpgradeRestrictions.Result upgradeRestrictionStatus(UpgradeBusOwner factory) {
        requireServer();
        var local = context(factory).localRestrictions();
        return !local.valid() || !hasOwnerBinding(factory) ? local : factory.upgradeRestrictionStatus();
    }

    public UpgradeRestrictions.Result upgradeRestrictionStatus() {
        var server = requireServer();
        var owner = boundOwner().orElse(null);
        if (owner != null && server.hasChunkAt(owner) && server.getBlockEntity(owner) instanceof UpgradeBusOwner factory) {
            return upgradeRestrictionStatus(factory);
        }
        return displayContext().localRestrictions();
    }

    public UpgradeBusContext description(UpgradeBusBinding binding) {
        requireServer();
        return context(binding.machine());
    }

    public boolean descriptionValid(UpgradeBusBinding binding) {
        requireServer();
        var context = context(binding.machine());
        return binding.equals(bindings.get(binding.controller())) && current(context) && context.valid();
    }

    public boolean bindingActive(UpgradeBusBinding binding) {
        var server = requireServer();
        return server.hasChunkAt(binding.controller()) && server.getBlockEntity(binding.controller()) instanceof UpgradeBusOwner factory && upgradeCatalogValid(factory);
    }

    public UpgradeRestrictions.Result upgradeRestrictionStatus(UpgradeBusBinding binding) {
        var server = requireServer();
        if (server.hasChunkAt(binding.controller()) && server.getBlockEntity(binding.controller()) instanceof UpgradeBusOwner factory && hasOwnerBinding(factory)) {
            return upgradeRestrictionStatus(factory);
        }
        return context(binding.machine()).localRestrictions();
    }

    public List<UpgradeLifecyclePublisher.Subscription> lifecycleSubscriptions(UpgradeBusOwner factory) {
        return upgradeCatalogValid(factory) ? context(factory).lifecycle() : List.of();
    }

    public List<UpgradeNotificationPublisher.Subscription> notificationSubscriptions(UpgradeBusOwner owner) {
        return upgradeCatalogValid(owner) ? context(owner).notifications() : List.of();
    }

    public List<UpgradeLifecyclePublisher.Subscription> lifecycleSubscriptions() {
        return upgradeCatalogValid() ? displayContext().lifecycle() : List.of();
    }

    public boolean recipeCheckRequired(UpgradeBusOwner factory) {
        return context(factory).required().checks();
    }

    public boolean recipeCheckRequired() {
        return displayContext().required().checks();
    }

    public List<UpgradeRecipeCheckHandlers.Subscription> recipeCheckSubscriptions(UpgradeBusOwner factory) {
        return upgradeCatalogValid(factory) ? context(factory).checks() : List.of();
    }

    public List<UpgradeRecipeCheckHandlers.Subscription> recipeCheckSubscriptions() {
        return upgradeCatalogValid() ? displayContext().checks() : List.of();
    }

    public boolean recipeModifiersRequired(UpgradeBusOwner factory) {
        return context(factory).required().modifiers();
    }

    public boolean recipeModifiersRequired() {
        return displayContext().required().modifiers();
    }

    public boolean startCostRequired(UpgradeBusOwner factory) {
        return context(factory).required().costs();
    }

    public boolean startCostRequired() {
        return displayContext().required().costs();
    }

    public List<StartCostSlot> startCostSlots(UpgradeBusOwner factory) {
        return upgradeCatalogValid(factory) ? context(factory).costs() : List.of();
    }

    public boolean tickCostsReady(UpgradeBusOwner factory) {
        var context = context(factory);

        return current(context) && context.restrictionsCaptured() && hasOwnerBinding(factory);
    }

    public List<StartCostSlot> tickCostSlots(UpgradeBusOwner factory) {
        var context = context(factory);

        return tickCostsReady(factory) ? context.tickCosts() : List.of();
    }

    public boolean tickDataReady(UpgradeBusOwner factory) {
        var context = context(factory);

        return current(context) && context.restrictionsCaptured() && hasOwnerBinding(factory);
    }

    public List<UpgradeRuntimeDataHandlers.Subscription> tickDataSubscriptions(UpgradeBusOwner factory) {
        var context = context(factory);

        return tickDataReady(factory) ? context.tickData() : List.of();
    }

    public boolean runtimeDataRequired(UpgradeBusOwner factory) {
        return context(factory).required().runtimeData();
    }

    public List<UpgradeRuntimeDataHandlers.Subscription> runtimeDataSubscriptions(UpgradeBusOwner factory, UpgradeRuntimeData.Phase phase) {
        var context = context(factory);

        return current(context) && context.restrictionsCaptured() && hasOwnerBinding(factory) ? context
                .runtimeData(phase) : List.of();
    }

    public boolean auditTickCosts(UpgradeBusOwner factory) {
        requireServer();
        if (!bindingMutationAllowed() || !tickCostsReady(factory) || upgradeRevision == Long.MAX_VALUE) {
            return false;
        }
        var definitions = UpgradeCatalogService.snapshot();
        long revision = upgradeRevision;
        var runtimeContext = context(factory);
        int slots = slotCount();
        if (auditedRuntimeContext == runtimeContext && auditedRuntimeItems != null) {
            boolean unchanged = true;
            for (int slot = 0; slot < slots; slot++) {
                if (auditedRuntimeItems[slot] != inventory.getStackInSlot(slot).getItem()) {
                    unchanged = false;
                    break;
                }
            }
            if (unchanged) {
                return true;
            }
        }
        var expected = context(factory).tickCosts();
        var expectedData = context(factory).tickData();
        var expectedFinishData = context(factory).finishData();
        var actual = new ArrayList<StartCostSlot>();
        var actualData = new UpgradeRuntimeDataHandlers.Subscriptions();
        var actualFinishData = new UpgradeRuntimeDataHandlers.Subscriptions(UpgradeRuntimeData.Phase.FINISHED);
        var itemProof = new Item[slots];
        rebuildingCatalog = true;
        try {
            for (int slot = 0; slot < slots; slot++) {
                var stack = inventory.getStackInSlot(slot);
                if (itemProof != null) {
                    if (definitions.matchesByItemOnly(stack)) {
                        itemProof[slot] = stack.getItem();
                    } else {
                        itemProof = null;
                    }
                }
                for (var definition : definitions.matches(stack)) {
                    if (!definition.compatibility().allows(factory.machineId())) {
                        continue;
                    }
                    if (definition.tickCost().present()) {
                        StartCostSlot.add(actual, slot, definition.tickCost());
                    }
                    actualData.add(definition, slot);
                    actualFinishData.add(definition, slot);
                }
            }
        } finally {
            rebuildingCatalog = false;
        }
        if (revision != upgradeRevision || definitions != UpgradeCatalogService.snapshot()) {
            return false;
        }
        if (!actual.equals(expected) || !actualData.build().equals(expectedData) || !actualFinishData.build().equals(expectedFinishData)) {
            onInventoryChanged();
        } else {
            auditedRuntimeContext = runtimeContext;
            auditedRuntimeItems = itemProof;
        }

        return tickCostsReady(factory);
    }

    public List<StartCostSlot> startCostSlots() {
        return upgradeCatalogValid() ? displayContext().costs() : List.of();
    }

    public boolean startDataRequired(UpgradeBusOwner factory) {
        return context(factory).required().itemData();
    }

    public boolean startDataRequired() {
        return displayContext().required().itemData();
    }

    public List<UpgradeItemDataHandlers.Subscription> startDataSubscriptions(UpgradeBusOwner factory) {
        return upgradeCatalogValid(factory) ? context(factory).itemData() : List.of();
    }

    public List<UpgradeItemDataHandlers.Subscription> startDataSubscriptions() {
        return upgradeCatalogValid() ? displayContext().itemData() : List.of();
    }

    public boolean startBusDataRequired(UpgradeBusOwner factory) {
        return context(factory).required().busData();
    }

    public boolean startBusDataRequired() {
        return displayContext().required().busData();
    }

    public List<UpgradeBusDataHandlers.Subscription> startBusDataSubscriptions(UpgradeBusOwner factory) {
        return upgradeCatalogValid(factory) ? context(factory).busData() : List.of();
    }

    public List<UpgradeBusDataHandlers.Subscription> startBusDataSubscriptions() {
        return upgradeCatalogValid() ? displayContext().busData() : List.of();
    }

    public UpgradeBusDataHandlers.State busDataSnapshot() {
        requireServer();
        if (!schemaSupported() || inventory.isInTransaction()) {
            throw new IllegalStateException("Upgrade bus data is unavailable");
        }
        return customData;
    }

    public CompoundTag upgradeCustomData(ResourceLocation definitionId) {
        return busDataSnapshot().get(definitionId);
    }

    public boolean beginLifecycleNotification(UpgradeBusOwner factory) {
        requireServer();
        if (lifecycleNotification || loading || rebuildingCatalog || !upgradeCatalogValid(factory)) {
            return false;
        }
        lifecycleNotification = true;
        return true;
    }

    public boolean beginRuntimeNotification(UpgradeBusOwner factory) {
        requireServer();
        if (lifecycleNotification || loading || rebuildingCatalog || !tickDataReady(factory)) {
            return false;
        }
        lifecycleNotification = true;

        return true;
    }

    public void endLifecycleNotification() {
        requireServer();
        lifecycleNotification = false;
    }

    public boolean bindOwner(UpgradeBusOwner factory) {
        var server = requireServer();
        if (UpgradeLifecyclePublisher.isDispatchingAny() || !bindingMutationAllowed() || !schemaSupported() || !liveBus(server) || !liveFactory(server, factory) || !structureMember(factory)) {
            return false;
        }
        var next = new UpgradeBusBinding(factory.getBlockPos(), factory.machineId());
        var previous = bindings.get(next.controller());
        if (!next.equals(previous)) {
            if (bindingRevision == Long.MAX_VALUE) {
                return false;
            }
            withdraw(next.controller());
            bindings.put(next.controller(), next);
            bindingRevision++;
            advanceOwnerBindingRevision(next.controller());
            setChanged();
            retainContexts();
        }
        refreshBinding();

        return publishedTo(factory);
    }

    public void unbindOwner(UpgradeBusOwner factory) {
        requireServer();
        if (UpgradeLifecyclePublisher.isDispatchingAny() || !bindingMutationAllowed()) {
            throw new IllegalStateException("Binding changes are not allowed during upgrade evaluation");
        }
        if (factory != null) {
            removeBinding(factory.getBlockPos());
        }
    }

    public void unbindOwner() {
        requireServer();
        if (UpgradeLifecyclePublisher.isDispatchingAny() || !bindingMutationAllowed() || bindingRevision == Long.MAX_VALUE) {
            throw new IllegalStateException("Upgrade bindings are read-only");
        }
        withdrawAll();
        if (!bindings.isEmpty()) {
            bindings.keySet().forEach(this::advanceOwnerBindingRevision);
            bindings.clear();
            bindingRevision++;
            setChanged();
            retainContexts();
            rebuildContexts();
        }
    }

    public boolean hasOwnerBinding(UpgradeBusOwner factory) {
        var server = requireServer();
        if (!schemaSupported() || factory == null) {
            return false;
        }
        var binding = bindings.get(factory.getBlockPos());
        return binding != null && binding.machine().equals(factory.machineId()) && liveBus(server) && liveFactory(server, factory) && structureMember(factory);
    }

    public boolean isBoundTo(UpgradeBusOwner factory) {
        requireServer();
        return upgradeCatalogValid(factory);
    }

    @Override
    public void serverTick() {
        var server = requireServer();
        if (!bindingMutationAllowed()) {
            return;
        }
        refreshUpgradeDefinitions();
        long now = server.getGameTime();
        if (lastBindingCheck == Long.MIN_VALUE || now < lastBindingCheck || now - lastBindingCheck >= 20) {
            lastBindingCheck = now;
            refreshBinding();
        }
    }

    public void refreshBinding() {
        var server = requireServer();
        if (!bindingMutationAllowed()) {
            return;
        }
        ensureDefinitionsCurrent();
        rebuildContexts();
        if (!schemaSupported() || !liveBus(server)) {
            withdrawAll();
            return;
        }
        for (var binding : bindings()) {
            if (!server.hasChunkAt(binding.controller())) {
                withdraw(binding.controller());
                continue;
            }
            if (!(server.getBlockEntity(binding.controller()) instanceof UpgradeBusOwner factory) || !liveFactory(server, factory) || !factory.machineId().equals(binding.machine())) {
                removeBinding(binding.controller());
                continue;
            }
            if (!factory.canCommitStructure()) {
                withdraw(binding.controller());
                continue;
            }
            if (!structureMember(factory)) {
                removeBinding(binding.controller());
                continue;
            }
            var previous = owners.get(binding.controller());
            if (previous != null && previous.owner() != factory) {
                withdraw(binding.controller());
                previous = null;
            }
            // Repeat publication to restore a controller that reloaded in place.
            // The receiving owner compares its own proof before marking it dirty.
            boolean published = upgradeCatalogValid(factory) && factory.publishUpgradeBus(this);
            if (previous == null || previous.published() != published) {
                if (previous != null && previous.published()) {
                    withdraw(binding.controller());
                }
                owners.put(binding.controller(), new OwnerLink(factory, published));
                if (previous == null && !published) {
                    // A newly available bus can already be invalid. It never published a
                    // catalog, but it can change a cached missing-source diagnostic.
                    factory.withdrawUpgradeBus(this);
                }
            }
        }
    }

    private void removeBinding(BlockPos position) {
        withdraw(position);
        if (bindings.containsKey(position) && bindingRevision < Long.MAX_VALUE) {
            bindings.remove(position);
            bindingRevision++;
            advanceOwnerBindingRevision(position);
            setChanged();
            retainContexts();
        }
    }

    private boolean bindingMutationAllowed() {
        return !loading && !rebuildingCatalog && !lifecycleNotification && !inventory.isInTransaction() && !RecipeLifecyclePublisher.isDispatching();
    }

    private void advanceOwnerBindingRevision(BlockPos position) {
        ownerBindingRevisions.replaceAll((owner, revision) -> {
            if (owner.getBlockPos().equals(position) && revision < Long.MAX_VALUE) {
                return revision + 1;
            }
            return revision;
        });
    }

    private void invalidateOwnerBindingRevisions() {
        // Two steps cannot be mistaken for the one admitted initial binding.
        ownerBindingRevisions
                .replaceAll((owner, revision) -> revision > Long.MAX_VALUE - 2 ? Long.MAX_VALUE : revision + 2);
    }

    private boolean liveBus(ServerLevel server) {
        return !isRemoved() && server.hasChunkAt(worldPosition) && server.getBlockState(worldPosition).getBlock() instanceof UpgradeBusBlock block && block.tier() == tier && server.getBlockEntity(worldPosition) == this;
    }

    private boolean liveFactory(ServerLevel server, UpgradeBusOwner factory) {
        return factory != null && factory.getLevel() == server && !factory.isRemoved() && factory.getBlockPos().distSqr(worldPosition) <= 64 * 64 && server.hasChunkAt(factory.getBlockPos()) && server.getBlockEntity(factory.getBlockPos()) == factory;
    }

    private boolean structureMember(UpgradeBusOwner factory) {
        return factory.containsUpgradeBusPart(worldPosition);
    }

    private void withdraw(BlockPos position) {
        var link = owners.remove(position);
        var owner = link == null ? null : link.owner();
        if (owner != null && owner.getLevel() == level && !owner.structureRemoved()) {
            owner.withdrawUpgradeBus(this);
        }
    }

    private void withdrawAll() {
        for (var position : List.copyOf(owners.keySet())) {
            withdraw(position);
        }
    }

    private ServerLevel requireServer() {
        if (!(level instanceof ServerLevel server)) {
            throw new IllegalStateException("Upgrade bus access requires a server level");
        }
        ServerThreadGuard.require(server, "Upgrade bus accessed");
        return server;
    }

    private void requireMutationThread() {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Upgrade bus inventory modified");
        }
    }

    private void beforeInventoryChange() {
        requireMutationThread();
        if (lifecycleNotification || rebuildingCatalog || level instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching() || UpgradeLifecyclePublisher.isDispatchingAny() || !loading && (!schemaSupported() || upgradeRevision == Long.MAX_VALUE)) {
            throw new IllegalStateException("Upgrade bus inventory is read-only");
        }
    }

    private Set<ResourceLocation> requiredMachines() {
        var result = new HashSet<ResourceLocation>();
        if (bindings.isEmpty()) {
            result.add(null);
        } else {
            bindings.values().forEach(binding -> result.add(binding.machine()));
        }
        return result;
    }

    private void clearContexts() {
        contextsDirty = true;
        contexts.clear();
        auditedRuntimeContext = null;
        auditedRuntimeItems = null;
    }

    private void retainContexts() {
        contexts.keySet().retainAll(requiredMachines());
        contextsDirty = true;
    }

    private void rebuildContexts() {
        if (!schemaSupported() || rebuildingCatalog || lifecycleNotification || inventory.isInTransaction()) {
            return;
        }
        var definitions = UpgradeCatalogService.snapshot();
        if (!contextsDirty && definitionsEpoch == definitions.epoch()) {
            return;
        }
        definitionsEpoch = definitions.epoch();
        var machines = requiredMachines();
        contexts.keySet().retainAll(machines);
        if (machines.stream().allMatch(machine -> {
            var cached = contexts.get(machine);
            return cached != null && cached.revision() == upgradeRevision && cached.epoch() == definitions.epoch();
        })) {
            contextsDirty = false;
            return;
        }
        rebuildingCatalog = true;
        long revision = upgradeRevision;
        try {
            var contents = new ArrayList<ItemStack>();
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                contents.add(inventory.getStackInSlot(slot).copy());
            }
            var ordered = machines.stream().sorted(Comparator.nullsFirst(Comparator.naturalOrder())).toList();
            for (var machine : ordered) {
                var cached = contexts.get(machine);
                if (cached != null && cached.revision() == revision && cached.epoch() == definitions.epoch()) {
                    continue;
                }
                var context = UpgradeBusContext.compile(definitions, contents, machine, worldPosition, revision, customData);
                if (upgradeRevision != revision || UpgradeCatalogService.snapshot().epoch() != definitions.epoch()) {
                    contexts.put(machine, UpgradeBusContext.unavailable(machine, revision, definitions.epoch()));
                    return;
                }
                contexts.put(machine, context);
            }
            contextsDirty = false;
        } finally {
            rebuildingCatalog = false;
        }
    }

    private void ensureDefinitionsCurrent() {
        long epoch = UpgradeCatalogService.snapshot().epoch();
        if (definitionsEpoch != epoch) {
            withdrawAll();
            clearContexts();
            if (upgradeRevision == Long.MAX_VALUE) {
                return;
            }
            upgradeRevision++;
            definitionsEpoch = epoch;
            setChanged();
        }
    }

    public void refreshUpgradeDefinitions() {
        requireServer();
        if (!bindingMutationAllowed() || !schemaSupported()) {
            return;
        }
        if (definitionsEpoch != UpgradeCatalogService.snapshot().epoch()) {
            // A new catalog withdraws existing sources. Republish valid bindings in the
            // same visit.
            refreshBinding();
        } else {
            rebuildContexts();
        }
    }

    private void onInventoryChanged() {
        if (!loading && (level == null || !level.isClientSide)) {
            upgradeRevision = Math.incrementExact(upgradeRevision);
            clearContexts();
            withdrawAll();
            rebuildContexts();
            setChanged();
            if (level instanceof ServerLevel) {
                refreshBinding();
            }
        }
    }

    public record StartCostSlot(int stackSlot, UpgradeStartCost.Total cost) {

        public StartCostSlot {
            Objects.requireNonNull(cost, "cost");
            if (stackSlot < 0 || stackSlot >= UpgradeCatalog.MAX_SLOTS || cost.consume() == 0 && cost.durability() == 0) {
                throw new IllegalArgumentException("Invalid upgrade start cost slot");
            }
        }

        /** Called in physical slot order while compiling and auditing the same bus. */
        public static void add(List<StartCostSlot> slots, int slot, UpgradeStartCost charge) {
            if (!slots.isEmpty() && slots.getLast().stackSlot() == slot) {
                slots.set(slots.size() - 1, new StartCostSlot(slot, slots.getLast().cost().plus(charge)));
            } else {
                slots.add(new StartCostSlot(slot, new UpgradeStartCost.Total(charge.durability(), charge.consume())));
            }
        }
    }

    public StartCostLease acquireStartCost(UpgradeBusOwner factory, long expectedRevision, UpgradeCatalog expectedCatalog, NonNullList<ItemStack> contents) {
        if (startBusDataRequired(factory)) {
            throw new IllegalStateException("Bus data needs a prepared startup state");
        }
        return acquireStartup(factory, expectedRevision, expectedCatalog, contents, customData);
    }

    public StartCostLease acquireStartup(UpgradeBusOwner factory, long expectedRevision, UpgradeCatalog expectedCatalog, NonNullList<ItemStack> contents, UpgradeBusDataHandlers.State preparedData) {
        return reserveStartup(factory, expectedRevision, expectedCatalog, contents, preparedData).apply();
    }

    public StartCostLease reserveStartup(UpgradeBusOwner factory, long expectedRevision, UpgradeCatalog expectedCatalog, NonNullList<ItemStack> contents, UpgradeBusDataHandlers.State preparedData) {
        requireServer();
        var context = context(factory);
        if (expectedRevision != upgradeRevision || expectedRevision == Long.MAX_VALUE || expectedCatalog != context.catalog() || !upgradeCatalogValid(factory) || !context.required().costs() && !context.required().itemData() && !context.required().busData() || context.costs().isEmpty() && context.itemData().isEmpty() && context.busData().isEmpty() || contents == null || preparedData == null || contents.size() != slotCount() || !bindingMutationAllowed()) {
            throw new IllegalStateException("Stale upgrade startup transaction");
        }
        return new StartCostLease(contents, preparedData);
    }

    public StartCostLease acquireTickCost(UpgradeBusOwner factory, long expectedRevision, long expectedEpoch, List<StartCostSlot> expectedCosts, NonNullList<ItemStack> contents) {
        requireServer();
        var context = context(factory);
        if (expectedRevision != upgradeRevision || expectedRevision == Long.MAX_VALUE || expectedEpoch != context.epoch() || expectedCosts != context.tickCosts() || expectedCosts.isEmpty() || !tickCostsReady(factory) || contents == null || contents.size() != slotCount() || !bindingMutationAllowed()) {
            throw new IllegalStateException("Stale upgrade tick cost transaction");
        }
        return new StartCostLease(contents, customData).apply();
    }

    public StartCostLease acquireRuntime(UpgradeBusOwner factory, UpgradeRuntimeData.Phase phase, long expectedRevision, long expectedEpoch, List<StartCostSlot> expectedCosts, List<UpgradeRuntimeDataHandlers.Subscription> expectedData, NonNullList<ItemStack> contents, UpgradeBusDataHandlers.State preparedData) {
        return reserveRuntime(factory, phase, expectedRevision, expectedEpoch, expectedCosts, expectedData, contents, preparedData).apply();
    }

    public StartCostLease reserveRuntime(UpgradeBusOwner factory, UpgradeRuntimeData.Phase phase, long expectedRevision, long expectedEpoch, List<StartCostSlot> expectedCosts, List<UpgradeRuntimeDataHandlers.Subscription> expectedData, NonNullList<ItemStack> contents, UpgradeBusDataHandlers.State preparedData) {
        requireServer();
        Objects.requireNonNull(phase, "phase");
        var context = context(factory);
        if (expectedRevision != upgradeRevision || expectedRevision == Long.MAX_VALUE || expectedEpoch != context.epoch() || phase == UpgradeRuntimeData.Phase.TICK && expectedCosts != context.tickCosts() || phase == UpgradeRuntimeData.Phase.FINISHED && !expectedCosts.isEmpty() || expectedData != context.runtimeData(phase) || expectedCosts.isEmpty() && expectedData.isEmpty() || !tickDataReady(factory) || contents == null || preparedData == null || contents.size() != slotCount() || !bindingMutationAllowed()) {
            throw new IllegalStateException("Stale runtime upgrade transaction");
        }
        return new StartCostLease(contents, preparedData);
    }

    public final class StartCostLease implements AutoCloseable {

        private final TransactionalItemStackHandler.Lease storage;
        private final UpgradeBusDataHandlers.State beforeData;
        private final UpgradeBusDataHandlers.State preparedData;
        private final NonNullList<ItemStack> contents;
        private boolean applied, resolved, committed, published;

        private StartCostLease(NonNullList<ItemStack> contents, UpgradeBusDataHandlers.State preparedData) {
            this.storage = inventory.reservePayment(contents);
            this.beforeData = customData;
            this.preparedData = preparedData;
            this.contents = contents;
        }

        public StartCostLease apply() {
            requireServer();
            if (resolved || applied) {
                throw new IllegalStateException("Upgrade payment already applied or resolved");
            }
            storage.replacePrepared(contents);
            customData = preparedData;
            applied = true;
            return this;
        }

        public void resolve(boolean commit) {
            requireServer();
            if (resolved || commit && !applied) {
                throw new IllegalStateException("Invalid upgrade payment resolution");
            }
            storage.resolve(commit);
            if (!commit) {
                customData = beforeData;
            } else {
                upgradeRevision++;
                clearContexts();
                committed = true;
            }
            resolved = true;
        }

        public void publish() {
            requireServer();
            if (!resolved) {
                throw new IllegalStateException("Unresolved upgrade startup lease");
            }
            if (committed && !published) {
                published = true;
                setChanged();
                withdrawAll();
                rebuildContexts();
                refreshBinding();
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
    protected void afterAttach() {
        if (level instanceof ServerLevel) {
            refreshBinding();
        }
    }

    @Override
    protected void beforeDetach(DetachReason reason) {
        if (level instanceof ServerLevel) {
            requireServer();
            invalidateOwnerBindingRevisions();
            withdrawAll();
            clearContexts();
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.mmcece.upgrade_bus_" + tier.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return player.isSpectator() || !schemaSupported() ? null : new UpgradeBusMenu(id, inventory, this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (!schemaSupported()) {
            tag.merge(unsupportedData.copy());
            return;
        }
        var data = new CompoundTag();
        data.putInt("schema", DATA_SCHEMA);
        data.put("inventory", inventory.save(registries));
        data.putLong("upgrade_revision", upgradeRevision);
        data.putLong("binding_revision", bindingRevision);
        data.put("bindings", UpgradeBusBinding.write(bindings.values()));
        if (!customData.isEmpty()) {
            data.put("custom_data", customData.save());
        }
        tag.put(DATA_KEY, data);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        beforeInventoryChangeForLoad();
        invalidateOwnerBindingRevisions();
        boolean live = level instanceof ServerLevel server && liveBus(server);
        long previousRevision = upgradeRevision;
        long previousBindingRevision = bindingRevision;
        super.loadAdditional(tag, registries);
        withdrawAll();
        unsupportedData = null;
        bindings.clear();
        clearContexts();
        customData = UpgradeBusDataHandlers.State.empty();
        upgradeRevision = 0;
        bindingRevision = 0;
        definitionsEpoch = -1;
        lastBindingCheck = Long.MIN_VALUE;
        loading = true;
        try {
            if (!tag.contains(DATA_KEY)) {
                if (tag.contains("inventory") || tag.contains("upgrade_revision") || tag.contains("bound_factory") || tag.contains("bound_machine") || tag.contains(UpgradeBusDataHandlers.NBT_KEY)) {
                    throw new IllegalArgumentException("Unsupported unpublished upgrade bus format");
                }
                inventory.restore(registries, null);
            } else {
                if (!tag.contains(DATA_KEY, Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException("Upgrade bus data must be a compound");
                }
                var data = tag.getCompound(DATA_KEY);
                if (!Set.of("schema", "inventory", "upgrade_revision", "binding_revision", "bindings", "custom_data")
                        .containsAll(data.getAllKeys()) || !data.contains("schema", Tag.TAG_INT) || data.getInt("schema") != DATA_SCHEMA || !data.contains("inventory", Tag.TAG_COMPOUND) || !data.contains("upgrade_revision", Tag.TAG_LONG) || data.getLong("upgrade_revision") < 0 || !data.contains("binding_revision", Tag.TAG_LONG) || data.getLong("binding_revision") < 0 || !(data.get("bindings") instanceof ListTag savedBindings) || data.contains("custom_data") && !data.contains("custom_data", Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException("Invalid upgrade bus header");
                }
                var restoredBindings = UpgradeBusBinding.read(savedBindings);
                var restoredData = data.contains("custom_data") ? UpgradeBusDataHandlers.State
                        .load(data.getCompound("custom_data")) : UpgradeBusDataHandlers.State.empty();
                inventory.restore(registries, data.getCompound("inventory"));
                bindings.putAll(restoredBindings);
                customData = restoredData;
                upgradeRevision = data.getLong("upgrade_revision");
                bindingRevision = data.getLong("binding_revision");
            }
        } catch (RuntimeException invalid) {
            unsupportedData = new CompoundTag();
            for (String key : List.of(
                    DATA_KEY,
                    "inventory",
                    "upgrade_revision",
                    "bound_factory",
                    "bound_machine",
                    UpgradeBusDataHandlers.NBT_KEY)) {
                if (tag.contains(key)) {
                    unsupportedData.put(key, tag.get(key).copy());
                }
            }
            bindings.clear();
            clearContexts();
        } finally {
            loading = false;
        }
        if (schemaSupported()) {
            if (live) {
                upgradeRevision = advanceRestoredRevision(previousRevision, upgradeRevision);
                bindingRevision = advanceRestoredRevision(previousBindingRevision, bindingRevision);
                setChanged();
            }
            rebuildContexts();
        }
        if (level instanceof ServerLevel) {
            refreshBinding();
        }
    }

    private static long advanceRestoredRevision(long previous, long restored) {
        long latest = Math.max(previous, restored);

        return latest == Long.MAX_VALUE ? latest : latest + 1;
    }

    private void beforeInventoryChangeForLoad() {
        requireMutationThread();
        if (lifecycleNotification || rebuildingCatalog || inventory.isInTransaction() || UpgradeLifecyclePublisher.isDispatchingAny() || level instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
            throw new IllegalStateException("Upgrade bus load during an active transaction or callback");
        }
    }
}
