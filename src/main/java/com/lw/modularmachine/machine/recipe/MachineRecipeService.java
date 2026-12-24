package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset.LockStatus;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Validated candidates are staged by prospective RecipeManager; only current
 * resources gain live authority.
 */
public final class MachineRecipeService {

    private static final Map<RecipeManager, Prepared> PREPARED = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Published> ACTIVE = new IdentityHashMap<>();

    private record Prepared(
                            long structureEpoch,
                            CheckedRecipeView recipeView,
                            Map<ResourceLocation, RecipeCatalog> catalogs,
                            Map<ResourceLocation, MachineRecipe> definitions,
                            Map<ResourceLocation, RecipeModifierTemplate> templates,
                            MachineRecipeCompiler.Defaults defaults,
                            long recipeAdapterScriptRevision,
                            RecipeScriptCallbacks.Snapshot itemCallbacks) {}

    /**
     * Remembers whether the last observed table contains this generation's
     * validated recipes.
     */
    private static final class CheckedRecipeView {

        private Collection<RecipeHolder<?>> checked;
        private boolean matches;

        boolean matches(RecipeManager manager, Collection<RecipeHolder<?>> view, Map<ResourceLocation, MachineRecipe> definitions) {
            if (view != checked) {
                // Other mods can rebuild the table after reload. All validated machine
                // recipes (including adapter outputs) must still occupy their original IDs.
                var recipes = manager.getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get());
                matches = recipes.size() == definitions.size() && recipes.stream().allMatch(holder -> {
                    var definition = definitions.get(holder.id());
                    var installed = manager.byKey(holder.id()).orElse(null);
                    return holder.value() == definition && installed != null && installed.value() == definition;
                });
                checked = view;
            }
            return matches;
        }
    }

    private MachineRecipeService() {}

    static void stage(RecipeManager manager, RecipeScriptSources.Snapshot scripts, HolderLookup.Provider registries, RecipeAdapterTags tags) {
        var defaults = MachineRecipeCompiler.currentDefaults();
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            ServerThreadGuard.require(server, "Machine recipe catalog accessed");
        }
        // Derive only from the last live publication. None of the previous
        // authority, callback snapshots or contextual catalogs are carried over.
        var previous = server == null ? null : ACTIVE.get(server);
        var previousCatalogs = previous == null ? Map.<ResourceLocation, RecipeCatalog>of() : previous.prepared.catalogs();
        var machines = StructureService.definitionsSnapshot(manager);
        long epoch = StructureService.definitionEpoch(manager);
        var originalRecipes = manager.getRecipes();
        var callbacks = RecipeScriptCallbacks.select(scripts.callbackGeneration());
        var staged = new RecipeCatalogStaging(machines, registries, tags, defaults, previousCatalogs, callbacks);
        staged.ordinary(originalRecipes);
        scripts.declarations().forEach(staged::script);
        RegisterMachineRecipesEvent.collect(registries, NeoForge.EVENT_BUS::post, staged::javaRecipe);
        long adapterRevision = staged.generateImports();
        var catalogs = prepareCatalogs(staged.candidates, staged.definitions, previousCatalogs, registries);
        var candidate = new Prepared(
                epoch,
                new CheckedRecipeView(),
                catalogs,
                Map.copyOf(staged.definitions),
                Map.copyOf(staged.templates),
                defaults,
                adapterRevision,
                callbacks.snapshot());
        if (!RecipeAdapterScriptSources.isCurrent(adapterRevision) || !RecipeScriptCallbacks.isCurrent(candidate.itemCallbacks()) || StructureService.definitionsSnapshot(manager) != machines || StructureService.definitionEpoch(manager) != epoch || manager.getRecipes() != originalRecipes) {
            throw new IllegalStateException("Recipe or machine sources changed during catalog staging");
        }
        // One replacement, even for an empty catalog. No old MMCE holder or
        // callback can fill a gap left by an invalid or removed declaration.
        manager.replaceRecipes(staged.recipeView());
        PREPARED.entrySet().removeIf(
                entry -> entry.getKey() != manager && ACTIVE.values().stream().noneMatch(active -> active.manager == entry.getKey()));
        PREPARED.put(manager, candidate);
    }

    public static Optional<RecipeCatalog> catalogFor(MachineControllerBlockEntity controller) {
        return catalogFor((StructureService.StructureSubject) controller);
    }

    /**
     * Rebuilds only changed machine indexes before the prospective generation can
     * be installed. Candidate identity proves that the same validated data and
     * recipe ID were reused without changing the machine's ranking inputs.
     */
    private static Map<ResourceLocation, RecipeCatalog> prepareCatalogs(Map<ResourceLocation, List<RecipeCandidate<ItemResourceKey>>> candidates, Map<ResourceLocation, MachineRecipe> effective, Map<ResourceLocation, RecipeCatalog> previousCatalogs, HolderLookup.Provider registries) {
        var grouped = new HashMap<ResourceLocation, Map<String, MachineRecipe>>();
        effective.forEach(
                (id, recipe) -> grouped.computeIfAbsent(recipe.machineId(), ignored -> new HashMap<>())
                        .put(id.toString(), recipe));
        var result = new HashMap<ResourceLocation, RecipeCatalog>();
        candidates.forEach((machine, values) -> {
            var previous = previousCatalogs.get(machine);
            if (previous != null && previous.recipes().size() == values.size() && values.stream().allMatch(value -> previous.recipes().candidate(value.id()).orElse(null) == value)) {
                result.put(machine, previous);
                return;
            }
            var definitions = grouped.getOrDefault(machine, Map.of());
            result.put(
                    machine,
                    RecipeCatalog.fromDefinitions(machine, values, definitions, () -> false, null, List.of(), registries));
        });
        return Map.copyOf(result);
    }

    public static Optional<RecipeCatalog> catalogFor(StructureService.StructureSubject owner) {
        return catalogFor(owner, null);
    }

    public static Optional<RecipeCatalog> catalogFor(StructureService.StructureSubject owner, RecipeCatalogRequest request) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        var published = current(level.getServer());
        if (request != null) {
            request.close();
        }
        var base = published == null ? null : published.catalogs.get(owner.structureMachineId());
        if (base == null || base.recipes().size() == 0 || owner instanceof FactoryControllerBlockEntity) {
            return Optional.ofNullable(base);
        }
        if (owner instanceof MachineControllerBlockEntity ordinary) {
            ordinary.refreshUpgradeSources();
            var upgrades = ordinary.upgradeSnapshot();
            if (!ordinary.upgradeSnapshotCurrent(upgrades)) {
                return Optional.empty();
            }
            return contextCatalog(published, owner, base, upgrades.recipeModifiers(), true, request);
        }
        if (!published.durationMultiplier && published.defaults.equals(published.prepared.defaults()) && MachineControllerScriptDataService.modifiers(owner).isEmpty() && StructureService.definition(owner.structureMachineId()).structureModifiers().isEmpty()) {
            return Optional.of(base);
        }

        return contextCatalog(published, owner, base, List.of(), false, request);
    }

    public static Optional<RecipeCatalog> catalogForFactory(FactoryControllerBlockEntity factory, String threadId, RecipeCatalog base) {
        return catalogForFactory(factory, threadId, base, null);
    }

    public static Optional<RecipeCatalog> catalogForFactory(FactoryControllerBlockEntity factory, String threadId, RecipeCatalog base, RecipeCatalogRequest request) {
        if (!(factory.getLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        var published = current(level.getServer());
        if (request != null) {
            request.close();
        }
        var thread = factory.scheduler().channel(threadId);
        if (published == null || thread == null || base == null || published.catalogs.get(factory.machineId()) != base) {
            return Optional.empty();
        }
        if (base.recipes().size() == 0) {
            return Optional.of(base);
        }
        return contextCatalog(published, factory, base, thread.upgradeSnapshot().recipeModifiers(), true, request);
    }

    private static Optional<RecipeCatalog> contextCatalog(Published published, StructureService.StructureSubject owner, RecipeCatalog base, List<RecipeModifier> extraRules, boolean reportFailure, RecipeCatalogRequest request) {
        var level = (ServerLevel) owner.structureLevel();
        var registration = owner.structureRegistration();
        if (registration == null || !registration.canCommit(level)) {
            return Optional.empty();
        }
        var rules = ModifierSequence.concat(
                registration.activeRecipeModifiers(level),
                extraRules,
                MachineControllerScriptDataService.modifiers(owner));
        if (rules.isEmpty() && !published.durationMultiplier && published.defaults.equals(published.prepared.defaults())) {
            return Optional.of(base);
        }
        return published.modified.lookup(base, rules, level.getGameTime(), level.registryAccess(), reportFailure, request);
    }

    public static Optional<MachineRecipe> definition(MinecraftServer server, ResourceLocation id) {
        var published = current(server);
        return published == null ? Optional.empty() : Optional.ofNullable(published.prepared.definitions().get(id));
    }

    public static LockStatus recipeLockStatus(MinecraftServer server, ResourceLocation machineId, String threadId, ResourceLocation recipeId) {
        if (!RecipeExecutionOptions.validRecipeId(recipeId)) {
            return LockStatus.INVALID_ID;
        }
        var published = current(server);
        if (published == null) {
            return LockStatus.UNAVAILABLE;
        }
        var recipe = published.prepared.definitions().get(recipeId);
        if (recipe == null) {
            return LockStatus.MISSING;
        }
        if (!recipe.machineId().equals(machineId)) {
            return LockStatus.WRONG_MACHINE;
        }
        return FactoryThreadPreset.lockStatus(machineId, threadId, recipeId, recipe.executionOptions());
    }

    /** Resolves conditional ingredient rules from the original declaration once. */
    public static Optional<MachineRecipe> resolveIngredientSource(StructureService.StructureSubject owner, RecipeCatalog catalog, ResourceLocation id, List<RecipeModifier> extraRules) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        var published = current(level.getServer());
        if (published == null || catalog == null || !catalog.isCurrent() || published.catalogs.get(owner.structureMachineId()) != catalog.root() || catalog.recipes().candidate(id.toString()).isEmpty()) {
            return Optional.empty();
        }
        var registration = owner.structureRegistration();
        if (registration == null || !registration.canCommit(level)) {
            return Optional.empty();
        }
        var structuralRules = registration.activeRecipeModifiers(level);
        var context = catalog.contextRules();
        if (owner instanceof FactoryControllerBlockEntity) {
            if (context.size() < structuralRules.size() || !context.subList(0, structuralRules.size()).equals(structuralRules)) {
                return Optional.empty();
            }
        } else {
            List<RecipeModifier> expected = structuralRules;
            if (owner instanceof MachineControllerBlockEntity ordinary) {
                var upgrades = ordinary.upgradeSnapshot();
                if (!ordinary.upgradeSnapshotCurrent(upgrades)) {
                    return Optional.empty();
                }
                expected = ModifierSequence.concat(expected, upgrades.recipeModifiers());
            }
            expected = ModifierSequence.concat(expected, MachineControllerScriptDataService.modifiers(owner));
            if (!context.equals(expected)) {
                return Optional.empty();
            }
        }
        var template = published.prepared.templates().get(id);
        if (template == null) {
            return Optional.empty();
        }
        var rules = ModifierSequence.concat(context, extraRules);
        var result = template.resolve(rules, published.durationMultiplier, published.defaults);
        return catalog.isCurrent() && result.machineId().equals(owner.structureMachineId()) ? Optional.of(result) : Optional
                .empty();
    }

    /** Internal cross-package access for recipe orchestration. */
    public static Optional<MachineRecipe> definitionForStart(MachineControllerBlockEntity controller, RecipeStartPlan plan) {
        return definitionForStart((StructureService.StructureSubject) controller, plan);
    }

    public static Optional<MachineRecipe> definitionForStart(StructureService.StructureSubject owner, RecipeStartPlan plan) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        var published = current(level.getServer());
        var id = ResourceLocation.tryParse(plan.recipe().id());
        if (published == null || id == null || published.catalogs.get(owner.structureMachineId()) != plan.catalog().root() || !plan.catalog().isCurrent() || !plan.inputPreparationCurrent() || plan.catalog().recipes().candidate(plan.recipe().id()).orElse(null) != plan.catalogCandidate()) {
            return Optional.empty();
        }
        var registration = owner.structureRegistration();
        if (registration == null || !registration.canCommit(level)) {
            return Optional.empty();
        }
        var structuralRules = registration.activeRecipeModifiers(level);
        var context = plan.catalog().contextRules();
        if (owner instanceof FactoryControllerBlockEntity) {
            if (context.size() < structuralRules.size() || !context.subList(0, structuralRules.size()).equals(structuralRules)) {
                return Optional.empty();
            }
        } else if (owner instanceof MachineControllerBlockEntity ordinary) {
            var upgrades = ordinary.upgradeSnapshot();
            var expected = ModifierSequence
                    .concat(structuralRules, upgrades.recipeModifiers(), MachineControllerScriptDataService.modifiers(owner));
            if (!ordinary.upgradeSnapshotCurrent(upgrades) || !context.equals(expected)) {
                return Optional.empty();
            }
        } else {
            var expected = new ArrayList<>(structuralRules);
            expected.addAll(MachineControllerScriptDataService.modifiers(owner));
            if (!context.equals(expected)) {
                return Optional.empty();
            }
        }
        var definition = plan.preparedInputDefinition().orElseGet(() -> plan.catalog().definition(id.toString()));
        if (definition == null && plan.catalog().root() == plan.catalog()) {
            definition = published.prepared.definitions().get(id);
        }
        return definition != null && definition.machineId().equals(owner.structureMachineId()) ? Optional
                .of(definition) : Optional.empty();
    }

    /**
     * Internal successful publication watermark. Failed candidates leave it
     * untouched.
     */
    public static long publicationRevision(MinecraftServer server) {
        var published = ACTIVE.get(server);
        return published == null ? 0 : published.revision;
    }

    /**
     * Internal read-only result for the request that just finished. Never publishes
     * or rescans recipes.
     */
    public record PublishedCounts(int machines, int recipes) {}

    public static Optional<PublishedCounts> publishedCounts(MinecraftServer server, long previousRevision) {
        ServerThreadGuard.require(server, "Recipe reload result");
        var manager = server.getRecipeManager();
        var published = ACTIVE.get(server);
        if (published == null || published.revision <= previousRevision || published.manager != manager || published.prepared != PREPARED.get(manager) || published.recipeView != manager.getRecipes() || !published.isCurrent()) {
            return Optional.empty();
        }
        return Optional.of(new PublishedCounts(published.catalogs.size(), published.prepared.definitions().size()));
    }

    private static Published current(MinecraftServer server) {
        ServerThreadGuard.require(server, "Machine recipe catalog accessed");
        var manager = server.getRecipeManager();
        var prepared = PREPARED.get(manager);
        if (prepared == null) {
            return null;
        }
        var view = manager.getRecipes();
        if (!prepared.recipeView().matches(manager, view, prepared.definitions())) {
            return null;
        }
        var published = ACTIVE.get(server);
        boolean alreadyPublished = published != null && published.manager == manager && published.prepared == prepared;
        // Declaration revisions guard new publication, not the authority of a catalog
        // already installed before a later script generation failed validation.
        if (!alreadyPublished && (!RecipeAdapterScriptSources.isCurrent(prepared.recipeAdapterScriptRevision()) || !RecipeScriptCallbacks.isCurrent(prepared.itemCallbacks()))) {
            return null;
        }
        // A recipe listener can finish before a later resource listener rejects
        // the reload. Commit the paired structure generation only after this
        // manager has become the server's live manager.
        try {
            StructureService.commitStagedDefinitions(server, manager);
        } catch (IllegalStateException stale) {
            return null;
        }
        if (prepared.structureEpoch() != StructureService.definitionEpoch()) {
            return null;
        }
        boolean durationMultiplier = MachineConfig.durationMultiplierEnabled();
        var defaults = MachineRecipeCompiler.currentDefaults();
        if (alreadyPublished && published.recipeView == view && published.durationMultiplier == durationMultiplier && published.defaults.equals(defaults)) {
            return published;
        }
        var next = new Published(server, manager, prepared, view, durationMultiplier, defaults);
        if (!alreadyPublished) {
            RecipeScriptCallbacks.install(prepared.itemCallbacks());
        }
        ACTIVE.put(server, next);
        PatternProductionService.recipesPublished();
        return next;
    }

    /**
     * Restore the last published recipe table when this listener rejects a
     * prospective generation after RecipeManager has already applied it.
     *
     * <p>
     * The published catalog remains authoritative; rebuilding the manager view only
     * re-establishes the identity fence used by {@link #current}.
     * </p>
     */
    static void retainPublishedAfterRejection(RecipeManager manager) {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        ServerThreadGuard.require(server, "Recipe catalog rejection recovery");
        var published = ACTIVE.get(server);
        if (published == null || published.manager != manager) {
            return;
        }
        manager.replaceRecipes(published.retainedRecipes);
        published.recipeView = manager.getRecipes();
    }

    private static final class Published {

        final long revision;
        final MinecraftServer server;
        final RecipeManager manager;
        final Prepared prepared;
        final List<RecipeHolder<?>> retainedRecipes;
        Collection<RecipeHolder<?>> recipeView;
        final boolean durationMultiplier;
        final MachineRecipeCompiler.Defaults defaults;
        final Map<ResourceLocation, RecipeCatalog> catalogs;
        final ModifiedRecipeCatalogCache modified;

        Published(MinecraftServer server, RecipeManager manager, Prepared prepared, Collection<RecipeHolder<?>> recipeView, boolean durationMultiplier, MachineRecipeCompiler.Defaults defaults) {
            revision = Math.incrementExact(publicationRevision(server));
            this.server = server;
            this.manager = manager;
            this.prepared = prepared;
            // Recovery owns an immutable snapshot, while the publication cache must
            // retain the actual manager view identity. A snapshot is never that view.
            retainedRecipes = List.copyOf(recipeView);
            this.recipeView = recipeView;
            this.durationMultiplier = durationMultiplier;
            this.defaults = defaults;
            modified = new ModifiedRecipeCatalogCache(prepared.templates(), durationMultiplier, defaults);
            var values = new HashMap<ResourceLocation, RecipeCatalog>();
            prepared.catalogs().forEach((machine, catalog) -> values.put(machine, catalog.publish(this::isCurrent)));
            catalogs = Map.copyOf(values);
        }

        boolean isCurrent() {
            ServerThreadGuard.require(server, "Machine recipe catalog accessed");
            var liveView = manager.getRecipes();
            boolean recipeTableCurrent = liveView == recipeView || prepared.recipeView().matches(manager, liveView, prepared.definitions());
            if (recipeTableCurrent && liveView != recipeView) {
                recipeView = liveView;
            }
            return ACTIVE.get(server) == this && PREPARED.get(manager) == prepared && server.getRecipeManager() == manager && recipeTableCurrent && MachineConfig.durationMultiplierEnabled() == durationMultiplier && MachineRecipeCompiler.currentDefaults().equals(defaults) && StructureService.definitionEpoch() == prepared.structureEpoch();
        }
    }

    @SubscribeEvent
    public static void addReloadListener(AddReloadListenerEvent event) {
        event.addListener(new MachineRecipeReloadListener(event.getServerResources().getRecipeManager()));
    }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        current(event.getServer());
    }

    @SubscribeEvent
    public static void sync(OnDatapackSyncEvent event) {
        current(event.getPlayerList().getServer());
    }

    @SubscribeEvent
    public static void retireIdleCatalogs(ServerTickEvent.Post event) {
        var published = ACTIVE.get(event.getServer());
        if (published != null) {
            published.modified.retireIdle(event.getServer().overworld().getGameTime());
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        ACTIVE.remove(event.getServer());
        PREPARED.clear();
        RecipeScriptSources.clear();
        RecipeScriptCallbacks.reset();
        RecipeAdapterScriptSources.clear();
        TickOutputWork.clear();
    }
}
