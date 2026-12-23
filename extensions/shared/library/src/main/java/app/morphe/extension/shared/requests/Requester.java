/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.requests;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.StreamUtils;

@SuppressWarnings("unused")
public class Requester {
    /**
     * Response code of a successful API call.
     */
    public static final int HTTP_STATUS_CODE_SUCCESS = 200;

    /**
     * Response code when the request is malformed or has invalid parameters.
     */
    public static final int HTTP_STATUS_CODE_BAD_REQUEST = 400;

    /**
     * Response code when the server understood the request but refuses to fulfill it.
     */
    public static final int HTTP_STATUS_CODE_FORBIDDEN = 403;

    /**
     * Response code when the requested resource does not exist.
     */
    public static final int HTTP_STATUS_CODE_NOT_FOUND = 404;

    /**
     * Response code when the request conflicts with the current state of the resource.
     */
    public static final int HTTP_STATUS_CODE_CONFLICT = 409;

    /**
     * Response code when the client is rate limited.
     */
    public static final int HTTP_STATUS_CODE_TOO_MANY_REQUESTS = 429;

    public interface ConnectionProvider {
        HttpURLConnection openConnection(URL url) throws IOException;
    }

    @Nullable
    private static volatile ConnectionProvider connectionProvider;

    private Requester() {
    }

    public static void setConnectionProvider(@Nullable ConnectionProvider provider) {
        connectionProvider = provider;
    }

    public static HttpURLConnection getConnectionFromRoute(String apiUrl, Route route, String... params) throws IOException {
        return getConnectionFromCompiledRoute(apiUrl, route.compile(params));
    }

    public static HttpURLConnection getConnectionFromCompiledRoute(String apiUrl, Route.CompiledRoute route) throws IOException {
        String url = apiUrl + route.getCompiledRoute();
        HttpURLConnection connection = openConnection(url);
        // This request sends data via URL query parameters. No request body is included.
        // If a request body is added, the caller must set the appropriate Content-Length header.
        connection.setFixedLengthStreamingMode(0);
        connection.setRequestMethod(route.getMethod().name());
        String agentString = System.getProperty("http.agent")
                + "; Morphe/" + Utils.getAppVersionName()
                + " (" + Utils.getPatchesReleaseVersion() + ")";
        connection.setRequestProperty("User-Agent", agentString);

        return connection;
    }

    /**
     * @return The locale the app itself is configured with, which differs from the system one
     *         when the user picks another language inside the app. Request bodies send the
     *         language and the country of it as their hl and gl fields.
     */
    public static Locale getAppLocale() {
        try {
            Context context = Utils.getContext();
            if (context != null) {
                return context.getResources().getConfiguration().getLocales().get(0);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getAppLocale failure", ex);
        }

        return Locale.getDefault();
    }

    public static HttpURLConnection openConnection(String url) throws IOException {
        return openConnection(new URL(url));
    }

    public static HttpURLConnection openConnection(URL url) throws IOException {
        ConnectionProvider provider = connectionProvider;
        if (provider != null) {
            return provider.openConnection(url);
        }

        return (HttpURLConnection) url.openConnection();
    }

    /**
     * Parse the {@link HttpURLConnection}, and closes the underlying InputStream.
     */
    private static String parseInputStreamAndClose(InputStream inputStream) throws IOException {
        try (InputStreamReader reader = new InputStreamReader(inputStream, StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buffer = new char[1024];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                sb.append(buffer, 0, read);
            }
            return sb.toString();
        }
    }

    /**
     * Sets the headers that have a value.
     */
    public static void setHeaders(HttpURLConnection connection, @Nullable Map<String, String> headers) {
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String value = header.getValue();
            if (value != null && !value.isEmpty()) {
                connection.setRequestProperty(header.getKey(), value);
            }
        }
    }

    /**
     * Sends the body of a request, with its length, which the connection then does not buffer.
     */
    public static void writeBody(HttpURLConnection connection, byte[] body) throws IOException {
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }
    }

    /**
     * Parse the {@link HttpURLConnection} response as a String.
     * This does not close the url connection. If further requests to this host are unlikely
     * in the near future, then instead use {@link #parseStringAndDisconnect(HttpURLConnection)}.
     */
    public static String parseString(HttpURLConnection connection) throws IOException {
        return parseInputStreamAndClose(connection.getInputStream());
    }

    /**
     * Parse the {@link HttpURLConnection} response as a String, and disconnect.
     * <p>
     * <b>Should only be used if other requests to the server in the near future are unlikely</b>
     *
     * @see #parseString(HttpURLConnection)
     */
    public static String parseStringAndDisconnect(HttpURLConnection connection) throws IOException {
        String result = parseString(connection);
        connection.disconnect();
        return result;
    }

    /**
     * Parse the {@link HttpURLConnection} response as bytes, such as a protobuf response.
     * This does not close the url connection.
     */
    public static byte[] parseBytes(HttpURLConnection connection) throws IOException {
        try (InputStream inputStream = connection.getInputStream()) {
            return StreamUtils.readBytes(inputStream);
        }
    }

    /**
     * Parse the {@link HttpURLConnection} error stream as a String.
     * If the server sent no error response data, this returns an empty string.
     */
    public static String parseErrorString(HttpURLConnection connection) throws IOException {
        InputStream errorStream = connection.getErrorStream();
        if (errorStream == null) {
            return "";
        }
        return parseInputStreamAndClose(errorStream);
    }

    /**
     * Parse the {@link HttpURLConnection} error stream as a String, and disconnect.
     * If the server sent no error response data, this returns an empty string.
     * <p>
     * Should only be used if other requests to the server are unlikely in the near future.
     *
     * @see #parseErrorString(HttpURLConnection)
     */
    public static String parseErrorStringAndDisconnect(HttpURLConnection connection) throws IOException {
        String result = parseErrorString(connection);
        connection.disconnect();
        return result;
    }

    /**
     * Parse the {@link HttpURLConnection} response into a JSONObject.
     * This does not close the url connection. If further requests to this host are unlikely
     * in the near future, then instead use {@link #parseJSONObjectAndDisconnect(HttpURLConnection)}.
     */
    public static JSONObject parseJSONObject(HttpURLConnection connection) throws JSONException, IOException {
        return new JSONObject(parseString(connection));
    }

    /**
     * Parse the {@link HttpURLConnection}, close the underlying InputStream, and disconnect.
     * <p>
     * <b>Should only be used if other requests to the server in the near future are unlikely</b>
     *
     * @see #parseJSONObject(HttpURLConnection)
     */
    public static JSONObject parseJSONObjectAndDisconnect(HttpURLConnection connection) throws JSONException, IOException {
        JSONObject object = parseJSONObject(connection);
        connection.disconnect();
        return object;
    }

    /**
     * Parse the {@link HttpURLConnection}, and closes the underlying InputStream.
     * This does not close the url connection.
     */
    public static JSONArray parseJSONArray(HttpURLConnection connection) throws JSONException, IOException  {
        return new JSONArray(parseString(connection));
    }

}