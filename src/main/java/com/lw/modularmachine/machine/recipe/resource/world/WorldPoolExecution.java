package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData.Claim;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Plans one shared physical balance per loaded chunk and resource kind. */
public final class WorldPoolExecution {

    private static final int MAX_CHUNK_VISITS = 512;
    private final RecipeResourceType<WorldPoolRecipeData> type;
    private final Blocks blocks;
    private final Supplier<Access> access;

    public WorldPoolExecution(RecipeResourceType<WorldPoolRecipeData> type, Blocks blocks, Supplier<Access> access) {
        this.type = type;
        this.blocks = blocks;
        this.access = access;
    }

    public void register(Mods dependency, Consumer<WorldPoolRecipeData> validation) {
        RecipeResourceExecutionRegistry.registerPlannedStart(
                type,
                input -> output(input.ticket(), input.data().scaled(input.instances()).output().stream().toList()),
                this::start,
                RecipeResourceExecution.noTick("Chunk resources have no per-tick payment"),
                (ticket, runs) -> output(ticket, runs.stream().flatMap(run -> run.data().output().stream()).toList()),
                WorldPoolRecipeData::scaled,
                (data, registries) -> {
                    if (!dependency.isLoaded()) {
                        throw new IllegalArgumentException(type.id() + " requires " + dependency.modid);
                    }
                    validation.accept(data);
                });
    }

