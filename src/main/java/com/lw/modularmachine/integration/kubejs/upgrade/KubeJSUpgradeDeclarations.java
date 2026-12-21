package com.lw.modularmachine.integration.kubejs.upgrade;

import java.util.Optional;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.integration.kubejs.KubeJSRegistrationIds;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeBusData;
import com.lw.modularmachine.api.upgrade.UpgradeItemData;
import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeType;
import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.UpgradeScriptHandlers;
import net.minecraft.world.item.ItemStack;
import java.util.EnumMap;

/**
 * Script-only parsing and mutable builders; publishes a closed upgrade-domain
 * snapshot.
 */
public final class KubeJSUpgradeDeclarations {
  private static final ThreadLocal<Registration> ACTIVE = new ThreadLocal<>();
  private KubeJSUpgradeDeclarations() {
  }

  public static Registration registration() {
    return new Registration();
  }

  static Registration active() {
    var registration = ACTIVE.get();
    if (registration == null) {
      throw new IllegalStateException("Upgrade builders require MMCECEUpgradeEvents.register");
    }
    registration.requireOpen();
    return registration;
  }

  static Registration activeOrNull() {
    var registration = ACTIVE.get();
    if (registration != null) {
      registration.requireOpen();
    }

    return registration;
  }

  /** Fluent KubeJS builder; captures immutable upgrade values at registration. */
  public static final class FixedUpgradeBuilder {
    private final String idText;
    private final String item;
    private int parallelAdd;
    private int speedNumerator = 1, speedDenominator = 1;
    private int energyNumerator = 1, energyDenominator = 1;
    private int fluidNumerator = 1, fluidDenominator = 1;
    private int maxCount = Integer.MAX_VALUE;
    private final Set<ResourceLocation> compatibleMachines = new LinkedHashSet<>();
    private final Set<ResourceLocation> incompatibleMachines = new LinkedHashSet<>();
    private final Set<ResourceLocation> incompatibleUpgrades = new LinkedHashSet<>();
    private final Map<String, Object> components = new HashMap<>();
    private final List<RecipeModifier> modifiers = new ArrayList<>();
    private final List<UpgradeModifierRule> fixedModifiers = new ArrayList<>();
    private ResourceLocation exclusiveGroup, dynamicEffect, lifecycleHandler, notificationHandler, recipeCheckHandler;
    private ResourceLocation startDataHandler, startBusDataHandler, tickDataHandler, finishDataHandler;
    private UpgradeStartCost startCost, tickCost;
    private boolean valid = true;
    private Registration registration;
    private String localizedName;
    private float level;
    private int maxStack = 256;
    private boolean dynamicType;
    private boolean registeredType;
    private final List<String> descriptions = new ArrayList<>();
    private UpgradeDescriptions.Handler descriptionHandler;
    private UpgradeDescriptions.Handler busDescriptionHandler;
    private final Map<UpgradeNotifications.Type, List<UpgradeNotifications.Listener>> notifications = new EnumMap<>(
        UpgradeNotifications.Type.class);

    private FixedUpgradeBuilder(String id, String item) {
      idText = id;
      this.item = item;
      valid = item != null && !item.isBlank();
    }

    public FixedUpgradeBuilder parallelAdd(Object value) {
      parallelAdd = integer("parallel_add", value, 0);
      return this;
    }

    public FixedUpgradeBuilder parallel(Object value) {
      return parallelAdd(value);
    }

    public FixedUpgradeBuilder speed(Object numerator, Object denominator) {
      speedNumerator = integer("speed_numerator", numerator, 1);
      speedDenominator = integer("speed_denominator", denominator, 1);
      return this;
    }

    public FixedUpgradeBuilder energy(Object numerator, Object denominator) {
      energyNumerator = integer("energy_numerator", numerator, 1);
      energyDenominator = integer("energy_denominator", denominator, 1);
      return this;
    }

    public FixedUpgradeBuilder fluid(Object numerator, Object denominator) {
      fluidNumerator = integer("fluid_numerator", numerator, 1);
      fluidDenominator = integer("fluid_denominator", denominator, 1);
      return this;
    }

    public FixedUpgradeBuilder compatibleMachine(String id) {
      addId(compatibleMachines, id);
      return this;
    }

    public FixedUpgradeBuilder incompatibleMachine(String id) {
      addId(incompatibleMachines, id);
      return this;
    }

