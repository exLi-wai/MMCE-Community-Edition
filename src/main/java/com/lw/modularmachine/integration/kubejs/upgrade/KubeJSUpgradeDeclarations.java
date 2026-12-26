package com.lw.modularmachine.integration.kubejs.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeBusData;
import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeItemData;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.api.upgrade.UpgradeType;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.integration.kubejs.KubeJSRegistrationIds;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.upgrade.UpgradeScriptHandlers;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Script-only parsing and mutable builders; publishes a closed upgrade-domain
 * snapshot.
 */
public final class KubeJSUpgradeDeclarations {

    private static final ThreadLocal<Registration> ACTIVE = new ThreadLocal<>();

    private KubeJSUpgradeDeclarations() {}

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
        private DynamicUpgrades.Evaluator inlineEffect;
        private final boolean typeBuilder;
        private final Registration registration;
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

        private FixedUpgradeBuilder(Registration registration, String id, String item, boolean typeBuilder) {
            this.registration = registration;
            this.idText = id;
            this.item = item;
            this.typeBuilder = typeBuilder;
        }

        private FixedUpgradeBuilder edit(Runnable edit, Object... arguments) {
            mutable();
            if (!valid) {
                return this;
            }
            try {
                for (var argument : arguments) {
                    if (argument == null || argument instanceof List<?> list && list.stream().anyMatch(Objects::isNull) || argument instanceof Object[] array && Arrays.stream(array).anyMatch(Objects::isNull) || argument instanceof Map<?, ?> map && map.entrySet().stream().anyMatch(entry -> entry.getKey() == null || entry.getValue() == null)) {
                        throw new IllegalArgumentException("Missing upgrade argument or list entry");
                    }
                }
                edit.run();
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                reject(invalid.getMessage());
            }
            return this;
        }

        private void reject(String reason) {
            if (valid) {
                valid = false;
                RecipeRejections.warn("KubeJS upgrade", item, idText, "declare", reason);
            }
        }

        public FixedUpgradeBuilder parallelAdd(Object value) {
            return edit(() -> parallelAdd = integer("parallel_add", value, 0), value);
        }

        public FixedUpgradeBuilder parallel(Object value) {
            return parallelAdd(value);
        }

        public FixedUpgradeBuilder speed(Object numerator, Object denominator) {
            return edit(() -> {
                speedNumerator = integer("speed_numerator", numerator, 1);
                speedDenominator = integer("speed_denominator", denominator, 1);
            }, numerator, denominator);
        }

        public FixedUpgradeBuilder energy(Object numerator, Object denominator) {
            return edit(() -> {
                energyNumerator = integer("energy_numerator", numerator, 1);
                energyDenominator = integer("energy_denominator", denominator, 1);
            }, numerator, denominator);
        }

        public FixedUpgradeBuilder fluid(Object numerator, Object denominator) {
            return edit(() -> {
                fluidNumerator = integer("fluid_numerator", numerator, 1);
                fluidDenominator = integer("fluid_denominator", denominator, 1);
            }, numerator, denominator);
        }

        public FixedUpgradeBuilder compatibleMachine(String id) {
            return edit(() -> addId(compatibleMachines, id), id);
        }

        public FixedUpgradeBuilder incompatibleMachine(String id) {
            return edit(() -> addId(incompatibleMachines, id), id);
        }

        public FixedUpgradeBuilder incompatibleUpgrade(String id) {
            return edit(() -> addId(incompatibleUpgrades, id), id);
        }

        public FixedUpgradeBuilder exclusiveGroup(String id) {
            return edit(() -> exclusiveGroup = identifier(id), id);
        }

        public FixedUpgradeBuilder maxCount(Object value) {
            return edit(() -> maxCount = integer("max_count", value, 1), value);
        }

        public FixedUpgradeBuilder addDescriptions(String... lines) {
            return edit(() -> {
                descriptions.addAll(List.of(lines));
                UpgradeDescriptions.validate(descriptions);
            }, (Object) lines);
        }

        public FixedUpgradeBuilder setDescriptionHandler(UpgradeDescriptions.Handler handler) {
            return edit(() -> descriptionHandler = Objects.requireNonNull(handler, "handler"), handler);
        }

        public FixedUpgradeBuilder setBusGUIDescriptionHandler(UpgradeDescriptions.Handler handler) {
            return edit(() -> busDescriptionHandler = Objects.requireNonNull(handler, "handler"), handler);
        }

        public FixedUpgradeBuilder addCompatibleMachines(String... machines) {
            return edit(() -> {
                for (var machine : machines) {
                    compatibleMachine(machine);
                }
            }, (Object) machines);
        }

