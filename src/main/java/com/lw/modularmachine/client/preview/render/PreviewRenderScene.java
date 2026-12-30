package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.client.preview.model.PreviewCoordinates;
import com.lw.modularmachine.client.preview.model.PreviewLayout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Immutable scene with spatial indexes shared by projection and blueprint
 * previews.
 */
public final class PreviewRenderScene {

    private static final int BATCH_SIZE = 512;
    private static final PreviewCoordinates COORDINATES = PreviewCoordinates.INSTANCE;

    private final long request;
    private final ResourceLocation dimension;
    private final int machineColor;
    private final List<Section> sections;
    private final Map<SectionPos, List<Section>> spatial;
    private final List<PreviewSceneData.Entry> entriesByIndex;
    private final List<PreviewSceneData.Entry> animated;
    private final ToIntFunction<BlockPos> indices;

    public record Section(
                          long key,
                          SectionPos spatialKey,
                          List<PreviewSceneData.Entry> entries,
                          AABB bounds,
                          boolean animated) {

        public Section {
            entries = List.copyOf(entries);
        }
    }

    private PreviewRenderScene(long request, ResourceLocation dimension, int machineColor, List<Section> sections, Map<SectionPos, List<Section>> spatial, List<PreviewSceneData.Entry> entriesByIndex, ToIntFunction<BlockPos> indices, List<PreviewSceneData.Entry> animated) {
        this.request = request;
        this.dimension = dimension;
        this.machineColor = machineColor & 0xFFFFFF;
        this.sections = List.copyOf(sections);
        this.entriesByIndex = List.copyOf(entriesByIndex);
        // These maps are built privately and never mutated after scene publication.
        this.spatial = Collections.unmodifiableMap(spatial);
        this.indices = indices;
        this.animated = List.copyOf(animated);
    }

    public long request() {
        return request;
    }

    public ResourceLocation dimension() {
        return dimension;
    }

    public int machineColor() {
        return machineColor;
    }

    public List<Section> sections() {
        return sections;
    }

    public List<Section> atSection(SectionPos key) {
        return spatial.getOrDefault(key, List.of());
    }

    public PreviewSceneData.Entry at(BlockPos position) {
        int index = indexAt(position);
        return index < 0 ? null : entriesByIndex.get(index);
    }

    public List<PreviewSceneData.Entry> animated() {
        return animated;
    }

    public int indexAt(BlockPos position) {
        return indices.applyAsInt(position);
    }

    public static PreviewRenderScene create(PreviewSceneData data) {
        return create(0, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), data);
    }

    public static PreviewRenderScene create(long request, ResourceLocation dimension, PreviewSceneData data) {
        return create(request, dimension, data, null, () -> {});
    }

    static PreviewRenderScene create(PreviewLayout layout, Runnable checkpoint) {
        return create(0, ResourceLocation.withDefaultNamespace("overworld"), layout.scene(), layout, checkpoint);
    }

    private static PreviewRenderScene create(long request, ResourceLocation dimension, PreviewSceneData data, PreviewLayout layout, Runnable checkpoint) {
        var entries = data.entries();
        var grouped = new Object2ObjectLinkedOpenCustomHashMap<SectionPos, ArrayList<PreviewSceneData.Entry>>(COORDINATES);
        // Catalog layouts have already checked uniqueness and built this index while expanding.
        List<PreviewSceneData.Entry> entriesByIndex;
        Object2IntOpenCustomHashMap<BlockPos> indices;
        if (layout == null) {
            entriesByIndex = new ArrayList<>(entries.size());
            indices = new Object2IntOpenCustomHashMap<>(entries.size(), COORDINATES);
            indices.defaultReturnValue(-1);
        } else {
            entriesByIndex = entries;
            indices = null;
        }
        var animated = new ArrayList<PreviewSceneData.Entry>();
        for (int i = 0; i < entries.size(); i++) {
            if ((i & 511) == 0) {
                checkpoint.run();
            }
            var entry = entries.get(i);
            var position = entry.position();
            grouped.computeIfAbsent(SectionPos.of(position), ignored -> new ArrayList<>()).add(entry);
            if (indices != null) {
                // A repeated position keeps its first selection index and its last entry.
                int index = indices.putIfAbsent(position, entriesByIndex.size());
                if (index < 0) {
                    entriesByIndex.add(entry);
                } else {
                    entriesByIndex.set(index, entry);
                }
            }
            if (entry.states().size() > 1) {
                animated.add(entry);
            }
        }
        var sections = new ArrayList<Section>();
        var spatial = new Object2ObjectOpenCustomHashMap<SectionPos, List<Section>>(grouped.size(), COORDINATES);
        for (var entry : grouped.object2ObjectEntrySet()) {
            var batches = new ArrayList<Section>();
            for (int start = 0; start < entry.getValue().size(); start += BATCH_SIZE) {
                checkpoint.run();
                var batch = entry.getValue().subList(start, Math.min(start + BATCH_SIZE, entry.getValue().size()));
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                boolean hasAlternatives = false;
                for (var part : batch) {
                    hasAlternatives |= part.states().size() > 1;
                    var pos = part.position();
                    minX = Math.min(minX, pos.getX());
                    minY = Math.min(minY, pos.getY());
                    minZ = Math.min(minZ, pos.getZ());
                    maxX = Math.max(maxX, pos.getX());
                    maxY = Math.max(maxY, pos.getY());
                    maxZ = Math.max(maxZ, pos.getZ());
                }

                var section = new Section(
                        sections.size(),
                        entry.getKey(),
                        batch,
                        new AABB(minX, minY, minZ, maxX + 1D, maxY + 1D, maxZ + 1D),
                        hasAlternatives);

                sections.add(section);
                batches.add(section);
            }
            spatial.put(entry.getKey(), List.copyOf(batches));
        }

        return new PreviewRenderScene(
                request,
                dimension,
                data.machineColor(),
                sections,
                spatial,
                entriesByIndex,
                indices == null ? layout::indexAt : indices::getInt,
                animated);
    }
}
