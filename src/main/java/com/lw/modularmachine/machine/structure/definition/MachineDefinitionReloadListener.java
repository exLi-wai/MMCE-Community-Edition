package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.common.conditions.ICondition;
import net.neoforged.neoforge.resource.ContextAwareReloadListener;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.JsonOps;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * IO/validation -> server-owned descriptor capture -> pure compilation ->
 * barrier -> atomic apply.
 */
public final class MachineDefinitionReloadListener extends ContextAwareReloadListener implements PreparableReloadListener {

    private static final Logger LOGGER = LogUtils.getLogger();
    private final RecipeManager target;
    private final Supplier<Path> configurationDirectory;

    /** Internal reload listener wired by the structure service. */
    public MachineDefinitionReloadListener(RecipeManager target) {
        this(target, MachineDefinitionConfig::ensureDirectory);
    }

    MachineDefinitionReloadListener(RecipeManager target, Supplier<Path> configurationDirectory) {
        this.target = target;
        this.configurationDirectory = configurationDirectory;
    }

    private record Inputs(
                          Map<ResourceLocation, JsonElement> roots,
                          List<StateOrientationAdapters.BlockReference> references) {}

    private record Captured(
                            Map<ResourceLocation, JsonElement> roots,
                            StateOrientationAdapters.RegistrySnapshot registry,
                            MachineDefinitionDefaults defaults) {}

    private record Candidate(
                             Map<ResourceLocation, MachineDefinition> definitions,
                             MachineDefinitionDefaults defaults,
                             MachineDefinitionScripts.Snapshot scripts) {}

    private record Prepared(Candidate candidate, Throwable failure) {}

