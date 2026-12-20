package com.lw.modularmachine.block;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;

/**
 * Native recipe resource anchors whose structure parts can carry an exact
 * selector.
 */
public class RecipeResourceHatchBlock extends MachineCasingBlock implements ResourceSelectorBlock {
  public RecipeResourceHatchBlock(Properties properties) {
    super(properties);
  }
}
