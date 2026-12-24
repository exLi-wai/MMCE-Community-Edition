package com.lw.modularmachine.api.recipe;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Objects;

/**
 * Start-only factory thread selection; paid runs retain their admitted owner.
 */
public record RecipeExecutionOptions(String threadName, int maxThreads) {

    public static final RecipeExecutionOptions NONE = new RecipeExecutionOptions("", 0);

    public static final MapCodec<RecipeExecutionOptions> MAP_CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance
                    .group(
                            Codec.STRING.optionalFieldOf("thread_name", "").forGetter(RecipeExecutionOptions::threadName),
                            Codec.INT.optionalFieldOf("max_threads", 0).forGetter(RecipeExecutionOptions::maxThreads))
                    .apply(instance, RecipeExecutionOptions::new));

    public static final Codec<RecipeExecutionOptions> CODEC = MAP_CODEC.codec();

    public RecipeExecutionOptions {
        Objects.requireNonNull(threadName, "threadName");
        if (!threadName.isEmpty() && !validThreadName(threadName) || maxThreads < 0) {
            throw new IllegalArgumentException("Invalid recipe factory thread selection");
        }
    }

    public boolean accepts(String threadId) {
        return threadName.isEmpty() || threadName.equals(threadId);
    }

    /**
     * Resource locations are ASCII. The network UTF limit also fits NBT and item
     * components.
     */
    public static boolean validRecipeId(ResourceLocation id) {
        return id != null && !id.getPath().isEmpty() && id.getNamespace().length() + 1L + id.getPath().length() <= FriendlyByteBuf.MAX_STRING_LENGTH;
    }

    public static boolean validThreadName(String name) {
        return name != null && !name.isBlank() && name.length() <= 64 && name.codePoints().noneMatch(Character::isISOControl);
    }
}
