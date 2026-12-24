package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.PublicationCost;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

import com.google.common.collect.Iterators;
import com.google.common.collect.PeekingIterator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Shared native payment/output planning for exact keyed hatch resources. */
public final class KeyedRecipeExecution {

    private final RecipeResourceType<KeyedAmountRecipeData> type;
    private final Supplier<Set<? extends Block>> inputs;
    private final Supplier<Set<? extends Block>> outputs;
    private final ResourceLocation unrestrictedInput;

    public KeyedRecipeExecution(RecipeResourceType<KeyedAmountRecipeData> type, Supplier<Set<? extends Block>> inputs, Supplier<Set<? extends Block>> outputs, ResourceLocation unrestrictedInput) {
        this.type = type;
        this.inputs = inputs;
        this.outputs = outputs;
        this.unrestrictedInput = unrestrictedInput;
    }

    public static RecipeResourceExecution.DefinitionFreeze beginFreezeDefinition(CompoundTag definition, int instances, RecipeResourceType<KeyedAmountRecipeData> type, HolderLookup.Provider registries) {
        return new KeyedDefinitionFreeze(definition, instances, type, registries);
    }

    public void register(RecipeResourceExecution.Validation<KeyedAmountRecipeData> validation) {
        RecipeResourceExecutionRegistry.registerPlannedStart(
                type,
                input -> plan(input.ticket(), List.of(input.data().outputRows()).iterator(), input.instances(), true, false),
                (ticket, data) -> plan(ticket, data.stream().map(KeyedAmountRecipeData::inputRows).iterator(), 1, false, false),
                RecipeResourceExecution.noTick("Keyed hatch resources have no per-tick payment"),
                (ticket, runs) -> plan(ticket, runs.stream().map(run -> run.data().outputRows()).iterator(), 1, true, false),
                KeyedAmountRecipeData::scaled,
                validation);
    }