    public FixedUpgradeBuilder incompatibleUpgrade(String id) {
      addId(incompatibleUpgrades, id);
      return this;
    }

    public FixedUpgradeBuilder exclusiveGroup(String id) {
      mutable();
      exclusiveGroup = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder maxCount(Object value) {
      maxCount = integer("max_count", value, 1);
      return this;
    }

    public FixedUpgradeBuilder addDescriptions(String... lines) {
      mutable();
      descriptions.addAll(List.of(lines));
      UpgradeDescriptions.validate(descriptions);
      return this;
    }

    public FixedUpgradeBuilder setDescriptionHandler(UpgradeDescriptions.Handler handler) {
      mutable();
      descriptionHandler = Objects.requireNonNull(handler, "handler");
      return this;
    }

    public FixedUpgradeBuilder setBusGUIDescriptionHandler(UpgradeDescriptions.Handler handler) {
      mutable();
      busDescriptionHandler = Objects.requireNonNull(handler, "handler");
      return this;
    }

    public FixedUpgradeBuilder addCompatibleMachines(String... machines) {
      mutable();
      for (var machine : machines) {
        compatibleMachine(machine);
      }
      return this;
    }

    public FixedUpgradeBuilder addIncompatibleMachines(String... machines) {
      mutable();
      for (var machine : machines) {
        incompatibleMachine(machine);
      }
      return this;
    }

    public FixedUpgradeBuilder setDynamicEffect(DynamicUpgrades.Evaluator evaluator) {
      mutable();
      var handlerId = ResourceLocation.parse(idText).withPrefix("upgrade_effect/").toString();
      registration.dynamic(handlerId, Objects.requireNonNull(evaluator, "evaluator"));
      return dynamicEffect(handlerId);
    }

    public void buildAndRegister() {
      mutable();
      if (localizedName == null || registeredType) {
        throw new IllegalStateException("Upgrade type was already registered or is a fixed item definition");
      }
      registeredType = true;
    }

    public FixedUpgradeBuilder dynamicEffect(String id) {
      mutable();
      dynamicEffect = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder lifecycleHandler(String id) {
      mutable();
      lifecycleHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder notificationHandler(String id) {
      mutable();
      if (!notifications.isEmpty()) {
        throw new IllegalStateException("Inline upgrade notifications already declared");
      }
      notificationHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder addMachinePreTickHandler(UpgradeNotifications.Listener handler) {
      return notification(UpgradeNotifications.Type.MACHINE_PRE_TICK, handler);
    }

    public FixedUpgradeBuilder addMachinePostTickHandler(UpgradeNotifications.Listener handler) {
      return notification(UpgradeNotifications.Type.MACHINE_POST_TICK, handler);
    }

    public FixedUpgradeBuilder addStructureFormedHandler(UpgradeNotifications.Listener handler) {
      return notification(UpgradeNotifications.Type.STRUCTURE_FORMED, handler);
    }

    public FixedUpgradeBuilder addStructureUpdateHandler(UpgradeNotifications.Listener handler) {
      return notification(UpgradeNotifications.Type.STRUCTURE_UPDATE, handler);
    }

    public FixedUpgradeBuilder addSmartInterfaceUpdateHandler(UpgradeNotifications.Listener handler) {
      return notification(UpgradeNotifications.Type.SMART_INTERFACE_UPDATE, handler);
    }

    private FixedUpgradeBuilder notification(UpgradeNotifications.Type type, UpgradeNotifications.Listener handler) {
      mutable();
      Objects.requireNonNull(handler, "handler");
      if (notifications.isEmpty() && notificationHandler != null) {
        throw new IllegalStateException("Explicit upgrade notification handler already declared");
      }
      notifications.computeIfAbsent(type, ignored -> new ArrayList<>()).add(handler);
      notificationHandler = ResourceLocation.parse(idText).withPrefix("upgrade_notifications/");
      return this;
    }

    private void compileNotifications(Map<ResourceLocation, UpgradeNotifications.Listener> handlers) {
      if (notifications.isEmpty()) {
        return;
      }
      var captured = new EnumMap<UpgradeNotifications.Type, List<UpgradeNotifications.Listener>>(
          UpgradeNotifications.Type.class);
      notifications.forEach((type, listeners) -> captured.put(type, List.copyOf(listeners)));
      var id = notificationHandler;
      UpgradeNotifications.Listener listener = (context, upgrade) -> {
        for (var callback : captured.getOrDefault(context.type(), List.of())) {
          callback.onEvent(context, upgrade);
        }
      };
      if (handlers.putIfAbsent(id, listener) != null) {
        throw new IllegalArgumentException("Duplicate upgrade notification handler: " + id);
      }
    }

    public FixedUpgradeBuilder recipeCheckHandler(String id) {
      mutable();
      recipeCheckHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder startDataHandler(String id) {
      mutable();
      startDataHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder startBusDataHandler(String id) {
      mutable();
      startBusDataHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder tickDataHandler(String id) {
      mutable();
      tickDataHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder finishDataHandler(String id) {
      mutable();
      finishDataHandler = identifier(id);
      return this;
    }

    public FixedUpgradeBuilder startCost(Object consume, Object durability) {
      startCost = costs("start_cost", consume, durability);
      return this;
    }

    public FixedUpgradeBuilder tickCost(Object consume, Object durability) {
      tickCost = costs("tick_cost", consume, durability);
      return this;
    }

    public FixedUpgradeBuilder component(String id, String value) {
      mutable();
      components.put(id, value);
      return this;
    }

    public FixedUpgradeBuilder componentNumber(String id, double value) {
      mutable();
      components.put(id, value);
      return this;
    }

    public FixedUpgradeBuilder componentBoolean(String id, boolean value) {
      mutable();
      components.put(id, value);
      return this;
    }

    public FixedUpgradeBuilder componentData(String id, Map<String, Object> value) {
      mutable();
      components.put(id, Map.copyOf(value));
      return this;
    }

    public FixedUpgradeBuilder componentList(String id, List<Object> value) {
      mutable();
      components.put(id, List.copyOf(value));
      return this;
    }

    public FixedUpgradeBuilder recipeModifier(String target, String io, String operation, Object value) {
      return recipeModifier(target, io, operation, value, false);
    }

    public FixedUpgradeBuilder recipeModifier(String target, String io, String operation, Object value, boolean affectChance) {
      mutable();
      try {
        return addModifier(
            new RecipeModifier(
                RecipeModifier.Target.parse(target),
                RecipeModifier.Io.parse(io),
                RecipeModifier.Operation.parse(operation),
                KubeJSNumbers.coefficient(value),
                affectChance));
      } catch (RuntimeException invalid) {
        valid = false;
        throw invalid;
      }
    }

    public FixedUpgradeBuilder addModifier(RecipeModifier modifier) {
      mutable();
      if (modifier == null) {
        valid = false;
        throw new IllegalArgumentException("Missing fixed upgrade recipe modifier");
      }
      modifiers.add(modifier);
      return this;
    }

    public FixedUpgradeBuilder addModifier(boolean stackAble, String modifierKey, RecipeModifier modifier) {
      mutable();
      try {
        fixedModifiers.add(new UpgradeModifierRule(stackAble, modifierKey, modifier));
        return this;
      } catch (RuntimeException invalid) {
        valid = false;
        throw invalid;
      }
    }

    public FixedUpgradeBuilder addModifiers(List<RecipeModifier> modifiers) {
      mutable();
      Objects.requireNonNull(modifiers, "modifiers");
      for (var modifier : modifiers) {
        addModifier(modifier);
      }
      return this;
    }

    private int integer(String field, Object value, int minimum) {
      mutable();
      try {
        return KubeJSNumbers.integer(value, field, minimum);
      } catch (IllegalArgumentException invalid) {
        valid = false;
        throw invalid;
      }
    }

    private ResourceLocation identifier(String value) {
      var result = value == null ? null : ResourceLocation.tryParse(value);
      if (result == null || result.getPath().isEmpty() || result.toString().length() > 256)
        valid = false;
      return result;
    }

    private void addId(Set<ResourceLocation> values, String value) {
      mutable();
      if (!values.add(identifier(value)))
        valid = false;
    }

    private UpgradeStartCost costs(String field, Object consume, Object durability) {
      int wear = integer(field + ".durability", durability, 0);
      int count = integer(field + ".consume", consume, 0);
      if (wear > 0 && count > 0) {
        valid = false;
        return null;
      }
      return new UpgradeStartCost(wear, count);
    }

    private void invalidate() {
      valid = false;
    }

    private void mutable() {
      if (registration != null) {
        registration.requireOpen();
      }
      if (registeredType) {
        throw new IllegalStateException("Upgrade type builder is closed");
      }
    }

    private UpgradeScriptType compileType() {
      return new UpgradeScriptType(
          new UpgradeType(ResourceLocation.parse(idText), localizedName, level, maxStack, dynamicType, descriptions),
          compile(),
          descriptionHandler,
          busDescriptionHandler);
    }

    private UpgradeDefinition compile() {
      if (!valid) {
        throw new IllegalArgumentException("Invalid KubeJS fixed upgrade builder");
      }
      return new UpgradeDefinition(
          ResourceLocation.parse(item),
          new UpgradeEntry(
              ResourceLocation.parse(idText),
              parallelAdd,
              speedNumerator,
              speedDenominator,
              energyNumerator,
              energyDenominator,
              fluidNumerator,
              fluidDenominator,
              modifiers,
              fixedModifiers),
          new UpgradeCompatibility(compatibleMachines, incompatibleMachines),
          components.isEmpty() ? null : components,
          dynamicEffect,
          lifecycleHandler,
          recipeCheckHandler,
          startCost,
          startDataHandler,
          startBusDataHandler,
          new UpgradeRestrictions(incompatibleUpgrades, Optional.ofNullable(exclusiveGroup), maxCount),
          tickCost,
          tickDataHandler,
          finishDataHandler,
          notificationHandler);
    }
  }

  public static final class Registration {
    private final Map<ResourceLocation, DynamicUpgrades.Evaluator> dynamic = new HashMap<>();
    private final Map<ResourceLocation, UpgradeRecipeChecks.Checker> checks = new HashMap<>();
    private final Map<ResourceLocation, UpgradeEvents.Listener> events = new HashMap<>();
    private final Map<ResourceLocation, UpgradeNotifications.Listener> notifications = new HashMap<>();
    private final Map<ResourceLocation, UpgradeItemData.Preparer> itemData = new HashMap<>();
    private final Map<ResourceLocation, UpgradeBusData.Preparer> busData = new HashMap<>();
    private final Map<ResourceLocation, UpgradeRuntimeData.Preparer> runtimeData = new HashMap<>();
    private final List<FixedUpgradeBuilder> definitions = new ArrayList<>();
    private final Set<ResourceLocation> definitionIdentifiers = new LinkedHashSet<>();
    private boolean valid = true;
    private final Thread owner = Thread.currentThread();
    private boolean open = true;
    private final Map<ResourceLocation, FixedUpgradeBuilder> types = new HashMap<>();
    private final List<Binding> bindings = new ArrayList<>();
    private final Set<ResourceLocation> supportedItems = new LinkedHashSet<>();

    private record Binding(ResourceLocation item, Map<String, Object> components, ResourceLocation type) {
    }

    void activate() {
      requireOpen();
      ACTIVE.set(this);
    }

    void requireOpen() {
      if (!open || Thread.currentThread() != owner) {
        throw new IllegalStateException("Upgrade registration is closed or used outside its creating thread");
      }
    }

    FixedUpgradeBuilder newType(String name, String localizedName, float level, Object stackLimit, boolean dynamicType) {
      requireOpen();
      int maxStack = KubeJSNumbers.integer(stackLimit, "maxStack", 1);
      var id = ResourceLocation.parse(name.contains(":") ? name : "kubejs:" + name);
      new UpgradeType(id, localizedName, level, maxStack, dynamicType, List.of());
      if (!id.getNamespace().equals("kubejs") || types.containsKey(id) || definitionIdentifiers.contains(id)) {
        valid = false;
        throw new IllegalArgumentException("Duplicate or invalid upgrade type: " + name);
      }
      var builder = new FixedUpgradeBuilder(id.toString(), "minecraft:air");
      builder.registration = this;
      builder.localizedName = localizedName;
      builder.level = level;
      builder.maxStack = maxStack;
      builder.dynamicType = dynamicType;
      builder.maxCount(maxStack);
      types.put(id, builder);
      return builder;
    }

    void bind(ItemStack stack, String type) {
      requireOpen();
      if (stack == null || stack.isEmpty()) {
        throw new IllegalArgumentException("Missing upgrade item binding");
      }
      var id = ResourceLocation.parse(type.contains(":") ? type : "kubejs:" + type);
      bindings.add(new Binding(stack.getItem().builtInRegistryHolder().key().location(), null, id));
    }

    void support(ItemStack stack) {
      requireOpen();
      if (stack == null || stack.isEmpty()) {
        throw new IllegalArgumentException("Missing supported upgrade item");
      }
      supportedItems.add(stack.getItem().builtInRegistryHolder().key().location());
    }

    UpgradeType registeredType(ResourceLocation id) {
      requireOpen();
      var builder = types.get(id);

      return builder == null || !builder.registeredType ? null : builder.compileType().type();
    }

    boolean supports(ResourceLocation item) {
      requireOpen();

      return supportedItems.contains(item) || bindings.stream().anyMatch(binding -> binding.item().equals(item));
    }

    /** Starts one fixed item upgrade definition in the KubeJS server script. */
    public FixedUpgradeBuilder fixedUpgrade(String item, String id) {
      requireOpen();
      ResourceLocation identifier = ResourceLocation.tryParse(id);
      if (identifier == null
          || !identifier.getNamespace().equals("kubejs")
          || !identifier.toString().equals(id)
          || types.containsKey(identifier)
          || !definitionIdentifiers.add(identifier)) {
        valid = false;
        var invalid = new FixedUpgradeBuilder(id, item);
        invalid.registration = this;
        invalid.invalidate();
        return invalid;
      }
      var builder = new FixedUpgradeBuilder(id, item);
      builder.registration = this;
      definitions.add(builder);
      return builder;
    }

    public void dynamic(String id, DynamicUpgrades.Evaluator handler) {
      put(dynamic, id, handler);
    }

    public void recipeCheck(String id, UpgradeRecipeChecks.Checker handler) {
      put(checks, id, handler);
    }

    public void lifecycle(String id, UpgradeEvents.Listener handler) {
      put(events, id, handler);
    }

    public void notification(String id, UpgradeNotifications.Listener handler) {
      put(notifications, id, handler);
    }

    public void startItemData(String id, UpgradeItemData.Preparer handler) {
      put(itemData, id, handler);
    }

    public void startBusData(String id, UpgradeBusData.Preparer handler) {
      put(busData, id, handler);
    }

    public void runtimeData(String id, UpgradeRuntimeData.Preparer handler) {
      put(runtimeData, id, handler);
    }

    private <T> void put(Map<ResourceLocation, T> handlers, String text, T handler) {
      requireOpen();
      ResourceLocation id = KubeJSRegistrationIds.parse(text);
      if (id == null || handler == null || handlers.containsKey(id)) {
        valid = false;
        return;
      }
      handlers.put(id, handler);
    }

    public boolean valid() {
      return valid;
    }

    public UpgradeScriptHandlers.Snapshot snapshot() {
      requireOpen();
      open = false;
      if (ACTIVE.get() == this) {
        ACTIVE.remove();
      }
      List<UpgradeDefinition> compiled = new ArrayList<>();
      var compiledTypes = new HashMap<ResourceLocation, UpgradeScriptType>();
      if (valid) {
        try {
          definitions.stream().map(FixedUpgradeBuilder::compile).forEach(compiled::add);
          definitions.forEach(builder -> builder.compileNotifications(notifications));
          for (var entry : types.entrySet()) {
            if (!entry.getValue().registeredType) {
              throw new IllegalStateException("Upgrade type must buildAndRegister");
            }
            compiledTypes.put(entry.getKey(), entry.getValue().compileType());
            entry.getValue().compileNotifications(notifications);
          }
          for (var binding : bindings) {
            var type = compiledTypes.get(binding.type());
            if (type == null) {
              throw new IllegalArgumentException("Unknown upgrade type: " + binding.type());
            }
            compiled.add(type.template().forItem(binding.item(), binding.components()));
            supportedItems.add(binding.item());
          }
          for (var definition : definitions) {
            if (definition.localizedName != null
                || definition.descriptions.isEmpty()
                    && definition.descriptionHandler == null
                    && definition.busDescriptionHandler == null) {
              continue;
            }
            var effect = definition.compile();
            compiledTypes.put(
                effect.effect().id(),
                new UpgradeScriptType(
                    new UpgradeType(
                        effect.effect().id(),
                        effect.effect().id().toString(),
                        0,
                        256,
                        false,
                        definition.descriptions),
                    effect,
                    definition.descriptionHandler,
                    definition.busDescriptionHandler));
          }
        } catch (RuntimeException invalid) {
          valid = false;
        }
      }
      return !valid ? UpgradeScriptHandlers.Snapshot.EMPTY : new UpgradeScriptHandlers.Snapshot(
          dynamic,
          checks,
          events,
          itemData,
          busData,
          runtimeData,
          compiled,
          compiledTypes,
          supportedItems,
          notifications);
    }
  }

}
