package com.lw.modularmachine.blockentity.astralsorcery;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.registries.DeferredHolder;

import com.mojang.serialization.Codec;
import hellfirepvp.astralsorcery.common.lib.StarlightNetworkNodesAS;
import hellfirepvp.astralsorcery.common.starlight.api.provider.TransmissionNodeProvider;
import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionPacket;
import hellfirepvp.astralsorcery.common.tile.base.TileEntityNetwork;
import hellfirepvp.astralsorcery.common.tile.network.ForwardingStarlightReceiverNode;
import hellfirepvp.astralsorcery.common.util.data.TileRegistryObject;

public final class StarlightInputHatch extends TileEntityNetwork<ForwardingStarlightReceiverNode, TileEntityNetwork.Data> implements MachineColorable, ServerTicking, StarlightComponent.Host, ForwardingStarlightReceiverNode.ReceiverTile {

    private final MachineColorState colorState = new MachineColorState(this);
    private final StarlightComponent starlight;

    public StarlightInputHatch(BlockPos position, BlockState state) {
        super(new TileRegistryObject<>(MachineRegistries.STARLIGHT_INPUT.entityHolder()), position, state);
        starlight = new StarlightComponent(this, state, true, () -> setChanged(false));
    }

    @Override
    public StarlightComponent keyedHatch() {
        return starlight;
    }

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public void serverTick() {
        starlight.tick(super::serverTick);
    }

    @Override
    protected final Data newTileData() {
        return new StarlightComponent.InitialData();
    }

    @Override
    public final Codec<Data> dataCodec() {
        return Data.CODEC;
    }

    @Override
    public void setRemoved() {
        starlight.detach();
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        starlight.detach();
        super.onChunkUnloaded();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        colorState.save(tag);
        starlight.save(tag, registries);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        starlight.loadFromHost(tag, registries, () -> {
            super.loadAdditional(tag, registries);
            colorState.restore(tag);
        });
    }

    @Override
    public final CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = super.getUpdateTag(registries);
        colorState.save(tag);
        return tag;
    }

    @Override
    public final void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.handleUpdateTag(tag, registries);
        colorState.restore(tag);
    }

    @Override
    public DeferredHolder<TransmissionNodeProvider<?>, ? extends TransmissionNodeProvider<ForwardingStarlightReceiverNode>> getNodeProvider() {
        return StarlightNetworkNodesAS.FORWARDING_RECEIVER_NODE;
    }

    @Override
    public void receiveStarlight(ServerLevel level, StarlightTransmissionPacket packet) {
        starlight.receive(packet);
    }
}
