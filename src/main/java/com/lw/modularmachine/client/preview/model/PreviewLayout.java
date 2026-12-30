package com.lw.modularmachine.client.preview.model;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntLinkedOpenHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Function;

/** Internal complete expansion. All derived data belongs to these exact entries and lengths. */
public final class PreviewLayout {

    private final PreviewSceneData scene;
    private final Object2IntOpenCustomHashMap<BlockPos> indices;
    private final List<Map<Item, Integer>> groups;
    private final NavigableMap<Integer, Integer> layers;
    private final int blocks;
    private final boolean animated;
    private final AABB bounds;
    private final long retainedBytes;

    private PreviewLayout(int color, Builder build) {
        scene = new PreviewSceneData(color, build.entries);
        indices = build.indices;
        groups = build.groups.stream().map(group -> Collections.<Item, Integer>unmodifiableMap(group)).toList();
        layers = Collections.unmodifiableNavigableMap(build.layers);
        blocks = build.blocks;
        animated = build.animated;
        // Only new entries and translated positions are owned here. Candidate states, lists and tags are catalog data.
        long slots = HashCommon.arraySize(scene.entries().size(), .75F);
        long groupBytes = groups.stream().mapToLong(group -> 512L + 56L * group.size()).sum();
        retainedBytes = 512L + 40L * scene.entries().size() + 24L * build.translated + 8L * slots + 96L * layers.size() + groupBytes;
        if (scene.entries().isEmpty()) {
            bounds = new AABB(0, 0, 0, 1, 1, 1);
        } else {
            bounds = new AABB(build.minX, build.minY, build.minZ, build.maxX + 1D, build.maxY + 1D, build.maxZ + 1D);
        }
    }

    public static PreviewLayout expand(MachinePreviewDefinition.Layout source, int color, Map<BlockState, PreviewState> states, Runnable checkpoint) {
        checkpoint.run();
        var build = new Builder(source, source.size(), states::get);
        while (!build.complete()) {
            if ((build.entries.size() & 511) == 0) {
                checkpoint.run();
            }
            build.append();
        }
        checkpoint.run();

        return build.finish(color);
    }

    public PreviewSceneData scene() {
        return scene;
    }

    public int indexAt(BlockPos pos) {
        return indices.getInt(pos);
    }

    List<Map<Item, Integer>> groups() {
        return groups;
    }

    public NavigableMap<Integer, Integer> layers() {
        return layers;
    }

    public int blocks() {
        return blocks;
    }

    public boolean animated() {
        return animated;
    }

    public long retainedBytes() {
        return retainedBytes;
    }

    public AABB bounds() {
        return bounds;
    }

    public float extent() {
        return (float) Math.max(bounds.getXsize(), Math.max(bounds.getYsize(), bounds.getZsize()));
    }

    public long width() {
        return scene.entries().isEmpty() ? 0 : (long) bounds.getXsize();
    }

    public long height() {
        return scene.entries().isEmpty() ? 0 : (long) bounds.getYsize();
    }

    public long depth() {
        return scene.entries().isEmpty() ? 0 : (long) bounds.getZsize();
    }

    /** Single owner until finish. The overlap check doubles as the final picking index. */
    static final class Builder {

        private final MachinePreviewDefinition.Layout source;
        private final Function<BlockState, PreviewState> states;
        private final List<PreviewSceneData.Entry> entries;
        private final Object2IntOpenCustomHashMap<BlockPos> indices;
        private final List<Reference2IntLinkedOpenHashMap<Item>> groups = new ArrayList<>();
        private final TreeMap<Integer, Integer> layers = new TreeMap<>();
        private int blocks, translated;
        private boolean animated;
        private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        Builder(MachinePreviewDefinition.Layout source) {
            this(source, Math.min(2048, source.size()), PreviewState::capture);
        }

        private Builder(MachinePreviewDefinition.Layout source, int capacity, Function<BlockState, PreviewState> states) {
            this.source = source;
            this.states = states;
            entries = new ArrayList<>(capacity);
            indices = new Object2IntOpenCustomHashMap<>(capacity, PreviewCoordinates.INSTANCE);
            indices.defaultReturnValue(-1);
            for (int i = 0; i < source.groups(); i++) {
                groups.add(new Reference2IntLinkedOpenHashMap<>());
            }
        }

        boolean complete() {
            return entries.size() == source.size();
        }

        void append() {
            int index = entries.size();
            int group = source.groupAt(index);
            if (group != 0) {
                translated++;
            }
            var entry = source.entryAt(index, group);
            var pos = entry.position();
            if (indices.putIfAbsent(pos, index) >= 0) {
                throw new IllegalArgumentException("Overlapping display parts");
            }
            entries.add(entry);
            animated |= entry.states().size() > 1;
            var first = states.apply(entry.states().getFirst());
            if (first.material() != null) {
                groups.get(group).addTo(first.material(), 1);
            }
            int count = first.air() ? 0 : 1;
            for (int i = 1; count == 0 && i < entry.states().size(); i++) {
                if (!states.apply(entry.states().get(i)).air()) {
                    count = 1;
                }
            }
            blocks += count;
            layers.merge(pos.getY(), count, Integer::sum);
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX());
            maxY = Math.max(maxY, pos.getY());
            maxZ = Math.max(maxZ, pos.getZ());
        }

        PreviewLayout finish(int color) {
            if (!complete()) {
                throw new IllegalStateException("Incomplete preview layout");
            }
            return new PreviewLayout(color, this);
        }
    }
}
