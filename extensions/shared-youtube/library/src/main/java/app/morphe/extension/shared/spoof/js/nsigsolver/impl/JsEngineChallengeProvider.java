/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/340
 * https://github.com/MorpheApp/morphe-patches/pull/3655
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.spoof.js.nsigsolver.impl;

import static app.morphe.extension.shared.StringRef.str;

import android.os.DeadObjectException;

import androidx.javascriptengine.EvaluationFailedException;
import androidx.javascriptengine.IsolateStartupParameters;
import androidx.javascriptengine.IsolateTerminatedException;
import androidx.javascriptengine.JavaScriptIsolate;
import androidx.javascriptengine.JavaScriptSandbox;

import com.google.gson.Gson;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.js.JavaScriptEngineSupport;
import app.morphe.extension.shared.spoof.js.nsigsolver.common.CacheError;
import app.morphe.extension.shared.spoof.js.nsigsolver.common.ScriptUtils;
import app.morphe.extension.shared.spoof.js.nsigsolver.provider.JsChallengeProviderError;
import app.morphe.extension.shared.spoof.js.nsigsolver.provider.JsChallengeProviderResponse;
import app.morphe.extension.shared.spoof.js.nsigsolver.provider.JsChallengeRequest;
import app.morphe.extension.shared.spoof.js.nsigsolver.runtime.JsRuntimeChalBaseJCP;
import app.morphe.extension.shared.spoof.js.nsigsolver.runtime.Script;
import app.morphe.extension.shared.spoof.js.nsigsolver.runtime.ScriptSource;
import app.morphe.extension.shared.spoof.js.nsigsolver.runtime.ScriptType;
import app.morphe.extension.shared.spoof.js.nsigsolver.runtime.ScriptVariant;

public class JsEngineChallengeProvider extends JsRuntimeChalBaseJCP {
    private static final JsEngineChallengeProvider INSTANCE = new JsEngineChallengeProvider();

    private final List<String> npmLibFilenames = Arrays.asList(
            LIB_PREFIX + "polyfill.js",
            LIB_PREFIX + "meriyah-6.1.4.min.js",
            LIB_PREFIX + "astring-1.9.0.min.js"
    );

    /**
     * JavaScript code of the user, run in the global scope of the isolate.
     */
    private static final String SCRIPTLETS =
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_PLAYER_JS_SCRIPTLETS.get().trim();

    private static final String SCRIPTLETS_DONE = "done";

    /**
     * An error of the scriptlets is returned instead of thrown, so it is never taken as an error of the engine,
     * which turns the engine off for the session.
     */
    private static final String SCRIPTLETS_STDIN = """
            (function () {
              try {
                (0, eval)(%1$s);
                return %2$s;
              } catch (error) {
                return String(error);
              }
            })();
            """;

    private ExecutorService jsExecutor = Executors.newSingleThreadExecutor();
    private JavaScriptSandbox jsSandbox;
    private JavaScriptIsolate jsIsolate;
    private int executeCount = 0;

    private JsEngineChallengeProvider() {}

    public static JsEngineChallengeProvider getInstance() {
        return INSTANCE;
    }

    /**
     * The scriptlets can change the player before it is preprocessed, so the preprocessed player is saved
     * for the scriptlets it was made with, and made again once they change.
     */
    @Override
    public void setPlayerJS(String jsCode, String playerJSHash) {
        super.setPlayerJS(jsCode, SCRIPTLETS.isEmpty()
                ? playerJSHash
                : playerJSHash + "_" + Integer.toHexString(SCRIPTLETS.hashCode()));
    }

    // Override builtinSource to inject JS specific logic
    @Override
    protected Script builtinSource(ScriptType scriptType) {
        if (scriptType == ScriptType.LIB) {
            Script npmScript = npmSource(scriptType);
            if (npmScript != null) return npmScript;
        }
        return super.builtinSource(scriptType);
    }

    private Script npmSource(ScriptType scriptType) {
        try {
            String code = ScriptUtils.loadScript(npmLibFilenames, "Failed to read js challenge solver lib script");
            return new Script(scriptType, ScriptVariant.V8_NPM, ScriptSource.BUILTIN, SCRIPT_VERSION, code);
        } catch (ScriptUtils.ScriptLoaderError e) {
            Logger.printException(() -> "Failed to read npm source", e);
            return null;
        }
    }

    private void ensureIsolate() throws Exception {
        if (jsSandbox == null) {
            jsSandbox = JavaScriptSandbox.createConnectedInstanceAsync(
                    Utils.getContext().getApplicationContext()
            ).get();
        }
        if (jsIsolate == null) {
            // If Android System WebView 110+ (released February 2023) is installed, set the maximum heap memory.
            // This can avoid OOM issues.
            if (jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                IsolateStartupParameters params = new IsolateStartupParameters();
                // Since the size of the Player JS is around 3MB, a maximum heap memory of 128MB is sufficient.
                params.setMaxHeapSizeBytes(128 * 1024 * 1024); // 128MB
                jsIsolate = jsSandbox.createIsolate(params);
            } else { // ~ Android System WebView 109
                jsIsolate = jsSandbox.createIsolate();
            }
        }
    }

