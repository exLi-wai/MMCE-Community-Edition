package com.lw.modularmachine.client.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.client.controller.ControllerClientEvents;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.client.appearance.MachineVisibilityClient;
import com.lw.modularmachine.integration.kubejs.client.KubeJSControllerClientRegistration;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.cache.GeckoLibCache;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.constant.DataTickets;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoObjectRenderer;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * Internal optional renderer. The core block entities never implement GeckoLib
 * contracts.
 */
public final class ControllerGeoRenderer<T extends BlockEntity> implements BlockEntityRenderer<T> {

    private static final Map<BlockEntity, Visual> VISUALS = new WeakHashMap<>();
    private static final Set<KubeJSControllerClientRegistration.Model> WARNED = new HashSet<>();

    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                MachineRegistries.CONTROLLER.entityType(),
                ignored -> new ControllerGeoRenderer<>());
        event.registerBlockEntityRenderer(
                MachineRegistries.FACTORY_CONTROLLER.entityType(),
                ignored -> new ControllerGeoRenderer<>());
        ControllerClientPublisher.setRendererInvalidation(() -> {
            VISUALS.clear();
            WARNED.clear();
        });
    }

    public static void registerTickListener() {
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> tick(event));
    }

    private static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        var entries = VISUALS.keySet().iterator();
        while (entries.hasNext()) {
            var entity = entries.next();
            if (level == null || entity.isRemoved() || entity.getLevel() != level || !level.hasChunkAt(entity.getBlockPos()) || level.getBlockEntity(entity.getBlockPos()) != entity) {
                ControllerClientPublisher.modelRendered(entity, false);
                entries.remove();
            }
        }
    }

    @Override
    public boolean shouldRenderOffScreen(T entity) {
        return ControllerClientPublisher.hasPublishedModel(entity);
    }

    @Override
    public int getViewDistance() {
        return ControllerClientPublisher.MODEL_VIEW_DISTANCE;
    }

    @Override
    public boolean shouldRender(T entity, Vec3 cameraPosition) {
        return ControllerClientPublisher.shouldRenderModel(entity, cameraPosition);
    }

    @Override
    public void render(T entity, float partialTick, PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
        var level = entity.getLevel();
        var state = entity.getBlockState();
        if (level == null || !level.isClientSide || entity.isRemoved() || state.hasProperty(ControllerAppearance.HIDDEN) && state.getValue(ControllerAppearance.HIDDEN) || MachineVisibilityClient.isComponentHidden(entity.getBlockPos())) {
            ControllerClientPublisher.modelRendered(entity, false);
            return;
        }
        var selected = ControllerClientPublisher.selectModel(entity);
        if (selected.isEmpty()) {
            VISUALS.remove(entity);
            return;
        }
        var model = selected.orElseThrow();
        var visual = VISUALS.get(entity);
        if (visual == null || !visual.registration.equals(model)) {
            visual = new Visual(model);
            VISUALS.put(entity, visual);
        }
        if (visual.failed) {
            ControllerClientPublisher.modelRendered(entity, false);
            return;
        }
        var renderPoses = new PoseStack();
        renderPoses.last().pose().set(poses.last().pose());
        renderPoses.last().normal().set(poses.last().normal());
        try {
            visual.update(entity, level.getGameTime());
            visual.model.getBakedModel(model.geometry());
            if (!GeckoLibCache.getBakedAnimations().containsKey(model.animation())) {
                throw new IllegalArgumentException("Controller animation resource was not loaded by GeckoLib");
            }
            MachineOrientation orientation;
            if (state.getBlock() instanceof FactoryControllerBlock) {
                orientation = FactoryControllerBlock.orientationOf(state);
            } else {
                orientation = MachineControllerBlock.orientationOf(state);
            }
            renderPoses.translate(.5, .5, .5);
            renderPoses.mulPose(rotation(orientation));
            renderPoses.translate(-.5, -.5, -.5);
            var type = RenderType.entityCutoutNoCull(model.texture());
            visual.renderer.render(renderPoses, visual, buffers, type, buffers.getBuffer(type), light, partialTick);
            ControllerClientPublisher.modelRendered(entity, true);
        } catch (RuntimeException invalid) {
            visual.failed = true;
            ControllerClientPublisher.modelRendered(entity, false);
            if (WARNED.add(model)) {
                ModularMachine.LOGGER
                        .warn("Controller model {} could not render; using the baked model", model.name(), invalid);
            }
        }
    }

    private static Quaternionf rotation(MachineOrientation orientation) {
        var right = orientation.right();
        var up = orientation.up();
        var back = orientation.back();
        return new Quaternionf().setFromNormalized(
                new Matrix3f(
                        right.getStepX(),
                        right.getStepY(),
                        right.getStepZ(),
                        up.getStepX(),
                        up.getStepY(),
                        up.getStepZ(),
                        back.getStepX(),
                        back.getStepY(),
                        back.getStepZ()));
    }

    static Supplier<ViewerModelPreview.Model> resolvePreview(ResourceLocation machine, boolean factory) {
        var registration = ControllerClientPublisher.defaultModel(machine).orElse(null);
        if (registration == null || !GeckoLibCache.getBakedModels().containsKey(registration.geometry()) || !GeckoLibCache.getBakedAnimations().containsKey(registration.animation())) {
            return null;
        }
        var textures = Minecraft.getInstance().getTextureManager();
        textures.getTexture(registration.texture());
        if (textures.getTexture(registration.texture(), null) == MissingTextureAtlasSprite.getTexture()) {
            return null;
        }
        return () -> preview(machine, factory, registration);
    }

    /** No BE, level, world selection or membership in the live renderer cache. */
    private static ViewerModelPreview.Model preview(ResourceLocation machine, boolean factory, KubeJSControllerClientRegistration.Model registration) {
        var visual = new Visual(registration);
        visual.model.isolate(registration.geometry());
        var handlers = ControllerClientPublisher.previewAnimations(machine);
        long start = Util.getMillis();
        var type = RenderType.entityCutoutNoCull(registration.texture());
        return new ViewerModelPreview.Model(type, (poses, target) -> {
            double elapsed = (Util.getMillis() - start) / 50D;
            long tick = (long) elapsed;
            if (visual.tick != tick) {
                visual.tick = tick;
                var context = new ControllerClientEvents.Context(
                        machine,
                        ViewerModelPreview.DIMENSION,
                        BlockPos.ZERO,
                        factory,
                        true,
                        ControllerAppearanceState.FORMED.getSerializedName(),
                        tick,
                        "{}");
                visual.apply(ControllerClientPublisher.previewAnimation(context, registration.name(), handlers));
            }
            visual.model.previewTime = elapsed;
            visual.renderer
                    .render(poses, visual, ignored -> target, type, target, LightTexture.FULL_BRIGHT, (float) (elapsed - tick));
        }, !handlers.isEmpty(), () -> visual.renderer.updateAnimatedTextureFrame(visual));
    }

    /**
     * Pure per-instance animation state; holding this value cannot keep a block
     * entity or world alive.
     */
    private static final class Visual implements GeoAnimatable {

        private final KubeJSControllerClientRegistration.Model registration;
        private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this, false);
        private final Model model = new Model();
        private final Renderer renderer = new Renderer(model);
        private List<ControllerClientEvents.Animation> stages = List.of();
        private RawAnimation animation;
        private long tick = Long.MIN_VALUE;
        private int transition = 5;
        private double speed = 1;
        private boolean stopped = true, pending, completed, failed;

        private Visual(KubeJSControllerClientRegistration.Model registration) {
            this.registration = registration;
        }

        private void update(BlockEntity entity, long currentTick) {
            if (tick == currentTick) {
                return;
            }
            tick = currentTick;
            apply(ControllerClientPublisher.animation(entity, registration.name()));
        }

        private void apply(ControllerClientEvents.AnimationEvent proposal) {
            var next = proposal.animations();
            boolean nextStopped = proposal.getPlayState() == 1 || next.isEmpty();
            transition = proposal.getTransitionLengthTicks();
            speed = proposal.getAnimationSpeed();
            if (!stages.equals(next) || stopped != nextStopped) {
                stages = next;
                stopped = nextStopped;
                animation = RawAnimation.begin();
                for (var stage : stages) {
                    if (model.getAnimation(this, stage.name()) == null) {
                        if (model.isolated != null) {
                            // A script may have proposed a clip for a live-only model.
                            // Keep the default geometry and wait for a usable proposal.
                            stopped = true;
                            animation = null;
                            return;
                        }
                        throw new IllegalArgumentException("Unknown controller animation " + stage.name());
                    }
                    if (stage.loop()) {
                        animation = animation.thenLoop(stage.name());
                    } else {
                        animation = animation.thenPlay(stage.name());
                    }
                }
                pending = !stopped;
                completed = false;
            }
        }

        private PlayState animate(AnimationState<Visual> state) {
            var controller = state.getController();
            controller.transitionLength(transition).setAnimationSpeed(speed);
            if (stopped || completed || animation == null) {
                return PlayState.STOP;
            }
            if (pending) {
                controller.forceAnimationReset();
                state.setAnimation(animation);
                pending = false;
            } else if (controller.hasAnimationFinished()) {
                completed = true;
                return PlayState.STOP;
            } else {
                state.setAnimation(animation);
            }
            return PlayState.CONTINUE;
        }

        @Override
        public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
            controllers.add(new AnimationController<>(this, "controller", 5, this::animate));
        }

        @Override
        public AnimatableInstanceCache getAnimatableInstanceCache() {
            return cache;
        }

        @Override
        public double getTick(Object relatedObject) {
            return tick;
        }

        @Override
        public boolean shouldPlayAnimsWhileGamePaused() {
            return model.isolated != null;
        }
    }

    private static final class Model extends GeoModel<Visual> {

        private BakedGeoModel isolated;
        private double previewTime;

        // GeckoLib's cache shares mutable bones. Copy their bind pose once and
        // keep the immutable cubes, texture and animation definitions shared.
        void isolate(ResourceLocation geometry) {
            var source = super.getBakedModel(geometry);
            isolated = new BakedGeoModel(
                    source.topLevelBones().stream().map(bone -> copyBone(bone, null)).toList(),
                    source.properties());
            getAnimationProcessor().setActiveModel(isolated);
        }

        private static GeoBone copyBone(GeoBone bone, GeoBone parent) {
            var copy = new GeoBone(
                    parent,
                    bone.getName(),
                    bone.getMirror(),
                    bone.getInflate(),
                    bone.shouldNeverRender(),
                    bone.getReset());
            var initial = bone.getInitialSnapshot();
            copy.updatePivot(bone.getPivotX(), bone.getPivotY(), bone.getPivotZ());
            copy.updateRotation(initial.getRotX(), initial.getRotY(), initial.getRotZ());
            copy.updatePosition(initial.getOffsetX(), initial.getOffsetY(), initial.getOffsetZ());
            copy.updateScale(initial.getScaleX(), initial.getScaleY(), initial.getScaleZ());
            copy.resetStateChanges();
            copy.getCubes().addAll(bone.getCubes());
            for (var child : bone.getChildBones()) {
                copy.getChildBones().add(copyBone(child, copy));
            }
            return copy;
        }

        @Override
        public BakedGeoModel getBakedModel(ResourceLocation location) {
            if (isolated != null) {
                return isolated;
            }

            return super.getBakedModel(location);
        }

        @Override
        public void handleAnimations(Visual visual, long id, AnimationState<Visual> state, float partialTick) {
            if (isolated != null) {
                state.setData(DataTickets.TICK, previewTime);
            }
            super.handleAnimations(visual, id, state, partialTick);
        }

        @Override
        public ResourceLocation getModelResource(Visual visual) {
            return visual.registration.geometry();
        }

        @Override
        public ResourceLocation getTextureResource(Visual visual) {
            return visual.registration.texture();
        }

        @Override
        public ResourceLocation getAnimationResource(Visual visual) {
            return visual.registration.animation();
        }
    }

    private static final class Renderer extends GeoObjectRenderer<Visual> {

        private Renderer(Model model) {
            super(model);
        }

        @Override
        public void preRender(PoseStack poses, Visual visual, BakedGeoModel model, MultiBufferSource buffers, VertexConsumer vertices, boolean rerender, float partialTick, int light, int overlay, int color) {
            objectRenderTranslations = new Matrix4f(poses.last().pose());
            scaleModelForRender(scaleWidth, scaleHeight, poses, visual, model, rerender, partialTick, light, overlay);
            poses.translate(.5, 0, .5);
        }
    }
}
