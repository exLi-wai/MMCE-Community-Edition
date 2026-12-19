package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.machine.component.PortKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.neoforged.neoforge.fluids.FluidStack;

/** Reuses the exact, resumable slot allocator for single-fluid output tanks. */
public final class FluidOutputLayout {
  private final Capture capture;
  private final HolderLookup.Provider registries;

  public FluidOutputLayout(RecipeExecutionTicket ticket, HolderLookup.Provider registries) {
    this(new Capture(ticket, registries));
  }

  /** Already detached tick images; no ticket or live port survives in the cursor. */
  public interface Tank {
    String part();
    String selector();
    FluidResourceKey fluid();
    long amount();
    long capacity();
  }

  /** Immutable output quantity; materializing a stack always returns a fresh value. */
  public record Addition(FluidResourceKey key, int amount) {
    public Addition {
      Objects.requireNonNull(key, "key");
      if (amount <= 0) {
        throw new IllegalArgumentException("Fluid output addition must be positive");
      }
    }

    public FluidStack stack() {
      return key.amount(amount);
    }
  }

  public FluidOutputLayout(long revision, List<? extends Tank> tanks, HolderLookup.Provider registries) {
    this(new Capture(revision, tanks, registries));
  }

  private FluidOutputLayout(Capture capture) {
    this.capture = capture;
    registries = capture.registries;
  }

  public static final class Capture {
    private final long revision;
    private final HolderLookup.Provider registries;
    private List<RecipePortSnapshot> ports;
    private List<? extends Tank> tanks;
    private final List<String> ids = new ArrayList<>();
    private final List<ResourceSnapshot.OutputSlot<FluidResourceKey>> spaces = new ArrayList<>();
    private ResourceSnapshot<FluidResourceKey> snapshot;
    private int index;

    public Capture(RecipeExecutionTicket ticket, HolderLookup.Provider registries) {
      revision = ticket.structureRevision();
      ports = ticket.ports();
      this.registries = registries;
    }

    private Capture(long revision, List<? extends Tank> tanks, HolderLookup.Provider registries) {
      this.revision = revision;
      this.tanks = tanks;
      this.registries = registries;
    }