        public FixedUpgradeBuilder addIncompatibleMachines(String... machines) {
            return edit(() -> {
                for (var machine : machines) {
                    incompatibleMachine(machine);
                }
            }, (Object) machines);
        }

        public FixedUpgradeBuilder setDynamicEffect(DynamicUpgrades.Evaluator evaluator) {
            return edit(() -> {
                if (dynamicEffect != null) {
                    throw new IllegalArgumentException("Duplicate dynamic upgrade handler");
                }
                dynamicEffect = identifier(ResourceLocation.parse(idText).withPrefix("upgrade_effect/").toString());
                inlineEffect = evaluator;
            }, evaluator);
        }

        public void buildAndRegister() {
            mutable();
            if (!typeBuilder) {
                throw new IllegalStateException("Upgrade type was already registered or is a fixed item definition");
            }
            registeredType = true;
        }

        public FixedUpgradeBuilder dynamicEffect(String id) {
            return edit(() -> {
                if (inlineEffect != null) {
                    throw new IllegalArgumentException("Inline dynamic upgrade handler already declared");
                }
                dynamicEffect = identifier(id);
            }, id);
        }

        public FixedUpgradeBuilder lifecycleHandler(String id) {
            return edit(() -> lifecycleHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder notificationHandler(String id) {
            return edit(() -> {
                if (!notifications.isEmpty()) {
                    throw new IllegalArgumentException("Inline upgrade notifications already declared");
                }
                notificationHandler = identifier(id);
            }, id);
        }

        public FixedUpgradeBuilder addMachinePreTickHandler(UpgradeNotifications.Listener handler) {
            return edit(() -> notification(UpgradeNotifications.Type.MACHINE_PRE_TICK, handler), handler);
        }

        public FixedUpgradeBuilder addMachinePostTickHandler(UpgradeNotifications.Listener handler) {
            return edit(() -> notification(UpgradeNotifications.Type.MACHINE_POST_TICK, handler), handler);
        }

        public FixedUpgradeBuilder addStructureFormedHandler(UpgradeNotifications.Listener handler) {
            return edit(() -> notification(UpgradeNotifications.Type.STRUCTURE_FORMED, handler), handler);
        }

        public FixedUpgradeBuilder addStructureUpdateHandler(UpgradeNotifications.Listener handler) {
            return edit(() -> notification(UpgradeNotifications.Type.STRUCTURE_UPDATE, handler), handler);
        }

        private void notification(UpgradeNotifications.Type type, UpgradeNotifications.Listener handler) {
            mutable();
            Objects.requireNonNull(handler, "handler");
            if (notifications.isEmpty() && notificationHandler != null) {
                throw new IllegalArgumentException("Explicit upgrade notification handler already declared");
            }
            notifications.computeIfAbsent(type, ignored -> new ArrayList<>()).add(handler);
            notificationHandler = identifier(ResourceLocation.parse(idText).withPrefix("upgrade_notifications/").toString());
        }

        private UpgradeNotifications.Listener compileNotifications() {
            if (notifications.isEmpty()) {
                return null;
            }
            var captured = new EnumMap<UpgradeNotifications.Type, List<UpgradeNotifications.Listener>>(
                    UpgradeNotifications.Type.class);
            notifications.forEach((type, listeners) -> captured.put(type, List.copyOf(listeners)));
            return (context, upgrade) -> {
                for (var callback : captured.getOrDefault(context.type(), List.of())) {
                    callback.onEvent(context, upgrade);
                }
            };
        }

        public FixedUpgradeBuilder recipeCheckHandler(String id) {
            return edit(() -> recipeCheckHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder startDataHandler(String id) {
            return edit(() -> startDataHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder startBusDataHandler(String id) {
            return edit(() -> startBusDataHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder tickDataHandler(String id) {
            return edit(() -> tickDataHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder finishDataHandler(String id) {
            return edit(() -> finishDataHandler = identifier(id), id);
        }

        public FixedUpgradeBuilder startCost(Object consume, Object durability) {
            return edit(() -> startCost = costs("start_cost", consume, durability), consume, durability);
        }

        public FixedUpgradeBuilder tickCost(Object consume, Object durability) {
            return edit(() -> tickCost = costs("tick_cost", consume, durability), consume, durability);
        }

        public FixedUpgradeBuilder component(String id, String value) {
            return edit(() -> components.put(id, value), id, value);
        }

        public FixedUpgradeBuilder componentNumber(String id, double value) {
            return edit(() -> components.put(id, value), id);
        }

        public FixedUpgradeBuilder componentBoolean(String id, boolean value) {
            return edit(() -> components.put(id, value), id);
        }

        public FixedUpgradeBuilder componentData(String id, Map<String, Object> value) {
            return edit(() -> components.put(id, Map.copyOf(value)), id, value);
        }

        public FixedUpgradeBuilder componentList(String id, List<Object> value) {
            return edit(() -> components.put(id, List.copyOf(value)), id, value);
        }

        public FixedUpgradeBuilder recipeModifier(String target, String io, String operation, Object value) {
            return recipeModifier(target, io, operation, value, false);
        }

        public FixedUpgradeBuilder recipeModifier(String target, String io, String operation, Object value, boolean affectChance) {
            return edit(
                    () -> modifiers.add(
                            new RecipeModifier(
                                    RecipeModifier.Target.parse(target),
                                    RecipeModifier.Io.parse(io),
                                    RecipeModifier.Operation.parse(operation),
                                    KubeJSNumbers.coefficient(value),
                                    affectChance)),
                    target,
                    io,
                    operation,
                    value);
        }

        public FixedUpgradeBuilder addModifier(RecipeModifier modifier) {
            return edit(() -> modifiers.add(modifier), modifier);
        }

        public FixedUpgradeBuilder addModifier(boolean stackAble, String modifierKey, RecipeModifier modifier) {
            return edit(
                    () -> fixedModifiers.add(new UpgradeModifierRule(stackAble, modifierKey, modifier)),
                    modifierKey,
                    modifier);
        }

        public FixedUpgradeBuilder addModifiers(List<RecipeModifier> modifiers) {
            return edit(() -> {
                Objects.requireNonNull(modifiers, "modifiers");
                for (var modifier : modifiers) {
                    addModifier(modifier);
                }
            }, modifiers);
        }

        private int integer(String field, Object value, int minimum) {
            return KubeJSNumbers.integer(value, field, minimum);
        }

        private ResourceLocation identifier(String value) {
            var result = value == null ? null : ResourceLocation.tryParse(value);
            if (result == null || result.getPath().isEmpty() || result.toString().length() > 256) {
                throw new IllegalArgumentException("Invalid upgrade identifier: " + value);
            }
            return result;
        }

        private void addId(Set<ResourceLocation> values, String value) {
            if (!values.add(identifier(value))) {
                throw new IllegalArgumentException("Duplicate upgrade restriction: " + value);
            }
        }

        private UpgradeStartCost costs(String field, Object consume, Object durability) {
            int wear = integer(field + ".durability", durability, 0);
            int count = integer(field + ".consume", consume, 0);
            if (wear > 0 && count > 0) {
                throw new IllegalArgumentException(field + " cannot consume items and durability together");
            }
            return new UpgradeStartCost(wear, count);
        }

        private void mutable() {
            registration.requireOpen();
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

        private final Thread owner = Thread.currentThread();
        private boolean open = true;
        private final List<Binding> bindings = new ArrayList<>();
        private final Set<ResourceLocation> supportedItems = new LinkedHashSet<>();

        private record Binding(ResourceLocation item, Map<String, Object> components, ResourceLocation type) {}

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
            var id = typeId(name);
            var builder = new FixedUpgradeBuilder(this, id == null ? name : id.toString(), "minecraft:air", true);
            if (id == null || localizedName == null) {
                builder.reject("Invalid upgrade type ID or missing localized name");
                return builder;
            }
            try {
                int maxStack = KubeJSNumbers.integer(stackLimit, "maxStack", 1);
                new UpgradeType(id, localizedName, level, maxStack, dynamicType, List.of());
                builder.localizedName = localizedName;
                builder.level = level;
                builder.maxStack = maxStack;
                builder.dynamicType = dynamicType;
                builder.maxCount(maxStack);
                definitions.add(builder);
            } catch (IllegalArgumentException invalid) {
                builder.reject(invalid.getMessage());
            }
            return builder;
        }

        private static ResourceLocation typeId(String name) {
            return name == null ? null : KubeJSRegistrationIds.parse(name.contains(":") ? name : "kubejs:" + name);
        }

        void bind(ItemStack stack, String type) {
            requireOpen();
            var id = typeId(type);
            if (stack == null || stack.isEmpty() || id == null) {
                RecipeRejections.warn("KubeJS upgrade", null, type, "bind", "Invalid item or upgrade type");
                return;
            }
            bindings.add(new Binding(stack.getItem().builtInRegistryHolder().key().location(), null, id));
        }

        void support(ItemStack stack) {
            requireOpen();
            if (stack == null || stack.isEmpty()) {
                RecipeRejections.warn("KubeJS upgrade", null, null, "support", "Missing supported item");
                return;
            }
            supportedItems.add(stack.getItem().builtInRegistryHolder().key().location());
        }

        UpgradeType registeredType(ResourceLocation id) {
            requireOpen();
            for (var builder : definitions) {
                if (builder.registeredType && builder.valid && builder.idText.equals(id.toString())) {
                    try {
                        return builder.compileType().type();
                    } catch (IllegalArgumentException | ArithmeticException invalid) {
                        builder.reject(invalid.getMessage());
                    }
                }
            }
            return null;
        }

        boolean supports(ResourceLocation item) {
            requireOpen();
            return supportedItems.contains(item) || bindings.stream()
                    .anyMatch(binding -> binding.item().equals(item) && registeredType(binding.type()) != null);
        }

        /** Starts one fixed item upgrade definition in the KubeJS server script. */
        public FixedUpgradeBuilder fixedUpgrade(String item, String id) {
            requireOpen();
            var builder = new FixedUpgradeBuilder(this, id, item, false);
            var itemId = item == null ? null : ResourceLocation.tryParse(item);
            if (KubeJSRegistrationIds.parse(id) == null || itemId == null || itemId.getPath().isEmpty()) {
                builder.reject("Invalid fixed upgrade ID or item");
            } else {
                definitions.add(builder);
            }
            return builder;
        }

        public void dynamic(String id, DynamicUpgrades.Evaluator handler) {
            put("dynamic", dynamic, id, handler);
        }

        public void recipeCheck(String id, UpgradeRecipeChecks.Checker handler) {
            put("checks", checks, id, handler);
        }

        public void lifecycle(String id, UpgradeEvents.Listener handler) {
            put("events", events, id, handler);
        }

        public void notification(String id, UpgradeNotifications.Listener handler) {
            put("notifications", notifications, id, handler);
        }

        public void startItemData(String id, UpgradeItemData.Preparer handler) {
            put("itemData", itemData, id, handler);
        }

        public void startBusData(String id, UpgradeBusData.Preparer handler) {
            put("busData", busData, id, handler);
        }

        public void runtimeData(String id, UpgradeRuntimeData.Preparer handler) {
            put("runtimeData", runtimeData, id, handler);
        }

        private <T> void put(String kind, Map<ResourceLocation, T> handlers, String text, T handler) {
            requireOpen();
            ResourceLocation id = KubeJSRegistrationIds.parse(text);
            if (id == null || handler == null || handlers.containsKey(id)) {
                RecipeRejections.warn(
                        "KubeJS upgrade handler",
                        null,
                        text,
                        "register " + kind,
                        id == null || handler == null ? "Invalid ID or callback" : "Duplicate handler ID");
                return;
            }
            handlers.put(id, handler);
        }

        public UpgradeScriptHandlers.Declarations snapshot() {
            requireOpen();
            close();
            var compiled = new ArrayList<UpgradeScriptHandlers.Candidate>();
            for (var builder : definitions) {
                if (!builder.valid) {
                    continue;
                }
                if (builder.typeBuilder && !builder.registeredType) {
                    builder.reject("Upgrade type must call buildAndRegister");
                    continue;
                }
                try {
                    var type = builder.typeBuilder ? builder.compileType() : null;
                    var effect = type != null ? type.template() : builder.compile();
                    var id = effect.effect().id();
                    if (!builder.typeBuilder && (!builder.descriptions.isEmpty() || builder.descriptionHandler != null || builder.busDescriptionHandler != null)) {
                        type = new UpgradeScriptType(
                                new UpgradeType(id, id.toString(), 0, 256, false, builder.descriptions),
                                effect,
                                builder.descriptionHandler,
                                builder.busDescriptionHandler);
                    }
                    compiled.add(
                            new UpgradeScriptHandlers.Candidate(
                                    effect,
                                    type,
                                    !builder.typeBuilder,
                                    builder.inlineEffect,
                                    builder.compileNotifications()));
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    builder.reject(invalid.getMessage());
                }
            }
            var capturedBindings = bindings.stream()
                    .map(binding -> new UpgradeScriptHandlers.Binding(binding.item(), binding.components(), binding.type()))
                    .toList();
            return new UpgradeScriptHandlers.Declarations(
                    dynamic,
                    checks,
                    events,
                    itemData,
                    busData,
                    runtimeData,
                    notifications,
                    compiled,
                    capturedBindings,
                    supportedItems);
        }

        void close() {
            if (ACTIVE.get() == this) {
                ACTIVE.remove();
            }
            open = false;
        }
    }
}
