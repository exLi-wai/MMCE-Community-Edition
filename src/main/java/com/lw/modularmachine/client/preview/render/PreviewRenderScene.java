package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenCustomHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable scene with spatial indexes shared by projection and blueprint
 * previews.
 */
public final class PreviewRenderScene {

    private static final int BATCH_SIZE = 512;
    // Relative offsets can exceed world packing limits. Mix the axes to avoid
    // Vec3i's clustered hashes on large planes, but compare all three coordinates.
    private static final Hash.Strategy<Vec3i> COORDINATES = new Hash.Strategy<>() {

        @Override
        public int hashCode(Vec3i pos) {
            return HashCommon.mix(HashCommon.mix(pos.getX()) + pos.getY()) + pos.getZ();
        }

        @Override
        public boolean equals(Vec3i first, Vec3i second) {
            return Objects.equals(first, second);
        }
    };

    private final long request;
    private final ResourceLocation dimension;
    private final int machineColor;
    private final List<Section> sections;
    private final Map<SectionPos, List<Section>> spatial;
    private final List<PreviewSceneData.Entry> entriesByIndex;
    private final List<PreviewSceneData.Entry> animated;
    private final Object2IntMap<BlockPos> indices;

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

    private PreviewRenderScene(long request, ResourceLocation dimension, int machineColor, List<Section> sections, Map<SectionPos, List<Section>> spatial, List<PreviewSceneData.Entry> entriesByIndex, Object2IntMap<BlockPos> indices, List<PreviewSceneData.Entry> animated) {
        this.request = request;
        this.dimension = dimension;
        this.machineColor = machineColor & 0xFFFFFF;
        this.sections = List.copyOf(sections);
        this.entriesByIndex = List.copyOf(entriesByIndex);
        // These maps are built privately and never mutated after scene publication.
        this.spatial = Collections.unmodifiableMap(spatial);
        this.indices = Object2IntMaps.unmodifiable(indices);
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
        return indices.getInt(position);
    }

    public static PreviewRenderScene create(PreviewSceneData data) {
        return create(0, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), data);
    }

    public static PreviewRenderScene create(long request, ResourceLocation dimension, PreviewSceneData data) {
        var entries = data.entries();
        int machineColor = data.machineColor();
        var grouped = new Object2ObjectLinkedOpenCustomHashMap<SectionPos, ArrayList<PreviewSceneData.Entry>>(COORDINATES);
        var entriesByIndex = new ArrayList<PreviewSceneData.Entry>(entries.size());
        var indices = new Object2IntOpenCustomHashMap<BlockPos>(entries.size(), COORDINATES);
        indices.defaultReturnValue(-1);
        var animated = new ArrayList<PreviewSceneData.Entry>();
        for (var entry : entries) {
            var position = entry.position();
            grouped.computeIfAbsent(SectionPos.of(position), ignored -> new ArrayList<>()).add(entry);
            // A repeated position keeps its first selection index and its last entry.
            int index = indices.putIfAbsent(position, entriesByIndex.size());
            if (index < 0) {
                entriesByIndex.add(entry);
            } else {
                entriesByIndex.set(index, entry);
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
                var batch = entry.getValue().subList(start, Math.min(start + BATCH_SIZE, entry.getValue().size()));
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                for (var part : batch) {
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
                        batch.stream().anyMatch(part -> part.states().size() > 1));

                sections.add(section);
                batches.add(section);
            }
            spatial.put(entry.getKey(), List.copyOf(batches));
        }

        return new PreviewRenderScene(
                request,
                dimension,
                machineColor,
                sections,
                spatial,
                entriesByIndex,
                indices,
                animated);
    }
}
