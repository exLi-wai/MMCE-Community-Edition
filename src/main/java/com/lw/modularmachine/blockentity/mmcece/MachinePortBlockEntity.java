package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.PortBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.component.PortAutoTransfer;
import com.lw.modularmachine.machine.component.PortChannel;
import com.lw.modularmachine.machine.component.PortDefinition;
import com.lw.modularmachine.machine.component.ResourcePortComponent;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.MachineResourceMenu;
import com.lw.modularmachine.menu.port.PortMenuHost;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

public final class MachinePortBlockEntity extends MMBaseBlockEntity implements PortMenuHost, MachineColorable, ServerTicking {

    /**
     * The private constructor keeps live inventory access inside this menu
     * provider.
     */
    public static final class ItemMenuAccess {

        private ItemMenuAccess() {}
    }

    private static final ItemMenuAccess ITEM_MENU_ACCESS = new ItemMenuAccess();
    private final PortDefinition definition;
    private final List<PortChannel> channels;
    private final Map<String, PortChannel> byId;
    private final PortAutoTransfer.Schedule transfers;
    private final MachineColorState colorState;

    @Override
    public void serverTick() {
        if (level instanceof ServerLevel server) {
            transfers.tick(server);
        }
    }

    @Override
    public ResourcePortComponent resources() {
        return resources(definition.singleChannel().id());
    }

    public PortDefinition definition() {
        return definition;
    }

    @Override
    public List<PortChannel> portChannels() {
        return channels;
    }

    @Override
    public Optional<PortChannel> portChannel(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public List<ResourcePortComponent> supported(ResourceType type) {
        return channels.stream().filter(channel -> channel.kind().resource() == type)
                .map(PortChannel::resources).filter(ResourcePortComponent::schemaSupported).toList();
    }

    public int comparatorSignal() {
        int signal = 0;
        for (var channel : channels) {
            signal = Math.max(signal, channel.resources().comparatorSignal());
        }
        return signal;
    }

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public Component getDisplayName() {
        return getBlockState().getBlock().getName();
    }

    public MachinePortBlockEntity(BlockPos pos, BlockState state) {
        this(MachineRegistries.PORT_ENTITY.get(), pos, state, ((PortBlock) state.getBlock()).portDefinition());
    }

    MachinePortBlockEntity(BlockPos pos, BlockState state, BiFunction<MachinePortBlockEntity, BlockState, ResourcePortComponent> factory) {
        this(MachineRegistries.PORT_ENTITY.get(), pos, state, ((PortBlock) state.getBlock()).portDefinition(), factory);
    }

    public MachinePortBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, PortDefinition definition) {
        this(type, pos, state, definition, null);
    }

    private MachinePortBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, PortDefinition definition, BiFunction<MachinePortBlockEntity, BlockState, ResourcePortComponent> factory) {
        super(type, pos, state, definition.hasSingleChannel() ? ClientSync.FULL : ClientSync.VISUAL);
        this.definition = definition;
        var index = new LinkedHashMap<String, PortChannel>();
        colorState = addComponent(new MachineColorState(this, this::notifyChannels));
        for (var spec : definition.channels()) {
            var component = factory == null ? new ResourcePortComponent(this, spec) : factory.apply(this, state);
            index.put(spec.id(), addComponent(component));
            addComponent(component.storage());
        }
        byId = Collections.unmodifiableMap(index);
        channels = List.copyOf(index.values());
        transfers = new PortAutoTransfer.Schedule(channels);
    }

    private void notifyChannels() {
        for (var channel : channels) {
            channel.resources().notifyResourceChange();
        }
    }

    /** Ordinary item menus receive the server's actual and writable slot counts. */
    @Override
    public void openMenu(ServerPlayer player) {
        if (!definition.hasSingleChannel()) {
            player.openMenu(this, buffer -> MachinePortMenu.writeCombined(buffer, this));
            return;
        }
        var resources = resources();
        if (resources.kind().resource() == ResourceType.ITEM) {
            player.openMenu(this, buffer -> {
                buffer.writeVarInt(MachinePortMenu.OPEN_VERSION);
                buffer.writeBlockPos(worldPosition);
                buffer.writeVarInt(resources.inventory().getSlots());
                buffer.writeVarInt(resources.inventory().writableSlots());
            });
        } else {
            player.openMenu(this, worldPosition);
        }
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        if (player.isSpectator()) {
            return null;
        }
        if (!definition.hasSingleChannel()) {
            return MachinePortMenu.combined(id, inventory, this, ITEM_MENU_ACCESS);
        }
        var resources = resources();
        if (!resources.schemaSupported()) {
            return null;
        }
        if (resources.kind().resource() == ResourceType.ITEM) {
            return new MachinePortMenu(id, inventory, this, resources.menuInventory(ITEM_MENU_ACCESS));
        }
        if (player instanceof ServerPlayer serverPlayer) {
            PacketDistributor.sendToPlayer(serverPlayer, MachinePayloads.resourceStatus(this));
        }
        return new MachineResourceMenu(id, inventory, this);
    }
}
