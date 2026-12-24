package com.lw.modularmachine.blockentity.appliedthaumaturge;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.blockentity.thaumaturge.EssentiaComponent;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import appeng.api.config.Actionable;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.MEStorage;
import appeng.api.util.AECableType;
import com.leclowndu93150.thaumaturge.api.aspect.IAspect;
import com.traverse.appliedthaumaturge.me.key.EssentiaKey;

import java.util.EnumSet;
import java.util.List;
import java.util.function.ObjLongConsumer;

public final class MeEssentiaHatch extends MMBaseBlockEntity implements MachineColorable, ServerTicking, EssentiaComponent.Host, IInWorldGridNodeHost, IActionHost {

    private final EssentiaComponent essentia;
    private final EssentiaComponent.Transfers transfers;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public EssentiaComponent essentia() {
        return essentia;
    }

    private static final int POLL_INTERVAL = 20;
    private static final IGridNodeListener<MeEssentiaHatch> NODE_LISTENER = new IGridNodeListener<>() {

        @Override
        public void onSaveChanges(MeEssentiaHatch hatch, IGridNode node) {
            hatch.setChanged();
        }

        @Override
        public void onStateChanged(MeEssentiaHatch hatch, IGridNode node, State state) {
            hatch.networkChanged();
        }

        @Override
        public void onGridChanged(MeEssentiaHatch hatch, IGridNode node) {
            hatch.networkChanged();
        }
    };
    private final boolean direct;
    private final IActionSource source = IActionSource.ofMachine(this);
    private IManagedGridNode node;
    private CompoundTag retainedNode = new CompoundTag();
    private MEStorage refundTarget;
    private long compensationReserved;
    private long lifecycle;
    private int outputCursor;

    public MeEssentiaHatch(BlockPos position, BlockState state) {
        super(MachineRegistries.ME_ESSENTIA_ENTITY.get(), position, state, ClientSync.VISUAL);
        transfers = new EssentiaComponent.Transfers(
                this,
                !state.is(MachineRegistries.ME_ESSENTIA_OUTPUT.get()),
                EssentiaComponent.CAPACITY,
                POLL_INTERVAL);
        essentia = addComponent(transfers.component());
        direct = state.is(MachineRegistries.ME_ESSENTIA_STOCK.get());
    }

    @Override
    protected void afterAttach() {
        if (level instanceof ServerLevel) {
            long expected = ++lifecycle;
            GridHelper.onFirstTick(this, ignored -> {
                if (expected == lifecycle && essentia.live() && node == null) {
                    node = GridHelper.createManagedNode(this, NODE_LISTENER).setTagName("node").setInWorldNode(true)
                            .setFlags(GridFlags.REQUIRE_CHANNEL).setExposedOnSides(EnumSet.allOf(Direction.class))
                            .setIdlePowerUsage(1).setVisualRepresentation(getBlockState().getBlock());
                    node.loadFromNBT(retainedNode);
                    node.create(level, worldPosition);
                    networkChanged();
                }
            });
        }
    }

    @Override
    protected void beforeDetach(DetachReason reason) {
        closeNode();
    }

    private void closeNode() {
        lifecycle++;
        networkChanged();
        if (node != null) {
            retainedNode = new CompoundTag();
            node.saveToNBT(retainedNode);
            node.destroy();
            node = null;
        }
        refundTarget = null;
    }

    private void networkChanged() {
        essentia.invalidateRequestProofs();
        if (direct) {
            // The same MEStorage may return after a disconnect or grid round trip.
            // End all old physical witnesses even if its eventual balance is equal.
            essentia.invalidateStockProofs();
        }
    }

    @Override
    public IGridNode getGridNode(Direction side) {
        return essentia.live() && node != null ? node.getNode() : null;
    }

    @Override
    public AECableType getCableConnectionType(Direction side) {
        return AECableType.SMART;
    }

    @Override
    public IGridNode getActionableNode() {
        return getGridNode(null);
    }

    private MEStorage inventory() {
        var grid = essentia.live() && node != null && node.isActive() ? node.getGrid() : null;
        return grid == null ? null : grid.getStorageService().getInventory();
    }

    @Override
    public boolean visitStoredAspects(ObjLongConsumer<Holder<IAspect>> visitor) {
        if (!direct) {
            return essentia.visitStoredAspects(visitor);
        }
        if (!essentia.mutable() || compensationReserved != 0 || node == null || !node.isActive() || node.getGrid() == null) {
            return false;
        }
        var contents = node.getGrid().getStorageService().getCachedInventory();
        // Look up only registered essentia keys, independently of the number of item
        // variants on the network.
        level.registryAccess().registryOrThrow(IAspect.REGISTRY_KEY).holders().forEach(aspect -> {
            long amount = contents.get(EssentiaKey.of(aspect));
            if (amount > 0) {
                visitor.accept(aspect, amount);
            }
        });
        return true;
    }

    @Override
    public Object resourceAddress() {
        return direct ? inventory() : essentia.resourceAddress();
    }

    @Override
    public long available(ResourceLocation id) {
        if (!direct) {
            return essentia.available(id);
        }
        var inventory = inventory();
        var key = essentia.live() ? toKey(id) : null;
        long space = totalAvailable();
        return essentia.transferring() || inventory == null || key == null || space <= 0 ? 0 : Math
                .clamp(inventory.extract(key, space, Actionable.SIMULATE, source), 0, space);
    }

