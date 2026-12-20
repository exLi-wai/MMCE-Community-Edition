package com.lw.modularmachine.integration.kubejs.smart;

import dev.latvian.mods.rhino.util.HideFromJS;
import com.lw.modularmachine.machine.smart.SmartInterfaceType;

/**
 * Original chainable numerical interface declaration; machines capture values
 * by copy.
 */
public final class KubeJSSmartInterfaceType {
  private final Thread owner = Thread.currentThread();
  private final String type;
  private final double defaultValue;
  private double minimum = -Double.MAX_VALUE, maximum = Double.MAX_VALUE;
  private String header = "", valueLabel = "", footer = "", notEqualMessage = "", jeiTooltip = "";
  private int priority, jeiTooltipArgs = 2;

  private KubeJSSmartInterfaceType(String type, double defaultValue) {
    this.type = type;
    this.defaultValue = defaultValue;
    capture();
  }

  public KubeJSSmartInterfaceType setRange(double minimum, double maximum) {
    mutable();
    this.minimum = minimum;
    this.maximum = maximum;
    capture();
    return this;
  }

  public static KubeJSSmartInterfaceType create(String type, double defaultValue) {
    return new KubeJSSmartInterfaceType(type, defaultValue);
  }

  public KubeJSSmartInterfaceType setHeaderInfo(String text) {
    header = text(text);
    return this;
  }

  public KubeJSSmartInterfaceType setValueInfo(String text) {
    valueLabel = text(text);
    return this;
  }

  public KubeJSSmartInterfaceType setFooterInfo(String text) {
    footer = text(text);
    return this;
  }

  public KubeJSSmartInterfaceType setNotEqualMessage(String text) {
    notEqualMessage = text(text);
    return this;
  }

  public KubeJSSmartInterfaceType setPriority(int priority) {
    mutable();
    this.priority = priority;
    return this;
  }

  public KubeJSSmartInterfaceType setJeiTooltip(String text, int argsCount) {
    jeiTooltip = text(text);
    jeiTooltipArgs = argsCount;
    capture();
    return this;
  }

  private String text(String text) {
    mutable();
    if (text == null || text.length() > 256) {
      throw new IllegalArgumentException("Smart interface text exceeds 256 characters");
    }
    return text;
  }

  private void mutable() {
    if (Thread.currentThread() != owner) {
      throw new IllegalStateException("Smart interface declaration used outside its creating thread");
    }
  }

  @HideFromJS
  public SmartInterfaceType capture() {
    mutable();
    return new SmartInterfaceType(
        type,
        defaultValue,
        minimum,
        maximum,
        header,
        valueLabel,
        footer,
        priority,
        notEqualMessage,
        jeiTooltip,
        jeiTooltipArgs);
  }
}
