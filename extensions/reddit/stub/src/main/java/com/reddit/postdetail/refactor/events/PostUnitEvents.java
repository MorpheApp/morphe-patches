package com.reddit.postdetail.refactor.events;

@SuppressWarnings("unused")
public class PostUnitEvents {
    public static final class RepostButton {
        public static final RepostButton INSTANCE = new RepostButton();

        private RepostButton() {
        }
    }

    public static final class SavePost {
        public static final SavePost INSTANCE = new SavePost();

        private SavePost() {
        }
    }

    public static final class UnsavePost {
        public static final UnsavePost INSTANCE = new UnsavePost();

        private UnsavePost() {
        }
    }

    public static final class HidePost {
        public static final HidePost INSTANCE = new HidePost();

        private HidePost() {
        }
    }

    public static class Share {
        public static final class ShareButton {
            public static final ShareButton INSTANCE = new ShareButton();

            private ShareButton() {
            }
        }
    }

    public static class Subscription {
        public static final class Subscribe {
            public static final Subscribe INSTANCE = new Subscribe();

            private Subscribe() {
            }
        }

        public static final class Unsubscribe {
            public static final Unsubscribe INSTANCE = new Unsubscribe();

            private Unsubscribe() {
            }
        }
    }
}
