package com.lw.modularmachine.integration.kubejs;

import dev.latvian.mods.rhino.util.HideFromJS;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/**
 * Internal shared bounds and canonical namespace checks for KubeJS callback
 * IDs.
 */
@HideFromJS
public final class KubeJSRegistrationIds {
  /** Internal integration bridge; unavailable to scripts. */
  @HideFromJS
  public static final int MAX_ID_LENGTH = 256;
  /** Internal integration bridge; unavailable to scripts. */
  @HideFromJS
  public static final int MAX_HANDLERS = 256;

  private KubeJSRegistrationIds() {
  }

  /** Internal integration bridge; unavailable to scripts. */
  @HideFromJS
  public static ResourceLocation parse(String value) {
    ResourceLocation id = value == null ? null : ResourceLocation.tryParse(value);
    if (id == null
        || !id.getNamespace().equals("kubejs")
        || id.getPath().isEmpty()
        || value.length() > MAX_ID_LENGTH
        || !id.toString().equals(value)) {
      return null;
    }

    return id;
  }

  /** Internal integration bridge; unavailable to scripts. */
  @HideFromJS
  public static boolean claim(Set<ResourceLocation> identifiers, ResourceLocation id, int maximum) {
    return maximum > 0 && identifiers.size() < maximum && identifiers.add(id);
  }
}
