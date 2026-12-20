package com.lw.modularmachine.machine.recipe;

import java.util.stream.Stream;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.recipe.adapter.compilation.RecipeAdapterImports;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import net.neoforged.neoforge.server.ServerLifecycleHooks;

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
      RecipeScriptCallbacks.Snapshot itemCallbacks) {
  }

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

  private MachineRecipeService() {
  }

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
    var originalRecipes = manager.getRecipes();
    var sources = new LinkedHashMap<>(scripts.declarations());
    var javaRecipes = RegisterMachineRecipesEvent.collect(registries, NeoForge.EVENT_BUS::post);
    javaRecipes.forEach((id, source) -> {
      if (sources.putIfAbsent(id, source) != null || manager.byKey(id).isPresent()) {
        throw new IllegalArgumentException(id + ": Java machine recipe collides with an existing recipe");
      }
    });
    var machines = StructureService.definitionsSnapshot(manager);
    // KubeJS may explicitly replace an ordinary recipe by ID. Only the staged
    // view changes until all declarations, adapters and callbacks are valid.
    var recipeCandidates = new ArrayList<RecipeHolder<?>>(originalRecipes.size() + sources.size());
    for (var holder : originalRecipes) {
      if (holder.value().getType() == MachineRecipeRegistries.ITEM_TYPE.get()) {
        throw new IllegalArgumentException(holder.id() + ": Unregistered machine recipe holder");
      }
      if (!scripts.declarations().containsKey(holder.id())) {
        recipeCandidates.add(holder);
      }
    }
    sources.forEach((id, source) -> {
      if (!machines.containsKey(source.machineId())) {
        throw new IllegalArgumentException(id + ": Unknown machine " + source.machineId());
      }
      recipeCandidates.add(new RecipeHolder<>(id, MachineRecipeCompiler.compile(source)));
    });
    var imports = RecipeAdapterImports.generate(recipeCandidates, machines, registries, tags, sources);
    sources.putAll(imports.sources());
    var candidates = new HashMap<ResourceLocation, List<RecipeCandidate<ItemResourceKey>>>();
    var effective = new LinkedHashMap<ResourceLocation, MachineRecipe>();
    var templates = new LinkedHashMap<ResourceLocation, RecipeModifierTemplate>();
    for (var entry : sources.entrySet()) {
      // Resolve against this reload's tags before templates and indexes are built.
      var source = RecipeItemMatcherCompilation.resolve(entry.getValue(), tags);
      var original = MachineRecipeCompiler.compile(source);
      var machine = machines.get(original.machineId());
      if (machine == null) {
        throw new IllegalArgumentException(entry.getKey() + ": Unknown machine " + original.machineId());
      }
      var recipe = original;
      var template = new RecipeModifierTemplate(source, machine.recipeModifiers(), machine.failureAction());
      templates.put(entry.getKey(), template);
      var inheritedFailure = machine.failureAction() == null ? defaults.failureAction() : machine.failureAction();
      if (!machine.recipeModifiers().isEmpty()
          || original.parallelized() != source.parallelized().orElse(defaults.parallelized())
          || original.failureAction() != source.failureAction().orElse(inheritedFailure)) {
        try {
          var resolved = template.resolve(List.of(), false, defaults);
          if (!resolved.sameDefinition(original)) {
            recipe = resolved;
          }
        } catch (RuntimeException invalid) {
          throw new IllegalArgumentException(entry.getKey() + ": Invalid machine recipe modifiers", invalid);
        }
      }
      validatePorts(entry.getKey(), recipe, machine);
      RecipeResourceExecutionRegistry.validateDefinition(entry.getKey(), recipe.resourceData(), registries);
      RecipeTriggeredResources.validateRegistry(recipe.triggeredResources());
      var compiled = reuseCandidate(previousCatalogs.get(recipe.machineId()), entry.getKey(), recipe);
      if (compiled == null) {
        compiled = recipe.compile(entry.getKey(), registries);
      }
      candidates.computeIfAbsent(recipe.machineId(), ignored -> new ArrayList<>()).add(compiled);
      effective.put(entry.getKey(), recipe);
    }
    // A validated machine with no recipes still has a published catalog.
    machines.keySet().forEach(machine -> candidates.putIfAbsent(machine, List.of()));
    var catalogs = prepareCatalogs(candidates, effective, previousCatalogs, registries);
    if (!RecipeAdapterScriptSources.isCurrent(imports.scriptRevision())) {
      throw new IllegalStateException("Recipe adapter scripts changed before recipe publication");
    }
    var itemCallbacks = RecipeScriptCallbacks
        .snapshot(scripts.callbackGeneration(), scripts.declarations().keySet(), imports.preparation());
    if (!effective.isEmpty()) {
      recipeCandidates.removeIf(holder -> holder.value() instanceof MachineRecipe);
      effective.forEach((id, recipe) -> recipeCandidates.add(new RecipeHolder<>(id, recipe)));
      manager.replaceRecipes(recipeCandidates);
    }
    var candidate = new Prepared(
        StructureService.definitionEpoch(manager),
        new CheckedRecipeView(),
        catalogs,
        Map.copyOf(effective),
        Map.copyOf(templates),
        defaults,
        imports.scriptRevision(),
        itemCallbacks);
    PREPARED.entrySet().removeIf(
        entry -> entry.getKey() != manager
            && ACTIVE.values().stream().noneMatch(active -> active.manager == entry.getKey()));
    PREPARED.put(manager, candidate);
  }

  public static Optional<RecipeCatalog> catalogFor(MachineControllerBlockEntity controller) {
    return catalogFor((StructureService.StructureSubject) controller);
  }

  private static RecipeCandidate<ItemResourceKey> reuseCandidate(RecipeCatalog previous, ResourceLocation id, MachineRecipe recipe) {
    if (previous == null || !recipe.hasReusableIndexData()) {
      return null;
    }
    var key = id.toString();
    var definition = previous.definition(key);
    return definition != null && recipe.sameDefinition(definition) && definition.hasReusableIndexData() ? previous
        .recipes().candidate(key).orElseThrow() : null;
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
      if (previous != null
          && previous.recipes().size() == values.size()
          && values.stream().allMatch(value -> previous.recipes().candidate(value.id()).orElse(null) == value)) {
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
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return Optional.empty();
    }
    var published = current(level.getServer());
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
      return contextCatalog(published, owner, base, upgrades.recipeModifiers(), true);
    }
    if (!published.durationMultiplier
        && published.defaults.equals(published.prepared.defaults())
        && MachineControllerScriptDataService.revision(owner) == 0
        && StructureService.definition(owner.structureMachineId()).structureModifiers().isEmpty()) {
      return Optional.of(base);
    }

    return contextCatalog(published, owner, base, List.of(), false);
  }

  static void validatePorts(ResourceLocation id, MachineRecipe recipe, MachineDefinition machine) {
    for (var requirement : recipe.interfaceInputs()) {
      if (!machine.interfaceTypes().containsKey(requirement.type())
          || Stream
              .concat(
                  machine.declarationParts().stream(),
                  machine.structureModifiers().stream().filter(group -> group.allowReplacement())
                      .flatMap(group -> group.conditions().stream()))
              .noneMatch(part -> part.automaticInterface() || part.interfaceType().equals(requirement.type()))) {
        throw new IllegalArgumentException(id + ": Missing declared smart interface type/part " + requirement.type());
      }
    }
    // Resource roles/selectors are runtime requirements. A valid recipe may be
    // registered before its machine has the required physical resource parts.
  }

  public static Optional<RecipeCatalog> catalogForFactory(FactoryControllerBlockEntity factory, String threadId, RecipeCatalog base) {
    if (!(factory.getLevel() instanceof ServerLevel level)) {
      return Optional.empty();
    }
    var published = current(level.getServer());
    var thread = factory.scheduler().channel(threadId);
    if (published == null || thread == null || base == null || published.catalogs.get(factory.machineId()) != base) {
      return Optional.empty();
    }
    if (base.recipes().size() == 0) {
      return Optional.of(base);
    }
    return contextCatalog(published, factory, base, thread.upgradeSnapshot().recipeModifiers(), true);
  }

  private static Optional<RecipeCatalog> contextCatalog(Published published, StructureService.StructureSubject owner, RecipeCatalog base, List<RecipeModifier> extraRules, boolean reportFailure) {
    var level = (ServerLevel) owner.structureLevel();
    var registration = owner.structureRegistration();
    if (registration == null || !registration.canCommit(level)) {
      return Optional.empty();
    }
    var rules = ModifierSequence.concat(
        registration.activeRecipeModifiers(level),
        extraRules,
        MachineControllerScriptDataService.modifiers(owner));
    long scriptRevision = MachineControllerScriptDataService.revision(owner);
    if (rules.isEmpty()
        && !published.durationMultiplier
        && scriptRevision == 0
        && published.defaults.equals(published.prepared.defaults())) {
      return Optional.of(base);
    }
    // Untouched controller data keeps the existing shared rule-signature cache.
    var scriptOwner = scriptRevision == 0 ? null : owner;
    var key = new ModifierCatalogKey(owner.structureMachineId(), rules, scriptOwner, scriptRevision);
    long tick = level.getGameTime();
    var pending = published.compiling;
    if (!pending.isEmpty() && tick - pending.firstEntry().getValue().lastAccess() > Published.IDLE_TICKS) {
      pending.pollFirstEntry();
    }
    var completed = published.completed.getIfPresent(key);
    if (completed != null) {
      return completed.resolve(reportFailure);
    }
    // Searches and start plans compare catalog identity. Reuse a live result
    // even when the cache has already released its strong reference.
    var live = published.liveCatalogs.get(key);
    if (live != null) {
      return Optional.of(live);
    }
    var compiler = pending.get(key);
    if (compiler == null) {
      compiler = new ModifiedRecipeCatalogCompiler(
          base,
          StructureService.definition(owner.structureMachineId()),
          published.prepared.templates(),
          rules,
          published.durationMultiplier,
          () -> base.isCurrent()
              && (scriptOwner == null || MachineControllerScriptDataService.revision(scriptOwner) == scriptRevision),
          published.defaults);
      pending.put(key, compiler);
    }
    compiler.advance(tick, level.registryAccess());
    if (compiler.result() == null && !compiler.failed()) {
      return Optional.empty();
    }
    pending.remove(key);
    if (compiler.result() != null) {
      published.liveCatalogs.put(key, compiler.result());
    }
    completed = new CompletedCatalog(compiler.result(), compiler.retainedWeight());
    published.completed.put(key, completed);
    return completed.resolve(reportFailure);
  }

  private record CompletedCatalog(RecipeCatalog catalog, int weight) {
    Optional<RecipeCatalog> resolve(boolean reportFailure) {
      if (catalog == null && reportFailure) {
        throw new UpgradeRecipeCheckHandlers.FailedException();
      }
      return Optional.ofNullable(catalog);
    }
  }

  private record ModifierCatalogKey(
      ResourceLocation machine,
      List<RecipeModifier> rules,
      StructureService.StructureSubject scriptOwner,
      long scriptRevision) {
    private ModifierCatalogKey {
      rules = ModifierSequence.freeze(rules);
    }
  }

  /**
   * Internal controller-local revocation; paid runs retain their frozen recipe.
   */
  public static void invalidateControllerScriptData(StructureService.StructureSubject owner) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return;
    }
    ServerThreadGuard.require(level, "Controller recipe context invalidated");
    var published = ACTIVE.get(level.getServer());
    if (published != null) {
      published.compiling.keySet().removeIf(key -> key.scriptOwner() == owner);
      published.completed.asMap().keySet().removeIf(key -> key.scriptOwner() == owner);
      published.liveCatalogs.keySet().removeIf(key -> key.scriptOwner() == owner);
    }
  }

  public static Optional<MachineRecipe> definition(MinecraftServer server, ResourceLocation id) {
    var published = current(server);
    return published == null ? Optional.empty() : Optional.ofNullable(published.prepared.definitions().get(id));
  }

  public static Optional<Boolean> recipeBelongsTo(MinecraftServer server, ResourceLocation machineId, ResourceLocation recipeId) {
    var published = current(server);
    if (published == null) {
      return Optional.empty();
    }
    var recipe = published.prepared.definitions().get(recipeId);
    return Optional.of(recipe != null && recipe.machineId().equals(machineId));
  }

  /** Resolves conditional ingredient rules from the original declaration once. */
  public static Optional<MachineRecipe> resolveIngredientSource(StructureService.StructureSubject owner, RecipeCatalog catalog, ResourceLocation id, List<RecipeModifier> extraRules) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return Optional.empty();
    }
    var published = current(level.getServer());
    if (published == null
        || catalog == null
        || !catalog.isCurrent()
        || published.catalogs.get(owner.structureMachineId()) != catalog.root()
        || catalog.recipes().candidate(id.toString()).isEmpty()) {
      return Optional.empty();
    }
    var registration = owner.structureRegistration();
    if (registration == null || !registration.canCommit(level)) {
      return Optional.empty();
    }
    var structuralRules = registration.activeRecipeModifiers(level);
    var context = catalog.contextRules();
    if (owner instanceof FactoryControllerBlockEntity) {
      if (context.size() < structuralRules.size()
          || !context.subList(0, structuralRules.size()).equals(structuralRules)) {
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
    if (published == null
        || id == null
        || published.catalogs.get(owner.structureMachineId()) != plan.catalog().root()
        || !plan.catalog().isCurrent()
        || !plan.inputPreparationCurrent()
        || plan.catalog().recipes().candidate(plan.recipe().id()).orElse(null) != plan.catalogCandidate()) {
      return Optional.empty();
    }
    var registration = owner.structureRegistration();
    if (registration == null || !registration.canCommit(level)) {
      return Optional.empty();
    }
    var structuralRules = registration.activeRecipeModifiers(level);
    var context = plan.catalog().contextRules();
    if (owner instanceof FactoryControllerBlockEntity) {
      if (context.size() < structuralRules.size()
          || !context.subList(0, structuralRules.size()).equals(structuralRules)) {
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

  private static Published current(MinecraftServer server) {
    ServerThreadGuard.require(server, "Machine recipe catalog accessed");
    var manager = server.getRecipeManager();
    var prepared = PREPARED.get(manager);
    if (prepared == null) {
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
    var view = manager.getRecipes();
    if (!prepared.recipeView().matches(manager, view, prepared.definitions())) {
      return null;
    }
    var published = ACTIVE.get(server);
    boolean alreadyPublished = published != null && published.manager == manager && published.prepared == prepared;
    // Declaration revisions guard new publication, not the authority of a catalog
    // already installed before a later script generation failed validation.
    if (!alreadyPublished
        && (!RecipeAdapterScriptSources.isCurrent(prepared.recipeAdapterScriptRevision())
            || !RecipeScriptCallbacks.isCurrent(prepared.itemCallbacks()))) {
      return null;
    }
    boolean durationMultiplier = MachineConfig.durationMultiplierEnabled();
    var defaults = MachineRecipeCompiler.currentDefaults();
    if (alreadyPublished
        && published.recipeView == view
        && published.durationMultiplier == durationMultiplier
        && published.defaults.equals(defaults)) {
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
    static final int RETAINED_BYTES = 64 * 1024 * 1024;
    static final int IDLE_TICKS = 200;
    final long revision;
    final MinecraftServer server;
    final RecipeManager manager;
    final Prepared prepared;
    final List<RecipeHolder<?>> retainedRecipes;
    Collection<RecipeHolder<?>> recipeView;
    final boolean durationMultiplier;
    final MachineRecipeCompiler.Defaults defaults;
    final Map<ResourceLocation, RecipeCatalog> catalogs;
    final Cache<ModifierCatalogKey, CompletedCatalog> completed = CacheBuilder.newBuilder().concurrencyLevel(1)
        .maximumWeight(RETAINED_BYTES).weigher((ModifierCatalogKey key, CompletedCatalog value) -> value.weight())
        .build();
    final Map<ModifierCatalogKey, RecipeCatalog> liveCatalogs = new MapMaker().weakValues().makeMap();
    final LinkedHashMap<ModifierCatalogKey, ModifiedRecipeCatalogCompiler> compiling = new LinkedHashMap<>(
        16,
        0.75F,
        true);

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
      var values = new HashMap<ResourceLocation, RecipeCatalog>();
      prepared.catalogs().forEach((machine, catalog) -> values.put(machine, catalog.publish(this::isCurrent)));
      catalogs = Map.copyOf(values);
    }

    boolean isCurrent() {
      ServerThreadGuard.require(server, "Machine recipe catalog accessed");
      var liveView = manager.getRecipes();
      boolean recipeTableCurrent = liveView == recipeView
          || prepared.recipeView().matches(manager, liveView, prepared.definitions());
      if (recipeTableCurrent && liveView != recipeView) {
        recipeView = liveView;
      }
      return ACTIVE.get(server) == this
          && PREPARED.get(manager) == prepared
          && server.getRecipeManager() == manager
          && recipeTableCurrent
          && MachineConfig.durationMultiplierEnabled() == durationMultiplier
          && MachineRecipeCompiler.currentDefaults().equals(defaults)
          && StructureService.definitionEpoch() == prepared.structureEpoch();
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
  public static void stopped(ServerStoppedEvent event) {
    ACTIVE.remove(event.getServer());
    PREPARED.clear();
    RecipeScriptSources.clear();
    RecipeScriptCallbacks.reset();
    RecipeAdapterScriptSources.clear();
    TickOutputWork.clear();
  }
}
