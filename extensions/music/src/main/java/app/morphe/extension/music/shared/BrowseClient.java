/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.MessageLite;

import java.util.concurrent.Executor;

/**
 * The client the app requests its pages with, such as Home and the Library.
 * Added to the class of the app during patching.
 */
public interface BrowseClient {

    interface Response {
        /**
         * @return Browse response.
         */
        MessageLite patch_getResponse();
    }

    ListenableFuture<Response> patch_requestBrowse(String browseId, Executor executor);

    ListenableFuture<Response> patch_requestBrowseContinuation(String continuation, Executor executor);
}
