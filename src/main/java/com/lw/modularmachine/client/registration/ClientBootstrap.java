package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.appearance.MachineColorHandlers;
import com.lw.modularmachine.client.appearance.MachineVisibilityClient;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.controller.ControllerGeoRenderer;
import com.lw.modularmachine.client.network.ClientPayloadReceivers;
import com.lw.modularmachine.client.preview.ProjectionToolInput;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.render.CachedPreviewRenderer;
import com.lw.modularmachine.client.preview.render.WorldProjection;
import com.lw.modularmachine.client.preview.screen.MachineDetailsScreen;
import com.lw.modularmachine.client.selection.RangedSelectionClient;
import com.lw.modularmachine.client.selection.RangedSelectionExportClient;
import com.lw.modularmachine.client.upgrade.UpgradeItemTooltips;
import com.lw.modularmachine.config.MachineClientConfig;
import com.lw.modularmachine.integration.kubejs.client.KubeJSControllerClientBridge;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.blueprint.BlueprintPreviewActions;
import com.lw.modularmachine.machine.selection.RangedConstructToolActions;
import com.lw.modularmachine.util.Mods;

import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client config and bindings installed once by the client-only mod entry point.
 */
public final class ClientBootstrap {

    private ClientBootstrap() {}

    public static void initialize(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, MachineClientConfig.SPEC, "modularmachinery/mmcece-client.toml");
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        registerModListeners(modEventBus);
        ClientPayloadReceivers.registerStatusReceivers();
        KubeJSGuiInstaller.initialize();
        registerClientBridges();
        ClientPayloadReceivers.registerCatalogReceivers();
        registerClientServices();
    }

    private static void registerModListeners(IEventBus modEventBus) {
        modEventBus.addListener(ClientRenderRegistration::registerPreviewReload);
        modEventBus.addListener(ClientRenderRegistration::onClientSetup);
        modEventBus.addListener(ClientRenderRegistration::registerControllerRenderers);
        modEventBus.addListener(ClientRenderRegistration::wrapComponentModels);
        modEventBus.addListener(MachineColorHandlers::registerBlocks);
        modEventBus.addListener(MachineColorHandlers::registerItems);
        modEventBus.addListener(ClientMachineItems::filterCreativeTab);
        modEventBus.addListener(ClientScreenRegistration::register);
    }

    private static void registerClientServices() {
        NeoForge.EVENT_BUS.register(MachineVisibilityClient.class);
        NeoForge.EVENT_BUS.register(ProjectionToolInput.class);
        NeoForge.EVENT_BUS.register(ClientMachineCatalog.class);
        NeoForge.EVENT_BUS.register(CachedPreviewRenderer.class);
        NeoForge.EVENT_BUS.addListener(ClientBootstrap::receiveCompletedPreviews);
        NeoForge.EVENT_BUS.register(WorldProjection.class);
        NeoForge.EVENT_BUS.register(RangedSelectionClient.class);
        NeoForge.EVENT_BUS.register(RangedSelectionExportClient.class);
        NeoForge.EVENT_BUS.register(UpgradeItemTooltips.class);
        if (Mods.GECKOLIB.isLoaded()) {
            ControllerGeoRenderer.registerTickListener();
        }
    }

    /** Render preparation only publishes completed results. Cache work advances on the client tick. */
    private static void receiveCompletedPreviews(RenderFrameEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof MachineDetailsScreen details) {
            details.receivePreview();
        }
    }

    private static void registerClientBridges() {
        ControllerAppearance.setClientColorLookup(ClientMachineCatalog::color);
        RangedConstructToolActions.setClientUse(RangedSelectionClient::use);
        BlueprintPreviewActions.setClientOpener(machine -> Minecraft.getInstance().setScreen(new MachineDetailsScreen(machine)));
        KubeJSControllerClientBridge.setInstaller(ControllerClientPublisher::install);
    }
}
