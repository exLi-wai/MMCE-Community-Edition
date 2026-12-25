package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.Part;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** Shared run5 identity rules for declarations, expanded layouts and matched channels. */
public final class LogicalHatchIds {

    static final int MAX_LENGTH = 128;

    private LogicalHatchIds() {}

    public static String single(String partId) {
        if (partId == null || partId.isBlank() || partId.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Expected nonblank part ID of at most 128 characters: " + partId);
        }

        return partId;
    }

    public static String of(String partId, HatchDefinition hatch, String channelId) {
        if (hatch.channel(channelId).isEmpty()) {
            throw new IllegalArgumentException("Unknown channel " + channelId + " on port " + hatch.id());
        }
        if (hatch.hasSingleChannel()) {
            return single(partId);
        }
        String id = single(partId) + "/" + channelId;
        if (id.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Logical port ID exceeds 128 characters: " + id);
        }

        return id;
    }

    /**
     * A channel name cannot contain '/', so only an existing part ID can collide
     * with a generated ID. Mutually exclusive candidates at one position may
     * legitimately declare the same channel.
     */
    static void validate(List<Part> parts, List<StructureModifierDefinition> modifiers, List<DynamicPatternDefinition> patterns) {
        var physical = new HashSet<String>();
        var combined = new HashSet<String>();
        for (var part : parts) {
            add(physical, combined, part, part.id());
        }
        for (var modifier : modifiers) {
            if (modifier.allowReplacement()) {
                for (var part : modifier.conditions()) {
                    reserve(combined, part, part.id());
                }
            }
        }
        rejectCollisions(physical, combined);
        if (patterns.isEmpty()) {
            return;
        }

        // Fixed IDs are unrestricted strings and can even look like expanded IDs.
        var fixed = new HashMap<String, List<FixedId>>();
        indexFixed(fixed, physical, false);
        indexFixed(fixed, combined, true);
        for (var pattern : patterns) {
            validateGroup(pattern.id(), "start", pattern.start(), 0, 0, fixed);
            validateGroup(pattern.id(), "body", pattern.body(), 0, pattern.maximum() - 1, fixed);
            validateGroup(pattern.id(), "end", pattern.end(), pattern.minimum(), pattern.maximum(), fixed);
        }
    }

    private static void add(Set<String> physical, Set<String> combined, Part part, String id) {
        if ((physical.size() & 4095) == 0 && Thread.currentThread().isInterrupted()) {
            throw new CancellationException();
        }
        if (!physical.add(single(id))) {
            throw new IllegalArgumentException("Duplicate part ID: " + id);
        }
        reserve(combined, part, id);
    }

    private static void reserve(Set<String> combined, Part part, String id) {
        for (var alternative : part.rule().alternatives()) {
            if (alternative.block() instanceof HatchBlock block && !block.hatchDefinition().hasSingleChannel()) {
                var definition = block.hatchDefinition();
                for (var channel : definition.channels()) {
                    combined.add(of(id, definition, channel.id()));
                }
            }
        }
    }

    private static void rejectCollisions(Set<String> physical, Set<String> combined) {
        for (String id : combined) {
            if (physical.contains(id)) {
                throw new IllegalArgumentException("Logical port ID conflicts with part ID: " + id);
            }
        }
    }

    private record FixedId(int repetition, String suffix, boolean channel) {}

    private static void indexFixed(Map<String, List<FixedId>> fixed, Set<String> ids, boolean channel) {
        for (String id : ids) {
            if (!id.startsWith("dynamic:")) {
                continue;
            }
            var fields = id.split(":", 5);
            if (fields.length != 5) {
                continue;
            }
            try {
                int index = Integer.parseInt(fields[3]);
                if (Integer.toString(index).equals(fields[3])) {
                    fixed.computeIfAbsent(fields[1] + ":" + fields[2], ignored -> new ArrayList<>())
                            .add(new FixedId(index, fields[4], channel));
                }
            } catch (NumberFormatException ignored) {
                // This literal cannot be produced by expansion.
            }
        }
    }

    /**
     * Distinct groups have disjoint prefixes. Within each digit width the same
     * local IDs are shortened, so one representative covers the entire interval.
     * Physical-only conflicts remain with layout validation and actual expansion.
     */
    private static void validateGroup(String segment, String group, List<Part> parts, int first, int last, Map<String, List<FixedId>> fixed) {
        if (parts.isEmpty() || first > last) {
            return;
        }
        var literals = fixed.getOrDefault(segment + ":" + group, List.of());
        boolean multi = parts.stream().flatMap(part -> part.rule().alternatives().stream())
                .anyMatch(alt -> alt.block() instanceof HatchBlock block && !block.hatchDefinition().hasSingleChannel());
        if (!multi && literals.stream().noneMatch(FixedId::channel)) {
            return;
        }
        int boundary = 10;
        while (boundary <= first) {
            boundary *= 10;
        }
        for (int index = first; index <= last; index = boundary, boundary *= 10) {
            var physical = new HashSet<String>();
            var combined = new HashSet<String>();
            for (var part : parts) {
                String id = MachineDefinition.expandedPartId(segment, group, index, part.id());
                add(physical, combined, part, id);
            }
            rejectCollisions(physical, combined);
            String prefix = MachineDefinition.expandedPartId(segment, group, index, "");
            for (var literal : literals) {
                int repetition = literal.repetition();
                if (repetition < index || repetition >= boundary || repetition > last) {
                    continue;
                }
                String id = prefix + literal.suffix();
                if (combined.contains(id) || literal.channel() && physical.contains(id)) {
                    throw new IllegalArgumentException("Conflicting logical port ID: " + MachineDefinition.expandedPartId(
                            segment, group, repetition, literal.suffix()));
                }
            }
        }
    }
}