    public RecipeSearchResource search(RecipeCatalog catalog) {
        var query = catalog.recipes().unanchoredInputs();
        return (ticket, resources) -> new RecipeSearchResource.Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
                var data = definition.resourceData().get(type);
                return plan(ticket, List.of(data.inputRows()).iterator(), 1, false, unrestrictedInput == null);
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                return plan(ticket, List.of(definition.resourceData().get(type).outputRows()).iterator(), 1, true, false);
            }
        };
    }

    private Allocation plan(RecipeExecutionTicket ticket, Iterator<List<KeyedAmountRecipeData.Amount>> claims, int instances, boolean output, boolean replenish) {
        return new Allocation(
                ticket,
                new RoutedClaimCapture(claims, instances, output ? null : unrestrictedInput),
                output ? outputs : inputs,
                output,
                replenish);
    }

    record ClaimKey(ResourceLocation resource, String selector) {}

    private static final class RoutedClaimCapture implements RecipeResourcePlanning {

        private Iterator<List<KeyedAmountRecipeData.Amount>> declarations;
        private Iterator<KeyedAmountRecipeData.Amount> rows = Collections.emptyIterator();
        private final Map<ClaimKey, Long> totals;
        private final List<Map.Entry<ClaimKey, Long>> ordered = new ArrayList<>();
        private Iterator<Map.Entry<ClaimKey, Long>> emitting;
        private final int instances;
        private Status status = Status.PENDING;

        RoutedClaimCapture(Iterator<List<KeyedAmountRecipeData.Amount>> declarations, int instances, ResourceLocation unrestricted) {
            this.declarations = declarations;
            this.instances = instances;
            totals = new TreeMap<>(
                    Comparator.comparing((ClaimKey key) -> unrestricted != null && unrestricted.equals(key.resource()))
                            .thenComparing(ClaimKey::resource).thenComparing(ClaimKey::selector));
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                used++;
                if (emitting != null) {
                    if (emitting.hasNext()) {
                        ordered.add(emitting.next());
                    } else {
                        status = Status.READY;
                    }
                } else if (rows.hasNext()) {
                    var row = rows.next();
                    try {
                        totals.merge(
                                new ClaimKey(row.key(), row.selector()),
                                Math.multiplyExact(row.amount(), instances),
                                Math::addExact);
                    } catch (ArithmeticException overflow) {
                        status = Status.REJECTED;
                    }
                } else if (declarations.hasNext()) {
                    rows = declarations.next().iterator();
                } else {
                    emitting = totals.entrySet().iterator();
                }
            }
            return new Progress(status, used);
        }

        List<Map.Entry<ClaimKey, Long>> claims() {
            return List.copyOf(ordered);
        }

        @Override
        public void close() {
            declarations = Collections.emptyIterator();
            rows = Collections.emptyIterator();
            totals.clear();
            ordered.clear();
        }
    }

    /**
     * Declaration visits, checked summing and stable key expansion share the owner
     * allowance.
     */
    static final class ClaimCapture implements RecipeResourcePlanning {

        private Iterator<Map<ResourceLocation, Long>> declarations;
        private Iterator<Map.Entry<ResourceLocation, Long>> entries = Collections.emptyIterator();
        private final Map<ResourceLocation, Long> totals;
        private final List<Map.Entry<ResourceLocation, Long>> ordered = new ArrayList<>();
        private final int instances;
        private Status status = Status.PENDING;
        private boolean summed;
        private boolean closed;

        ClaimCapture(Iterator<Map<ResourceLocation, Long>> declarations, int instances, ResourceLocation unrestricted) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid keyed resource instances");
            }
            this.declarations = declarations;
            this.instances = instances;
            totals = new TreeMap<>(
                    Comparator.comparing((ResourceLocation key) -> unrestricted != null && unrestricted.equals(key))
                            .thenComparing(Comparator.naturalOrder()));
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative keyed declaration budget");
            }
            int used = 0;
            while (!closed && status == Status.PENDING && used < budget) {
                used++;
                if (entries.hasNext()) {
                    var entry = entries.next();
                    if (summed) {
                        ordered.add(Map.entry(entry.getKey(), entry.getValue()));
                    } else {
                        try {
                            totals.merge(entry.getKey(), Math.multiplyExact(entry.getValue(), instances), Math::addExact);
                        } catch (ArithmeticException overflow) {
                            status = Status.REJECTED;
                        }
                    }
                } else if (!summed && declarations.hasNext()) {
                    entries = declarations.next().entrySet().iterator();
                } else if (!summed) {
                    summed = true;
                    declarations = Collections.emptyIterator();
                    entries = totals.entrySet().iterator();
                } else {
                    status = Status.READY;
                }
            }
            return new Progress(status, used);
        }

        List<Map.Entry<ResourceLocation, Long>> claims() {
            if (closed || status != Status.READY) {
                throw new IllegalStateException("Keyed declarations are incomplete or closed");
            }
            return Collections.unmodifiableList(ordered);
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                declarations = Collections.emptyIterator();
                entries = Collections.emptyIterator();
                totals.clear();
                ordered.clear();
            }
        }
    }

    static final class Allocation implements RecipeResourceExecution.Output, RecipeSearchResource.Replenishment, RecipeSearchResource.Recheckable {

        private static final PublicationCost REQUEST_PUBLICATION_COST = new PublicationCost(2);
        private RecipeExecutionTicket source;
        private List<Map.Entry<ClaimKey, Long>> claims;
        private final List<Map.Entry<ClaimKey, Long>> excess = new ArrayList<>();
        private Iterator<? extends Port> candidates;
        private RoutedClaimCapture declarationPlan;
        private Supplier<Set<? extends Block>> blockTypes;
        private Set<? extends Block> captureBlocks;
        private RecipeExecutionTicket.ComponentPositionPlanning positionPlan;
        private final boolean output;
        private KeyedInputAllocation inputAllocation;
        private KeyedRequestAllocation replenishment;
        private final Map<Object, Port> distinct = new IdentityHashMap<>();
        private final List<Port> ports = new ArrayList<>();
        private Map<Port, Long> credits = new HashMap<>();
        private Map<StockAddress, Long> changes = new LinkedHashMap<>();
        private Map<Port, Long> physicalReservations = new HashMap<>();
        private Map<ClaimKey, Long> deficits = new LinkedHashMap<>();
        private final Map<Port, Observation> observations = new LinkedHashMap<>();
        private Map<ClaimKey, Long> liveDeficits;
        private RecipeSearchResource.ReplenishmentProof liveDeficitProof;
        private Status status;
        private boolean capturing = true;
        private boolean allocatingOverflow;
        private boolean hasOverflowPort;
        private int claimCursor;
        private int portCursor;
        private Iterator<ResourceLocation> keys;
        private long remaining;
        private PeekingIterator<KeyedRequestAllocation.Request> publication;
        private boolean requested;
        private boolean closed;

        Allocation(List<Map.Entry<ResourceLocation, Long>> claims, Iterator<? extends KeyedResourcePort> candidates, boolean output, boolean replenish, boolean overflow) {
            this(null, claims, candidates, output, replenish, overflow);
        }

        Allocation(RecipeExecutionTicket source, List<Map.Entry<ResourceLocation, Long>> claims, Iterator<? extends KeyedResourcePort> candidates, boolean output, boolean replenish, boolean overflow) {
            this.source = source;
            this.claims = claims.stream().map(entry -> Map.entry(new ClaimKey(entry.getKey(), ""), entry.getValue()))
                    .toList();
            this.candidates = new Iterator<>() {

                @Override
                public boolean hasNext() {
                    return candidates.hasNext();
                }

                @Override
                public Port next() {
                    var port = candidates.next();
                    return port == null ? null : new Port(port, port.resourceAddress());
                }
            };
            this.output = output;
            replenishment = replenish ? new KeyedRequestAllocation() : null;
            status = overflow ? Status.REJECTED : claims.isEmpty() ? Status.READY : Status.PENDING;
            remaining = claims.isEmpty() ? 0 : claims.getFirst().getValue();
        }

        Allocation(List<KeyedAmountRecipeData.Amount> rows, List<Port> candidates, boolean output) {
            this(rows, candidates, output, false);
        }

        Allocation(List<KeyedAmountRecipeData.Amount> rows, List<Port> candidates, boolean output, boolean replenish) {
            source = null;
            claims = rows.stream().map(row -> Map.entry(new ClaimKey(row.key(), row.selector()), row.amount())).toList();
            this.candidates = candidates.iterator();
            this.output = output;
            replenishment = replenish ? new KeyedRequestAllocation() : null;
            status = claims.isEmpty() ? Status.READY : Status.PENDING;
            remaining = claims.isEmpty() ? 0 : claims.getFirst().getValue();
        }

        private Allocation(RecipeExecutionTicket source, RoutedClaimCapture declarations, Supplier<Set<? extends Block>> blockTypes, boolean output, boolean replenish) {
            this.source = source;
            claims = List.of();
            declarationPlan = declarations;
            this.blockTypes = blockTypes;
            this.output = output;
            replenishment = replenish ? new KeyedRequestAllocation() : null;
            status = Status.PENDING;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative keyed resource planning budget");
            }
            if (source != null) {
                source.requireServerThread();
            }
            int used = 0;
            while (!closed && status == Status.PENDING && used < budget) {
                used++;
                if (declarationPlan != null) {
                    collectClaims();
                } else if (capturing) {
                    capturePort();
                } else if (inputAllocation != null) {
                    allocateInputs();
                } else {
                    advanceClaim();
                }
            }
            return new Progress(status, used);
        }

        private void collectClaims() {
            var progress = declarationPlan.advance(1);
            if (progress.status() == Status.REJECTED) {
                status = Status.REJECTED;
            } else if (progress.status() == Status.READY) {
                claims = declarationPlan.claims();
                declarationPlan = null;
                if (claims.isEmpty()) {
                    status = Status.READY;
                } else {
                    remaining = claims.getFirst().getValue();
                }
            }
        }

        private Port portAt(BlockPos position) {
            var chunk = source.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            if (chunk == null || !captureBlocks.contains(chunk.getBlockState(position).getBlock())) {
                return null;
            }
            var entity = chunk.getBlockEntity(position);
            var port = entity instanceof KeyedResourcePort.Host host ? host
                    .keyedPort() : entity instanceof KeyedResourcePort local ? local : null;
            if (port == null) {
                return null;
            }
            return new Port(
                    port,
                    port.resourceAddress(),
                    new HashSet<>(Set.of(source.componentSelector(position))));
        }

        private void capturePort() {
            if (blockTypes != null) {
                if (positionPlan == null) {
                    captureBlocks = blockTypes.get();
                    positionPlan = source.planComponentPositions(captureBlocks);
                } else if (positionPlan.status() == Status.PENDING) {
                    if (positionPlan.advance(1).status() == Status.REJECTED) {
                        status = Status.REJECTED;
                    }
                } else {
                    blockTypes = null;
                }
                return;
            }
            Port port;
            if (positionPlan != null && positionPlan.hasNext()) {
                port = portAt(positionPlan.next());
            } else if (candidates != null && candidates.hasNext()) {
                port = candidates.next();
            } else {
                capturing = false;
                if (positionPlan != null) {
                    positionPlan.close();
                    positionPlan = null;
                    captureBlocks = null;
                }
                candidates = Collections.emptyIterator();
                if (!output) {
                    inputAllocation = new KeyedInputAllocation(claims);
                }
                return;
            }
            var address = port == null ? null : port.address();
            if (address != null) {
                var previous = distinct.putIfAbsent(address, port);
                if (previous != null) {
                    previous.selectors().addAll(port.selectors());
                } else {
                    ports.add(port);
                    if (output && !hasOverflowPort) {
                        hasOverflowPort = port.hatch().overflowSpace() > 0;
                    }
                }
            }
        }

        private void allocateInputs() {
            var progress = inputAllocation.step(ports, this::captureInput, replenishment);
            if (progress == Status.REJECTED) {
                status = Status.REJECTED;
                return;
            }
            if (progress != Status.READY) {
                return;
            }
            changes = inputAllocation.changes();
            physicalReservations = inputAllocation.reservations();
            deficits = inputAllocation.deficits();
            inputAllocation = null;
            status = !deficits.isEmpty() && replenishment == null ? Status.REJECTED : Status.READY;
        }

        private KeyedInputAllocation.Capacity captureInput(Port port, ResourceLocation key) {
            var observation = observations.computeIfAbsent(port, value -> new Observation(value, false));
            long amount = observation.observe(key, port.hatch().available(key));
            return new KeyedInputAllocation.Capacity(amount, observation.capacity);
        }

        private void advanceClaim() {
            var key = claims.get(claimCursor).getKey();
            if (portCursor == ports.size()) {
                if (hasOverflowPort && !allocatingOverflow) {
                    excess.add(Map.entry(key, remaining));
                    nextClaim();
                } else {
                    status = Status.REJECTED;
                }
                return;
            }
            var port = ports.get(portCursor);
            if (!port.selectors().contains(key.selector())) {
                portCursor++;
                return;
            }
            if (keys == null) {
                keys = output ? List.of(key.resource()).iterator() : port.hatch().inputKeys(key.resource()).iterator();
            }
            if (keys.hasNext()) {
                allocateStock(port, keys.next());
            }
            if (!keys.hasNext()) {
                keys = null;
                portCursor++;
            }
            if (remaining == 0) {
                nextClaim();
            }
        }

        private void nextClaim() {
            claimCursor++;
            if (claimCursor == claims.size() && !allocatingOverflow && !excess.isEmpty()) {
                allocatingOverflow = true;
                credits = new HashMap<>();
                claims = excess;
                claimCursor = 0;
            }
            if (claimCursor == claims.size()) {
                if (replenishment == null) {
                    status = Status.READY;
                }
            } else {
                remaining = claims.get(claimCursor).getValue();
                portCursor = 0;
                keys = null;
            }
        }

        private void allocateStock(Port port, ResourceLocation key) {
            var stock = new StockAddress(port, key, allocatingOverflow);
            var hatch = port.hatch();
            var observation = observations.computeIfAbsent(port, value -> new Observation(value, output));
            long captured = output ? hatch.space(key) : hatch.available(key);
            captured = observation.observe(key, captured);
            long allowance = credits.computeIfAbsent(port, value -> {
                if (allocatingOverflow) {
                    return hatch.overflowSpace();
                }
                return output ? hatch.totalSpace() : hatch.totalAvailable();
            });
            long amount = allowance;
            if (!allocatingOverflow) {
                amount = captured + (output ? 0 : changes.getOrDefault(stock, 0L));
            }
            long accepted = Math.min(remaining, Math.min(allowance, amount));
            if (hasOverflowPort && !allocatingOverflow) {
                // Include full ports: they may gain physical room while the plan is pending.
                physicalReservations.merge(port, accepted, Long::sum);
            }
            if (accepted > 0) {
                credits.put(port, allowance - accepted);
                changes.merge(stock, output ? accepted : -accepted, Long::sum);
                if (replenishment != null) {
                    physicalReservations.merge(port, accepted, Long::sum);
                }
                remaining -= accepted;
            }
        }

        @Override
        public boolean waiting() {
            return status == Status.READY && replenishment != null && !replenishment.requests().isEmpty();
        }

        @Override
        public boolean requested() {
            return requested;
        }

        @Override
        public ResourceLocation nextRequestKey() {
            if (publication == null) {
                publication = Iterators.peekingIterator(replenishment.requests().iterator());
            }
            return publication.peek().key();
        }

        @Override
        public PublicationCost publicationCost(ResourceLocation key) {
            if (!waiting() || !nextRequestKey().equals(key)) {
                throw new IllegalStateException("Keyed replenishment publication cost requested for a different request");
            }
            // A request may consult an immediate producer before publishing fallback
            // demand.
            return REQUEST_PUBLICATION_COST;
        }

        @Override
        public Progress advanceRequests(int budget, BooleanSupplier current) {
            if (!waiting()) {
                throw new IllegalStateException("Keyed inputs have no ready replenishment");
            }
            if (liveDeficits == null) {
                throw new IllegalStateException("Keyed inputs require a live deficit check");
            }
            if (publication == null) {
                nextRequestKey();
            }
            int used = 0;
            while (publication.hasNext() && used < budget) {
                if (!current.getAsBoolean()) {
                    return new Progress(Status.REJECTED, used);
                }
                publishRequest(publication.next(), current);
                used++;
            }
            return new Progress(publication.hasNext() ? Status.PENDING : Status.READY, used);
        }

        private void publishRequest(KeyedRequestAllocation.Request request, BooleanSupplier current) {
            var port = request.port();
            var hatch = port.hatch();
            long deficit = liveDeficits.getOrDefault(new ClaimKey(request.key(), request.selector()), 0L);
            if (deficit == 0 || hatch.resourceAddress() != port.address() || !hatch.canRequest(request.key())) {
                return;
            }
            long space = Math.min(deficit, hatch.requestSpace());
            long confirmed = Math.min(request.confirmed(), space);
            if (confirmed > 0) {
                confirmed = Math.clamp(hatch.requestSupply(request.key(), confirmed), 0, confirmed);
            }
            long amount = confirmed + Math.min(request.fallback(), space - confirmed);
            if (amount > 0 && current.getAsBoolean()) {
                long accepted = hatch.request(request.key(), amount, liveDeficitProof);
                if (accepted > 0) {
                    requested = true;
                    liveDeficits.put(new ClaimKey(request.key(), request.selector()), Math.max(0, deficit - accepted));
                }
            }
        }

        @Override
        public RecipeResourcePlanning recheck(RecipeSearchResource.ReplenishmentProof proof) {
            if (closed) {
                throw new IllegalStateException("Keyed resource planning is closed");
            }
            var stock = new Verification(changes, overflowRouting(), proof);
            return waiting() ? new ResourcePlanningSequence(List.of(() -> stock, () -> new DeficitCheck(proof))) : stock;
        }

        private final class DeficitCheck implements RecipeResourcePlanning {

            private final RecipeSearchResource.ReplenishmentProof proof;
            private final Iterator<Map.Entry<ClaimKey, Long>> keys = deficits.entrySet().iterator();
            private final Map<Port, Long> remainingStock = new HashMap<>();
            private final Map<StockAddress, Long> remainingAmounts = new HashMap<>();
            private final Map<StockAddress, Long> remainingRequests = new HashMap<>();
            private final Map<StockAddress, Long> remainingPromises = new HashMap<>();
            private final Set<StockAddress> releasedPromises = new HashSet<>();
            private Iterator<Map.Entry<StockAddress, Long>> releasePromises;
            private final Map<ClaimKey, Long> checked = new HashMap<>();
            private Map.Entry<ClaimKey, Long> claim = keys.next();
            private long missing = claim.getValue();
            private int portIndex;
            private Status status = Status.PENDING;

            private DeficitCheck(RecipeSearchResource.ReplenishmentProof proof) {
                this.proof = proof;
            }

            @Override
            public Status status() {
                return status;
            }

            @Override
            public Progress advance(int budget) {
                int used = 0;
                while (status == Status.PENDING && used < budget) {
                    if (releasePromises != null) {
                        releasePromise();
                        used++;
                        continue;
                    }
                    var key = claim.getKey();
                    missing -= extraStock(ports.get(portIndex++), key);
                    used++;
                    if (missing == 0 || portIndex == ports.size()) {
                        checked.put(key, missing);
                        releasePromises = replenishment.pendingClaims(key).entrySet().iterator();
                    }
                }
                return new Progress(status, used);
            }

            private void releasePromise() {
                if (releasePromises.hasNext()) {
                    var entry = releasePromises.next();
                    if (releasedPromises.add(entry.getKey())) {
                        long remaining = remainingPromises.computeIfAbsent(entry.getKey(), replenishment::pendingTotal);
                        remainingPromises.put(entry.getKey(), Math.max(0, remaining - entry.getValue()));
                    }
                } else {
                    releasePromises = null;
                    releasedPromises.clear();
                    if (keys.hasNext()) {
                        claim = keys.next();
                        missing = claim.getValue();
                        portIndex = 0;
                    } else {
                        liveDeficits = checked;
                        liveDeficitProof = proof;
                        status = Status.READY;
                    }
                }
            }

            private long extraStock(Port port, ClaimKey claim) {
                if (!port.selectors().contains(claim.selector())) {
                    return 0;
                }
                var key = claim.resource();
                var hatch = port.hatch();
                boolean liveCheck = proof != null && !hatch.watchInputAmount(proof);
                if (hatch.resourceAddress() != port.address()) {
                    if (liveCheck) {
                        proof.observeDeficit(key, () -> hatch.resourceAddress() != port.address());
                    }
                    return 0;
                }
                var address = new StockAddress(port, key);
                long available = hatch.available(key);
                long total = hatch.totalAvailable();
                if (liveCheck) {
                    proof.observeDeficit(
                            key,
                            () -> hatch.resourceAddress() == port.address() && hatch.available(key) == available && hatch.totalAvailable() == total);
                }
                long free = remainingStock
                        .computeIfAbsent(port, value -> Math.max(0, total - physicalReservations.getOrDefault(value, 0L)));
                long unassigned = remainingAmounts
                        .computeIfAbsent(address, ignored -> Math.max(0, available + changes.getOrDefault(address, 0L)));
                long pending = remainingRequests.computeIfAbsent(address, ignored -> hatch.outstandingRequest(key, proof));
                long promises = remainingPromises.computeIfAbsent(address, replenishment::pendingTotal);
                long reservedForOthers = Math.max(0, promises - replenishment.pendingClaim(claim, address));
                remainingPromises.put(address, reservedForOthers);
                releasedPromises.add(address);
                // An outstanding route belongs to its planned selector even if its
                // delivery has become local stock while this plan was suspended.
                long spare = pending;
                if (unassigned < reservedForOthers) {
                    spare = Math.max(0, pending - (reservedForOthers - unassigned));
                }
                long extraRoom = Math.max(0, unassigned - reservedForOthers);
                long usable = extraRoom > Long.MAX_VALUE - spare ? Long.MAX_VALUE : extraRoom + spare;
                long extra = Math.min(Math.min(missing, usable), Math.min(free, unassigned));
                if (proof != null && extra > 0 && total != Long.MAX_VALUE) {
                    // An earlier key's extra stock now affects the credit available to later keys.
                    proof.shareDeficitCredit();
                }
                remainingStock.put(port, free - extra);
                remainingAmounts.put(address, unassigned - extra);
                long outstanding = Math.min(Math.min(missing - extra, usable - extra), pending);
                remainingRequests.put(address, pending - outstanding);
                return extra + outstanding;
            }
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket refreshed) {
            if (closed || source == null || status != Status.READY || waiting() || !source.canRebindPreparation(refreshed) || !selectionRebindCurrent()) {
                return null;
            }
            var batch = new Batch(source, refreshed, changes, overflowRouting(), observations);
            boolean retained = false;
            try {
                if (!batch.current() || !source.canRebindPreparation(refreshed)) {
                    return null;
                }
                retained = true;
                return batch;
            } finally {
                if (!retained) {
                    batch.closeObservations();
                }
            }
        }

        /** Recheck the selected physical deltas without reviving an old observation. */
        boolean selectionRebindCurrent() {
            return !closed && status == Status.READY && !waiting() && observations.keySet().stream().allMatch(port -> port.address() == port.hatch().resourceAddress()) && new Verification(changes, overflowRouting(), null).advance(Integer.MAX_VALUE).status() == Status.READY && observations.keySet().stream().allMatch(port -> port.address() == port.hatch().resourceAddress());
        }

        @Override
        public boolean searchCurrent(RecipeExecutionTicket refreshed) {
            return !closed && source != null && status == Status.READY && !waiting() && bindingCurrent(source, refreshed, changes, overflowRouting(), List.copyOf(observations.values()));
        }

        private Map<Port, Long> overflowRouting() {
            return allocatingOverflow ? physicalReservations : Map.of();
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                observations.values().forEach(Observation::close);
                observations.clear();
                if (declarationPlan != null) {
                    declarationPlan.close();
                    declarationPlan = null;
                }
                if (positionPlan != null) {
                    positionPlan.close();
                    positionPlan = null;
                }
                blockTypes = null;
                captureBlocks = null;
                source = null;
                claims = List.of();
                candidates = Collections.emptyIterator();
                inputAllocation = null;
                replenishment = null;
                publication = null;
                keys = null;
                liveDeficits = null;
                liveDeficitProof = null;
                excess.clear();
                distinct.clear();
                ports.clear();
                credits.clear();
                changes.clear();
                physicalReservations.clear();
                deficits.clear();
            }
        }
    }

    record Port(KeyedResourcePort hatch, Object address, Set<String> selectors) {

        Port(KeyedResourcePort hatch, Object address) {
            this(hatch, address, new HashSet<>(Set.of("")));
        }

        boolean physicalRoomFullyAllocated(long reserved) {
            return address == hatch.resourceAddress() && reserved == hatch.totalSpace();
        }
    }

    record StockAddress(Port port, ResourceLocation key, boolean overflow) {

        StockAddress(Port port, ResourceLocation key) {
            this(port, key, false);
        }
    }

    /** A detached physical witness; reads never select replacement stock. */
    private static final class Observation {

        private final Port port;
        private final boolean output;
        private final RecipeSearchResource.ReplenishmentProof proof = new RecipeSearchResource.ReplenishmentProof();
        private final Map<ResourceLocation, Long> amounts = new LinkedHashMap<>();
        private final long capacity;
        private final long overflow;

        private Observation(Port port, boolean output) {
            this.port = port;
            this.output = output;
            var hatch = port.hatch();
            // Observe both directions: a restored local balance must not revive an
            // earlier physical witness. Remote ports additionally need live reads.
            try {
                hatch.watchInput(proof);
                hatch.watchOutput(proof);
                capacity = output ? hatch.totalSpace() : hatch.totalAvailable();
                overflow = output ? hatch.overflowSpace() : 0;
            } catch (RuntimeException failure) {
                proof.invalidate();
                throw failure;
            }
        }

        private long observe(ResourceLocation key, long amount) {
            return amounts.computeIfAbsent(key, value -> amount);
        }

        private Observation rebound() {
            var copy = new Observation(port, output);
            try {
                for (var key : amounts.keySet()) {
                    copy.observe(key, copy.amount(key));
                }
                return copy;
            } catch (RuntimeException failure) {
                copy.close();
                throw failure;
            }
        }

        private void close() {
            proof.invalidate();
        }

        private long amount(ResourceLocation key) {
            return output ? port.hatch().space(key) : port.hatch().available(key);
        }

        private boolean identityCurrent() {
            return proof.current() && port.address() == port.hatch().resourceAddress();
        }

        private boolean current() {
            return identityCurrent() && capacity == (output ? port.hatch().totalSpace() : port.hatch().totalAvailable()) && (!output || overflow == port.hatch().overflowSpace()) && amounts.entrySet().stream().allMatch(entry -> amount(entry.getKey()) == entry.getValue()) && identityCurrent();
        }
    }

    private static boolean current(StockAddress stock, long delta) {
        var port = stock.port();
        var hatch = port.hatch();
        if (port.address() != hatch.resourceAddress()) {
            return false;
        }
        if (delta < 0) {
            return hatch.available(stock.key()) >= -delta;
        }
        return (stock.overflow() ? hatch.overflowSpace() : hatch.space(stock.key())) >= delta;
    }

    private static boolean bindingCurrent(RecipeExecutionTicket source, RecipeExecutionTicket ticket, Map<StockAddress, Long> changes, Map<Port, Long> overflowRouting, List<Observation> observations) {
        return source.canRebindPreparation(ticket) && observations.stream().allMatch(Observation::current) && new Verification(changes, overflowRouting, null).advance(Integer.MAX_VALUE)
                .status() == RecipeResourcePlanning.Status.READY && source.canRebindPreparation(ticket) && observations.stream().allMatch(Observation::identityCurrent);
    }

    private static final class Verification implements RecipeResourcePlanning {

        private final Iterator<Map.Entry<StockAddress, Long>> changes;
        private final Map<Port, Credit> credits = new HashMap<>();
        private final Map<Port, Credit> overflowCredits = new HashMap<>();
        private final Iterator<Map.Entry<Port, Long>> overflowRouting;
        private final RecipeSearchResource.ReplenishmentProof proof;
        private Status status;

        private record Credit(long limit, long used, boolean liveCheck) {}

        private Verification(Map<StockAddress, Long> changes, Map<Port, Long> overflowRouting, RecipeSearchResource.ReplenishmentProof proof) {
            this.changes = changes.entrySet().iterator();
            this.overflowRouting = overflowRouting.entrySet().iterator();
            this.proof = proof;
            status = changes.isEmpty() ? Status.READY : Status.PENDING;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                if (overflowRouting.hasNext()) {
                    var reservation = overflowRouting.next();
                    var port = reservation.getKey();
                    long reserved = reservation.getValue();
                    used++;
                    if (!port.physicalRoomFullyAllocated(reserved)) {
                        status = Status.REJECTED;
                    } else if (proof != null && !port.hatch().watchInputAmount(proof)) {
                        proof.addLiveCheck(() -> port.physicalRoomFullyAllocated(reserved));
                    }
                    continue;
                }
                var change = changes.next();
                var stock = change.getKey();
                long delta = change.getValue();
                var pool = stock.overflow() ? overflowCredits : credits;
                var credit = pool.computeIfAbsent(
                        stock.port(),
                        port -> stock.overflow() ? new Credit(port.hatch().overflowSpace(), 0, false) : credit(port, delta < 0));
                used++;
                long amount = Math.abs(delta);
                if (credit.limit() - credit.used() < amount || !current(stock, delta)) {
                    status = Status.REJECTED;
                } else {
                    long total = credit.used() + amount;
                    pool.put(stock.port(), new Credit(credit.limit(), total, credit.liveCheck()));
                    if (credit.liveCheck()) {
                        proof.addLiveCheck(() -> current(stock, delta) && stock.port().hatch().totalAvailable() >= total);
                    }
                    if (!changes.hasNext()) {
                        status = Status.READY;
                    }
                }
            }
            return new Progress(status, used);
        }

        private Credit credit(Port port, boolean input) {
            var hatch = port.hatch();
            if (input) {
                boolean liveCheck = proof != null && !hatch.watchInput(proof);
                return new Credit(hatch.totalAvailable(), 0, liveCheck);
            }
            if (proof != null) {
                hatch.watchOutput(proof);
            }
            return new Credit(hatch.totalSpace(), 0, false);
        }
    }

    private static final class Batch implements PreparedRecipeResource {

        private final RecipeExecutionTicket source;
        private final RecipeExecutionTicket ticket;
        private final Map<StockAddress, Long> changes;
        private final Map<Port, Long> overflowRouting;
        private final List<Observation> observations;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private boolean acquired;
        private boolean resolved;
        private boolean committed;
        private boolean published;

        private Batch(RecipeExecutionTicket source, RecipeExecutionTicket ticket, Map<StockAddress, Long> changes, Map<Port, Long> overflowRouting, Map<Port, Observation> observations) {
            this.source = source;
            this.ticket = ticket;
            this.changes = Collections.unmodifiableMap(new LinkedHashMap<>(changes));
            this.overflowRouting = Collections.unmodifiableMap(new LinkedHashMap<>(overflowRouting));
            var detached = new ArrayList<Observation>(observations.size());
            try {
                for (var observation : observations.values()) {
                    detached.add(observation.rebound());
                }
            } catch (RuntimeException failure) {
                detached.forEach(Observation::close);
                throw failure;
            }
            this.observations = List.copyOf(detached);
        }

        @Override
        public boolean current() {
            return !acquired && !resolved && bindingCurrent(source, ticket, changes, overflowRouting, observations);
        }

        @Override
        public void acquire() {
            if (acquired || resolved || !ticket.sameTickStampCurrent() || !observations.stream().allMatch(Observation::identityCurrent) || !ticket.sameTickStampCurrent()) {
                throw new IllegalStateException("Keyed preparation is stale or already acquired");
            }
            acquired = true;
            // A previously full, unassigned hatch may have drained since the overflow plan.
            for (var target : overflowRouting.entrySet()) {
                if (!target.getKey().physicalRoomFullyAllocated(target.getValue())) {
                    throw new IllegalStateException("Keyed output room changed before overflow");
                }
            }
            var phase = transaction.phase();
            for (var change : changes.entrySet()) {
                var stock = change.getKey();
                if (!KeyedRecipeExecution.current(stock, change.getValue()) || !ticket.sameTickStampCurrent()) {
                    throw new IllegalStateException("Keyed hatch identity, stock or space changed");
                }
                phase.enlist(stock.port().hatch().acquire(stock.key(), change.getValue()));
            }
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved || commit && !acquired) {
                throw new IllegalStateException("Resolved keyed preparation");
            }
            resolved = true;
            try {
                transaction.resolve(commit);
                committed = commit;
            } finally {
                closeObservations();
            }
        }

        private void closeObservations() {
            observations.forEach(Observation::close);
        }

        @Override
        public void publish() {
            if (!committed || published) {
                throw new IllegalStateException("Keyed preparation has no unpublished commit");
            }
            published = true;
            changes.keySet().stream().map(stock -> stock.port().hatch()).distinct().forEach(KeyedResourcePort::publish);
        }
    }
}
