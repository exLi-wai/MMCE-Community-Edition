package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.component.HatchAutoTransfer;
import com.lw.modularmachine.machine.component.HatchCardConfiguration;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.machine.component.RemovalDrops;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuHost;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;

public final class MachineHatchBlockEntity extends MMBaseBlockEntity implements HatchMenuHost, ResourceHatchHost.Ordinary, ServerTicking {

    private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

    @Override
    public HatchInputGroup inputGroup() {
        return inputGroup;
    }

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
    private boolean removalClaimed;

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

    /** Only called by a real block replacement, never by a chunk or component detach. */
    public void dropContents(Consumer<ItemStack> spawn) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        ServerThreadGuard.require(server, "Hatch removal");
        if (removalClaimed || isRemoved() || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this) {
            return;
        }
        removalClaimed = true;
        var participants = components(RemovalDrops.class).filter(RemovalDrops::claimRemoval).toList();
        if (!participants.isEmpty()) {
            finishRemoval(server.getServer(), participants, spawn);
        }
    }

    private static void finishRemoval(MinecraftServer server, List<RemovalDrops> participants, Consumer<ItemStack> spawn) {
        // A second lease may still be active when the first resolves. Recheck the sealed
        // components after each wakeup, never the block now occupying this position.
        for (var participant : participants) {
            if (participant.deferRemoval(() -> server.tell(new TickTask(server.getTickCount(),
                    () -> finishRemoval(server, participants, spawn))))) {
                return;
            }
        }
        var drops = new ArrayList<ItemStack>();
        for (var participant : participants) {
            participant.collectRemovalDrops(drops);
        }
        drops.forEach(spawn);
    }

    public int comparatorSignal() {
        int signal = 0;
        for (var channel : channels) {
            signal = Math.max(signal, channel.resources().comparatorSignal());
        }
        return signal;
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
        for (var spec : definition.channels()) {
            var component = factory == null ? new ResourceHatchComponent(this, spec) : factory.apply(this, state);
            index.put(spec.id(), addComponent(component));
            addComponent(component.storage());
        }
        byId = Collections.unmodifiableMap(index);
        channels = List.copyOf(index.values());
        if (definition.hasSingleChannel()) {
            addComponent(new HatchCardConfiguration(this));
        }
        transfers = new HatchAutoTransfer.Schedule(channels);
    }

    @Override
    protected void onColorChanged() {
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
        return new MachineResourceMenu(id, inventory, this);
    }
}
