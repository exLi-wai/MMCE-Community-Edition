package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

/** Server-owned group configuration; editing never moves inventory contents. */
public final class GroupInputMenu extends PlayerInventoryMenu implements AuxiliaryMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "group_input");
    public static final int OPEN_BUTTON = 100;

    private final HatchMenuHost hatch;
    private final HatchInputGroup settings;
    private final UUID session = UUID.randomUUID();
    private GroupInputPayloads.Status status;
    private GroupInputPayloads.Status lastSent;

    public GroupInputMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, MenuBlockEntities.read(inventory, data, HatchMenuHost.class, "groupable input port"));
    }

    public GroupInputMenu(int id, Inventory inventory, HatchMenuHost hatch) {
        super(MachineRegistries.GROUP_INPUT_MENU.get(), id, inventory, 84);
        this.hatch = hatch;
        this.settings = hatch.inputGroup();
        if (!settings.canGroupInput()) {
            throw new IllegalStateException("Missing groupable input port while opening menu");
        }
    }

    public static boolean open(Player player, HatchMenuHost hatch, int button) {
        if (button != OPEN_BUTTON || !hatch.inputGroupMenuValid(player)) {
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inventory, viewer) -> new GroupInputMenu(id, inventory, hatch),
                            Component.translatable("menu.mmcece.group.title")),
                    buffer -> buffer.writeBlockPos(hatch.getBlockPos()));
        }

        return true;
    }

    public HatchMenuHost hatch() {
        return hatch;
    }

    @Override
    public ResourceLocation templateId() {
        // The source block's own template describes its hatch, not this secondary window.
        return DEFAULT_TEMPLATE;
    }

    @Override
    public SlotPlan slotPlan() {
        return PlayerInventorySlots.PLAYER_ONLY;
    }

    public GroupInputPayloads.Status status() {
        return status;
    }

    public void acceptStatus(GroupInputPayloads.Status value) {
        if (value.containerId() == containerId && value.position().equals(hatch.getBlockPos()) && (status == null || status.session().equals(value.session()) && value.revision() >= status.revision())) {
            status = value;
        }
    }

    public void requestGroup(int group) {
        if (status != null && status.editable()) {
            MachineNetwork.sendToServer(
                    GroupInputPayloads.ACTION,
                    new GroupInputPayloads.Action(containerId, hatch.getBlockPos(), status.session(), status.revision(), group));
        }
    }

    public void apply(ServerPlayer player, GroupInputPayloads.Action action) {
        if (player.containerMenu == this && action.containerId() == containerId && action.position().equals(hatch.getBlockPos()) && action.session().equals(session) && hatch.mayConfigureInputGroup(player)) {
            settings.configureInputGroup(action.group(), action.revision());
        }
        lastSent = null;
        broadcastChanges();
    }

    @Override
    public boolean stillValid(Player player) {
        return hatch.inputGroupMenuValid(player);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer serverPlayer && stillValid(viewer)) {
            var current = new GroupInputPayloads.Status(
                    containerId,
                    hatch.getBlockPos(),
                    session,
                    settings.revision(),
                    settings.number(),
                    settings.preferred(),
                    hatch.mayConfigureInputGroup(viewer));
            if (!current.equals(lastSent)) {
                lastSent = current;
                MachineNetwork.sendToPlayer(serverPlayer, GroupInputPayloads.STATUS, current);
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (button != 0 || !stillValid(player)) {
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            hatch.openMenu(serverPlayer);
        }

        return true;
    }
}
