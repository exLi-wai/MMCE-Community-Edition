package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.smart.SmartInterfaceEvents;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.SmartInterfaceBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.structure.StructureService;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

/**
 * Internal source-fenced observations. No notification grants a resource or
 * mutation lease.
 */
public final class UpgradeNotificationPublisher {
  public record Subscription(ResourceLocation handlerId, UpgradeEvents.Upgrade upgrade) {
    public Subscription {
      Objects.requireNonNull(handlerId, "handlerId");
      Objects.requireNonNull(upgrade, "upgrade");
    }
  }

  private record Source(
      BlockPos position,
      WeakReference<UpgradeBusBlockEntity> identity,
      long revision,
      long ownerBindingRevision,
      boolean bound) {
  }

  private record Pending(
      UpgradeNotifications.Context context,
      WeakReference<StructureService.Registration> registration,
      long epoch,
      List<Source> sources) {
    private Pending {
      sources = List.copyOf(sources);
    }
  }

  private static final UpgradeHandlerRegistry<UpgradeNotifications.Listener> HANDLERS = new UpgradeHandlerRegistry<>();
  private static final Map<ResourceLocation, UpgradeNotifications.Listener> REPORTED_FAILURES = new HashMap<>();
  private static final Map<UpgradeBusOwner, List<Pending>> PENDING = new WeakHashMap<>();

  private UpgradeNotificationPublisher() {
  }

  public static void register(ResourceLocation id, UpgradeNotifications.Listener listener) {
    if (HANDLERS.register(id, listener)) {
      REPORTED_FAILURES.remove(id);
    }
  }

  public static void remove(ResourceLocation id) {
    if (HANDLERS.remove(id)) {
      REPORTED_FAILURES.remove(id);
    }
  }

  public static void invalidate(ResourceLocation id) {
    HANDLERS.invalidate(id);
    REPORTED_FAILURES.remove(id);
  }

  private static UpgradeNotifications.Listener listener(ResourceLocation id) {
    var host = HANDLERS.find(id);
    return host == null ? UpgradeScriptHandlers.notification(id) : host;
  }

  static boolean hasJavaHandler(ResourceLocation id) {
    return HANDLERS.find(id) != null;
  }

  public static boolean isRegistered(ResourceLocation id) {
    return listener(id) != null;
  }

  public static boolean hasListeners() {
    return !HANDLERS.isEmpty() || UpgradeScriptHandlers.hasNotifications();
  }

  public static void forget(UpgradeBusOwner owner) {
    PENDING.remove(owner);
  }

  public static void machine(StructureService.StructureSubject subject, MachineEvents.Context context) {
    if (!(subject instanceof UpgradeBusOwner owner)
        || !hasListeners()
        || context.type() == MachineEvents.Type.MACHINE_TICK) {
      return;
    }
    if (context.type() == MachineEvents.Type.MACHINE_PRE_TICK
        || context.type() == MachineEvents.Type.MACHINE_POST_TICK) {
      flush(owner);
    }
    var type = UpgradeNotifications.Type.valueOf(context.type().name());
    var event = new UpgradeNotifications.Context(type, Optional.of(context), Optional.empty());
    boolean structure = type == UpgradeNotifications.Type.STRUCTURE_FORMED
        || type == UpgradeNotifications.Type.STRUCTURE_UPDATE;
    var sources = capture(owner);
    var waiting = deliver(owner, event, sources, () -> currentEvent(owner, event), structure);
    if (structure && !waiting.isEmpty()) {
      defer(owner, event, waiting);
    }
  }

  public static void smart(StructureService.StructureSubject subject, SmartInterfaceEvents.Context context, BooleanSupplier current) {
    if (subject instanceof UpgradeBusOwner owner && hasListeners()) {
      var event = new UpgradeNotifications.Context(
          UpgradeNotifications.Type.SMART_INTERFACE_UPDATE,
          Optional.empty(),
          Optional.of(context));
      var waiting = deliver(owner, event, capture(owner), current, true);
      if (!waiting.isEmpty()) {
        defer(owner, event, waiting);
      }
    }
  }

  private static void defer(UpgradeBusOwner owner, UpgradeNotifications.Context context, List<Source> waiting) {
    var pending = new ArrayList<>(PENDING.getOrDefault(owner, List.of()));
    pending.removeIf(
        event -> !currentEvent(owner, event.context())
            || event.context().type() == context.type()
                && (context.smartInterfaceEvent().isEmpty()
                    || event.context().smartInterfaceEvent().orElseThrow().interfacePosition()
                        .equals(context.smartInterfaceEvent().orElseThrow().interfacePosition())));
    pending.add(
        new Pending(
            context,
            new WeakReference<>(owner.structureRegistration()),
            UpgradeCatalogService.snapshot().epoch(),
            waiting));
    PENDING.put(owner, List.copyOf(pending));
  }

  private static boolean currentEvent(UpgradeBusOwner owner, UpgradeNotifications.Context context) {
    if (context.smartInterfaceEvent().isEmpty()) {
      var event = context.machineEvent().orElseThrow();
      return event.machine().equals(owner.machineId())
          && event.controllerPosition().equals(owner.getBlockPos())
          && MachineEventPublisher.matchesStructure(owner, event.after());
    }
    var event = context.smartInterfaceEvent().orElseThrow();
    return owner.getLevel() instanceof ServerLevel level
        && level.hasChunkAt(event.interfacePosition())
        && level.getBlockEntity(event.interfacePosition()) instanceof SmartInterfaceBlockEntity source
        && !source.isRemoved()
        && source.instance().equals(event.interfaceInstance())
        && source.matchesBinding(event.change().after());
  }

