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

import com.reddit.matrix.deeplink.MatrixDeepLinkModule;

import java.util.ArrayList;
import java.util.Collections;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class ChatBubblesPatch {

    private static final String CHANNEL_ID = "morphe_chat_bubbles";
    private static final String SHORTCUT_PREFIX = "morphe_chat_bubble_";
    private static final String CHAT_ROOM_URI_PREFIX = "https://chat.reddit.com/room/";
    private static final String EXTRA_ROOM_ID = "room_id";
    private static final int BUBBLE_DESIRED_HEIGHT_DP = 600;

    /**
     * Quick actions of a chat request. A bubble is not offered for requests.
     */
    private static final String[] CHAT_REQUEST_ACTION_SUFFIXES = {
            "$Accept", "$Ignore", "$ReportSpam"
    };

    private static final int NOTIFICATION_ICON =
            ResourceUtils.getIdentifierOrThrow(ResourceType.DRAWABLE, "notification_icon");

    /**
     * Quick action instance that is the bubble action, compared by identity.
     */
    @Nullable
    private static Object bubbleAction;

    @Nullable
    private static Boolean bubbleActivityRegistered;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param newBubbleAction A new quick action instance that is not used by the app.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Nullable
    public static ArrayList addBubbleAction(@Nullable ArrayList actions, Object newBubbleAction) {
        try {
            if (actions == null
                    || !Settings.CHAT_BUBBLES.get()
                    || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || !isBubbleActivityRegistered()) {
                return actions;
            }

            for (Object action : actions) {
                String name = action.getClass().getName();
                for (String suffix : CHAT_REQUEST_ACTION_SUFFIXES) {
                    if (name.endsWith(suffix)) {
                        return actions;
                    }
                }
            }

            if (bubbleAction == null) {
                bubbleAction = newBubbleAction;
            }

            // Return a new list so the bubble action is not added to the screen arguments.
            ArrayList updated = new ArrayList(actions.size() + 1);
            updated.add(bubbleAction);
            updated.addAll(actions);
            return updated;
        } catch (Exception ex) {
            Logger.printException(() -> "addBubbleAction failure", ex);
            return actions;
        }
    }

    private static boolean isBubbleActivityRegistered() {
        if (bubbleActivityRegistered == null) {
            Context context = Utils.getContext();
            try {
                context.getPackageManager().getActivityInfo(
                        new ComponentName(context, ChatBubbleActivity.class), 0);
                bubbleActivityRegistered = true;
            } catch (PackageManager.NameNotFoundException ex) {
                // Root installs mount over the original apk and keep its unmodified manifest.
                Logger.printInfo(() -> "Chat bubble activity is not in the manifest", ex);
                bubbleActivityRegistered = false;
            }
        }
        return bubbleActivityRegistered;
    }

    /**
     * Injection point.
     */
    public static boolean isBubbleAction(@Nullable Object action) {
        return action != null && action == bubbleAction;
    }

    /**
     * Injection point.
     *
     * @return The label of the bubble action, or null if the action is not the bubble action.
     */
    @Nullable
    public static String getActionLabel(@Nullable Object action) {
        return isBubbleAction(action)
                ? str("morphe_chat_bubbles_action")
                : null;
    }

    /**
     * Injection point.
     *
     * @return If the action is the bubble action and was handled.
     */
    public static boolean onQuickAction(@Nullable String roomId, @Nullable Object action) {
        if (!isBubbleAction(action)) {
            return false;
        }

        try {
            if (roomId == null || roomId.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Utils.showToastShort(str("morphe_chat_bubbles_failed"));
            } else {
                showBubble(Utils.getContext(), roomId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onQuickAction failure", ex);
            Utils.showToastShort(str("morphe_chat_bubbles_failed"));
        }
        return true;
    }

    /**
     * Injection point.
     * Closes the bubble when its chat screen is closed.
     */
    public static void onChatScreenClosed(@Nullable Activity activity) {
        try {
            if (activity instanceof ChatBubbleActivity
                    && !activity.isFinishing()
                    && !activity.isChangingConfigurations()) {
                activity.finish();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onChatScreenClosed failure", ex);
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static void showBubble(Context context, String roomId) {
        NotificationManager notificationManager = context.getSystemService(NotificationManager.class);
        if (!notificationManager.areNotificationsEnabled()) {
            Utils.showToastShort(str("morphe_chat_bubbles_notifications"));
            openAppSettings(context, ACTION_APP_NOTIFICATION_SETTINGS);
            return;
        }

        final int notificationId = roomId.hashCode();
        String shortcutId = SHORTCUT_PREFIX + Integer.toHexString(notificationId);

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, str("morphe_chat_bubbles_channel"), NotificationManager.IMPORTANCE_HIGH);
        channel.setAllowBubbles(true);
        notificationManager.createNotificationChannel(channel);

        Icon icon = Icon.createWithResource(context, context.getApplicationInfo().icon);
        String title = str("morphe_chat_bubbles_conversation_title");
        Person person = new Person.Builder()
                .setName(title)
                .setIcon(icon)
                .setImportant(true)
                .build();

        // Bubbles require a long lived conversation shortcut.
        String encodedRoomId = Uri.encode(roomId);
        Intent shortcutIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(CHAT_ROOM_URI_PREFIX + encodedRoomId))
                .setPackage(context.getPackageName());
        ShortcutInfo shortcut = new ShortcutInfo.Builder(context, shortcutId)
                .setShortLabel(title)
                .setLongLived(true)
                .setPerson(person)
                .setIcon(icon)
                .setCategories(Collections.singleton(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION))
                .setIntent(shortcutIntent)
                .build();
        context.getSystemService(ShortcutManager.class).pushDynamicShortcut(shortcut);

        if (!canBubble(notificationManager, shortcutId)) {
            Utils.showToastShort(str("morphe_chat_bubbles_allow"));
            openAppSettings(context, ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS);
            return;
        }

        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                createChatIntent(context, encodedRoomId),
                // Bubbles require a mutable intent.
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
        );

        Notification.BubbleMetadata bubbleMetadata = new Notification.BubbleMetadata.Builder(pendingIntent, icon)
                .setDesiredHeight(BUBBLE_DESIRED_HEIGHT_DP)
                .setAutoExpandBubble(true)
                .setSuppressNotification(true)
                .build();
        Notification notification = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(NOTIFICATION_ICON)
                .setShortcutId(shortcutId)
                .setLocusId(new LocusId(shortcutId))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setStyle(new Notification.MessagingStyle(person).setConversationTitle(title))
                .setContentIntent(pendingIntent)
                .setBubbleMetadata(bubbleMetadata)
                .build();
        notificationManager.notify(notificationId, notification);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static boolean canBubble(NotificationManager notificationManager, String shortcutId) {
        final int preference = notificationManager.getBubblePreference();
        if (preference == NotificationManager.BUBBLE_PREFERENCE_ALL) {
            return true;
        }
        if (preference == NotificationManager.BUBBLE_PREFERENCE_SELECTED) {
            NotificationChannel conversation = notificationManager.getNotificationChannel(CHANNEL_ID, shortcutId);
            return conversation != null && conversation.canBubble();
        }
        return false;
    }

    private static Intent createChatIntent(Context context, String encodedRoomId) {
        Bundle extras = new Bundle();
        extras.putString(EXTRA_ROOM_ID, encodedRoomId);

        Intent intent = MatrixDeepLinkModule.matrixChat(context, extras);
        intent.removeFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        intent.setClassName(context, ChatBubbleActivity.class.getName());
        return intent;
    }

    private static void openAppSettings(Context context, String action) {
        Intent intent = new Intent(action)
                .putExtra(EXTRA_APP_PACKAGE, context.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
