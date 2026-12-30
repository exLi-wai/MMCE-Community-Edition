package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import com.lw.modularmachine.client.controller.ViewerModelPreview;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/** Shared GUI projection, clipping, picking and mesh ownership. */
public final class CachedPreviewRenderer implements PreviewRenderer {

    private static final long FALLBACK_RETRY_DELAY_NANOS = 1_000_000_000L;
    private static final Map<CachedPreviewRenderer, WeakReference<Screen>> VISIBLE = new IdentityHashMap<>();
    private static long frame;
    private final SectionMeshCache cache = new SectionMeshCache();
    private PreviewRenderScene scene;
    private PreparedPreview prepared;
    private PreviewBlockView.Source source;
    private AABB bounds;
    private Matrix4f inverse;
    private Matrix4f guiTransform;
    private ScreenRectangle clip;
    private int shownLayer = ALL_LAYERS;
    private boolean cacheReady;
    private long drawnFrame;
    private final ResourceLocation thumbnailId;
    private ViewerModelPreview thumbnail;
    private ClientMachineCatalog.Machine machine;
    private PreviewRequest request;
    private float fallbackScale;
    private long fallbackRetryAt;

    public CachedPreviewRenderer() {
        thumbnailId = null;
    }

    public CachedPreviewRenderer(ResourceLocation thumbnailId) {
        this.thumbnailId = Objects.requireNonNull(thumbnailId);
    }

