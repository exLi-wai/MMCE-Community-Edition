package com.lw.modularmachine.integration.kubejs.gui;

import java.util.function.Predicate;

/** Only the clicked button's declared action can be requested, once, during its callback. */
public final class KubeJSGuiActionContext {

    private final Predicate<String> has, available, trigger;

    KubeJSGuiActionContext(Predicate<String> has, Predicate<String> available, Predicate<String> trigger) {
        this.has = has;
        this.available = available;
        this.trigger = trigger;
    }

    public boolean has(String action) {
        return has.test(action);
    }

    public boolean isAvailable(String action) {
        return available.test(action);
    }

    public boolean trigger(String action) {
        return trigger.test(action);
    }
}
