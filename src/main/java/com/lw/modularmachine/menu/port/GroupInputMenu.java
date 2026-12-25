package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.network.port.GroupInputPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.UUID;

/** Server-owned group configuration; editing never moves inventory contents. */
public final class GroupInputMenu extends PlayerInventoryMenu implements AuxiliaryMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "group_input");
    public static final int OPEN_BUTTON = 100;

    private record Target(PortMenuHost port, String id) {}

    private final PortMenuHost port;
    private final String channelId;
    private final UUID session = UUID.randomUUID();
    private GroupInputPayloads.Status status;
    private GroupInputPayloads.Status lastSent;

    public GroupInputMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, requirePort(inventory, data));
    }

    private static Target requirePort(Inventory inventory, FriendlyByteBuf data) {
        var port = MenuBlockEntities.read(inventory, data, PortMenuHost.class, "groupable input port");
        String id = port.portChannels().size() == 1 ? port.resources().id() : data.readUtf(64);
        if (port.portChannel(id).isPresent() && port.resources(id).configuration().canGroupInput()) {
            return new Target(port, id);
        }
        throw new IllegalStateException("Missing groupable input port while opening menu");
    }

    public GroupInputMenu(int id, Inventory inventory, PortMenuHost port) {
        this(id, inventory, new Target(port, port.resources().id()));
    }

    private GroupInputMenu(int id, Inventory inventory, Target target) {
        super(MachineRegistries.GROUP_INPUT_MENU.get(), id, inventory, 84);
        this.port = target.port();
        this.channelId = target.id();
    }

    public static boolean open(Player player, PortMenuHost port, int button) {
        return port.portChannels().size() == 1 && open(player, port, port.resources().id(), button);
    }

    public static boolean open(Player player, PortMenuHost port, String channelId, int button) {
        if (button != OPEN_BUTTON || player.isSpectator() || !port.menuValid(player, channelId) || !port.resources(channelId).configuration().canGroupInput()) {
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inventory, viewer) -> new GroupInputMenu(id, inventory, new Target(port, channelId)),
                            Component.translatable("menu.mmcece.group.title")),
                    buffer -> {
                        buffer.writeBlockPos(port.getBlockPos());
                        if (port.portChannels().size() > 1) {
                            buffer.writeUtf(channelId, 64);
                        }
                    });
        }

        return true;
    }

    public PortMenuHost port() {
        return port;
    }

    @Override
    public ResourceLocation templateId() {
        // The source block's own template describes its port, not this secondary window.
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
        if (value.containerId() == containerId && value.position().equals(port.getBlockPos()) && (status == null || status.session().equals(value.session()) && value.revision() >= status.revision())) {
            status = value;
        }
    }

    public void requestGroup(int group) {
        if (status != null && status.editable()) {
            PacketDistributor.sendToServer(
                    new GroupInputPayloads.Action(containerId, port.getBlockPos(), status.session(), status.revision(), group));
        }
    }

    public void apply(ServerPlayer player, GroupInputPayloads.Action action) {
        if (player.containerMenu == this && action.containerId() == containerId && action.position().equals(port.getBlockPos()) && action.session().equals(session) && canEdit(player)) {
            port.resources(channelId).configuration().configureInputGroup(action.group(), action.revision());
        }
        lastSent = null;
        broadcastChanges();
    }

    private boolean canEdit(Player player) {
        return port.resources(channelId).configuration().canGroupInput() && port.mayConfigure(player, channelId);
    }

    @Override
    public boolean stillValid(Player player) {
        return port.resources(channelId).configuration().canGroupInput() && port.menuValid(player, channelId);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer serverPlayer && stillValid(viewer)) {
            var settings = port.resources(channelId).configuration();
            var current = new GroupInputPayloads.Status(
                    containerId,
                    port.getBlockPos(),
                    session,
                    settings.groupRevision(),
                    settings.inputGroup(),
                    settings.preferredInputGroup(),
                    canEdit(viewer));
            if (!current.equals(lastSent)) {
                lastSent = current;
                PacketDistributor.sendToPlayer(serverPlayer, current);
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (button != 0 || !stillValid(player)) {
            return false;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            port.openMenu(serverPlayer);
        }

        return true;
    }
}