    public int advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative fluid output capture budget");
      }
      int used = 0;
      while (!complete() && used < budget) {
        used++;
        if (ports != null) {
          var port = ports.get(index++);
          if (port.kind() == PortKind.FLUID_OUTPUT) {
            var stored = port.fluid();
            add(port.partId(), stored.isEmpty() ? null : new FluidResourceKey(stored, registries),
                port.selector(), stored.getAmount(), port.capacity());
          }
        } else {
          var tank = tanks.get(index++);
          add(tank.part(), tank.fluid(), tank.selector(), tank.amount(), tank.capacity());
        }
      }
      if (complete() && snapshot == null) {
        // The completed owner-built lists will never be mutated again.
        snapshot = ResourceSnapshot.takeOwnership(revision, Map.of(), spaces);
        ports = null;
        tanks = null;
      }
      return used;
    }

    private void add(String part, FluidResourceKey stored, String selector, long amount, long capacity) {
      ids.add(part);
      spaces.add(new ResourceSnapshot.OutputSlot<>(
          stored == null ? null : stored.withSelector(selector), amount, capacity,
          (key, limit) -> selector.equals(key.selector()) ? limit : 0));
    }

    public boolean complete() {
      return snapshot != null || index == (ports == null ? tanks.size() : ports.size());
    }

    public FluidOutputLayout layout() {
      if (!complete()) {
        throw new IllegalStateException("Incomplete fluid output capture");
      }
      advance(0);
      return new FluidOutputLayout(this);
    }
  }

  public Planning planClaims(List<RecipeCandidate.Output<FluidResourceKey>> claims) {
    var frozen = List.copyOf(claims);
    return new Planning(() -> RecipePlanner.prepareOutputs(
        capture.snapshot, RecipeCandidate.outputOnly("fluid_outputs", frozen)), frozen.isEmpty());
  }

  public Planning planPaidOutputs(RecipePlanner.PaidOutputs<FluidResourceKey> outputs) {
    return new Planning(() -> outputs.prepare(capture.snapshot), false);
  }

  public Planning planRequirements(List<FluidRequirement> requirements, String selector) {
    return new Planning(List.copyOf(requirements), selector);
  }

  public final class Planning {
    private Supplier<RecipePlanner.Session<FluidResourceKey>> preparation;
    private List<FluidRequirement> requirements;
    private String requirementSelector;
    private List<RecipeCandidate.Output<FluidResourceKey>> requirementClaims;
    private int requirementIndex;
    private RecipePlanner.Session<FluidResourceKey> session;
    private final boolean empty;
    private RecipePlan<FluidResourceKey> selected;
    private RecipePlanner.Status status;
    private Map<String, Addition> pendingAdditions;
    private Map<String, Addition> additions;
    private int additionCursor;

    private Planning(Supplier<RecipePlanner.Session<FluidResourceKey>> preparation, boolean empty) {
      this.preparation = empty ? null : preparation;
      this.empty = empty;
      status = empty ? RecipePlanner.Status.SELECTED : RecipePlanner.Status.BUDGET_EXHAUSTED;
      additions = empty ? Map.of() : null;
    }

    private Planning(List<FluidRequirement> requirements, String selector) {
      this(null, requirements.isEmpty());
      this.requirements = requirements;
      requirementSelector = selector;
      requirementClaims = new ArrayList<>();
    }

    public RecipePlanner.Status status() {
      return status;
    }

    public RecipePlanner.SearchResult<FluidResourceKey> advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative fluid output planning budget");
      }
      if (empty) {
        throw new IllegalStateException("Empty fluid output needs no planning");
      }
      if (status != RecipePlanner.Status.BUDGET_EXHAUSTED) {
        return result(0);
      }
      int used = 0;
      if (requirements != null) {
        while (requirementIndex < requirements.size() && used < budget) {
          used++;
          var requirement = requirements.get(requirementIndex++);
          var stack = requirement.stack();
          requirementClaims.add(new RecipeCandidate.Output<>(
              new FluidResourceKey(stack, registries).withSelector(requirement.selector(requirementSelector)),
              stack.getAmount(), false, requirement.ignoreOutputCheck()));
        }
        if (requirementIndex < requirements.size() || used == budget) {
          return result(used);
        }
        // FluidRequirement owns its stack prototype. Only this completed list
        // transfers to the exact planner, after every key conversion used work.
        var frozen = Collections.unmodifiableList(requirementClaims);
        preparation = () -> RecipePlanner.prepareOutputs(
            capture.snapshot, RecipeCandidate.outputOnly("fluid_outputs", frozen));
        requirements = null;
        requirementSelector = null;
        requirementClaims = null;
      }
      used += capture.advance(budget - used);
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
      }
      while (used < budget && additionCursor < selected.insertions().size()) {
        used++;
        var insertion = selected.insertions().get(additionCursor++);
        var part = capture.ids.get(insertion.slot());
        if (pendingAdditions.put(part, new Addition(insertion.key(), Math.toIntExact(insertion.count()))) != null) {
          throw new IllegalArgumentException("Fluid output tank claimed twice");
        }
      }
      if (used < budget && additionCursor == selected.insertions().size()) {
        used++;
        // This privately built map has no mutable stack values. Transfer it only
        // after every insertion has spent the same planning allowance.
        additions = Collections.unmodifiableMap(pendingAdditions);
        pendingAdditions = null;
        status = RecipePlanner.Status.SELECTED;
      }

      return result(used);
    }

    private RecipePlanner.SearchResult<FluidResourceKey> result(int used) {
      return new RecipePlanner.SearchResult<>(status,
          status == RecipePlanner.Status.SELECTED ? Optional.of(selected) : Optional.empty(), used);
    }

    public Map<String, Addition> additions() {
      if (additions == null) {
        throw new IllegalStateException("Fluid outputs have not been planned");
      }
      return additions;
    }

    public Set<FluidResourceKey> discardedOverflow() {
      return session == null ? Set.of() : session.discardedOverflow();
    }

    public Set<String> targetParts() {
      return additions().keySet();
    }
  }
}
