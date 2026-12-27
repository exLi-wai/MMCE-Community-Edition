package com.lw.modularmachine.client.preview.render;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * One cache-owned capture, packing and partial GPU upload; close releases
 * unadopted pages.
 */
final class SectionMeshBuild implements AutoCloseable {

    final PreviewRenderScene.Section section;
    final long revision;
    final Vec3 origin;
    final List<BlockState> states;
    List<PreviewMeshData.Quad> quads = new ArrayList<>();
    final List<SectionMeshPage> uploaded = new ArrayList<>();
    final RandomSource random = RandomSource.create();
    int cursor, uploadCursor, bytes;
    boolean modelSensitive;
    CompletableFuture<List<PreviewMeshData.Page>> packing;
    List<PreviewMeshData.Page> packed;

    SectionMeshBuild(PreviewRenderScene.Section section, long revision, List<BlockState> states) {
        this.section = section;
        this.revision = revision;
        this.states = states;
        origin = Vec3.atLowerCornerOf(section.spatialKey().origin());
    }

    boolean submitPacking() {
        if (quads.isEmpty()) {
            packed = List.of();
            return true;
        }
        // freeze once. List.copyOf on an immutable JDK list also reuses it when a busy queue is retried.
        quads = List.copyOf(quads);
        packing = PreviewMeshData.submit(quads);
        if (packing == null) {
            return false;
        }
        quads = List.of();
        return true;
    }

    boolean receivePacking() {
        if (packed != null) {
            return true;
        }
        if (packing == null || !packing.isDone()) {
            return false;
        }
        packed = packing.join();
        packing = null;
        return true;
    }

    @Override
    public void close() {
        uploaded.forEach(SectionMeshPage::close);
        uploaded.clear();
        quads = List.of();
        packing = null;
        packed = null;
    }
}
