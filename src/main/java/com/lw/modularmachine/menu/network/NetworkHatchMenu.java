package com.lw.modularmachine.menu.network;

import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;

import java.util.List;
import java.util.UUID;

/**
 * Network configuration and read-only buffers; inventory clicks never move
 * buffer contents.
 */
public final class NetworkHatchMenu extends PlayerInventoryMenu implements AuxiliaryMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "network_port");
    private final ResourceLocation templateId;
    private final NetworkHatchBlockEntity hatch;
    private final UUID session = UUID.randomUUID();
    private long sequence;
    private NetworkHatchPayloads.Status status;
    private NetworkHatchPayloads.Status lastSent;

    public NetworkHatchMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, MenuBlockEntities.read(inventory, data, NetworkHatchBlockEntity.class, "network port"));
    }

    public NetworkHatchMenu(int id, Inventory inventory, NetworkHatchBlockEntity hatch) {
        this(MachineRegistries.NETWORK_HATCH_MENU.get(), id, inventory, hatch);
    }

    NetworkHatchMenu(MenuType<NetworkHatchMenu> menuType, int id, Inventory inventory, NetworkHatchBlockEntity hatch) {
        super(menuType, id, inventory, hatch.resources().kind().isInput() ? 123 : 113);
        this.hatch = hatch;
        templateId = BuiltInRegistries.BLOCK.getKey(hatch.getBlockState().getBlock());
    }

    @Override
    public ResourceLocation templateId() {
        return templateId;
    }

    @Override
    public SlotPlan slotPlan() {
        return PlayerInventorySlots.PLAYER_ONLY;
    }

    public NetworkHatchBlockEntity hatch() {
        return hatch;
    }

    public NetworkHatchPayloads.Status status() {
        return viewer instanceof ServerPlayer ? lastSent : status;
    }

    public void acceptStatus(NetworkHatchPayloads.Status value) {
        if (value.containerId() == containerId && value.position().equals(hatch.getBlockPos()) && value.snapshot().resource() == hatch.resources().kind().resource() && value.snapshot().input() == hatch.resources().kind().isInput() && (status == null || status.session().equals(value.session()) && value.sequence() > status.sequence())) {
            status = value;
        }
    }

    public void request(NetworkHatchPayloads.Operation operation, int slot, int amount) {
        if (status != null && status.editable() && status.snapshot().input()) {
            MachineNetwork.sendToServer(
                    NetworkHatchPayloads.ACTION,
                    new NetworkHatchPayloads.Action(
                            containerId,
                            hatch.getBlockPos(),
                            status.session(),
                            status.snapshot().configRevision(),
                            operation,
                            slot,
                            amount));
        }
    }

    public void apply(ServerPlayer player, NetworkHatchPayloads.Action action) {
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision())) {
            switch (action.operation()) {
                case SELECT_CARRIED -> hatch.sampleConfiguration(getCarried().copy()).ifPresent(resource -> {
                    if (resource.kind() == hatch.resources().kind().resource()) {
                        hatch.configure(action.slot(), resource, action.amount(), action.revision());
                    }
                });
                case SET_AMOUNT -> {
                    var configured = hatch.snapshot().rows().get(action.slot()).configured();
                    if (configured != null) {
                        hatch.configure(action.slot(), configured, action.amount(), action.revision());
                    }
                }
                case CLEAR -> hatch.configure(action.slot(), null, 0, action.revision());
            }
        }
        lastSent = null;
        broadcastChanges();
    }

    public void requestGhost(int slot, NetworkHatchResource resource, UUID expectedSession, long expectedRevision) {
        if (status != null && status.editable() && status.snapshot().input() && slot >= 0 && slot < 9 && status.session().equals(expectedSession) && status.snapshot().configRevision() == expectedRevision && resource.kind() == status.snapshot().resource()) {
            MachineNetwork.sendToServer(
                    NetworkHatchPayloads.GHOST_ACTION,
                    new NetworkHatchPayloads.GhostAction(
                            containerId,
                            hatch.getBlockPos(),
                            expectedSession,
                            expectedRevision,
                            slot,
                            resource));
        }
    }

    public void apply(ServerPlayer player, NetworkHatchPayloads.GhostAction action) {
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision()) && action.resource().kind() == hatch.resources().kind().resource()) {
            int amount = Math.max(1, hatch.snapshot().rows().get(action.slot()).target());
            hatch.configure(action.slot(), action.resource(), amount, action.revision());
        }
        lastSent = null;
        broadcastChanges();
    }

    public NetworkHatchRecipePlan previewRecipe(MachineRecipe recipe) {
        if (viewer.containerMenu != this || status == null || !status.editable() || !status.snapshot().input()) {
            return NetworkHatchRecipePlan.unavailable();
        }
        return NetworkHatchRecipePlan.forRecipe(recipe, status.snapshot().resource());
    }

    public boolean requestRecipe(ResourceLocation recipeId, int transferId, List<NetworkHatchRecipePlan.Target> previewTargets) {
        if (status == null || !status.editable() || !status.snapshot().input()) {
            return false;
        }
        MachineNetwork.sendToServer(
                NetworkHatchPayloads.RECIPE_ACTION,
                new NetworkHatchPayloads.RecipeAction(
                        containerId,
                        hatch.getBlockPos(),
                        status.session(),
                        status.snapshot().configRevision(),
                        recipeId,
                        transferId,
                        previewTargets));
        return true;
    }

    public boolean apply(ServerPlayer player, NetworkHatchPayloads.RecipeAction action) {
        boolean applied = false;
        String rejection = "gui.mmcece.network_port.transfer.rejected";
        if (currentAction(player, action.containerId(), action.position(), action.session(), action.revision())) {
            var plan = MachineRecipeService.definition(player.serverLevel().getServer(), action.recipeId())
                    .filter(recipe -> recipe.scriptOptions().loadJei())
                    .map(recipe -> NetworkHatchRecipePlan.forRecipe(recipe, hatch.resources().kind().resource())).orElse(null);
            if (plan == null || plan.error() != NetworkHatchRecipePlan.Error.NONE || !plan.targets().equals(action.previewTargets())) {
                rejection = "gui.mmcece.network_port.transfer.recipe_changed";
            } else {
                applied = hatch.configureRecipe(plan, action.revision());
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
        return player.containerMenu == this && expectedContainer == containerId && position.equals(hatch.getBlockPos()) && expectedSession.equals(session) && revision == hatch.configRevision() && canEdit(player);
    }

    private boolean canEdit(Player player) {
        return hatch.resources().kind().isInput() && hatch.mayConfigure(player) && hatch.networkReadyToEdit();
    }

    @Override
    public boolean stillValid(Player player) {
        return hatch.menuValid(player);
    }

    @Override
    public void broadcastChanges() {
        if (hatch.resources().resourceTransactionInProgress()) {
            return;
        }
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer player && player.containerMenu == this && stillValid(player)) {
            var snapshot = hatch.snapshot();
            boolean editable = canEdit(player);
            if (lastSent == null || !lastSent.snapshot().equals(snapshot) || lastSent.editable() != editable) {
                lastSent = new NetworkHatchPayloads.Status(
                        containerId,
                        hatch.getBlockPos(),
                        session,
                        ++sequence,
                        editable,
                        snapshot);
                MachineNetwork.sendToPlayer(player, NetworkHatchPayloads.STATUS, lastSent);
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        return stillValid(player) && GroupInputMenu.open(player, hatch, button);
    }
}
