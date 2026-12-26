package com.lw.modularmachine.network;

import com.lw.modularmachine.machine.assembly.AssemblyService;
import com.lw.modularmachine.machine.selection.RangedSelectionExportService;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.appearance.MachineVisibilityPayloads;
import com.lw.modularmachine.network.assembly.ProjectionLengthPayloads;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.CreativeFactoryDestroy;
import com.lw.modularmachine.network.machine.MachinePayloadActions;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPages;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeDescriptionPayloads;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;

import static com.lw.modularmachine.network.MachineNetwork.Direction.CLIENTBOUND;
import static com.lw.modularmachine.network.MachineNetwork.Direction.SERVERBOUND;
import static com.lw.modularmachine.network.MachineNetwork.endpoint;

/** The complete registration list for active machine messages. */
public final class MachinePayloadRegistration {

    private static final List<MachineNetwork.Endpoint<?>> ENDPOINTS = createEndpoints();

    private MachinePayloadRegistration() {}

    public static void registerListeners(IEventBus modEventBus) {
        modEventBus.addListener(MachinePayloadRegistration::register);
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = new MachineNetwork.Registrar(event);
        registerAll(registrar);
        registrar.registerTransport();
    }

    public static List<MachineNetwork.Entry> entries() {
        var registrar = new MachineNetwork.Registrar(null);
        registerAll(registrar);
        return registrar.entries();
    }

    public static void registerAll(MachineNetwork.Registrar registrar) {
        for (var endpoint : ENDPOINTS) {
            registrar.add(endpoint);
        }
    }

    private static List<MachineNetwork.Endpoint<?>> createEndpoints() {
        return List.of(
                endpoint(1, CLIENTBOUND, false, ProjectionPayloads.TYPE, ProjectionPayloads.CODEC, ProjectionPayloads.TYPE::handleClient),
                endpoint(1, SERVERBOUND, false, ProjectionPayloads.STOP, ProjectionPayloads.STOP_CODEC, MachinePayloadRegistration::stopProjection),
                endpoint(1, SERVERBOUND, false, ProjectionLengthPayloads.TYPE, ProjectionLengthPayloads.CODEC, MachinePayloadRegistration::adjustProjectionLength),
                endpoint(MenuModulePayloads.VERSION, CLIENTBOUND, true, MenuModulePayloads.OPEN, MenuModulePayloads.OPEN_CODEC, MenuModuleNetwork::receive),
                endpoint(MenuModulePayloads.VERSION, CLIENTBOUND, true, MenuModulePayloads.STATE, MenuModulePayloads.STATE_CODEC, MenuModuleNetwork::receive),
                endpoint(MenuModulePayloads.VERSION, CLIENTBOUND, true, MenuModulePayloads.RESULT, MenuModulePayloads.RESULT_CODEC, MenuModuleNetwork::receive),
                endpoint(MenuModulePayloads.VERSION, SERVERBOUND, true, MenuModulePayloads.ACTION, MenuModulePayloads.ACTION_CODEC, MenuModuleNetwork::handle),
                endpoint(MenuModulePayloads.VERSION, SERVERBOUND, true, MenuModulePayloads.RESYNC, MenuModulePayloads.RESYNC_CODEC, MenuModuleNetwork::handle),
                endpoint(1, SERVERBOUND, false, CreativeFactoryDestroy.TYPE, CreativeFactoryDestroy.CODEC, MachinePayloadRegistration::destroyCreativeFactory),
                endpoint(1, CLIENTBOUND, false, MachinePayloads.STATUS_TYPE, MachinePayloads.STATUS_CODEC, MachinePayloads.STATUS_TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, MachinePayloads.RESOURCE_STATUS_TYPE, MachinePayloads.RESOURCE_STATUS_CODEC, MachinePayloads.RESOURCE_STATUS_TYPE::handleClient),
                endpoint(1, SERVERBOUND, false, MachinePayloads.RESOURCE_ACTION_TYPE, MachinePayloads.RESOURCE_ACTION_CODEC, MachinePayloadActions::handleResourceAction),
                endpoint(1, CLIENTBOUND, false, MachinePayloads.FACTORY_STATUS_TYPE, MachinePayloads.FACTORY_PAGE_CODEC, MachinePayloads.FACTORY_STATUS_TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, MachinePayloads.FACTORY_RESULT_TYPE, MachinePayloads.FACTORY_RESULT_CODEC, MachinePayloads.FACTORY_RESULT_TYPE::handleClient),
                endpoint(1, SERVERBOUND, false, MachinePayloads.FACTORY_ACTION_TYPE, MachinePayloads.FACTORY_ACTION_CODEC, MachinePayloadActions::handleFactoryAction),
                endpoint(1, CLIENTBOUND, false, ControllerGuiDataPayloads.TYPE, ControllerGuiDataPayloads.CODEC, ControllerGuiDataPayloads.TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, UpgradeBusPayloads.TYPE, UpgradeBusPages.CODEC, UpgradeBusPayloads.TYPE::handleClient),
                endpoint(1, SERVERBOUND, false, UpgradeDescriptionPayloads.REQUEST, UpgradeDescriptionPayloads.REQUEST_CODEC, UpgradeDescriptionPayloads::handleRequest),
                endpoint(1, CLIENTBOUND, false, UpgradeDescriptionPayloads.RESPONSE, UpgradeDescriptionPayloads.PAGE, UpgradeDescriptionPayloads.RESPONSE::handleClient),
                endpoint(1, CLIENTBOUND, false, MachineJeiPayloads.TYPE, MachineJeiPayloads.CODEC, MachineJeiPayloads.TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, MachineColorPayloads.TYPE, MachineColorPayloads.CODEC, MachineColorPayloads.TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, MachineVisibilityPayloads.TYPE, MachineVisibilityPayloads.CODEC, MachineVisibilityPayloads.TYPE::handleClient),
                endpoint(1, CLIENTBOUND, false, ParallelControllerPayloads.STATUS, ParallelControllerPayloads.STATUS_CODEC, ParallelControllerPayloads.STATUS::handleClient),
                endpoint(1, SERVERBOUND, false, ParallelControllerPayloads.ACTION, ParallelControllerPayloads.ACTION_CODEC, MachinePayloadRegistration::applyParallelController),
                endpoint(1, CLIENTBOUND, false, GroupInputPayloads.STATUS, GroupInputPayloads.STATUS_CODEC, GroupInputPayloads.STATUS::handleClient),
                endpoint(1, SERVERBOUND, false, GroupInputPayloads.ACTION, GroupInputPayloads.ACTION_CODEC, MachinePayloadRegistration::applyGroupInput),
                endpoint(1, CLIENTBOUND, false, NetworkHatchPayloads.STATUS, NetworkHatchPayloads.STATUS_CODEC, NetworkHatchPayloads.STATUS::handleClient),
                endpoint(1, SERVERBOUND, false, NetworkHatchPayloads.ACTION, NetworkHatchPayloads.ACTION_CODEC, MachinePayloadRegistration::applyNetworkHatch),
                endpoint(1, SERVERBOUND, false, NetworkHatchPayloads.GHOST_ACTION, NetworkHatchPayloads.GHOST_ACTION_CODEC, MachinePayloadRegistration::applyNetworkHatchGhost),
                endpoint(1, SERVERBOUND, false, NetworkHatchPayloads.RECIPE_ACTION, NetworkHatchPayloads.RECIPE_ACTION_CODEC, MachinePayloadRegistration::handleNetworkRecipe),
                endpoint(1, CLIENTBOUND, false, NetworkHatchPayloads.RECIPE_RESULT, NetworkHatchPayloads.RECIPE_RESULT_CODEC, NetworkHatchPayloads.RECIPE_RESULT::handleClient),
                endpoint(1, CLIENTBOUND, false, PatternProviderPayloads.STATUS, PatternProviderPayloads.STATUS_CODEC, PatternProviderPayloads.STATUS::handleClient),
                endpoint(1, SERVERBOUND, false, PatternProviderPayloads.ACTION, PatternProviderPayloads.ACTION_CODEC, MachinePayloadRegistration::applyPatternProvider),
                endpoint(1, SERVERBOUND, false, RangedSelectionExportPayloads.BEGIN, RangedSelectionExportPayloads.BEGIN_CODEC, MachinePayloadRegistration::beginSelectionExport),
                endpoint(1, SERVERBOUND, false, RangedSelectionExportPayloads.CHUNK, RangedSelectionExportPayloads.CHUNK_CODEC, MachinePayloadRegistration::chunkSelectionExport),
                endpoint(1, SERVERBOUND, false, RangedSelectionExportPayloads.CANCEL, RangedSelectionExportPayloads.CANCEL_CODEC, MachinePayloadRegistration::cancelSelectionExport),
                endpoint(1, CLIENTBOUND, false, RangedSelectionExportPayloads.REPLY, RangedSelectionExportPayloads.REPLY_CODEC, RangedSelectionExportPayloads.REPLY::handleClient));
    }

