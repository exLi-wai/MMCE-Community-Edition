package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ResultCode;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** One main-thread owner per open menu. Only the server creates the physical plan and edit bindings. */
public final class MenuModuleSession {

    public static final int SYNC_BYTES_PER_TICK = 32 * 1024;
    private static final int MAX_REQUESTS_PER_TICK = 32;
    private static final int HEADER_ALLOWANCE = 64;
    private final MenuOpenData open;
    private final List<MenuModule<?, ?>> modules;
    private final MenuModule.Snapshot<?>[] sent;
    private final ModuleActionRequest[] previousRequests;
    private final ModuleActionResult[] results;
    private long sequence;
    private long budgetTick = Long.MIN_VALUE;
    private int remaining;
    private int requests;
    private int cursor;

    public MenuModuleSession(int containerId, long generation, List<MenuModule<?, ?>> modules, SlotPlan slots) {
        if (modules.size() > ModuleDescriptor.MAX_MODULES) {
            throw new IllegalArgumentException("Too many menu modules");
        }
        this.modules = List.copyOf(modules);
        open = new MenuOpenData(containerId, UUID.randomUUID(), generation,
                this.modules.stream().map(MenuModule::descriptor).toList(), slots);
        sent = new MenuModule.Snapshot<?>[modules.size()];
        previousRequests = new ModuleActionRequest[modules.size()];
        results = new ModuleActionResult[modules.size()];
    }

    public MenuOpenData open() {
        return open;
    }

    private void beginTick(long tick) {
        if (tick > budgetTick) {
            budgetTick = tick;
            remaining = SYNC_BYTES_PER_TICK;
            requests = MAX_REQUESTS_PER_TICK;
        }
    }

    private boolean reserveRequest(long tick) {
        beginTick(tick);
        if (requests <= 0 || remaining < HEADER_ALLOWANCE) {
            return false;
        }
        requests--;
        remaining -= HEADER_ALLOWANCE;
        return true;
    }

    /** A session-wide high-water mark also rejects replays after a per-module receipt is replaced. */
    public ModuleActionResult apply(ModuleActionRequest request, long tick) {
        if (!open.matches(request)) {
            return result(request, ResultCode.STALE, 0);
        }
        if (!reserveRequest(tick)) {
            return null;
        }
        int index = request.moduleIndex();
        var module = modules.get(index);
        var previous = results[index];
        if (request.sequence() <= sequence) {
            var original = previousRequests[index];
            if (previous != null && previous.sequence() == request.sequence() && original.actionId() == request.actionId() && original.expectedRevision() == request.expectedRevision() && Arrays.equals(original.payload(), request.payload())) {
                sent[index] = null;
                return previous;
            }
            return result(request, ResultCode.STALE, module.snapshot().revision());
        }
        sequence = request.sequence();
        ResultCode code;
        if (!module.mayEdit()) {
            code = ResultCode.REJECTED;
        } else if (module.snapshot().revision() != request.expectedRevision()) {
            code = ResultCode.CONFLICT;
        } else {
            boolean accepted = module.apply(request.actionId(), request.expectedRevision(), request.payload());
            code = accepted ? ResultCode.OK : ResultCode.REJECTED;
        }
        sent[index] = null;
        previousRequests[index] = request;
        results[index] = result(request, code, module.snapshot().revision());
        return results[index];
    }

    private static ModuleActionResult result(ModuleActionRequest request, ResultCode code, long revision) {
        return new ModuleActionResult(request.containerId(), request.session(), request.generation(), request.moduleIndex(),
                request.sequence(), code, revision, new byte[0]);
    }

    public boolean resync(ModuleResyncRequest request, long tick) {
        if (!open.matches(request) || !reserveRequest(tick)) {
            return false;
        }
        sent[request.moduleIndex()] = null;
        return true;
    }

    /** A deferred snapshot is recaptured first on the next tick, including permission changes. */
    public void broadcast(long tick, Consumer<ModuleStateUpdate> send) {
        beginTick(tick);
        for (int visited = 0; visited < modules.size(); visited++) {
            if (remaining < HEADER_ALLOWANCE || !publish(modules.get(cursor), send)) {
                return;
            }
            cursor = (cursor + 1) % modules.size();
        }
    }

    private <S extends UiBindingSource> boolean publish(MenuModule<S, ?> module, Consumer<ModuleStateUpdate> send) {
        int index = module.descriptor().moduleIndex();
        var snapshot = module.snapshot();
        if (snapshot.equals(sent[index])) {
            return true;
        }
        var previous = sent[index];
        byte[] bytes;
        boolean full = true;
        if (previous != null && snapshot.value() instanceof MenuModule.DeltaState delta && delta.canUpdateFrom(previous.value())) {
            bytes = ModuleCodecRegistry.encodeDelta(delta, previous.revision());
            full = false;
        } else {
            bytes = module.encode(snapshot);
        }
        if (bytes.length + HEADER_ALLOWANCE > remaining) {
            return false;
        }
        remaining -= bytes.length + HEADER_ALLOWANCE;
        send.accept(new ModuleStateUpdate(open.containerId(), open.session(), open.generation(), index, snapshot.revision(), full, bytes));
        sent[index] = snapshot;
        return true;
    }
}
