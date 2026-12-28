/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Reads one comment from embed.reddit.com, Reddit's public page for quoting a comment on other sites.
 * It needs no login. Deleted and removed comments are shown there as "Not supported comment", with no author or text.
 */
record BlockedCommentEmbed(String author, String body) {
    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 5000;

    private static final Pattern AUTHOR = Pattern.compile("data-testid=\"user-name\"[^>]*>\\s*([A-Za-z0-9_-]+)\\s*<");
    private static final Pattern DIV = Pattern.compile("<div[\\s>]|</div\\s*>");
    private static final Pattern ENTITY =
            Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|amp|lt|gt|quot|apos|nbsp);");

    /**
     * Not for the main thread.
     *
     * @param post    Id of the post, such as t3_abc.
     * @param comment Id of the comment, such as t1_abc.
     * @return Null when the page does not show both an author and a text for this comment.
     */
    @Nullable
    static BlockedCommentEmbed load(String post, String comment)
            throws IOException, PackageManager.NameNotFoundException {
        // The subreddit part of the address is ignored by Reddit, so it does not need to be known.
        HttpURLConnection connection = Requester.openConnection("https://embed.reddit.com/r/x/comments/"
                + post.substring(3) + "/comment/" + comment.substring(3) + "/");
        try {
            connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", getUserAgent());

            final int status = connection.getResponseCode();
            if (status == Requester.HTTP_STATUS_CODE_FORBIDDEN
                    || status == Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS) {
                ShowBlockedCommentsPatch.pauseLookups("HTTP status " + status);
            }
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                throw new IOException("HTTP status " + status);
            }
            return parse(Requester.parseString(connection), comment);
        } finally {
            connection.disconnect();
        }
    }

    /**
     * The same as the requests of the app.
     */
    private static String getUserAgent() throws PackageManager.NameNotFoundException {
        Context context = Utils.getContext();
        PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        return "Reddit/Version " + info.versionName + "/Build " + info.getLongVersionCode()
                + "/Android " + Build.VERSION.RELEASE;
    }

    /**
     * @param comment Id of the comment, such as t1_abc.
     * @return Null when the page does not show both an author and a text for this comment.
     */
    @Nullable
    static BlockedCommentEmbed parse(String page, String comment) {
        final int marker = page.indexOf("id=\"" + comment + "-post-rtjson-content\"");
        if (marker < 0) return null;

        final int start = page.indexOf('>', marker) + 1;
        if (start == 0) return null;

        // The text can have its own blocks, so look for the end of the block that was opened.
        Matcher div = DIV.matcher(page);
        int end = -1;
        for (int from = start, depth = 1; div.find(from); from = div.end()) {
            depth += div.group().startsWith("</") ? -1 : 1;
            if (depth == 0) {
                end = div.start();
                break;
            }
        }
        if (end < 0) return null;

        Matcher author = AUTHOR.matcher(page);
        if (!author.find()) return null;

        String body = getText(page.substring(start, end));
        return body.isEmpty() ? null : new BlockedCommentEmbed(author.group(1), body);
    }

    private static String getText(String html) {
        String text = html.replaceAll("\\s+", " ")
                .replaceAll("(?i)<li[^>]*>", "\n• ")
                .replaceAll("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|pre|blockquote|tr|ul|ol)\\s*>", "\n")
                .replaceAll("<[^>]*>", "");

        Matcher entity = ENTITY.matcher(text);
        StringBuffer decoded = new StringBuffer();
        while (entity.find()) {
            entity.appendReplacement(decoded, Matcher.quoteReplacement(decodeEntity(entity.group(1))));
        }
        entity.appendTail(decoded);

        return decoded.toString().replaceAll("[ \\t]*\\n[ \\t]*", "\n").replaceAll("\\n{2,}", "\n").trim();
    }

    private static String decodeEntity(String name) {
        return switch (name) {
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "quot" -> "\"";
            case "apos" -> "'";
            case "nbsp" -> " ";
            default -> {
                final int code = name.startsWith("#x")
                        ? Integer.parseInt(name.substring(2), 16)
                        : Integer.parseInt(name.substring(1));
                yield Character.isValidCodePoint(code) ? new String(Character.toChars(code)) : "";
            }
        };
    }
}
