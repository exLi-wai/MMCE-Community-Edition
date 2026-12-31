package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.integration.ExternalEnergyProtocols;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.storage.energy.EnergyAmount;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.IItemHandler;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Server-ticked neighbor transfers for an ordinary hatch. Cursors belong to the
 * loaded hatch.
 */
public final class HatchAutoTransfer {

    private static final Direction[] FACES = Direction.values();
    private static final int SMALL_INVENTORY_SLOTS = 54;
    private static final int ITEM_WORK = 256;
    private static final int MAX_ITEM_DELAY = 60;
    private static final int MIN_ITEM_DELAY = 5;
    private static final int ITEM_DELAY_STEP = 5;
    private static final int FLUID_PER_VISIT = 1000;
    private long[] cursors;
    private ItemSlotSearch[] itemSearches;
    private int itemSearchMask;
    private long lastItemTick = Long.MIN_VALUE;
    private boolean itemTransferAvailable;
    private int nextFace;
    private boolean active;
    private boolean detachPending;

    /**
     * Discard neighbor capabilities and search windows when the owner leaves the
     * level.
     */
    void detach() {
        if (active) {
            detachPending = true;
            return;
        }
        detachPending = false;
        itemSearches = null;
        cursors = null;
        itemSearchMask = 0;
        lastItemTick = Long.MIN_VALUE;
        itemTransferAvailable = false;
        nextFace = 0;
    }

    public boolean active() {
        return active;
    }

    /**
     * A writable input slot gained space or an output slot gained items.
     */
    public void itemTransferAvailable() {
        itemTransferAvailable = true;
    }

    private final ResourceHatchComponent hatch;

    HatchAutoTransfer(ResourceHatchComponent hatch) {
        this.hatch = hatch;
    }

    /** One work allowance per physical host. A hundred tanks take the same turn as one declaration. */
    public static final class Schedule {

        private final @Nullable ResourceHatchComponent single;
        private final List<Declaration> declarations;
        private int next;
        private long lastTick = Long.MIN_VALUE;

        public Schedule(List<HatchChannel> channels) {
            if (channels.size() == 1) {
                single = channels.getFirst().resources();
                declarations = List.of();
                return;
            }
            single = null;
            var groups = new LinkedHashMap<HatchConfigurationState, List<ResourceHatchComponent>>();
            for (var channel : channels) {
                var member = channel.resources();
                groups.computeIfAbsent(member.configuration(), ignored -> new ArrayList<>()).add(member);
            }
            declarations = groups.values().stream().map(Declaration::new).toList();
        }

        public void tick(ServerLevel level) {
            if (single != null) {
                single.autoTransfer().tick(level, single.configuration().autoIoMask());
                return;
            }
            var selected = claim(level.getGameTime());
            if (selected != null) {
                selected.hatch().autoTransfer().tick(level, selected.mask());
            }
        }

        record Turn(ResourceHatchComponent hatch, int mask) {}

        @Nullable
        Turn claim(long tick) {
            if (tick == lastTick) {
                return null;
            }
            lastTick = tick;
            for (int i = 0; i < declarations.size(); i++) {
                var candidate = declarations.get(next).claim();
                next = (next + 1) % declarations.size();
                if (candidate != null) {
                    return candidate;
                }
            }
            return null;
        }

        private static final class Declaration {

            private final List<ResourceHatchComponent> members;
            private final int[] nextTank;
            private int nextFace;

            private Declaration(List<ResourceHatchComponent> members) {
                this.members = members;
                nextTank = members.size() > 1 ? new int[FACES.length] : null;
            }

            @Nullable
            private Turn claim() {
                var first = members.getFirst();
                int mask = configuredMask(first);
                if (mask == 0) {
                    return null;
                }
                if (nextTank == null) {
                    return ready(first) ? new Turn(first, mask) : null;
                }
                // Each face visits every local tank, even when the face and tank counts share a divisor.
                int face = nextFace;
                while ((mask & (1 << face)) == 0) {
                    face = (face + 1) % FACES.length;
                }
                for (int i = 0; i < members.size(); i++) {
                    int index = nextTank[face];
                    var member = members.get(index);
                    nextTank[face] = (index + 1) % members.size();
                    if (ready(member)) {
                        nextFace = (face + 1) % FACES.length;
                        return new Turn(member, 1 << face);
                    }
                }
                return null;
            }

