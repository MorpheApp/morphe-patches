/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.os.Build;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Builds Discord client super-properties and User-Agent headers,
 * modeled after Metrolist's DiscordSuperProperties.
 */
public final class DiscordSuperProperties {
    private static final String CLIENT_VERSION = "314.13 - Stable";
    private static final int CLIENT_BUILD_NUMBER = 314013;
    private static final String RELEASE_CHANNEL = "googleRelease";

    public static final String PLATFORM_OS = "Android";
    public static final String PLATFORM_BROWSER = "Discord Android";
    public static final String PLATFORM_DEVICE = "Morphe-YTM";
    public static final String USER_AGENT = "Discord-Android/314013;RNA";

    private static volatile String cachedBase64;

    private DiscordSuperProperties() {
    }

    public static String getDeviceVendorId() {
        String id = Settings.DISCORD_RPC_VENDOR_ID.get();
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
            Settings.DISCORD_RPC_VENDOR_ID.save(id);
        }
        return id;
    }

    public static String getClientUuid() {
        String id = Settings.DISCORD_RPC_CLIENT_UUID.get();
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
            Settings.DISCORD_RPC_CLIENT_UUID.save(id);
        }
        return id;
    }

    public static JSONObject buildIdentifyProperties(String appId) {
        JSONObject props = new JSONObject();
        try {
            props.put("os", PLATFORM_OS);
            props.put("browser", PLATFORM_BROWSER);
            props.put("device", appId != null && !appId.isEmpty() ? appId : PLATFORM_DEVICE);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to build Discord identify properties", ex);
        }
        return props;
    }

    public static String getBase64() {
        if (cachedBase64 != null) {
            return cachedBase64;
        }
        try {
            JSONObject props = new JSONObject();
            props.put("os", PLATFORM_OS);
            props.put("browser", PLATFORM_BROWSER);
            props.put("device", PLATFORM_DEVICE);
            props.put("system_locale", Locale.getDefault().toString());
            props.put("client_version", CLIENT_VERSION);
            props.put("release_channel", RELEASE_CHANNEL);
            props.put("device_vendor_id", getDeviceVendorId());
            props.put("client_uuid", getClientUuid());
            props.put("client_launch_id", UUID.randomUUID().toString());
            props.put("os_version", Build.VERSION.RELEASE);
            props.put("os_sdk_version", String.valueOf(Build.VERSION.SDK_INT));
            props.put("client_build_number", CLIENT_BUILD_NUMBER);
            props.put("client_event_source", JSONObject.NULL);
            props.put("design_id", 0);

            cachedBase64 = Base64.encodeToString(
                    props.toString().getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP
            );
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to encode Discord super properties", ex);
            cachedBase64 = "";
        }
        return cachedBase64;
    }
}