    @Override
    public void setScene(PreviewSceneData data) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(data, "scene");
        close();
        prepared = null;
        scene = PreviewRenderScene.create(data);
        bounds = data.bounds();
    }

    /** Internal. Binding an already indexed layout never inspects its positions. */
    public void setPrepared(PreparedPreview value, boolean catalog) {
        RenderSystem.assertOnRenderThread();
        close();
        bind(value, catalog ? PreviewBlockView.Source.DETAILS : PreviewBlockView.Source.GUI);
    }

    private void bind(PreparedPreview value, PreviewBlockView.Source source) {
        this.source = source;
        prepared = value;
        scene = value.scene();
        bounds = value.layout().bounds();
        inverse = null;
        guiTransform = null;
        clip = null;
    }

    private boolean resolveThumbnail() {
        var current = ClientMachineCatalog.machines().get(thumbnailId);
        if (current != machine || request != null && !request.current()) {
            invalidate();
            machine = current;
            if (machine != null) {
                thumbnail = new ViewerModelPreview(machine);
            }
        }
        return machine != null;
    }

    private boolean prepareFallback(PreviewViewport viewport) {
        long now = System.nanoTime();
        if (request == null) {
            if (now < fallbackRetryAt) {
                return false;
            }
            request = PreviewSceneCache.thumbnail(machine);
        }
        var ready = request.poll();
        if (ready == null) {
            if (request.failed()) {
                request.close();
                request = null;
                fallbackRetryAt = now + FALLBACK_RETRY_DELAY_NANOS;
            }
            return false;
        }
        // The model's failure state must survive binding the ordinary structure.
        bind(ready, PreviewBlockView.Source.THUMBNAIL);
        float available = Math.min(viewport.width(), viewport.height());
        fallbackScale = Math.max(.1F, Math.min(24F, available * .55F / ready.layout().extent()));
        fallbackRetryAt = 0;

        return true;
    }

    @Override
    public void render(GuiGraphics graphics, PreviewViewport viewport, PreviewCamera camera, int layer, int step) {
        render(graphics, viewport, camera, layer, step, false);
    }

    public void render(GuiGraphics graphics, PreviewViewport viewport, PreviewCamera camera, int layer, int step, boolean highlightReplacements) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(graphics, "graphics");
        Objects.requireNonNull(viewport, "viewport");
        Objects.requireNonNull(camera, "camera");
        inverse = null;
        guiTransform = null;
        clip = null;
        if (viewport.width() == 0 || viewport.height() == 0 || Minecraft.getInstance().level == null) {
            return;
        }
        if (thumbnailId == null) {
            if (scene == null) {
                return;
            }
        } else if (!resolveThumbnail()) {
            return;
        }
        var screen = Minecraft.getInstance().screen;
        if (screen != null) {
            VISIBLE.put(this, new WeakReference<>(screen));
        }
        drawnFrame = frame;
        shownLayer = layer;
        var transformGui = new Matrix4f(graphics.pose().last().pose());
        var rectangle = GuiPanelDraw.screenBounds(
                transformGui,
                new ScreenRectangle(viewport.x(), viewport.y(), viewport.width(), viewport.height()));
        graphics.flush();
        graphics.enableScissor(rectangle.left(), rectangle.top(), rectangle.right(), rectangle.bottom());
        graphics.pose().pushPose();
        try {
            if (thumbnail != null && thumbnail.draw(graphics.pose(), viewport, camera)) {
                if (request != null) {
                    releaseFallback();
                }
                return;
            }
            if (scene == null && !prepareFallback(viewport)) {
                return;
            }
            guiTransform = transformGui;
            if (!cacheReady) {
                if (prepared == null) {
                    cache.setPreviewScene(scene, layer, step);
                } else {
                    cache.setPreviewScene(prepared, source, layer, step);
                }
                cacheReady = true;
            } else {
                cache.setPreviewState(layer, step);
            }
            float scale = (thumbnail == null ? viewport.baseScale() : fallbackScale) * camera.zoom();
            var center = bounds.getCenter();
            boolean layered = layer != ALL_LAYERS;
            graphics.pose().translate(viewport.anchorX() + camera.panX(), viewport.anchorY() + camera.panY(), 150);
            graphics.pose().scale(scale, -scale, scale);
            float pitch, yaw;
            double centerY;
            if (layered) {
                pitch = 90;
                yaw = 0;
                centerY = -layer - .5D;
            } else {
                pitch = camera.pitch();
                yaw = camera.yaw();
                centerY = -center.y;
            }
            graphics.pose().mulPose(new Quaternionf().rotationXYZ((float) Math.toRadians(pitch), (float) Math.toRadians(yaw), 0));
            graphics.pose().translate(-center.x, centerY, -center.z);
            var transform = new Matrix4f(graphics.pose().last().pose());
            inverse = new Matrix4f(transform).invert();
            clip = rectangle;

            cache.drawPreview(
                    new Matrix4f(RenderSystem.getModelViewMatrix()).mul(transform),
                    RenderSystem.getProjectionMatrix(),
                    highlightReplacements);
        } finally {
            graphics.pose().popPose();
            graphics.disableScissor();
        }
    }

    @Override
    public int pick(double mouseX, double mouseY) {
        RenderSystem.assertOnRenderThread();
        if (inverse == null || guiTransform == null || clip == null) {
            return -1;
        }
        var screenPoint = guiTransform.transformPosition(new Vector3f((float) mouseX, (float) mouseY, 0));
        if (!clip.containsPoint((int) Math.floor(screenPoint.x), (int) Math.floor(screenPoint.y))) {
            return -1;
        }
        var from = inverse.transformPosition(new Vector3f(screenPoint.x, screenPoint.y, 10000));
        var to = inverse.transformPosition(new Vector3f(screenPoint.x, screenPoint.y, -10000));
        var start = new Vec3(from.x, from.y, from.z);
        var end = new Vec3(to.x, to.y, to.z);
        double nearest = Double.MAX_VALUE;
        int selected = -1;
        for (var section : scene.sections()) {
            if (section.bounds().clip(start, end).isEmpty()) {
                continue;
            }
            for (var entry : section.entries()) {
                if (entry.states().isEmpty() || shownLayer != ALL_LAYERS && entry.position().getY() != shownLayer) {
                    continue;
                }
                var hit = new AABB(entry.position()).clip(start, end);
                if (hit.isPresent() && hit.orElseThrow().distanceToSqr(start) < nearest) {
                    nearest = hit.orElseThrow().distanceToSqr(start);
                    selected = scene.indexAt(entry.position());
                }
            }
        }

        return selected;
    }

    private void releaseFallback() {
        if (request != null) {
            request.close();
            request = null;
        }
        fallbackRetryAt = 0;
        cache.close();
        cacheReady = false;
        prepared = null;
        scene = null;
        bounds = null;
    }

    public void clearPrepared() {
        close();
        prepared = null;
        scene = null;
        bounds = null;
    }

    @Override
    public void invalidate() {
        RenderSystem.assertOnRenderThread();
        if (thumbnail != null) {
            thumbnail.close();
            thumbnail = null;
        }
        if (thumbnailId != null) {
            releaseFallback();
            machine = null;
        } else {
            cache.close();
            cacheReady = false;
        }
        inverse = null;
        guiTransform = null;
        clip = null;
    }

    @Override
    public void close() {
        invalidate();
        VISIBLE.remove(this);
    }

    public static void invalidateAll() {
        RenderSystem.assertOnRenderThread();
        VISIBLE.keySet().forEach(CachedPreviewRenderer::invalidate);
        PreviewMeshRetention.clear();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        // Preparation advances once per client tick. Render-frame listeners only publish completed results.
        PreviewSceneCache.update();
    }

    @SubscribeEvent
    public static void beforeRender(ScreenEvent.Render.Pre event) {
        frame++;
    }

    @SubscribeEvent
    public static void afterRender(ScreenEvent.Render.Post event) {
        var iterator = VISIBLE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var screen = entry.getValue().get();
            if (screen == null || screen == event.getScreen() && entry.getKey().drawnFrame != frame) {
                entry.getKey().invalidate();
                iterator.remove();
            }
        }
    }

    @SubscribeEvent
    public static void closing(ScreenEvent.Closing event) {
        releaseScreen(event.getScreen());
    }

    @SubscribeEvent
    public static void initializing(ScreenEvent.Init.Pre event) {
        releaseScreen(event.getScreen());
    }

    private static void releaseScreen(Screen screen) {
        var iterator = VISIBLE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var current = entry.getValue().get();
            if (current == null || current == screen) {
                entry.getKey().invalidate();
                iterator.remove();
            }
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        invalidateAll();
        VISIBLE.clear();
    }
}
