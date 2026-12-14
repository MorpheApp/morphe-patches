/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6426
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static android.provider.Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS;
import static android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS;
import static android.provider.Settings.EXTRA_APP_PACKAGE;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.LocusId;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.Collections;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class ChatBubblesPatch {

    private static final String CHANNEL_ID = "morphe_chat_bubbles";
    private static final String SHORTCUT_PREFIX = "morphe_chat_bubble_";
    private static final String CONVERSATION_CATEGORY = "android.shortcut.conversation";
    private static final String CHAT_ROOM_URI_PREFIX = "https://chat.reddit.com/room/";
    private static final String EXTRA_ROOM_ID = "room_id";
    private static final int BUBBLE_DESIRED_HEIGHT_DP = 600;

    @Nullable
    private static Object marker;
    @Nullable
    private static Boolean bubbleActivityAvailable;

    private ChatBubblesPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Nullable
    public static ArrayList addBubbleAction(@Nullable ArrayList actions, @Nullable Object newMarker) {
        try {
            if (actions == null || newMarker == null
                    || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || !Settings.CHAT_BUBBLES.get()) {
                return actions;
            }
            Context ctx = Utils.getContext();
            if (ctx == null || !isBubbleActivityAvailable(ctx)) {
                return actions;
            }
            for (Object item : actions) {
                if (item == null) {
                    continue;
                }
                String name = item.getClass().getName();
                if (name.endsWith("$Accept")
                        || name.endsWith("$Ignore")
                        || name.endsWith("$ReportSpam")) {
                    return actions;
                }
            }
            if (marker == null) {
                marker = newMarker;
            }
            // Return a fresh list so the non-parcelable marker identity is never saved into args.
            ArrayList updated = new ArrayList(actions.size() + 1);
            updated.add(marker);
            updated.addAll(actions);
            return updated;
        } catch (Throwable ex) {
            Logger.printException(() -> "addBubbleAction failure", ex);
            return actions;
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean isBubbleActivityAvailable(Context ctx) {
        if (bubbleActivityAvailable == null) {
            try {
                ctx.getPackageManager().getActivityInfo(
                        new ComponentName(ctx, ChatBubbleActivity.class), 0);
                bubbleActivityAvailable = Boolean.TRUE;
            } catch (PackageManager.NameNotFoundException ex) {
                // Root installs mount over the original APK and keep its unmodified manifest.
                Logger.printInfo(() -> "ChatBubbleActivity is not registered in the manifest", ex);
                bubbleActivityAvailable = Boolean.FALSE;
            }
        }
        return bubbleActivityAvailable;
    }

    public static boolean isBubbleAction(@Nullable Object type) {
        return type != null && type == marker;
    }

    @Nullable
    public static String getActionLabel(@Nullable Object type) {
        try {
            if (!isBubbleAction(type)) {
                return null;
            }
            return str("morphe_chat_bubbles_action");
        } catch (Throwable ex) {
            Logger.printException(() -> "getActionLabel failure", ex);
            return null;
        }
    }

    public static boolean onQuickAction(@Nullable String chatId, @Nullable Object type) {
        try {
            if (!isBubbleAction(type)) {
                return false;
            }
            openBubble(chatId);
            return true;
        } catch (Throwable ex) {
            Logger.printException(() -> "onQuickAction failure", ex);
            return isBubbleAction(type);
        }
    }

    public static void onChatScreenClosed(@Nullable Activity activity) {
        try {
            if (activity instanceof ChatBubbleActivity
                    && !activity.isFinishing()
                    && !activity.isChangingConfigurations()) {
                activity.finish();
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "onChatScreenClosed failure", ex);
        }
    }

    private static void openBubble(@Nullable String roomId) {
        Context ctx = Utils.getContext();
        if (ctx == null) {
            return;
        }
        if (roomId == null || roomId.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Utils.showToastShort(str("morphe_chat_bubbles_failed"));
            return;
        }
        postBubbleNotification(ctx, roomId);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static void postBubbleNotification(Context ctx, String roomId) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) {
                Utils.showToastShort(str("morphe_chat_bubbles_failed"));
                return;
            }
            if (!nm.areNotificationsEnabled()) {
                Utils.showToastShort(str("morphe_chat_bubbles_notifications"));
                openAppSettings(ctx, ACTION_APP_NOTIFICATION_SETTINGS);
                return;
            }

            final int notificationId = roomId.hashCode();
            String shortcutId = SHORTCUT_PREFIX + Integer.toHexString(notificationId);

            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, str("morphe_chat_bubbles_channel"), NotificationManager.IMPORTANCE_HIGH);
            channel.setAllowBubbles(true);
            nm.createNotificationChannel(channel);

            final int appIconRes = ctx.getApplicationInfo().icon;
            Icon icon = Icon.createWithResource(ctx, appIconRes);
            String title = str("morphe_chat_bubbles_conversation_title");
            Person person = new Person.Builder()
                    .setName(title)
                    .setIcon(icon)
                    .setImportant(true)
                    .build();

            ShortcutManager shortcutManager = ctx.getSystemService(ShortcutManager.class);
            if (shortcutManager == null) {
                Utils.showToastShort(str("morphe_chat_bubbles_failed"));
                return;
            }
            String encodedRoomId = Uri.encode(roomId);
            Intent shortcutIntent = new Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(CHAT_ROOM_URI_PREFIX + encodedRoomId))
                    .setPackage(ctx.getPackageName());
            ShortcutInfo shortcut = new ShortcutInfo.Builder(ctx, shortcutId)
                    .setShortLabel(title)
                    .setLongLived(true)
                    .setPerson(person)
                    .setIcon(icon)
                    .setCategories(Collections.singleton(CONVERSATION_CATEGORY))
                    .setIntent(shortcutIntent)
                    .build();
            shortcutManager.pushDynamicShortcut(shortcut);

            if (!canBubble(nm, shortcutId)) {
                Utils.showToastShort(str("morphe_chat_bubbles_allow"));
                openAppSettings(ctx, ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS);
                return;
            }

            Intent chatIntent = createChatIntent(ctx, encodedRoomId);
            if (chatIntent == null) {
                Utils.showToastShort(str("morphe_chat_bubbles_failed"));
                return;
            }
            final int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
            PendingIntent pendingIntent =
                    PendingIntent.getActivity(ctx, notificationId, chatIntent, pendingFlags);

            int smallIcon = ctx.getResources()
                    .getIdentifier("notification_icon", "drawable", ctx.getPackageName());
            if (smallIcon == 0) {
                smallIcon = appIconRes;
            }
            Notification.BubbleMetadata bubbleMetadata =
                    new Notification.BubbleMetadata.Builder(pendingIntent, icon)
                            .setDesiredHeight(BUBBLE_DESIRED_HEIGHT_DP)
                            .setAutoExpandBubble(true)
                            .setSuppressNotification(true)
                            .build();
            Notification notification = new Notification.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(smallIcon)
                    .setShortcutId(shortcutId)
                    .setLocusId(new LocusId(shortcutId))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setStyle(new Notification.MessagingStyle(person).setConversationTitle(title))
                    .setContentIntent(pendingIntent)
                    .setBubbleMetadata(bubbleMetadata)
                    .build();
            nm.notify(notificationId, notification);
        } catch (Throwable ex) {
            Logger.printException(() -> "openBubble failure", ex);
            Utils.showToastShort(str("morphe_chat_bubbles_failed"));
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static boolean canBubble(NotificationManager nm, String shortcutId) {
        final int pref = nm.getBubblePreference();
        if (pref == NotificationManager.BUBBLE_PREFERENCE_ALL) {
            return true;
        }
        if (pref == NotificationManager.BUBBLE_PREFERENCE_SELECTED) {
            NotificationChannel conv = nm.getNotificationChannel(CHANNEL_ID, shortcutId);
            return conv != null && conv.canBubble();
        }
        return false;
    }

    @Nullable
    private static Intent createChatIntent(Context ctx, String encodedRoomId) {
        Bundle bundle = new Bundle();
        bundle.putString(EXTRA_ROOM_ID, encodedRoomId);
        Intent intent = createMatrixChatIntent(ctx, bundle);
        if (intent == null) {
            return null;
        }
        intent.removeFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        intent.setClassName(ctx, ChatBubbleActivity.class.getName());
        return intent;
    }

    @Nullable
    private static Intent createMatrixChatIntent(Context context, Bundle args) {
        return null; // Modified during patching.
    }

    private static void openAppSettings(Context ctx, String action) {
        Intent intent = new Intent(action)
                .putExtra(EXTRA_APP_PACKAGE, ctx.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(intent);
    }
}
