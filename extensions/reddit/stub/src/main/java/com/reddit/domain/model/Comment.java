package com.reddit.domain.model;

import com.reddit.domain.model.mod.CommentRemovalCategory;

@SuppressWarnings("unused")
public final class Comment extends IComment {
    public String getKindWithId() {
        throw new UnsupportedOperationException("Stub");
    }

    public String getLinkKindWithId() {
        throw new UnsupportedOperationException("Stub");
    }

    public String getParentKindWithId() {
        throw new UnsupportedOperationException("Stub");
    }

    public long getCreatedUtc() {
        throw new UnsupportedOperationException("Stub");
    }

    public String getBody() {
        throw new UnsupportedOperationException("Stub");
    }

    public boolean isRemoved() {
        throw new UnsupportedOperationException("Stub");
    }

    public CommentRemovalCategory getRemovedByCategory() {
        throw new UnsupportedOperationException("Stub");
    }

    public boolean getCollapsed() {
        throw new UnsupportedOperationException("Stub");
    }

    public String getAuthor() {
        throw new UnsupportedOperationException("Stub");
    }

    public AccountType getAccountType() {
        throw new UnsupportedOperationException("Stub");
    }

    public boolean getStickied() {
        throw new UnsupportedOperationException("Stub");
    }

    /**
     * Added during patching by the Remember collapsed comments and AutoModerator comments patches.
     */
    public void patch_setCollapsed(boolean collapsed) {
        throw new UnsupportedOperationException("Stub");
    }

    /**
     * Copy of the original getCollapsed(), added during patching by the Remember collapsed comments patch.
     */
    public boolean patch_getRawCollapsed() {
        throw new UnsupportedOperationException("Stub");
    }
}
