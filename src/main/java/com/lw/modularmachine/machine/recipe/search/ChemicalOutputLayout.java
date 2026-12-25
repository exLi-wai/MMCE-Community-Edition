package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        capture = new Capture(ticket.structureRevision(), ticket.hatches(), null);
    }

    public ChemicalOutputLayout(long structureRevision, List<? extends Tank> tanks) {
        capture = new Capture(structureRevision, null, tanks);
    }

    private static final class Capture {

        private final long revision;
        private List<RecipeHatchSnapshot> hatches;
        private List<? extends Tank> tanks;
        private final int size;
        private final List<String> ids = new ArrayList<>();
        private final List<ResourceSnapshot.OutputSlot<ChemicalResourceKey>> spaces = new ArrayList<>();
        private int index;

        private Capture(long revision, List<RecipeHatchSnapshot> hatches, List<? extends Tank> tanks) {
            this.revision = revision;
            this.hatches = hatches;
            this.tanks = tanks;
            size = hatches == null ? tanks.size() : hatches.size();
        }

        private int advance(int budget) {
            int used = 0;
            while (index < size && used < budget) {
                used++;
                if (hatches != null) {
                    var hatch = hatches.get(index++);
                    if (hatch.kind() == HatchKind.CHEMICAL_OUTPUT) {
                        ids.add(hatch.partId());
                        spaces.add(outputSlot(hatch.chemical(), hatch.selector(), hatch.capacity()));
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
                hatches = null;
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

    public final class Planning extends OutputPlanningSession<ChemicalResourceKey> {

        private final List<RecipeCandidate.Output<ChemicalResourceKey>> claims;
        private List<ChemicalRequirement> requirements;
        private int requirementIndex;
        private Map<String, ChemicalStackData> buildingAdditions;
        private Map<String, ChemicalStackData> additions;

        private Planning(List<RecipeCandidate.Output<ChemicalResourceKey>> claims, List<ChemicalRequirement> requirements) {
            super(claims.isEmpty() && (requirements == null || requirements.isEmpty()));
            this.claims = claims;
            this.requirements = requirements;
            additions = status() == RecipePlanner.Status.SELECTED ? Map.of() : null;
        }

        @Override
        int captureInputs(int budget) {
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
                    return used;
                }
                requirements = null;
            }
            return capture == null ? used : used + capture.advance(budget - used);
        }

        @Override
        boolean captureComplete() {
            return capture == null || capture.complete();
        }

        @Override
        RecipePlanner.Session<ChemicalResourceKey> openSession() {
            buildingAdditions = new LinkedHashMap<>();
            if (capture != null) {
                parts = Collections.unmodifiableList(capture.ids);
                snapshot = ResourceSnapshot.takeOwnership(capture.revision, Map.of(), capture.spaces);
                capture = null;
            }
            return RecipePlanner.prepareOutputs(snapshot, RecipeCandidate.outputOnly("chemical_outputs", claims));
        }

        @Override
        void add(RecipePlan.Insertion<ChemicalResourceKey> insertion) {
            var part = parts.get(insertion.slot());
            if (buildingAdditions.put(part, insertion.key().amount(insertion.count())) != null) {
                throw new IllegalArgumentException("Chemical output tank claimed twice");
            }
        }

        @Override
        boolean freezeStep() {
            additions = Collections.unmodifiableMap(buildingAdditions);
            buildingAdditions = null;

            return true;
        }

        public Map<String, ChemicalStackData> additions() {
            if (status() != RecipePlanner.Status.SELECTED) {
                throw new IllegalStateException("Chemical outputs have not been planned");
            }
            return additions;
        }
    }
}
