package com.lw.modularmachine.integration.kubejs.gui;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.event.KubeEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Only the client script load event can create and seal a registration. */
public final class KubeJSGuiRegistration implements KubeEvent {

    private final GuiScope scope = new GuiScope();
    private final Map<ResourceLocation, GuiPlan> declarations = new HashMap<>();
    private boolean declaring;

    KubeJSGuiRegistration() {}

    public void register(String target, Consumer<KubeJSGuiBuilder> declaration) {
        scope.change(() -> {
            var id = GuiPlan.id(target);
            if (declaring || declarations.containsKey(id) || declarations.size() >= 256) {
                throw new IllegalArgumentException("Nested, duplicate or excessive GUI registration for " + id);
            }
            declaring = true;
            var builder = new KubeJSGuiBuilder();
            try {
                declaration.accept(builder);
                declarations.put(id, builder.finish());
            } finally {
                declaring = false;
                builder.close();
            }
        });
    }

    Map<ResourceLocation, GuiPlan> snapshot() {
        boolean accepted = scope.seal();
        var snapshot = accepted ? Map.copyOf(declarations) : Map.<ResourceLocation, GuiPlan>of();
        declarations.clear();
        return snapshot;
    }
}
