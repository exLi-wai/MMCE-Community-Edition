package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipService;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipSubject;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeNotificationPublisher;
import com.lw.modularmachine.util.callback.ServerCallbackRegistry;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Internal immutable dispatch; proposals resolve after all callback gates end.
 */
public final class MachineEventPublisher {

    private record Handler(
                           Set<MachineEvents.Type> types,
                           MachineEvents.Listener listener,
                           MachineEvents.ScriptAction action) {

        Handler {
            types = Set.copyOf(types);
            if (types.isEmpty() || (listener == null) == (action == null)) {
                throw new IllegalArgumentException("Invalid machine event subscription");
            }
        }
    }

    private static final ServerCallbackRegistry<Handler> HANDLERS = new ServerCallbackRegistry<>(() -> {});
    private static final Map<StructureService.StructureSubject, MachineEvents.Structure> STRUCTURES = new WeakHashMap<>();
    private static final Map<StructureService.StructureSubject, Map<MachineEvents.Type, Long>> TICKS = new WeakHashMap<>();
    private static final Map<ResourceLocation, Handler> REPORTED_FAILURES = new HashMap<>();
    private static StructureService.StructureSubject activeOwner;

    private MachineEventPublisher() {}

    public static void register(ResourceLocation id, Set<MachineEvents.Type> types, MachineEvents.Listener listener) {
        HANDLERS.register(id, new Handler(types, Objects.requireNonNull(listener, "listener"), null));
        REPORTED_FAILURES.remove(id);
    }

    public static void registerAction(ResourceLocation id, Set<MachineEvents.Type> types, MachineEvents.ScriptAction action) {
        HANDLERS.register(id, new Handler(types, null, Objects.requireNonNull(action, "action")));
        REPORTED_FAILURES.remove(id);
    }

    /**
     * Internal registration lease. A subsequent Java replacement owns its own
     * lifetime.
     */
    public static Runnable installScriptHandler(ResourceLocation id, ResourceLocation machine, MachineEvents.Type type, MachineEvents.Listener listener, MachineEvents.ScriptAction action) {
        ServerCallbackRegistry.requireServer();
        if (HANDLERS.find(id) != null) {
            return null;
        }
        if (listener != null) {
            register(id, Set.of(type), context -> {
                if (context.machine().equals(machine)) {
                    listener.onEvent(context);
                }
            });
        } else {
            registerAction(id, Set.of(type), context -> context.machine().equals(machine) ? action.propose(context) : null);
        }
        var installed = HANDLERS.find(id);
        return () -> {
            if (HANDLERS.find(id) == installed) {
                remove(id);
            }
        };
    }

    public static void remove(ResourceLocation id) {
        HANDLERS.remove(id);
        REPORTED_FAILURES.remove(id);
    }

    public static boolean isDispatching() {
        return activeOwner != null;
    }

    public static boolean isDispatching(StructureService.StructureSubject owner) {
        return activeOwner == owner;
    }

    /** Keep the weak tick fence across a same-instance unload and reload. */
    public static void forgetStructure(StructureService.StructureSubject owner) {
        STRUCTURES.remove(owner);
    }

    public static void clear() {
        HANDLERS.clear();
        STRUCTURES.clear();
        TICKS.clear();
        REPORTED_FAILURES.clear();
        activeOwner = null;
    }

    private static MachineEvents.Structure structure(StructureService.StructureSubject owner, ServerLevel level) {
        VerificationState state;
        VerificationFailure failure;
        StructureService.Registration registration;
        if (owner instanceof MachineControllerBlockEntity ordinary) {
            state = ordinary.verificationState();
            failure = ordinary.verificationFailure();
            registration = ordinary.structureRegistration();
        } else if (owner instanceof FactoryControllerBlockEntity factory) {
            state = factory.verificationState();
            failure = factory.verificationFailure();
            registration = factory.structureRegistration();
        } else {
            throw new IllegalArgumentException("Unsupported machine event owner");
        }
        boolean formed = registration != null && registration.canCommit(level);
        return new MachineEvents.Structure(
                state,
                failure,
                formed,
                registration == null ? -1 : registration.generation(),
                registration == null ? Map.of() : registration.dynamicLengths());
    }

