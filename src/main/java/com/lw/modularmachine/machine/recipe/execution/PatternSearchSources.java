package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService.Gateway;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService.LiveGateway;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.server.level.ServerLevel;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Main-thread discovery for one search. No virtual hatches or matcher state are
 * created here. A slot cursor holds the published ledger generation it started
 * with, never a live iterator over mutable receipts.
 */
final class PatternSearchSources {

    private record ProviderSelector(PatternProviderBlockEntity provider, String selector) {}

    private record Observed(Gateway position, LiveGateway gateway, long bindingRevision) {

        boolean current(ServerLevel level) {
            return Objects.equals(gateway, PatternProductionService.resolve(level, position)) && (gateway == null || !(gateway.entity() instanceof PatternMirrorBlockEntity mirror) || mirror.bindingRevision() == bindingRevision);
        }
    }

    /**
     * The order of the searchable shares is significant, even with equal total
     * stock.
     */
    private static final class Shares {

        private final Iterator<PatternProviderState.SearchSlot> slots;
        private PatternProviderState.SearchSlot slot;
        private Iterator<UUID> jobs;
        private PatternProviderState.Share next;
        private boolean exhausted;

        Shares(List<PatternProviderState.SearchSlot> slots) {
            this.slots = slots.iterator();
        }

        private boolean ready() {
            return exhausted || next != null;
        }

        private void step() {
            if (jobs != null && jobs.hasNext()) {
                next = slot.searchableShare(jobs.next());
            } else if (slots.hasNext()) {
                slot = slots.next();
                jobs = slot.jobs();
                next = slot.searchableShare(null);
            } else {
                exhausted = true;
            }
        }
    }

    /**
     * An in-flight search may see a deposit and an equal debit before the next
     * visit.
     */
    private static final class Stock {

        private final UUID instance;
        private final long revision;
        private final PatternInputSource.Independent independent;
        private final List<PatternProviderState.SearchSlot> slots;
        private Shares before;
        private Shares after;
        private Iterator<Map.Entry<PatternResourceKey, Long>> oldKeys;
        private Iterator<Map.Entry<PatternResourceKey, Long>> newKeys;

        Stock(PatternProviderBlockEntity provider) {
            instance = provider.instanceId();
            revision = provider.state().searchRevision();
            slots = provider.state().searchSlots();
            independent = new PatternInputSource.Independent(provider);
        }

        private boolean available(PatternProviderBlockEntity provider) {
            return provider.canMutate() && provider.instanceId().equals(instance);
        }

        private boolean current(PatternProviderBlockEntity provider, boolean checkFluid) {
            if (!available(provider)) {
                return false;
            }
            long observed = provider.resourceRevision();
            return independent.current(provider, checkFluid) && available(provider) && provider.resourceRevision() == observed;
        }

        /**
         * Compare at most one receipt or resource row. The owner's change stamps cover
         * all publications since verification began, including during yields.
         */
        private boolean reconcile(PatternProviderBlockEntity provider, Set<PatternProductionService.ShareId> replenishable) {
            if (!available(provider)) {
                return false;
            }
            if (before == null) {
                before = new Shares(slots);
                after = new Shares(provider.state().searchSlots());
            }
            if (oldKeys != null) {
                if (oldKeys.hasNext()) {
                    if (!newKeys.hasNext()) {
                        return false;
                    }
                    var previous = oldKeys.next();
                    var actual = newKeys.next();
                    return previous.equals(actual) || replenishable.contains(
                            new PatternProductionService.ShareId(instance, before.next.metadata().address(), before.next.job())) && previous.getKey().equals(actual.getKey()) && actual.getValue() > previous.getValue();
                }
                if (newKeys.hasNext()) {
                    return false;
                }
                oldKeys = null;
                newKeys = null;
                before.next = null;
                after.next = null;
            } else if (!before.ready()) {
                before.step();
            } else if (!after.ready()) {
                after.step();
            } else if (before.exhausted || after.exhausted) {
                if (!before.exhausted || !after.exhausted) {
                    return false;
                }
                before = null;
                after = null;
            } else {
                var previous = before.next;
                var actual = after.next;
                if (!previous.metadata().address().equals(actual.metadata().address()) || !previous.metadata().pattern().equals(actual.metadata().pattern()) || !Objects.equals(previous.job(), actual.job())) {
                    return false;
                }
                oldKeys = previous.remaining().entrySet().iterator();
                newKeys = actual.remaining().entrySet().iterator();
            }
            return true;
        }
    }

