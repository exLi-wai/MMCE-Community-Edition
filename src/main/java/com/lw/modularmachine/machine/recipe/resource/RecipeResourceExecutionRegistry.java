package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.PatternInputTransaction;
import com.lw.modularmachine.machine.recipe.execution.PreparedRecipeStart;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.execution.TriggeredItemExecution;
import com.lw.modularmachine.machine.recipe.resource.buffered.BufferedRecipeResources;
import com.lw.modularmachine.machine.recipe.resource.chemical.ChemicalResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.fluid.FluidTickResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeResources;
import com.lw.modularmachine.machine.recipe.resource.pneumatic.CompressedAirRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.world.ConstellationExecution;
import com.lw.modularmachine.machine.recipe.resource.world.MeteorExecution;
import com.lw.modularmachine.machine.recipe.resource.world.WorldPoolResources;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Internal typed execution directory. Existing item/fluid/energy plans retain
 * their dedicated engines; additional resources pass through the same three
 * preparation stages and participate in the same final transaction.
 */
public final class RecipeResourceExecutionRegistry {

    private static final int TRIGGERED_ITEM_TICK = -1;
    private static final Map<RecipeResourceType<?>, Boolean> ENGINE_OWNED = new IdentityHashMap<>();
    private static final List<Binding<?>> BINDINGS = new ArrayList<>();
    private static final int BUILTIN_BINDINGS;
    private static volatile List<Binding<?>> installed;

    static {
        ENGINE_OWNED.put(RecipeResourceDefinitions.ITEM, Boolean.TRUE);
        ENGINE_OWNED.put(RecipeResourceDefinitions.FLUID, Boolean.TRUE);
        ENGINE_OWNED.put(RecipeResourceDefinitions.ENERGY, Boolean.TRUE);
        registerPlannedStart(
                RecipeResourceDefinitions.CHEMICAL,
                ChemicalResourceExecution.admission(),
                ChemicalResourceExecution.start(),
                ChemicalResourceExecution.tick(),
                ChemicalResourceExecution.finish(),
                ChemicalResourceExecution.freeze(),
                ChemicalResourceExecution.validation());
        register(
                RecipeResourceDefinitions.FLUID,
                FluidTickResourceExecution.admission(),
                FluidTickResourceExecution.start(),
                FluidTickResourceExecution.tick(),
                FluidTickResourceExecution.finish(),
                FluidTickResourceExecution.freeze(),
                FluidTickResourceExecution.validation());
        EnvironmentRecipeExecution.register();
        BufferedRecipeResources.LASER.register(Mods.MEKANISM, LaserRecipeData::scaled);
        BufferedRecipeResources.EMBER.register(Mods.EMBERS, EmberRecipeData::scaled);
        BufferedRecipeResources.MANA.register(Mods.BOTANIA, BufferedAmountRecipeData::scaled);
        BufferedRecipeResources.HEAT.register(Mods.MEKANISM, BufferedAmountRecipeData::scaled);
        CompressedAirRecipeExecution.register();
        BufferedRecipeResources.AURA.register(Mods.NATURES_AURA, BufferedAmountRecipeData::scaled);
        WorldPoolResources.register();
        BufferedRecipeResources.LIFE_ESSENCE.register(Mods.NEO_VITAE, BufferedAmountRecipeData::scaled);
        MeteorExecution.register();
        KeyedRecipeResources.register();
        ConstellationExecution.register();
        BUILTIN_BINDINGS = BINDINGS.size();
    }

    private RecipeResourceExecutionRegistry() {}

    private record Binding<D>(
                              RecipeResourceType<D> type,
                              RecipeResourceExecution.Admission<D> admission,
                              RecipeResourceExecution.PlannedStart<D> plannedStart,
                              RecipeResourceExecution.Start<D> start,
                              RecipeResourceExecution.Tick<D> tick,
                              RecipeResourceExecution.Finish<D> finish,
                              RecipeResourceExecution.Freeze<D> freeze,
                              RecipeResourceExecution.Validation<D> validation) {}

    public static synchronized <D> void register(RecipeResourceType<D> type, RecipeResourceExecution.Admission<D> admission, RecipeResourceExecution.Start<D> start, RecipeResourceExecution.Tick<D> tick, RecipeResourceExecution.Finish<D> finish, RecipeResourceExecution.Freeze<D> freeze, RecipeResourceExecution.Validation<D> validation) {
        register(type, admission, null, Objects.requireNonNull(start, "start"), tick, finish, freeze, validation);
    }

    public static synchronized <D> void registerPlannedStart(RecipeResourceType<D> type, RecipeResourceExecution.Admission<D> admission, RecipeResourceExecution.PlannedStart<D> start, RecipeResourceExecution.Tick<D> tick, RecipeResourceExecution.Finish<D> finish, RecipeResourceExecution.Freeze<D> freeze, RecipeResourceExecution.Validation<D> validation) {
        register(type, admission, Objects.requireNonNull(start, "plannedStart"), null, tick, finish, freeze, validation);
    }

