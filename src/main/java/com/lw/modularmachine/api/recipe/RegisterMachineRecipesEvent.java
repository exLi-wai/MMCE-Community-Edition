package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeRejections;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.Event;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Posted on the NeoForge game event bus once per server recipe reload,
 * including initial load. Add declarations synchronously. IDs are shared with
 * ordinary recipes, scripts and adapters. The first valid Java candidate wins
 * an ID still available after ordinary recipes and script overrides.
 */
public final class RegisterMachineRecipesEvent extends Event {

    private final HolderLookup.Provider registries;
    private final Thread owner = Thread.currentThread();
    private final List<Map.Entry<ResourceLocation, MachineRecipeDeclaration>> declarations = new ArrayList<>();
    private boolean open = true;

    private RegisterMachineRecipesEvent(HolderLookup.Provider registries) {
        this.registries = Objects.requireNonNull(registries);
    }

    public HolderLookup.Provider registries() {
        return registries;
    }

    public void add(ResourceLocation id, MachineRecipeDeclaration declaration) {
        requireOpen();
        if (declaration == null) {
            RecipeRejections.warn("Java recipe", null, id, "add", "Missing declaration");
            return;
        }
        capture(id, declaration.machineId(), () -> MachineRecipeCompiler.capture(declaration, registries));
    }

    public void add(MachineRecipeBuilder builder) {
        requireOpen();
        if (builder == null) {
            RecipeRejections.warn("Java recipe", null, null, "add", "Missing builder");
            return;
        }
        capture(builder.id(), builder.machineId(), () -> builder.build(registries));
    }

    private void requireOpen() {
        if (Thread.currentThread() != owner || !open) {
            throw new IllegalStateException("Machine recipes can only be added during the registration event");
        }
    }

    private void capture(ResourceLocation id, ResourceLocation machine, Supplier<MachineRecipeDeclaration> builder) {
        if (id == null) {
            RecipeRejections.warn("Java recipe", machine, null, "add", "Missing recipe ID");
            return;
        }
        try {
            declarations.add(Map.entry(id, builder.get()));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            RecipeRejections.warn("Java recipe", machine, id, "capture", invalid.getMessage());
        }
    }

    /**
     * Collects the first successfully captured declaration per ID, before catalog
     * validation.
     */
    public static Map<ResourceLocation, MachineRecipeDeclaration> collect(HolderLookup.Provider registries, Consumer<RegisterMachineRecipesEvent> dispatch) {
        var result = new LinkedHashMap<ResourceLocation, MachineRecipeDeclaration>();
        collect(registries, dispatch, result::putIfAbsent);
        return Collections.unmodifiableMap(result);
    }

    /**
     * Internal reload path. Late validation must see every candidate in submission
     * order.
     */
    public static void collect(HolderLookup.Provider registries, Consumer<RegisterMachineRecipesEvent> dispatch, BiConsumer<ResourceLocation, MachineRecipeDeclaration> accept) {
        var event = new RegisterMachineRecipesEvent(registries);
        try {
            dispatch.accept(event);
            event.open = false;
            event.declarations.forEach(entry -> accept.accept(entry.getKey(), entry.getValue()));
        } finally {
            event.open = false;
            event.declarations.clear();
        }
    }
}