  private static List<Source> capture(UpgradeBusOwner owner) {
    if (!(owner.getLevel() instanceof ServerLevel level)
        || !currentOwner(owner, level)
        || !owner.canCommitStructure()) {
      return List.of();
    }
    var result = new ArrayList<Source>();
    for (var position : owner.upgradeBusPositions()) {
      if (level.hasChunkAt(position) && level.getBlockEntity(position) instanceof UpgradeBusBlockEntity bus) {
        // Definition refresh may advance the bus revision on its first binding.
        // Freeze that revision before deferring; this does not establish a binding.
        bus.refreshUpgradeDefinitions();
        result.add(
            new Source(
                position.immutable(),
                new WeakReference<>(bus),
                bus.upgradeRevision(),
                bus.captureOwnerBindingRevision(owner),
                bus.hasOwnerBinding(owner)));
      }
    }
    return List.copyOf(result);
  }

  private static void flush(UpgradeBusOwner owner) {
    var pending = PENDING.remove(owner);
    if (pending == null) {
      return;
    }
    var remaining = new ArrayList<Pending>();
    for (var event : pending) {
      if (event.epoch() != UpgradeCatalogService.snapshot().epoch()
          || event.registration().get() != owner.structureRegistration()
          || !owner.canCommitStructure()) {
        continue;
      }
      var waiting = deliver(owner, event.context(), event.sources(), () -> currentEvent(owner, event.context()), true);
      if (!waiting.isEmpty()) {
        remaining.add(new Pending(event.context(), event.registration(), event.epoch(), waiting));
      }
    }
    if (!remaining.isEmpty()) {
      PENDING.put(owner, List.copyOf(remaining));
    }
  }

  private static List<Source> deliver(UpgradeBusOwner owner, UpgradeNotifications.Context context, List<Source> sources, BooleanSupplier currentEvent, boolean deferUnbound) {
    var waiting = new ArrayList<Source>();
    if (!(owner.getLevel() instanceof ServerLevel level)
        || !currentOwner(owner, level)
        || UpgradeCallbackGuard.any()
        || RecipeLifecyclePublisher.isDispatching()) {
      return List.of();
    }
    UpgradeHandlerRegistry.requireServer();
    var registration = owner.structureRegistration();
    long epoch = UpgradeCatalogService.snapshot().epoch();
    for (var source : sources) {
      var bus = source.identity().get();
      if (bus == null
          || !currentSource(owner, level, registration, epoch, source, bus)
          || !currentEvent.getAsBoolean()) {
        continue;
      }
      if (!bus.hasOwnerBinding(owner)) {
        if (deferUnbound) {
          waiting.add(source);
        }
        continue;
      }
      if (!bus.upgradeCatalogValid(owner) || !bus.beginLifecycleNotification(owner)) {
        continue;
      }
      boolean entered = false;
      try {
        var subscriptions = bus.notificationSubscriptions(owner);
        if (subscriptions.isEmpty() || !(entered = UpgradeCallbackGuard.enter(owner))) {
          continue;
        }
        for (var subscription : subscriptions) {
          var callback = listener(subscription.handlerId());
          if (callback == null
              || !currentSource(owner, level, registration, epoch, source, bus)
              || !currentEvent.getAsBoolean()
              || !bus.upgradeCatalogValid(owner)
              || !bus.notificationSubscriptions(owner).contains(subscription)) {
            continue;
          }
          try {
            callback.onEvent(context, subscription.upgrade());
          } catch (RuntimeException failure) {
            if (listener(subscription.handlerId()) == callback
                && REPORTED_FAILURES.get(subscription.handlerId()) != callback) {
              REPORTED_FAILURES.put(subscription.handlerId(), callback);
              ModularMachine.LOGGER.warn(
                  "Upgrade notification {} failed for {} at {}",
                  context.type(),
                  subscription.handlerId(),
                  source.position(),
                  failure);
            }
          }
        }
      } finally {
        if (entered) {
          UpgradeCallbackGuard.exit(owner);
        }
        bus.endLifecycleNotification();
      }
    }
    return List.copyOf(waiting);
  }

  private static boolean currentOwner(UpgradeBusOwner owner, ServerLevel level) {
    return !owner.isRemoved()
        && level.hasChunkAt(owner.getBlockPos())
        && level.getBlockEntity(owner.getBlockPos()) == owner;
  }

  private static boolean currentSource(UpgradeBusOwner owner, ServerLevel level, StructureService.Registration registration, long epoch, Source source, UpgradeBusBlockEntity bus) {
    return currentOwner(owner, level)
        && owner.structureRegistration() == registration
        && owner.canCommitStructure()
        && UpgradeCatalogService.snapshot().epoch() == epoch
        && level.hasChunkAt(source.position())
        && level.getBlockEntity(source.position()) == bus
        && !bus.isRemoved()
        && bus.upgradeRevision() == source.revision()
        && bindingCurrent(owner, source, bus)
        && owner.containsUpgradeBusPart(source.position());
  }

  private static boolean bindingCurrent(UpgradeBusOwner owner, Source source, UpgradeBusBlockEntity bus) {
    boolean bound = bus.hasOwnerBinding(owner);
    long revision = bus.ownerBindingRevision(owner);
    if (revision == Long.MAX_VALUE) {
      return false;
    }
    if (revision == source.ownerBindingRevision()) {
      return bound == source.bound();
    }
    // The initial structure/interface observation precedes normal owner discovery.
    // Admit that first binding once; withdrawal or an ABA rebind advances again.
    return !source.bound()
        && bound
        && source.ownerBindingRevision() < Long.MAX_VALUE
        && revision == source.ownerBindingRevision() + 1;
  }

  static void clearOnServerStop() {
    HANDLERS.clear();
    REPORTED_FAILURES.clear();
    PENDING.clear();
  }
}
