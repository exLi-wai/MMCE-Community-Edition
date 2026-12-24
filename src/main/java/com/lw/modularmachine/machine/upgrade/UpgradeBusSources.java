package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Internal, per-owner discovery and passive proof of the installed bus
 * contexts. Only refresh and discovery may rebuild a bus. Runtime costs and
 * callbacks continue to read the live buses, independently of static start
 * eligibility.
 */
public final class UpgradeBusSources {

    private static final int DISCOVERY_INTERVAL = 20;
    private static final UpgradeBusParts EMPTY = new UpgradeBusParts(List.of(), Set.of());
    private static final UpgradeRestrictions.Result NO_CONFLICT = UpgradeRestrictions.evaluate(List.of());
    private final UpgradeBusOwner owner;
    private StructureService.Registration registration;
    private StructureRoles roles;
    private UpgradeBusParts parts = EMPTY;
    private long discoveryTick = Long.MIN_VALUE;
    private long discoveryRevision = -1;
    private Proof proof;
    private boolean refreshing;

    /** A missing effect blocks new starts, even if the rules were captured. */
    public record Evaluation(boolean hasBus, UpgradeRestrictions.Result restrictions, UpgradeSnapshot effects) {

        private static final Evaluation UNAVAILABLE = new Evaluation(false, NO_CONFLICT, null);
    }

    private record Proof(long epoch, ResourceLocation machine, List<Part> parts) {

        boolean matches(ServerLevel server, UpgradeBusOwner owner) {
            for (var part : parts) {
                if (!part.matches(server, owner)) {
                    return false;
                }
            }

            return true;
        }
    }

    private record Part(
                        BlockPos position,
                        BlockState state,
                        UpgradeBusBlockEntity bus,
                        long binding,
                        UpgradeBusContext context) {

        boolean matches(ServerLevel server, UpgradeBusOwner owner) {
            if (!server.hasChunkAt(position) || server.getBlockState(position) != state) {
                return false;
            }
            if (!(state.getBlock() instanceof UpgradeBusBlock)) {
                return true;
            }
            if (server.getBlockEntity(position) != bus) {
                return false;
            }

            return bus == null || bus.ownerBindingRevision(owner) == binding && bus.staticSource(owner) == context;
        }
    }

    public UpgradeBusSources(UpgradeBusOwner owner) {
        this.owner = owner;
    }

    public void clear() {
        UpgradeNotificationPublisher.forget(owner);
        registration = null;
        roles = null;
        parts = EMPTY;
        discoveryTick = Long.MIN_VALUE;
        discoveryRevision = -1;
        changed();
    }

    public void changed() {
        proof = null;
    }

    /**
     * Recheck bindings without dropping deferred structure notifications.
     */
    public void requestDiscovery() {
        discoveryTick = Long.MIN_VALUE;
    }

    public UpgradeBusParts parts() {
        var current = owner.structureRegistration();
        if (current != registration || current != null && current.roles() != roles) {
            registration = current;
            roles = current == null ? null : current.roles();
            parts = current == null ? EMPTY : UpgradeBusParts.compile(current);
            discoveryTick = Long.MIN_VALUE;
            discoveryRevision = -1;
            changed();
        }

        return parts;
    }

    public List<UpgradeBusBlockEntity> boundBuses(ServerLevel server) {
        if (!owner.canCommitStructure()) {
            return List.of();
        }
        var buses = new ArrayList<UpgradeBusBlockEntity>();
        for (var position : parts().positions()) {
            if (server.hasChunkAt(position) && server.getBlockState(position).getBlock() instanceof UpgradeBusBlock && server.getBlockEntity(position) instanceof UpgradeBusBlockEntity bus && bus.hasOwnerBinding(owner)) {
                buses.add(bus);
            }
        }

        return List.copyOf(buses);
    }

    /** Refresh hint only. A cached failure also waits for a change or discovery. */
    public boolean cached() {
        return proof != null && registration == owner.structureRegistration() && discoveryRevision == registration.verifier.revision() && registration.verifier.canCommit() && proof.epoch() == UpgradeCatalogService.snapshot().epoch() && proof.machine().equals(owner.machineId());
    }

    /**
     * Passive final fence, including physical identity and per-owner binding ABA.
     */
    public boolean current(ServerLevel server) {
        var expected = proof;

        return cached() && owner.canCommitStructure() && expected.matches(server, owner) && proof == expected && cached();
    }

