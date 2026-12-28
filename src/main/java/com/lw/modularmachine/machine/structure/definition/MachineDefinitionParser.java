package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.machine.appearance.MachineComponentType;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.controller.registration.ControllerStartup;
import com.lw.modularmachine.machine.controller.registration.MachineControllerRegistrationFlags;
import com.lw.modularmachine.machine.orientation.OrientationCompilation;
import com.lw.modularmachine.machine.orientation.OrientationPolicy;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.Part;
import com.lw.modularmachine.machine.structure.definition.MachinePartParser.InvalidBlockId;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.lw.modularmachine.machine.structure.definition.MachineDefinition.validBox;
import static com.lw.modularmachine.machine.structure.definition.MachineDefinitionJson.*;

/**
 * JSON validation, reference capture and snapshot-only compilation of machine
 * declarations.
 */
public final class MachineDefinitionParser {

    private MachineDefinitionParser() {}

    /** Internal shared startup and reload validation, including generated keys. */
    public static String translationKey(ResourceLocation id, JsonObject root) {
        try {
            if (!root.has("translation_key")) {
                return MachineDefinition.defaultTranslationKey(id);
            }
            String key = string(root.get("translation_key"), id + ": $.translation_key");

            return MachineDefinition.requireTranslationKey(id, key);
        } catch (IllegalArgumentException invalid) {
            throw new JsonParseException(invalid.getMessage(), invalid);
        }
    }

    /**
     * Server-thread convenience entry point; resource reload uses an explicit
     * snapshot.
     */
    public static MachineDefinition parse(ResourceLocation id, JsonObject root) {
        var snapshot = StateOrientationAdapters.capture(blockReferences(Map.of(id, root)));
        return parse(id, root, snapshot);
    }

    /**
     * Pure parsing/compilation: no registry, world, Block.rotate, or property
     * parser calls.
     */
    public static MachineDefinition parse(ResourceLocation id, JsonObject root, StateOrientationAdapters.RegistrySnapshot snapshot) {
        return parse(id, root, snapshot, MachineDefinitionDefaults.capture());
    }

    public static MachineDefinition parse(ResourceLocation id, JsonObject root, StateOrientationAdapters.RegistrySnapshot snapshot, MachineDefinitionDefaults defaults) {
        Objects.requireNonNull(defaults, "defaults");
        String path = id + ": $";
        header(root, path);
        var settings = MachineSettingsJson.resolve(root, path, MachineDefinitionScripts.overrides(id));
        String translation = translationKey(id, root);
        MachinePartParser.checkAlternativeBudget(Map.of(id, root));
        OrientationPolicy policy = orientationPolicy(root, path);
        List<Part> parts = MachinePartParser.parse(id, parts(root, path), path + ".parts", snapshot, false);
        var dynamicPatterns = DynamicPatternDefinition.parse(id, root, policy, snapshot);
        var structureModifiers = StructureModifierDefinition.parse(id, root, parts, snapshot);
        validateTransfer(settings.energyTransfer(), id, parts, dynamicPatterns, structureModifiers);
        var compilation = OrientationCompilation.compile(id, policy, parts, structureModifiers);
        int allowedMask = compilation.allowedMask();
        for (var pattern : dynamicPatterns) {
            allowedMask &= pattern.allowedOrientationMask();
        }
        if (allowedMask == 0) {
            throw error(path + ".dynamic_patterns", "No common representable orientation for all dynamic templates");
        }
        compilation = compilation.restrict(allowedMask);
        boolean hideComponentsWhenFormed = booleanAlias(
                root,
                "hide_components_when_formed",
                "hide-components-when-formed",
                false,
                path);
        AABB controllerBoundingBox = boundingBoxAlias(root, "controller_bounding_box", "controller-bounding-box", path);
        var registrationFlags = ControllerStartup.roles(id, MachineControllerRegistrationFlags.parse(root, path));

        return new MachineDefinition(
                id,
                translation,
                parts,
                settings.energyTransfer(),
                policy,
                compilation,
                settings.factory(),
                settings.modifiers(),
                structureModifiers,
                settings.internalParallelism(),
                settings.maximum(defaults),
                settings.requiresBlueprint(),
                registrationFlags.factoryOnly(),
                machineColor(root, path, defaults.casingColor()),
                hideComponentsWhenFormed,
                controllerBoundingBox,
                dynamicPatterns,
                Map.of(),
                null,
                hiddenComponentTypes(root, path),
                registrationFlags.hasFactory(),
                settings.parallelizable() == null ? defaults.parallelizable() : settings.parallelizable(),
                settings.maximumThreads(defaults),
                settings.prefix(),
                settings.failureAction());
    }

