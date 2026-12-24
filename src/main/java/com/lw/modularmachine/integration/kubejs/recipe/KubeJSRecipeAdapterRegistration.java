package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.DefinitionNames;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.event.KubeEvent;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Declarative CRT-style adapter builders for one server-script generation. */
public final class KubeJSRecipeAdapterRegistration implements KubeEvent {

    private final Map<ResourceLocation, List<RecipeAdapterImport>> declarations = new LinkedHashMap<>();
    private final HolderLookup.Provider registries;
    private final Thread registrationThread = Thread.currentThread();
    private boolean open = true;

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public KubeJSRecipeAdapterRegistration(HolderLookup.Provider registries) {
        this.registries = Objects.requireNonNull(registries);
    }

    public KubeJSRecipeAdapterBuilder create(String machineName, String adapterName) {
        requireOpen();
        try {
            var machine = identifier(machineName, "machine");
            var adapter = identifier(adapterName, "adapter");
            return new KubeJSRecipeAdapterBuilder(this, machine, adapter, defaultImportId(adapter));
        } catch (IllegalArgumentException invalid) {
            RecipeRejections.warn("KubeJS import", machineName, adapterName, "create", invalid.getMessage());
            return new KubeJSRecipeAdapterBuilder(this, null, null, null);
        }
    }

    private static String defaultImportId(ResourceLocation adapter) {
        String path = adapter.getPath().replace('/', '_');
        String name = adapter.getNamespace().equals("minecraft") ? path : adapter.getNamespace() + "_" + path;
        if (DefinitionNames.validLocalId(name)) {
            return name;
        }
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(adapter.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }

    void register(ResourceLocation machine, RecipeAdapterImport declaration, RecipeScriptCallbacks.AdapterBindings bindings) {
        requireOpen();
        // A different source with the same local ID may still be needed if an
        // earlier source machine is unknown or its edge belongs to a cycle.
        var imports = declarations.computeIfAbsent(machine, ignored -> new ArrayList<>());
        RecipeScriptCallbacks.captureAdapter(declaration, bindings);
        imports.add(declaration);
    }

    ResourceLocation identifier(String value, String field) {
        var id = value == null ? null : ResourceLocation.tryParse(value);
        if (id == null || id.getPath().isEmpty()) {
            throw reject("Invalid recipe adapter " + field + " ID: " + value);
        }

        return id;
    }

    void requireOpen() {
        if (Thread.currentThread() != registrationThread) {
            throw new IllegalStateException("Recipe adapter registration used outside its creating thread");
        }
        if (!open) {
            throw new IllegalStateException("Recipe adapter registration is closed");
        }
    }

    IllegalArgumentException reject(String reason) {
        return new IllegalArgumentException(reason);
    }

    long integer(Number value, String field, long minimum, long maximum) {
        requireOpen();
        try {
            if (ExactIntegers.unsafeFloatingInteger(value)) {
                throw reject("Large recipe adapter " + field + " values require an exact decimal string");
            }
            long result = ExactIntegers.longValueExact(value);
            if (result < minimum || result > maximum) {
                throw reject("Recipe adapter " + field + " is outside its integer range");
            }
            return result;
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw reject("Recipe adapter " + field + " requires an exact integer");
        } catch (NullPointerException missing) {
            throw reject("Recipe adapter " + field + " is missing");
        }
    }

    HolderLookup.Provider registries() {
        return registries;
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public void seal() {
        if (Thread.currentThread() != registrationThread) {
            throw new IllegalStateException("Recipe adapter registration used outside its creating thread");
        }
        open = false;
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public Map<ResourceLocation, List<RecipeAdapterImport>> snapshot() {
        if (open) {
            throw new IllegalStateException("Recipe adapter registration must be sealed before snapshot");
        }
        var snapshot = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        declarations.forEach((machine, imports) -> snapshot.put(machine, List.copyOf(imports)));

        return Map.copyOf(snapshot);
    }
}
