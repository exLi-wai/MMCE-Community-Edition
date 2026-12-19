package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipePortSnapshot;
import com.lw.modularmachine.machine.component.PortKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.Map;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

/**
 * Reuses the exact, resumable slot allocator for single-chemical output tanks.
 */
public final class ChemicalOutputLayout {
  /** Detached tank image for paid tick continuations; no ticket or live owner. */
  public interface Tank {
    String part();
    ChemicalResourceKey chemical();
    long amount();
    long capacity();
    String selector();
  }

  private Capture capture;
  private List<String> parts;
  private ResourceSnapshot<ChemicalResourceKey> snapshot;

  public ChemicalOutputLayout(RecipeExecutionTicket ticket) {
    capture = new Capture(ticket.structureRevision(), ticket.ports(), null);
  }

  public ChemicalOutputLayout(long structureRevision, List<? extends Tank> tanks) {
    capture = new Capture(structureRevision, null, tanks);
  }

  private static final class Capture {
    private final long revision;
    private List<RecipePortSnapshot> ports;
    private List<? extends Tank> tanks;
    private final int size;
    private final List<String> ids = new ArrayList<>();
    private final List<ResourceSnapshot.OutputSlot<ChemicalResourceKey>> spaces = new ArrayList<>();
    private int index;

    private Capture(long revision, List<RecipePortSnapshot> ports, List<? extends Tank> tanks) {
      this.revision = revision;
      this.ports = ports;
      this.tanks = tanks;
      size = ports == null ? tanks.size() : ports.size();
    }

    private int advance(int budget) {
      int used = 0;
      while (index < size && used < budget) {
        used++;
        if (ports != null) {
          var port = ports.get(index++);
          if (port.kind() == PortKind.CHEMICAL_OUTPUT) {
            ids.add(port.partId());
            spaces.add(outputSlot(port.chemical(), port.selector(), port.capacity()));
          }
        } else {
          var tank = tanks.get(index++);
          String selector = tank.selector();
          ids.add(tank.part());
          spaces.add(
              new ResourceSnapshot.OutputSlot<>(
                  tank.chemical(),
                  tank.amount(),
                  Math.max(tank.amount(), tank.capacity()),
                  (key, limit) -> selector.equals(key.selector()) ? limit : 0L));
        }
      }
      if (complete()) {
        ports = null;
        tanks = null;
      }

      return used;
    }

    private boolean complete() {
      return index == size;
    }
  }

  static ResourceSnapshot.OutputSlot<ChemicalResourceKey> outputSlot(ChemicalStackData stored, String selector, long capacity) {
    return new ResourceSnapshot.OutputSlot<>(
        stored.isEmpty() ? null : new ChemicalResourceKey(stored.chemical(), selector),
        stored.amount(),
        Math.max(stored.amount(), capacity),
        (key, limit) -> selector.equals(key.selector()) ? limit : 0L);
  }

  public Planning plan(List<ChemicalRequirement> requirements) {
    return new Planning(new ArrayList<>(), List.copyOf(requirements));
  }
  public Planning planClaims(List<RecipeCandidate.Output<ChemicalResourceKey>> claims) {
    return new Planning(claims instanceof RecipeOutputClaims.FrozenRows<?> ? claims : List.copyOf(claims), null);
  }

  public final class Planning {
    private final List<RecipeCandidate.Output<ChemicalResourceKey>> claims;
    private List<ChemicalRequirement> requirements;
    private int requirementIndex;
    private RecipePlanner.Session<ChemicalResourceKey> session;
    private RecipePlan<ChemicalResourceKey> selected;
    private Iterator<RecipePlan.Insertion<ChemicalResourceKey>> additionsCursor;
    private Map<String, ChemicalStackData> buildingAdditions;
    private Map<String, ChemicalStackData> additions;
    private RecipePlanner.Status status;