            private static boolean ready(ResourceHatchComponent member) {
                if (!member.storage().available()) {
                    return false;
                }
                return switch (member.kind()) {
                    case FLUID_INPUT, CHEMICAL_INPUT -> member.displayAmount() < member.tankCapacity(0);
                    case FLUID_OUTPUT, CHEMICAL_OUTPUT -> member.displayAmount() > 0;
                    default -> true;
                };
            }
        }
    }

    static int effectiveMask(ResourceHatchComponent hatch) {
        return hatch.schemaSupported() ? configuredMask(hatch) : 0;
    }

    // Keep conflicting faces directional across ticks. Even faces pull, odd faces push.
    private static int configuredMask(ResourceHatchComponent hatch) {
        int mask = hatch.configuration().autoIoMask();
        var channels = hatch.host().hatchChannels();
        if (mask == 0 || channels.size() == 1) {
            return mask;
        }
        int preferred = hatch.kind().isInput() ? 0x15 : 0x2A;
        for (var other : channels) {
            if (other.kind().resource() == hatch.kind().resource() && other.kind().isInput() != hatch.kind().isInput()) {
                mask &= ~other.resources().configuration().autoIoMask() | preferred;
                // Further conflicts cannot remove this direction's preferred faces.
                if ((mask & ~preferred) == 0) {
                    break;
                }
            }
        }
        return mask;
    }

    public static boolean enabled(ResourceHatchComponent hatch, Direction face) {
        return (effectiveMask(hatch) & (1 << face.get3DDataValue())) != 0;
    }

    /** Legacy direct tick entry used by ordinary single-hatch callers. */
    public void tick(ServerLevel level, ResourceHatchHost host) {
        if (host != hatch.host() || host.hatchChannels().size() != 1) {
            throw new IllegalArgumentException("Combined channels require their host schedule");
        }
        tick(level, hatch.configuration().autoIoMask());
    }

    private void tick(ServerLevel level, int mask) {
        if (itemSearchMask != mask && hatch.kind().resource() == ResourceType.ITEM) {
            if (itemSearches != null) {
                for (var face : FACES) {
                    if (!enabled(hatch, face)) {
                        itemSearches[face.get3DDataValue()] = null;
                    }
                }
            }
            itemSearchMask = mask;
        }
        if (mask == 0 || active || hatch.owner().isRemoved() || RecipeLifecyclePublisher.isDispatching() || hatch.resourceTransactionInProgress()) {
            return;
        }
        boolean energy = hatch.kind().resource() == ResourceType.ENERGY;
        active = true;
        try {
            if (hatch.kind().resource() == ResourceType.ITEM) {
                tickItems(level, hatch, mask);
                return;
            }
            int first = nextFace;
            for (int n = 0; n < FACES.length; n++) {
                int index = (first + n) % FACES.length;
                var face = FACES[index];
                if ((mask & (1 << index)) == 0) {
                    continue;
                }
                if (energy && energyAvailable(hatch).isZero()) {
                    break;
                }
                var neighbor = hatch.owner().getBlockPos().relative(face);
                if (!level.hasChunkAt(neighbor)) {
                    continue;
                }
                nextFace = (index + 1) % FACES.length;
                if (energy) {
                    transferEnergy(level, hatch, neighbor, face);
                    continue;
                }
                if (cursors == null) {
                    cursors = new long[FACES.length];
                }
                cursors[index] = switch (hatch.kind()) {
                    case FLUID_INPUT, FLUID_OUTPUT -> transferFluid(level, hatch, neighbor, face, cursors[index]);
                    case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> ChemicalPlatform.transferAdjacent(level, hatch, neighbor, face, cursors[index]);
                    default -> throw new IllegalStateException("Unexpected tank port kind");
                };
                return;
            }
            if (energy) {
                nextFace = (first + 1) % FACES.length;
            }
        } finally {
            active = false;
            if (detachPending) {
                detach();
            }
        }
    }

    private static EnergyAmount energyAvailable(ResourceHatchComponent hatch) {
        return hatch.kind().isInput() ? hatch.energy().receivableAmount() : hatch.energy()
                .extractableAmount();
    }

