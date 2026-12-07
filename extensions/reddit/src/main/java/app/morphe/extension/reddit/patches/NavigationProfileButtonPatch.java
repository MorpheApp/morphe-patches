/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function0;

/**
 * Shows the 'You' tab as an icon button in the Home top bar while it is removed from the navigation bar.
 */
@SuppressWarnings("unused")
public final class NavigationProfileButtonPatch {

    public interface AvatarIconFactory {
        // Method is added during patching.
        Object patch_createAvatarIcon(Object composer);
    }

    // Weak because the factory holds a Context.
    private static WeakReference<Object> avatarIconFactoryRef = new WeakReference<>(null);

    @Nullable
    private static Object brandStyle;

    private static boolean brandStyleLookedUp;

    // Read once so the Compose slot table shape stays fixed until restart.
    private static final boolean ENABLED =
            isPatchIncluded() && HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_PROFILE);

    // Must use anonymous declaration.
    // Using a lambda creates a different bytecode that throws AbstractMethodError when clicked.
    private static final Function0<Object> OPEN_PROFILE_CLICK = () -> {
        try {
            HideNavigationButtonsPatch.openProfileScreen();
        } catch (Exception ex) {
            Logger.printException(() -> "Profile button click failure", ex);
        }
        return null;
    };

    // Must use anonymous declaration, for the same reason as the click.
    private static final Function0<Object> OPEN_ACCOUNT_SWITCHER_LONG_CLICK = () -> {
        try {
            HideNavigationButtonsPatch.longClickProfileTab();
        } catch (Exception ex) {
            Logger.printException(() -> "Profile button long click failure", ex);
        }
        return null;
    };

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean isEnabled() {
        return ENABLED
                && (avatarIconFactoryRef.get() != null || HideNavigationButtonsPatch.getProfileIcon() != null)
                && HideNavigationButtonsPatch.canOpenProfileTab();
    }

    /**
     * Injection point.
     */
    public static void setAvatarIconFactory(Object factory) {
        avatarIconFactoryRef = new WeakReference<>(factory);
    }

    /**
     * Injection point.
     *
     * @return The user's avatar while signed in, otherwise the generic You icon, or null if neither is known yet.
     */
    @Nullable
    public static Object getIcon(Object composer) {
        Object factory = avatarIconFactoryRef.get();
        if (factory != null) {
            try {
                Object avatarIcon = ((AvatarIconFactory) factory).patch_createAvatarIcon(composer);
                if (avatarIcon != null) {
                    return avatarIcon;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getIcon failure", ex);
            }
        }
        return HideNavigationButtonsPatch.getProfileIcon();
    }

    /**
     * Injection point.
     *
     * @param plainStyle      Plain button style.
     * @param brandClassStyle Any button style of the class that has the Brand style.
     * @return The Brand button style, or the given Plain style if it can't be found.
     */
    public static Object getBrandStyle(Object plainStyle, Object brandClassStyle) {
        if (!brandStyleLookedUp) {
            brandStyleLookedUp = true;
            try {
                for (Field field : brandClassStyle.getClass().getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object value = field.get(null);
                    if (value != null && "Brand".equals(value.toString())) {
                        brandStyle = value;
                        break;
                    }
                }
                if (brandStyle == null) {
                    Logger.printException(() -> "Brand button style not found");
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getBrandStyle failure", ex);
            }
        }
        return brandStyle != null ? brandStyle : plainStyle;
    }

    /**
     * Injection point.
     */
    public static Function0<Object> getClick() {
        return OPEN_PROFILE_CLICK;
    }

    /**
     * Injection point.
     *
     * @param click Click of a design system button.
     * @return The long click of the button, which opens the account switcher like the Profile tab,
     * if the click is the profile button's, otherwise null.
     */
    @Nullable
    public static Function0<Object> getLongClick(Function0<?> click) {
        return click == OPEN_PROFILE_CLICK ? OPEN_ACCOUNT_SWITCHER_LONG_CLICK : null;
    }
}
