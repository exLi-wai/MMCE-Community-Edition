package com.lw.modularmachine.api.client.gui;

/** Read-only host bindings for this callback. Missing values yield false, zero or empty text. */
public interface GuiStateView {

    boolean has(String key);

    boolean flag(String key);

    double number(String key);

    double ratio(String key);

    String text(String key);
}