    private static void transferEnergy(ServerLevel level, ResourceHatchComponent hatch, BlockPos neighbor, Direction face) {
        var peer = ExternalEnergyProtocols.find(level, neighbor, face.getOpposite());
        boolean input = hatch.kind().isInput();
        if (peer == null || !(input ? peer.canExtract() : peer.canReceive())) {
            return;
        }
        EnergyAmount maximum = energyAvailable(hatch);
        if (maximum.isZero() || hatch.owner().isRemoved() || !enabled(hatch, face)) {
            return;
        }
        try (var lease = hatch.energyStorage().acquire(hatch.resourceRevision())) {
            EnergyAmount moved = input ? peer.extractEnergyAmount(maximum, false) : peer.receiveEnergyAmount(maximum, false);
            if (moved.compareTo(maximum) > 0 || !moved.isZero() && !(input ? lease.receiveExternalExact(moved) : lease.extractExternalExact(moved))) {
                throw new IllegalStateException("Invalid adjacent energy transfer");
            }
            lease.resolve(true);
            lease.publish();
        }
    }

    private void tickItems(ServerLevel level, ResourceHatchComponent hatch, int mask) {
        long now = level.getGameTime();
        if (now == lastItemTick) {
            return;
        }
        lastItemTick = now;
        if (itemSearches == null) {
            itemSearches = new ItemSlotSearch[FACES.length];
        }
        if (itemTransferAvailable) {
            itemTransferAvailable = false;
            int peers = 0;
            for (var search : itemSearches) {
                if (search != null && search.hasPeer) {
                    peers++;
                }
            }
            if (peers > 1) {
                // Include cooling neighbors when competing for new receiving space or stock.
                for (var search : itemSearches) {
                    if (search != null && search.hasPeer && !search.started) {
                        search.restocked = true;
                    }
                }
            }
        }
        int due = mask;
        for (var face : FACES) {
            int index = face.get3DDataValue();
            if ((due & (1 << index)) != 0) {
                var search = itemSearches[index];
                if (search == null) {
                    itemSearches[index] = new ItemSlotSearch();
                } else if (!search.started && now < search.lastFinishTick + (search.restocked ? MIN_ITEM_DELAY : search.delay)) {
                    due &= ~(1 << index);
                }
            }
        }
        int remaining = ITEM_WORK;
        int unfinished = 0;
        while (remaining > 0 && (due | unfinished) != 0) {
            if (due == 0) {
                // Redistribute capacity left by absent neighbors and early finishes.
                due = unfinished;
                unfinished = 0;
            }
            int index = firstItemFace(due);
            var face = FACES[index];
            var search = itemSearches[index];
            int allowance = remaining / Integer.bitCount(due);
            due &= ~(1 << index);
            var neighbor = hatch.owner().getBlockPos().relative(face);
            var peer = neighborItems(level, hatch, neighbor, face);
            search.hasPeer = peer != null;
            if (peer == null) {
                search.finish(now);
                continue;
            }
            boolean input = hatch.kind().isInput();
            var source = input ? peer : hatch.itemCapability();
            var target = input ? hatch.itemCapability() : peer;
            int liveSources = source.getSlots();
            int liveTargets = input ? hatch.inventory().writableSlots() : target.getSlots();
            search.resume(liveSources, liveTargets);
            boolean firstStep = true;
            boolean stop = false;
            while (!search.finished() && allowance > 0) {
                remaining--;
                allowance--;
                if (firstStep && (liveSources > search.sources || liveTargets > search.targets)) {
                    search.probeReopenedSlots(source, liveSources, liveTargets);
                } else if (search.small) {
                    search.directPair(source);
                } else if (firstStep) {
                    search.probe(source);
                } else if (search.tryLast) {
                    search.tryLast = false;
                    search.from = search.lastSource;
                    search.to = search.lastTarget;
                    search.offered = offer(source, search.from);
                } else {
                    search.indexedPair(source, target, input);
                }
                firstStep = false;
                if (!search.offered.isEmpty()) {
                    var result = moveItems(level, hatch, neighbor, face, peer, target, search.from, search.to, search.offered);
                    if (result == ItemMove.MOVED) {
                        search.roundMoved = true;
                        search.lastMovedTick = now;
                        nextFace = (index + 1) % FACES.length;
                        search.lastSource = search.from;
                        search.lastTarget = search.to;
                    }
                    search.advanceCandidate(result);
                    search.offered = ItemStack.EMPTY;
                    if (result == ItemMove.STOP_FACE) {
                        stop = true;
                        break;
                    }
                    if (result != ItemMove.REJECTED && !search.finished() && allowance > 0) {
                        // A real insert/extract may replace or invalidate the neighboring capability.
                        peer = neighborItems(level, hatch, neighbor, face);
                        if (peer == null) {
                            search.hasPeer = false;
                            stop = true;
                            break;
                        }
                        source = input ? peer : hatch.itemCapability();
                        target = input ? hatch.itemCapability() : peer;
                        search.resume(source.getSlots(), input ? hatch.inventory().writableSlots() : target.getSlots());
                    }
                }
            }
            if (stop || search.finished()) {
                search.finish(now);
            } else {
                unfinished |= 1 << index;
            }
        }
    }

