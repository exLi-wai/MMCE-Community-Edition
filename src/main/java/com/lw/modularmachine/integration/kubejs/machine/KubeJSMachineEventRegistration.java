package com.lw.modularmachine.integration.kubejs.machine;

import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.integration.kubejs.KubeJSRegistrationIds;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.util.callback.ServerCallbackRegistry;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.event.KubeEvent;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Server-only MMEvents declarations; client hooks use their own pure DTOs. */
public final class KubeJSMachineEventRegistration implements KubeEvent {

    public record Handler(
                          ResourceLocation id,
                          ResourceLocation machine,
                          MachineEvents.Type type,
                          MachineEvents.Listener listener,
                          MachineEvents.ScriptAction action) {}

    private static List<Runnable> installed = List.of();
    private final Map<ResourceLocation, Handler> handlers = new LinkedHashMap<>();
    private final Set<ResourceLocation> identifiers = new LinkedHashSet<>();
    private final Thread owner = Thread.currentThread();
    private boolean open = true;

    public void onStructureFormed(String id, String machine, MachineEvents.Listener listener) {
        add(id, machine, MachineEvents.Type.STRUCTURE_FORMED, listener, null);
    }

    public void onStructureUpdate(String id, String machine, MachineEvents.Listener listener) {
        add(id, machine, MachineEvents.Type.STRUCTURE_UPDATE, listener, null);
    }

    public void onMachinePreTick(String id, String machine, MachineEvents.Listener listener) {
        add(id, machine, MachineEvents.Type.MACHINE_PRE_TICK, listener, null);
    }

    public void onMachinePostTick(String id, String machine, MachineEvents.Listener listener) {
        add(id, machine, MachineEvents.Type.MACHINE_POST_TICK, listener, null);
    }

    public void onMachineTick(String id, String machine, MachineEvents.Listener listener) {
        add(id, machine, MachineEvents.Type.MACHINE_TICK, listener, null);
    }

    public void onStructureFormedAction(String id, String machine, MachineEvents.ScriptAction action) {
        add(id, machine, MachineEvents.Type.STRUCTURE_FORMED, null, action);
    }

    public void onStructureUpdateAction(String id, String machine, MachineEvents.ScriptAction action) {
        add(id, machine, MachineEvents.Type.STRUCTURE_UPDATE, null, action);
    }

    public void onMachinePreTickAction(String id, String machine, MachineEvents.ScriptAction action) {
        add(id, machine, MachineEvents.Type.MACHINE_PRE_TICK, null, action);
    }

    public void onMachinePostTickAction(String id, String machine, MachineEvents.ScriptAction action) {
        add(id, machine, MachineEvents.Type.MACHINE_POST_TICK, null, action);
    }

    public void onMachineTickAction(String id, String machine, MachineEvents.ScriptAction action) {
        add(id, machine, MachineEvents.Type.MACHINE_TICK, null, action);
    }

    private void add(String text, String machineText, MachineEvents.Type type, MachineEvents.Listener listener, MachineEvents.ScriptAction action) {
        requireOpen();
        var id = KubeJSRegistrationIds.parse(text);
        var machine = machineText == null ? null : ResourceLocation.tryParse(machineText);
        if (id == null || machine == null || machine.getPath().isEmpty() || (listener == null) == (action == null)) {
            RecipeRejections
                    .warn("MMEvents", machineText, text, "register " + type, "Invalid handler ID, machine or callback");
            return;
        }
        if (!KubeJSRegistrationIds.claim(identifiers, id)) {
            RecipeRejections.warn("MMEvents", machine, id, "register " + type, "Duplicate handler ID");
            return;
        }
        handlers.put(id, new Handler(id, machine, type, listener, action));
    }

    private void requireOpen() {
        if (!open || Thread.currentThread() != owner) {
            throw new IllegalStateException("MMEvents registration is closed or used outside its creating thread");
        }
    }

    public void seal() {
        requireOpen();
        open = false;
    }

    public List<Handler> snapshot() {
        if (open) {
            throw new IllegalStateException("MMEvents registration must be sealed");
        }
        return List.copyOf(handlers.values());
    }

    public static void install(List<Handler> next) {
        ServerCallbackRegistry.requireServer();
        installed.forEach(Runnable::run);
        installed = List.of();
        var removals = new ArrayList<Runnable>();
        try {
            for (var handler : next) {
                var remove = MachineEventPublisher.installScriptHandler(
                        handler.id(),
                        handler.machine(),
                        handler.type(),
                        handler.listener(),
                        handler.action());
                if (remove == null) {
                    RecipeRejections
                            .warn("MMEvents", handler.machine(), handler.id(), "install", "Handler ID already registered");
                } else {
                    removals.add(remove);
                }
            }
            installed = List.copyOf(removals);
        } catch (RuntimeException failure) {
            removals.forEach(Runnable::run);
            throw failure;
        }
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public static void clearOnServerStop() {
        installed = List.of();
    }
}
