/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6426
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import com.reddit.launch.main.MainActivity;

/**
 * Activity that hosts a chat in a bubble.
 * MainActivity is singleTop, so bubbles need their own activity with documentLaunchMode=always.
 */
public final class ChatBubbleActivity extends MainActivity {
}
