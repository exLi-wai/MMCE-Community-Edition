package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.IdentityHashMap;
import java.util.Map;

/** Render-thread, per catalog view. Only the baked model's eligibility survives changes of layer or candidate. */
final class PreviewModelFaces {

    static final int ORIGINAL = -1;
    private static final Direction[] FACES = Direction.values();
    private final Map<BlockState, Qualification> known = new IdentityHashMap<>();

    private record Qualification(BakedModel model, boolean directional) {}

    int visible(PreviewBlockView view, PreviewSceneData.Entry entry, BlockState state, BakedModel model, int step) {
        var result = known.get(state);
        if (result == null || result.model() != model) {
            boolean directional;
            try {
                directional = directional(state, model);
            } catch (RuntimeException unsupported) {
                directional = false;
            }
            result = new Qualification(model, directional);
            known.put(state, result);
        }
        var pos = entry.position();
        if (!result.directional() || !entry.previewData(step).isEmpty() || !state.isSolidRender(view, pos)) {
            return ORIGINAL;
        }
        try {
            int mask = 0;
            for (var face : FACES) {
                if (Block.shouldRenderFace(state, view, pos, face, pos.relative(face))) {
                    mask |= 1 << face.ordinal();
                }
            }
            return mask;
        } catch (RuntimeException unsupported) {
            return ORIGINAL;
        }
    }

    private static boolean directional(BlockState state, BakedModel model) {
        // SimpleBakedModel returns its fixed unculled list for every layer and seed. A subclass need not.
        return model.getClass() == SimpleBakedModel.class && !state.hasBlockEntity() && state.getFluidState().isEmpty() && !model.isCustomRenderer() && model.getQuads(state, null, RandomSource.create(0), ModelData.EMPTY, null).isEmpty();
    }
}
