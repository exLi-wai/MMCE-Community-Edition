package com.lw.modularmachine.menu.network;

import com.lw.modularmachine.blockentity.ae2.NetworkPortBlockEntity;
import com.lw.modularmachine.machine.network.NetworkPortRecipePlan;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.port.GroupInputMenu;
import com.lw.modularmachine.network.port.NetworkPortPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.UUID;

/**
 * Network configuration and read-only buffers; inventory clicks never move
 * buffer contents.
 */
public final class NetworkPortMenu extends PlayerInventoryMenu implements AuxiliaryMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "network_port");
    private final ResourceLocation templateId;
    private final NetworkPortBlockEntity port;
    private final UUID session = UUID.randomUUID();
    private long sequence;
    private NetworkPortPayloads.Status status;
    private NetworkPortPayloads.Status lastSent;

    public NetworkPortMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, MenuBlockEntities.read(inventory, data, NetworkPortBlockEntity.class, "network port"));
    }

    public NetworkPortMenu(int id, Inventory inventory, NetworkPortBlockEntity port) {
        super(MachineRegistries.NETWORK_PORT_MENU.get(), id, inventory, port.resources().kind().isInput() ? 123 : 113);
        this.port = port;
        templateId = BuiltInRegistries.BLOCK.getKey(port.getBlockState().getBlock());
    }

    @Override
    public ResourceLocation templateId() {
        return templateId;
    }

    @Override
    public SlotPlan slotPlan() {
        return PlayerInventorySlots.PLAYER_ONLY;
    }

    public NetworkPortBlockEntity port() {
        return port;
    }

    public NetworkPortPayloads.Status status() {
        return viewer instanceof ServerPlayer ? lastSent : status;
    }

    public void acceptStatus(NetworkPortPayloads.Status value) {
        if (value.containerId() == containerId && value.position().equals(port.getBlockPos()) && value.snapshot().resource() == port.resources().kind().resource() && value.snapshot().input() == port.resources().kind().isInput() && (status == null || status.session().equals(value.session()) && value.sequence() > status.sequence())) {
            status = value;
        }
    }

    public void request(NetworkPortPayloads.Operation operation, int slot, int amount) {
        if (status != null && status.editable() && status.snapshot().input()) {
            PacketDistributor.sendToServer(
                    new NetworkPortPayloads.Action(
                            containerId,
                            port.getBlockPos(),
                            status.session(),
                            status.snapshot().configRevision(),
                            operation,
                            slot,
                            amount));
        }
    }

    public void apply(ServerPlayer player, NetworkPortPayloads.Action action) {
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision())) {
            switch (action.operation()) {
                case SELECT_CARRIED -> port.sampleConfiguration(getCarried().copy()).ifPresent(resource -> {
                    if (resource.kind() == port.resources().kind().resource()) {
                        port.configure(action.slot(), resource, action.amount(), action.revision());
                    }
                });
                case SET_AMOUNT -> {
                    var configured = port.snapshot().rows().get(action.slot()).configured();
                    if (configured != null) {
                        port.configure(action.slot(), configured, action.amount(), action.revision());
                    }
                }
                case CLEAR -> port.configure(action.slot(), null, 0, action.revision());
            }
        }
        lastSent = null;
        broadcastChanges();
    }

    public void requestGhost(int slot, NetworkPortResource resource, UUID expectedSession, long expectedRevision) {
        if (status != null && status.editable() && status.snapshot().input() && slot >= 0 && slot < 9 && status.session().equals(expectedSession) && status.snapshot().configRevision() == expectedRevision && resource.kind() == status.snapshot().resource()) {
            PacketDistributor.sendToServer(
                    new NetworkPortPayloads.GhostAction(
                            containerId,
                            port.getBlockPos(),
                            expectedSession,
                            expectedRevision,
                            slot,
                            resource));
        }
    }

    public void apply(ServerPlayer player, NetworkPortPayloads.GhostAction action) {
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision()) && action.resource().kind() == port.resources().kind().resource()) {
            int amount = Math.max(1, port.snapshot().rows().get(action.slot()).target());
            port.configure(action.slot(), action.resource(), amount, action.revision());
        }
        lastSent = null;
        broadcastChanges();
    }

    public NetworkPortRecipePlan previewRecipe(MachineRecipe recipe) {
        if (viewer.containerMenu != this || status == null || !status.editable() || !status.snapshot().input()) {
            return NetworkPortRecipePlan.unavailable();
        }
        return NetworkPortRecipePlan.forRecipe(recipe, status.snapshot().resource());
    }

    public boolean requestRecipe(ResourceLocation recipeId, int transferId, List<NetworkPortRecipePlan.Target> previewTargets) {
        if (status == null || !status.editable() || !status.snapshot().input()) {
            return false;
        }
        PacketDistributor.sendToServer(
                new NetworkPortPayloads.RecipeAction(
                        containerId,
                        port.getBlockPos(),
                        status.session(),
                        status.snapshot().configRevision(),
                        recipeId,
                        transferId,
                        previewTargets));
        return true;
    }

    public boolean apply(ServerPlayer player, NetworkPortPayloads.RecipeAction action) {
        boolean applied = false;
        String rejection = "gui.mmcece.network_port.transfer.rejected";
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision())) {
            var plan = MachineRecipeService.definition(player.serverLevel().getServer(), action.recipeId())
                    .filter(recipe -> recipe.scriptOptions().loadJei())
                    .map(recipe -> NetworkPortRecipePlan.forRecipe(recipe, port.resources().kind().resource())).orElse(null);
            if (plan == null || plan.error() != NetworkPortRecipePlan.Error.NONE || !plan.targets().equals(action.previewTargets())) {
                rejection = "gui.mmcece.network_port.transfer.recipe_changed";
            } else {
                applied = port.configureRecipe(plan, action.revision());
            }
        }
        if (!applied) {
            player.displayClientMessage(Component.translatable(rejection), true);
        }
        lastSent = null;
        broadcastChanges();

        return applied;
    }

    private boolean currentAction(ServerPlayer player, int expectedContainer, BlockPos position, UUID expectedSession, long revision) {
        return player.containerMenu == this && expectedContainer == containerId && position.equals(port.getBlockPos()) && expectedSession.equals(session) && revision == port.configRevision() && canEdit(player);
    }

    private boolean canEdit(Player player) {
        return port.resources().kind().isInput() && port.mayConfigure(player) && port.networkReadyToEdit();
    }

    @Override
    public boolean stillValid(Player player) {
        return port.menuValid(player);
    }

    @Override
    public void broadcastChanges() {
        if (port.resources().resourceTransactionInProgress()) {
            return;
        }
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer player && player.containerMenu == this && stillValid(player)) {
            var snapshot = port.snapshot();
            boolean editable = canEdit(player);
            if (lastSent == null || !lastSent.snapshot().equals(snapshot) || lastSent.editable() != editable) {
                lastSent = new NetworkPortPayloads.Status(
                        containerId,
                        port.getBlockPos(),
                        session,
                        ++sequence,
                        editable,
                        snapshot);
                PacketDistributor.sendToPlayer(player, lastSent);
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        return stillValid(player) && GroupInputMenu.open(player, port, button);
    }
}
