package com.lw.modularmachine.api;

/** Names local to a machine or recipe. Registry IDs follow Minecraft syntax. */
public final class DefinitionNames {

    public static final int MAX_LENGTH = 64;

    private DefinitionNames() {}

    public static boolean validLocalId(String value) {
        return value != null && value.length() <= MAX_LENGTH && validLabel(value);
    }

    public static boolean validLabel(String value) {
        return valid(value, false);
    }

    /**
     * The empty selector addresses unlabelled hatches. Only selectors allow a colon.
     */
    public static boolean validSelector(String value) {
        return value != null && value.length() <= MAX_LENGTH && (value.isEmpty() || valid(value, true));
    }

    private static boolean valid(String value, boolean allowColon) {
        if (value == null || value.isEmpty() || value.startsWith(" ") || value.endsWith(" ")) {
            return false;
        }
        for (int offset = 0; offset < value.length();) {
            int code = value.codePointAt(offset);
            if (!Character.isLetterOrDigit(code) && code != ' ' && code != '_' && code != '.' && code != '-' && !(allowColon && code == ':')) {
                return false;
            }
            offset += Character.charCount(code);
        }
        return true;
    }
}