    /**
     * Collect requested literals off-thread; capture subsequently parses only those
     * literals on-thread.
     */
    public static List<StateOrientationAdapters.BlockReference> blockReferences(Map<ResourceLocation, ? extends JsonElement> roots) {
        return collectReferences(roots).references();
    }

    /** Reject malformed candidates before an editor writes the definition back to disk. */
    public static List<StateOrientationAdapters.BlockReference> blockReferencesForWrite(Map<ResourceLocation, ? extends JsonElement> roots) {
        return collectReferences(roots, InvalidBlockId.REJECT).references();
    }

    record ReferenceCollection(
                               List<StateOrientationAdapters.BlockReference> references,
                               MachinePartParser.DefinitionCost cost) {}

    static ReferenceCollection collectReferences(Map<ResourceLocation, ? extends JsonElement> roots) {
        return collectReferences(roots, InvalidBlockId.SKIP);
    }

    private static ReferenceCollection collectReferences(Map<ResourceLocation, ? extends JsonElement> roots, InvalidBlockId invalid) {
        var cost = MachinePartParser.checkAlternativeBudget(roots);
        List<StateOrientationAdapters.BlockReference> result = new ArrayList<>();
        MachinePartParser.visitDeclarations(roots, (part, partPath, blockPath) -> {
            MachinePartParser.partFields(part, partPath);
            if (!part.has("block") || MachinePartParser.candidateHatch(part) != null) {
                return;
            }
            JsonObject required = part
                    .has("properties") ? object(part.get("properties"), partPath + ".properties") : new JsonObject();
            var requested = new ArrayList<StateOrientationAdapters.PropertyReference>();
            for (var property : MachinePartParser.propertyOptions(required, partPath + ".properties").entrySet()) {
                for (String literal : property.getValue()) {
                    requested.add(
                            new StateOrientationAdapters.PropertyReference(
                                    property.getKey(),
                                    literal,
                                    partPath + ".properties." + property.getKey()));
                }
            }
            var literals = List.copyOf(requested);
            for (var blockId : MachinePartParser.blockIds(part, blockPath, invalid)) {
                result.add(new StateOrientationAdapters.BlockReference(blockId, partPath, literals));
            }
        });
        return new ReferenceCollection(List.copyOf(result), cost);
    }

    static OrientationPolicy orientationPolicy(JsonObject root, String path) {
        OrientationPolicy policy = OrientationPolicy.HORIZONTAL;
        if (root.has("orientation")) {
            JsonObject orientation = object(root.get("orientation"), path + ".orientation");
            fields(orientation, path + ".orientation", "policy");
            try {
                policy = OrientationPolicy.parse(string(orientation.get("policy"), path + ".orientation.policy"));
            } catch (IllegalArgumentException exception) {
                throw error(path + ".orientation.policy", exception.getMessage());
            }
        }
        return policy;
    }

    private static void validateTransfer(int transfer, ResourceLocation id, List<Part> parts, List<DynamicPatternDefinition> dynamicPatterns, List<StructureModifierDefinition> modifiers) {
        if (transfer > 0) {
            var positions = new HashSet<String>();
            for (HatchKind kind : new HatchKind[] { HatchKind.ENERGY_INPUT, HatchKind.ENERGY_OUTPUT }) {
                var candidates = new HashSet<String>();
                int required = 0;
                for (var part : parts) {
                    if (!part.rule().declaresHatch(kind)) {
                        continue;
                    }
                    candidates.add(part.id());
                    if (part.rule().requiresHatch(kind)) {
                        required++;
                    }
                }
                if (required > 1) {
                    throw new IllegalArgumentException(id + ": Energy transfer allows only one base port of each kind");
                }
                for (var modifier : modifiers) {
                    if (modifier.allowReplacement()) {
                        for (var part : modifier.conditions()) {
                            if (part.rule().declaresHatch(kind)) {
                                candidates.add(part.id());
                            }
                        }
                    }
                }
                if (candidates.isEmpty()) {
                    throw new IllegalArgumentException(id + ": Energy transfer needs a fixed candidate for " + kind);
                }
                positions.addAll(candidates);
            }
            if (positions.size() < 2) {
                throw new IllegalArgumentException(id + ": Energy transfer requires distinct input and output positions");
            }
            if (dynamicPatterns.stream().flatMap(pattern -> pattern.declarationParts().stream())
                    .anyMatch(part -> part.rule().declaresHatch(HatchKind.ENERGY_INPUT) || part.rule().declaresHatch(HatchKind.ENERGY_OUTPUT))) {
                throw new IllegalArgumentException(
                        id + ": Energy transfer requires its single input and output in fixed parts");
            }
        }
    }

