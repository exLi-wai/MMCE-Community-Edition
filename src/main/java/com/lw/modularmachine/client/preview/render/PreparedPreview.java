package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.PreviewLayout;
import com.lw.modularmachine.client.preview.model.PreviewState;

import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Internal immutable CPU result. No widget, camera, renderer, virtual level or GPU state. */
public final class PreparedPreview {

    private final PreviewLayout layout;
    private final PreviewRenderScene scene;
    private final long retainedBytes;
    private final PreviewTransitions transitions;
    private final Map<Long, List<PreviewSceneData.Entry>> entityCandidates;

    /** Non-catalog selections are captured incrementally on the client. */
    public static PreparedPreview draft(PreviewLayout layout) {
        return new PreparedPreview(layout, PreviewState::entityCandidate, false, () -> {});
    }

    static PreparedPreview build(MachinePreviewDefinition.Layout source, int color, Map<BlockState, PreviewState> states, Runnable checkpoint) {
        var layout = PreviewLayout.expand(source, color, states, checkpoint);
        return new PreparedPreview(layout, state -> states.get(state).entity(), true, checkpoint);
    }

    private PreparedPreview(PreviewLayout layout, Predicate<BlockState> candidate, boolean catalog, Runnable checkpoint) {
        this.layout = layout;
        scene = PreviewRenderScene.create(layout, checkpoint);
        entityCandidates = PreviewBlockEntityRenderer.candidates(scene, candidate, checkpoint);
        transitions = catalog ? PreviewTransitions.index(scene, checkpoint) : PreviewTransitions.DIRECT;
        long candidates = entityCandidates.values().stream().mapToLong(entries -> 160L + 4L * entries.size()).sum();
        retainedBytes = layout.retainedBytes() + transitions.retainedBytes() + candidates + 512L + 384L * scene.sections().size() + 4L * (layout.scene().entries().size() + scene.animated().size());
    }

    PreviewTransitions transitions() {
        return transitions;
    }

    long retainedBytes() {
        return retainedBytes;
    }

    public PreviewLayout layout() {
        return layout;
    }

    PreviewRenderScene scene() {
        return scene;
    }

    Map<Long, List<PreviewSceneData.Entry>> entityCandidates() {
        return entityCandidates;
    }
}
