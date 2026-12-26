package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.component.HatchAutoTransfer;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuHost;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.MachineNetwork;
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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

public final class MachineHatchBlockEntity extends MMBaseBlockEntity implements HatchMenuHost, MachineColorable, ServerTicking {

    /**
     * The private constructor keeps live inventory access inside this menu
     * provider.
     */
    public static final class ItemMenuAccess {

        private ItemMenuAccess() {}
    }

    private static final ItemMenuAccess ITEM_MENU_ACCESS = new ItemMenuAccess();
    private final HatchDefinition definition;
    private final List<HatchChannel> channels;
    private final Map<String, HatchChannel> byId;
    private final HatchAutoTransfer.Schedule transfers;
    private final MachineColorState colorState;

    @Override
    public void serverTick() {
        if (level instanceof ServerLevel server) {
            transfers.tick(server);
        }
    }

    @Override
    public ResourceHatchComponent resources() {
        return resources(definition.singleChannel().id());
    }

    public HatchDefinition definition() {
        return definition;
    }

    @Override
    public List<HatchChannel> hatchChannels() {
        return channels;
    }

    @Override
    public Optional<HatchChannel> hatchChannel(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public List<ResourceHatchComponent> supported(ResourceType type) {
        return channels.stream().filter(channel -> channel.kind().resource() == type)
                .map(HatchChannel::resources).filter(ResourceHatchComponent::schemaSupported).toList();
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

    public MachineHatchBlockEntity(BlockPos pos, BlockState state) {
        this(MachineRegistries.HATCH_ENTITY.get(), pos, state, ((HatchBlock) state.getBlock()).hatchDefinition());
    }

    MachineHatchBlockEntity(BlockPos pos, BlockState state, BiFunction<MachineHatchBlockEntity, BlockState, ResourceHatchComponent> factory) {
        this(MachineRegistries.HATCH_ENTITY.get(), pos, state, ((HatchBlock) state.getBlock()).hatchDefinition(), factory);
    }

    public MachineHatchBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, HatchDefinition definition) {
        this(type, pos, state, definition, null);
    }

    private MachineHatchBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, HatchDefinition definition, BiFunction<MachineHatchBlockEntity, BlockState, ResourceHatchComponent> factory) {
        super(type, pos, state, definition.hasSingleChannel() ? ClientSync.FULL : ClientSync.VISUAL);
        this.definition = definition;
        var index = new LinkedHashMap<String, HatchChannel>();
        colorState = addComponent(new MachineColorState(this, this::notifyChannels));
        for (var spec : definition.channels()) {
            var component = factory == null ? new ResourceHatchComponent(this, spec) : factory.apply(this, state);
            index.put(spec.id(), addComponent(component));
            addComponent(component.storage());
        }
        byId = Collections.unmodifiableMap(index);
        channels = List.copyOf(index.values());
        transfers = new HatchAutoTransfer.Schedule(channels);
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
            var slots = HatchItemSlots.tryCapture(this);
            if (slots.isEmpty()) {
                player.displayClientMessage(Component.translatable("message.mmcece.hatch.too_many_slots"), true);
                return;
            }
            player.openMenu(this, buffer -> MachineHatchMenu.writeCombined(buffer, this, slots.get()));
            return;
        }
        var resources = resources();
        if (resources.kind().resource() == ResourceType.ITEM) {
            player.openMenu(this, buffer -> {
                buffer.writeVarInt(MachineHatchMenu.OPEN_VERSION);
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
            return MachineHatchMenu.combined(id, inventory, this, ITEM_MENU_ACCESS);
        }
        var resources = resources();
        if (!resources.schemaSupported()) {
            return null;
        }
        if (resources.kind().resource() == ResourceType.ITEM) {
            return new MachineHatchMenu(id, inventory, this, resources.menuInventory(ITEM_MENU_ACCESS));
        }
        if (player instanceof ServerPlayer serverPlayer) {
            MachineNetwork.sendToPlayer(serverPlayer, MachinePayloads.RESOURCE_STATUS_TYPE, MachinePayloads.resourceStatus(this));
        }
        return new MachineResourceMenu(id, inventory, this);
    }
}
