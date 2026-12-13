package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemInputAllocation;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemMatcherBinding;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.neoforged.neoforge.fluids.FluidStack;
import java.util.Iterator;

/**
 * Internal server-owned views for one captured search and its input groups.
 * Never reuse this cache for a newly captured ticket or another search attempt.
 */
public final class RecipeSearchResources {
  private record PhysicalView(Object storage, int slot, String selector) {
    @Override
    public boolean equals(Object other) {
      return other instanceof PhysicalView value
          && Objects.equals(storage, value.storage)
          && slot == value.slot
          && selector.equals(value.selector);
    }

    @Override
    public int hashCode() {
      return 31 * (31 * Objects.hashCode(storage) + slot) + selector.hashCode();
    }
  }
  private final RecipeCatalog catalog;
  final RecipeSearch.LockedRestart restart;
  final RecipeItemInputAllocation.MatchingSlots matchingSlots;
  private final Set<ItemResourceKey> targetInputKeys;
  private Map<RecipePortSnapshot, StoredFluid> fluids;
  private Map<RecipePortSnapshot, ChemicalResourceKey> chemicals;
  private final Map<RecipeExecutionTicket, Map<RecipeSearchBinding.EnergyPort, Boolean>> energyPorts = new Reference2ObjectOpenHashMap<>();
  private final Map<ItemSlotDomain, ResourceSnapshot.SlotLimit<ItemResourceKey>> limits = new Object2ObjectOpenHashMap<>();
  private final List<ItemSlotRef> outputRefs = new ArrayList<>();
  private final List<ResourceSnapshot.OutputSlot<ItemResourceKey>> buildingOutputs = new ArrayList<>();
  private List<ResourceSnapshot.OutputSlot<ItemResourceKey>> outputSpaces;

  RecipeSearchResources(RecipeCatalog catalog) {
    this(catalog, null, null);
  }

