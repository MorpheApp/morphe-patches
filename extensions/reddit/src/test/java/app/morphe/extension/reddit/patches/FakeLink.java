/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import com.reddit.domain.model.Link;

/**
 * A post model as Reddit creates it.
 */
class FakeLink extends Link {
    private final String id;
    private final String subreddit;
    private final String title;
    private final String text;
    private final String flair;

    FakeLink(String id, String subreddit, String title, String text, String flair) {
        this.id = id;
        this.subreddit = subreddit;
        this.title = title;
        this.text = text;
        this.flair = flair;
    }

    @Override
    public String getKindWithId() {
        return "t3_" + id;
    }

    @Override
    public String getSubreddit() {
        return subreddit;
    }

    @Override
    public String getSubredditNamePrefixed() {
        return "r/" + subreddit;
    }

    @Override
    public String getTitle() {
        return title;
    }

    @Override
    public String getSelftext() {
        return text;
    }

    @Override
    public String getLinkFlairText() {
        return flair;
    }
}
