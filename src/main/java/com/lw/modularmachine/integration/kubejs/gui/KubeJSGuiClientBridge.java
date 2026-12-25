package com.lw.modularmachine.integration.kubejs.gui;

import net.minecraft.resources.ResourceLocation;

import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Common-safe handoff. Script load and client bootstrap may arrive in either order. */
public final class KubeJSGuiClientBridge {

    private static Consumer<Map<ResourceLocation, GuiPlan>> installer;
    private static Map<ResourceLocation, GuiPlan> pending = Map.of();

    private KubeJSGuiClientBridge() {}

    static synchronized void setInstaller(Consumer<Map<ResourceLocation, GuiPlan>> receiver) {
        installer = receiver;
        receiver.accept(pending);
        pending = Map.of();
    }

    public static void reload(Predicate<KubeJSGuiRegistration> post) {
        var event = new KubeJSGuiRegistration();
        boolean passed = false;
        try {
            passed = post.test(event);
        } catch (RuntimeException | LinkageError failure) {
            LoggerFactory.getLogger(KubeJSGuiClientBridge.class).warn("Discarding GUI script declarations", failure);
        } finally {
            var snapshot = event.snapshot();
            install(passed ? snapshot : Map.of());
        }
    }

    private static synchronized void install(Map<ResourceLocation, GuiPlan> snapshot) {
        if (installer == null) {
            pending = snapshot;
        } else {
            installer.accept(snapshot);
        }
    }
}