    /**
     * The 20-tick fallback also checks alternatives, missing entities and missed
     * publications. It never re-collects an unchanged set of contexts.
     */
    public boolean refreshBindings(ServerLevel server) {
        if (refreshing || UpgradeLifecyclePublisher.isDispatching(owner)) {
            return false;
        }
        var current = owner.structureRegistration();
        if (current == null || !current.verifier.canCommit()) {
            requestDiscovery();
            changed();
            return false;
        }
        long now = server.getGameTime();
        long revision = current.verifier.revision();
        boolean due = registration != current || discoveryRevision != revision || discoveryTick == Long.MIN_VALUE || now < discoveryTick || now - discoveryTick >= DISCOVERY_INTERVAL;
        if (!due && cached()) {
            return true;
        }
        if (!owner.canCommitStructure()) {
            requestDiscovery();
            changed();
            return false;
        }
        if (!due) {
            return true;
        }
        var positions = parts().positions();
        if (discoveryRevision != revision) {
            changed();
            discoveryRevision = revision;
        }
        discoveryTick = now;
        refreshing = true;
        try {
            for (var position : positions) {
                if (server.hasChunkAt(position) && server.getBlockState(position).getBlock() instanceof UpgradeBusBlock && server.getBlockEntity(position) instanceof UpgradeBusBlockEntity bus) {
                    bus.bindOwner(owner);
                }
            }
            if (cached() && !proof.matches(server, owner)) {
                changed();
            }
        } finally {
            refreshing = false;
        }

        return registration == current && current == owner.structureRegistration() && revision == current.verifier.revision() && owner.canCommitStructure();
    }

    /** Called only after discovery when no proof remains for this context. */
    public Evaluation evaluate(ServerLevel server) {
        changed();
        var expected = registration;
        long revision = discoveryRevision;
        long definitions = UpgradeCatalogService.snapshot().epoch();
        var machineId = owner.machineId();
        refreshing = true;
        try {
            // Refresh all interpretations before reading any. An evaluator can replace
            // a handler or modify another bus, withdrawing an earlier publication.
            for (var position : parts.positions()) {
                if (server.hasChunkAt(position) && server.getBlockState(position).getBlock() instanceof UpgradeBusBlock && server.getBlockEntity(position) instanceof UpgradeBusBlockEntity bus) {
                    bus.refreshUpgradeDefinitions();
                }
            }
            var result = capture(server, definitions, machineId);
            if (expected == null || expected != registration || expected != owner.structureRegistration() || revision != expected.verifier.revision() || !current(server)) {
                changed();
                requestDiscovery();
                return Evaluation.UNAVAILABLE;
            }

            return result;
        } finally {
            refreshing = false;
        }
    }

    private Evaluation capture(ServerLevel server, long definitions, ResourceLocation machineId) {
        var captured = new ArrayList<Part>(parts.positions().size());
        var installed = new ArrayList<UpgradeRestrictions.Installed>();
        var catalogs = new ArrayList<UpgradeCatalog>();
        boolean complete = true;
        boolean hasBus = false;
        boolean rulesValid = true;
        for (var position : parts.positions()) {
            if (!server.hasChunkAt(position)) {
                return Evaluation.UNAVAILABLE;
            }
            var state = server.getBlockState(position);
            if (!(state.getBlock() instanceof UpgradeBusBlock)) {
                captured.add(new Part(position, state, null, 0, null));
                continue;
            }
            hasBus = true;
            var bus = server.getBlockEntity(position) instanceof UpgradeBusBlockEntity entity ? entity : null;
            var context = bus == null ? null : bus.staticSource(owner);
            long binding = bus == null ? 0 : bus.captureOwnerBindingRevision(owner);
            captured.add(new Part(position, state, bus, binding, context));
            if (context == null || !context.restrictionsCaptured() || binding == Long.MAX_VALUE) {
                rulesValid = false;
            } else {
                installed.addAll(context.restrictions());
                if (context.valid()) {
                    catalogs.add(context.catalog());
                } else {
                    complete = false;
                }
            }
        }
        proof = new Proof(definitions, machineId, List.copyOf(captured));
        var restrictions = NO_CONFLICT;
        try {
            if (rulesValid) {
                restrictions = UpgradeRestrictions.evaluate(installed);
                if (complete && restrictions.valid()) {
                    var composed = UpgradeCatalog.compose(catalogs);
                    return new Evaluation(hasBus, restrictions, composed);
                }
            }
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            // Cache the failed proof too. A scheduler visit must not retry identical
            // invalid rules or an overflowing effect composition on every tick.
        }

        return new Evaluation(hasBus, restrictions, null);
    }
}
