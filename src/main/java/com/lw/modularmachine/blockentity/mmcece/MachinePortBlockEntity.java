package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.appearance.MachineColorState;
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
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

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
    private final ResourcePortComponent resources;
    private final MachineColorState colorState;

    @Override
    public void serverTick() {
        if (level instanceof ServerLevel server) {
            resources.autoTransfer().tick(server, this);
        }
    }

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

    public MachinePortBlockEntity(BlockPos pos, BlockState state) {
        this(pos, state, ResourcePortComponent::new);
    }

    MachinePortBlockEntity(BlockPos pos, BlockState state, BiFunction<MachinePortBlockEntity, BlockState, ResourcePortComponent> factory) {
        super(MachineRegistries.PORT_ENTITY.get(), pos, state, ClientSync.FULL);
        resources = factory.apply(this, state);
        colorState = addComponent(new MachineColorState(this, resources::notifyResourceChange));
        addComponent(resources);
        addComponent(resources.storage());
    }

    /** Ordinary item menus receive the server's actual and writable slot counts. */
    @Override
    public void openMenu(ServerPlayer player) {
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
        if (player.isSpectator() || !resources.schemaSupported()) {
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
