package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;

/**
 * Detached item-output slot images and their shared capacity domain. Full
 * resource tickets are accepted, but input storage never contributes space.
 * Nothing is inserted during planning.
 */
public final class ItemOutputLayout {
  /** Detached bus image for a paid continuation; no ticket or live port. */
  public interface Bus {
    String part();
    String selector();
    boolean bulkItems();
    int itemSlotCount();
    ItemResourceKey itemKey(int slot);
    long itemAmount(int slot);
    List<Integer> slotLimits();
  }

  private record Slot(String part, int index, ItemSlotDomain domain, Object physicalIdentity) {
  }

  private record SlotAddition(int capturedSlot, int index, ItemResourceKey key, long count) {
  }

  /** A fresh replacement image; never retained by a pending planner. */
  public record Replacement(RecipePortSnapshot port, NonNullList<ItemStack> items) {
  }

  private final Capture capture;

  public ItemOutputLayout(RecipeExecutionTicket ticket, Set<ItemResourceKey> keys) {
    this(new Capture(ticket, keys));
  }

  public ItemOutputLayout(long revision, List<? extends Bus> buses, Set<ItemResourceKey> keys) {
    this(new Capture(revision, buses, keys));
  }

  private ItemOutputLayout(Capture capture) {
    this.capture = capture;
  }

  public static final class Capture {
    private final long revision;
    private List<RecipePortSnapshot> ports;
    private List<? extends Bus> buses;
    private final int portCount;
    private final Set<ItemResourceKey> keys;
    private final List<Slot> refs = new ArrayList<>();
    private final List<ResourceSnapshot.OutputSlot<ItemResourceKey>> spaces = new ArrayList<>();
    private final Map<ItemSlotDomain, ResourceSnapshot.SlotLimit<ItemResourceKey>> limitsBySize = new HashMap<>();
    private ResourceSnapshot<ItemResourceKey> snapshot;
    private int portIndex, slot;

    public Capture(RecipeExecutionTicket ticket, Set<ItemResourceKey> keys) {
      revision = ticket.structureRevision();
      ports = ticket.ports();
      portCount = ports.size();
      this.keys = Set.copyOf(keys);
    }

    private Capture(long revision, List<? extends Bus> buses, Set<ItemResourceKey> keys) {
      this.revision = revision;
      this.buses = buses;
      portCount = buses.size();
      this.keys = Set.copyOf(keys);
    }

