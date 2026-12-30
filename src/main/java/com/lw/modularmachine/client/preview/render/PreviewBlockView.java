package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.preview.PreviewBlockData;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

/** Render-thread schematic neighbors; never passed to packing workers. */
public final class PreviewBlockView implements BlockAndTintGetter {

    private static final ThreadLocal<Integer> ACTIVE_MACHINE_COLOR = new ThreadLocal<>();
    private final PreviewRenderScene scene;
    private int layer, step;

    enum Source {

        WORLD,
        GUI,
        THUMBNAIL,
        DETAILS;

        boolean catalog() {
            return this == THUMBNAIL || this == DETAILS;
        }
    }

    private final Source source;
    private final PreviewModelFaces faces;
    private final boolean worldNeighbors;
    private PreviewLevel level;

    private record VisualEntity(BlockEntity entity, PreviewBlockData data) {}

    private final LinkedHashMap<BlockPos, VisualEntity> entities = new LinkedHashMap<>(16, .75F, true);
    private final Set<BlockState> failedEntities = new HashSet<>();

    public PreviewBlockView(PreviewRenderScene scene, int layer, int step) {
        this(scene, layer, step, Source.GUI);
    }

    PreviewBlockView(PreviewRenderScene scene, int layer, int step, Source source) {
        this.scene = scene;
        this.layer = layer;
        this.step = step;
        this.source = source;
        faces = source.catalog() ? new PreviewModelFaces() : null;
        worldNeighbors = source == Source.WORLD;
    }

    Source source() {
        return source;
    }

    void setState(int layer, int step) {
        this.layer = layer;
        this.step = step;
    }

    public int machineColor() {
        return scene.machineColor();
    }

    public static int activeMachineColor() {
        Integer color = ACTIVE_MACHINE_COLOR.get();
        return color == null ? -1 : color;
    }

    public static Scope pushMachineColor(int color) {
        Integer previous = ACTIVE_MACHINE_COLOR.get();
        ACTIVE_MACHINE_COLOR.set(color & 0xFFFFFF);
        return () -> {
            if (previous == null) {
                ACTIVE_MACHINE_COLOR.remove();
            } else {
                ACTIVE_MACHINE_COLOR.set(previous);
            }
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }

    @Override
    public BlockState getBlockState(BlockPos position) {
        var entry = scene.at(position);
        if (entry == null && worldNeighbors) {
            var level = Minecraft.getInstance().level;
            if (level != null && level.hasChunkAt(position)) {
                return level.getBlockState(position);
            }

            return Blocks.AIR.defaultBlockState();
        }
        if (entry == null || entry.states().isEmpty() || layer != Integer.MIN_VALUE && position.getY() != layer) {
            return Blocks.AIR.defaultBlockState();
        }
        return entry.states().get(Math.floorMod(step, entry.states().size()));
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    PreviewBlockData previewData(BlockPos position) {
        if (source == Source.THUMBNAIL) {
            return PreviewBlockData.EMPTY;
        }
        var entry = scene.at(position);

        return entry == null ? PreviewBlockData.EMPTY : entry.previewData(step);
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        var state = getBlockState(pos);
        // GUI previews use the baked controller without invoking live controller
        // renderers.
        if (!worldNeighbors && (state.getBlock() instanceof MachineControllerBlock || state.getBlock() instanceof FactoryControllerBlock)) {
            return null;
        }
        if (!state.hasBlockEntity() || !(state.getBlock() instanceof EntityBlock factory) || failedEntities.contains(state)) {
            return null;
        }
        var cached = entities.get(pos);
        var data = previewData(pos);
        if (cached != null && cached.entity().getBlockState() == state && cached.data().equals(data)) {
            return cached.entity();
        }
        try {
            // Detached visual instances: never inserted into a level, ticked, or fed
            // live inventory/NBT. Script preview data is a separate defensive copy.
            var entity = factory.newBlockEntity(pos, state);
            if (entity != null) {
                if (level == null) {
                    level = new PreviewLevel(this, Minecraft.getInstance().level);
                }
                entity.setLevel(level);
                if (!data.isEmpty()) {
                    entity.loadWithComponents(data.compound(), level.registryAccess());
                }
                entities.put(pos.immutable(), new VisualEntity(entity, data));
                while (entities.size() > 2048) {
                    entities.remove(entities.keySet().iterator().next());
                }
            }
            return entity;
        } catch (RuntimeException failure) {
            failedEntities.add(state);
            ModularMachine.LOGGER.warn("Cannot create preview block entity for {}", state, failure);
            return null;
        }
    }

    int visibleFaces(PreviewSceneData.Entry entry, BlockState state, BakedModel model) {
        if (faces == null) {
            return PreviewModelFaces.ORIGINAL;
        }

        return faces.visible(this, entry, state, model, step);
    }

    ModelData modelData(BlockPos pos, BlockState state) {
        if (source.catalog() && !state.hasBlockEntity()) {
            return ModelData.EMPTY;
        }
        var world = Minecraft.getInstance().level;
        if (worldNeighbors && world != null && world.hasChunkAt(pos) && world.getBlockState(pos).getBlock() == state.getBlock()) {
            var entity = world.getBlockEntity(pos);
            if (entity != null) {
                return entity.getModelData();
            }
        }
        var entity = getBlockEntity(pos);
        return entity == null ? ModelData.EMPTY : entity.getModelData();
    }

    @Override
    public int getHeight() {
        return Minecraft.getInstance().level.getHeight();
    }

    @Override
    public int getMinBuildHeight() {
        return Minecraft.getInstance().level.getMinBuildHeight();
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        return Minecraft.getInstance().level.getShade(direction, shade);
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return Minecraft.getInstance().level.getLightEngine();
    }

    @Override
    public int getBrightness(LightLayer type, BlockPos pos) {
        return 15;
    }

    @Override
    public int getRawBrightness(BlockPos pos, int amount) {
        return 15;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return Minecraft.getInstance().level.getBlockTint(pos, resolver);
    }
}
