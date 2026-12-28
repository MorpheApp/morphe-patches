/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads one comment from embed.reddit.com, Reddit's public page for quoting a comment on other sites.
 * It needs no login. Deleted and removed comments are shown there as "Not supported comment", with no author or text.
 */
record BlockedCommentEmbed(String author, String body) {
    private static final Pattern AUTHOR = Pattern.compile("data-testid=\"user-name\"[^>]*>\\s*([A-Za-z0-9_-]+)\\s*<");
    private static final Pattern DIV = Pattern.compile("<div[\\s>]|</div\\s*>");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);");

    /** The subreddit part of the address is ignored by Reddit, so it does not need to be known. */
    static String address(String post, String comment) {
        return "https://embed.reddit.com/r/x/comments/" + post + "/comment/" + comment + "/";
    }

    /** Null when the page does not show both an author and a text for this comment. */
    @Nullable
    static BlockedCommentEmbed parse(String page, String comment) {
        int marker = page.indexOf("id=\"t1_" + comment + "-post-rtjson-content\"");
        if (marker < 0) return null;
        int start = page.indexOf('>', marker) + 1;
        if (start <= 0) return null;
        Matcher div = DIV.matcher(page);
        int depth = 1, end = -1;
        for (int from = start; div.find(from); from = div.end()) {
            depth += div.group().startsWith("</") ? -1 : 1;
            if (depth == 0) {
                end = div.start();
                break;
            }
        }
        if (end < 0) return null;
        Matcher author = AUTHOR.matcher(page);
        if (!author.find()) return null;
        String body = text(page.substring(start, end));
        return body.isEmpty() ? null : new BlockedCommentEmbed(author.group(1), body);
    }

    static String text(String html) {
        String text = html.replaceAll("\\s+", " ")
            .replaceAll("(?i)<li[^>]*>", "\n• ")
            .replaceAll("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|pre|blockquote|tr|ul|ol)\\s*>", "\n")
            .replaceAll("<[^>]*>", "");
        Matcher entity = ENTITY.matcher(text);
        StringBuffer decoded = new StringBuffer();
        while (entity.find()) {
            String name = entity.group(1), value;
            switch (name) {
                case "amp": value = "&"; break;
                case "lt": value = "<"; break;
                case "gt": value = ">"; break;
                case "quot": value = "\""; break;
                case "apos": value = "'"; break;
                case "nbsp": value = " "; break;
                default:
                    int code = name.startsWith("#x") ? Integer.parseInt(name.substring(2), 16)
                        : Integer.parseInt(name.substring(1));
                    value = new String(Character.toChars(code));
            }
            entity.appendReplacement(decoded, Matcher.quoteReplacement(value));
        }
        entity.appendTail(decoded);
        return decoded.toString().replaceAll("[ \\t]*\\n[ \\t]*", "\n").replaceAll("\\n{2,}", "\n").trim();
    }
}