  RecipeSearchResources(RecipeCatalog catalog, RecipeCatalog.CandidateFilter filter, RecipeSearch.LockedRestart restart) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.restart = restart;
    var target = filter != null && filter.allowedIds != null && filter.allowedIds.size() == 1 ? catalog
        .searchEntry(filter.allowedIds.iterator().next()) : null;
    matchingSlots = target == null ? null : new RecipeItemInputAllocation.MatchingSlots();
    targetInputKeys = target == null || target.transformsInputs() ? null : target.inputs().input.keySet();
  }

  /**
   * Shared physical item inputs are tallied once; each group merges distinct
   * keys.
   */
  final class GroupItems {
    private final RecipeExecutionTicket ticket;
    private Object2LongMap<ItemResourceKey> counts = new Object2LongOpenHashMap<>();
    private int portIndex;
    private int slotIndex;
    private final Set<PhysicalView> seen = new ObjectOpenHashSet<>();
    private Iterator<ItemMatcherBinding> matcherKeys;
    private ItemResourceKey matchingKey;
    private long matchingCount;
    private boolean snapshotTaken;
    private final Object2BooleanMap<RecipeSearchBinding.EnergyPort> energyPortKeys = new Object2BooleanOpenHashMap<>();

    GroupItems(RecipeExecutionTicket ticket) {
      this.ticket = ticket;
    }

    int advance(int budget) {
      if (snapshotTaken) {
        return 0;
      }
      int used = 0;
      while (portIndex < ticket.ports().size() && used < budget) {
        var port = ticket.ports().get(portIndex);
        used++;
        if (matcherKeys != null) {
          if (matcherKeys.hasNext()) {
            var matcher = matcherKeys.next();
            if (matcher.matches(matchingKey)) {
              counts.mergeLong(matcher.condition(), matchingCount, Math::addExact);
            }
          } else {
            matcherKeys = null;
          }
          continue;
        }
        if (port.kind() == PortKind.ITEM_INPUT && restart != null && !restart.requiresConditionProof()) {
          if ((restart.itemKeys() == null || !restart.itemKeys().isEmpty())
              && (restart.singleInput == null || restart.singleInput.selector().equals(port.selector()))
              && slotIndex < port.itemSlotCount()) {
            captureLockedSlot(port, slotIndex++);
            continue;
          }
        } else if (port.kind() == PortKind.ITEM_INPUT) {
          if (slotIndex < port.itemSlotCount()) {
            int slot = slotIndex++;
            var key = port.itemKey(slot);
            if (key != null && seen.add(new PhysicalView(port.physicalIdentity(), slot, port.selector()))) {
              long count = port.itemAmount(slot);
              var alias = inputAlias(key);
              if (matchingSlots != null
                  && (targetInputKeys == null
                      || targetInputKeys.contains(key)
                      || alias != null && targetInputKeys.contains(alias))) {
                matchingSlots.add(port, slot, key);
              }
              counts.mergeLong(key, count, Math::addExact);
              if (alias != null) {
                counts.mergeLong(alias, count, Math::addExact);
              }
              var exact = catalog.exactItemInputMatcher(key);
              if (exact != null) {
                counts.mergeLong(exact.condition(), count, Math::addExact);
              }
              matchingKey = key;
              matchingCount = count;
              matcherKeys = catalog.itemInputMatchers(key.item()).iterator();
            }
            continue;
          }
        } else if (port.kind() == PortKind.ITEM_OUTPUT && outputSpaces == null && slotIndex < port.itemSlotCount()) {
          int slot = slotIndex++;
          int capacity = port.slotLimits().get(slot);
          var domain = new ItemSlotDomain(capacity, port.selector(), port.bulkItems());
          var accepted = limits
              .computeIfAbsent(domain, current -> current.outputLimits(catalog.recipes().outputKeys()));
          var output = new ResourceSnapshot.OutputSlot<>(port.itemKey(slot), port.itemAmount(slot), capacity, accepted);
          outputRefs.add(new ItemSlotRef(port.partId(), slot));
          buildingOutputs.add(output);
          continue;
        }
        if (port.kind() == PortKind.ENERGY_INPUT) {
          energyPortKeys.put(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, port.selector()), true);
        } else if (port.kind() == PortKind.ENERGY_OUTPUT) {
          energyPortKeys.put(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, port.selector()), true);
        }
        portIndex++;
        slotIndex = 0;
      }
      if (complete() && outputSpaces == null) {
        // Every group has the same physical output ports, in the same order.
        outputSpaces = List.copyOf(buildingOutputs);
        buildingOutputs.clear();
      }
      if (complete()) {
        // All port visits are already charged above; this private map never changes
        // after completion.
        energyPorts.putIfAbsent(ticket, Collections.unmodifiableMap(energyPortKeys));
      }
      return used;
    }

    boolean complete() {
      return portIndex == ticket.ports().size();
    }

    private void captureLockedSlot(RecipePortSnapshot port, int slot) {
      if (restart.singleInput != null) {
        var key = port.matchingItemKey(slot, restart.singleInput);
        if (key != null) {
          long amount = port.itemAmount(slot);
          counts.mergeLong(restart.singleInput, amount, Math::addExact);
          matchingSlots.add(port, slot, key);
        }
        return;
      }
      var key = port.itemKey(slot);
      if (key == null) {
        return;
      }
      var declared = restart.itemKeys();
      var alias = inputAlias(key);
      if (declared != null && alias != null && !declared.contains(alias)) {
        alias = null;
      }
      boolean exact = declared == null || declared.contains(key);
      if (!exact && alias == null) {
        return;
      }
      matchingSlots.add(port, slot, key);
      long amount = port.itemAmount(slot);
      if (exact) {
        counts.mergeLong(key, amount, Math::addExact);
      }
      if (alias != null) {
        counts.mergeLong(alias, amount, Math::addExact);
      }
    }

    private ItemResourceKey inputAlias(ItemResourceKey key) {
      if (catalog.itemInputAliases().isEmpty() && !catalog.hasDynamicInputRecipes()) {
        return null;
      }
      var alias = key.ignoringComponents();
      return catalog.hasDynamicInputRecipes() || catalog.itemInputAliases().contains(alias) ? alias : null;
    }

    ResourceSnapshot<ItemResourceKey> snapshot() {
      if (snapshotTaken) {
        throw new IllegalStateException("Item resource snapshot was already transferred");
      }
      snapshotTaken = true;
      var ownedCounts = counts;
      counts = Object2LongMaps.emptyMap();
      // Output capacity is a completed immutable view shared by every input
      // group in this search. Only the group-local input map transfers here.
      return ResourceSnapshot.takeOwnership(ticket.structureRevision(), ownedCounts, outputSpaces);
    }
  }

  ItemSlotRef outputRef(int index) {
    return outputRefs.get(index);
  }

  /** Internal cross-package access for recipe orchestration. */
  public Fluids fluids(RecipeExecutionTicket ticket) {
    ticket.requireServerThread();
    if (fluids == null) {
      fluids = new Reference2ObjectOpenHashMap<>();
    }
    var inputs = new Object2ObjectOpenHashMap<FluidRecipeIndex.Key, List<StoredFluid>>();
    var inputAmounts = new Object2ObjectOpenHashMap<FluidResourceKey, BigInteger>();
    var physicalInputs = new Object2ObjectOpenHashMap<Object, StoredFluid>();
    for (var port : ticket.ports()) {
      if (port.kind() != PortKind.FLUID_INPUT) {
        continue;
      }
      var stored = fluids.computeIfAbsent(port, current -> new StoredFluid(current, ticket.level().registryAccess()));
      var previous = physicalInputs.putIfAbsent(stored.address, stored);
      if (previous != null) {
        if (!previous.sameInputImage(stored)) {
          throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        continue;
      }
      if (!stored.stack.isEmpty()) {
        var key = new FluidRecipeIndex.Key(stored.stack.getFluid(), port.selector());
        inputs.computeIfAbsent(key, ignored -> new ArrayList<>()).add(stored);
        inputAmounts.merge(stored.key, BigInteger.valueOf(stored.amount), BigInteger::add);
      }
    }

    return new Fluids(inputs, inputAmounts, ticket.level().registryAccess());
  }

  /**
   * Available only after the shared, budgeted port capture finishes for this
   * exact input group. Internal cross-package access for recipe orchestration.
   */
  public boolean energyPortsCaptured(RecipeExecutionTicket ticket) {
    ticket.requireServerThread();
    return energyPorts.containsKey(ticket);
  }

  /** Internal cross-package access for recipe orchestration. */
  public Map<RecipeSearchBinding.EnergyPort, Boolean> energyPorts(RecipeExecutionTicket ticket) {
    ticket.requireServerThread();
    var ports = energyPorts.get(ticket);
    if (ports == null) {
      throw new IllegalStateException("Energy port capture is still pending");
    }
    return ports;
  }

  /** Internal cross-package access for recipe orchestration. */
  public Set<ChemicalResourceKey> chemicalInputKeys(RecipeExecutionTicket ticket) {
    ticket.requireServerThread();
    if (chemicals == null) {
      chemicals = new Reference2ObjectOpenHashMap<>();
    }
    var keys = new ObjectOpenHashSet<ChemicalResourceKey>();
    for (var port : ticket.ports()) {
      if (port.kind() == PortKind.CHEMICAL_INPUT && !port.chemical().isEmpty()) {
        keys.add(
            chemicals.computeIfAbsent(
                port,
                current -> new ChemicalResourceKey(current.chemical().chemical(), current.selector())));
      }
    }

    return Set.copyOf(keys);
  }

  private static final class StoredFluid {
    private final Object address;
    private final long revision;
    private final String selector;
    private final FluidStack stack;
    private final FluidResourceKey key;
    private final long amount;

    private StoredFluid(RecipePortSnapshot port, HolderLookup.Provider registries) {
      address = port.physicalIdentity();
      revision = port.revision();
      selector = port.selector();
      stack = port.fluid();
      amount = port.fluidAmount();
      if (amount < 0 || (amount == 0) != stack.isEmpty()) {
        throw new UpgradeRecipeCheckHandlers.StaleException();
      }
      key = stack.isEmpty() ? null : new FluidResourceKey(stack, registries).withSelector(selector);
    }

    private boolean sameInputImage(StoredFluid other) {
      return revision == other.revision
          && amount == other.amount
          && selector.equals(other.selector)
          && Objects.equals(key, other.key);
    }
  }

  /**
   * Internal captured fluid availability shared with built-in search strategies.
   */
  public static final class Fluids {
    private final Map<FluidRecipeIndex.Key, List<StoredFluid>> inputs;
    private final Map<FluidResourceKey, BigInteger> inputAmounts;
    private final HolderLookup.Provider registries;

    private Fluids(Map<FluidRecipeIndex.Key, List<StoredFluid>> inputs, Map<FluidResourceKey, BigInteger> inputAmounts, HolderLookup.Provider registries) {
      this.inputs = freeze(inputs);
      this.inputAmounts = Map.copyOf(inputAmounts);
      this.registries = registries;
    }

    public RequiredInputQuery<FluidRecipeIndex.Key> inputQuery(FluidRecipeIndex index) {
      return RequiredInputQuery.fromImmutableSnapshot(index.inputs(), inputs);
    }

    public boolean inputsAvailable(List<FluidRequirement> required, String defaultSelector) {
      if (required.isEmpty()) {
        return true;
      }
      var reserved = new Object2ObjectOpenHashMap<FluidResourceKey, BigInteger>();
      for (var row : required) {
        var demand = row.stack();
        var key = new FluidResourceKey(demand, registries).withSelector(row.selector(defaultSelector));
        var amount = reserved.merge(key, BigInteger.valueOf(demand.getAmount()), BigInteger::add);
        if (amount.compareTo(inputAmounts.getOrDefault(key, BigInteger.ZERO)) > 0) {
          return false;
        }
      }

      return true;
    }

    private static <K> Map<K, List<StoredFluid>> freeze(Map<K, List<StoredFluid>> source) {
      var result = new Object2ObjectOpenHashMap<K, List<StoredFluid>>();
      source.forEach((key, value) -> result.put(key, List.copyOf(value)));

      return Map.copyOf(result);
    }
  }
}
