package com.lw.modularmachine.integration.kubejs.lifecycle;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeCommandActions;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.integration.kubejs.KubeJSRegistrationIds;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.event.KubeEvent;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Each listener, policy or completed command claims its ID only after
 * validation. A bad declaration leaves the rest of the registration event
 * intact.
 */
public final class KubeJSRecipeLifecycleRegistration implements KubeEvent {

    private static final Set<RecipeLifecycleEvents.Type> DEFAULT_TYPES = Set
            .of(RecipeLifecycleEvents.Type.STARTED, RecipeLifecycleEvents.Type.FINISHED);

    private final Map<ResourceLocation, Handler> handlers = new LinkedHashMap<>();
    private final Map<ResourceLocation, RecipeLifecycleEvents.FailurePolicy> failurePolicies = new LinkedHashMap<>();
    private final Set<ResourceLocation> identifiers = new LinkedHashSet<>();
    private final Thread registrationThread = Thread.currentThread();
    private final Map<ResourceLocation, RecipeCommandActions.Action> commands = new LinkedHashMap<>();
    private boolean open = true;

    public void onEvent(String text, RecipeLifecycleEvents.Listener listener) {
        add(text, DEFAULT_TYPES, listener);
    }

    public void onType(String text, RecipeLifecycleEvents.Type type, RecipeLifecycleEvents.Listener listener) {
        add(text, type == null ? Set.of() : Set.of(type), listener);
    }

    public void onEvent(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        addFiltered(id, machine, null, DEFAULT_TYPES, false, listener);
    }