    private Planning(List<RecipeCandidate.Output<ChemicalResourceKey>> claims, List<ChemicalRequirement> requirements) {
      this.claims = claims;
      this.requirements = requirements;
      boolean empty = claims.isEmpty() && (requirements == null || requirements.isEmpty());
      status = empty ? RecipePlanner.Status.SELECTED : RecipePlanner.Status.BUDGET_EXHAUSTED;
      additions = empty ? Map.of() : null;
    }

    public RecipePlanner.Status status() {
      return status;
    }

    public RecipePlanner.SearchResult<ChemicalResourceKey> advance(int budget) {
      if (budget < 0) {
        throw new IllegalArgumentException("Negative chemical output planning budget");
      }
      if (claims.isEmpty() && (requirements == null || requirements.isEmpty())) {
        throw new IllegalStateException("Empty chemical output needs no planning");
      }
      if (status != RecipePlanner.Status.BUDGET_EXHAUSTED) {
        return new RecipePlanner.SearchResult<>(status, Optional.ofNullable(selected), 0);
      }
      int used = 0;
      if (requirements != null) {
        while (requirementIndex < requirements.size() && used < budget) {
          used++;
          var value = requirements.get(requirementIndex++);
          claims.add(
              new RecipeCandidate.Output<>(
                  new ChemicalResourceKey(value.chemical(), value.selector()),
                  value.amount(),
                  false,
                  value.ignoreOutputCheck()));
        }
        if (requirementIndex < requirements.size() || used == budget) {
          return new RecipePlanner.SearchResult<>(status, Optional.empty(), used);
        }
        requirements = null;
      }
      if (session == null) {
        if (capture != null) {
          used += capture.advance(budget - used);
        }
        if ((capture != null && !capture.complete()) || used == budget) {
          return new RecipePlanner.SearchResult<>(status, Optional.empty(), used);
        }
        if (capture != null) {
          parts = Collections.unmodifiableList(capture.ids);
          snapshot = ResourceSnapshot.takeOwnership(capture.revision, Map.of(), capture.spaces);
          capture = null;
        }
        session = RecipePlanner.prepareOutputs(snapshot, RecipeCandidate.outputOnly("chemical_outputs", claims));
        used++;
      }
      if (selected == null) {
        var result = session.advance(budget - used);
        used += result.workUsed();
        if (result.status() != RecipePlanner.Status.SELECTED) {
          status = result.status();
          return new RecipePlanner.SearchResult<>(status, Optional.empty(), used);
        }
        selected = result.plan().orElseThrow();
        additionsCursor = selected.insertions().iterator();
        buildingAdditions = new LinkedHashMap<>();
      }
      while (status == RecipePlanner.Status.BUDGET_EXHAUSTED && used < budget) {
        used++;
        if (additionsCursor.hasNext()) {
          var insertion = additionsCursor.next();
          var part = parts.get(insertion.slot());
          if (buildingAdditions.put(part, insertion.key().amount(insertion.count())) != null) {
            throw new IllegalArgumentException("Chemical output tank claimed twice");
          }
        } else {
          // The completed map and immutable quantities now belong to the result.
          // No caller can mutate it, and later reads need no witness rescan.
          additions = Collections.unmodifiableMap(buildingAdditions);
          buildingAdditions = null;
          additionsCursor = null;
          status = RecipePlanner.Status.SELECTED;
        }
      }

      return new RecipePlanner.SearchResult<>(
          status,
          status == RecipePlanner.Status.SELECTED ? Optional.of(selected) : Optional.empty(),
          used
      );
    }

    public Map<String, ChemicalStackData> additions() {
      if (status != RecipePlanner.Status.SELECTED) {
        throw new IllegalStateException("Chemical outputs have not been planned");
      }
      return additions;
    }

    public Set<ChemicalResourceKey> discardedOverflow() {
      return session == null ? Set.of() : session.discardedOverflow();
    }
  }
}
