package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.appearance.MachineVisibilityClient;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.controller.ControllerGeoRenderer;
import com.lw.modularmachine.client.preview.render.CachedPreviewRenderer;
import com.lw.modularmachine.client.preview.render.PreviewSceneCache;
import com.lw.modularmachine.client.preview.render.WorldProjection;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.athena.AthenaConnectedTextures;
import com.lw.modularmachine.registry.MachineRegistrar;
import com.lw.modularmachine.util.Mods;

import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * Renderer and model lifecycle handlers; setup work remains on the enqueued
 * client phase.
 */
public final class ClientRenderRegistration {

    private ClientRenderRegistration() {}

    public static void registerPreviewReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            PreviewSceneCache.reload();
            CachedPreviewRenderer.invalidateAll();
            WorldProjection.invalidateMeshes();
            MachineVisibilityClient.invalidateMeshes();
            ControllerClientPublisher.invalidate();
        });
        event.registerReloadListener(UiTemplateLoader.INSTANCE);
    }

    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(MachineVisibilityClient::initializeModels);
    }

    public static void registerControllerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        if (Mods.GECKOLIB.isLoaded() && MachineRegistrar.REGISTRATE.entityRenderers().containsValue("controller_geo")) {
            ControllerGeoRenderer.register(event);
        }
    }

    public static void wrapComponentModels(ModelEvent.ModifyBakingResult event) {
        if (Mods.ATHENA.isLoaded()) {
            AthenaConnectedTextures.wrapModels(event);
        }
        MachineVisibilityClient.wrapModels(event);
    }
}