    @Override
    public long totalAvailable() {
        if (!direct) {
            return Long.MAX_VALUE;
        }
        return essentia.localTotal() > 0 && refundTarget != inventory() ? 0 : essentia.localSpace() - compensationReserved;
    }

    @Override
    public boolean watchInput(ReplenishmentProof proof) {
        essentia.watchInput(proof);
        // Direct storage needs live amount reads as well as node-lifecycle fencing.
        return !direct;
    }

    @Override
    public void recoverContents() {
        if (compensationReserved == 0) {
            EssentiaComponent.Host.super.recoverContents();
            refundTarget = null;
        }
    }

    @Override
    public boolean transferPhial(ItemStack held, Player player, InteractionHand hand) {
        return !direct && compensationReserved == 0 && EssentiaComponent.Host.super.transferPhial(held, player, hand);
    }

    @Override
    public boolean hasRequestSource() {
        return !direct && inventory() != null;
    }

    @Override
    public boolean observedRequestSource(ReplenishmentProof proof) {
        // The outstanding request already watches this hatch's node and lifecycle.
        return hasRequestSource();
    }

    @Override
    public long requestSupply(ResourceLocation id, long maximum) {
        var inventory = essentia.input && !direct && essentia.mutable() ? inventory() : null;
        var key = inventory == null ? null : toKey(id);
        return key == null ? 0 : Math.clamp(inventory.extract(key, maximum, Actionable.SIMULATE, source), 0, maximum);
    }

    @Override
    public long request(ResourceLocation key, long additional, ReplenishmentProof publisher) {
        return direct || inventory() == null ? 0 : essentia.request(key, additional, publisher);
    }

    @Override
    public RecipeResourceParticipant acquire(ResourceLocation id, long delta) {
        if (!direct) {
            return transfers.reserve(id, delta);
        }
        var inventory = inventory();
        var key = essentia.live() ? toKey(id) : null;
        long needed = -delta;
        if (!essentia.mutable() || inventory == null || key == null || delta >= 0 || needed > totalAvailable() || essentia.localTotal() != 0 && refundTarget != inventory) {
            throw new IllegalStateException("ME essentia inventory cannot reserve this payment");
        }
        transfers.withNetworkTransfer(() -> {
            long extracted = inventory.extract(key, needed, Actionable.MODULATE, source);
            if (extracted != needed) {
                if (extracted > 0) {
                    refund(inventory, key, id, extracted);
                }
                throw new IllegalStateException("ME essentia extraction did not match the reservation");
            }
            compensationReserved += extracted;
        });
        return commit -> {
            try {
                if (!commit) {
                    transfers.withNetworkTransfer(() -> refund(inventory, key, id, needed));
                }
            } finally {
                compensationReserved -= needed;
            }
        };
    }

    private void refund(MEStorage inventory, EssentiaKey key, ResourceLocation id, long amount) {
        long remainder = amount;
        try {
            if (inventory() == inventory) {
                remainder -= Math.clamp(inventory.insert(key, amount, Actionable.MODULATE, source), 0, amount);
            }
        } finally {
            if (remainder > 0) {
                transfers.retainRefund(id, remainder);
                refundTarget = inventory;
                setChanged();
            }
        }
    }

    @Override
    public void serverTick() {
        if (!essentia.mutable() || compensationReserved != 0 || Math.floorMod(level.getGameTime() + worldPosition.asLong(), POLL_INTERVAL) != 0) {
            return;
        }
        var inventory = inventory();
        if (inventory == null || direct && refundTarget != inventory) {
            return;
        }
        boolean extracting = essentia.input && !direct;
        var id = extracting ? essentia.requested() : nextOutputKey(essentia.localKeys());
        if (id == null) {
            return;
        }
        long maximum = Math.min(256, extracting ? essentia.deficit(id) : essentia.localAmount(id));
        var key = toKey(id);
        if (key != null && maximum > 0) {
            long moved = transfers.exchange(
                    id,
                    maximum,
                    extracting,
                    () -> extracting ? inventory.extract(key, maximum, Actionable.MODULATE, source) : inventory
                            .insert(key, maximum, Actionable.MODULATE, source));
            if (moved > 0 && direct && essentia.localTotal() == 0) {
                refundTarget = null;
            }
        }
        if (extracting) {
            essentia.rotateDemand(id);
        }
    }

    private ResourceLocation nextOutputKey(List<ResourceLocation> keys) {
        return keys.isEmpty() ? null : keys.get(Math.floorMod(outputCursor++, keys.size()));
    }

    private EssentiaKey toKey(ResourceLocation id) {
        var aspect = essentia.aspect(id);
        return aspect == null ? null : EssentiaKey.of(aspect);
    }

    @Override
    public void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        var savedNode = node == null ? retainedNode.copy() : new CompoundTag();
        if (node != null) {
            node.saveToNBT(savedNode);
        }
        tag.put("network", savedNode);
    }

    @Override
    public void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (level instanceof ServerLevel && (node != null || compensationReserved != 0)) {
            throw new IllegalStateException("Cannot replace a live ME essentia node");
        }
        super.loadAdditional(tag, registries);
        retainedNode = tag.getCompound("network").copy();
    }
}
