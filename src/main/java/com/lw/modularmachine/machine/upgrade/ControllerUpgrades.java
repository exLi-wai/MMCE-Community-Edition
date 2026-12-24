package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/** Ordinary-controller publication of the installed upgrade effects. */
public final class ControllerUpgrades implements MachineComponent {

    private enum State {
        UNKNOWN,
        UNAVAILABLE,
        CONFLICT,
        READY
    }

    private static final UpgradeRestrictions.Result NO_CONFLICT = UpgradeRestrictions.evaluate(List.of());
    private final UpgradeBusOwner owner;
    private final UpgradeBusSources sources;
    private State state = State.UNKNOWN;
    private UpgradeSnapshot snapshot = UpgradeSnapshot.identity(0);
    private UpgradeRestrictions.Result restrictions = NO_CONFLICT;

    public ControllerUpgrades(UpgradeBusOwner owner) {
        this.owner = owner;
        sources = new UpgradeBusSources(owner);
    }

    private ServerLevel server() {
        if (!(owner.getLevel() instanceof ServerLevel server)) {
            throw new IllegalStateException("Controller upgrades require a server level");
        }
        ServerThreadGuard.require(server, "Controller upgrades accessed");

        return server;
    }

    @Override
    public void onContextInvalidated() {
        invalidate();
    }

    @Override
    public void onStructurePending() {
        sources.requestDiscovery();
        withdraw();
    }

    @Override
    public void onStructureFormed() {
        sources.requestDiscovery();
    }

    @Override
    public void onStructureInvalidated() {
        invalidate();
    }

    @Override
    public void onMachineUnload() {
        invalidate();
    }

    public void invalidate() {
        sources.clear();
        state = State.UNKNOWN;
        restrictions = NO_CONFLICT;
    }

    /** Repeated menu and discovery publications of the same binding are cheap. */
    public boolean publishUpgradeBus(UpgradeBusBlockEntity bus) {
        server();
        if (!bus.isBoundTo(owner)) {
            return false;
        }
        if (!bus.publishedTo(owner)) {
            withdraw();
        }

        return true;
    }

    public void withdraw() {
        server();
        sources.changed();
        if (state == State.READY) {
            state = State.UNAVAILABLE;
            PatternProductionService.invalidate(owner);
            owner.wakeRecipeSearch();
        }
    }

    public boolean contains(BlockPos position) {
        server();

        return owner.canCommitStructure() && sources.parts().membership().contains(position);
    }

    public List<UpgradeBusBlockEntity> buses() {
        return sources.boundBuses(server());
    }

    public List<BlockPos> positions() {
        server();

        return sources.parts().positions();
    }

    public void refresh() {
        var server = server();
        if (UpgradeLifecyclePublisher.isDispatching(owner)) {
            return;
        }
        if (!sources.refreshBindings(server)) {
            if (state == State.READY) {
                withdraw();
            }
            return;
        }
        if (sources.cached()) {
            return;
        }
        var previous = state;
        var previousRestrictions = restrictions;
        state = State.UNKNOWN;
        var result = sources.evaluate(server);
        restrictions = result.restrictions();
        if (result.effects() != null && snapshot.revision() < Long.MAX_VALUE) {
            snapshot = result.effects().withRevision(snapshot.revision() + 1);
            state = State.READY;
        } else {
            state = restrictions.valid() ? State.UNAVAILABLE : State.CONFLICT;
        }
        if (previous == State.READY || state == State.READY) {
            PatternProductionService.invalidate(owner);
        }
        if (state == State.READY || state != previous || !restrictions.equals(previousRestrictions)) {
            owner.wakeRecipeSearch();
        }
    }

    public boolean current() {
        var server = server();

        return state == State.READY && sources.current(server);
    }

    public boolean current(UpgradeSnapshot expected) {
        return snapshot == expected && current();
    }

    public UpgradeSnapshot snapshot() {
        server();

        return snapshot;
    }

    public UpgradeRestrictions.Result restrictions() {
        server();

        return restrictions;
    }
}
