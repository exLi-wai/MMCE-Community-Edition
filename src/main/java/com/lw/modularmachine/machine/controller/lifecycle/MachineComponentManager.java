package com.lw.modularmachine.machine.controller.lifecycle;

import com.lw.modularmachine.api.controller.VerificationState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Internal per-BE assembly. Only lifecycle transitions walk components. During
 * production each stage reads its own slot in O(1), in coordinator order.
 */
public final class MachineComponentManager {

    public enum Stage {
        RUN,
        SEARCH,
        THREADS,
        APPEARANCE
    }

    private final List<MachineComponent> components;
    private final TickSubscription[] slots = new TickSubscription[Stage.values().length];
    private final MachineComponent[] owners = new MachineComponent[slots.length];
    private VerificationState structure;
    private long proof = Long.MIN_VALUE;
    private int attached;
    private int initialized;
    private boolean loaded;
    private boolean loading;
    private boolean destroyed;
    private boolean unloading;

    public MachineComponentManager(MachineComponent... assembly) {
        var ordered = new ArrayList<MachineComponent>();
        for (var component : assembly) {
            Objects.requireNonNull(component);
            if (ordered.stream().noneMatch(existing -> existing == component)) {
                ordered.add(component);
            }
        }
        components = List.copyOf(ordered);
    }

    public boolean loaded() {
        return loaded;
    }

    public void load() {
        if (loaded || loading || unloading || destroyed) {
            return;
        }
        loading = true;
        try {
            while (attached < components.size()) {
                components.get(attached++).onAttached();
                if (attached == 0) {
                    return;
                }
            }
            loaded = true;
            while (loaded && initialized < components.size()) {
                components.get(initialized++).onMachineLoad(this);
            }
        } catch (RuntimeException | Error failure) {
            release(failure);
            throw failure;
        } finally {
            loading = false;
        }
    }

    /** Each stage has a single coordinator. Duplicate acquisition is idempotent. */
    public TickSubscription subscription(MachineComponent owner, Stage stage) {
        if (!loaded || components.stream().noneMatch(component -> component == owner)) {
            throw new IllegalStateException("Tick subscription outside machine lifetime");
        }
        int index = stage.ordinal();
        if (owners[index] == null) {
            owners[index] = owner;
            slots[index] = new TickSubscription();
        } else if (owners[index] != owner) {
            throw new IllegalStateException("Machine stage already owned: " + stage);
        }
        return slots[index];
    }

    public void restored() {
        if (loaded) {
            for (var slot : slots) {
                if (slot != null) {
                    slot.unsubscribe();
                }
            }
            resetProof();
            dispatch(MachineComponent::onMachineRestored);
        }
    }

    public void invalidateContext() {
        resetProof();
        if (!unloading) {
            for (var component : components) {
                component.onContextInvalidated();
            }
        }
    }

    private void resetProof() {
        structure = null;
        proof = Long.MIN_VALUE;
    }

    public void observeStructure(VerificationState state, long revision) {
        if (!loaded || state == structure && (state != VerificationState.CONFIRMED || proof == revision)) {
            return;
        }
        structure = state;
        proof = revision;
        switch (state) {
            case PENDING -> dispatch(MachineComponent::onStructurePending);
            case CONFIRMED -> dispatch(MachineComponent::onStructureFormed);
            case INVALID -> dispatch(MachineComponent::onStructureInvalidated);
        }
    }

    public void reload() {
        dispatch(MachineComponent::onMachineReload);
    }

    private void dispatch(Consumer<MachineComponent> action) {
        for (int index = 0; loaded && index < initialized; index++) {
            action.accept(components.get(index));
        }
    }

    public void destroy() {
        if (!destroyed) {
            destroyed = true;
            unload();
        }
    }

    public void unload() {
        if (unloading || attached == 0) {
            return;
        }
        var failure = release(null);
        if (failure instanceof Error error) {
            throw error;
        }
        if (failure instanceof RuntimeException exception) {
            throw exception;
        }
    }

    private Throwable release(Throwable failure) {
        loaded = false;
        unloading = true;
        resetProof();
        for (var slot : slots) {
            if (slot != null) {
                slot.close();
            }
        }
        try {
            if (destroyed) {
                failure = unwind(initialized, MachineComponent::onMachineDestroyed, failure);
            }
            failure = unwind(initialized, MachineComponent::onMachineUnload, failure);
            return unwind(attached, MachineComponent::onDetached, failure);
        } finally {
            initialized = 0;
            attached = 0;
            Arrays.fill(slots, null);
            Arrays.fill(owners, null);
            unloading = false;
        }
    }

    private Throwable unwind(int count, Consumer<MachineComponent> action, Throwable failure) {
        for (int index = count - 1; index >= 0; index--) {
            try {
                action.accept(components.get(index));
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) {
                    failure = cleanup;
                } else if (failure != cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
        }
        return failure;
    }
}
