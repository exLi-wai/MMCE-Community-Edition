package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.DefinitionNames;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.orientation.OrientationCompilation;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static com.lw.modularmachine.machine.structure.definition.MachineDefinitionJson.*;

/**
 * One optional all-of condition group; alternatives remain part of the normal
 * structure proof.
 */
public record StructureModifierDefinition(
                                          String id,
                                          List<Integer> partIndices,
                                          List<MachineDefinition.Part> conditions,
                                          OrientationCompilation compilation,
                                          boolean allowReplacement,
                                          List<RecipeModifier> modifiers,
                                          Display display) {

    public record Display(String name, String description, ItemStack stack) {

        public Display {
            if (name == null || name.length() > 256 || description == null || description.length() > 512 || stack == null) {
                throw new IllegalArgumentException("Invalid structure modifier display");
            }
            stack = stack.copy();
        }

        @Override
        public ItemStack stack() {
            return stack.copy();
        }
    }

    public StructureModifierDefinition(String id, List<Integer> partIndices, List<MachineDefinition.Part> conditions, OrientationCompilation compilation, boolean allowReplacement, List<RecipeModifier> modifiers) {
        this(id, partIndices, conditions, compilation, allowReplacement, modifiers, new Display("", "", ItemStack.EMPTY));
    }

    public StructureModifierDefinition {
        Objects.requireNonNull(display, "display");
        partIndices = List.copyOf(partIndices);
        conditions = List.copyOf(conditions);
        modifiers = List.copyOf(modifiers);
        if (!DefinitionNames.validLocalId(id) || partIndices.isEmpty() || partIndices.stream().anyMatch(index -> index < 0) || new HashSet<>(partIndices).size() != partIndices.size() || partIndices.size() != conditions.size() || conditions.stream().anyMatch(part -> part.field() != null) || compilation == null) {
            throw new IllegalArgumentException("Invalid structure modifier group");
        }
        new RecipeModifiers(modifiers);
    }

    public record Group(String id, JsonArray parts, List<RecipeModifier> modifiers, boolean replace, Display display) {

        public Group {
            parts = parts.deepCopy();
            modifiers = List.copyOf(modifiers);
        }

        @Override
        public JsonArray parts() {
            return parts.deepCopy();
        }
    }

    public static List<StructureModifierDefinition> parse(ResourceLocation id, JsonObject root, List<MachineDefinition.Part> parts, StateOrientationAdapters.RegistrySnapshot snapshot) {
        String path = id + ": $";
        var files = StructureModifierJson.read(root, path);
        var scripts = MachineDefinitionScripts.groups(id);
        if (files.isEmpty() && scripts.isEmpty()) {
            return List.of();
        }
        var indices = new HashMap<String, Integer>();
        var positions = new HashMap<BlockPos, Integer>();
        for (int index = 0; index < parts.size(); index++) {
            var part = parts.get(index);
            indices.put(part.id(), index);
            if (root.has("modifiers")) {
                positions.put(part.offset(), index);
            }
        }
        var groups = new ArrayList<Group>();
        for (var file : files) {
            groups.add(file.compile());
        }
        groups.addAll(scripts);
        var names = new HashSet<String>();
        var result = new ArrayList<StructureModifierDefinition>();
        var policy = MachineDefinitionParser.orientationPolicy(root, path);
        for (int index = 0; index < groups.size(); index++) {
            var group = groups.get(index);
            String at = index < files.size() ? files.get(index).path() : path + "." + group.id();
            if (!DefinitionNames.validLocalId(group.id()) || !names.add(group.id())) {
                throw error(at + ".id", "Invalid or duplicate structure modifier ID: " + group.id());
            }
            var declared = group.parts();
            if (declared.isEmpty()) {
                throw error(at + ".parts", "Expected at least one condition");
            }
            var references = new ArrayList<Integer>();
            var seen = new HashSet<Integer>();
            for (int pos = 0; pos < declared.size(); pos++) {
                String conditionPath = at + ".parts[" + pos + "]";
                var condition = object(declared.get(pos), conditionPath);
                Integer ref = condition.has("offset") ? positions
                        .get(MachinePartParser.offset(condition, conditionPath)) :
                        indices
                                .get(string(condition.get("part_id"), conditionPath + ".part_id"));
                if (ref == null || !seen.add(ref)) {
                    throw error(conditionPath, "Expected a distinct existing fixed part");
                }
                var target = parts.get(ref);
                if (target.field() != null || !condition.has("block") || condition.has("field")) {
                    throw error(conditionPath, "Expected a fixed block condition without a port field");
                }
                if (!group.replace() && condition.has("selector")) {
                    throw error(conditionPath, "Only replacement groups can assign a selector");
                }
                references.add(ref);
                condition.addProperty("part_id", target.id());
                var offset = new JsonArray();
                offset.add(target.offset().getX());
                offset.add(target.offset().getY());
                offset.add(target.offset().getZ());
                condition.add("offset", offset);
                if (!condition.has("properties_space") && MachinePartParser.candidateHatch(condition) == null) {
                    condition.addProperty("properties_space", target.propertiesSpace().serializedName());
                }
            }
            var conditions = MachinePartParser.parse(id, declared, at + ".parts", snapshot, false);
            // Missing optional blocks must never turn an all-of group into a weaker match.
            if (conditions.size() != references.size()) {
                throw error(at + ".parts", "A structure modifier condition has no available block");
            }
            var compilation = OrientationCompilation.compile(id, policy, conditions, List.of());
            result.add(
                    new StructureModifierDefinition(
                            group.id(),
                            references,
                            conditions,
                            compilation,
                            group.replace(),
                            group.modifiers(),
                            group.display()));
        }
        return List.copyOf(result);
    }

    /**
     * Collect alternatives for the common registry snapshot and the shared part
     * budget.
     */
    static void visitParts(ResourceLocation id, JsonObject root, String path, MachinePartParser.PartVisitor visitor) {
        for (var group : StructureModifierJson.read(root, path)) {
            if (group.source().has("elements")) {
                visitor.visit(group.parts().get(0).getAsJsonObject(), group.path(), group.path() + ".elements");
            } else {
                visitor.visitParts(group.parts(), group.path() + ".parts");
            }
        }
        for (var group : MachineDefinitionScripts.groups(id)) {
            visitor.visitParts(group.parts(), path + "." + group.id() + ".parts");
        }
    }
}