    // A slower side gets first claim on a newly available slot when its own scan is
    // due.
    private int firstItemFace(int due) {
        int first = -1;
        for (int n = 0; n < FACES.length; n++) {
            int index = (nextFace + n) % FACES.length;
            if ((due & (1 << index)) != 0 && (first < 0 || itemSearches[index].lastMovedTick < itemSearches[first].lastMovedTick)) {
                first = index;
            }
        }
        return first;
    }

    private static @Nullable IItemHandler neighborItems(ServerLevel level, ResourceHatchComponent hatch, BlockPos neighbor, Direction face) {
        if (hatch.owner().isRemoved() || !enabled(hatch, face) || !level.hasChunkAt(neighbor)) {
            return null;
        }
        var peer = level.getCapability(Capabilities.ItemHandler.BLOCK, neighbor, face.getOpposite());
        return peer == hatch.itemCapability() ? null : peer;
    }

    private static ItemStack offer(IItemHandler source, int slot) {
        return slot < source.getSlots() ? source.extractItem(slot, 64, true) : ItemStack.EMPTY;
    }

    /**
     * Indices are hints. Slot counts bound this round; each operation checks the
     * live handler.
     */
    private static final class ItemSlotSearch {

        private static final int MAX_REOPENED_RANGES = 16;
        // Some external slots accept only particular stack counts.
        private static final Hash.Strategy<ItemStack> EXACT_STACK = new Hash.Strategy<>() {

            @Override
            public int hashCode(ItemStack stack) {
                return stack == null ? 0 : 31 * ItemStack.hashItemAndComponents(stack) + stack.getCount();
            }

            @Override
            public boolean equals(ItemStack first, ItemStack second) {
                return first == second || first != null && second != null && ItemStack.matches(first, second);
            }
        };
        private int delay = MAX_ITEM_DELAY;
        private long lastFinishTick = Long.MIN_VALUE, lastMovedTick = Long.MIN_VALUE;
        private boolean restocked;
        private boolean roundMoved;
        private int smallSourceStart, smallTargetStart;
        private boolean hasPeer;
        private int sources, targets, sourceSlot, targetSlot;
        private boolean started, small;
        private int probeSource, probeTarget, lastSource = -1, lastTarget;
        private Long2LongLinkedOpenHashMap reopenedPairs;
        private boolean tryLast;
        private int from, to;
        private ItemStack offered = ItemStack.EMPTY;
        private int firstTarget, collected;
        private final IntArrayList empty = new IntArrayList();
        private final Object2ObjectOpenCustomHashMap<ItemStack, MatchingSlots> destinations = new Object2ObjectOpenCustomHashMap<>(
                ItemStackLinkedSet.TYPE_AND_TAG);
        private final Object2IntOpenCustomHashMap<ItemStack> rejected = new Object2IntOpenCustomHashMap<>(EXACT_STACK);
        private final ArrayDeque<SourceCandidates> pending = new ArrayDeque<>();
        private SourceCandidates current;
        private int candidateIndex, candidateCount;
        private boolean indexedAttempt;

        private void resume(int liveSources, int liveTargets) {
            if (!started) {
                start(liveSources, liveTargets);
                return;
            }
            // Keep the indexed scan finite. Reopened slots get a live capability probe on
            // this visit.
            sources = Math.min(sources, liveSources);
            if (liveTargets >= targets) {
                return;
            }
            targets = liveTargets;
            if (small) {
                if (targetSlot >= targets) {
                    targetSlot = 0;
                }
                return;
            }
            if (firstTarget >= targets || (long) firstTarget + collected > targets) {
                // The scan passed the new end. Re-read the surviving window with its current
                // contents.
                if (firstTarget >= targets) {
                    firstTarget = 0;
                }
                clearWindow();
            }
        }

