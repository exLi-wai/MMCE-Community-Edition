package com.lw.modularmachine.machine.smart;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

/**
 * Immutable machine-owned numerical type. UI text is translation data, never
 * executable formatting.
 */
public record SmartInterfaceType(
    String id,
    double defaultValue,
    double minimum,
    double maximum,
    String header,
    String valueLabel,
    String footer,
    int priority,
    String notEqualMessage,
    String jeiTooltip,
    int jeiTooltipArgsCount) {
  public SmartInterfaceType(String id, double defaultValue, double minimum, double maximum, String header, String valueLabel, String footer, int priority) {
    this(id, defaultValue, minimum, maximum, header, valueLabel, footer, priority, "", "", 2);
  }

  public SmartInterfaceType(String id, double defaultValue, double minimum, double maximum, String header, String valueLabel, String footer) {
    this(id, defaultValue, minimum, maximum, header, valueLabel, footer, 0);
  }

  public SmartInterfaceType {
    ResourceSelector.require(id);
    if (id.isEmpty()
        || !Double.isFinite(defaultValue)
        || !Double.isFinite(minimum)
        || !Double.isFinite(maximum)
        || minimum > maximum
        || defaultValue < minimum
        || defaultValue > maximum
        || header == null
        || valueLabel == null
        || footer == null
        || header.length() > 256
        || valueLabel.length() > 256
        || footer.length() > 256
        || notEqualMessage == null
        || notEqualMessage.length() > 256
        || jeiTooltip == null
        || jeiTooltip.length() > 256
        || jeiTooltipArgsCount < 0
        || jeiTooltipArgsCount > 2) {
      throw new IllegalArgumentException("Invalid numerical smart interface type");
    }
  }

  public boolean accepts(double value) {
    return Double.isFinite(value) && value >= minimum && value <= maximum;
  }

}
