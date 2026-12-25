package com.lw.modularmachine.integration.ae2;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;

import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageHelper;
import appeng.api.util.AECableType;

import java.util.function.Function;

/**
 * Internal node lifecycle and powered transfers; never exposes network stock as
 * recipe stock.
 */
final class Ae2Connection implements MachineNetworkPlatform.Connection, IInWorldGridNodeHost, IActionHost {

    private static final IGridNodeListener<Ae2Connection> LISTENER = new IGridNodeListener<>() {

        @Override
        public void onSaveChanges(Ae2Connection owner, IGridNode node) {
            owner.hatch.setChanged();
        }

        @Override
        public void onStateChanged(Ae2Connection owner, IGridNode node, State state) {
            owner.hatch.setChanged();
        }
    };
    private final NetworkHatchBlockEntity hatch;
    private final Function<ChemicalStackData, AEKey> chemicalKeys;
    private final IActionSource source = IActionSource.ofMachine(this);
    private final Ae2ConnectionNode gridNode;
    private boolean transferring;

    Ae2Connection(NetworkHatchBlockEntity hatch, Function<ChemicalStackData, AEKey> chemicalKeys) {
        this.hatch = hatch;
        gridNode = new Ae2ConnectionNode(hatch);
        this.chemicalKeys = chemicalKeys;
    }

    @Override
    public void onLoad() {
        if (!(hatch.getLevel() instanceof ServerLevel)) {
            return;
        }
        requireServerThread();
        gridNode.onLoad(this::current, () -> gridNode.configure(this, LISTENER), null);
    }

    @Override
    public void onChunkUnloaded() {
        destroy();
    }

    @Override
    public void destroy() {
        if (hatch.getLevel() instanceof ServerLevel) {
            requireServerThread();
        }
        gridNode.destroy();
    }

    @Override
    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        gridNode.load(tag, "Cannot replace a live network node");
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        gridNode.save(tag);
    }

    @Override
    public void setOwningPlayer(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            requireServerThread();
            gridNode.setOwningPlayer(serverPlayer);
        }
    }

    @Override
    public boolean active() {
        return current() && gridNode.managed() != null && gridNode.managed().isActive();
    }

    private boolean current() {
        if (!(hatch.getLevel() instanceof ServerLevel level)) {
            return false;
        }
        requireServerThread();

        return gridNode.loaded() && !hatch.isRemoved() && hatch.resources().schemaSupported() && level.hasChunkAt(hatch.getBlockPos()) && level.getBlockEntity(hatch.getBlockPos()) == hatch;
    }

    private void requireServerThread() {
        if (!(hatch.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            throw new IllegalStateException("Machine network access requires the server thread");
        }
    }

    @Override
    public IGridNode getGridNode(Direction side) {
        var node = gridNode.managed();
        return node == null || !current() ? null : node.getNode();
    }

    @Override
    public AECableType getCableConnectionType(Direction side) {
        return AECableType.SMART;
    }

    @Override
    public IGridNode getActionableNode() {
        return getGridNode(null);
    }

    @Override
    public long extractItem(ItemStack prototype, long maximum) {
        requireResource(ResourceType.ITEM);

        return transfer(prototype.isEmpty() ? null : AEItemKey.of(prototype), maximum, false);
    }

    @Override
    public long insertItem(ItemStack prototype, long maximum) {
        requireResource(ResourceType.ITEM);

        return transfer(prototype.isEmpty() ? null : AEItemKey.of(prototype), maximum, true);
    }

    @Override
    public long extractFluid(FluidStack prototype, long maximum) {
        requireResource(ResourceType.FLUID);

        return transfer(prototype.isEmpty() ? null : AEFluidKey.of(prototype), maximum, false);
    }

    @Override
    public long insertFluid(FluidStack prototype, long maximum) {
        requireResource(ResourceType.FLUID);

        return transfer(prototype.isEmpty() ? null : AEFluidKey.of(prototype), maximum, true);
    }

    @Override
    public long extractChemical(ChemicalStackData prototype, long maximum) {
        requireResource(ResourceType.CHEMICAL);

        return transfer(chemicalKey(prototype), maximum, false);
    }

    @Override
    public long insertChemical(ChemicalStackData prototype, long maximum) {
        requireResource(ResourceType.CHEMICAL);

        return transfer(chemicalKey(prototype), maximum, true);
    }

    private AEKey chemicalKey(ChemicalStackData prototype) {
        return chemicalKeys == null || prototype.isEmpty() ? null : chemicalKeys.apply(prototype);
    }

    private void requireResource(ResourceType resource) {
        requireServerThread();
        if (hatch.resources().kind().resource() != resource) {
            throw new IllegalArgumentException("Network port resource type mismatch");
        }
    }

    private long transfer(AEKey key, long maximum, boolean insert) {
        requireServerThread();
        if (key == null || maximum <= 0 || !active() || !hatch.networkTransferInProgress() || !insert && !hatch.resources().kind().isInput()) {
            return 0;
        }
        if (transferring) {
            throw new IllegalStateException("Reentrant machine network transfer");
        }
        var grid = gridNode.managed().getGrid();
        if (grid == null) {
            return 0;
        }
        var inventory = grid.getStorageService().getInventory();

        transferring = true;
        try {
            if (insert) {
                return StorageHelper.poweredInsert(grid.getEnergyService(), inventory, key, maximum, source);
            }

            return StorageHelper.poweredExtraction(grid.getEnergyService(), inventory, key, maximum, source);
        } finally {
            transferring = false;
        }
    }
}