        private void start(int sources, int targets) {
            this.sources = sources;
            this.targets = targets;
            small = sources <= SMALL_INVENTORY_SLOTS && targets <= SMALL_INVENTORY_SLOTS;
            if (small && sources > 0) {
                smallSourceStart = (lastSource + 1) % sources;
            }
            if (small && targets > 0) {
                smallTargetStart = lastSource < 0 ? 0 : (lastTarget + 1) % targets;
            }
            started = true;
            tryLast = lastSource >= 0 && lastSource < sources && lastTarget < targets;
        }

        private boolean finished() {
            return sources <= 0 || targets <= 0 || (small ? sourceSlot >= sources : firstTarget >= targets);
        }

        private void finish(long now) {
            delay = roundMoved ? Math.max(MIN_ITEM_DELAY, delay - ITEM_DELAY_STEP) : Math
                    .min(MAX_ITEM_DELAY, delay + ITEM_DELAY_STEP);
            lastFinishTick = now;
            restocked = false;
            roundMoved = false;
            started = false;
            firstTarget = 0;
            targetSlot = 0;
            clearWindow();
        }

        private void directPair(IItemHandler source) {
            from = (smallSourceStart + sourceSlot) % sources;
            to = (smallTargetStart + targetSlot) % targets;
            offered = offer(source, from);
            if (offered.isEmpty() || ++targetSlot >= targets) {
                sourceSlot++;
                targetSlot = 0;
            }
        }

        private void probeReopenedSlots(IItemHandler source, int liveSources, int liveTargets) {
            boolean sourceGrew = liveSources > sources;
            int firstSource = sourceGrew ? sources : 0;
            int firstDestination = sourceGrew ? 0 : targets;
            int destinationsPerSource = liveTargets - firstDestination;
            long pairs = (long) (liveSources - firstSource) * destinationsPerSource;
            if (pairs == 1) {
                from = firstSource;
                to = firstDestination;
                offered = offer(source, from);
                return;
            }

            // Only the external side resizes. Key its tail by both ends so a narrower
            // visit or a new scan round cannot rewind a wider range's pending pair.
            int tailStart = sourceGrew ? firstSource : firstDestination;
            int tailEnd = sourceGrew ? liveSources : liveTargets;
            long range = (long) tailStart << 32 | tailEnd;
            if (reopenedPairs == null) {
                reopenedPairs = new Long2LongLinkedOpenHashMap(2);
            }
            long pair = reopenedPairs.get(range) % pairs;
            if (reopenedPairs.size() == MAX_REOPENED_RANGES && !reopenedPairs.containsKey(range)) {
                reopenedPairs.removeFirstLong();
                // Under sustained cache churn, still give every visible pair a chance.
                pair = ThreadLocalRandom.current().nextLong(pairs);
            }
            int destinationOffset = (int) (pair % destinationsPerSource);
            int sourceOffset = (int) (pair / destinationsPerSource);
            // The outermost neighbor slot is the first to disappear on a shrink.
            from = sourceGrew ? liveSources - 1 - sourceOffset : sourceOffset;
            to = sourceGrew ? destinationOffset : liveTargets - 1 - destinationOffset;
            offered = offer(source, from);
            long next = pair + (offered.isEmpty() ? destinationsPerSource - destinationOffset : 1);
            reopenedPairs.putAndMoveToLast(range, next % pairs);
        }

        private void probe(IItemHandler source) {
            if (probeSource >= sources) {
                probeSource = 0;
            }
            if (probeTarget >= targets) {
                advanceProbeSource();
            }
            from = probeSource;
            to = probeTarget;
            offered = offer(source, from);
            if (offered.isEmpty() || ++probeTarget >= targets) {
                advanceProbeSource();
            }
        }

        private void advanceProbeSource() {
            probeSource = (probeSource + 1) % sources;
            probeTarget = 0;
        }

