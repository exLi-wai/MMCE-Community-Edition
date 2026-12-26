package com.lw.modularmachine.menu.hatch;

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

    private record Target(HatchMenuHost hatch, String id) {}

    private final HatchMenuHost hatch;
    private final String channelId;
    private final UUID session = UUID.randomUUID();
    private GroupInputPayloads.Status status;
    private GroupInputPayloads.Status lastSent;

    public GroupInputMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, requireHatch(inventory, data));
    }

    private static Target requireHatch(Inventory inventory, FriendlyByteBuf data) {
        var hatch = MenuBlockEntities.read(inventory, data, HatchMenuHost.class, "groupable input port");
        String id = hatch.hatchChannels().size() == 1 ? hatch.resources().id() : data.readUtf(64);
        if (hatch.hatchChannel(id).isPresent() && hatch.resources(id).configuration().canGroupInput()) {
            return new Target(hatch, id);
        }
        throw new IllegalStateException("Missing groupable input port while opening menu");
    }

    public GroupInputMenu(int id, Inventory inventory, HatchMenuHost hatch) {
        this(id, inventory, new Target(hatch, hatch.resources().id()));
    }

    private GroupInputMenu(int id, Inventory inventory, Target target) {
        super(MachineRegistries.GROUP_INPUT_MENU.get(), id, inventory, 84);
        this.hatch = target.hatch();
        this.channelId = target.id();
    }

    public static boolean open(Player player, HatchMenuHost hatch, int button) {
        return hatch.hatchChannels().size() == 1 && open(player, hatch, hatch.resources().id(), button);
    }

    public static boolean open(Player player, HatchMenuHost hatch, String channelId, int button) {
        if (button != OPEN_BUTTON || player.isSpectator() || !hatch.menuValid(player, channelId) || !hatch.resources(channelId).configuration().canGroupInput()) {
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inventory, viewer) -> new GroupInputMenu(id, inventory, new Target(hatch, channelId)),
                            Component.translatable("menu.mmcece.group.title")),
                    buffer -> {
                        buffer.writeBlockPos(hatch.getBlockPos());
                        if (hatch.hatchChannels().size() > 1) {
                            buffer.writeUtf(channelId, 64);
                        }
                    });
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
        if (player.containerMenu == this && action.containerId() == containerId && action.position().equals(hatch.getBlockPos()) && action.session().equals(session) && canEdit(player)) {
            hatch.resources(channelId).configuration().configureInputGroup(action.group(), action.revision());
        }
        lastSent = null;
        broadcastChanges();
    }

    private boolean canEdit(Player player) {
        return hatch.resources(channelId).configuration().canGroupInput() && hatch.mayConfigure(player, channelId);
    }

    @Override
    public boolean stillValid(Player player) {
        return hatch.resources(channelId).configuration().canGroupInput() && hatch.menuValid(player, channelId);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer serverPlayer && stillValid(viewer)) {
            var settings = hatch.resources(channelId).configuration();
            var current = new GroupInputPayloads.Status(
                    containerId,
                    hatch.getBlockPos(),
                    session,
                    settings.groupRevision(),
                    settings.inputGroup(),
                    settings.preferredInputGroup(),
                    canEdit(viewer));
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