    private static void stopProjection(ProjectionPayloads.Stop payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            AssemblyService.stopProjection(player, payload.request());
        }
    }

    private static void adjustProjectionLength(ProjectionLengthPayloads.Adjust payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            AssemblyService.adjustProjectionLength(player, payload.hand(), payload.delta());
        }
    }

    private static void destroyCreativeFactory(CreativeFactoryDestroy payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            payload.handle(player);
        }
    }

    private static void applyParallelController(ParallelControllerPayloads.Action payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof ParallelControllerMenu menu) {
            menu.apply(player, payload);
        }
    }

    private static void applyGroupInput(GroupInputPayloads.Action payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof GroupInputMenu menu) {
            menu.apply(player, payload);
        }
    }

    private static void applyNetworkHatch(NetworkHatchPayloads.Action payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NetworkHatchMenu menu) {
            menu.apply(player, payload);
        }
    }

    private static void applyNetworkHatchGhost(NetworkHatchPayloads.GhostAction payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof NetworkHatchMenu menu) {
            menu.apply(player, payload);
        }
    }

    private static void handleNetworkRecipe(NetworkHatchPayloads.RecipeAction payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            boolean applied = player.containerMenu instanceof NetworkHatchMenu menu && menu.apply(player, payload);
            if (payload.transferId() != 0) {
                MachineNetwork.sendToPlayer(player, NetworkHatchPayloads.RECIPE_RESULT,
                        new NetworkHatchPayloads.RecipeResult(payload.session(), payload.transferId(), applied));
            }
        }
    }

    private static void applyPatternProvider(PatternProviderPayloads.Action payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof PatternProviderMenu menu) {
            menu.apply(player, payload);
        }
    }

    private static void beginSelectionExport(RangedSelectionExportPayloads.Begin payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            RangedSelectionExportService.begin(player, payload);
        }
    }

    private static void chunkSelectionExport(RangedSelectionExportPayloads.Chunk payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            RangedSelectionExportService.chunk(player, payload);
        }
    }

    private static void cancelSelectionExport(RangedSelectionExportPayloads.Cancel payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            RangedSelectionExportService.cancel(player, payload.request());
        }
    }
}
