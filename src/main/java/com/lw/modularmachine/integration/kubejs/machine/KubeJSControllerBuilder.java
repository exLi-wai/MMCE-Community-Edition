package com.lw.modularmachine.integration.kubejs.machine;

import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.controller.registration.ControllerStartup;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Appearance;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.script.KubeJSContext;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.rhino.Context;

import java.util.EnumMap;
import java.util.Locale;

/** Startup-only controller identity and optional model overrides. */
public final class KubeJSControllerBuilder {

    private final Thread owner = Thread.currentThread();
    private final ResourceLocation machine;
    private final boolean factory;
    private final EnumMap<ControllerAppearanceState, Appearance> states = new EnumMap<>(ControllerAppearanceState.class);
    private String id;
    private String name = "";
    private boolean built;
    private Appearance base;

    private KubeJSControllerBuilder(String machine, boolean factory) {
        this.machine = KubeJSMachineBuilder.identifier(machine);
        this.factory = factory;
        id = (factory ? "factory/" : "ordinary/") + this.machine.getNamespace() + "/" + this.machine.getPath();
        base = new Appearance(
                location("mmcece:block/blockcasing_plain"),
                location("mmcece:block/overlay/controllers/" + (factory ? "overlay_factory_controller" : "overlay_controller")),
                null);
    }

    private static void startup(Context context) {
        if (!(context instanceof KubeJSContext kube) || kube.getType() != ScriptType.STARTUP)
            throw new IllegalStateException("ControllerBuilder requires startup_scripts");
    }

    public static void setRoles(Context context, String machine, boolean hasFactory, boolean factoryOnly) {
        startup(context);
        ControllerStartup.registerRoles(KubeJSMachineBuilder.identifier(machine), hasFactory, factoryOnly);
    }

    public static KubeJSControllerBuilder create(Context context, String machine, boolean factory) {
        startup(context);
        return new KubeJSControllerBuilder(machine, factory);
    }

    private void editable() {
        if (built || Thread.currentThread() != owner)
            throw new IllegalStateException("Controller builder closed or used outside its creating thread");
    }

    public KubeJSControllerBuilder setId(String value) {
        editable();
        if (!value.matches("[a-z0-9_]{1,64}"))
            throw new IllegalArgumentException("Invalid dedicated controller ID");
        id = value;
        return this;
    }

    public KubeJSControllerBuilder setName(String value) {
        editable();
        if (value.length() > 128)
            throw new IllegalArgumentException("Controller name exceeds 128 characters");
        name = value;
        return this;
    }

    private static ResourceLocation location(String value) {
        if (value == null || value.isEmpty())
            return null;
        var result = ResourceLocation.parse(value);
        if (result.getPath().isEmpty())
            throw new IllegalArgumentException("Missing controller resource path");
        return result;
    }

    public KubeJSControllerBuilder setAppearance(String state, String casing, String overlay, String model) {
        editable();
        var value = new Appearance(location(casing), location(overlay), location(model));
        if (state.equals("base"))
            base = resolve(value);
        else
            states.put(ControllerAppearanceState.valueOf(state.toUpperCase(Locale.ROOT)), value);
        return this;
    }

    private Appearance resolve(Appearance value) {
        return new Appearance(
                value.casing() == null ? base.casing() : value.casing(),
                value.overlay() == null ? base.overlay() : value.overlay(),
                value.model() == null ? base.model() : value.model());
    }

    public void build(Context context) {
        startup(context);
        editable();
        states.replaceAll((state, value) -> resolve(value));
        ControllerStartup
                .register(new Entry(id, machine, factory, name, base.casing(), base.overlay(), base.model(), states));
        built = true;
    }
}