    public static void observeStructure(StructureService.StructureSubject owner) {
        if (HANDLERS.isEmpty() && !UpgradeNotificationPublisher.hasListeners() || isDispatching() || UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching() || !(owner.structureLevel() instanceof ServerLevel level) || !current(owner, level)) {
            return;
        }
        var next = structure(owner, level);
        if (next.state() == VerificationState.PENDING || next.state() == VerificationState.CONFIRMED && !next.formed() || next.failure() == VerificationFailure.CHUNK_UNAVAILABLE || next.failure() == VerificationFailure.UNVERIFIED || next.failure() == VerificationFailure.VERIFICATION_TIMEOUT) {
            return;
        }
        var before = STRUCTURES.put(owner, next);
        if (next.equals(before)) {
            return;
        }
        dispatch(owner, level, MachineEvents.Type.STRUCTURE_UPDATE, Optional.ofNullable(before), next);
        if (next.formed() && (before == null || !before.formed())) {
            dispatch(owner, level, MachineEvents.Type.STRUCTURE_FORMED, Optional.ofNullable(before), next);
        }
    }

    public static void tick(StructureService.StructureSubject owner, MachineEvents.Type type) {
        if (HANDLERS.isEmpty() && !UpgradeNotificationPublisher.hasListeners() || isDispatching() || UpgradeLifecyclePublisher.isDispatchingAny() || RecipeLifecyclePublisher.isDispatching() || !(owner.structureLevel() instanceof ServerLevel level) || !current(owner, level)) {
            return;
        }
        ServerThreadGuard.require(level, "Machine event tick");
        var ticks = TICKS.computeIfAbsent(owner, ignored -> new EnumMap<>(MachineEvents.Type.class));
        if (Objects.equals(ticks.put(type, level.getGameTime()), level.getGameTime())) {
            return;
        }
        observeStructure(owner);
        var current = structure(owner, level);
        if (current.formed()) {
            dispatch(owner, level, type, Optional.of(current), current);
        }
    }

    private static boolean current(StructureService.StructureSubject owner, ServerLevel level) {
        return !owner.structureRemoved() && level.hasChunkAt(owner.structurePosition()) && level.getBlockEntity(owner.structurePosition()) == owner;
    }

    /**
     * Internal revalidation of an immutable observation before deferred delivery.
     */
    public static boolean matchesStructure(StructureService.StructureSubject owner, MachineEvents.Structure expected) {
        return owner.structureLevel() instanceof ServerLevel level && current(owner, level) && structure(owner, level).equals(expected);
    }

    private static void dispatch(StructureService.StructureSubject owner, ServerLevel level, MachineEvents.Type type, Optional<MachineEvents.Structure> before, MachineEvents.Structure after) {
        ServerThreadGuard.require(level, "Machine event dispatch");
        var deliveries = HANDLERS.orderedSnapshot().stream().filter(entry -> entry.getValue().types().contains(type))
                .toList();
        var observedData = MachineControllerScriptDataService.inspect(level, owner.structurePosition());
        UpgradeNotificationPublisher.machine(
                owner,
                new MachineEvents.Context(
                        type,
                        level.dimension().location(),
                        owner.structurePosition(),
                        owner.structureMachineId(),
                        owner instanceof FactoryControllerBlockEntity,
                        level.getGameTime(),
                        before,
                        after,
                        observedData,
                        ControllerOwnershipService.snapshot(level, (ControllerOwnershipSubject) owner)));
        for (var delivery : deliveries) {
            if (!current(owner, level) || HANDLERS.find(delivery.getKey()) != delivery.getValue()) {
                continue;
            }
            var data = MachineControllerScriptDataService.inspect(level, owner.structurePosition());
            var context = new MachineEvents.Context(
                    type,
                    level.dimension().location(),
                    owner.structurePosition(),
                    owner.structureMachineId(),
                    owner instanceof FactoryControllerBlockEntity,
                    level.getGameTime(),
                    before,
                    after,
                    data,
                    ControllerOwnershipService.snapshot(level, (ControllerOwnershipSubject) owner));
            MachineEvents.ScriptProposal proposal = null;
            activeOwner = owner;
            try {
                if (delivery.getValue().listener() != null) {
                    delivery.getValue().listener().onEvent(context);
                } else {
                    proposal = delivery.getValue().action().propose(context);
                }
            } catch (RuntimeException failure) {
                if (REPORTED_FAILURES.get(delivery.getKey()) != delivery.getValue()) {
                    REPORTED_FAILURES.put(delivery.getKey(), delivery.getValue());
                    ModularMachine.LOGGER.warn("Machine event {} failed for {}", type, delivery.getKey(), failure);
                }
            } finally {
                activeOwner = null;
            }
            if (proposal != null && data.isPresent() && current(owner, level) && HANDLERS.find(delivery.getKey()) == delivery.getValue() && structure(owner, level).equals(after)) {
                var captured = data.orElseThrow();
                MachineControllerScriptDataService.replace(
                        level,
                        owner.structurePosition(),
                        captured.stateId(),
                        captured.revision(),
                        proposal.customData(),
                        proposal.customModifiers());
            }
        }
    }
}
