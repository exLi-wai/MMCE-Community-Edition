package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.menu.PlayerInventorySlots.Position;

import java.util.Map;

/** Content origin and row width of the original item bus atlases, in menu-local pixels. */
public record ClassicItemLayout(int x, int y, int columns) {

    private static final int PITCH = 18;
    private static final ClassicItemLayout FALLBACK = new ClassicItemLayout(8, 18, 9);
    private static final Map<String, ClassicItemLayout> TIERS = Map.of(
            "tiny", new ClassicItemLayout(81, 30, 1),
            "small", new ClassicItemLayout(70, 18, 2),
            "normal", new ClassicItemLayout(61, 18, 3),
            "reinforced", new ClassicItemLayout(61, 13, 3),
            "big", new ClassicItemLayout(52, 18, 4),
            "huge", new ClassicItemLayout(53, 8, 4),
            "ludicrous", new ClassicItemLayout(17, 8, 8));

    public ClassicItemLayout {
        if (columns <= 0) {
            throw new IllegalArgumentException("Item layout requires positive columns");
        }
    }

    public static ClassicItemLayout forTier(String tier) {
        return TIERS.getOrDefault(tier, FALLBACK);
    }

    public Position position(int index) {
        return new Position(x + index % columns * PITCH, y + index / columns * PITCH);
    }
}
