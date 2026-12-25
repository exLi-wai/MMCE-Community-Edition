package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plan-owned, read-only parallel bound over one captured fluid input view.
 * Rows, hatches and key bounds consume the caller's remaining work. Quantities
 * stay exact even when a pattern share and physical tanks exceed long in sum.
 */
final class RecipeFluidInputLimit {

    private enum Phase {
        ROWS,
        HATCHES,
        LIMITS,
        COMPLETE
    }

    private static final class Demand {

        private BigInteger required = BigInteger.ZERO;
        private BigInteger fixed = BigInteger.ZERO;
    }

    private final RecipeExecutionTicket ticket;
    private final List<FluidRequirement> rows;
    private final String defaultSelector;
    private final boolean aggregate;
    private final Map<FluidResourceKey, Demand> demands = new LinkedHashMap<>();
    private final Map<FluidResourceKey, BigInteger> amounts = new HashMap<>();
    private Iterator<Map.Entry<FluidResourceKey, Demand>> limits;
    private Phase phase;
    private int maximum;
    private int rowIndex, hatchIndex;

    RecipeFluidInputLimit(RecipeExecutionTicket ticket, MachineRecipe definition, int maximum, boolean aggregate) {
        if (maximum < 0) {
            throw new IllegalArgumentException("Negative fluid input admission maximum");
        }
        this.ticket = ticket;
        rows = definition.fluidInputRequirements();
        defaultSelector = definition.selectors().fluidInput();
        this.maximum = maximum;
        this.aggregate = aggregate;
        phase = maximum == 0 || rows.isEmpty() ? Phase.COMPLETE : Phase.ROWS;
    }

    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative fluid input admission budget");
        }
        ticket.requireServerThread();
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            switch (phase) {
                case ROWS -> captureRow();
                case HATCHES -> captureHatch();
                case LIMITS -> limitKey();
                case COMPLETE -> throw new IllegalStateException("Completed fluid input admission was advanced");
            }
        }

        return used;
    }

    boolean complete() {
        return phase == Phase.COMPLETE;
    }

    int maximum() {
        if (!complete()) {
            throw new IllegalStateException("Incomplete fluid input admission");
        }
        return maximum;
    }

    private void captureRow() {
        if (rowIndex == rows.size()) {
            phase = Phase.HATCHES;
            return;
        }
        var row = rows.get(rowIndex++);
        var fluid = row.stack();
        var key = new FluidResourceKey(fluid, ticket.level().registryAccess()).withSelector(row.selector(defaultSelector));
        var demand = demands.computeIfAbsent(key, ignored -> new Demand());
        var amount = BigInteger.valueOf(fluid.getAmount());
        if (aggregate && row.parallelUnaffected()) {
            demand.fixed = demand.fixed.add(amount);
        } else {
            demand.required = demand.required.add(amount);
            if (aggregate) {
                maximum = Math.min(maximum, Integer.MAX_VALUE / fluid.getAmount());
            }
        }
    }

    private void captureHatch() {
        if (hatchIndex == ticket.hatches().size()) {
            limits = demands.entrySet().iterator();
            phase = Phase.LIMITS;
            return;
        }
        var hatch = ticket.hatches().get(hatchIndex++);
        if (hatch.kind() != HatchKind.FLUID_INPUT) {
            return;
        }
        var fluid = hatch.fluid();
        if (fluid.isEmpty()) {
            return;
        }
        var key = new FluidResourceKey(fluid, ticket.level().registryAccess()).withSelector(hatch.selector());
        if (demands.containsKey(key)) {
            amounts.merge(key, BigInteger.valueOf(hatch.fluidAmount()), BigInteger::add);
        }
    }

    private void limitKey() {
        if (!limits.hasNext()) {
            phase = Phase.COMPLETE;
            return;
        }
        var entry = limits.next();
        var demand = entry.getValue();
        var available = amounts.getOrDefault(entry.getKey(), BigInteger.ZERO);
        if (available.compareTo(demand.fixed) < 0) {
            maximum = 0;
        } else if (demand.required.signum() > 0) {
            var bound = available.subtract(demand.fixed).divide(demand.required);
            if (bound.compareTo(BigInteger.valueOf(maximum)) < 0) {
                maximum = bound.intValueExact();
            }
        }
        if (maximum == 0) {
            phase = Phase.COMPLETE;
        }
    }
}