    @Override
    public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resources, ProfilerFiller prepareProfiler, ProfilerFiller applyProfiler, Executor backgroundExecutor, Executor gameExecutor) {
        var server = ServerLifecycleHooks.getCurrentServer();
        var scripts = MachineDefinitionScripts.snapshot();
        return CompletableFuture
                .supplyAsync(
                        () -> MachineDefinitionScripts.compile(scripts, () -> readInputs(resources, scripts)),
                        backgroundExecutor)
                .thenApplyAsync(MachineDefinitionReloadListener::capture, gameExecutor)
                .thenApplyAsync(
                        captured -> new Candidate(
                                MachineDefinitionScripts.compile(scripts, () -> compile(captured)),
                                captured.defaults(),
                                scripts),
                        backgroundExecutor)
                .handle((candidate, failure) -> new Prepared(candidate, unwrap(failure))).thenCompose(barrier::wait)
                .thenAcceptAsync(prepared -> apply(server, prepared), gameExecutor);
    }

    private void apply(MinecraftServer server, Prepared prepared) {
        // A prior resource reload can fail in a listener after this listener has
        // staged its candidate. Never let that abandoned candidate bleed into the
        // next attempt, even when the recipe listener is skipped by the failure.
        StructureService.discardStagedDefinitions(target);
        if (server != ServerLifecycleHooks.getCurrentServer() || (server != null && server.isStopped())) {
            throw new IllegalStateException("Server changed during machine definition reload");
        }
        var candidate = prepared.candidate();
        var failure = prepared.failure();
        if (failure == null && (!candidate.defaults().equals(MachineDefinitionDefaults.capture()) || !MachineDefinitionScripts.current(candidate.scripts()))) {
            failure = new IllegalStateException(
                    "Machine defaults or script declarations changed during reload; reload again to publish a consistent generation");
        }
        if (failure != null) {
            if (failure instanceof Error || !StructureService.keepDefinitionsAfterRejection(server, target, failure)) {
                throw new CompletionException(failure);
            }
            LOGGER.warn("Keeping the previous machine definition generation after reload rejected the candidate", failure);
            return;
        }
        StructureService.stageDefinitions(server, target, candidate.definitions());
    }

    private static Throwable unwrap(Throwable failure) {
        var cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /** Editing validates every sibling before replacing a file, even when ordinary loading would skip it. */
    public static Map<ResourceLocation, MachineDefinition> compileCandidate(Map<ResourceLocation, JsonElement> data, StateOrientationAdapters.RegistrySnapshot snapshot) {
        return compileCandidate(data, snapshot, MachineDefinitionDefaults.capture());
    }

    public static Map<ResourceLocation, MachineDefinition> compileCandidate(Map<ResourceLocation, JsonElement> data, StateOrientationAdapters.RegistrySnapshot snapshot, MachineDefinitionDefaults defaults) {
        var candidate = new LinkedHashMap<ResourceLocation, MachineDefinition>();
        new TreeMap<>(data).forEach((id, root) -> candidate.put(id, compileDefinition(id, root, snapshot, defaults)));

        return Map.copyOf(candidate);
    }

    private static MachineDefinition compileDefinition(ResourceLocation id, JsonElement root, StateOrientationAdapters.RegistrySnapshot snapshot, MachineDefinitionDefaults defaults) {
        if (!root.isJsonObject()) {
            throw new JsonParseException(id + ": $: Expected object");
        }
        var definition = MachineDefinitionParser.parse(id, root.getAsJsonObject(), snapshot, defaults);
        var compilation = definition.orientationCompilation();
        if (!compilation.diagnostics().isEmpty()) {
            LOGGER.warn(
                    "Machine {} supports {}/{} requested orientations; {} diagnostics retained (truncated={})",
                    id,
                    Integer.bitCount(compilation.allowedMask()),
                    Integer.bitCount(definition.orientationPolicy().requestedMask()),
                    compilation.diagnostics().size(),
                    compilation.diagnosticsTruncated());
            for (var diagnostic : compilation.diagnostics()) {
                LOGGER.debug("Machine orientation detail: {}", diagnostic);
            }
        }

        return definition;
    }

    private Inputs readInputs(ResourceManager resources, MachineDefinitionScripts.Snapshot scripts) {
        var sources = new LinkedHashMap<ResourceLocation, JsonElement>();
        try {
            var configuration = MachineDefinitionFiles.readDefinitions(configurationDirectory.get(), null);
            sources.putAll(new TreeMap<>(configuration.roots()));
        } catch (IOException failure) {
            throw new JsonParseException("Failed reading machine definition directory: " + failure.getMessage(), failure);
        }
        // Process production definitions first so fixtures cannot displace them or consume their budget.
        readGameTestFixtures(resources).forEach((id, root) -> {
            if (sources.putIfAbsent(id, root) != null) {
                LOGGER.warn("Skipping duplicate GameTest machine definition fixture {}", id);
            }
        });
        for (var id : scripts.declarations().keySet()) {
            if (!sources.containsKey(id)) {
                LOGGER.warn("Skipping machine script for {} because its JSON definition is unavailable", id);
            }
        }

        var references = new ArrayList<StateOrientationAdapters.BlockReference>();
        var budget = new MachinePartParser.DefinitionCost(0, 0);
        var iterator = sources.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var id = entry.getKey();
            var root = entry.getValue();
            try {
                scripts.applyTo(id, root);
                var collected = MachineDefinitionParser.collectReferences(Map.of(id, root));
                budget = budget.plus(collected.cost(), id + ": $");
                references.addAll(collected.references());
            } catch (RuntimeException invalid) {
                MachineDefinitionFiles.warnSkipped(id.toString(), invalid);
                iterator.remove();
            }
        }

        return new Inputs(sources, references);
    }

    private static Captured capture(Inputs inputs) {
        var registry = StateOrientationAdapters.capture(inputs.references());

        return new Captured(inputs.roots(), registry, MachineDefinitionDefaults.capture());
    }

    private static Map<ResourceLocation, MachineDefinition> compile(Captured captured) {
        var definitions = new LinkedHashMap<ResourceLocation, MachineDefinition>();
        captured.roots().forEach((id, root) -> {
            try {
                definitions.put(id, compileDefinition(id, root, captured.registry(), captured.defaults()));
            } catch (RuntimeException invalid) {
                MachineDefinitionFiles.warnSkipped(id.toString(), invalid);
            }
        });

        return Map.copyOf(definitions);
    }

    private static Map<ResourceLocation, JsonElement> readGameTestFixtures(ResourceManager resources) {
        boolean gameTestEnabled = Arrays.stream(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .map(String::trim).anyMatch(ModularMachine.MODID::equals);
        if (!gameTestEnabled) {
            return Map.of();
        }
        var converter = new FileToIdConverter("mmcece/machines", ".json");
        Map<ResourceLocation, JsonElement> result = new TreeMap<>();
        var fixtures = converter.listMatchingResources(resources);
        for (var entry : fixtures.entrySet()) {
            ResourceLocation id = converter.fileToId(entry.getKey());
            if (!id.getPath().startsWith("test_") && !id.getPath().equals("transformer")) {
                continue;
            }
            try (var reader = entry.getValue().openAsReader()) {
                var fixture = JsonIO.parseObject(reader);
                var conditions = fixture.remove("neoforge:conditions");
                if (conditions == null || ICondition.LIST_CODEC.parse(JsonOps.INSTANCE, conditions).getOrThrow().stream()
                        .allMatch(condition -> condition.test(ICondition.IContext.EMPTY))) {
                    result.put(id, fixture);
                }
            } catch (IOException | RuntimeException exception) {
                MachineDefinitionFiles.warnSkipped(entry.getKey().toString(), exception);
            }
        }
        return result;
    }
}
