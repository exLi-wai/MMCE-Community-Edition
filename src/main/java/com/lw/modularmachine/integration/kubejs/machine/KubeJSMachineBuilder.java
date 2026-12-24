package com.lw.modularmachine.integration.kubejs.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.structure.StructureBlockCheck;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.structure.StructureScriptChecks;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionConfig;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionFiles;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionScripts;
import com.lw.modularmachine.machine.structure.definition.MachineSettings;
import com.lw.modularmachine.machine.structure.definition.StructureModifierDefinition;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Configuration-owned machine identities with closed script declarations. */
public final class KubeJSMachineBuilder {

    private static final ThreadLocal<Session> ACTIVE = new ThreadLocal<>();
    private final Session session;
    private final ResourceLocation id;
    private final JsonObject source;
    private final JsonObject original;
    private final KubeJSBlockArrayBuilder array;
    private final List<RecipeModifier> modifiers = new ArrayList<>();
    private final List<FactoryThreadPreset.Thread> threads = new ArrayList<>();
    private Boolean parallelizable;
    private Integer maximumParallelism, threadLimit;
    private Integer internalParallelism, energyTransfer;
    private int extraThreads = -1;
    private boolean explicitThreads;
    private Boolean requiresBlueprint;
    private RecipeFailureAction failureAction;
    private String prefix;
    private final List<KubeJSMultiBlockModifierBuilder> addedModifiers = new ArrayList<>();
    private KubeJSBlockArrayBuilder lastModifier;
    private boolean built;

    private KubeJSMachineBuilder(Session session, ResourceLocation id, JsonObject source) {
        this.session = session;
        this.id = id;
        this.source = source.deepCopy();
        original = source.deepCopy();
        array = new KubeJSBlockArrayBuilder(this, source.getAsJsonArray("parts"));
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public static Session begin() {
        if (ACTIVE.get() != null) {
            throw new IllegalStateException("Nested machine declaration session");
        }
        var session = new Session();
        ACTIVE.set(session);
        return session;
    }

    private static Session active() {
        var session = ACTIVE.get();
        if (session == null) {
            throw new IllegalStateException("Machine declarations require server script loading");
        }
        session.requireOpen();
        return session;
    }

    public static KubeJSMachineBuilder registerMachine(String registryName, String localizedName) {
        var session = active();
        MachineDefinition.requireTranslationKey(identifier(registryName), localizedName);
        var builder = session.builder(registryName);
        builder.mutable();
        builder.source.addProperty("translation_key", localizedName);
        return builder;
    }

    public static KubeJSMachineBuilder registerMachine(String registryName, String localizedName, boolean hasFactory, boolean factoryOnly) {
        return registerMachine(registryName, localizedName).setHasFactory(hasFactory).setFactoryOnly(factoryOnly);
    }

    public static KubeJSMachineBuilder registerMachine(String registryName, String localizedName, boolean requiresBlueprint, String failureAction, int color) {
        return registerMachine(registryName, localizedName).setRequiresBlueprint(requiresBlueprint)
                .setFailureAction(failureAction).setColor(color);
    }

    public static KubeJSMachineBuilder registerMachine(String registryName, String localizedName, boolean requiresBlueprint, String failureAction, int color, boolean hasFactory, boolean factoryOnly) {
        return registerMachine(registryName, localizedName, requiresBlueprint, failureAction, color)
                .setHasFactory(hasFactory).setFactoryOnly(factoryOnly);
    }

    public static KubeJSMachineBuilder getBuilder(String registryName) {
        return active().builder(registryName);
    }

    public KubeJSBlockArrayBuilder getBlockArray() {
        mutable();
        return array;
    }

    public KubeJSBlockArrayBuilder getBlockArrayBuilder() {
        return getBlockArray();
    }

    public KubeJSMachineBuilder setParallelizable(boolean value) {
        mutable();
        parallelizable = value;
        return this;
    }

    public KubeJSMachineBuilder setMaxParallelism(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("Maximum parallelism must be positive");
        }
        mutable();
        maximumParallelism = value;
        return this;
    }

