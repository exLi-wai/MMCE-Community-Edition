package com.lw.modularmachine.client.ui;

/** A floating sibling anchored to a panel in the same coordinate space. */
public final class SidePanelElement extends UiContainer {

    public enum Edge {
        LEFT,
        RIGHT,
        TOP,
        BOTTOM
    }

    public SidePanelElement(UiBounds anchor, Edge edge, int offset, int width, int height) {
        super(UiLayer.FOREGROUND, switch (edge) {
            case LEFT -> new UiBounds(anchor.x() - width, anchor.y() + offset, width, height);
            case RIGHT -> new UiBounds(anchor.x() + anchor.width(), anchor.y() + offset, width, height);
            case TOP -> new UiBounds(anchor.x() + offset, anchor.y() - height, width, height);
            case BOTTOM -> new UiBounds(anchor.x() + offset, anchor.y() + anchor.height(), width, height);
        }, false);
        floating(false);
    }
}
