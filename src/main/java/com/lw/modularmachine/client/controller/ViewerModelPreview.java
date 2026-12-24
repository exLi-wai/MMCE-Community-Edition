package com.lw.modularmachine.client.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.util.Mods;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Internal, one viewer's optional controller model. */
public final class ViewerModelPreview implements AutoCloseable {

    static final ResourceLocation DIMENSION = ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "preview");

    record Model(
                 RenderType type,
                 BiConsumer<PoseStack, VertexConsumer> render,
                 boolean animatedGeometry,
                 Runnable updateTextureFrame) {}

    private final ResourceLocation machine;
    private final boolean factory;
    private long generation = -1;
    private Supplier<Model> modelFactory;
    private Model model;
    private ByteBufferBuilder storage;
    private VertexBuffer buffer;
    private AABB bounds;

    public ViewerModelPreview(ClientMachineCatalog.Machine definition) {
        machine = definition.id();
        factory = definition.parts().stream().filter(part -> part.offset().equals(BlockPos.ZERO)).findFirst()
                .map(part -> part.alternatives().getFirst().getBlock() instanceof FactoryControllerBlock).orElse(false);
    }

    /**
     * Check the default binding once per reload without starting animations or
     * allocating GPU buffers.
     */
    public boolean available() {
        long current = ControllerClientPublisher.modelGeneration();
        if (current != generation) {
            close();
            generation = current;
            try {
                if (Mods.GECKOLIB.isLoaded()) {
                    modelFactory = ControllerGeoRenderer.resolvePreview(machine, factory);
                }
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }
        return modelFactory != null;
    }

    public boolean draw(PoseStack poses, PreviewViewport viewport, PreviewCamera camera) {
        if (!available()) {
            return false;
        }
        var previousShader = RenderSystem.getShader();
        int previousTexture = RenderSystem.getShaderTexture(0);
        float[] previousColor = RenderSystem.getShaderColor().clone();
        try {
            if (model == null) {
                model = modelFactory.get();
                storage = new ByteBufferBuilder(65536);
                buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            }
            if (bounds == null || model.animatedGeometry()) {
                upload();
            } else {
                // Cached vertices skip GeckoLib's usual texture update.
                model.updateTextureFrame().run();
            }
            drawModel(poses, viewport, camera);
            return true;
        } catch (RuntimeException failure) {
            fail(failure);
            return false;
        } finally {
            RenderSystem.setShader(() -> previousShader);
            RenderSystem.setShaderTexture(0, previousTexture);
            RenderSystem.setShaderColor(previousColor[0], previousColor[1], previousColor[2], previousColor[3]);
        }
    }

    private void fail(RuntimeException failure) {
        close();
        generation = ControllerClientPublisher.modelGeneration();
        ModularMachine.LOGGER.warn("Cannot preview controller model for {}", machine, failure);
    }

    private void upload() {
        var vertices = new BufferBuilder(storage, model.type().mode(), model.type().format());
        model.render().accept(new PoseStack(), vertices);
        try (var mesh = vertices.buildOrThrow()) {
            var frame = measure(mesh);
            bounds = bounds == null ? frame : bounds.minmax(frame);
            buffer.bind();
            buffer.upload(mesh);
        } finally {
            VertexBuffer.unbind();
        }
    }

    // Measure the emitted pose, including bone pivots and offsets. Grow the
    // envelope for animated poses without rescaling on every idle oscillation.
    private static AABB measure(MeshData mesh) {
        var format = mesh.drawState().format();
        int offset = format.getOffset(VertexFormatElement.POSITION);
        var data = mesh.vertexBuffer();
        float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < mesh.drawState().vertexCount(); i++, offset += format.getVertexSize()) {
            float x = data.getFloat(offset), y = data.getFloat(offset + 4), z = data.getFloat(offset + 8);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }
        if (!Float.isFinite(maxX - minX + (maxY - minY) + (maxZ - minZ))) {
            throw new IllegalArgumentException("Invalid controller preview vertices");
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private void drawModel(PoseStack poses, PreviewViewport viewport, PreviewCamera camera) {
        double extent = Math.max(.001, Math.max(bounds.getXsize(), Math.max(bounds.getYsize(), bounds.getZsize())));
        float scale = (float) (Math.min(viewport.width(), viewport.height()) * .55 / extent) * camera.zoom();
        var center = bounds.getCenter();
        var rotation = new Quaternionf()
                .rotationXYZ((float) Math.toRadians(camera.pitch()), (float) Math.toRadians(camera.yaw()), 0);
        var view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poses.last().pose())
                .translate(viewport.anchorX() + camera.panX(), viewport.anchorY() + camera.panY(), 150)
                .scale(scale, -scale, Math.min(scale, (float) (140 / extent))).rotate(rotation)
                .translate((float) -center.x, (float) -center.y, (float) -center.z);
        var type = model.type();
        try {
            Lighting.setupForEntityInInventory(rotation.conjugate());
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.depthMask(true);
            type.setupRenderState();
            buffer.bind();
            buffer.drawWithShader(view, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        } finally {
            VertexBuffer.unbind();
            type.clearRenderState();
            Lighting.setupFor3DItems();
        }
    }

    @Override
    public void close() {
        generation = -1;
        modelFactory = null;
        bounds = null;
        model = null;
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        if (storage != null) {
            storage.close();
            storage = null;
        }
    }
}
