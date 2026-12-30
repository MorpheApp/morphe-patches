package app.morphe.extension.youtube.patches;

import app.morphe.extension.shared.Utils;

public class VersionCheckPatch {
    private static boolean isVersionOrGreater(String version) {
        return Utils.getAppVersionName().compareTo(version) >= 0;
    }

    public static final boolean IS_20_27_OR_GREATER = isVersionOrGreater("20.27.00");

    public static final boolean IS_20_31_OR_GREATER = isVersionOrGreater("20.31.00");

    public static final boolean IS_20_37_OR_GREATER = isVersionOrGreater("20.37.00");

    public static final boolean IS_20_39_OR_GREATER = isVersionOrGreater("20.39.00");

    public static final boolean IS_21_10_OR_GREATER = isVersionOrGreater("21.10.00");

    public static final boolean IS_21_15_OR_GREATER = isVersionOrGreater("21.15.00");

    public static final boolean IS_21_17_OR_GREATER = isVersionOrGreater("21.17.00");

    public static final boolean IS_21_21_OR_GREATER = isVersionOrGreater("21.21.00");

    public static final boolean IS_21_29_OR_GREATER = isVersionOrGreater("21.29.00");

    public static final boolean IS_21_30_OR_GREATER = isVersionOrGreater("21.30.00");

    public static final boolean IS_21_35_OR_GREATER = isVersionOrGreater("21.35.00");

    public static final boolean IS_21_36_OR_GREATER = isVersionOrGreater("21.36.00");

    public static final boolean IS_21_39_OR_GREATER = isVersionOrGreater("21.39.00");

    public static final boolean IS_21_49_OR_GREATER = isVersionOrGreater("21.49.00");

    public static final boolean IS_21_51_OR_GREATER = isVersionOrGreater("21.51.00");
}
