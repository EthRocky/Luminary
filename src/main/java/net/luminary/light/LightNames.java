package net.luminary.light;

/**
 * The rule for light and group names: 1 to {@value #MAX_LENGTH} characters, each a letter A-Z or
 * a-z, a digit, or one of {@code _ - . +}. That is the set a single-word command argument takes, so
 * every name can be typed in a command as it is. A name from an older save that breaks the rule can
 * still be typed in double quotes, as the commands take a quoted name too. Safe from any thread.
 */
public final class LightNames {

    /** The longest name allowed. */
    public static final int MAX_LENGTH = 64;

    private LightNames() {}

    /** The group word that means no group, in any case: {@code setgroup <light> none} and the editor's
     *  Group box take the light out of its group with it, as {@code -} does, so no group can
     *  be called either. */
    public static final String NO_GROUP = "none";

    /** True when {@code group} is a word for no group: {@link #NO_GROUP} in any case, or {@code -}. */
    public static boolean meansNoGroup(String group) {
        return group != null && (group.equalsIgnoreCase(NO_GROUP) || group.equals("-"));
    }

    /** Null when {@code name} can be a group's name: the name rule, and not a word for no group. */
    public static String groupProblem(String name) {
        if (meansNoGroup(name)) return "A group can't be named 'none' or '-': those take a light out of its group.";
        return problem(name);
    }

    /** True when {@code name} keeps the rule; false for null. */
    public static boolean isValid(String name) {
        return problem(name) == null;
    }

    /** Null when {@code name} keeps the rule, else a short sentence saying why it doesn't. */
    public static String problem(String name) {
        if (name == null || name.isEmpty()) return "A name can't be empty.";
        if (name.length() > MAX_LENGTH) return "A name can be at most " + MAX_LENGTH + " characters long.";
        for (int i = 0; i < name.length(); i++) {
            if (!allowed(name.charAt(i))) return "A name can only use letters, digits and _ - . +, with no spaces.";
        }
        return null;
    }

    private static boolean allowed(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '_' || c == '-' || c == '.' || c == '+';
    }
}