    public void onType(String id, String machine, RecipeLifecycleEvents.Type type, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, null, type, listener);
    }

    public void onType(String id, String machine, String recipe, RecipeLifecycleEvents.Type type, RecipeLifecycleEvents.Listener listener) {
        addFiltered(id, machine, recipe, type == null ? Set.of() : Set.of(type), false, listener);
    }

    public void onRecipeStart(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onRecipeStart(id, machine, null, listener);
    }

    public void onRecipeStart(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, recipe, RecipeLifecycleEvents.Type.STARTED, listener);
    }

    public void onRecipeTick(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onRecipeTick(id, machine, null, listener);
    }

    public void onRecipeTick(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, recipe, RecipeLifecycleEvents.Type.TICK, listener);
    }

    public void onRecipeFinish(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onRecipeFinish(id, machine, null, listener);
    }

    public void onRecipeFinish(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, recipe, RecipeLifecycleEvents.Type.FINISHED, listener);
    }

    public void onRecipeDiscarded(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onRecipeDiscarded(id, machine, null, listener);
    }

    public void onRecipeDiscarded(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, recipe, RecipeLifecycleEvents.Type.DISCARDED, listener);
    }

    public void onResourceFailureEvent(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onResourceFailureEvent(id, machine, null, listener);
    }

    public void onResourceFailureEvent(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, recipe, RecipeLifecycleEvents.Type.RESOURCE_FAILURE, listener);
    }

    public void onMachineTick(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onType(id, machine, RecipeLifecycleEvents.Type.MACHINE_TICK, listener);
    }

    public void onFactoryRecipeStart(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onFactoryRecipeStart(id, machine, null, listener);
    }

    public void onFactoryRecipeStart(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        addFiltered(id, machine, recipe, Set.of(RecipeLifecycleEvents.Type.STARTED), true, listener);
    }

    public void onFactoryRecipeFinish(String id, String machine, RecipeLifecycleEvents.Listener listener) {
        onFactoryRecipeFinish(id, machine, null, listener);
    }

    public void onFactoryRecipeFinish(String id, String machine, String recipe, RecipeLifecycleEvents.Listener listener) {
        addFiltered(id, machine, recipe, Set.of(RecipeLifecycleEvents.Type.FINISHED), true, listener);
    }

    private void addFiltered(String id, String machineText, String recipeText, Set<RecipeLifecycleEvents.Type> types, boolean factoryOnly, RecipeLifecycleEvents.Listener listener) {
        requireOpen();
        var machine = identifier(machineText);
        var recipe = recipeFilter(recipeText);
        if (machine == null || recipeText != null && recipe == null) {
            reject(id, "invalid machine or recipe filter");
            return;
        }
        if (listener == null || types.contains(RecipeLifecycleEvents.Type.MACHINE_TICK) && recipe != null) {
            reject(id, "missing listener or recipe filter on a machine tick");
            return;
        }
        add(id, types, context -> {
            if (!context.machine().equals(machine) || factoryOnly && !context.factory()) {
                return;
            }
            if (recipe != null && context.before().stream().noneMatch(run -> run.recipeId().equals(recipe)) && context.after().stream().noneMatch(run -> run.recipeId().equals(recipe))) {
                return;
            }
            listener.onEvent(context);
        });
    }

    private static ResourceLocation identifier(String text) {
        var id = text == null ? null : ResourceLocation.tryParse(text);

        return id == null || id.getPath().isEmpty() ? null : id;
    }

    private static ResourceLocation recipeFilter(String text) {
        var id = identifier(text);
        if (id != null && text.indexOf(':') < 0) {
            return ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, id.getPath());
        }
        return id;
    }

    private static void reject(String id, String reason) {
        ModularMachine.LOGGER.warn("Skipping KubeJS recipe lifecycle declaration {} ({})", id, reason);
    }

    private boolean claim(String text, ResourceLocation id) {
        if (id == null) {
            reject(text, "expected a bounded kubejs ID");
            return false;
        }
        if (!KubeJSRegistrationIds.claim(identifiers, id)) {
            reject(text, "duplicate ID");
            return false;
        }

        return true;
    }

    public void onResourceFailure(String text, RecipeLifecycleEvents.FailurePolicy policy) {
        requireOpen();
        if (policy == null) {
            reject(text, "missing failure policy");
            return;
        }
        ResourceLocation id = KubeJSRegistrationIds.parse(text);
        if (claim(text, id)) {
            failurePolicies.put(id, policy);
        }
    }

    public void onResourceFailure(String id, String machine, RecipeLifecycleEvents.FailurePolicy policy) {
        onResourceFailure(id, machine, null, policy);
    }

    public void onResourceFailure(String id, String machineText, String recipeText, RecipeLifecycleEvents.FailurePolicy policy) {
        requireOpen();
        var machine = identifier(machineText);
        var recipe = recipeFilter(recipeText);
        if (machine == null || recipeText != null && recipe == null || policy == null) {
            reject(id, "invalid machine or recipe filter or missing failure policy");
            return;
        }
        onResourceFailure(id, context -> {
            if (!context.machine().equals(machine) || recipe != null && !context.run().recipeId().equals(recipe)) {
                return RecipeLifecycleEvents.FailureDecision.DEFAULT;
            }
            return policy.decide(context);
        });
    }

    private void add(String text, Set<RecipeLifecycleEvents.Type> types, RecipeLifecycleEvents.Listener listener) {
        requireOpen();
        if (listener == null || types.isEmpty()) {
            reject(text, "missing listener or event type");
            return;
        }
        ResourceLocation id = KubeJSRegistrationIds.parse(text);
        if (claim(text, id)) {
            handlers.put(id, new Handler(id, types, listener));
        }
    }

    public CommandBuilder onStartedCommand(String id, String machine, String command) {
        return command(id, machine, RecipeLifecycleEvents.Type.STARTED, 1, command);
    }

    public CommandBuilder onTickCommand(String id, String machine, int interval, String command) {
        return command(id, machine, RecipeLifecycleEvents.Type.TICK, interval, command);
    }

    public CommandBuilder onFinishedCommand(String id, String machine, String command) {
        return command(id, machine, RecipeLifecycleEvents.Type.FINISHED, 1, command);
    }

    private CommandBuilder command(String text, String machine, RecipeLifecycleEvents.Type type, int interval, String command) {
        requireOpen();
        return new CommandBuilder(text, machine, type, interval, command);
    }

    private void requireOpen() {
        if (Thread.currentThread() != registrationThread) {
            throw new IllegalStateException("Recipe lifecycle registration used outside its creating thread");
        }
        if (!open) {
            throw new IllegalStateException("Recipe lifecycle registration is closed");
        }
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public void seal() {
        requireOpen();
        open = false;
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public List<RecipeCommandActions.Action> commands() {
        return commands.values().stream().sorted(Comparator.comparing(action -> action.id().toString())).toList();
    }

    public final class CommandBuilder {

        private final ResourceLocation id, machine;
        private final RecipeLifecycleEvents.Type type;
        private final int interval;
        private final String command;
        private Optional<ResourceLocation> recipe = Optional.empty();
        private RecipeCommandActions.Source source = RecipeCommandActions.Source.CONTROLLER;
        private int permission = 2;
        private boolean rejected;
        private boolean built;

        private CommandBuilder(String text, String machine, RecipeLifecycleEvents.Type type, int interval, String command) {
            this.id = KubeJSRegistrationIds.parse(text);
            this.machine = identifier(machine);
            this.type = type;
            this.interval = interval;
            this.command = command;
            if (id == null || this.machine == null || command == null) {
                reject(text, "invalid command ID, machine ID or missing command");
                rejected = true;
            }
        }

        private void editable() {
            requireOpen();
            if (built) {
                throw new IllegalStateException("Recipe command already built");
            }
        }

        public CommandBuilder recipe(String id) {
            editable();
            if (!rejected) {
                recipe = Optional.ofNullable(identifier(id));
                if (recipe.isEmpty()) {
                    rejectCommand("invalid command recipe ID");
                }
            }
            return this;
        }

        public CommandBuilder source(String value) {
            editable();
            if (!rejected) {
                try {
                    source = RecipeCommandActions.Source.valueOf(value == null ? "" : value.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException invalid) {
                    rejectCommand("expected command source controller or owner");
                }
            }
            return this;
        }

        public CommandBuilder permissionLevel(int value) {
            editable();
            if (!rejected) {
                if (value < 0 || value > 2) {
                    rejectCommand("command permission must be between 0 and 2");
                } else {
                    permission = value;
                }
            }
            return this;
        }

        // A typo must never turn into an executable command with the default source,
        // permission or an unrestricted recipe filter, even after further edits.
        private void rejectCommand(String reason) {
            rejected = true;
            reject(id.toString(), reason);
        }

        public void build() {
            editable();
            built = true;
            if (rejected) {
                return;
            }
            try {
                var action = new RecipeCommandActions.Action(id, machine, recipe, type, interval, command, source, permission);
                if (claim(id.toString(), id)) {
                    commands.put(id, action);
                }
            } catch (IllegalArgumentException invalid) {
                rejectCommand(invalid.getMessage());
            }
        }
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public List<Handler> snapshot() {
        var result = new ArrayList<>(handlers.values());
        result.sort(Comparator.comparing(handler -> handler.id().toString()));

        return List.copyOf(result);
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public List<FailurePolicy> failurePolicies() {
        var result = new ArrayList<FailurePolicy>(failurePolicies.size());
        failurePolicies.entrySet().stream().sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .forEach(entry -> result.add(new FailurePolicy(entry.getKey(), entry.getValue())));

        return List.copyOf(result);
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public record Handler(
                          ResourceLocation id,
                          Set<RecipeLifecycleEvents.Type> types,
                          RecipeLifecycleEvents.Listener listener) {

        /** Internal integration bridge; unavailable to scripts. */
        @HideFromJS
        public Handler {
            types = Set.copyOf(types);
        }
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public record FailurePolicy(ResourceLocation id, RecipeLifecycleEvents.FailurePolicy policy) {}
}
