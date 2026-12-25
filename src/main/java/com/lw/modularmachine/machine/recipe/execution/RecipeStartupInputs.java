package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.ResourceStartLeases.FluidStartLease;
import com.lw.modularmachine.machine.component.ResourceStartLeases.ItemStartLease;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-start inputs shared by ordinary and factory runs. The caller owns the
 * commit decision.
 */
final class RecipeStartupInputs {

    final PatternInputTransaction patterns = new PatternInputTransaction();
    private final Map<String, ItemStartLease> items = new LinkedHashMap<>();
    private final Map<String, FluidStartLease> fluids = new HashMap<>();
    private final RecipeResourceTransaction.Phase itemPhase;
    private final RecipeResourceTransaction.Phase fluidPhase;

    RecipeStartupInputs(RecipeResourceTransaction transaction) {
        transaction.phase().enlist(patterns);
        itemPhase = transaction.phase();
        fluidPhase = transaction.phase();
    }

    /**
     * Prepares item replacements and pattern claims without acquiring resources.
     */
    Map<String, NonNullList<ItemStack>> prepareItemDeductions(RecipeStartPlan plan, RecipeExecutionTicket ticket) {
        var ports = new HashMap<String, RecipePortSnapshot>();
        for (var port : ticket.ports()) {
            ports.put(port.partId(), port);
        }
        Map<String, NonNullList<ItemStack>> replacements = new HashMap<>();
        var deductions = new HashSet<ItemSlotRef>();
        for (var deduction : plan.deductions()) {
            var ref = deduction.slot();
            var port = ports.get(ref.partId());
            if (port == null || port.kind() != PortKind.ITEM_INPUT || !deductions.add(ref)) {
                return null;
            }
            if (port.patternInput()) {
                if (!port.matchesItem(ref.slot(), deduction.key())) {
                    return null;
                }
                patterns.consumeItem(port, ref.slot(), deduction.count());
                continue;
            }
            var contents = replacements.computeIfAbsent(ref.partId(), ignored -> port.copyItemContents());
            if (ref.slot() >= contents.size()) {
                return null;
            }
            var before = contents.get(ref.slot());
            if (!deduction.key().matches(before) || before.getCount() < deduction.count()) {
                return null;
            }
            contents.set(ref.slot(), before.copyWithCount(Math.toIntExact(before.getCount() - deduction.count())));
        }

        return replacements;
    }

    void bindPatterns(RecipeExecutionTicket ticket, List<FrozenRecipeRun> runs, List<StartupFluidAllocation.Debit> debits) {
        patterns.bindStart(ticket, runs);
        for (var debit : debits) {
            if (debit.port().patternInput()) {
                patterns.consumeFluid(debit.port(), debit.amount());
            }
        }
    }

    /** Enlist every physical store before applying any replacement or drain. */
    void reserve(RecipeExecutionTicket ticket, List<StartupFluidAllocation.Debit> debits) {
        for (var port : ticket.ports()) {
            if (port.patternInput()) {
                continue;
            }
            if (port.kind().resource() == ResourceType.ITEM) {
                items.put(
                        port.partId(),
                        itemPhase.enlist(port.resources().items().acquire(port.revision()), ItemStartLease::resolve));
            } else if (port.kind() == PortKind.FLUID_INPUT && !debits.isEmpty()) {
                fluids.put(
                        port.partId(),
                        fluidPhase.enlist(RecipeFluidLeases.acquire(port, PortKind.FLUID_INPUT), FluidStartLease::resolve));
            }
        }
    }

    boolean pay(Map<String, NonNullList<ItemStack>> replacements, List<StartupFluidAllocation.Debit> debits) {
        for (var entry : replacements.entrySet()) {
            var lease = items.get(entry.getKey());
            if (lease == null) {
                return false;
            }
            lease.replacePrepared(entry.getValue());
        }
        for (var debit : debits) {
            if (!debit.port().patternInput() && !fluids.get(debit.port().partId()).drainExact(debit.amount())) {
                return false;
            }
        }
        return true;
    }

    boolean publishPorts() {
        boolean warning = RecipeResourceTransaction.publishAll(
                items.values(),
                ItemStartLease::publish,
                error -> ModularMachine.LOGGER.warn("Committed item-bus notification failed", error));
        warning |= RecipeResourceTransaction.publishAll(
                fluids.values(),
                FluidStartLease::publish,
                error -> ModularMachine.LOGGER.warn("Committed fluid-input notification failed", error));
        return warning;
    }
}
