package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Visible GUI outlines stay valid across candidate cycles and camera moves. */
final class PreviewReplacementOutlines implements AutoCloseable {

    // The vanilla lines shader shrinks view coordinates for world depth separation.
    // Cancel that offset in the orthographic GUI so the edges stay on the blocks.
    private static final float GUI_LINE_SCALE = 256F / 255F;
    private static final int CHECKS_PER_FRAME = 2048;
    // Section keys are dense scene indices. Empty results need no GPU batch and
    // remain valid for this layer even when the camera moves.
    private final BitSet prepared = new BitSet();
    private final Map<Long, Batch> batches = new LinkedHashMap<>();
    private int cursor;
    private long usedBytes;

    private record Batch(VertexBuffer buffer, int bytes) implements AutoCloseable {

        @Override
        public void close() {
            buffer.close();
        }
    }

    long usedBytes() {
        return usedBytes;
    }

    int prepare(List<PreviewRenderScene.Section> visible, int layer, long deadline, int uploadBudget) {
        int uploaded = 0;
        int limit = Math.min(visible.size(), CHECKS_PER_FRAME);
        for (int checked = 0; checked < limit; checked++) {
            if (uploaded >= uploadBudget || System.nanoTime() >= deadline) {
                break;
            }
            if (cursor >= visible.size()) {
                cursor = 0;
            }
            var section = visible.get(cursor++);
            int index = Math.toIntExact(section.key());
            if (!section.animated() || prepared.get(index)) {
                continue;
            }
            try (var mesh = buildLines(section, layer)) {
                if (mesh != null) {
                    var batch = upload(mesh);
                    batches.put(section.key(), batch);
                    usedBytes += batch.bytes();
                    uploaded += batch.bytes();
                }
                prepared.set(index);
            }
        }

        return uploaded;
    }

    @Nullable
    static MeshData buildLines(PreviewRenderScene.Section section, int layer) {
        var pose = new PoseStack();
        var lines = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
        for (var entry : section.entries()) {
            var pos = entry.position();
            if ((layer == PreviewRenderer.ALL_LAYERS || pos.getY() == layer) && hasReplacement(entry)) {
                LevelRenderer.renderLineBox(pose, lines, new AABB(pos), 1F, .7F, .15F, 1F);
            }
        }

        return lines.build();
    }

    private static Batch upload(MeshData mesh) {
        int bytes = mesh.vertexBuffer().remaining();
        var buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try {
            buffer.bind();
            buffer.upload(mesh);
            return new Batch(buffer, bytes);
        } catch (RuntimeException failure) {
            buffer.close();
            throw failure;
        } finally {
            VertexBuffer.unbind();
        }
    }

    private static boolean hasReplacement(PreviewSceneData.Entry entry) {
        if (entry.states().size() < 2) {
            return false;
        }
        Block first = null;
        for (var state : entry.states()) {
            if (state.isAir()) {
                continue;
            }
            if (first != null && state.getBlock() != first) {
                return true;
            }
            first = state.getBlock();
        }
        return false;
    }

    void draw(Matrix4f view, Matrix4f projection, BitSet resident) {
        if (usedBytes == 0) {
            return;
        }
        var lineView = new Matrix4f().scaling(GUI_LINE_SCALE).mul(view);
        float previousWidth = RenderSystem.getShaderLineWidth();
        RenderSystem.lineWidth(Math.max(2F, (float) Minecraft.getInstance().getWindow().getGuiScale()));
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            // Retire hidden buffers during the draw traversal, outside model preparation.
            var iterator = batches.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                var batch = entry.getValue();
                int index = Math.toIntExact(entry.getKey());
                if (!resident.get(index)) {
                    prepared.clear(index);
                    usedBytes -= batch.bytes();
                    batch.close();
                    iterator.remove();
                    continue;
                }
                batch.buffer().bind();
                batch.buffer().drawWithShader(lineView, projection, GameRenderer.getRendertypeLinesShader());
            }
        } finally {
            VertexBuffer.unbind();
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.lineWidth(previousWidth);
        }
    }

    @Override
    public void close() {
        batches.values().forEach(Batch::close);
        batches.clear();
        prepared.clear();
        cursor = 0;
        usedBytes = 0;
    }
}
