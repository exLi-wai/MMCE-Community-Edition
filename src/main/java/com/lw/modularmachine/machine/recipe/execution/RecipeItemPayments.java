package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.allocation.FuelHeatAllocation;
import com.lw.modularmachine.machine.recipe.allocation.ToolCapacityAllocation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.RecipeModifier;

/**
 * Internal server-thread tool/fuel proofs and detached startup replacements.
 * Full ordinary demands reserve their slices before tool/fuel payment, even for
 * probability zero. The caller owns final revalidation and inventory leases;
 * item hooks must finish before those leases are acquired.
 */
public final class RecipeItemPayments {
  private static final long TOOL_SEED = 0x544F4F4C00000000L;
  private static final long FUEL_SEED = 0x4655454C00000000L;

  /**
   * The bounded joint proof could not prove feasibility or infeasibility. Callers
   * must surface this as an unsupported check, never as NO_MATCH.
   */
  public static final class InconclusiveAllocationException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public enum Kind {
      TOOL,
      FUEL
    }

    private final Kind kind;
    private final RecipeExecutionTicket origin;
    private final boolean retainable;
    private final String recipeId;

    private InconclusiveAllocationException(Kind kind, RecipeExecutionTicket origin, MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, boolean fixedDemand) {
      super(
          "Joint item allocation exceeded its bounded " + kind + " proof budget; recipe=" + (candidate == null ? "direct" : candidate
              .id()));
      this.kind = kind;
      this.origin = origin;
      recipeId = candidate == null ? null : candidate.id();
      retainable = fixedDemand
          && recipe.ingredientArrays().inputs().isEmpty()
          && recipe.scriptOptions().itemCallbacks().stream().noneMatch(
              binding -> binding.io() == RecipeModifier.Io.INPUT
                  && !binding.modifiers().isEmpty())
          && recipe.resourceData().entries().stream().noneMatch(
              entry -> (entry.hasInputs() || entry.hasOutputs())
                  && entry.type() != RecipeResourceDefinitions.ITEM
                  && entry.type() != RecipeResourceDefinitions.FLUID
                  && entry.type() != RecipeResourceDefinitions.CHEMICAL
                  && entry.type() != RecipeResourceDefinitions.ENERGY);
    }

    public Kind kind() {
      return kind;
    }

    public boolean retainable() {
      return retainable;
    }

    public Optional<String> recipeId() {
      return Optional.ofNullable(recipeId);
    }

    public boolean belongsTo(RecipeExecutionTicket searchTicket) {
      return origin.owner() == searchTicket.owner()
          && origin.generation() == searchTicket.generation()
          && origin.definitionEpoch() == searchTicket.definitionEpoch()
          && origin.structureRevision() == searchTicket.structureRevision();
    }