    public RecipeSearchResource search(RecipeCatalog catalog) {
        var query = catalog.recipes().unanchoredInputs();
        return (ticket, resources) -> new RecipeSearchResource.Captured() {

            private final Snapshot inputs = new Snapshot(ticket, false);
            private final Snapshot outputs = new Snapshot(ticket, true);

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
                return inputs.plan(definition.resourceData().get(type).input().stream().toList());
            }

            @Override
            public boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
                return ((Allocation) plan).current();
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                return output(outputs, definition.resourceData().get(type).output().stream().toList());
            }
        };
    }

    RecipeResourceExecution.Preparation start(RecipeExecutionTicket ticket, List<WorldPoolRecipeData> inputs) {
        return new Snapshot(ticket, false).plan(inputs.stream().flatMap(input -> input.input().stream()).toList());
    }

    RecipeResourceExecution.Output output(RecipeExecutionTicket ticket, List<Claim> claims) {
        return output(new Snapshot(ticket, true), claims);
    }

    private RecipeResourceExecution.Output output(Snapshot snapshot, List<Claim> claims) {
        var plan = snapshot.plan(claims);
        return new RecipeResourceExecution.Output() {

            @Override
            public Status status() {
                return plan.status();
            }

            @Override
            public Progress advance(int budget) {
                return plan.advance(budget);
            }

            @Override
            public PreparedRecipeResource prepared(RecipeExecutionTicket refreshed) {
                return plan.prepared(refreshed);
            }

            @Override
            public boolean searchCurrent(RecipeExecutionTicket refreshed) {
                return status() == Status.READY && plan.current();
            }

            @Override
            public void close() {
                plan.close();
            }
        };
    }

    private final class Snapshot {

        private final RecipeExecutionTicket ticket;
        private final boolean output;
        private final Map<Coverage, CoverageCapture> coverages = new HashMap<>();
        private final Map<Long, Optional<LevelChunk>> chunks = new HashMap<>();
        private final Map<Address, Optional<PoolSource>> pools = new HashMap<>();
        private final Map<BlockPos, HatchProof> hatches = new HashMap<>();
        private int plans;

        private Snapshot(RecipeExecutionTicket ticket, boolean output) {
            this.ticket = ticket;
            this.output = output;
        }

        private Allocation plan(List<Claim> claims) {
            return new Allocation(this, claims);
        }

        private void release() {
            if (--plans == 0) {
                coverages.clear();
                chunks.clear();
                pools.clear();
                hatches.clear();
            }
        }

        private CoverageCapture coverage(Coverage coverage) {
            var block = blocks.select().apply(output, coverage.multichunk());
            Iterator<Optional<BlockPos>> positions = block == null ? Collections.emptyIterator() : ticket
                    .indexedComponentCandidates(block);
            return new CoverageCapture(
                    positions,
                    coverage.radius(),
                    position -> chunk(ChunkPos.asLong(position)).map(loaded -> {
                        if (!loaded.getBlockState(position).is(block) || !ticket.componentSelector(position).equals(coverage.selector())) {
                            return false;
                        }
                        var proof = hatches.computeIfAbsent(
                                position,
                                ignored -> new HatchProof(position.immutable(), block, loaded, loaded.getBlockEntity(position)));
                        return proof.current(ticket.level());
                    }).orElse(false));
        }

        private Optional<LevelChunk> chunk(long address) {
            return chunks.computeIfAbsent(
                    address,
                    position -> Optional.ofNullable(
                            ticket.level().getChunkSource().getChunkNow(ChunkPos.getX(position), ChunkPos.getZ(position))));
        }

        private Optional<PoolSource> pool(Access adapter, Address address, BlockPos hatch) {
            var proof = hatches.get(hatch);
            if (proof == null || !proof.current(ticket.level())) {
                return Optional.empty();
            }
            return chunk(address.position()).flatMap(loaded -> {
                var pool = adapter.open(ticket.level(), loaded, hatch, address.kind());
                return pool == null ? Optional.empty() : Optional.of(new PoolSource(ticket.level(), loaded, proof, pool));
            });
        }
    }

    private static final class CoverageCapture {

        private final Iterator<Optional<BlockPos>> hatches;
        private final int radius;
        private final Predicate<BlockPos> matches;
        private final Map<Long, BlockPos> positions = new LinkedHashMap<>();
        private final Set<Long> centers = new LinkedHashSet<>();
        private BlockPos hatch;
        private int offsetX;
        private int offsetZ;
        private boolean overflow;

        private CoverageCapture(Iterator<Optional<BlockPos>> positions, int radius, Predicate<BlockPos> matches) {
            hatches = positions;
            this.radius = radius;
            this.matches = matches;
        }

        private boolean complete() {
            return overflow || hatch == null && !hatches.hasNext();
        }

        private void step() {
            if (hatch == null) {
                var next = hatches.next().orElse(null);
                if (next == null || !matches.test(next)) {
                    return;
                }
                if (centers.add(ChunkPos.asLong(next))) {
                    hatch = next;
                    offsetX = -radius;
                    offsetZ = -radius;
                } else if (radius == 0) {
                    positions.merge(ChunkPos.asLong(next), next, CoverageCapture::first);
                }
                return;
            }
            long chunk = ChunkPos.asLong((hatch.getX() >> 4) + offsetX, (hatch.getZ() >> 4) + offsetZ);
            positions.merge(chunk, hatch, CoverageCapture::first);
            overflow = positions.size() > MAX_CHUNK_VISITS;
            if (++offsetZ > radius) {
                offsetZ = -radius;
                if (++offsetX > radius) {
                    hatch = null;
                }
            }
        }

        private static BlockPos first(BlockPos left, BlockPos right) {
            return left.compareTo(right) <= 0 ? left : right;
        }
    }

    private final class Allocation implements RecipeResourceExecution.Preparation {

        private Snapshot snapshot;
        private Iterator<Claim> pending;
        private final ClaimBatch batch;
        private final Map<Address, Balance> balances = new LinkedHashMap<>();
        private final Set<Long> visited = new LinkedHashSet<>();
        private final Set<Balance> changed = new LinkedHashSet<>();
        private final TreeMap<BlockPos, Balance> local = new TreeMap<>();
        private final Map<BlockPos, Balance> localBalances = new HashMap<>();
        private List<Balance> localComponent;
        private LocalAuraAllocation.Planning localPlanning;
        private Access adapter;
        private Status status = Status.PENDING;
        private Iterator<Claim> claims;
        private Claim claim;
        private CoverageCapture coverage;
        private Iterator<Map.Entry<Long, BlockPos>> positions;
        private long remaining;
        private boolean closed;

        private Allocation(Snapshot snapshot, List<Claim> claims) {
            this.snapshot = snapshot;
            pending = claims.iterator();
            if (claims.size() > 1) {
                batch = new ClaimBatch(snapshot.output);
            } else {
                batch = null;
                this.claims = pending;
            }
            adapter = claims.isEmpty() ? null : access.get();
            if (claims.isEmpty()) {
                status = Status.READY;
            } else if (adapter == null) {
                status = Status.REJECTED;
            }
            snapshot.plans++;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative world-pool planning budget");
            }
            if (closed) {
                return new Progress(status, 0);
            }
            snapshot.ticket.requireServerThread();
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                step();
                used++;
            }
            return new Progress(status, used);
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket refreshed) {
            if (closed || status != Status.READY || !snapshot.ticket.canRebindPreparation(refreshed) || !current()) {
                return null;
            }
            // Keep the selected addresses and before/after values. A new ticket only
            // supplies current authorization; it never selects a different world pool.
            var prepared = new Batch(refreshed, List.copyOf(balances.values()), List.copyOf(changed));
            return snapshot.ticket.canRebindPreparation(refreshed) && prepared.current() ? prepared : null;
        }

        private boolean current() {
            return !closed && balances.values().stream().allMatch(Balance::current);
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                snapshot.release();
                snapshot = null;
                adapter = null;
                pending = Collections.emptyIterator();
                claims = Collections.emptyIterator();
                claim = null;
                coverage = null;
                positions = null;
                balances.clear();
                visited.clear();
                changed.clear();
                local.clear();
                localBalances.clear();
                localComponent = null;
                localPlanning = null;
                if (batch != null) {
                    batch.totals.clear();
                }
            }
        }

        private void step() {
            if (claims == null) {
                if (pending.hasNext()) {
                    if (!batch.add(pending.next())) {
                        status = Status.REJECTED;
                    }
                    return;
                }
                claims = batch.iterator();
            }
            if (claim == null) {
                if (!claims.hasNext()) {
                    status = Status.READY;
                    return;
                }
                claim = claims.next();
                coverage = snapshot.coverages
                        .computeIfAbsent(new Coverage(claim.multichunk(), claim.radius(), claim.selector()), snapshot::coverage);
                remaining = claim.amount();
                return;
            }
            if (!coverage.complete()) {
                coverage.step();
                return;
            }
            if (coverage.overflow) {
                status = Status.REJECTED;
                return;
            }
            if (positions == null) {
                positions = coverage.positions.entrySet().iterator();
            }
            if ((remaining > 0 || batch != null) && positions.hasNext()) {
                visit(claim, positions.next());
                return;
            }
            if (localPlanning != null || !local.isEmpty()) {
                if (remaining > 0) {
                    allocateLocal(claim.limit());
                    return;
                }
                local.clear();
            }
            if (remaining != 0) {
                status = Status.REJECTED;
            } else if (!claims.hasNext()) {
                status = Status.READY;
            } else {
                claim = null;
                positions = null;
            }
        }

        private void visit(Claim claim, Map.Entry<Long, BlockPos> entry) {
            visited.add(entry.getKey());
            if (visited.size() > MAX_CHUNK_VISITS) {
                status = Status.REJECTED;
                return;
            }
            if (remaining == 0) {
                return;
            }
            // World chunk balances share one address; local aura output is tied to
            // its actual drain spot, which must not be substituted by another label.
            var address = new Address(
                    entry.getKey(),
                    claim.kind(),
                    type == RecipeResourceDefinitions.AURA_WORLD ? entry.getValue() : null);
            var balance = balances.computeIfAbsent(
                    address,
                    key -> snapshot.pools.computeIfAbsent(key, ignored -> snapshot.pool(adapter, key, entry.getValue()))
                            .map(Balance::new).orElse(null));
            if (balance == null) {
                return;
            }
            var hatch = snapshot.hatches.get(entry.getValue());
            if (hatch == null) {
                status = Status.REJECTED;
                return;
            }
            balance.hatches.add(hatch);
            var position = balance.pool.localOutput();
            if (position != null) {
                local.put(position, balance);
                localBalances.put(position, balance);
            } else {
                long allowed = snapshot.output ? Math
                        .min(balance.pool.capacity(), claim.limit()) - balance.amount : balance.amount - claim.limit();
                allocate(balance, Math.min(remaining, Math.max(0, allowed)), claim.limit());
            }
        }

        private void allocateLocal(long limit) {
            if (localPlanning != null) {
                if (localPlanning.step()) {
                    var amounts = localPlanning.result();
                    for (int index = 0; index < amounts.length; index++) {
                        allocate(localComponent.get(index), amounts[index], limit);
                    }
                    localPlanning = null;
                    localComponent = null;
                }
                return;
            }
            var component = LocalAuraAllocation.takeComponent(local.navigableKeySet(), position -> {
                var reserved = localBalances.get(position);
                return reserved != null && reserved.amount != reserved.before;
            }).stream().map(localBalances::get).toList();
            var nodes = new ArrayList<LocalAuraAllocation.Node>(component.size());
            for (var balance : component) {
                var position = balance.pool.localOutput();
                nodes.add(
                        new LocalAuraAllocation.Node(
                                position,
                                balance.pool.capacity() - balance.amount,
                                limit - balance.amount,
                                balance.amount == balance.before ? Long.MAX_VALUE : balance.outputLimit - balance.amount));
            }
            localComponent = component;
            localPlanning = new LocalAuraAllocation.Planning(nodes, position -> {
                var balance = localBalances.get(position);
                return balance == null || balance.amount == balance.before ? null : new LocalAuraAllocation.Reservation(
                        balance.amount - balance.before,
                        balance.outputLimit - balance.amount);
            }, remaining);
        }

        private void allocate(Balance balance, long amount, long limit) {
            if (amount > 0) {
                balance.amount += snapshot.output ? amount : -amount;
                balance.outputLimit = Math.min(balance.outputLimit, limit);
                changed.add(balance);
                remaining -= amount;
            }
        }
    }

    static final class ClaimBatch {

        private record Key(String kind, boolean multichunk, int radius, long limit, String selector) {}

        private final Map<Key, Long> totals;

        ClaimBatch(boolean output) {
            var byLimit = Comparator.comparingLong(Key::limit);
            totals = new TreeMap<>(
                    Comparator.comparingInt(Key::radius).thenComparing(output ? byLimit : byLimit.reversed())
                            .thenComparing(Key::kind).thenComparing(Key::multichunk).thenComparing(Key::selector));
        }

        boolean add(Claim claim) {
            try {
                totals.merge(
                        new Key(claim.kind(), claim.multichunk(), claim.radius(), claim.limit(), claim.selector()),
                        claim.amount(),
                        Math::addExact);
                return true;
            } catch (ArithmeticException overflow) {
                return false;
            }
        }

        Iterator<Claim> iterator() {
            return totals.entrySet().stream().map(entry -> {
                var key = entry.getKey();
                return new Claim(key.kind(), entry.getValue(), key.multichunk(), key.radius(), key.limit(), key.selector());
            }).iterator();
        }
    }

    public record Blocks(BiFunction<Boolean, Boolean, Block> select) {}

    @FunctionalInterface
    public interface Access {

        Pool open(ServerLevel level, LevelChunk chunk, BlockPos hatch, String kind);
    }

    public interface Pool {

        default BlockPos localOutput() {
            return null;
        }

        long amount();

        long capacity();

        boolean current();

        RecipeResourceParticipant acquire(long before, long after);

        void publish();
    }

    private record Address(long position, String kind, BlockPos localAnchor) {}

    private record Coverage(boolean multichunk, int radius, String selector) {}

    private record HatchProof(BlockPos position, Block block, LevelChunk chunk, BlockEntity identity) {

        boolean current(ServerLevel level) {
            var address = chunk.getPos();
            return level.getChunkSource().getChunkNow(address.x, address.z) == chunk && chunk.getBlockState(position).is(block) && chunk.getBlockEntity(position) == identity && (identity == null || !identity.isRemoved() && identity.getLevel() == level);
        }
    }

    private record PoolSource(ServerLevel level, LevelChunk chunk, HatchProof hatch, Pool pool) {

        boolean current() {
            var position = chunk.getPos();
            return level.getChunkSource().getChunkNow(position.x, position.z) == chunk && hatch.current(level) && pool.current() && level.getChunkSource().getChunkNow(position.x, position.z) == chunk && hatch.current(level);
        }
    }

    private static final class Balance {

        private final PoolSource source;
        private final Pool pool;
        private final Set<HatchProof> hatches = new LinkedHashSet<>();
        private final long before;
        private long amount;
        private long outputLimit = Long.MAX_VALUE;

        private Balance(PoolSource source) {
            this.source = source;
            pool = source.pool();
            before = pool.amount();
            amount = before;
        }

        private boolean current() {
            return source.current() && hatches.stream().allMatch(hatch -> hatch.current(source.level()));
        }
    }

    private static final class Batch implements PreparedRecipeResource {

        private final RecipeExecutionTicket ticket;
        private final List<Balance> dependencies;
        private final List<Balance> balances;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private boolean acquired, resolved, committed;

        private Batch(RecipeExecutionTicket ticket, List<Balance> dependencies, List<Balance> balances) {
            this.ticket = ticket;
            this.dependencies = dependencies;
            this.balances = balances;
        }

        @Override
        public boolean current() {
            return !acquired && !resolved && RecipeCommitGuard.validate(ticket) && dependencies.stream().allMatch(Balance::current) && ticket.dependenciesCurrent();
        }

        @Override
        public void acquire() {
            ticket.requireServerThread();
            // Full structure/script authorization ran during binding and preflight.
            // The acquisition section only checks captured physical identities/data.
            if (acquired || resolved || !ticket.sameTickStampCurrent() || !dependencies.stream().allMatch(Balance::current)) {
                throw new IllegalStateException("World resource balances changed before acquisition");
            }
            acquired = true;
            var phase = transaction.phase();
            for (var balance : balances) {
                phase.enlist(balance.pool.acquire(balance.before, balance.amount));
            }
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved) {
                throw new IllegalStateException("Resolved world resource preparation");
            }
            try {
                transaction.resolve(commit);
            } finally {
                resolved = true;
                committed = commit;
            }
        }

        @Override
        public void publish() {
            if (!resolved) {
                throw new IllegalStateException("Unresolved world resource preparation");
            }
            if (committed) {
                balances.forEach(balance -> balance.pool.publish());
            }
        }
    }
}