    /**
     * A new sandbox has none of the solver scripts and of the player, so the challenges are solved
     * once more from the start in it. The engine is turned off only if the new sandbox ends too.
     */
    @Override
    protected synchronized List<JsChallengeProviderResponse> realBulkSolve(List<JsChallengeRequest> requests) {
        runtimeRestarted = false;
        List<JsChallengeProviderResponse> responses = super.realBulkSolve(requests);
        if (runtimeRestarted) {
            Logger.printInfo(() -> "JavaScript sandbox ended, solving again in a new sandbox");
            runtimeRestarted = false;
            responses = super.realBulkSolve(requests);
            if (runtimeRestarted) {
                JavaScriptEngineSupport.setDeviceSupportsJsEngine(false);
                Logger.printException(() -> "JavaScript sandbox ended again, turning off the JavaScript engine");
            }
        }
        return responses;
    }

    @Override
    protected String runJsRuntime(String stdin) throws JsChallengeProviderError {
        warmup();
        if (runtimeRestarted) {
            // The warmup failed because the sandbox ended, and the new sandbox does not have the solver scripts.
            throw new JsChallengeProviderError("JavaScript sandbox ended while loading the solver");
        }
        return runJS(stdin, false);
    }

    private String runJS(String stdin, boolean warmup) throws JsChallengeProviderError {
        try {
            String results = jsExecutor.submit(() -> {
                try {
                    ensureIsolate();
                    String result = jsIsolate.evaluateJavaScriptAsync(stdin).get();
                    executeCount++;

                    return result;
                } catch (ExecutionException ex) {
                    if (isSandboxEnded(ex.getCause())) {
                        // Only one sandbox can be connected at a time, so the ended one is closed first.
                        // The sandbox can also end while it connects, before it is set.
                        if (jsIsolate != null) {
                            jsIsolate.close();
                            jsIsolate = null;
                        }
                        if (jsSandbox != null) {
                            jsSandbox.close();
                            jsSandbox = null;
                        }
                        executeCount = 0;
                        resetLoadedPlayerState();
                        runtimeRestarted = true;
                    }
                    throw ex;
                }
            }).get();

            // The results of the warmup are not used anywhere
            if (warmup) {
                return "";
            }

            if (Utils.isNotEmpty(results)) {
                return results;
            } else {
                var message = "JavaScript engine error: empty response";
                Logger.printException(() -> message);
                throw new JsChallengeProviderError(message);
            }
        } catch (InterruptedException ex) {
            // The request that waits for the challenges timed out and was cancelled,
            // which is not an error of the engine.
            Thread.currentThread().interrupt();
            Logger.printDebug(() -> "JavaScript evaluation interrupted, warmup: " + warmup);
            throw new JsChallengeProviderError("JavaScript evaluation interrupted", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof ExecutionException innerExec) {
                cause = innerExec.getCause();
            }
            if (isSandboxEnded(cause)) {
                Logger.printInfo(() -> "JavaScript sandbox ended, warmup: " + warmup, ex);
                throw new JsChallengeProviderError("JavaScript sandbox ended", ex);
            }

            JavaScriptEngineSupport.setDeviceSupportsJsEngine(false);
            if (cause instanceof EvaluationFailedException jsError) {
                if (jsError.getMessage() != null && jsError.getMessage().contains("Invalid or unexpected token")) {
                    clearPreprocessedPlayer(getPlayerJSHash());
                    try {
                        cacheService.clear(CACHE_SECTION);
                    } catch (CacheError ce) {
                        Logger.printDebug(() -> "Ignoring clear cache error", ce);
                    }
                }
                // Initial JavaScript sandbox check can incorrectly pass on some weird devices.
                String message = "JavaScript engine error, warmup: " + warmup;
                if (Logger.isDebugEnabled()) {
                    Logger.printException(() -> message, jsError);
                } else {
                    Logger.printInfo(() -> message, jsError);
                }
                throw new JsChallengeProviderError("JavaScript engine error: " + jsError.getMessage(), jsError);
            }
            Logger.printException(() -> "Execution failed, warmup: " + warmup, ex);
            throw new JsChallengeProviderError("Execution failed", ex);
        }
    }

    /**
     * The system can kill the sandbox process to free memory, which fails the evaluations in progress
     * with a DeadObjectException and the later ones with a SandboxDeadException,
     * and an isolate that runs out of heap ends with a MemoryLimitExceededException.
     */
    private static boolean isSandboxEnded(Throwable cause) {
        return cause instanceof IsolateTerminatedException || cause instanceof DeadObjectException;
    }

    public void warmup() {
        // If jsExecutor terminates for an unexpected reason, it will be recreated
        if (jsExecutor.isShutdown() || jsExecutor.isTerminated()) {
            try {
                jsExecutor = Executors.newSingleThreadExecutor();
                executeCount = 0;
                resetLoadedPlayerState();
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to create JS executor", ex);
            }
        }

        if (executeCount == 0) {
            try {
                String commonStdin = constructCommonStdin();

                // Declare a global function
                runJS(commonStdin, true);

                // Once in every new isolate, after the solver scripts and before the player JavaScript is loaded,
                // so the scriptlets can change the globals and functions the player finds when it runs.
                if (!SCRIPTLETS.isEmpty()) {
                    Gson gson = new Gson();
                    String result = runJS(String.format(SCRIPTLETS_STDIN,
                            gson.toJson(SCRIPTLETS), gson.toJson(SCRIPTLETS_DONE)), false);
                    if (!SCRIPTLETS_DONE.equals(result)) {
                        Logger.printInfo(() -> "JavaScript engine scriptlets failed: " + result);
                        Utils.showToastLong(str("morphe_spoof_video_streams_player_js_scriptlets_failed", result));
                    }
                }
            } catch (Exception e) {
                // The challenges run the script again.
                Logger.printDebug(() -> "JavaScript warm up failure", e);
            }
        }
    }
}
