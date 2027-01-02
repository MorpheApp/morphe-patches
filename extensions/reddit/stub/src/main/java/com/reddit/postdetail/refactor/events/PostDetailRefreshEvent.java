package com.reddit.postdetail.refactor.events;

@SuppressWarnings("unused")
public final class PostDetailRefreshEvent {
    public static final PostDetailRefreshEvent INSTANCE = new PostDetailRefreshEvent();

    private PostDetailRefreshEvent() {
    }
}