        private void indexedPair(IItemHandler source, IItemHandler target, boolean local) {
            int window = Math.min(targets - firstTarget, MachineConfig.MAX_ITEM_BUS_SLOTS);
            if (collected < window) {
                collect(target, firstTarget + collected++, local);
                return;
            }
            if (sourceSlot >= sources && pending.isEmpty() || empty.isEmpty() && destinations.isEmpty()) {
                firstTarget += window;
                clearWindow();
                return;
            }
            // Give each source one candidate before revisiting its remaining candidates.
            // Bound retained cursors when an external inventory exposes more than 1024
            // slots.
            if (sourceSlot < sources && pending.size() < MachineConfig.MAX_ITEM_BUS_SLOTS) {
                current = null;
                from = sourceSlot++;
            } else {
                current = pending.removeFirst();
                from = current.slot;
            }
            offered = from < sources ? offer(source, from) : ItemStack.EMPTY;
            if (offered.isEmpty() || current != null && !ItemStack.isSameItemSameComponents(current.key, offered)) {
                offered = ItemStack.EMPTY;
                return;
            }
            candidateIndex = rejected.getInt(offered);
            if (current != null) {
                candidateIndex = Math.max(candidateIndex, current.nextCandidate);
            }
            var matches = destinations.get(offered);
            int partial = matches == null ? 0 : matches.partial.size();
            int expanded = matches == null ? 0 : matches.expanded.size();
            candidateCount = partial + expanded + empty.size();
            if (candidateIndex < partial) {
                to = matches.partial.getInt(candidateIndex);
            } else if (candidateIndex < partial + expanded) {
                to = matches.expanded.getInt(candidateIndex - partial);
            } else if (candidateIndex < candidateCount) {
                to = empty.getInt(candidateIndex - partial - expanded);
            } else {
                offered = ItemStack.EMPTY;
                return;
            }
            indexedAttempt = true;
        }

        private void advanceCandidate(ItemMove result) {
            if (!indexedAttempt) {
                return;
            }
            indexedAttempt = false;
            // Later source slots can share a bin or top up a partially filled destination.
            // Skip rejected prefixes, but retain the first successful candidate for the
            // next source.
            if (result == ItemMove.REJECTED) {
                int prefix = rejected.getInt(offered);
                if (candidateIndex == prefix && (prefix > 0 || rejected.size() < MachineConfig.MAX_ITEM_BUS_SLOTS)) {
                    rejected.put(prefix > 0 ? offered : offered.copy(), prefix + 1);
                }
            }
            if (candidateIndex + 1 < candidateCount) {
                if (current == null) {
                    current = new SourceCandidates(from, offered.copyWithCount(1));
                }
                current.nextCandidate = candidateIndex + 1;
                pending.addLast(current);
            }
        }

        private void clearWindow() {
            collected = 0;
            sourceSlot = 0;
            pending.clear();
            current = null;
            empty.clear();
            destinations.clear();
            rejected.clear();
        }

        private void collect(IItemHandler target, int slot, boolean local) {
            if (slot >= target.getSlots()) {
                return;
            }
            var contents = target.getStackInSlot(slot);
            if (contents.isEmpty()) {
                empty.add(slot);
                return;
            }
            int count = contents.getCount();
            if (count >= target.getSlotLimit(slot)) {
                return;
            }
            boolean nativeSpace = count < contents.getMaxStackSize();
            if (!nativeSpace && local) {
                return;
            }
            var slots = destinations.get(contents);
            if (slots == null) {
                slots = new MatchingSlots();
                destinations.put(contents.copyWithCount(1), slots);
            }
            (nativeSpace ? slots.partial : slots.expanded).add(slot);
        }
    }

    private static final class SourceCandidates {

        private final int slot;
        private final ItemStack key;
        private int nextCandidate;

        private SourceCandidates(int slot, ItemStack key) {
            this.slot = slot;
            this.key = key;
        }
    }

    private static final class MatchingSlots {

        private final IntArrayList partial = new IntArrayList();
        private final IntArrayList expanded = new IntArrayList();
    }

    private enum ItemMove {
        MOVED,
        REJECTED,
        UNAVAILABLE,
        STOP_FACE
    }