    public KubeJSMachineBuilder setInternalParallelism(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Internal parallelism cannot be negative");
        }
        mutable();
        internalParallelism = value;
        return this;
    }

    public KubeJSMachineBuilder setMaxThreads(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Maximum threads outside supported range");
        }
        mutable();
        extraThreads = value;
        threadLimit = null;
        return this;
    }

    public KubeJSMachineBuilder setMaximumTotalThreads(int value) {
        mutable();
        if (value < 0)
            throw new IllegalArgumentException("Maximum threads cannot be negative");
        threadLimit = value;
        extraThreads = -1;
        return this;
    }

    public KubeJSMachineBuilder setEnergyTransfer(int value) {
        mutable();
        if (value < 1)
            throw new IllegalArgumentException("Energy transfer must be positive");
        energyTransfer = value;
        return this;
    }

    public KubeJSMachineBuilder addModifier(RecipeModifier... rules) {
        mutable();
        modifiers.addAll(List.of(rules));
        return this;
    }

    public KubeJSMachineBuilder clearThreads() {
        mutable();
        threads.clear();
        explicitThreads = true;
        return this;
    }

    public KubeJSMachineBuilder addCoreThread(KubeJSFactoryRecipeThread thread) {
        return addThread(thread, true);
    }

    public KubeJSMachineBuilder addThread(KubeJSFactoryRecipeThread thread) {
        return addThread(thread, false);
    }

    private KubeJSMachineBuilder addThread(KubeJSFactoryRecipeThread thread, boolean core) {
        mutable();
        var captured = thread.capture(core, id);
        if (threads.stream().anyMatch(existing -> existing.id().equals(captured.id()))) {
            throw new IllegalArgumentException("Duplicate factory thread " + captured.id());
        }
        threads.add(captured);
        return this;
    }

    private MachineSettings.Overrides settings() {
        return new MachineSettings.Overrides(
                parallelizable,
                internalParallelism,
                maximumParallelism,
                threadLimit,
                extraThreads,
                explicitThreads,
                threads,
                modifiers,
                requiresBlueprint,
                failureAction,
                prefix,
                energyTransfer);
    }

    public KubeJSMachineBuilder addSingleBlockModifier(int x, int y, int z, Object block, String description, RecipeModifier... rules) {
        mutable();
        var group = KubeJSMultiBlockModifierBuilder.newBuilder()
                .setBlockArray(KubeJSBlockArrayBuilder.newBuilder().addBlock(x, y, z, block)).addModifier(rules)
                .description(description);
        addMultiBlockModifier(group);
        lastModifier = group.blocks();
        return this;
    }

    public KubeJSMachineBuilder addMultiBlockModifier(KubeJSMultiBlockModifierBuilder modifier) {
        mutable();
        addedModifiers.add(Objects.requireNonNull(modifier, "modifier"));
        return this;
    }

    public KubeJSMachineBuilder setNBT(CompoundTag data) {
        lastArray().setNBT(data);
        return this;
    }

    public KubeJSMachineBuilder setPreviewNBT(CompoundTag data) {
        lastArray().setPreviewNBT(data);
        return this;
    }

    public KubeJSMachineBuilder setBlockChecker(StructureBlockCheck checker) {
        lastArray().setBlockChecker(checker);
        return this;
    }

    private KubeJSBlockArrayBuilder lastArray() {
        mutable();
        return lastModifier == null ? array : lastModifier;
    }

    public KubeJSMachineBuilder setRequiresBlueprint(boolean value) {
        mutable();
        requiresBlueprint = value;
        return this;
    }

    public KubeJSMachineBuilder setFailureAction(String action) {
        mutable();
        failureAction = RecipeFailureAction.parse(action);
        return this;
    }

    public KubeJSMachineBuilder setColor(int value) {
        mutable();
        if ((value & ~0xFFFFFF) != 0) {
            throw new IllegalArgumentException("Machine color must be RGB");
        }
        source.addProperty("color", String.format(Locale.ROOT, "%06X", value));
        source.remove("machine_color");
        return this;
    }

    public KubeJSMachineBuilder setHasFactory(boolean value) {
        mutable();
        if (registration().hasFactory() != value) {
            throw new IllegalArgumentException(
                    "Factory registration is fixed at startup; change the machine file or ControllerBuilder.setRoles in startup_scripts and restart both sides");
        }
        return this;
    }

    public KubeJSMachineBuilder setFactoryOnly(boolean value) {
        mutable();
        if (registration().factoryOnly() != value) {
            throw new IllegalArgumentException(
                    "Controller registration is fixed at startup; change the machine file or ControllerBuilder.setRoles in startup_scripts and restart both sides");
        }
        return this;
    }

    private DedicatedControllerCatalog.Machine registration() {
        return DedicatedControllerCatalog.machines().stream().filter(machine -> machine.id().equals(id)).findFirst()
                .orElseThrow();
    }

    public KubeJSMachineBuilder setControllerBoundingBox(AABB value) {
        mutable();
        var box = new JsonArray();
        for (double coordinate : new double[] { value.minX, value.minY, value.minZ, value.maxX, value.maxY, value.maxZ }) {
            box.add(coordinate);
        }
        source.add("controller_bounding_box", box);
        source.remove("controller-bounding-box");
        return this;
    }

    public KubeJSMachineBuilder setMachinePrefix(String value) {
        mutable();
        if (value == null || value.length() > 512) {
            throw new IllegalArgumentException("Machine prefix exceeds 512 characters");
        }
        prefix = value;
        return this;
    }

    public KubeJSMachineBuilder build() {
        mutable();
        session.capture(this);
        built = true;
        return this;
    }

    void mutable() {
        session.requireOpen();
        if (built) {
            throw new IllegalStateException("Machine builder already built: " + id);
        }
    }

    String partId(BlockPos offset) {
        return array.partId(offset);
    }

    static ResourceLocation identifier(String text) {
        return text.indexOf(':') < 0 ? ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, text) : ResourceLocation
                .parse(text);
    }

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public static final class Session {

        private final Thread owner = Thread.currentThread();
        private final String conditionPrefix = UUID.randomUUID().toString();
        private final Map<ResourceLocation, KubeJSMachineBuilder> builders = new LinkedHashMap<>();
        private final Map<ResourceLocation, MachineDefinitionScripts.Declaration> declarations = new LinkedHashMap<>();
        private final Map<String, StructureScriptChecks.Condition> conditions = new LinkedHashMap<>();
        private Map<ResourceLocation, JsonObject> configurations;
        private boolean closed;

        private Session() {}

        void requireOpen() {
            if (closed || Thread.currentThread() != owner || ACTIVE.get() != this) {
                throw new IllegalStateException("Machine declaration session is closed or used outside its creating thread");
            }
        }

        private KubeJSMachineBuilder builder(String text) {
            requireOpen();
            var id = identifier(text);
            MachineDefinitionScripts.requireRegistered(id);
            return builders.computeIfAbsent(id, key -> {
                var source = configurations().get(key);
                if (source == null) {
                    throw new IllegalArgumentException("Missing configuration machine " + key);
                }
                return new KubeJSMachineBuilder(this, key, source);
            });
        }

        private Map<ResourceLocation, JsonObject> configurations() {
            if (configurations != null) {
                return configurations;
            }
            var root = MachineDefinitionConfig.directory();
            try {
                var files = MachineDefinitionFiles.jsonFiles(root);
                var variables = MachineDefinitionFiles.readVariables(root, files);
                var values = new LinkedHashMap<ResourceLocation, JsonObject>();
                long totalBytes = 0;
                for (var file : files) {
                    if (MachineDefinitionFiles.variable(file)) {
                        continue;
                    }
                    var id = MachineDefinitionConfig.id(root.relativize(file));
                    var bytes = MachineDefinitionFiles.read(file);
                    totalBytes = Math.addExact(totalBytes, bytes.length);
                    if (totalBytes > MachineDefinitionFiles.MAX_TOTAL_BYTES) {
                        throw new IllegalArgumentException("Machine declarations exceed the directory size budget");
                    }
                    var json = MachineDefinitionFiles.parse(bytes, file.toString());
                    if (values.put(id, variables.expand(json, file.toString())) != null) {
                        throw new IllegalArgumentException("Duplicate configuration machine " + id);
                    }
                }
                configurations = Map.copyOf(values);
                return configurations;
            } catch (IOException invalid) {
                throw new IllegalStateException("Cannot read machine declarations", invalid);
            }
        }

        String condition(StructureScriptChecks.Condition condition) {
            requireOpen();
            String key = conditionPrefix + "/" + conditions.size();
            conditions.put(key, condition);
            return key;
        }

        private void capture(KubeJSMachineBuilder builder) {
            var result = builder.source.deepCopy();
            var groups = new ArrayList<StructureModifierDefinition.Group>();
            for (var modifier : builder.addedModifiers) {
                groups.add(modifier.capture(builder, this, groups.size()));
            }
            result.add("parts", builder.array.capture(this));
            var changed = new JsonObject();
            var removed = new HashSet<String>();
            for (var entry : result.entrySet()) {
                if (!entry.getValue().equals(builder.original.get(entry.getKey()))) {
                    changed.add(entry.getKey(), entry.getValue().deepCopy());
                }
            }
            for (String key : builder.original.keySet()) {
                if (!result.has(key)) {
                    removed.add(key);
                }
            }
            declarations
                    .put(builder.id, new MachineDefinitionScripts.Declaration(changed, removed, builder.settings(), groups));
        }

        /** Internal integration bridge; unavailable to scripts. */
        @HideFromJS
        public void closeAndPublish() {
            requireOpen();
            for (var builder : builders.values()) {
                if (!builder.built) {
                    capture(builder);
                }
            }
            MachineDefinitionScripts.stage(declarations, conditions);
            closed = true;
            ACTIVE.remove();
        }

        /** Internal integration bridge; unavailable to scripts. */
        @HideFromJS
        public void abort() {
            if (Thread.currentThread() != owner) {
                throw new IllegalStateException("Machine declaration abort outside creating thread");
            }
            closed = true;
            if (ACTIVE.get() == this) {
                ACTIVE.remove();
            }
        }
    }
}
