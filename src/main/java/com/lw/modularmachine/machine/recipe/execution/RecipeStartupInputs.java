package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchKind;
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
        var hatches = new HashMap<String, RecipeHatchSnapshot>();
        for (var hatch : ticket.hatches()) {
            hatches.put(hatch.partId(), hatch);
        }
        Map<String, NonNullList<ItemStack>> replacements = new HashMap<>();
        var deductions = new HashSet<ItemSlotRef>();
        for (var deduction : plan.deductions()) {
            var ref = deduction.slot();
            var hatch = hatches.get(ref.partId());
            if (hatch == null || hatch.kind() != HatchKind.ITEM_INPUT || !deductions.add(ref)) {
                return null;
            }
            if (hatch.patternInput()) {
                if (!hatch.matchesItem(ref.slot(), deduction.key())) {
                    return null;
                }
                patterns.consumeItem(hatch, ref.slot(), deduction.count());
                continue;
            }
            var contents = replacements.computeIfAbsent(ref.partId(), ignored -> hatch.copyItemContents());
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
            if (debit.hatch().patternInput()) {
                patterns.consumeFluid(debit.hatch(), debit.amount());
            }
        }
    }

    /** Enlist every physical store before applying any replacement or drain. */
    void reserve(RecipeExecutionTicket ticket, List<StartupFluidAllocation.Debit> debits) {
        for (var hatch : ticket.hatches()) {
            if (hatch.patternInput()) {
                continue;
            }
            if (hatch.kind().resource() == ResourceType.ITEM) {
                items.put(
                        hatch.partId(),
                        itemPhase.enlist(hatch.resources().items().acquire(hatch.revision()), ItemStartLease::resolve));
            } else if (hatch.kind() == HatchKind.FLUID_INPUT && !debits.isEmpty()) {
                fluids.put(
                        hatch.partId(),
                        fluidPhase.enlist(RecipeFluidLeases.acquire(hatch, HatchKind.FLUID_INPUT), FluidStartLease::resolve));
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
            if (!debit.hatch().patternInput() && !fluids.get(debit.hatch().partId()).drainExact(debit.amount())) {
                return false;
            }
        }
        return true;
    }

    boolean publishHatches() {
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