    private static ItemMove moveItems(ServerLevel level, ResourceHatchComponent hatch, BlockPos neighbor, Direction face, IItemHandler peer, IItemHandler target, int from, int to, ItemStack offered) {
        if (to >= target.getSlots()) {
            return ItemMove.UNAVAILABLE;
        }
        long revision = hatch.resourceRevision();
        int count = offered.getCount() - target.insertItem(to, offered.copy(), true).getCount();
        if (count == 0) {
            return ItemMove.REJECTED;
        }
        if (count < 0 || count > offered.getCount() || hatch.owner().isRemoved() || !enabled(hatch, face) || revision != hatch.resourceRevision()) {
            return ItemMove.UNAVAILABLE;
        }
        boolean input = hatch.kind().isInput();
        if ((input ? from : to) >= peer.getSlots()) {
            return ItemMove.UNAVAILABLE;
        }
        int localSlot = input ? to : from;
        var before = hatch.inventory().getStackInSlot(localSlot);
        try (var lease = hatch.items().acquire(revision)) {
            if (input) {
                var received = peer.extractItem(from, count, false);
                if (received.isEmpty()) {
                    return ItemMove.UNAVAILABLE;
                }
                if (received.getCount() > count || !ItemStack.isSameItemSameComponents(received, offered)) {
                    // A changing external source can return a different stack after simulation.
                    lease.resolve(false);
                    var remaining = from < peer.getSlots() ? peer.insertItem(from, received, false) : received;
                    if (!remaining.isEmpty()) {
                        Containers.dropItemStack(level, neighbor.getX(), neighbor.getY(), neighbor.getZ(), remaining);
                    }
                    return ItemMove.STOP_FACE;
                }
                lease.replaceSlot(localSlot, received.copyWithCount(before.getCount() + received.getCount()));
            } else {
                var remainder = peer.insertItem(to, offered.copyWithCount(count), false);
                int moved = count - remainder.getCount();
                if (moved < 0 || moved > count || !remainder.isEmpty() && !ItemStack.isSameItemSameComponents(offered, remainder)) {
                    throw new IllegalStateException("Invalid adjacent item insertion");
                }
                if (moved == 0) {
                    return ItemMove.UNAVAILABLE;
                }
                lease.replaceSlot(localSlot, before.copyWithCount(before.getCount() - moved));
            }
            lease.resolve(true);
            lease.publish();
        }
        return ItemMove.MOVED;
    }

    private static long transferFluid(ServerLevel level, ResourceHatchComponent hatch, BlockPos neighbor, Direction face, long cursor) {
        var peer = level.getCapability(Capabilities.FluidHandler.BLOCK, neighbor, face.getOpposite());
        if (peer == null || peer == hatch.fluids()) {
            return cursor;
        }
        boolean input = hatch.kind().isInput();
        var local = hatch.fluidTank();
        var stored = local.getFluid();
        FluidStack offered;
        if (input) {
            int tanks = peer.getTanks();
            if (tanks <= 0 || local.getSpace() == 0) {
                return cursor;
            }
            int index = (int) (cursor % tanks);
            cursor = (index + 1L) % tanks;
            var candidate = peer.getFluidInTank(index);
            int accepted = hatch.fluids().fill(candidate, FluidAction.SIMULATE);
            offered = candidate.copyWithAmount(Math.min(FLUID_PER_VISIT, accepted));
        } else {
            offered = stored.copyWithAmount(Math.min(FLUID_PER_VISIT, stored.getAmount()));
        }
        if (offered.isEmpty() || hatch.owner().isRemoved() || !enabled(hatch, face)) {
            return cursor;
        }
        try (var lease = hatch.fluids().acquire(hatch.resourceRevision(), 0)) {
            if (input) {
                var moved = peer.drain(offered, FluidAction.EXECUTE);
                if (!moved.isEmpty() && (moved.getAmount() > offered.getAmount() || !FluidStack.isSameFluidSameComponents(moved, offered) || !lease.fillExact(moved))) {
                    throw new IllegalStateException("Invalid adjacent fluid extraction");
                }
            } else {
                int moved = peer.fill(offered.copy(), FluidAction.EXECUTE);
                if (moved < 0 || moved > offered.getAmount() || moved > 0 && !lease.drainExact(offered.copyWithAmount(moved))) {
                    throw new IllegalStateException("Invalid adjacent fluid insertion");
                }
            }
            lease.resolve(true);
            lease.publish();
        }
        return cursor;
    }
}
