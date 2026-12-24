package com.lw.modularmachine.machine.network.pattern;

import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Internal server receipt authority. Terminal proof survives unloaded
 * providers; absence of a live CPU is unknown and never synthesizes a
 * cancellation.
 */
public final class PatternJobs extends SavedData {

    private static final String NAME = "mmcece_pattern_jobs";
    private static final int MAX_AVAILABILITY_CHANGES = 256;
    private static final Factory<PatternJobs> FACTORY = new Factory<>(PatternJobs::new, PatternJobs::load);
    private static Authority authority;
    private final Map<UUID, Job> jobs = new LinkedHashMap<>();
    private final Map<UUID, Boolean> availability = new LinkedHashMap<>();
    private final ArrayDeque<AvailabilityChange> availabilityChanges = new ArrayDeque<>();
    private long availabilityRevision;
    private CompoundTag unsupported;

    public record Location(ResourceLocation dimension, BlockPos position) {

        public Location {
            Objects.requireNonNull(dimension);
            position = Objects.requireNonNull(position).immutable();
        }
    }

    public record Job(UUID id, Location cpu, JobStatus status) {}

    private record AvailabilityChange(long revision, UUID job) {}

    @FunctionalInterface
    public interface Authority {

        boolean canStart(ServerLevel level, Job job);
    }

    private PatternJobs() {}

    public static void install(Authority value) {
        if (authority != null) {
            throw new IllegalStateException("Pattern order authority already installed");
        }
        authority = Objects.requireNonNull(value);
    }

    public static PatternJobs get(ServerLevel level) {
        ServerThreadGuard.require(level, "Pattern order state");

        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    public static boolean canStart(ServerLevel level, UUID job) {
        ServerThreadGuard.require(level, "Pattern order start");
        if (job == null) {
            return true;
        }
        var state = get(level);
        var entry = state.job(job);
        boolean available = entry != null && entry.status() == JobStatus.ACTIVE && authority != null && authority.canStart(level, entry);
        var current = state.job(job);
        if (current != null && current.status() == JobStatus.ACTIVE) {
            state.observeAvailability(job, available);
        }

        return available && current != null && current.status() == JobStatus.ACTIVE;
    }

    /** Called by the budgeted CPU tracker when it observes an order's live link. */
    public static void observeAvailability(MinecraftServer server, UUID id, boolean available) {
        var level = server.overworld();
        ServerThreadGuard.require(level, "Pattern order availability observation");
        var state = get(level);
        var entry = state.job(id);
        if (entry != null && entry.status() == JobStatus.ACTIVE) {
            state.observeAvailability(id, available);
        }
    }

    private void observeAvailability(UUID id, boolean available) {
        var previous = availability.put(id, available);
        if (previous != null && previous != available) {
            availabilityChanged(id);
        }
    }

    private void availabilityChanged(UUID id) {
        availabilityRevision = Math.incrementExact(availabilityRevision);
        availabilityChanges.addLast(new AvailabilityChange(availabilityRevision, id));
        if (availabilityChanges.size() > MAX_AVAILABILITY_CHANGES) {
            availabilityChanges.removeFirst();
        }
    }

    /**
     * Runtime checkpoint for budgeted CPU verification, independent of owner
     * subscriptions. Not persisted across server sessions.
     */
    public long availabilityRevision() {
        return availabilityRevision;
    }

    /** Local order fence for a source admitted by a budgeted canStart query. */
    public boolean observedAvailable(UUID id) {
        var entry = job(id);
        return entry != null && entry.status() == JobStatus.ACTIVE && Boolean.TRUE.equals(availability.get(id));
    }

    /**
     * Bounded payment fence, with no world or CPU queries and no traversal of the
     * competing orders. Missing history conservatively requires fresh validation.
     */
    public boolean availabilityUnchanged(long since, Set<UUID> relevant) {
        if (since < 0 || since > availabilityRevision) {
            return false;
        }
        if (relevant.isEmpty() || since == availabilityRevision) {
            return true;
        }
        if (since < availabilityRevision - availabilityChanges.size()) {
            return false;
        }
        var changes = availabilityChanges.descendingIterator();
        while (changes.hasNext()) {
            var change = changes.next();
            if (change.revision() <= since) {
                break;
            }
            if (relevant.contains(change.job())) {
                return false;
            }
        }

        return true;
    }

    public boolean valid() {
        return unsupported == null;
    }

    public Job job(UUID id) {
        return unsupported == null ? jobs.get(id) : null;
    }

    public List<Job> known() {
        return unsupported == null ? List.copyOf(jobs.values()) : List.of();
    }

    /** Preflight before the provider owns the CPU's already-extracted input. */
    public boolean accepts(UUID id, Location location) {
        var previous = job(id);

        return valid() && (previous == null || previous.status() == JobStatus.ACTIVE && previous.cpu().equals(location));
    }

    /** No callbacks: called immediately after local receipt resolve. */
    public void accepted(UUID id, Location location) {
        if (!accepts(id, location)) {
            throw new IllegalStateException("Invalid pattern order acceptance");
        }
        if (!jobs.containsKey(id)) {
            jobs.put(id, new Job(id, location, JobStatus.ACTIVE));
            availability.remove(id);
            availabilityChanged(id);
            setDirty();
        }
    }

    public void finish(UUID id, boolean success) {
        var previous = job(id);
        if (previous == null || previous.status() != JobStatus.ACTIVE) {
            return;
        }
        jobs.put(id, new Job(id, previous.cpu(), success ? JobStatus.COMPLETED : JobStatus.CANCELED));
        availability.remove(id);
        availabilityChanged(id);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (unsupported != null) {
            return unsupported.copy();
        }
        tag.putInt("schema", 1);
        var list = new ListTag();
        jobs.values().forEach(job -> {
            var entry = new CompoundTag();
            entry.putUUID("id", job.id());
            entry.putString("dimension", job.cpu().dimension().toString());
            entry.putLong("position", job.cpu().position().asLong());
            entry.putString("status", job.status().name());
            list.add(entry);
        });
        tag.put("jobs", list);

        return tag;
    }

    private static PatternJobs load(CompoundTag tag, HolderLookup.Provider registries) {
        var state = new PatternJobs();
        try {
            if (!tag.contains("schema", Tag.TAG_INT) || tag.getInt("schema") != 1 || !(tag.get("jobs") instanceof ListTag list) || !list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND) {
                throw new IllegalArgumentException("Unsupported pattern order state");
            }
            for (var element : (ListTag) tag.get("jobs")) {
                var entry = (CompoundTag) element;
                if (!entry.hasUUID("id") || !entry.contains("position", Tag.TAG_LONG) || !entry.contains("dimension", Tag.TAG_STRING) || !entry.contains("status", Tag.TAG_STRING)) {
                    throw new IllegalArgumentException("Incomplete pattern order");
                }
                var id = entry.getUUID("id");
                var location = new Location(
                        ResourceLocation.parse(entry.getString("dimension")),
                        BlockPos.of(entry.getLong("position")));
                if (state.jobs.put(id, new Job(id, location, JobStatus.valueOf(entry.getString("status")))) != null) {
                    throw new IllegalArgumentException("Duplicate pattern order");
                }
            }
        } catch (RuntimeException invalid) {
            state.jobs.clear();
            state.unsupported = tag.copy();
        }

        return state;
    }
}
