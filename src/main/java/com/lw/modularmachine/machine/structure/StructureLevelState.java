package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.structure.StructureService.Registration;
import com.lw.modularmachine.machine.structure.StructureService.StructureSubject;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Level-scoped registration indices and work queues; never shared between
 * server levels.
 */
final class StructureLevelState {

    final Long2ObjectMap<StructureAnchor> anchors = new Long2ObjectOpenHashMap<>();
    final Long2ObjectMap<Set<Registration>> sections = new Long2ObjectOpenHashMap<>();
    final Long2ObjectMap<Set<Registration>> chunks = new Long2ObjectOpenHashMap<>();
    final Long2ObjectMap<Set<StructureAnchor>> dynamicSections = new Long2ObjectOpenHashMap<>();
    final Long2ObjectMap<Set<StructureAnchor>> dynamicChunks = new Long2ObjectOpenHashMap<>();
    final ObjectLinkedOpenHashSet<StructureWork> queue = new ObjectLinkedOpenHashSet<>();
    final Map<StructureSubject, ScriptCleanup> scriptCleanup = new Object2ObjectLinkedOpenHashMap<>();
    final ConcurrentLinkedQueue<StructureAnchor> ready = new ConcurrentLinkedQueue<>();
    long nextGeneration, nextProjectionRevision, revision;

    void enqueue(StructureAnchor anchor) {
        if (anchor.alive && anchor.needsWork()) {
            queue.add(anchor);
        }
    }

    void drainReady() {
        StructureAnchor anchor;
        while ((anchor = ready.poll()) != null) {
            enqueue(anchor);
        }
    }

    void clear() {
        scriptCleanup.clear();
        for (StructureAnchor anchor : List.copyOf(anchors.values())) {
            anchor.alive = false;
            if (anchor.registration != null) {
                anchor.registration.valid = false;
            }
            if (anchor.draft != null) {
                anchor.draft.valid = false;
            }
            anchor.builder = null;
            anchor.dynamicPreparation = null;
            anchor.preparing = false;
            if (anchor.registration != null) {
                anchor.registration.snapshotWork.discard();
            }
            if (anchor.draft != null) {
                anchor.draft.snapshotWork.discard();
            }
            if (anchor.controller instanceof ControllerServices.Host controller) {
                controller.retireMachine();
            }
            anchor.controller.failPreparation(VerificationFailure.UNVERIFIED);
        }
        anchors.clear();
        sections.clear();
        chunks.clear();
        dynamicSections.clear();
        dynamicChunks.clear();
        queue.clear();
        ready.clear();
    }

    record ScriptCleanup(
                         long scriptRevision,
                         StructureAnchor anchor,
                         long generation,
                         Registration registration,
                         long structureRevision) {}
}
