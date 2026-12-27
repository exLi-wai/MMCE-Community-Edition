package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;

/** Internal client-thread subscription. Only the current handle can deliver a scene to its owner. */
public final class PreviewRequest implements AutoCloseable {

    private final PreviewSceneCache owner;
    private final PreviewSceneCache.Key key;
    private final MachinePreviewDefinition.Layout source;
    private final boolean details;
    private PreviewSceneCache.Entry entry;
    private boolean closed;

    PreviewRequest(PreviewSceneCache owner, PreviewSceneCache.Key key, MachinePreviewDefinition.Layout source, boolean details) {
        this.owner = owner;
        this.key = key;
        this.source = source;
        this.details = details;
        if (current()) {
            entry = owner.acquire(key, source, details);
        }
    }

    public boolean current() {
        return !closed && owner.current(key);
    }

    public boolean matches(MachinePreviewDefinition.Layout expected) {
        return current() && source == expected;
    }

    public PreparedPreview poll() {
        if (!current()) {
            return null;
        }
        if (entry == null) {
            entry = owner.acquire(key, source, details);
        }
        return entry == null ? null : entry.result;
    }

    public boolean failed() {
        return entry != null && entry.failed;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            owner.release(entry, details);
            entry = null;
        }
    }
}
