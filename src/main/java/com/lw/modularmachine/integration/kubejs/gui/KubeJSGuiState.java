package com.lw.modularmachine.integration.kubejs.gui;

import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** Callback-local reads. The host detaches the views backing these functions on return. */
public final class KubeJSGuiState {

    private final Predicate<String> has, flag;
    private final ToDoubleFunction<String> number, ratio;
    private final Function<String, String> text;

    KubeJSGuiState(Predicate<String> has, Predicate<String> flag, ToDoubleFunction<String> number, ToDoubleFunction<String> ratio, Function<String, String> text) {
        this.has = has;
        this.flag = flag;
        this.number = number;
        this.ratio = ratio;
        this.text = text;
    }

    public boolean has(String key) {
        return has.test(key);
    }

    public boolean flag(String key) {
        return flag.test(key);
    }

    public double number(String key) {
        return number.applyAsDouble(key);
    }

    public double ratio(String key) {
        return ratio.applyAsDouble(key);
    }

    public String text(String key) {
        return text.apply(key);
    }
}
