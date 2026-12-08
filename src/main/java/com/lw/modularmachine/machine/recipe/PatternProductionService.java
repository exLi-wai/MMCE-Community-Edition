package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.PatternProviderBlockEntity;
import com.lw.modularmachine.machine.network.NetworkPortService;
import com.lw.modularmachine.machine.controller.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Set;
import java.util.IdentityHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.lw.modularmachine.machine.factory.FactoryThreadPreset;
import net.minecraft.resources.ResourceLocation;
import java.util.Iterator;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Internal recipe ownership and per-container source expansion. Cached
 * declarations contain no world authority; every use revalidates the live owner
 * and gateway.
 */
public final class PatternProductionService {
  private static final Map<StructureService.StructureSubject, OwnerState> OWNERS = new WeakHashMap<>();
  private static final Map<RecipeCatalog, Map<Compatibility, ExportProof>> COMPATIBILITY = new WeakHashMap<>();
  private static final Map<PatternProviderBlockEntity, ProviderCache> PROVIDERS = new WeakHashMap<>();
  private static final Map<PatternProviderBlockEntity, Set<ExportProof>> PROVIDER_PROOFS = new WeakHashMap<>();
  private static final Map<PatternProviderBlockEntity, Object> PROVIDER_EPOCHS = new WeakHashMap<>();

  private record ProviderCache(
      UUID instance,
      long revision,
      List<PatternProviderState.ContainerView> containers,
      Map<PatternDefinition, PatternRecipeDefinition> decoded) {
  }

  private static final class OwnerState {
    private WeakReference<StructureService.Registration> registration = new WeakReference<>(null);
    private long structureRevision = -1;
    private List<Gateway> gateways = List.of();
    private final Map<String, WeakReference<RecipeCatalog>> catalogs = new HashMap<>();
    private final Set<ExportProof> publications = Collections.newSetFromMap(new IdentityHashMap<>());
    private long rotation;
  }

  private record Gateway(BlockPos position, String selector) {
  }

  private record ProviderSelector(PatternProviderBlockEntity provider, String selector) {
  }

  private record LiveGateway(PatternProviderBlockEntity provider, BlockEntity entity, String selector) {
  }

  private record Compatibility(
      UUID providerInstance,
      Object providerEpoch,
      PatternRecipeDefinition pattern,
      String selector,
      String lockedRecipe,
      String thread,
      UpgradeSnapshot upgrades) {
  }

  /** Called with the actual ordinary or factory-thread context catalog. */
  public static void observe(StructureService.StructureSubject owner, RecipeCatalog catalog) {
    observe(owner, catalog, null);
  }