    private final StructureService.StructureSubject owner;
    private final ServerLevel level;
    private final List<Gateway> gateways;
    private final long turn;
    final long sequence;
    private final Object gatewayToken;
    private Verification verification;
    private final List<Observed> observed = new ArrayList<>();
    private final Map<UUID, Boolean> eligibleJobs = new HashMap<>();
    private final Set<ProviderSelector> unique = new HashSet<>();
    private final Map<PatternProviderBlockEntity, Stock> stocks = new IdentityHashMap<>();
    private final List<PatternInputSource> delivered = new ArrayList<>();
    private final List<PatternInputSource> independent = new ArrayList<>();
    private static final int MAX_REPLENISHABLE_SHARES = 256;
    private final Set<PatternProductionService.ShareId> fundedShares = new HashSet<>();
    private boolean replenishableOverflow;
    private int gatewayIndex;
    private LiveGateway gateway;
    private Stock stock;
    private Iterator<PatternProviderState.SearchSlot> slots;
    private PatternProviderState.SearchSlot slot;
    private Iterator<UUID> jobs;
    private PatternRecipeDefinition decoded;
    private PatternProviderState.Share share;
    private Iterator<Map.Entry<PatternResourceKey, Long>> required;
    private int limit;
    private boolean stale;
    private boolean watchOverflow;
    private boolean jobOverflow;
    private int stocked;
    private int unavailable;
    private int undecodable;

    RecipeExecutionTicket.PatternDiagnostic diagnostic() {
        return new RecipeExecutionTicket.PatternDiagnostic(
                sequence,
                turn,
                observed.size(),
                stocks.size(),
                stocked,
                eligibleJobs.size(),
                unavailable,
                undecodable,
                delivered.size(),
                independent.size(),
                complete(),
                verified(),
                stale,
                jobOverflow,
                watchOverflow);
    }

    PatternSearchSources(StructureService.StructureSubject owner, ServerLevel level, List<Gateway> gateways, long turn, long sequence, Object gatewayToken) {
        this.owner = owner;
        this.level = level;
        this.gateways = gateways;
        this.turn = turn;
        this.sequence = sequence;
        this.gatewayToken = gatewayToken;
    }

    boolean hasGateways() {
        return !gateways.isEmpty();
    }

    boolean complete() {
        return stale || gatewayIndex == gateways.size() && gateway == null;
    }

    int advance(int budget) {
        int used = 0;
        while (used < budget && !complete()) {
            used++;
            if (gateway == null) {
                visitGateway(gateways.get(gatewayIndex++));
            } else if (share != null) {
                checkLimit();
            } else if (jobs != null && jobs.hasNext()) {
                consider(slot.searchableShare(jobs.next()));
                jobOverflow |= slot.jobOverflow();
            } else if (slots.hasNext()) {
                visitSlot(slots.next());
            } else {
                gateway = null;
                slots = null;
                slot = null;
                jobs = null;
            }
        }
        if (used > 0 && complete() && !stale) {
            PatternProductionService.forgetMissingJobs(owner, sequence, eligibleJobs);
        }
        return used;
    }

    private void visitGateway(Gateway position) {
        var live = PatternProductionService.resolve(level, position);
        long revision = live != null && live.entity() instanceof PatternMirrorBlockEntity mirror ? mirror
                .bindingRevision() : 0;
        observed.add(new Observed(position, live, revision));
        if (live == null || !unique.add(new ProviderSelector(live.provider(), live.selector()))) {
            return;
        }
        gateway = live;
        var provider = gateway.provider();
        PatternProductionService.attach(owner, provider);
        stock = stocks.computeIfAbsent(provider, Stock::new);
        if (!stock.available(provider)) {
            stale = true;
            return;
        }
        slots = stock.slots.iterator();
        independent.add(
                new PatternInputSource(
                        provider,
                        gateway.entity(),
                        gateway.selector(),
                        null,
                        null,
                        null,
                        stock.independent,
                        Integer.MAX_VALUE,
                        null));
    }

    private void visitSlot(PatternProviderState.SearchSlot value) {
        slot = value;
        jobs = null;
        if (!slot.hasStock()) {
            return;
        }
        if (!stock.available(gateway.provider())) {
            stale = true;
            return;
        }
        stocked++;
        decoded = PatternProductionService.decode(gateway.provider(), slot.metadata());
        if (decoded != null) {
            jobs = slot.jobs();
            consider(slot.searchableShare(null));
        } else {
            undecodable++;
        }
    }

    private void consider(PatternProviderState.Share value) {
        if (value != null) {
            share = value;
            required = decoded.inputs().entrySet().iterator();
            limit = Integer.MAX_VALUE;
        }
    }

    private void checkLimit() {
        if (limit > 0 && required.hasNext()) {
            limit = PatternInputSource.limitFor(share, required.next(), limit);
            return;
        }
        if (limit > 0 && (share.job() == null || eligibleJobs.computeIfAbsent(share.job(), this::observeJob))) {
            if (!stock.available(gateway.provider())) {
                stale = true;
                return;
            }
            var candidate = new PatternInputSource(
                    gateway.provider(),
                    gateway.entity(),
                    gateway.selector(),
                    share,
                    null,
                    decoded,
                    stock.independent,
                    limit,
                    share.job() == null ? null : PatternJobs.get(level));
            delivered.add(candidate);
            // A positive limit proves coverage of every declared key. Equal
            // cardinality excludes stock outside the pattern declaration.
            if (!replenishableOverflow && candidate.resources().size() == candidate.definition().inputs().size()) {
                fundedShares.add(shareId(candidate));
                if (fundedShares.size() > MAX_REPLENISHABLE_SHARES) {
                    fundedShares.clear();
                    replenishableOverflow = true;
                }
            }
        }
        share = null;
        required = null;
    }

