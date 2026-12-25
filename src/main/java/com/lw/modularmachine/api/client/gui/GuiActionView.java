package com.lw.modularmachine.api.client.gui;

/** Only valid during a button press. Availability includes the host's current permission check. */
public interface GuiActionView {

    boolean has(String action);

    boolean isAvailable(String action);

    /** Request the clicked button's declared action once. Execution follows successful callback return. */
    boolean trigger(String action);
}