    public int advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative item output capture budget");
      }
      int used = 0;
      while (portIndex < portCount && used < budget) {
        used++;
        if (ports != null) {
          var port = ports.get(portIndex);
          if (port.kind() != PortKind.ITEM_OUTPUT || slot == port.itemSlotCount()) {
            portIndex++;
            slot = 0;
            continue;
          }
          int i = slot++;
          add(
              port.partId(),
              i,
              port.selector(),
              port.bulkItems(),
              port.slotLimits().get(i),
              port.itemKey(i),
              port.itemAmount(i),
              port.detachedPhysicalIdentity());
        } else {
          var bus = buses.get(portIndex);
          if (slot == bus.itemSlotCount()) {
            portIndex++;
            slot = 0;
            continue;
          }
          int i = slot++;
          add(
              bus.part(),
              i,
              bus.selector(),
              bus.bulkItems(),
              bus.slotLimits().get(i),
              bus.itemKey(i),
              bus.itemAmount(i),
              null);
        }
      }
      if (complete() && snapshot == null) {
        snapshot = ResourceSnapshot.takeOwnership(revision, Map.of(), spaces);
        ports = null;
        buses = null;
      }
      return used;
    }

    private void add(String part, int index, String selector, boolean bulk, int limit, ItemResourceKey key, long amount, Object physicalIdentity) {
      var domain = new ItemSlotDomain(limit, selector, bulk);
      var limits = limitsBySize.computeIfAbsent(domain, current -> current.outputLimits(keys));
      refs.add(new Slot(part, index, domain, physicalIdentity));
      spaces.add(new ResourceSnapshot.OutputSlot<>(key, amount, limit, limits));
    }

    public boolean complete() {
      return portIndex == portCount;
    }

    public ItemOutputLayout layout() {
      if (!complete()) {
        throw new IllegalStateException("Incomplete item output capture");
      }
      advance(0);
      return new ItemOutputLayout(this);
    }
  }

  public ResourceSnapshot<ItemResourceKey> snapshot() {
    if (!capture.complete()) {
      throw new IllegalStateException("Incomplete item output capture");
    }
    capture.advance(0);
    return capture.snapshot;
  }

  public Planning plan(RecipeCandidate<ItemResourceKey> candidate) {
    return new Planning(() -> RecipePlanner.prepareOutputs(snapshot(), candidate), candidate.outputs().isEmpty());
  }

  public Planning planPaidOutputs(RecipePlanner.PaidOutputs<ItemResourceKey> outputs) {
    return new Planning(() -> outputs.prepare(snapshot()), false);
  }

  public final class Planning {
    private Supplier<RecipePlanner.Session<ItemResourceKey>> preparation;
    private final boolean empty;
    private RecipePlanner.Session<ItemResourceKey> session;
    private RecipePlanner.Status status;
    private RecipePlan<ItemResourceKey> selected;
    private Map<String, List<SlotAddition>> pendingAdditions;
    private Map<String, List<SlotAddition>> additions;
    private Set<Integer> claimedSlots;
    private Iterator<Map.Entry<String, List<SlotAddition>>> additionGroups;
    private int additionCursor;

    private Planning(Supplier<RecipePlanner.Session<ItemResourceKey>> preparation, boolean empty) {
      this.preparation = empty ? null : preparation;
      this.empty = empty;
      status = empty ? RecipePlanner.Status.SELECTED : RecipePlanner.Status.BUDGET_EXHAUSTED;
      additions = empty ? Map.of() : null;
    }

    public RecipePlanner.Status status() {
      return status;
    }

    public RecipePlanner.SearchResult<ItemResourceKey> advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative item output planning budget");
      }
      if (empty) {
        throw new IllegalStateException("Empty item output needs no planning");
      }
      if (status != RecipePlanner.Status.BUDGET_EXHAUSTED) {
        return result(0);
      }
      int used = capture.advance(budget);
      if (!capture.complete() || session == null && used == budget) {
        return new RecipePlanner.SearchResult<>(RecipePlanner.Status.BUDGET_EXHAUSTED, Optional.empty(), used);
      }
      if (session == null) {
        session = preparation.get();
        preparation = null;
        used++;
      }
      if (selected == null) {
        var planned = session.advance(budget - used);
        used += planned.workUsed();
        if (planned.status() != RecipePlanner.Status.SELECTED) {
          status = planned.status();
          return result(used);
        }
        selected = planned.plan().orElseThrow();
        pendingAdditions = new LinkedHashMap<>();
        claimedSlots = new HashSet<>();
      }
      while (used < budget && additionCursor < selected.insertions().size()) {
        used++;
        var insertion = selected.insertions().get(additionCursor++);
        if (!claimedSlots.add(insertion.slot())) {
          throw new IllegalArgumentException("Output slot claimed twice");
        }
        var slot = capture.refs.get(insertion.slot());
        pendingAdditions.computeIfAbsent(slot.part(), ignored -> new ArrayList<>())
            .add(new SlotAddition(insertion.slot(), slot.index(), insertion.key(), insertion.count()));
      }
      if (additionCursor == selected.insertions().size()) {
        if (additionGroups == null) {
          additionGroups = pendingAdditions.entrySet().iterator();
        }
        while (used < budget && additionGroups.hasNext()) {
          used++;
          var group = additionGroups.next();
          group.setValue(Collections.unmodifiableList(group.getValue()));
        }
        if (used < budget && !additionGroups.hasNext()) {
          used++;
          // Every typed addition and bus group has spent this owner's remaining
          // work. These private collections are never changed after publication.
          additions = Collections.unmodifiableMap(pendingAdditions);
          pendingAdditions = null;
          claimedSlots = null;
          additionGroups = null;
          status = RecipePlanner.Status.SELECTED;
        }
      }

      return result(used);
    }

    private RecipePlanner.SearchResult<ItemResourceKey> result(int used) {
      return new RecipePlanner.SearchResult<>(
          status,
          status == RecipePlanner.Status.SELECTED ? Optional.of(selected) : Optional.empty(),
          used);
    }

    public Set<String> targetParts() {
      if (additions == null) {
        throw new IllegalStateException("Item output metadata has not been planned");
      }
      return additions.keySet();
    }

    public Set<ItemResourceKey> discardedOverflow() {
      return session == null ? Set.of() : session.discardedOverflow();
    }

    public Map<String, Replacement> prepare(RecipeExecutionTicket fresh) {
      fresh.requireServerThread();
      if (additions == null) {
        throw new IllegalStateException("Item output metadata has not been planned");
      }
      if (empty) {
        return Map.of();
      }
      var snapshot = snapshot();
      if (selected.sourceRevision() != snapshot.revision() || fresh.structureRevision() != snapshot.revision()) {
        throw new UpgradeRecipeCheckHandlers.StaleException();
      }
      var ports = new HashMap<String, RecipePortSnapshot>();
      for (var port : fresh.ports()) {
        if (port.kind() == PortKind.ITEM_OUTPUT && ports.putIfAbsent(port.partId(), port) != null) {
          throw new UpgradeRecipeCheckHandlers.StaleException();
        }
      }
      var changed = new LinkedHashMap<String, Replacement>();
      for (var group : additions.entrySet()) {
        var port = ports.get(group.getKey());
        if (port == null) {
          throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        NonNullList<ItemStack> contents = null;
        for (var addition : group.getValue()) {
          var slot = capture.refs.get(addition.capturedSlot());
          if (addition.index() >= port.itemSlotCount()
              || slot.domain().bulk() != port.bulkItems()
              || !slot.domain().selector().equals(port.selector())
              || !addition.key().selector().equals(port.selector())
              || slot.physicalIdentity() != null && !slot.physicalIdentity().equals(port.detachedPhysicalIdentity())) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
          }
          if (contents == null) {
            contents = port.copyItemContents();
          }
          var before = contents.get(addition.index());
          int amount = Math.toIntExact(addition.count());
          var currentDomain = new ItemSlotDomain(
              port.slotLimits().get(addition.index()),
              port.selector(),
              port.bulkItems());
          long total = (long) before.getCount() + amount;
          if (amount <= 0
              || total > currentDomain.capacityFor(addition.key())
              || !before.isEmpty() && !addition.key().matches(before)) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
          }
          // Keep all unrelated fresh slots and add to this target's current
          // stack. The old captured quantity is never a replacement baseline.
          if (before.isEmpty()) {
            contents.set(addition.index(), addition.key().stack(1).copyWithCount(Math.toIntExact(total)));
          } else {
            contents.set(addition.index(), before.copyWithCount(Math.toIntExact(total)));
          }
        }
        changed.put(group.getKey(), new Replacement(port, contents));
      }
      return Map.copyOf(changed);
    }
  }
}