    private static <D> void register(RecipeResourceType<D> type, RecipeResourceExecution.Admission<D> admission, RecipeResourceExecution.PlannedStart<D> plannedStart, RecipeResourceExecution.Start<D> start, RecipeResourceExecution.Tick<D> tick, RecipeResourceExecution.Finish<D> finish, RecipeResourceExecution.Freeze<D> freeze, RecipeResourceExecution.Validation<D> validation) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(admission, "admission");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(finish, "finish");
        Objects.requireNonNull(freeze, "freeze");
        Objects.requireNonNull(validation, "validation");
        RecipeResourceDefinitions.requireRegistered(type);
        if (installed != null || ENGINE_OWNED.containsKey(type) && type != RecipeResourceDefinitions.FLUID || BINDINGS.stream().anyMatch(binding -> binding.type().id().equals(type.id()))) {
            throw new IllegalStateException("Duplicate or late resource execution registration: " + type.id());
        }
        BINDINGS.add(new Binding<>(type, admission, plannedStart, start, tick, finish, freeze, validation));
    }

    private static List<Binding<?>> snapshot() {
        var published = installed;
        return published == null ? install() : published;
    }

    private static synchronized List<Binding<?>> install() {
        if (installed == null) {
            BINDINGS.forEach(binding -> RecipeResourceDefinitions.requireRegistered(binding.type()));
            installed = List.copyOf(BINDINGS);
        }

        return installed;
    }

    /**
     * Indices preserve installed strategy order, including optional resource
     * plugins.
     */
    public static final class TickStrategies {

        private final BitSet indices = new BitSet();
        private final boolean triggered;

        private TickStrategies(RecipeResources resources, TriggeredResourceData triggers) {
            var bindings = snapshot();
            requireSupported(resources, bindings);
            triggered = !triggers.isEmpty();
            for (int i = 0; i < bindings.size(); i++) {
                var binding = bindings.get(i);
                if (tickRequired(binding, resources) || binding.type() == RecipeResourceDefinitions.FLUID && triggers.rows().stream().anyMatch(row -> row.resource().equals("fluid")) || binding.type() == RecipeResourceDefinitions.CHEMICAL && triggers.rows().stream().anyMatch(row -> row.resource().equals("chemical"))) {
                    indices.set(i);
                }
            }
        }
    }

    public static TickStrategies tickStrategies(RecipeResources resources, TriggeredResourceData triggers) {
        return new TickStrategies(resources, triggers);
    }

    private static void requireSupported(RecipeResources resources, List<Binding<?>> bindings) {
        for (var entry : resources.entries()) {
            requireSupported(entry, bindings);
        }
    }

    private static <D> void requireSupported(RecipeResources.Entry<D> entry, List<Binding<?>> bindings) {
        RecipeResourceDefinitions.requireRegistered(entry.type());
        if (!entry.type().isEmpty(entry.data()) && !ENGINE_OWNED.containsKey(entry.type()) && bindings.stream().noneMatch(binding -> binding.type() == entry.type())) {
            throw new IllegalStateException("Resource has no installed execution strategy: " + entry.type().id());
        }
    }

    /**
     * Checks all strategies before any prospective recipe manager or catalog is
     * installed.
     */
    public static void validateDefinition(ResourceLocation recipeId, RecipeResources resources, HolderLookup.Provider registries) {
        Objects.requireNonNull(registries, "registries");
        var bindings = snapshot();
        requireSupported(resources, bindings);
        try {
            for (var binding : bindings) {
                validateDefinition(binding, resources, registries);
            }
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IllegalArgumentException(recipeId + ": Invalid recipe resource: " + invalid.getMessage(), invalid);
        }
    }

    private static <D> void validateDefinition(Binding<D> binding, RecipeResources resources, HolderLookup.Provider registries) {
        var data = resources.get(binding.type());
        if (!binding.type().isEmpty(data)) {
            binding.validation().validate(data, registries);
        }
    }

    private static <D> PreparedRecipeResource prepareStart(Binding<D> binding, RecipeExecutionTicket ticket, RecipeResources resources, int instances) {
        return binding.start()
                .prepare(List.of(new RecipeResourceExecution.Input<>(ticket, resources.get(binding.type()), instances)));
    }

    /**
     * Frozen run seeds select actual debits only after full shared demand proof.
     */
    public static PaidStartProgress preparePaidStart(RecipeExecutionTicket ticket, List<PreparedRecipeStart> starts, PaidStartPlanning previous, int budget) {
        ticket.requireServerThread();
        if (starts.isEmpty()) {
            throw new IllegalArgumentException("A paid start requires frozen startup values");
        }
        var checked = currentPreparationTicket(ticket);
        var bindings = snapshot();
        var resources = starts.stream().map(PreparedRecipeStart::startupResources).toList();
        resources.forEach(value -> requireSupported(value, bindings));
        var inputs = new ArrayList<PlannedInput<?>>();
        for (var binding : bindings) {
            if (binding.plannedStart() != null) {
                capturePlannedInput(binding, starts).ifPresent(inputs::add);
            }
        }
        var work = previous != null && samePlannedInputs(previous.inputs, inputs) ? previous : new PaidStartPlanning(checked, inputs);
        if (previous != null && previous != work) {
            previous.close();
        }
        var progress = work.advance(checked, budget);
        if (progress.status() != RecipeResourcePlanning.Status.READY) {
            return new PaidStartProgress(progress.status(), work, null);
        }
        try (var participants = new PreparedParticipants()) {
            for (var binding : bindings) {
                if (binding.plannedStart() != null || resources.stream().allMatch(value -> isEmpty(binding, value))) {
                    continue;
                }
                var participant = preparePaidStart(binding, checked, starts);
                if (participant == null) {
                    return new PaidStartProgress(RecipeResourcePlanning.Status.REJECTED, work, null);
                }
                participants.add(participant);
            }
            participants.addAll(work.prepared(checked));
            return new PaidStartProgress(RecipeResourcePlanning.Status.READY, work, participants.prepared(List.of(checked)));
        }
    }

    public record PaidStartProgress(
                                    RecipeResourcePlanning.Status status,
                                    PaidStartPlanning continuation,
                                    Prepared prepared) {}

    public static final class PaidStartPlanning implements AutoCloseable {

        private final RecipeExecutionTicket origin;
        private RecipeExecutionTicket ticket;
        private final List<PlannedInput<?>> inputs;
        private final List<RecipeResourceExecution.Preparation> plans = new ArrayList<>();
        private final ResourcePlanningSequence sequence;

        PaidStartPlanning(RecipeExecutionTicket ticket, List<PlannedInput<?>> inputs) {
            origin = ticket;
            this.ticket = ticket;
            this.inputs = List.copyOf(inputs);
            var steps = new ArrayList<Supplier<RecipeResourcePlanning>>(inputs.size());
            for (var input : inputs) {
                steps.add(() -> {
                    var plan = input.prepare(currentPreparationTicket(this.ticket));
                    plans.add(plan);
                    return plan;
                });
            }
            sequence = new ResourcePlanningSequence(steps);
        }

        RecipeResourcePlanning.Progress advance(RecipeExecutionTicket fresh, int budget) {
            bind(fresh);
            return sequence.advance(budget);
        }

        List<PreparedRecipeResource> prepared(RecipeExecutionTicket fresh) {
            bind(fresh);
            if (sequence.status() != RecipeResourcePlanning.Status.READY) {
                throw new IllegalStateException("Startup resource witnesses are incomplete");
            }
            try (var result = new PreparedParticipants()) {
                for (var plan : plans) {
                    var participant = plan.prepared(fresh);
                    if (participant == null) {
                        throw new UpgradeRecipeCheckHandlers.StaleException();
                    }
                    result.add(participant);
                }
                bind(fresh);
                return result.release();
            }
        }

        private void bind(RecipeExecutionTicket fresh) {
            if (!origin.canRebindPreparation(fresh)) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            ticket = fresh;
        }

        @Override
        public void close() {
            sequence.close();
            plans.clear();
        }
    }

    private static boolean samePlannedInputs(List<PlannedInput<?>> previous, List<PlannedInput<?>> current) {
        if (previous.size() != current.size()) {
            return false;
        }
        for (int index = 0; index < previous.size(); index++) {
            if (!previous.get(index).matches(current.get(index))) {
                return false;
            }
        }

        return true;
    }

    record PlannedInput<D>(
                           RecipeResourceExecution.PlannedStart<D> strategy,
                           List<D> claims,
                           List<Optional<FrozenRecipeRun>> runs) {

        PlannedInput(RecipeResourceExecution.PlannedStart<D> strategy, List<D> claims) {
            this(strategy, claims, Collections.nCopies(claims.size(), Optional.empty()));
        }

        PlannedInput {
            Objects.requireNonNull(strategy, "strategy");
            claims = List.copyOf(claims);
            runs = List.copyOf(runs);
            if (claims.size() != runs.size()) {
                throw new IllegalArgumentException("Startup data and sampling identities differ in size");
            }
        }

        private RecipeResourceExecution.Preparation prepare(RecipeExecutionTicket ticket) {
            var inputs = new ArrayList<RecipeResourceExecution.Input<D>>(claims.size());
            for (int index = 0; index < claims.size(); index++) {
                inputs.add(new RecipeResourceExecution.Input<>(ticket, claims.get(index), 1, runs.get(index)));
            }

            return strategy.preparePaid(ticket, List.copyOf(inputs));
        }

        private boolean matches(PlannedInput<?> other) {
            if (!strategy.equals(other.strategy) || !claims.equals(other.claims) || runs.size() != other.runs.size()) {
                return false;
            }
            for (int index = 0; index < runs.size(); index++) {
                var before = runs.get(index).orElse(null);
                var after = other.runs.get(index).orElse(null);
                if (before == null || after == null) {
                    if (before != after) {
                        return false;
                    }
                } else if (!before.sameRecipe(after) || before.randomSeed() != after.randomSeed() || before.parallelInstances() != after.parallelInstances()) {
                    return false;
                }
            }

            return true;
        }
    }

    private static <D> Optional<PlannedInput<D>> capturePlannedInput(Binding<D> binding, List<PreparedRecipeStart> starts) {
        var type = binding.type();
        var claims = new ArrayList<D>();
        var runs = new ArrayList<Optional<FrozenRecipeRun>>();
        for (var start : starts) {
            var data = start.startupResources().get(type);
            if (type.hasInputs(data)) {
                claims.add(data);
                runs.add(Optional.of(start.run()));
            }
        }

        return claims.isEmpty() ? Optional.empty() : Optional.of(new PlannedInput<>(binding.plannedStart(), claims, runs));
    }

    private static <D> PreparedRecipeResource preparePaidStart(Binding<D> binding, RecipeExecutionTicket ticket, List<PreparedRecipeStart> starts) {
        var claims = new ArrayList<RecipeResourceExecution.Input<D>>();
        for (var start : starts) {
            var data = start.startupResources().get(binding.type());
            claims.add(new RecipeResourceExecution.Input<>(ticket, data, 1, Optional.of(start.run())));
        }

        return binding.start().prepare(List.copyOf(claims));
    }

    /**
     * Lazy, read-only checks for one binary-search count. No prepared participant
     * escapes this admission and no resource is acquired; commit prepares again.
     */
    public static RecipeResourcePlanning prepareAdmission(RecipeExecutionTicket ticket, RecipeResources resources, int instances) {
        return prepareAdmission(ticket, resources, instances, null);
    }

    public static RecipeResourcePlanning prepareAdmission(RecipeExecutionTicket ticket, RecipeResources resources, int instances, List<RecipeResourceExecution.Output> liveOutputs) {
        return prepareAdmission(ticket, resources, instances, liveOutputs, true);
    }

    public static ResourcePlanningSequence prepareOutputAdmission(RecipeExecutionTicket ticket, RecipeResources resources, int instances, List<RecipeResourceExecution.Output> liveOutputs) {
        return prepareAdmission(ticket, resources, instances, liveOutputs, false);
    }

    private static ResourcePlanningSequence prepareAdmission(RecipeExecutionTicket ticket, RecipeResources resources, int instances, List<RecipeResourceExecution.Output> liveOutputs, boolean checkInputs) {
        ticket.requireServerThread();
        if (instances < 1) {
            throw new IllegalArgumentException("Invalid admission instances");
        }
        var bindings = snapshot();
        requireSupported(resources, bindings);
        var steps = new ArrayList<Supplier<RecipeResourcePlanning>>();
        for (var binding : bindings) {
            if (checkInputs ? !isEmpty(binding, resources) : hasOutputs(binding, resources)) {
                steps.add(() -> prepareAdmission(binding, ticket, resources, instances, liveOutputs, checkInputs));
            }
        }

        return new ResourcePlanningSequence(steps);
    }

    private static <D> RecipeResourcePlanning prepareAdmission(Binding<D> binding, RecipeExecutionTicket ticket, RecipeResources resources, int instances, List<RecipeResourceExecution.Output> liveOutputs, boolean checkInputs) {
        Supplier<RecipeResourcePlanning> outputs = () -> {
            var output = binding.admission().prepare(
                    new RecipeResourceExecution.Input<>(
                            currentAdmissionTicket(ticket),
                            resources.get(binding.type()),
                            instances));
            if (liveOutputs != null && output instanceof RecipeResourceExecution.Output live) {
                liveOutputs.add(live);
            }
            return output;
        };
        if (!checkInputs) {
            return new AdmissionPlanning(null, null, outputs);
        }
        if (binding.plannedStart() != null) {
            return new AdmissionPlanning(
                    null,
                    () -> preparePlannedAdmissionInput(binding, ticket, resources, instances),
                    outputs);
        }
        return new AdmissionPlanning(
                () -> prepareStart(binding, currentAdmissionTicket(ticket), resources, instances),
                outputs);
    }

    private static <D> RecipeResourcePlanning preparePlannedAdmissionInput(Binding<D> binding, RecipeExecutionTicket ticket, RecipeResources resources, int instances) {
        var data = resources.get(binding.type());
        if (binding.type() == RecipeResourceDefinitions.CHEMICAL) {
            // Chemical's four declaration tables are checked under the same owner
            // allowance before its existing row-scaled input planner is created.
            return ChemicalResourceExecution.admissionInputs(
                    () -> currentAdmissionTicket(ticket),
                    RecipeResourceDefinitions.CHEMICAL.dataClass().cast(data),
                    instances);
        }
        return binding.plannedStart()
                .prepare(currentAdmissionTicket(ticket), List.of(binding.freeze().freeze(data, instances)));
    }

    private static RecipeExecutionTicket currentAdmissionTicket(RecipeExecutionTicket ticket) {
        return ticket.refreshForResourcePreparation().orElseThrow(UpgradeRecipeCheckHandlers.StaleException::new);
    }

    private static RecipeExecutionTicket currentPreparationTicket(RecipeExecutionTicket ticket) {
        return ticket.refreshForResourcePreparation().filter(RecipeCommitGuard::validate)
                .orElseThrow(UpgradeRecipeCheckHandlers.StaleException::new);
    }

    /**
     * Keeps the input check and output-plan construction inside the shared budget.
     */
    static final class AdmissionPlanning implements RecipeResourcePlanning {

        private final Supplier<PreparedRecipeResource> inputs;
        private final Supplier<RecipeResourcePlanning> inputPlanner;
        private final Supplier<RecipeResourcePlanning> outputs;
        private boolean inputsChecked;
        private RecipeResourcePlanning inputPlan;
        private RecipeResourcePlanning output;
        private Status status = Status.PENDING;

        AdmissionPlanning(Supplier<PreparedRecipeResource> inputs, Supplier<RecipeResourcePlanning> outputs) {
            this(Objects.requireNonNull(inputs, "inputs"), null, outputs);
        }

        private AdmissionPlanning(Supplier<PreparedRecipeResource> inputs, Supplier<RecipeResourcePlanning> inputPlanner, Supplier<RecipeResourcePlanning> outputs) {
            this.inputs = inputs;
            this.inputPlanner = inputPlanner;
            this.outputs = Objects.requireNonNull(outputs, "outputs");
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative resource admission budget");
            }
            if (status != Status.PENDING || budget == 0) {
                return new Progress(status, 0);
            }
            int used = 0;
            try {
                if (!inputsChecked && (inputs != null || inputPlanner != null)) {
                    if (inputPlanner == null) {
                        used++;
                        try (var prepared = new PreparedParticipants()) {
                            var input = inputs.get();
                            if (input != null) {
                                prepared.add(input);
                            }
                            if (input == null || !input.current()) {
                                status = Status.REJECTED;
                                return new Progress(status, used);
                            }
                        }
                    } else {
                        if (inputPlan == null) {
                            inputPlan = Objects.requireNonNull(inputPlanner.get(), "resource admission input plan");
                        }
                        var result = inputPlan.advance(budget - used);
                        if (result.workUsed() > budget - used || result.status() != inputPlan.status()) {
                            throw new IllegalStateException("Resource input admission violated its progress contract");
                        }
                        used += result.workUsed();
                        if (result.status() != Status.READY) {
                            status = result.status();
                            return new Progress(status, used);
                        }
                    }
                    inputsChecked = true;
                }
                if (output == null && used < budget) {
                    used++;
                    output = Objects.requireNonNull(outputs.get(), "resource admission output plan");
                    status = output.status();
                }
                if (output != null && status == Status.PENDING && used < budget) {
                    var result = output.advance(budget - used);
                    if (result.workUsed() > budget - used || result.status() != output.status()) {
                        throw new IllegalStateException("Resource admission violated its progress contract");
                    }
                    used += result.workUsed();
                    status = result.status();
                }
            } catch (ArithmeticException overflow) {
                // A failing strategy cannot report partial work; spend the remaining
                // slice conservatively before the binary search tries a smaller count.
                used = budget;
                status = Status.REJECTED;
            }

            return new Progress(status, used);
        }

        @Override
        public void close() {
            if (inputPlan != null) {
                inputPlan.close();
                inputPlan = null;
            }
            if (output != null) {
                output.close();
                output = null;
            }
        }
    }

    private static <D> boolean isEmpty(Binding<D> binding, RecipeResources resources) {
        return binding.type().isEmpty(resources.get(binding.type()));
    }

    private static <D> boolean hasOutputs(Binding<D> binding, RecipeResources resources) {
        return binding.type().hasOutputs(resources.get(binding.type()));
    }

    /**
     * Synchronous callers drain the same detached continuation as startup planning.
     */
    public static void freezeDefinition(CompoundTag definition, int instances, HolderLookup.Provider registries) {
        try (var freezing = beginFreezeDefinition(definition, instances, registries)) {
            while (!freezing.complete()) {
                freezing.advance(Integer.MAX_VALUE);
            }
        }
    }

    /**
     * The caller exclusively owns the unpaid definition until this continuation
     * ends.
     */
    public static DefinitionFreezing beginFreezeDefinition(CompoundTag definition, int instances, HolderLookup.Provider registries) {
        return new DefinitionFreezing(definition, instances, registries);
    }

    private static <D> RecipeResourceExecution.DefinitionFreeze beginFreezeDefinition(Binding<D> binding, CompoundTag definition, int instances, HolderLookup.Provider registries) {
        if (binding.type() == RecipeResourceDefinitions.CHEMICAL) {
            return ChemicalResourceExecution.beginFreezeDefinition(definition, instances, registries);
        }
        if (binding.type() == RecipeResourceDefinitions.ESSENTIA) {
            return KeyedRecipeExecution
                    .beginFreezeDefinition(definition, instances, RecipeResourceDefinitions.ESSENTIA, registries);
        }
        if (binding.type() == RecipeResourceDefinitions.STARLIGHT) {
            return KeyedRecipeExecution
                    .beginFreezeDefinition(definition, instances, RecipeResourceDefinitions.STARLIGHT, registries);
        }
        return new StrategyDefinitionFreeze<>(binding, definition, instances, registries);
    }

    /**
     * Resource order, native row transformations and field copies share one owner
     * allowance. Only a complete descriptor fragment replaces its private fields.
     * Extension strategy calls and one field's deep copy remain indivisible.
     */
    public static final class DefinitionFreezing implements AutoCloseable {

        private enum Stage {
            BEGIN,
            FREEZE,
            VALIDATE,
            COPY,
            PUBLISH,
            COMPLETE
        }

        private CompoundTag definition;
        private HolderLookup.Provider registries;
        private final int instances;
        private final List<Binding<?>> bindings;
        private int bindingIndex;
        private Stage stage = Stage.BEGIN;
        private RecipeResourceExecution.DefinitionFreeze freezing;
        private CompoundTag fields;
        private CompoundTag copied;
        private Set<String> ownedFields;
        private Iterator<String> keys;
        private boolean closed;

        private DefinitionFreezing(CompoundTag definition, int instances, HolderLookup.Provider registries) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid frozen resource instances");
            }
            this.definition = Objects.requireNonNull(definition, "definition");
            this.registries = Objects.requireNonNull(registries, "registries");
            this.instances = instances;
            bindings = snapshot();
        }

        public boolean complete() {
            return !closed && stage == Stage.COMPLETE;
        }

        public int advance(int budget) {
            if (closed) {
                throw new IllegalStateException("Resource definition freezing is closed");
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative resource definition freeze budget");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    if (stage == Stage.FREEZE) {
                        var progress = freezing.advance(budget - used);
                        if (progress.workUsed() > budget - used || progress.status() != freezing.status()) {
                            throw new IllegalStateException("Resource definition freeze violated its progress contract");
                        }
                        used += progress.workUsed();
                        if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
                            return used;
                        }
                        if (progress.status() != RecipeResourcePlanning.Status.READY) {
                            throw new IllegalStateException("Resource definition freeze rejected its declaration");
                        }
                        var result = freezing.frozenFields();
                        if (result.isEmpty()) {
                            finishBinding();
                        } else {
                            fields = result.orElseThrow();
                            ownedFields = RecipeResourceDefinitions.fields(bindings.get(bindingIndex).type());
                            keys = fields.getAllKeys().iterator();
                            stage = Stage.VALIDATE;
                        }
                        continue;
                    }
                    used++;
                    if (stage == Stage.BEGIN) {
                        if (bindingIndex == bindings.size()) {
                            stage = Stage.COMPLETE;
                        } else {
                            freezing = beginFreezeDefinition(bindings.get(bindingIndex), definition, instances, registries);
                            stage = Stage.FREEZE;
                        }
                    } else if (stage == Stage.VALIDATE) {
                        if (keys.hasNext()) {
                            String field = keys.next();
                            if (!ownedFields.contains(field)) {
                                throw new IllegalStateException("Resource freeze wrote another descriptor's field: " + field);
                            }
                        } else {
                            copied = new CompoundTag();
                            keys = fields.getAllKeys().iterator();
                            stage = Stage.COPY;
                        }
                    } else if (stage == Stage.COPY) {
                        if (keys.hasNext()) {
                            String field = keys.next();
                            copied.put(field, fields.get(field).copy());
                        } else {
                            stage = Stage.PUBLISH;
                        }
                    } else if (stage == Stage.PUBLISH) {
                        // Publish all of one descriptor's registered fields together. No
                        // callback/run can observe a partially transformed declaration.
                        ownedFields.forEach(definition::remove);
                        for (String field : copied.getAllKeys()) {
                            definition.put(field, copied.get(field));
                        }
                        finishBinding();
                    }
                }

                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void finishBinding() {
            freezing.close();
            freezing = null;
            fields = null;
            copied = null;
            ownedFields = null;
            keys = null;
            bindingIndex++;
            stage = Stage.BEGIN;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                if (freezing != null) {
                    freezing.close();
                    freezing = null;
                }
                definition = null;
                registries = null;
                fields = null;
                copied = null;
                ownedFields = null;
                keys = null;
            }
        }
    }

    /**
     * Plugin codecs/strategies stay single calls; installed binding order is
     * unchanged.
     */
    private static final class StrategyDefinitionFreeze<D> implements RecipeResourceExecution.DefinitionFreeze {

        private final Binding<D> binding;
        private final int instances;
        private CompoundTag definition;
        private HolderLookup.Provider registries;
        private D data;
        private D frozen;
        private CompoundTag fields;
        private int stage;
        private Status status = Status.PENDING;
        private boolean closed;

        private StrategyDefinitionFreeze(Binding<D> binding, CompoundTag definition, int instances, HolderLookup.Provider registries) {
            this.binding = binding;
            this.definition = definition;
            this.instances = instances;
            this.registries = registries;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed resource strategy freeze or negative budget");
            }
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                used++;
                if (stage == 0) {
                    data = RecipeResourceDefinitions
                            .decodeOwned(binding.type(), registries.createSerializationContext(NbtOps.INSTANCE), definition)
                            .getOrThrow();
                    definition = null;
                    if (binding.type().isEmpty(data)) {
                        status = Status.READY;
                        data = null;
                    }
                } else if (stage == 1) {
                    frozen = binding.type().dataClass()
                            .cast(Objects.requireNonNull(binding.freeze().freeze(data, instances), "frozen resource"));
                    data = null;
                } else {
                    var encoded = binding.type().nativeCodec().codec()
                            .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), frozen).getOrThrow();
                    if (!(encoded instanceof CompoundTag nativeFields)) {
                        throw new IllegalStateException("Resource freeze did not encode native fields: " + binding.type().id());
                    }
                    fields = nativeFields;
                    frozen = null;
                    status = Status.READY;
                }
                stage++;
            }

            return new Progress(status, used);
        }

        @Override
        public Optional<CompoundTag> frozenFields() {
            if (closed || status != Status.READY) {
                throw new IllegalStateException("Resource strategy freeze is incomplete or closed");
            }

            return Optional.ofNullable(fields);
        }

        @Override
        public void close() {
            closed = true;
            definition = null;
            registries = null;
            data = null;
            frozen = null;
            fields = null;
        }
    }

    public record TickPreparation(
                                  RecipeResourceExecution.TickStatus status,
                                  RecipeResourceType<?> resource,
                                  Prepared prepared) {

        public TickPreparation {
            if ((status == RecipeResourceExecution.TickStatus.READY) != (prepared != null)) {
                throw new IllegalArgumentException("Invalid combined resource tick preparation");
            }
        }
    }

    record TickAttempt(RecipeResourceType<?> resource, RecipeResourceExecution.TickResult result) {}

    public static TickPreparation prepareTick(StructureService.StructureSubject owner, List<FrozenRecipeRun> runs) {
        if (!(owner.structureLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            throw new IllegalStateException("Resource tick preparation outside server thread");
        }
        var bindings = snapshot();
        var registries = level.registryAccess();
        var resources = new ArrayList<RecipeResources>(runs.size());
        var eligible = new BitSet();
        boolean triggered = false;
        for (var run : runs) {
            eligible.or(run.tickStrategies(registries).indices);
            triggered |= !run.triggeredResources().isEmpty();
            resources.add(run.effectiveTickResources(registries));
        }
        var canonicalOrder = new ArrayList<Integer>();
        if (triggered) {
            canonicalOrder.add(TRIGGERED_ITEM_TICK);
        }
        for (int index = eligible.nextSetBit(0); index >= 0; index = eligible.nextSetBit(index + 1)) {
            canonicalOrder.add(index);
        }
        var runIds = runs.stream().map(FrozenRecipeRun::runId).toList();
        var work = TickOutputWork.forOwner(owner);
        var order = work.resourceOrder(level.getGameTime(), runIds, canonicalOrder);
        return prepareOrderedTick(
                work,
                level.getGameTime(),
                runIds,
                order,
                token -> prepareTickToken(token, bindings, owner, runs, resources));
    }

    static TickPreparation prepareOrderedTick(TickOutputWork work, long now, List<UUID> runIds, TickOutputWork.ResourceOrder order, IntFunction<TickAttempt> prepareToken) {
        try (var prepared = new PreparedParticipants()) {
            TickPreparation blocked = null;
            var pendingTokens = new ArrayList<Integer>();
            RecipeResourceType<?> pendingResource = null;
            // Resume unfinished work first. Fresh resources must wait if that pass still
            // needs budget.
            for (var pass : List.of(order.pending(), order.remaining())) {
                for (var token : pass) {
                    var attempt = Objects.requireNonNull(prepareToken.apply(token), "tick resource attempt");
                    var result = attempt.result();
                    if (result == null) {
                        continue;
                    }
                    switch (result.status()) {
                        case PENDING -> {
                            pendingTokens.add(token);
                            if (pendingResource == null) {
                                pendingResource = attempt.resource();
                            }
                        }
                        case STALE -> {
                            work.completeResourceOrder(runIds);
                            return new TickPreparation(result.status(), attempt.resource(), null);
                        }
                        // Scheduled IO also needs transactional progress before its due position.
                        case READY -> prepared.add(result.prepared());
                        default -> {
                            if (blocked == null) {
                                blocked = new TickPreparation(result.status(), attempt.resource(), null);
                            }
                        }
                    }
                }
                if (!pendingTokens.isEmpty()) {
                    work.deferResourceOrder(now, runIds, pendingTokens);
                    return new TickPreparation(RecipeResourceExecution.TickStatus.PENDING, pendingResource, null);
                }
            }

            work.completeResourceOrder(runIds);
            if (blocked != null) {
                return blocked;
            }

            return new TickPreparation(RecipeResourceExecution.TickStatus.READY, null, prepared.prepared(List.of()));
        }
    }

    private static TickAttempt prepareTickToken(int token, List<Binding<?>> bindings, StructureService.StructureSubject owner, List<FrozenRecipeRun> runs, List<RecipeResources> resources) {
        if (token == TRIGGERED_ITEM_TICK) {
            return new TickAttempt(RecipeResourceDefinitions.ITEM, TriggeredItemExecution.prepare(owner, runs));
        }
        var binding = bindings.get(token);
        return new TickAttempt(binding.type(), prepareTick(binding, owner, runs, resources));
    }

    public static boolean hasTickResources(FrozenRecipeRun run, HolderLookup.Provider registries) {
        var strategies = run.tickStrategies(registries);
        return strategies.triggered || !strategies.indices.isEmpty();
    }

    private static <D> boolean tickRequired(Binding<D> binding, RecipeResources resources) {
        var data = resources.get(binding.type());

        return !binding.type().isEmpty(data) && binding.tick().required(data);
    }

    /**
     * A failure-policy recheck evaluates only the resource that actually failed.
     */
    public static boolean stillUnavailable(StructureService.StructureSubject owner, List<FrozenRecipeRun> runs, RecipeResourceType<?> resource) {
        if (resource == RecipeResourceDefinitions.ITEM) {
            return stillUnavailable(TriggeredItemExecution.prepare(owner, runs));
        }
        var resources = runs.stream().map(run -> run.effectiveTickResources(owner.structureLevel().registryAccess()))
                .toList();
        for (var binding : snapshot()) {
            if (binding.type() == resource) {
                var result = prepareTick(binding, owner, runs, resources);

                return stillUnavailable(result);
            }
        }

        return false;
    }

    private static boolean stillUnavailable(RecipeResourceExecution.TickResult result) {
        try (var participants = new PreparedParticipants()) {
            if (result != null && result.prepared() != null) {
                participants.add(result.prepared());
            }
            return result != null && result.status() == RecipeResourceExecution.TickStatus.INSUFFICIENT;
        }
    }

    public static boolean stillUnavailable(StructureService.StructureSubject owner, List<FrozenRecipeRun> runs, ResourceType resource) {
        if (resource == ResourceType.ITEM) {
            return stillUnavailable(owner, runs, RecipeResourceDefinitions.ITEM);
        }
        for (var binding : snapshot()) {
            if (binding.type().id().equals(resource.id())) {
                return stillUnavailable(owner, runs, binding.type());
            }
        }

        return false;
    }

    private static <D> RecipeResourceExecution.TickResult prepareTick(Binding<D> binding, StructureService.StructureSubject owner, List<FrozenRecipeRun> runs, List<RecipeResources> resources) {
        var claims = new ArrayList<RecipeResourceExecution.Run<D>>();
        for (int index = 0; index < runs.size(); index++) {
            var data = resources.get(index).get(binding.type());
            if (!binding.type().isEmpty(data) && binding.tick().required(data)) {
                claims.add(new RecipeResourceExecution.Run<>(runs.get(index), data));
            }
        }

        return claims.isEmpty() ? null : Objects
                .requireNonNull(binding.tick().prepare(owner, List.copyOf(claims)), "resource tick result");
    }

    public static OutputPlanning prepareOutputs(RecipeExecutionTicket ticket, List<FrozenRecipeRun> runs) {
        ticket.requireServerThread();
        return new OutputPlanning(ticket, runs, ticket.level().registryAccess());
    }

    private static final class BindingOutputs<D> {

        private final Binding<D> binding;
        private final List<RecipeResourceExecution.Run<D>> claims = new ArrayList<>();

        BindingOutputs(Binding<D> binding) {
            this.binding = binding;
        }

        boolean add(FrozenRecipeRun run, Map<RecipeResourceType<?>, Object> resources) {
            var value = resources.get(binding.type());
            var data = value == null ? binding.type().empty() : binding.type().dataClass().cast(value);
            if (binding.type().hasOutputs(data)) {
                claims.add(new RecipeResourceExecution.Run<>(run, data));
                return true;
            }
            return false;
        }

        Supplier<RecipeResourceExecution.Output> plan(RecipeExecutionTicket ticket) {
            if (claims.isEmpty()) {
                return null;
            }
            var captured = Collections.unmodifiableList(claims);
            return () -> Objects
                    .requireNonNull(binding.finish().prepare(currentPreparationTicket(ticket), captured), "resource output plan");
        }
    }

    /**
     * Paid declarations survive ticket replacement. Live output planners are
     * rebuilt for each ticket.
     */
    public static final class OutputClaims {

        private final List<Binding<?>> bindings = snapshot();
        private final List<BindingOutputs<?>> outputs = new ArrayList<>();
        private final Set<RecipeResourceType<?>> supported = Collections.newSetFromMap(new IdentityHashMap<>());
        private Capture capturing;
        private boolean externalOutputs;
        private boolean sealed;
        private boolean aborted;

        public OutputClaims() {}

        /** Direct fixture callers drain the same cursor used by production owners. */
        public void add(FrozenRecipeRun run, HolderLookup.Provider registries) {
            try (var capture = beginAdd(run, registries)) {
                while (capture.status() == RecipeResourcePlanning.Status.PENDING) {
                    capture.advance(Integer.MAX_VALUE);
                }
            }
        }

        public Capture beginAdd(FrozenRecipeRun run, HolderLookup.Provider registries) {
            Objects.requireNonNull(registries, "registries");
            return beginAdd(run, () -> run.resourceData(registries));
        }

        Capture beginAdd(FrozenRecipeRun run, Supplier<RecipeResources> resources) {
            if (sealed || aborted || capturing != null) {
                throw new IllegalStateException("Output declarations are sealed, aborted or already being captured");
            }
            capturing = new Capture(Objects.requireNonNull(run, "run"), Objects.requireNonNull(resources, "resources"));
            return capturing;
        }

        /**
         * One frozen run's entries and installed binding visits share its owner's work.
         */
        public final class Capture implements RecipeResourcePlanning {

            private FrozenRecipeRun run;
            private Supplier<RecipeResources> source;
            private List<RecipeResources.Entry<?>> entries;
            private Map<RecipeResourceType<?>, Object> resources = new IdentityHashMap<>();
            private int entryIndex;
            private int bindingIndex;
            private Status status = Status.PENDING;
            private boolean closed;

            private Capture(FrozenRecipeRun run, Supplier<RecipeResources> source) {
                this.run = run;
                this.source = source;
            }

            @Override
            public Status status() {
                return status;
            }

            @Override
            public Progress advance(int budget) {
                if (closed) {
                    throw new IllegalStateException("Output declaration capture is closed");
                }
                if (budget < 0) {
                    throw new IllegalArgumentException("Negative output declaration budget");
                }
                int used = 0;
                try {
                    while (status == Status.PENDING && used < budget) {
                        used++;
                        if (outputs.size() < bindings.size()) {
                            var binding = bindings.get(outputs.size());
                            outputs.add(new BindingOutputs<>(binding));
                            supported.add(binding.type());
                        } else if (source != null) {
                            entries = Objects.requireNonNull(source.get(), "frozen output resources").entries();
                            source = null;
                        } else if (entryIndex < entries.size()) {
                            captureEntry(entries.get(entryIndex++));
                        } else if (bindingIndex < outputs.size()) {
                            if (outputs.get(bindingIndex).add(run, resources) && bindingIndex >= BUILTIN_BINDINGS) {
                                externalOutputs = true;
                            }
                            bindingIndex++;
                        } else {
                            status = Status.READY;
                            capturing = null;
                            release();
                        }
                    }
                } catch (RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
                return new Progress(status, used);
            }

            private <D> void captureEntry(RecipeResources.Entry<D> entry) {
                var type = entry.type();
                RecipeResourceDefinitions.requireRegistered(type);
                if (!type.isEmpty(entry.data()) && !ENGINE_OWNED.containsKey(type) && !supported.contains(type)) {
                    throw new IllegalStateException("Resource has no installed execution strategy: " + type.id());
                }
                resources.put(type, entry.data());
            }

            private void release() {
                run = null;
                source = null;
                entries = null;
                resources = null;
            }

            @Override
            public void close() {
                if (!closed) {
                    closed = true;
                    if (status != Status.READY) {
                        aborted = true;
                        capturing = null;
                    }
                    release();
                }
            }
        }

        private void seal() {
            if (aborted || capturing != null) {
                throw new IllegalStateException("Output declarations are incomplete or aborted");
            }
            sealed = true;
        }

        /**
         * External finish strategies may inspect any native output hatch on the ticket.
         */
        public boolean requiresAllOutputHatches() {
            if (aborted || capturing != null) {
                throw new IllegalStateException("Output declarations are incomplete or aborted");
            }
            return externalOutputs;
        }

        public OutputPlanning plan(RecipeExecutionTicket ticket) {
            seal();
            return new OutputPlanning(ticket, this);
        }
    }

    /** Owns materialized participants until one aggregate explicitly takes them. */
    static final class PreparedParticipants implements AutoCloseable {

        private final List<PreparedRecipeResource> participants = new ArrayList<>();
        private boolean released;

        void add(PreparedRecipeResource participant) {
            if (released) {
                throw new IllegalStateException("Resource participants already transferred");
            }
            participants.add(Objects.requireNonNull(participant, "participant"));
        }

        void addAll(List<PreparedRecipeResource> prepared) {
            prepared.forEach(this::add);
        }

        List<PreparedRecipeResource> release() {
            var result = List.copyOf(participants);
            released = true;
            return result;
        }

        Prepared prepared(List<RecipeExecutionTicket> proofs) {
            var result = new Prepared(participants, proofs, !participants.isEmpty());
            released = true;
            return result;
        }

        @Override
        public void close() {
            try {
                if (!released) {
                    // Admission and failed aggregation own no acquired leases, but their
                    // detached participants may already own observation subscriptions.
                    released = true;
                    RecipeResourceTransaction.resolveAll(false, participants, PreparedRecipeResource::resolve);
                }
            } finally {
                participants.clear();
            }
        }
    }

    public static final class Prepared implements PreparedRecipeResource.HatchBatch {

        private final List<PreparedRecipeResource> participants;
        private final List<RecipeExecutionTicket> proofs;
        private final boolean work;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private boolean acquired, written, resolved, committed;

        private Prepared(List<PreparedRecipeResource> participants, List<RecipeExecutionTicket> proofs, boolean work) {
            this.participants = List.copyOf(participants);
            this.proofs = List.copyOf(proofs);
            this.work = work;
            for (var participant : participants) {
                transaction.phase().enlist(participant);
            }
        }

        public boolean hasWork() {
            return work;
        }

        @Override
        public boolean current() {
            return !resolved && proofs.stream().allMatch(RecipeExecutionTicket::dependenciesCurrent) && participants.stream().allMatch(PreparedRecipeResource::current);
        }

        @Override
        public void addPatterns(PatternInputTransaction patterns) {
            participants.forEach(participant -> participant.addPatterns(patterns));
        }

        @Override
        public void reserveHatches() {
            // Preflight belongs before any participant acquires locks. Never invoke
            // structure predicates or callbacks in the critical acquisition section.
            if (acquired || resolved) {
                throw new IllegalStateException("Stale or acquired resource preparation");
            }
            acquired = true;
            for (var participant : participants) {
                if (participant instanceof PreparedRecipeResource.HatchBatch batch) {
                    batch.reserveHatches();
                }
            }
        }

        @Override
        public void writeHatches() {
            if (!acquired || written || resolved) {
                throw new IllegalStateException("Invalid resource write phase");
            }
            written = true;
            for (var participant : participants) {
                if (participant instanceof PreparedRecipeResource.HatchBatch batch) {
                    batch.writeHatches();
                } else {
                    participant.acquire();
                }
            }
        }

        @Override
        public void resolve(boolean commit) {
            transaction.resolve(commit);
            resolved = true;
            committed = commit;
        }

        @Override
        public void publish() {
            if (!resolved) {
                throw new IllegalStateException("Unresolved resource preparation");
            }
            if (committed) {
                RecipeResourceTransaction.publishAll(
                        participants,
                        PreparedRecipeResource::publish,
                        error -> ModularMachine.LOGGER.warn("Committed resource strategy notification failed", error));
            }
        }
    }

    public static final class OutputPlanning implements AutoCloseable {

        private final RecipeExecutionTicket ticket;
        private final List<RecipeResourceExecution.Output> plans = new ArrayList<>();
        private List<Supplier<RecipeResourcePlanning>> steps = new ArrayList<>();
        private ResourcePlanningSequence sequence;
        private OutputClaims declarations;
        private List<FrozenRecipeRun> runs;
        private HolderLookup.Provider registries;
        private OutputClaims.Capture capturing;
        private int runIndex;
        private int bindingIndex;
        private boolean closed;

        OutputPlanning(RecipeExecutionTicket ticket, List<Supplier<RecipeResourceExecution.Output>> factories) {
            this.ticket = ticket;
            install(factories);
        }

        private OutputPlanning(RecipeExecutionTicket ticket, List<FrozenRecipeRun> runs, HolderLookup.Provider registries) {
            this.ticket = ticket;
            this.runs = List.copyOf(runs);
            this.registries = registries;
            declarations = new OutputClaims();
        }

        private OutputPlanning(RecipeExecutionTicket ticket, OutputClaims declarations) {
            this.ticket = ticket;
            this.declarations = declarations;
        }

        private void install(List<Supplier<RecipeResourceExecution.Output>> factories) {
            for (var factory : factories) {
                addStep(factory);
            }
            sealSteps();
        }

        private void addStep(Supplier<RecipeResourceExecution.Output> factory) {
            steps.add(() -> {
                var plan = Objects.requireNonNull(factory.get(), "resource output plan");
                plans.add(plan);
                return plan;
            });
        }

        private void sealSteps() {
            steps = List.copyOf(steps);
            sequence = new ResourcePlanningSequence(steps);
        }

        public RecipePlanner.Status status() {
            if (sequence == null) {
                return RecipePlanner.Status.BUDGET_EXHAUSTED;
            }
            return switch (sequence.status()) {
                case READY -> RecipePlanner.Status.SELECTED;
                case REJECTED -> RecipePlanner.Status.NO_MATCH;
                case PENDING -> RecipePlanner.Status.BUDGET_EXHAUSTED;
            };
        }

        public record Progress(RecipePlanner.Status status, int workUsed) {}

        /**
         * Owners call once per tick with their remaining output budget. A rejected
         * extension may depend on private storage outside the native ticket, so retry
         * its snapshot without discarding completed native item/fluid planning.
         */
        public Progress advance(int budget) {
            if (closed) {
                throw new IllegalStateException("Resource output planning is closed");
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative resource output budget");
            }
            int used = 0;
            if (sequence == null) {
                used += captureDeclarations(budget);
                if (sequence == null || used == budget) {
                    return new Progress(status(), used);
                }
            }
            if (sequence.status() == RecipeResourcePlanning.Status.REJECTED && budget > 0) {
                // Spend work before rebuilding, at most once per owner attempt. Pending
                // retries keep their continuation even when the remaining budget is zero.
                used++;
                sequence.close();
                plans.clear();
                sequence = new ResourcePlanningSequence(steps);
            }
            var result = sequence.advance(budget - used);

            return new Progress(status(), used + result.workUsed());
        }

        private int captureDeclarations(int budget) {
            int used = 0;
            while (sequence == null && used < budget) {
                if (runs != null && runIndex < runs.size()) {
                    if (capturing == null) {
                        capturing = declarations.beginAdd(runs.get(runIndex), registries);
                    }
                    used += capturing.advance(budget - used).workUsed();
                    if (capturing.status() == RecipeResourcePlanning.Status.PENDING) {
                        return used;
                    }
                    capturing.close();
                    capturing = null;
                    runIndex++;
                } else if (runs != null) {
                    used++;
                    declarations.seal();
                    runs = null;
                    registries = null;
                } else if (bindingIndex < declarations.outputs.size()) {
                    used++;
                    var factory = declarations.outputs.get(bindingIndex++).plan(ticket);
                    if (factory != null) {
                        addStep(factory);
                    }
                } else {
                    used++;
                    sealSteps();
                    declarations = null;
                }
            }
            return used;
        }

        public Prepared prepared(RecipeExecutionTicket checked) {
            if (closed || status() != RecipePlanner.Status.SELECTED || !ticket.canRebindPreparation(checked)) {
                throw new IllegalStateException("Stale or incomplete resource output plan");
            }
            try (var participants = new PreparedParticipants()) {
                for (var plan : plans) {
                    participants.add(Objects.requireNonNull(plan.prepared(checked), "prepared resource output"));
                }
                if (!ticket.canRebindPreparation(checked)) {
                    throw new IllegalStateException("Resource output binding changed its original preparation context");
                }

                return participants.prepared(List.of(checked));
            }
        }

        public void addDiscardedOutputHatches(Set<RequiredHatch> hatches) {
            plans.forEach(plan -> plan.addDiscardedOutputHatches(hatches));
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                if (capturing != null) {
                    capturing.close();
                    capturing = null;
                }
                runs = null;
                registries = null;
                declarations = null;
                if (sequence != null) {
                    sequence.close();
                }
                plans.clear();
            }
        }
    }
}
