package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryActionRequest;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadResultPayload;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.UUID;

public final class FactoryControllerMenu extends ControllerBlueprintMenu implements MenuModuleNetwork.Host {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "factory_controller");

    private final FactoryControllerBlockEntity factory;
    private static final int OPENING_VERSION = 1;
    private final UUID session;
    private final Player viewer;
    private final MenuModuleView moduleView;
    private MenuModuleSession modules;
    private boolean checkedChannel;
    private final FactoryStatusSync.Sender sender = new FactoryStatusSync.Sender();
    private final FactoryStatusSync.Receiver receiver = new FactoryStatusSync.Receiver();
    private String guiCustomData = "{}";
    private String lastSentGuiData;

    public String guiCustomData() {
        return guiCustomData;
    }

    public void acceptGuiData(ControllerGuiDataPayloads.Update update) {
        if (update.containerId() == containerId && factory.getLevel() != null && update.dimension().equals(factory.getLevel().dimension().location()) && update.position().equals(factory.getBlockPos()) && update.machine().equals(factory.machineId())) {
            guiCustomData = update.customData();
        }
    }

    public FactoryControllerMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, readSession(data),
                MenuBlockEntities.read(inventory, data, FactoryControllerBlockEntity.class, "factory controller"));
    }

    public FactoryControllerMenu(int id, Inventory inventory, FactoryControllerBlockEntity factory) {
        this(id, inventory, UUID.randomUUID(), factory);
    }

    private FactoryControllerMenu(int id, Inventory inventory, UUID session, FactoryControllerBlockEntity factory) {
        super(MachineRegistries.FACTORY_CONTROLLER_MENU.get(), id, inventory, factory.blueprintInventory(), 112, 255, ControllerMenu.blockId(factory));
        this.factory = factory;
        this.session = session;
        this.viewer = inventory.player;
        moduleView = viewer.level().isClientSide ? FactoryMenuModules.view() : null;
    }

    @Override
    public MenuModuleView moduleView() {
        return moduleView;
    }

    @Override
    public MenuModuleSession serverModules(ServerPlayer player) {
        return player == viewer && player.containerMenu == this ? modules : null;
    }

    long statusGeneration() {
        return sender.generation();
    }

    boolean mayEdit(ServerPlayer player) {
        return player == viewer && player.containerMenu == this && !player.isSpectator() && stillValid(player);
    }

    public void writeSession(FriendlyByteBuf data) {
        data.writeVarInt(OPENING_VERSION);
        data.writeUUID(session);
    }

    private static UUID readSession(FriendlyByteBuf data) {
        if (data == null || data.readableBytes() < 25 || data.readVarInt() != OPENING_VERSION) {
            throw new IllegalArgumentException("Missing or unsupported factory opening data");
        }
        return data.readUUID();
    }

    public FactoryControllerBlockEntity factory() {
        return factory;
    }

    public void acceptPage(MachinePayloads.FactoryStatusPage page) {
        if (page.containerId() != containerId || !session.equals(page.session()) || !page.position().equals(factory.getBlockPos())) {
            return;
        }
        receiver.accept(page.part(), page.position(), viewer.registryAccess());
    }

    @Override
    public void removed(Player player) {
        modules = null;
        sender.clear();
        receiver.clear();
        super.removed(player);
    }

    public MachinePayloads.FactoryStatusPayload status() {
        return receiver.status();
    }

    public List<MachinePayloads.FactoryStatusThread> threads() {
        return receiver.threads();
    }

    public MachinePayloads.FactoryStatusThread thread(String id) {
        return receiver.thread(id);
    }

    public FactoryActionRequest sendThreadAction(String threadId, FactoryAction action, ResourceLocation recipe, int parallelLimit) {
        return sendThreadAction(threadId, action, recipe, parallelLimit, -1);
    }

    public void toggleThread(int module, String threadId) {
        if (moduleView != null && module >= 0 && module < moduleView.descriptors().size() && moduleView.descriptors().get(module).equals(FactoryMenuModules.THREADS.descriptor(FactoryMenuModules.EDITOR, module)) && UiBindingPredicate.flag("thread_editor.editable").test(moduleView)) {
            sendThreadAction(threadId, FactoryAction.SET_ENABLED, null, 1, module);
        }
    }

    private FactoryActionRequest sendThreadAction(String threadId, FactoryAction action, ResourceLocation recipe, int parallelLimit, int module) {
        if (!viewer.level().isClientSide || viewer.containerMenu != this) {
            return null;
        }
        var request = receiver.request(containerId, session, threadId, action);
        if (request != null) {
            var row = receiver.thread(threadId);
            var payload = new FactoryThreadActionPayload(
                    MachinePayloads.FACTORY_STATUS_VERSION,
                    request,
                    recipe,
                    !row.enabled(),
                    action == FactoryAction.SET_PARALLEL_LIMIT ? parallelLimit : row.parallelIntent(),
                    row.upgradeRevision());
            if (module < 0) {
                MachineNetwork.sendToServer(MachinePayloads.FACTORY_ACTION_TYPE, payload);
            } else {
                MenuModuleNetwork.send(moduleView, module, FactoryMenuModules.TOGGLE,
                        FactoryMenuModules.THREADS.encodeAction(FactoryMenuModules.TOGGLE, payload));
            }
        }
        return request;
    }

    public FactoryThreadResultPayload handleAction(ServerPlayer player, FactoryThreadActionPayload payload) {
        var request = payload.request();
        if (!mayEdit(player) || request.containerId() != containerId || !session.equals(request.session())) {
            return null;
        }
        return sender.apply(factory, payload);
    }

    public void acceptResult(FactoryThreadResultPayload payload) {
        if (payload.request().containerId() == containerId && session.equals(payload.request().session())) {
            receiver.acceptResult(payload);
        }
    }

    public FactoryThreadResultPayload result(FactoryActionRequest request) {
        return receiver.result(request);
    }

    @Override
    public boolean stillValid(Player player) {
        return !factory.isRemoved() && factory.persistentStateValid() && PlayerInventorySlots.withinReach(player, factory);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || serverPlayer.containerMenu != this || !stillValid(viewer)) {
            return;
        }
        var page = sender.poll(factory, serverPlayer.serverLevel().getGameTime(), serverPlayer.registryAccess());
        if (page != null) {
            MachineNetwork.sendToPlayer(
                    serverPlayer,
                    MachinePayloads.FACTORY_STATUS_TYPE,
                    new MachinePayloads.FactoryStatusPage(containerId, session, factory.getBlockPos(), page));
        }
        if (!checkedChannel) {
            checkedChannel = true;
            if (MenuModuleNetwork.supported(serverPlayer)) {
                modules = FactoryMenuModules.server(this, serverPlayer);
                MachineNetwork.sendToPlayer(serverPlayer, MenuModulePayloads.OPEN, modules.open());
            }
        }
        if (modules != null) {
            modules.broadcast(serverPlayer.serverLevel().getGameTime(), update -> MachineNetwork.sendToPlayer(serverPlayer, MenuModulePayloads.STATE, update));
        }
        String data = factory.scriptStateAvailable() ? factory.scriptState().snapshot().customData() : "{}";
        if (!data.equals(lastSentGuiData)) {
            lastSentGuiData = data;
            MachineNetwork.sendToPlayer(
                    serverPlayer,
                    ControllerGuiDataPayloads.TYPE,
                    new ControllerGuiDataPayloads.Update(
                            containerId,
                            factory.getLevel().dimension().location(),
                            factory.getBlockPos(),
                            factory.machineId(),
                            data));
        }
    }
}
