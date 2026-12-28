package com.lw.modularmachine.machine.recipe.routing;

/** Numeric input isolation is independent of the component selector. */
public final class InputGroup {

    public static final int SHARED = -1;

    private InputGroup() {}

    public static boolean valid(int group) {
        return group == SHARED || group > 0;
    }

    public static int require(int group) {
        if (!valid(group)) {
            throw new IllegalArgumentException("Input group must be -1 or positive");
        }

        return group;
    }

    public static boolean includes(int selected, int hatchGroup) {
        return hatchGroup == SHARED || selected == hatchGroup;
    }
}