  public static void observe(StructureService.StructureSubject owner, RecipeCatalog catalog, String factoryThread) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return;
    }
    ServerThreadGuard.require(level, "Pattern recipe catalog observation");
    if (!current(owner, level) || !catalog.isCurrent() || !catalog.machineId().equals(owner.structureMachineId())) {
      return;
    }
    var state = OWNERS.computeIfAbsent(owner, ignored -> new OwnerState());
    boolean changed = refreshGateways(owner, level, state);
    for (var proof : List.copyOf(state.publications)) {
      changed |= !proof.current();
    }
    state.catalogs.values().removeIf(reference -> reference.get() == null || !reference.get().isCurrent());
    String context = factoryThread == null ? "" : factoryThread;
    var previous = state.catalogs.get(context);
    if (previous == null || previous.get() != catalog) {
      for (var proof : List.copyOf(state.publications)) {
        if (proof.key.thread().equals(context)) {
          proof.close();
        }
      }
      state.catalogs.put(context, new WeakReference<>(catalog));
      changed = true;
    }
    if (changed) {
      for (var gateway : liveGateways(owner, level, state)) {
        gateway.provider().connection().patternsChanged();
      }
    }
  }

  static boolean hasObservedNoGateways(StructureService.StructureSubject owner) {
    var state = OWNERS.get(owner);
    var registration = owner.structureRegistration();
    return registration != null
        && state != null
        && state.registration.get() == registration
        && state.structureRevision == registration.verifier.revision()
        && state.gateways.isEmpty();
  }

  public static List<PatternInputSource> sources(StructureService.StructureSubject owner) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return List.of();
    }
    ServerThreadGuard.require(level, "Pattern source capture");
    if (!current(owner, level)) {
      return List.of();
    }
    var state = OWNERS.computeIfAbsent(owner, ignored -> new OwnerState());
    refreshGateways(owner, level, state);
    var result = new ArrayList<PatternInputSource>();
    var independent = new ArrayList<PatternInputSource>();
    var jobEligibility = new HashMap<UUID, Boolean>();
    for (var gateway : liveGateways(owner, level, state)) {
      var provider = gateway.provider();
      var providerCache = capture(provider);
      for (var container : providerCache.containers()) {
        if (container.retired() || container.resources().returnRequested()) {
          continue;
        }
        var decoded = providerCache.decoded().get(container.pattern());
        if (decoded == null) {
          continue;
        }
        if (!container.resources().unowned().isEmpty()) {
          var source = new PatternInputSource(
              provider,
              gateway.entity(),
              gateway.selector(),
              container.address(),
              null,
              null,
              container,
              decoded);
          if (source.startLimit() > 0) {
            result.add(source);
          }
        }
        for (var receipt : container.resources().receipts().entrySet()) {
          if (receipt.getValue().status() == JobStatus.ACTIVE
              && !receipt.getValue().remaining().isEmpty()
              && jobEligibility.computeIfAbsent(receipt.getKey(), id -> PatternJobs.canStart(level, id))) {
            var source = new PatternInputSource(
                provider,
                gateway.entity(),
                gateway.selector(),
                container.address(),
                receipt.getKey(),
                null,
                container,
                decoded);
            if (source.startLimit() > 0) {
              result.add(source);
            }
          }
        }
      }
      independent.add(new PatternInputSource(provider, gateway.entity(), gateway.selector(), null, null, null));
    }
    long turn = state.rotation++;
    if (!result.isEmpty()) {
      Collections.rotate(result, -(int) Math.floorMod(turn, result.size()));
    }
    if (!independent.isEmpty()) {
      Collections.rotate(independent, -(int) Math.floorMod(turn, independent.size()));
    }
    result.addAll(independent);

    return List.copyOf(result);
  }

  private static ProviderCache capture(PatternProviderBlockEntity provider) {
    var previous = PROVIDERS.get(provider);
    if (previous != null
        && previous.instance().equals(provider.instanceId())
        && previous.revision() == provider.state().revision()) {
      return previous;
    }
    var containers = provider.state().containers();
    var decoded = new HashMap<PatternDefinition, PatternRecipeDefinition>();
    for (var container : containers) {
      if (container.retired() || decoded.containsKey(container.pattern())) {
        continue;
      }
      var pattern = previous == null ? null : previous.decoded().get(container.pattern());
      if (pattern == null) {
        pattern = provider.connection().pattern(container.pattern().stack(provider.getLevel().registryAccess()))
            .orElse(null);
      }
      if (pattern != null) {
        decoded.put(container.pattern(), pattern);
      }
    }
    var result = new ProviderCache(provider.instanceId(), provider.state().revision(), containers, Map.copyOf(decoded));
    PROVIDERS.put(provider, result);

    return result;
  }

  private static boolean current(StructureService.StructureSubject owner, ServerLevel level) {
    var position = owner.structurePosition();
    var registration = owner.structureRegistration();

    return !owner.structureRemoved()
        && owner.structureSchemaSupported()
        && level.hasChunkAt(position)
        && level.getBlockEntity(position) == owner
        && registration != null
        && registration.controller == owner
        && registration.canCommit(level);
  }

  private static boolean refreshGateways(StructureService.StructureSubject owner, ServerLevel level, OwnerState state) {
    var registration = owner.structureRegistration();
    long revision = registration.verifier.revision();
    if (state.registration.get() == registration && state.structureRevision == revision) {
      return false;
    }
    for (var proof : List.copyOf(state.publications)) {
      proof.close();
    }
    var gateways = new ArrayList<Gateway>();
    for (int index = 0; index < registration.pattern.definition.parts().size(); index++) {
      var position = registration.pattern.position(index);
      if (position.equals(owner.structurePosition()) || !level.hasChunkAt(position)) {
        continue;
      }
      var entity = level.getBlockEntity(position);
      if (entity instanceof PatternProviderBlockEntity || entity instanceof PatternMirrorBlockEntity) {
        gateways.add(new Gateway(position, registration.pattern.definition.parts().get(index).selector()));
      }
    }
    state.registration = new WeakReference<>(registration);
    state.structureRevision = revision;
    state.gateways = List.copyOf(gateways);

    return true;
  }

  private static List<LiveGateway> liveGateways(StructureService.StructureSubject owner, ServerLevel level, OwnerState state) {
    if (!current(owner, level)) {
      return List.of();
    }
    refreshGateways(owner, level, state);
    var unique = new LinkedHashMap<ProviderSelector, LiveGateway>();
    for (var gateway : state.gateways) {
      if (!level.hasChunkAt(gateway.position())) {
        continue;
      }
      var entity = level.getBlockEntity(gateway.position());
      var provider = entity instanceof PatternProviderBlockEntity direct ? direct : entity instanceof PatternMirrorBlockEntity mirror ? mirror
          .resolveProvider().orElse(null) : null;
      if (provider != null && provider.getLevel() == level && provider.canMutate()) {
        unique.putIfAbsent(
            new ProviderSelector(provider, gateway.selector()),
            new LiveGateway(provider, entity, gateway.selector()));
      }
    }

    return List.copyOf(unique.values());
  }

  /** No matching current native recipe means no AE crafting promise. */
  public static boolean isCompatible(PatternProviderBlockEntity provider, PatternRecipeDefinition pattern) {
    return compatibilityStatus(provider, pattern) == PatternCompatibilityProof.Status.MATCH;
  }

  /** A pending export is scheduled even when no input has ever been delivered. */
  public static PatternCompatibilityProof.Status compatibilityStatus(PatternProviderBlockEntity provider, PatternRecipeDefinition pattern) {
    if (!(provider.getLevel() instanceof ServerLevel level) || !provider.canMutate()) {
      return PatternCompatibilityProof.Status.NO_MATCH;
    }
    ServerThreadGuard.require(level, "Pattern export compatibility");
    boolean pending = false;
    boolean unsupported = false;
    for (var entry : OWNERS.entrySet()) {
      var owner = entry.getKey();
      if (owner.structureLevel() != level || !current(owner, level)) {
        continue;
      }
      var state = entry.getValue();
      var gateways = liveGateways(owner, level, state);
      for (var gateway : gateways) {
        if (gateway.provider() != provider) {
          continue;
        }
        for (var observed : state.catalogs.entrySet()) {
          var catalog = observed.getValue().get();
          var upgrades = currentUpgrades(owner, observed.getKey());
          if (catalog != null
              && upgrades != null
              && catalog.isCurrent()
              && catalog.machineId().equals(owner.structureMachineId())
              && contextCurrent(owner, catalog, upgrades, level)) {
            String locked = "";
            if (owner instanceof FactoryControllerBlockEntity factory) {
              var thread = factory.scheduler().channel(observed.getKey());
              if (thread.lockedRecipe() != null) {
                locked = thread.lockedRecipe().toString();
              }
            }
            String thread = owner instanceof FactoryControllerBlockEntity ? observed.getKey() : "";
            var key = new Compatibility(provider.instanceId(), PROVIDER_EPOCHS.computeIfAbsent(provider, ignored -> new Object()),
                pattern, gateway.selector(), locked, thread, upgrades);
            var cache = COMPATIBILITY.computeIfAbsent(catalog, ignored -> new LinkedHashMap<>());
            var proof = cache.get(key);
            if (proof == null || !proof.current()) {
              if (proof != null) {
                proof.close();
              }
              if (cache.size() >= 1024) {
                var entries = cache.entrySet().iterator();
                while (entries.hasNext()) {
                  var old = entries.next().getValue();
                  if (old.status != PatternCompatibilityProof.Status.PENDING) {
                    entries.remove();
                    old.close();
                    break;
                  }
                }
              }
              proof = new ExportProof(owner, state, catalog, provider, gateway.entity(), key);
              cache.put(key, proof);
              state.publications.add(proof);
              PROVIDER_PROOFS.computeIfAbsent(provider, ignored -> Collections.newSetFromMap(new IdentityHashMap<>())).add(proof);
              NetworkPortService.add(proof);
            }
            if (proof.status == PatternCompatibilityProof.Status.MATCH) {
              return PatternCompatibilityProof.Status.MATCH;
            }
            pending |= proof.status == PatternCompatibilityProof.Status.PENDING;
            unsupported |= proof.status == PatternCompatibilityProof.Status.UNSUPPORTED;
          }
        }
      }
    }

    return pending ? PatternCompatibilityProof.Status.PENDING
        : unsupported ? PatternCompatibilityProof.Status.UNSUPPORTED : PatternCompatibilityProof.Status.NO_MATCH;
  }

  private static UpgradeSnapshot currentUpgrades(StructureService.StructureSubject owner, String threadId) {
    if (owner instanceof MachineControllerBlockEntity ordinary) {
      var upgrades = ordinary.upgradeSnapshot();
      return ordinary.upgradeSnapshotCurrent(upgrades) ? upgrades : null;
    }
    if (owner instanceof FactoryControllerBlockEntity factory && threadId != null) {
      var thread = factory.scheduler().channel(threadId);
      if (thread == null
          || !thread.enabled()
          || factory.scheduler().channels().indexOf(thread) >= factory.maximumBusinessThreads()
          || !factory.upgradeRestrictionsCurrent()) {
        return null;
      }
      return thread.upgradeSnapshot();
    }

    return null;
  }

  public static void invalidateProvider(PatternProviderBlockEntity provider) {
    PROVIDERS.remove(provider);
    PROVIDER_EPOCHS.put(provider, new Object());
    var proofs = PROVIDER_PROOFS.remove(provider);
    if (proofs != null) {
      for (var proof : List.copyOf(proofs)) {
        proof.close();
      }
    }
  }

  public static void stopped() {
    for (var state : OWNERS.values()) {
      for (var proof : List.copyOf(state.publications)) {
        proof.close();
      }
    }
    OWNERS.clear();
    COMPATIBILITY.clear();
    PROVIDERS.clear();
    PROVIDER_PROOFS.clear();
    PROVIDER_EPOCHS.clear();
  }

  private static boolean contextCurrent(StructureService.StructureSubject owner, RecipeCatalog catalog, UpgradeSnapshot upgrades, ServerLevel level) {
    var expected = new ArrayList<>(owner.structureRegistration().activeRecipeModifiers(level));
    expected.addAll(upgrades.recipeModifiers());
    expected.addAll(MachineControllerScriptDataService.modifiers(owner));

    return catalog.contextRules().equals(expected);
  }

  /**
   * Revoke remembered export promises when an owner unloads or changes structure.
   */
  public static void invalidate(StructureService.StructureSubject owner) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return;
    }
    ServerThreadGuard.require(level, "Pattern owner invalidation");
    var state = OWNERS.remove(owner);
    if (state == null) {
      return;
    }
    for (var proof : List.copyOf(state.publications)) {
      proof.close();
    }
    for (var gateway : state.gateways) {
      if (!level.hasChunkAt(gateway.position())) {
        continue;
      }
      var entity = level.getBlockEntity(gateway.position());
      var provider = entity instanceof PatternProviderBlockEntity direct ? direct : entity instanceof PatternMirrorBlockEntity mirror ? mirror
          .resolveProvider().orElse(null) : null;
      if (provider != null) {
        provider.connection().patternsChanged();
      }
    }
  }

  public static PatternCompatibilityProof prepareMatch(RecipeExecutionTicket ticket, MachineRecipe recipe, String factoryThread) {
    ticket.requireServerThread();
    var source = ticket.patternSource();
    if (source == null || source.container() == null) {
      return PatternCompatibilityProof.terminal(PatternCompatibilityProof.Status.MATCH);
    }
    if (source.definition() == null || recipe == null) {
      return PatternCompatibilityProof.terminal(PatternCompatibilityProof.Status.NO_MATCH);
    }
    var upgrades = ticket.owner() instanceof MachineControllerBlockEntity ? ticket
        .ordinaryUpgrades() : currentUpgrades(ticket.owner(), factoryThread);

    return upgrades == null ? PatternCompatibilityProof.terminal(PatternCompatibilityProof.Status.NO_MATCH)
        : prepareMatch(source.definition(), source.selector(), recipe, upgrades, ticket.level().registryAccess());
  }

  /**
   * Each pattern delivery promises one complete native execution. Fixed rows are
   * paid/produced once per run, so combining deliveries into an ordinary
   * aggregate run would not preserve that promise. Factory runs stay separate.
   */
  static int parallelLimit(RecipeExecutionTicket ticket, MachineRecipe recipe, int limit) {
    var source = ticket.patternSource();
    if (!(ticket.owner() instanceof MachineControllerBlockEntity) || source == null || source.container() == null) {
      return limit;
    }
    boolean fixed = recipe.inputs().stream().anyMatch(ItemAmount::parallelUnaffected)
        || recipe.outputs().stream().anyMatch(ItemAmount::parallelUnaffected)
        || recipe.fluidInputRequirements().stream().anyMatch(value -> value.parallelUnaffected())
        || recipe.fluidOutputRequirements().stream().anyMatch(value -> value.parallelUnaffected());

    return fixed ? Math.min(limit, 1) : limit;
  }

  static PatternCompatibilityProof prepareMatch(PatternRecipeDefinition pattern, String selector, MachineRecipe recipe, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
    return new MatchAttempt(pattern, selector, recipe, upgrades, registries);
  }

  private static final class MatchAttempt implements PatternCompatibilityProof {
    private final PatternRecipeDefinition pattern;
    private final String selector;
    private final MachineRecipe recipe;
    private final HolderLookup.Provider registries;
    private final PatternNativeDeclarationProof nativeDeclaration;
    private Iterator<Map.Entry<PatternResourceKey, Long>> outputs;
    private PatternCompatibilityProof ingredients;
    private Status status = Status.PENDING;

    private MatchAttempt(PatternRecipeDefinition pattern, String selector, MachineRecipe recipe, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
      this.pattern = pattern;
      this.selector = selector;
      this.recipe = recipe;
      this.registries = registries;
      nativeDeclaration = new PatternNativeDeclarationProof(recipe, upgrades, registries);
    }

    @Override
    public Status status() {
      return status;
    }

    @Override
    public int advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative pattern match budget");
      }
      int used = 0;
      while (status == Status.PENDING && used < budget) {
        if (!nativeDeclaration.complete()) {
          used += nativeDeclaration.advance(budget - used);
          if (nativeDeclaration.complete() && !nativeDeclaration.supported()) {
            status = Status.UNSUPPORTED;
          }
        } else if (ingredients != null) {
          int work = ingredients.advance(budget - used);
          used += work;
          status = ingredients.status();
          if (work == 0 && status == Status.PENDING) {
            break;
          }
        } else {
          used++;
          if (outputs == null) {
            outputs = pattern.outputs().entrySet().iterator();
          } else if (!outputs.hasNext()) {
            status = Status.NO_MATCH;
          } else {
            var output = outputs.next();
            if (Objects.equals(nativeDeclaration.outputs().get(output.getKey()), output.getValue())) {
              ingredients = new PatternIngredientInputs(recipe.inputs(), recipe.ingredientArrays().inputs(),
                  recipe.scriptOptions().itemCallbacks()).begin(pattern.inputs(), nativeDeclaration.inputs(selector), selector, registries);
            }
          }
        }
      }

      return used;
    }

    @Override
    public void close() {
      if (ingredients != null) {
        ingredients.close();
      }
    }
  }

  /** One elementary declaration step in the existing shared network queue. */
  private static final class ExportProof implements NetworkPortService.Work {
    private final WeakReference<StructureService.StructureSubject> owner;
    private final OwnerState ownerState;
    private final WeakReference<RecipeCatalog> catalog;
    private final WeakReference<PatternProviderBlockEntity> provider;
    private final WeakReference<BlockEntity> gateway;
    private final WeakReference<StructureService.Registration> registration;
    private final long structureRevision;
    private final long bindingRevision;
    private final Compatibility key;
    private PatternCompatibilityProof proof;
    private PatternCompatibilityProof.Status status = PatternCompatibilityProof.Status.PENDING;
    private int candidateIndex;
    private boolean unsupported;
    private boolean closed;

    private ExportProof(StructureService.StructureSubject owner, OwnerState ownerState, RecipeCatalog catalog, PatternProviderBlockEntity provider, BlockEntity gateway, Compatibility key) {
      this.owner = new WeakReference<>(owner);
      this.ownerState = ownerState;
      this.catalog = new WeakReference<>(catalog);
      this.provider = new WeakReference<>(provider);
      this.gateway = new WeakReference<>(gateway);
      registration = new WeakReference<>(owner.structureRegistration());
      structureRevision = owner.structureRegistration().verifier.revision();
      bindingRevision = gateway instanceof PatternMirrorBlockEntity mirror ? mirror.bindingRevision() : 0;
      this.key = key;
    }

    @Override
    public MinecraftServer server() {
      var provider = this.provider.get();
      return provider != null && provider.getLevel() instanceof ServerLevel level ? level.getServer() : null;
    }

    @Override
    public boolean current() {
      boolean valid = contextCurrent();
      if (!valid) {
        close();
      }

      return valid;
    }

    private boolean contextCurrent() {
      var owner = this.owner.get();
      var provider = this.provider.get();
      var gateway = this.gateway.get();
      var catalog = this.catalog.get();
      if (closed || owner == null || provider == null || gateway == null || catalog == null
          || !(provider.getLevel() instanceof ServerLevel level)
          || owner.structureLevel() != level || !PatternProductionService.current(owner, level)
          || OWNERS.get(owner) != ownerState || owner.structureRegistration() != registration.get()
          || owner.structureRegistration().verifier.revision() != structureRevision
          || !catalog.isCurrent() || !provider.instanceId().equals(key.providerInstance())
          || PROVIDER_EPOCHS.get(provider) != key.providerEpoch()
          || provider.isRemoved() || !provider.schemaSupported()
          || !level.hasChunkAt(provider.getBlockPos()) || level.getBlockEntity(provider.getBlockPos()) != provider
          || gateway.isRemoved() || gateway.getLevel() != level || !level.hasChunkAt(gateway.getBlockPos())
          || level.getBlockEntity(gateway.getBlockPos()) != gateway) {
        return false;
      }
      if (gateway instanceof PatternMirrorBlockEntity mirror
          && (mirror.bindingRevision() != bindingRevision || mirror.resolveProvider().orElse(null) != provider)) {
        return false;
      }
      var observed = ownerState.catalogs.get(key.thread());
      if (observed == null || observed.get() != catalog
          || !key.upgrades().equals(currentUpgrades(owner, key.thread()))
          || !PatternProductionService.contextCurrent(owner, catalog, key.upgrades(), level)) {
        return false;
      }
      if (owner instanceof FactoryControllerBlockEntity factory) {
        var thread = factory.scheduler().channel(key.thread());
        String locked = thread.lockedRecipe() == null ? "" : thread.lockedRecipe().toString();
        return key.lockedRecipe().equals(locked);
      }

      return true;
    }

    @Override
    public void networkStep() {
      try {
        advance();
      } catch (RuntimeException failure) {
        close();
        throw failure;
      }
    }

    private void advance() {
      if (!current()) {
        close();
        return;
      }
      if (status != PatternCompatibilityProof.Status.PENDING) {
        NetworkPortService.remove(this);
        return;
      }
      if (proof != null) {
        proof.advance(1);
        if (proof.status() == PatternCompatibilityProof.Status.MATCH) {
          complete(PatternCompatibilityProof.Status.MATCH);
        } else if (proof.status() != PatternCompatibilityProof.Status.PENDING) {
          unsupported |= proof.status() == PatternCompatibilityProof.Status.UNSUPPORTED;
          proof.close();
          proof = null;
          candidateIndex++;
        }
        return;
      }
      var catalog = this.catalog.get();
      var candidates = key.lockedRecipe().isEmpty() ? catalog.recipes().candidates()
          : catalog.recipes().candidate(key.lockedRecipe()).stream().toList();
      if (candidateIndex == candidates.size()) {
        complete(unsupported ? PatternCompatibilityProof.Status.UNSUPPORTED : PatternCompatibilityProof.Status.NO_MATCH);
        return;
      }
      var candidate = candidates.get(candidateIndex);
      var owner = this.owner.get();
      var recipe = catalog.definition(candidate.id());
      if (!key.lockedRecipe().isEmpty() && !key.lockedRecipe().equals(candidate.id())
          || recipe == null || !recipe.executionOptions().accepts(key.thread())
          || owner instanceof FactoryControllerBlockEntity factory
              && !FactoryThreadPreset.accepts(factory.structureMachineId(), key.thread(), ResourceLocation.parse(candidate.id()))) {
        candidateIndex++;
        return;
      }
      proof = prepareMatch(key.pattern(), key.selector(), recipe, key.upgrades(), owner.structureLevel().registryAccess());
    }

    private void complete(PatternCompatibilityProof.Status result) {
      status = result;
      if (proof != null) {
        proof.close();
      }
      proof = null;
      NetworkPortService.remove(this);
      if (result == PatternCompatibilityProof.Status.MATCH && current()) {
        provider.get().connection().patternsChanged();
      }
    }

    private void close() {
      if (closed) {
        return;
      }
      closed = true;
      if (proof != null) {
        proof.close();
      }
      proof = null;
      NetworkPortService.remove(this);
      ownerState.publications.remove(this);
      var provider = this.provider.get();
      var proofs = PROVIDER_PROOFS.get(provider);
      if (proofs != null) {
        proofs.remove(this);
        if (proofs.isEmpty()) {
          PROVIDER_PROOFS.remove(provider);
        }
      }
      var catalog = this.catalog.get();
      var cache = COMPATIBILITY.get(catalog);
      if (cache != null) {
        cache.remove(key, this);
      }
    }
  }


  /**
   * Content changes wake only controllers that currently reference this physical
   * host.
   */
  public static void resourcesChanged(PatternProviderBlockEntity provider) {
    if (!(provider.getLevel() instanceof ServerLevel level)) {
      return;
    }
    ServerThreadGuard.require(level, "Pattern resource wakeup");
    for (var entry : OWNERS.entrySet()) {
      var owner = entry.getKey();
      if (owner.structureLevel() == level
          && current(owner, level)
          && liveGateways(owner, level, entry.getValue()).stream()
              .anyMatch(gateway -> gateway.provider() == provider)) {
        if (owner instanceof MachineControllerBlockEntity ordinary) {
          ordinary.patternResourcesChanged();
        } else if (owner instanceof FactoryControllerBlockEntity factory) {
          factory.patternResourcesChanged();
        }
      }
    }
  }

  private PatternProductionService() {
  }
}