    static int header(JsonObject root, String path) {
        // The pose space is selected by the orientation field only.
        fields(
                root,
                path,
                "translation_key",
                "prefix",
                "failure_action",
                "operation",
                "parallelizable",
                "parallel",
                "max-parallelism",
                "factory",
                "max-threads",
                "requires_blueprint",
                "has_factory",
                "has-factory",
                "factory_only",
                "factory-only",
                "parts",
                "structure_modifiers",
                "modifiers",
                "orientation",
                "dynamic_patterns",
                "dynamic-patterns",
                "hide_components_when_formed",
                "hide-components-when-formed",
                "hide_component_types",
                "controller_bounding_box",
                "controller-bounding-box",
                "color",
                "machine_color");
        return 2;
    }

    private static Set<MachineComponentType> hiddenComponentTypes(JsonObject root, String path) {
        if (!root.has("hide_component_types")) {
            return EnumSet.allOf(MachineComponentType.class);
        }
        var types = EnumSet.noneOf(MachineComponentType.class);
        var values = array(root.get("hide_component_types"), path + ".hide_component_types");
        for (int index = 0; index < values.size(); index++) {
            String value = string(values.get(index), path + ".hide_component_types[" + index + "]");
            MachineComponentType selected = null;
            for (var type : MachineComponentType.values()) {
                if (type.getSerializedName().equals(value)) {
                    selected = type;
                    break;
                }
            }
            if (selected == null) {
                throw error(path + ".hide_component_types[" + index + "]", "Unknown component type " + value);
            }
            types.add(selected);
        }

        return types;
    }

    static JsonArray parts(JsonObject root, String path) {
        JsonArray parts = array(root.get("parts"), path + ".parts");
        if (parts.isEmpty()) {
            throw error(path + ".parts", "Expected at least 1 part");
        }
        return parts;
    }

    static boolean bool(JsonElement element, String path) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw error(path, "Expected boolean");
        }
        return element.getAsBoolean();
    }

    private static boolean booleanAlias(JsonObject root, String primary, String legacy, boolean fallback, String path) {
        if (root.has(primary) && root.has(legacy)) {
            throw error(path, "Use only one of " + primary + " or " + legacy);
        }
        String key = root.has(primary) ? primary : root.has(legacy) ? legacy : null;
        return key == null ? fallback : bool(root.get(key), path + "." + key);
    }

    private static AABB boundingBoxAlias(JsonObject root, String primary, String legacy, String path) {
        if (root.has(primary) && root.has(legacy)) {
            throw error(path, "Use only one of " + primary + " or " + legacy);
        }
        String key = root.has(primary) ? primary : root.has(legacy) ? legacy : null;
        if (key == null) {
            return new AABB(0, 0, 0, 1, 1, 1);
        }
        JsonArray values = array(root.get(key), path + "." + key);
        if (values.size() != 6) {
            throw error(path + "." + key, "Expected six finite coordinates");
        }
        double minX = decimal(values.get(0), path + "." + key + "[0]");
        double minY = decimal(values.get(1), path + "." + key + "[1]");
        double minZ = decimal(values.get(2), path + "." + key + "[2]");
        double maxX = decimal(values.get(3), path + "." + key + "[3]");
        double maxY = decimal(values.get(4), path + "." + key + "[4]");
        double maxZ = decimal(values.get(5), path + "." + key + "[5]");
        AABB result = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        if (!validBox(result)) {
            throw error(path + "." + key, "Expected a box inside [0, 1]");
        }
        return result;
    }

    private static double decimal(JsonElement element, String path) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw error(path, "Expected number");
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value)) {
            throw error(path, "Expected finite number");
        }
        return value;
    }

    private static int color(JsonElement element, String path) {
        String value = string(element, path);
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (!value.matches("[0-9a-fA-F]{6}")) {
            throw error(path, "Expected a six-digit hexadecimal RGB color, for example FFFFFF");
        }
        return Integer.parseInt(value, 16);
    }

    private static int machineColor(JsonObject root, String path, int fallback) {
        if (root.has("color") && root.has("machine_color")) {
            throw error(path, "Use only one of color or machine_color");
        }
        String key = root.has("machine_color") ? "machine_color" : "color";
        return root.has(key) ? color(root.get(key), path + "." + key) : fallback;
    }
}