    /**
     * A search owns this cursor; the retained ticket carries no inventory lease.
     */
    public InputRecheck beginRecheck() {
      return new InputRecheck(this);
    }
  }

  public record RecheckResult(
      boolean complete,
      int workUsed,
      Optional<RecipeExecutionTicket.Invalidation> invalidation) {
    public RecheckResult {
      Objects.requireNonNull(invalidation, "invalidation");
      if (workUsed < 0 || !complete && invalidation.isPresent()) {
        throw new IllegalArgumentException("Invalid failed item-proof recheck result");
      }
    }
  }

  /**
   * Rechecks a fixed-demand proof's captured resource dependencies under the
   * search owner's remaining budget. FE stock, new snapshots and payment are
   * excluded; candidate input/output changes permit a fresh search.
   */
  public static final class InputRecheck {
    private final InconclusiveAllocationException failure;
    private final RecipeExecutionTicket origin;
    private int portIndex;
    private int slotIndex;

    private InputRecheck(InconclusiveAllocationException failure) {
      this.failure = failure;
      origin = failure.origin;
    }

    public InconclusiveAllocationException failure() {
      return failure;
    }

    public RecheckResult advance(int budget, long deadline) {
      origin.requireServerThread();
      if (budget < 0) {
        throw new IllegalArgumentException("Negative failed item-proof recheck budget");
      }
      if (!origin.searchContextCurrent()) {
        return finish(0, contextInvalidation());
      }
      int used = 0;
      var ports = origin.ports();
      while (portIndex < ports.size()
          && used < budget
          && (deadline == Long.MAX_VALUE || System.nanoTime() - deadline < 0)) {
        var port = ports.get(portIndex);
        used++;
        boolean current;
        if (port.patternInput()) {
          current = port.sameLiveStamp(origin.level());
        } else if (port.kind().resource() == ResourceType.ITEM) {
          current = port.itemInputSlotCurrent(origin.level(), slotIndex);
        } else {
          current = port.matchesPreparation(origin.level());
        }
        if (!current) {
          long actual = port.patternInput() ? -1 : port.identity().resourceRevision();
          return finish(
              used,
              Optional.of(
                  new RecipeExecutionTicket.Invalidation(
                      RecipeExecutionTicket.Fence.PORT_CONTENTS,
                      port.partId(),
                      port.revision(),
                      actual)));
        }
        if (port.patternInput()
            || port.kind().resource() != ResourceType.ITEM
            || ++slotIndex >= Math.max(1, port.itemSlotCount())) {
          portIndex++;
          slotIndex = 0;
        }
      }
      if (!origin.searchContextCurrent()) {
        return finish(used, contextInvalidation());
      }
      if (portIndex == ports.size()) {
        return finish(used, Optional.empty());
      }
      return new RecheckResult(false, used, Optional.empty());
    }

    private Optional<RecipeExecutionTicket.Invalidation> contextInvalidation() {
      return Optional.of(
          origin.searchContextInvalidation().orElseGet(
              () -> new RecipeExecutionTicket.Invalidation(RecipeExecutionTicket.Fence.STRUCTURE, "", -1, -1)));
    }

    private RecheckResult finish(int workUsed, Optional<RecipeExecutionTicket.Invalidation> invalidation) {
      portIndex = 0;
      slotIndex = 0;
      return new RecheckResult(true, workUsed, invalidation);
    }
  }

  private RecipeItemPayments() {
  }

  private record PhysicalSlot(Object storage, int slot) {
    @Override
    public boolean equals(Object other) {
      return other instanceof PhysicalSlot value && Objects.equals(storage, value.storage) && slot == value.slot;
    }

    @Override
    public int hashCode() {
      return 31 * Objects.hashCode(storage) + slot;
    }
  }

  /**
   * Per-invocation maximum-demand ledger. Its detached remaining balance is
   * independent of the sampled replacements installed in the caller's map.
   */
  private static final class Slot {
    private final RecipePortSnapshot port;
    private final int index;
    private final ItemStack initialProof;
    private ItemStack remainingProof;
    private boolean toolReserved;
    private boolean fuelContainer;
    private boolean fuelUsed;
    private List<ToolOperation> toolOperations = new ArrayList<>();

    private Slot(RecipePortSnapshot port, int index, ItemStack remainingProof) {
      this.port = port;
      this.index = index;
      initialProof = remainingProof.copy();
      this.remainingProof = remainingProof;
    }
  }

  /**
   * Budgeted joint proof. Special payments reserve capacity first, then the
   * ordinary input cursor allocates only the remaining count in each physical
   * slot.
   */
  public static final class AllocationCursor {
    private enum Stage {
      INPUT_ROWS,
      INPUT_MEMBERS,
      TOOL_ROWS,
      FUEL_ROWS,
      CAPTURE,
      TOOL_SUPPLIES,
      TOOL_DEMANDS,
      TOOLS,
      RESET_TOOL_ROWS,
      RESET_FUEL_ROWS,
      RESET_SLOTS,
      TOOL_WITNESS,
      FUEL_DEMANDS,
      FUEL_SUPPLIES,
      FUELS,
      FUEL_WITNESS,
      CAPACITIES,
      ORDINARY,
      FREEZE_TOOLS,
      FREEZE_FUELS,
      PUBLISH,
      COMPLETE
    }

    private final RecipeExecutionTicket ticket;
    private final MachineRecipe recipe;
    private final RecipeCandidate<ItemResourceKey> candidate;
    private final Batch batch;
    private final RecipeItemInputAllocation.MatchingSlots matchingSlots;
    private final boolean fixedDemand;
    private final Map<String, Set<Item>> inputTypes = new HashMap<>();
    private final Set<String> fuelSelectors = new HashSet<>();
    private final List<Slot> slots = new ArrayList<>();
    private List<List<ToolOperation>> plannedTools = new ArrayList<>();
    private List<List<FuelOperation>> plannedFuels = new ArrayList<>();
    private final Set<PhysicalSlot> seen = new HashSet<>();
    private Map<RecipeItemInputAllocation.PhysicalSlot, Long> capacities = new HashMap<>();
    private Stage stage = Stage.INPUT_ROWS;
    private Stage afterReset;
    private int inputRowIndex;
    private int inputMemberIndex;
    private List<ItemStack> inputMembers = List.of();
    private int setupIndex;
    private ToolCapacityAllocation.Supply[] toolSupplies;
    private ToolCapacityAllocation.Demand[] toolDemands;
    private int portIndex;
    private int slotIndex;
    private int toolWitnessIndex;
    private int capacityIndex;
    private RecipeItemInputAllocation.Cursor ordinary;
    private RecipeItemInputAllocation pendingAllocation;
    private RecipeItemInputAllocation result;
    private List<List<ToolOperation>> frozenTools;
    private List<List<FuelOperation>> frozenFuels;
    private List<ToolOperation> frozenToolRow;
    private List<FuelOperation> frozenFuelRow;
    private int freezeRow;
    private int freezeOperation;
    private boolean closed;
    private ToolCapacityAllocation toolAllocation;
    private FuelHeatAllocation fuelAllocation;
    private List<Slot> fuelSources = List.of();
    private List<FuelHeatAllocation.Demand> fuelDemands = List.of();
    private List<FuelHeatAllocation.Supply> fuelSupplies = List.of();
    private FuelHeatAllocation.WitnessCursor fuelWitness;
    private InconclusiveAllocationException inconclusive;

    private AllocationCursor(RecipeExecutionTicket ticket, MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, Batch batch, RecipeItemInputAllocation.MatchingSlots matchingSlots, boolean fixedDemand) {
      this.ticket = ticket;
      this.recipe = recipe;
      this.candidate = candidate;
      this.batch = batch;
      this.matchingSlots = matchingSlots;
      this.fixedDemand = fixedDemand;
      if (recipe.itemPayments().isEmpty()) {
        stage = Stage.ORDINARY;
        return;
      }
    }

    public boolean complete() {
      return stage == Stage.COMPLETE;
    }

    public Optional<RecipeItemInputAllocation> allocation() {
      if (!complete()) {
        throw new IllegalStateException("Joint item allocation is still in progress");
      }
      return Optional.ofNullable(result);
    }

    public int advance(int budget) {
      ticket.requireServerThread();
      if (closed && !complete()) {
        throw new IllegalStateException("Joint item allocation is closed");
      }
      if (budget < 0) {
        throw new IllegalArgumentException("Negative joint item allocation budget");
      }
      if (budget > 0 && inconclusive != null) {
        throw inconclusive;
      }
      int used = 0;
      while (!complete() && used < budget) {
        try {
          switch (stage) {
            case INPUT_ROWS -> {
              used++;
              prepareInputRow();
            }
            case INPUT_MEMBERS -> {
              used++;
              prepareInputMember();
            }
            case TOOL_ROWS -> {
              used++;
              if (setupIndex < recipe.itemPayments().tools().size()) {
                plannedTools.add(new ArrayList<>());
                setupIndex++;
              } else {
                setupIndex = 0;
                stage = Stage.FUEL_ROWS;
              }
            }
            case FUEL_ROWS -> {
              used++;
              if (setupIndex < recipe.itemPayments().fuels().size()) {
                fuelSelectors.add(recipe.itemPayments().fuels().get(setupIndex++).selector());
                plannedFuels.add(new ArrayList<>());
              } else {
                setupIndex = 0;
                stage = Stage.CAPTURE;
              }
            }
            case CAPTURE -> {
              used++;
              captureNextSlot();
            }
            case TOOL_SUPPLIES -> {
              used++;
              prepareToolSupply();
            }
            case TOOL_DEMANDS -> {
              used++;
              prepareToolDemand();
            }
            case TOOLS -> {
              if (toolAllocation == null) {
                toolAllocation = beginToolAllocation();
              }
              int work = toolAllocation.advance(budget - used);
              used += work;
              if (!toolAllocation.complete()) {
                if (work == 0) {
                  return used;
                }
                continue;
              }
              if (toolAllocation.inconclusive()) {
                inconclusive = new InconclusiveAllocationException(
                    InconclusiveAllocationException.Kind.TOOL,
                    ticket,
                    recipe,
                    candidate,
                    fixedDemand);
                throw inconclusive;
              }
              if (!toolAllocation.feasible()) {
                fail();
                continue;
              }
              beginSpecialReset(Stage.TOOL_WITNESS);
            }
            case RESET_TOOL_ROWS -> {
              used++;
              if (setupIndex < plannedTools.size()) {
                plannedTools.set(setupIndex++, new ArrayList<>());
              } else {
                setupIndex = 0;
                stage = Stage.RESET_FUEL_ROWS;
              }
            }
            case RESET_FUEL_ROWS -> {
              used++;
              if (setupIndex < plannedFuels.size()) {
                plannedFuels.set(setupIndex++, new ArrayList<>());
              } else {
                setupIndex = 0;
                stage = Stage.RESET_SLOTS;
              }
            }
            case RESET_SLOTS -> {
              used++;
              resetSpecialSlot();
            }
            case TOOL_WITNESS -> {
              used++;
              applyNextToolOperation();
            }
            case FUEL_DEMANDS -> {
              used++;
              prepareFuelDemand();
            }
            case FUEL_SUPPLIES -> {
              used++;
              prepareFuelSupply();
            }
            case FUELS -> {
              int work = fuelAllocation.advance(budget - used);
              used += work;
              if (fuelAllocation.status() == FuelHeatAllocation.Status.PENDING) {
                continue;
              }
              if (fuelAllocation.status() == FuelHeatAllocation.Status.INCONCLUSIVE) {
                // FuelHeatAllocation has reached a terminal proof bound. Stop
                // this attempt explicitly rather than reporting an empty
                // allocation or leaving the owner permanently pending.
                inconclusive = new InconclusiveAllocationException(
                    InconclusiveAllocationException.Kind.FUEL,
                    ticket,
                    recipe,
                    candidate,
                    fixedDemand);
                throw inconclusive;
              }
              if (fuelAllocation.status() == FuelHeatAllocation.Status.INFEASIBLE) {
                rejectToolWitness();
                continue;
              }
              fuelWitness = fuelAllocation.beginWitness();
              stage = Stage.FUEL_WITNESS;
            }
            case FUEL_WITNESS -> {
              int work = fuelWitness.advance(budget - used, this::applyFuelOperation);
              used += work;
              if (fuelWitness.complete()) {
                closeFuelWitness();
                stage = Stage.CAPACITIES;
              } else if (work == 0) {
                return used;
              }
            }
            case CAPACITIES -> {
              used++;
              buildCapacity();
            }
            case ORDINARY -> {
              if (ordinary == null) {
                ordinary = candidate == null ? RecipeItemInputAllocation.beginWithCapacities(
                    recipe,
                    ticket,
                    batch.instances(),
                    batch.mode() == ParallelMode.AGGREGATED,
                    capacities) : RecipeItemInputAllocation.beginJointSelected(
                        candidate,
                        recipe,
                        ticket,
                        batch.instances(),
                        batch.mode() == ParallelMode.AGGREGATED,
                        matchingSlots,
                        capacities);
              }
              int work = ordinary.advance(budget - used);
              used += work;
              if (work == 0 && !ordinary.complete()) {
                return used;
              }
              if (ordinary.complete()) {
                var allocation = ordinary.allocation();
                if (allocation.isPresent()) {
                  pendingAllocation = allocation.orElseThrow();
                  frozenTools = new ArrayList<>();
                  frozenFuels = new ArrayList<>();
                  frozenToolRow = new ArrayList<>();
                  frozenFuelRow = new ArrayList<>();
                  stage = Stage.FREEZE_TOOLS;
                } else if (fuelAllocation != null && fuelAllocation.status() == FuelHeatAllocation.Status.FEASIBLE) {
                  rejectFuelWitness();
                } else {
                  rejectToolWitness();
                }
              }
            }
            case FREEZE_TOOLS -> {
              used++;
              freezeNextToolOperation();
            }
            case FREEZE_FUELS -> {
              used++;
              freezeNextFuelOperation();
            }
            case PUBLISH -> {
              used++;
              var witness = new PaymentWitness(
                  Collections.unmodifiableList(frozenTools),
                  Collections.unmodifiableList(frozenFuels));
              result = pendingAllocation.withPaymentWitness(witness);
              stage = Stage.COMPLETE;
            }
            case COMPLETE -> throw new IllegalStateException("Completed joint item allocation");
          }
        } catch (ArithmeticException overflow) {
          fail();
        }
      }
      if (complete()) {
        close();
      }
      return used;
    }

    public void close() {
      if (closed) {
        return;
      }
      closed = true;
      inputMembers = List.of();
      toolSupplies = null;
      toolDemands = null;
      fuelDemands = List.of();
      fuelSupplies = List.of();
      closeFuelWitness();
      if (fuelAllocation != null) {
        fuelAllocation.close();
        fuelAllocation = null;
      }
      if (ordinary != null) {
        ordinary.close();
      }
      if (toolAllocation != null) {
        toolAllocation.close();
      }
      pendingAllocation = null;
      plannedTools = List.of();
      plannedFuels = List.of();
      frozenTools = null;
      frozenFuels = null;
      frozenToolRow = null;
      frozenFuelRow = null;
    }

    private void freezeNextToolOperation() {
      if (freezeRow == plannedTools.size()) {
        freezeRow = 0;
        freezeOperation = 0;
        stage = Stage.FREEZE_FUELS;
        return;
      }
      var operations = plannedTools.get(freezeRow);
      if (freezeOperation < operations.size()) {
        frozenToolRow.add(operations.get(freezeOperation++));
      } else {
        frozenTools.add(Collections.unmodifiableList(frozenToolRow));
        frozenToolRow = new ArrayList<>();
        freezeRow++;
        freezeOperation = 0;
      }
    }

    private void freezeNextFuelOperation() {
      if (freezeRow == plannedFuels.size()) {
        stage = Stage.PUBLISH;
        return;
      }
      var operations = plannedFuels.get(freezeRow);
      if (freezeOperation < operations.size()) {
        frozenFuelRow.add(operations.get(freezeOperation++));
      } else {
        frozenFuels.add(Collections.unmodifiableList(frozenFuelRow));
        frozenFuelRow = new ArrayList<>();
        freezeRow++;
        freezeOperation = 0;
      }
    }

    private void prepareInputRow() {
      if (inputRowIndex == recipe.inputs().size()) {
        stage = Stage.TOOL_ROWS;
        return;
      }
      var input = recipe.inputs().get(inputRowIndex);
      inputMembers = input.matcher().map(ItemInputMatcher::candidates)
          .orElseGet(() -> List.of(input.ingredientStack()));
      inputMemberIndex = 0;
      stage = Stage.INPUT_MEMBERS;
    }

    private void prepareInputMember() {
      if (inputMemberIndex == inputMembers.size()) {
        inputMembers = List.of();
        inputRowIndex++;
        stage = Stage.INPUT_ROWS;
        return;
      }
      var input = recipe.inputs().get(inputRowIndex);
      inputTypes.computeIfAbsent(input.selector(), ignored -> new HashSet<>())
          .add(inputMembers.get(inputMemberIndex++).getItem());
    }

    private void captureNextSlot() {
      if (portIndex == ticket.ports().size()) {
        toolSupplies = new ToolCapacityAllocation.Supply[slots.size()];
        toolDemands = new ToolCapacityAllocation.Demand[recipe.itemPayments().tools().size()];
        setupIndex = 0;
        stage = Stage.TOOL_SUPPLIES;
        return;
      }
      var port = ticket.ports().get(portIndex);
      if (port.kind() != PortKind.ITEM_INPUT || slotIndex == port.itemSlotCount()) {
        portIndex++;
        slotIndex = 0;
        return;
      }
      int index = slotIndex++;
      var identity = port.physicalIdentity();
      var key = port.itemKey(index);
      boolean fuel = !port.patternInput() && fuelSelectors.contains(port.selector());
      if (key != null
          && port.itemAmount(index) > 0
          && seen.add(new PhysicalSlot(identity, index))
          && (fuel || inputTypes.getOrDefault(port.selector(), Set.of()).contains(port.copyItem(index).getItem()))) {
        slots.add(new Slot(port, index, port.copyItem(index)));
      }
    }

    private void prepareToolSupply() {
      if (setupIndex < slots.size()) {
        var stack = slots.get(setupIndex).initialProof;
        toolSupplies[setupIndex++] = stack.isDamageableItem() ? new ToolCapacityAllocation.Supply(
            stack.getCount(),
            stack.getMaxDamage(),
            stack.getDamageValue()) : new ToolCapacityAllocation.Supply(1, 1, 0);
      } else {
        setupIndex = 0;
        stage = Stage.TOOL_DEMANDS;
      }
    }

    private void prepareToolDemand() {
      var tools = recipe.itemPayments().tools();
      if (setupIndex < tools.size()) {
        var tool = tools.get(setupIndex);
        var input = recipe.inputs().get(tool.row());
        toolDemands[setupIndex++] = new ToolCapacityAllocation.Demand(
            batch.quantity(input.amount(), input.parallelUnaffected()),
            tool.durability());
      } else {
        setupIndex = 0;
        stage = Stage.TOOLS;
      }
    }

    private ToolCapacityAllocation beginToolAllocation() {
      var supplies = toolSupplies;
      var demands = toolDemands;
      toolSupplies = null;
      toolDemands = null;
      var tools = recipe.itemPayments().tools();
      return new ToolCapacityAllocation(supplies, demands, (row, supply) -> {
        var tool = tools.get(row);
        var input = recipe.inputs().get(tool.row());
        var slot = slots.get(supply);
        return !slot.port.patternInput()
            && slot.port.selector().equals(input.selector())
            && toolMatches(input, slot.initialProof);
      });
    }

    private void applyNextToolOperation() {
      if (toolWitnessIndex < toolAllocation.operationCount()) {
        var operation = toolAllocation.operation(toolWitnessIndex++);
        var slot = slots.get(operation.supply());
        slot.toolReserved = true;
        var toolOperation = new ToolOperation(slot, operation.amount(), operation.durability());
        slot.toolOperations.add(toolOperation);
        plannedTools.get(operation.row()).add(toolOperation);
        slot.remainingProof = damaged(slot.remainingProof, operation.amount(), operation.durability());
      } else if (fuelAllocation != null) {
        // A rejected fuel witness resumes its original detached solver after
        // the same tool witness has rebuilt the physical scratch balances.
        stage = Stage.FUELS;
      } else {
        fuelSources = new ArrayList<>();
        fuelDemands = new ArrayList<>();
        fuelSupplies = new ArrayList<>();
        setupIndex = 0;
        stage = Stage.FUEL_DEMANDS;
      }
    }

    private void prepareFuelDemand() {
      if (setupIndex < recipe.itemPayments().fuels().size()) {
        var fuel = recipe.itemPayments().fuels().get(setupIndex++);
        int attempts = batch.attempts(fuel.parallelUnaffected());
        if (attempts == 0) {
          fuelDemands.add(new FuelHeatAllocation.Demand(fuel.burnTime(), 0, fuel.selector()));
        } else if (batch.mode() == ParallelMode.AGGREGATED) {
          fuelDemands
              .add(new FuelHeatAllocation.Demand(Math.multiplyExact(fuel.burnTime(), attempts), 1, fuel.selector()));
        } else {
          fuelDemands.add(new FuelHeatAllocation.Demand(fuel.burnTime(), attempts, fuel.selector()));
        }
      } else {
        setupIndex = 0;
        stage = Stage.FUEL_SUPPLIES;
      }
    }

    private void prepareFuelSupply() {
      if (setupIndex < slots.size()) {
        var slot = slots.get(setupIndex++);
        if (slot.remainingProof.isEmpty() || slot.port.patternInput() || slot.toolReserved) {
          return;
        }
        int burn = slot.remainingProof.getBurnTime(RecipeType.SMELTING);
        if (burn <= 0 || !fuelSelectors.contains(slot.port.selector())) {
          return;
        }
        var remainder = slot.remainingProof.getCraftingRemainingItem();
        if (!remainder.isEmpty() && slot.remainingProof.getCount() != 1) {
          return;
        }
        fuelSources.add(slot);
        fuelSupplies.add(
            new FuelHeatAllocation.Supply(
                burn,
                slot.remainingProof.getCount(),
                !remainder.isEmpty(),
                slot.port.selector()));
      } else {
        fuelAllocation = new FuelHeatAllocation(fuelDemands, fuelSupplies);
        fuelDemands = List.of();
        fuelSupplies = List.of();
        stage = Stage.FUELS;
      }
    }

    private void applyFuelOperation(FuelHeatAllocation.Operation proof) {
      var slot = fuelSources.get(proof.supply());
      int burn = slot.remainingProof.getBurnTime(RecipeType.SMELTING);
      slot.fuelUsed = true;
      slot.fuelContainer = !slot.remainingProof.getCraftingRemainingItem().isEmpty();
      var operation = new FuelOperation(slot, proof.amount(), burn);
      plannedFuels.get(proof.demand()).add(operation);
      slot.remainingProof = consumedFuel(slot.remainingProof, proof.amount());
    }

    private void closeFuelWitness() {
      if (fuelWitness != null) {
        fuelWitness.close();
        fuelWitness = null;
      }
    }

    private void discardOrdinary() {
      capacities = new HashMap<>();
      capacityIndex = 0;
      if (ordinary != null) {
        ordinary.close();
        ordinary = null;
      }
    }

    private void beginSpecialReset(Stage next) {
      discardOrdinary();
      closeFuelWitness();
      setupIndex = 0;
      toolWitnessIndex = 0;
      afterReset = next;
      stage = Stage.RESET_TOOL_ROWS;
    }

    private void resetSpecialSlot() {
      if (setupIndex < slots.size()) {
        var slot = slots.get(setupIndex++);
        slot.remainingProof = slot.initialProof.copy();
        slot.toolReserved = false;
        slot.fuelContainer = false;
        slot.fuelUsed = false;
        slot.toolOperations = new ArrayList<>();
      } else {
        setupIndex = 0;
        stage = afterReset;
      }
    }

    private void rejectFuelWitness() {
      fuelAllocation.rejectSolution();
      beginSpecialReset(Stage.TOOL_WITNESS);
    }

    private void rejectToolWitness() {
      if (toolAllocation == null) {
        // Ordinary-only probes have no special witness to retry.
        fail();
        return;
      }
      toolAllocation.rejectSolution();
      discardOrdinary();
      closeFuelWitness();
      if (fuelAllocation != null) {
        fuelAllocation.close();
      }
      fuelAllocation = null;
      fuelSources = List.of();
      stage = Stage.TOOLS;
    }

    private void buildCapacity() {
      if (capacityIndex == slots.size()) {
        stage = Stage.ORDINARY;
        return;
      }
      int index = capacityIndex++;
      var slot = slots.get(index);
      int requiredTools = toolAllocation.reservedItems(index);
      long fuelConsumed = slot.fuelUsed
          && !slot.fuelContainer ? slot.initialProof.getCount() - slot.remainingProof.getCount() : 0;
      long initialItems = slot.port.patternInput() ? slot.port.itemAmount(slot.index) : slot.initialProof.getCount();
      long available = ordinaryCapacity(initialItems, requiredTools, fuelConsumed, slot.fuelContainer);
      capacities.put(new RecipeItemInputAllocation.PhysicalSlot(slot.port.physicalIdentity(), slot.index), available);
    }

    private void fail() {
      result = null;
      stage = Stage.COMPLETE;
    }
  }

  public static AllocationCursor beginAllocation(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
    return new AllocationCursor(
        ticket,
        recipe,
        null,
        new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
        null,
        false);
  }

  public static AllocationCursor beginSelectedAllocation(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe recipe, RecipeItemInputAllocation.MatchingSlots matchingSlots) {
    return new AllocationCursor(
        ticket,
        recipe,
        candidate,
        new Batch(1, ParallelMode.INDEPENDENT_RUNS),
        matchingSlots,
        true);
  }

  static AllocationCursor beginBatchAllocation(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe recipe, int instances, boolean aggregate, RecipeItemInputAllocation selected) {
    return new AllocationCursor(
        ticket,
        recipe,
        candidate,
        new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
        selected == null ? null : selected.matchingSlots(),
        false);
  }

  private static Optional<RecipeItemInputAllocation> jointAllocation(RecipeExecutionTicket ticket, MachineRecipe recipe, Batch batch, RecipeItemInputAllocation.MatchingSlots matchingSlots) {
    var cursor = new AllocationCursor(ticket, recipe, null, batch, matchingSlots, false);
    try {
      while (!cursor.complete()) {
        int used = cursor.advance(Integer.MAX_VALUE);
        if (used == 0 && !cursor.complete()) {
          throw new IllegalStateException(
              "Synchronous item allocation cannot wait for solver memory; use a resumable cursor");
        }
      }
      return cursor.allocation();
    } finally {
      cursor.close();
    }
  }

  private enum ParallelMode {
    AGGREGATED,
    INDEPENDENT_RUNS
  }

  private record Batch(int instances, ParallelMode mode) {
    int attempts(boolean parallelUnaffected) {
      return mode == ParallelMode.AGGREGATED && parallelUnaffected ? 1 : instances;
    }

    long quantity(long amount, boolean parallelUnaffected) {
      return Math.multiplyExact(amount, attempts(parallelUnaffected));
    }
  }

  private record DebitTarget(long seed, Map<String, NonNullList<ItemStack>> replacements) {
  }

  private record ToolOperation(Slot slot, long amount, int durability) {
  }

  private record FuelOperation(Slot slot, long count, int burnTime) {
  }

  /**
   * Immutable completed lists, owned exclusively by the allocation freeze stages.
   */
  static final class PaymentWitness {
    private final List<List<ToolOperation>> tools;
    private final List<List<FuelOperation>> fuels;

    private PaymentWitness(List<List<ToolOperation>> tools, List<List<FuelOperation>> fuels) {
      this.tools = tools;
      this.fuels = fuels;
    }

    List<List<ToolOperation>> tools() {
      return tools;
    }

    List<List<FuelOperation>> fuels() {
      return fuels;
    }
  }

  /** Tracks whole-fuel rounding separately for each independent paid run. */
  static final class FuelDemand {
    private final long perRun;
    private int runs;
    private long remaining;

    FuelDemand(long perRun, int runs) {
      if (perRun < 1 || runs < 0) {
        throw new IllegalArgumentException("Invalid fuel demand");
      }
      this.perRun = perRun;
      this.runs = runs;
      remaining = runs == 0 ? 0 : perRun;
    }

    int consume(int available, int burnTime) {
      if (available < 0 || burnTime < 1) {
        throw new IllegalArgumentException("Invalid fuel supply");
      }
      if (paid() || available == 0) {
        return 0;
      }
      long first = 1 + (remaining - 1) / burnTime;
      if (first > available) {
        remaining -= Math.multiplyExact((long) available, burnTime);
        return available;
      }
      int taken = Math.toIntExact(first);
      runs--;
      if (runs == 0) {
        remaining = 0;
        return taken;
      }
      long perCompleteRun = 1 + (perRun - 1) / burnTime;
      int completed = (int) Math.min(runs, (available - taken) / perCompleteRun);
      taken += Math.toIntExact(Math.multiplyExact((long) completed, perCompleteRun));
      runs -= completed;
      if (runs == 0) {
        remaining = 0;
        return taken;
      }
      remaining = perRun - Math.multiplyExact((long) available - taken, burnTime);

      return available;
    }

    boolean paid() {
      return runs == 0;
    }
  }

  public static boolean available(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
    return recipe == null
        || recipe.itemPayments().isEmpty()
        || jointAllocation(
            ticket,
            recipe,
            new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
            null).isPresent();
  }

  /**
   * Synchronous compatibility helper for direct callers; production starters pass
   * their prepared allocation.
   */
  static boolean apply(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, long seed, Map<String, NonNullList<ItemStack>> replacements) {
    return recipe.inputs().isEmpty() && recipe.itemPayments().isEmpty()
        || prepare(
            ticket,
            recipe,
            new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
            Optional.of(new DebitTarget(seed, replacements)),
            null).isPresent();
  }

  static boolean apply(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, long seed, Map<String, NonNullList<ItemStack>> replacements, RecipeItemInputAllocation allocation) {
    return recipe.inputs().isEmpty() && recipe.itemPayments().isEmpty()
        || prepare(
            ticket,
            recipe,
            new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
            Optional.of(new DebitTarget(seed, replacements)),
            allocation).isPresent();
  }

  public static Optional<List<RecipeItemCallbackService.InputItem>> toolSlices(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
    return prepare(
        ticket,
        recipe,
        new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
        Optional.empty(),
        null);
  }

  static Optional<List<RecipeItemCallbackService.InputItem>> toolSlices(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, RecipeItemInputAllocation allocation) {
    return prepare(
        ticket,
        recipe,
        new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
        Optional.empty(),
        allocation);
  }

  private static Optional<List<RecipeItemCallbackService.InputItem>> prepare(RecipeExecutionTicket ticket, MachineRecipe recipe, Batch batch, Optional<DebitTarget> target, RecipeItemInputAllocation selectedAllocation) {
    ticket.requireServerThread();
    try {
      var allocation = selectedAllocation;
      boolean selected = allocation != null && allocation.matchesInstances(batch.instances());
      if (!selected || !recipe.itemPayments().isEmpty() && allocation.paymentWitness() == null) {
        allocation = jointAllocation(ticket, recipe, batch, null).orElse(null);
        selected = false;
      }
      if (allocation == null) {
        return Optional.empty();
      }
      var witness = allocation.paymentWitness();
      // Production starters pass the allocation prepared by search/admission.
      // Materialize only its selected physical addresses from this ticket; the
      // complete scan and allocation remain for direct compatibility callers
      // without a complete ordinary/tool/fuel witness.
      var slots = selected ? captureSelectedSlots(ticket, allocation, witness) : captureSlots(ticket, recipe);
      if (slots == null || !reserveOrdinaryAllocation(allocation, slots)) {
        return Optional.empty();
      }
      var slices = new ArrayList<RecipeItemCallbackService.InputItem>();
      if (witness == null) {
        if (!prepareTools(recipe, batch, slots, target, slices)
            || !prepareFuels(recipe.itemPayments().fuels(), batch, slots, target)) {
          return Optional.empty();
        }
      } else if (!prepareWitness(recipe, batch, slots, target, slices, witness)) {
        return Optional.empty();
      }

      return Optional.of(List.copyOf(slices));
    } catch (ArithmeticException overflow) {
      return Optional.empty();
    }
  }

  private static List<Slot> captureSelectedSlots(RecipeExecutionTicket ticket, RecipeItemInputAllocation allocation, PaymentWitness witness) {
    var currentViews = inputViews(ticket);
    var selected = new HashMap<PhysicalSlot, Slot>();
    if (witness != null) {
      for (var operations : witness.tools()) {
        for (var operation : operations) {
          var proof = operation.slot();
          if (!addSelectedSlot(currentViews, selected, proof.port, proof.index, proof.port.itemKey(proof.index))) {
            return null;
          }
        }
      }
      for (var operations : witness.fuels()) {
        for (var operation : operations) {
          var proof = operation.slot();
          if (!addSelectedSlot(currentViews, selected, proof.port, proof.index, proof.port.itemKey(proof.index))) {
            return null;
          }
        }
      }
    }
    for (var slice : allocation.reservedSlices()) {
      if (!addSelectedSlot(currentViews, selected, slice.port(), slice.slot(), slice.key())) {
        return null;
      }
    }
    return new ArrayList<>(selected.values());
  }

  static Map<Object, List<RecipePortSnapshot>> inputViews(RecipeExecutionTicket ticket) {
    ticket.requireServerThread();
    var views = new HashMap<Object, List<RecipePortSnapshot>>();
    for (var port : ticket.ports()) {
      if (port.kind() == PortKind.ITEM_INPUT) {
        views.computeIfAbsent(port.physicalIdentity(), ignored -> new ArrayList<>()).add(port);
      }
    }
    return views;
  }

  /**
   * Rebind one captured slice to the same physical view and exact component key.
   */
  static RecipePortSnapshot bindInputSlot(Map<Object, List<RecipePortSnapshot>> views, RecipePortSnapshot expected, int index, ItemResourceKey key) {
    var current = views.getOrDefault(expected.physicalIdentity(), List.of()).stream().filter(expected::samePaymentView)
        .findFirst().orElse(null);
    if (current == null
        || index < 0
        || index >= current.itemSlotCount()
        || !key.equals(current.itemKey(index))
        || current.itemAmount(index) <= 0) {
      return null;
    }
    return current;
  }

  private static boolean addSelectedSlot(Map<Object, List<RecipePortSnapshot>> currentViews, Map<PhysicalSlot, Slot> selected, RecipePortSnapshot expectedView, int index, ItemResourceKey expectedKey) {
    var currentView = bindInputSlot(currentViews, expectedView, index, expectedKey);
    if (currentView == null) {
      return false;
    }
    var stack = currentView.copyItem(index);
    if (stack.isEmpty()) {
      return false;
    }
    var physical = new PhysicalSlot(currentView.physicalIdentity(), index);
    var existing = selected.get(physical);
    if (existing != null) {
      return ItemStack.isSameItemSameComponents(existing.initialProof, stack)
          && existing.initialProof.getCount() == stack.getCount()
          && existing.port.itemAmount(existing.index) == currentView.itemAmount(index);
    }
    selected.put(physical, new Slot(currentView, index, stack));
    return true;
  }

  private static List<Slot> captureSlots(RecipeExecutionTicket ticket, MachineRecipe recipe) {
    var inputTypes = new HashMap<String, Set<Item>>();
    for (var input : recipe.inputs()) {
      var candidates = input.matcher().map(ItemInputMatcher::candidates)
          .orElseGet(() -> List.of(input.ingredientStack()));
      for (var candidate : candidates) {
        inputTypes.computeIfAbsent(input.selector(), ignored -> new HashSet<>()).add(candidate.getItem());
      }
    }
    var fuelSelectors = new HashSet<String>();
    recipe.itemPayments().fuels().forEach(fuel -> fuelSelectors.add(fuel.selector()));
    var slots = new ArrayList<Slot>();
    var seen = new HashSet<PhysicalSlot>();
    for (var port : ticket.ports()) {
      if (port.kind() != PortKind.ITEM_INPUT) {
        continue;
      }
      var identity = port.physicalIdentity();
      var types = inputTypes.get(port.selector());
      boolean fuel = !port.patternInput() && fuelSelectors.contains(port.selector());
      for (int index = 0; index < port.itemSlotCount(); index++) {
        if (port.itemAmount(index) > 0
            && seen.add(new PhysicalSlot(identity, index))
            && (fuel || types != null && port.hasItemType(index, types))) {
          slots.add(new Slot(port, index, port.copyItem(index)));
        }
      }
    }

    return slots;
  }

  /**
   * A direct item-only first row takes what remains after exact group selections.
   */
  static int ordinaryPaymentRow(List<ItemAmount> inputs, int index) {
    if (!inputs.getFirst().ignoresComponents()) {
      return index;
    }
    return index + 1 == inputs.size() ? 0 : index + 1;
  }

  private static boolean reserveOrdinaryAllocation(RecipeItemInputAllocation allocation, List<Slot> slots) {
    var physical = new HashMap<PhysicalSlot, Slot>();
    var patternBalances = new HashMap<PhysicalSlot, Long>();
    for (var slot : slots) {
      physical.put(new PhysicalSlot(slot.port.physicalIdentity(), slot.index), slot);
    }
    for (var slice : allocation.reservedSlices()) {
      var address = new PhysicalSlot(slice.port().physicalIdentity(), slice.slot());
      var slot = physical.get(address);
      if (slot == null || slot.remainingProof.isEmpty()) {
        return false;
      }
      if (slot.port.patternInput()) {
        long available = patternBalances.getOrDefault(address, slot.port.itemAmount(slot.index));
        if (slice.count() > available) {
          return false;
        }
        patternBalances.put(address, available - slice.count());
        continue;
      }
      if (slice.count() > slot.remainingProof.getCount()) {
        return false;
      }
      slot.remainingProof = slot.remainingProof
          .copyWithCount(Math.toIntExact(slot.remainingProof.getCount() - slice.count()));
    }
    return true;
  }

  private static boolean prepareWitness(MachineRecipe recipe, Batch batch, List<Slot> slots, Optional<DebitTarget> target, List<RecipeItemCallbackService.InputItem> slices, PaymentWitness witness) {
    var physical = new HashMap<PhysicalSlot, Slot>();
    for (var slot : slots) {
      physical.put(new PhysicalSlot(slot.port.physicalIdentity(), slot.index), slot);
    }
    var mappedTools = new ArrayList<List<ToolOperation>>();
    var tools = recipe.itemPayments().tools();
    if (witness.tools().size() != tools.size()) {
      return false;
    }
    for (int index = 0; index < tools.size(); index++) {
      var tool = tools.get(index);
      var input = recipe.inputs().get(tool.row());
      long required = batch.quantity(input.amount(), input.parallelUnaffected());
      var operations = new ArrayList<ToolOperation>();
      for (var proof : witness.tools().get(index)) {
        var slot = physical.get(new PhysicalSlot(proof.slot().port.physicalIdentity(), proof.slot().index));
        if (slot == null
            || !slot.port.selector().equals(input.selector())
            || slot.port.patternInput()
            || proof.amount() > required
            || !toolMatches(input, slot.remainingProof)
            || proof.amount() > toolCapacity(slot.remainingProof, tool.durability())) {
          return false;
        }
        slices.add(new RecipeItemCallbackService.InputItem(tool.row(), slot.remainingProof, proof.amount()));
        var operation = new ToolOperation(slot, proof.amount(), tool.durability());
        operations.add(operation);
        slot.toolReserved = true;
        slot.remainingProof = damaged(slot.remainingProof, proof.amount(), tool.durability());
        required -= proof.amount();
      }
      if (required != 0) {
        return false;
      }
      mappedTools.add(List.copyOf(operations));
      if (target.isPresent()) {
        var debit = target.orElseThrow();
        long count = sampledQuantity(
            input.amount(),
            batch.attempts(input.parallelUnaffected()),
            input.chance(),
            debit.seed() ^ TOOL_SEED ^ tool.row());
        applyTools(operations, count, debit.replacements());
      }
    }

    var mappedFuels = new ArrayList<List<FuelOperation>>();
    var fuels = recipe.itemPayments().fuels();
    if (witness.fuels().size() != fuels.size()) {
      return false;
    }
    for (int index = 0; index < fuels.size(); index++) {
      var fuel = fuels.get(index);
      int attempts = batch.attempts(fuel.parallelUnaffected());
      var demand = fuelDemand(fuel, batch, attempts);
      var operations = new ArrayList<FuelOperation>();
      for (var proof : witness.fuels().get(index)) {
        if (demand.paid()) {
          return false;
        }
        var slot = physical.get(new PhysicalSlot(proof.slot().port.physicalIdentity(), proof.slot().index));
        if (slot == null
            || slot.remainingProof.isEmpty()
            || proof.count() < 1
            || proof.count() > slot.remainingProof.getCount()
            || slot.port.patternInput()
            || slot.toolReserved
            || slot.fuelContainer
            || !slot.port.selector().equals(fuel.selector())
            || proof.burnTime() != slot.remainingProof.getBurnTime(RecipeType.SMELTING)) {
          return false;
        }
        var remainder = slot.remainingProof.getCraftingRemainingItem();
        if (!remainder.isEmpty() && slot.remainingProof.getCount() != 1) {
          return false;
        }
        int take = demand.consume(Math.toIntExact(proof.count()), proof.burnTime());
        if (take != proof.count()) {
          return false;
        }
        slot.fuelUsed = true;
        slot.fuelContainer = !remainder.isEmpty();
        slot.remainingProof = consumedFuel(slot.remainingProof, take);
        operations.add(new FuelOperation(slot, take, proof.burnTime()));
      }
      if (!demand.paid()) {
        return false;
      }
      mappedFuels.add(List.copyOf(operations));
      if (target.isPresent()) {
        var debit = target.orElseThrow();
        int successful = Math.toIntExact(sampledQuantity(1, attempts, fuel.chance(), debit.seed() ^ FUEL_SEED ^ index));
        applyFuels(operations, fuelDemand(fuel, batch, successful), debit.replacements());
      }
    }
    return true;
  }

  private static boolean prepareTools(MachineRecipe recipe, Batch batch, List<Slot> slots, Optional<DebitTarget> target, List<RecipeItemCallbackService.InputItem> slices) {
    for (var tool : recipe.itemPayments().tools()) {
      var input = recipe.inputs().get(tool.row());
      long required = batch.quantity(input.amount(), input.parallelUnaffected());
      var operations = reserveTool(input, tool, required, slots, slices);
      if (operations.isEmpty()) {
        return false;
      }
      if (target.isPresent()) {
        var debit = target.orElseThrow();
        long count = sampledQuantity(
            input.amount(),
            batch.attempts(input.parallelUnaffected()),
            input.chance(),
            debit.seed() ^ TOOL_SEED ^ tool.row());
        applyTools(operations.orElseThrow(), count, debit.replacements());
      }
    }

    return true;
  }

  private static Optional<List<ToolOperation>> reserveTool(ItemAmount input, ItemPaymentData.Tool tool, long required, List<Slot> slots, List<RecipeItemCallbackService.InputItem> slices) {
    var operations = new ArrayList<ToolOperation>();
    for (var slot : slots) {
      if (!slot.port.selector().equals(input.selector())
          || slot.port.patternInput()
          || !toolMatches(input, slot.remainingProof)) {
        continue;
      }
      long take = Math.min(required, toolCapacity(slot.remainingProof, tool.durability()));
      if (take > 0) {
        slot.toolReserved = true;
        slices.add(new RecipeItemCallbackService.InputItem(tool.row(), slot.remainingProof, take));
        operations.add(new ToolOperation(slot, take, tool.durability()));
        slot.remainingProof = damaged(slot.remainingProof, take, tool.durability());
        required -= take;
      }
      if (required == 0) {
        break;
      }
    }

    return required == 0 ? Optional.of(operations) : Optional.empty();
  }

  private static boolean prepareFuels(List<ItemPaymentData.Fuel> fuels, Batch batch, List<Slot> slots, Optional<DebitTarget> target) {
    for (int row = 0; row < fuels.size(); row++) {
      var fuel = fuels.get(row);
      int attempts = batch.attempts(fuel.parallelUnaffected());
      var operations = reserveFuel(fuel, fuelDemand(fuel, batch, attempts), slots);
      if (operations.isEmpty()) {
        return false;
      }
      if (target.isPresent()) {
        var debit = target.orElseThrow();
        int successful = Math.toIntExact(sampledQuantity(1, attempts, fuel.chance(), debit.seed() ^ FUEL_SEED ^ row));
        applyFuels(operations.orElseThrow(), fuelDemand(fuel, batch, successful), debit.replacements());
      }
    }

    return true;
  }

  private static FuelDemand fuelDemand(ItemPaymentData.Fuel fuel, Batch batch, int attempts) {
    if (batch.mode() == ParallelMode.INDEPENDENT_RUNS || attempts == 0) {
      return new FuelDemand(fuel.burnTime(), attempts);
    }

    return new FuelDemand(Math.multiplyExact(fuel.burnTime(), attempts), 1);
  }

  private static Optional<List<FuelOperation>> reserveFuel(ItemPaymentData.Fuel fuel, FuelDemand demand, List<Slot> slots) {
    var operations = new ArrayList<FuelOperation>();
    for (var slot : slots) {
      if (slot.remainingProof.isEmpty()
          || slot.port.patternInput()
          || slot.toolReserved
          || slot.fuelContainer
          || !slot.port.selector().equals(fuel.selector())) {
        continue;
      }
      int burn = slot.remainingProof.getBurnTime(RecipeType.SMELTING);
      if (burn <= 0) {
        continue;
      }
      var remainder = slot.remainingProof.getCraftingRemainingItem();
      if (!remainder.isEmpty() && slot.remainingProof.getCount() != 1) {
        continue;
      }
      int take = demand.consume(slot.remainingProof.getCount(), burn);
      if (take == 0) {
        continue;
      }
      slot.fuelContainer = !remainder.isEmpty();
      operations.add(new FuelOperation(slot, take, burn));
      slot.remainingProof = consumedFuel(slot.remainingProof, take);
      if (demand.paid()) {
        break;
      }
    }

    return demand.paid() ? Optional.of(operations) : Optional.empty();
  }

  private static long sampledQuantity(long amount, int draws, double chance, long seed) {
    if (chance == 1) {
      return Math.multiplyExact(amount, draws);
    }
    if (chance == 0) {
      return 0;
    }
    var random = RandomSource.create(seed);
    long count = 0;
    for (int index = 0; index < draws; index++) {
      if (random.nextDouble() < chance) {
        count = Math.addExact(count, amount);
      }
    }

    return count;
  }

  private static void applyTools(List<ToolOperation> operations, long remaining, Map<String, NonNullList<ItemStack>> replacements) {
    for (var operation : operations) {
      if (remaining == 0) {
        break;
      }
      var slot = operation.slot();
      var contents = replacementContents(slot, replacements);
      long take = Math.min(operation.amount(), remaining);
      contents.set(slot.index, damaged(contents.get(slot.index), take, operation.durability()));
      remaining -= take;
    }
    if (remaining != 0) {
      throw new IllegalStateException("Tool payment differs from its full physical proof");
    }
  }

  private static void applyFuels(List<FuelOperation> operations, FuelDemand demand, Map<String, NonNullList<ItemStack>> replacements) {
    for (var operation : operations) {
      if (demand.paid()) {
        break;
      }
      var slot = operation.slot();
      var contents = replacementContents(slot, replacements);
      int take = demand.consume(Math.toIntExact(operation.count()), operation.burnTime());
      contents.set(slot.index, consumedFuel(contents.get(slot.index), take));
    }
    if (!demand.paid()) {
      throw new IllegalStateException("Fuel payment differs from its full physical proof");
    }
  }

  private static NonNullList<ItemStack> replacementContents(Slot slot, Map<String, NonNullList<ItemStack>> replacements) {
    return replacements.computeIfAbsent(slot.port.partId(), ignored -> slot.port.copyItemContents());
  }

  private static boolean toolMatches(ItemAmount input, ItemStack actual) {
    if (actual.isEmpty() || !actual.isDamageableItem()) {
      return false;
    }
    var matcher = input.matcher().orElse(null);
    if (matcher != null) {
      return toolMatcherMatches(matcher, actual);
    }

    return toolPrototypeMatches(input.ingredientStack(), actual);
  }

  private static boolean toolMatcherMatches(ItemInputMatcher matcher, ItemStack actual) {
    if (matcher instanceof ItemInputMatcher.Exact exact) {
      return toolPrototypeMatches(exact.prototype().item().orElseThrow(), actual);
    }
    if (matcher instanceof ItemInputMatcher.AnyOf anyOf) {
      return anyOf.values().stream().anyMatch(value -> toolMatcherMatches(value, actual));
    }

    // ItemId and Tag are the authoritative identity-only matchers. In
    // particular, Tag membership is already frozen by the published recipe.
    return matcher.matches(actual);
  }

  private static boolean toolPrototypeMatches(ItemStack prototype, ItemStack actual) {
    if (prototype.isEmpty() || !actual.is(prototype.getItem())) {
      return false;
    }
    var expected = prototype.copy();
    var candidate = actual.copy();
    expected.remove(DataComponents.DAMAGE);
    candidate.remove(DataComponents.DAMAGE);
    return ItemStack.isSameItemSameComponents(expected, candidate);
  }

  private static long toolCapacity(ItemStack stack, int durability) {
    if (stack.isEmpty() || !stack.isDamageableItem() || durability <= 0) {
      return 0;
    }
    return toolCapacity(stack.getCount(), stack.getMaxDamage(), stack.getDamageValue(), durability);
  }

  static long toolCapacity(int count, int maximum, int damage, int durability) {
    if (count < 1 || maximum < 1 || damage < 0 || damage >= maximum || durability < 1) {
      throw new IllegalArgumentException("Invalid durable tool state");
    }
    long first = operationsUntilBreak(maximum, damage, durability);
    long rest = operationsUntilBreak(maximum, 0, durability);
    return Math.addExact(first, Math.multiplyExact(count - 1L, rest));
  }

  static int minimumToolItems(ItemStack initial, List<ToolOperation> operations) {
    if (operations.isEmpty()) {
      return 0;
    }
    var amounts = new long[operations.size()];
    var durability = new int[operations.size()];
    for (int index = 0; index < operations.size(); index++) {
      amounts[index] = operations.get(index).amount();
      durability[index] = operations.get(index).durability();
    }
    return minimumToolItems(initial.getCount(), initial.getMaxDamage(), initial.getDamageValue(), amounts, durability);
  }

  static int minimumToolItems(int count, int maximum, int damage, long[] operations, int[] durability) {
    if (operations.length != durability.length || count < 1 || maximum < 1 || damage < 0 || damage >= maximum) {
      throw new IllegalArgumentException("Invalid tool allocation state");
    }
    int low = 1;
    int high = count;
    while (low < high) {
      int middle = low + (high - low) / 2;
      if (supportsToolOperations(middle, maximum, damage, operations, durability)) {
        high = middle;
      } else {
        low = middle + 1;
      }
    }
    if (!supportsToolOperations(low, maximum, damage, operations, durability)) {
      throw new IllegalStateException("Reserved tool operations exceed their initial stack");
    }
    return low;
  }

  static long ordinaryCapacity(long initialItems, int minimumTools, long fuelItems, boolean containerFuel) {
    if (initialItems < 0
        || minimumTools < 0
        || fuelItems < 0
        || minimumTools > initialItems
        || fuelItems > initialItems - minimumTools) {
      throw new IllegalArgumentException("Special item reservation exceeds its physical stack");
    }
    return containerFuel ? 0 : initialItems - minimumTools - fuelItems;
  }

  private static boolean supportsToolOperations(int count, int maximum, int damage, long[] operations, int[] durability) {
    int remaining = count;
    int currentDamage = damage;
    for (int index = 0; index < operations.length; index++) {
      if (operations[index] < 0
          || durability[index] < 1
          || remaining == 0
          || operations[index] > toolCapacity(remaining, maximum, currentDamage, durability[index])) {
        return false;
      }
      var result = toolDamage(remaining, maximum, currentDamage, operations[index], durability[index]);
      remaining = result.count();
      currentDamage = result.damage();
    }
    return true;
  }

  record ToolDamage(int count, int damage) {
  }

  static ToolDamage toolDamage(int count, int maximum, int damage, long operations, int durability) {
    long capacity = toolCapacity(count, maximum, damage, durability);
    if (operations < 0 || operations > capacity) {
      throw new IllegalArgumentException("Tool payment exceeds available durability");
    }
    long first = operationsUntilBreak(maximum, damage, durability);
    if (operations < first) {
      return new ToolDamage(count, Math.toIntExact(damage + Math.multiplyExact(operations, durability)));
    }
    operations -= first;
    long perTool = operationsUntilBreak(maximum, 0, durability);
    int remaining = Math.toIntExact(count - 1L - operations / perTool);
    return new ToolDamage(
        remaining,
        remaining == 0 ? 0 : Math.toIntExact(Math.multiplyExact(operations % perTool, durability)));
  }

  private static long operationsUntilBreak(int maximum, int damage, int durability) {
    return 1 + ((long) maximum - damage - 1) / durability;
  }

  private static ItemStack damaged(ItemStack before, long operations, int durability) {
    var damaged = toolDamage(before.getCount(), before.getMaxDamage(), before.getDamageValue(), operations, durability);
    var result = before.copy();
    result.setCount(damaged.count());
    if (!result.isEmpty()) {
      result.setDamageValue(damaged.damage());
    }
    return result;
  }

  private static ItemStack consumedFuel(ItemStack before, long count) {
    if (count < 1 || count > before.getCount()) {
      throw new IllegalArgumentException("Fuel payment exceeds its physical stack");
    }
    var remainder = before.getCraftingRemainingItem();
    if (!remainder.isEmpty()) {
      if (before.getCount() != 1 || count != 1) {
        throw new IllegalArgumentException("Container fuel requires one item in its slot");
      }
      return remainder.copy();
    }
    return before.copyWithCount(Math.toIntExact(before.getCount() - count));
  }
}