    private static PatternProductionService.ShareId shareId(PatternInputSource source) {
        return new PatternProductionService.ShareId(source.instance(), source.container(), source.job());
    }

    private boolean observeJob(UUID job) {
        boolean available = PatternJobs.canStart(level, job);
        if (!available) {
            unavailable++;
        }
        watchOverflow |= !PatternProductionService.watchJob(owner, job, available);
        return available;
    }

    boolean valid() {
        return !stale && PatternProductionService.sameGateways(owner, gatewayToken);
    }

    /**
     * Check the whole competing set under the same visit budget. A rejected winner
     * cannot lend its replenishment or fluid exemption to another plan.
     */
    int advanceVerification(int budget, RecipeStartPlan winner, Set<UUID> fluidProviders, String thread, boolean allowGrowth) {
        if (verification == null || verification.winner != winner) {
            verification = new Verification(winner, fluidProviders, thread, allowGrowth);
        }
        int used = 0;
        while (used < budget && !verification.complete()) {
            used++;
            if (!verification.checkNext()) {
                stale = true;
                break;
            }
        }
        if (!stale && !verification.checkpoint()) {
            stale = true;
        }
        return used;
    }

    boolean verified() {
        return !stale && verification != null && verification.complete();
    }

    Object verifiedChoice() {
        return verified() ? verification : null;
    }

    private final class Verification {

        private final long baseline = PatternProductionService.sequence(owner);
        private final PatternJobs jobState = PatternJobs.get(level);
        private long jobRevision = jobState.availabilityRevision();
        private final RecipeStartPlan winner;
        private final PatternInputSource selected;
        private final Set<PatternProductionService.ShareId> replenishable = new HashSet<>();
        // Null for strict searches. Each winner owns its completed set.
        private final Set<UUID> fluidProviders;
        private final Iterator<Map.Entry<UUID, Boolean>> jobs = eligibleJobs.entrySet().iterator();
        private final Iterator<Observed> gateways = observed.iterator();
        private final Iterator<Map.Entry<PatternProviderBlockEntity, Stock>> providers = stocks.entrySet().iterator();

        private Map.Entry<PatternProviderBlockEntity, Stock> checking;

        private Verification(RecipeStartPlan winner, Set<UUID> fluidProviders, String thread, boolean allowGrowth) {
            this.winner = winner;
            this.fluidProviders = fluidProviders;
            selected = winner == null ? null : winner.source().patternSource();
            // Competing groups win by rank and group order, never by batch size.
            // Only the actual winner can improve its selected parallel count.
            if (allowGrowth && !replenishableOverflow) {
                replenishable.addAll(fundedShares);
                if (selected != null && selected.container() != null && selected.startLimit() < winner.selectionParallelLimit(thread)) {
                    replenishable.remove(shareId(selected));
                }
            }
        }

        private boolean unchanged() {
            return PatternProductionService.selectionUnchanged(owner, baseline, fluidProviders, replenishable) && jobState.availabilityUnchanged(jobRevision, eligibleJobs.keySet());
        }

        /**
         * Retain related changes across yields without accumulating unrelated history
         * for the entire duration of a large verification.
         */
        private boolean checkpoint() {
            if (!unchanged()) {
                return false;
            }
            jobRevision = jobState.availabilityRevision();

            return true;
        }

        private boolean complete() {
            return !jobs.hasNext() && !gateways.hasNext() && checking == null && !providers.hasNext();
        }

        private boolean checkNext() {
            if (jobs.hasNext()) {
                var job = jobs.next();
                return PatternJobs.canStart(level, job.getKey()) == job.getValue();
            }
            if (gateways.hasNext()) {
                return gateways.next().current(level);
            }
            if (checking == null) {
                checking = providers.next();
            }
            var provider = checking.getKey();
            var snapshot = checking.getValue();
            if (snapshot.available(provider) && snapshot.revision != provider.state().searchRevision()) {
                if (!snapshot.reconcile(provider, replenishable)) {
                    return false;
                }
                if (snapshot.before != null) {
                    return true;
                }
            }
            checking = null;
            return snapshot.current(provider, fluidProviders == null || fluidProviders.contains(snapshot.instance));
        }
    }

    /** Recheck observed changes without resolving every competing CPU again. */
    boolean current() {
        return complete() && valid() && verified() && (verification.selected == null || verification.selected.contextStampCurrent()) && valid() && verification.unchanged();
    }

    /**
     * Rotation is a view, fixed once per fresh owner search, including across
     * yields.
     */
    List<PatternInputSource> sources() {
        if (!complete()) {
            throw new IllegalStateException("Pattern source discovery is pending");
        }
        return new AbstractList<>() {

            @Override
            public int size() {
                return delivered.size() + independent.size();
            }

            @Override
            public PatternInputSource get(int index) {
                Objects.checkIndex(index, size());
                if (index < delivered.size()) {
                    return delivered.get(Math.floorMod(turn + index, delivered.size()));
                }
                return independent.get(Math.floorMod(turn + index - delivered.size(), independent.size()));
            }
        };
    }
}
