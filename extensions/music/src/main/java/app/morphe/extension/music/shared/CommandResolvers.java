/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.shared.Logger;

/**
 * Command resolvers of the app, which run InnerTube commands such as opening a panel.
 * Every activity has its own resolver.
 */
@SuppressWarnings("unused")
public final class CommandResolvers {

    /**
     * Added to the command resolver of the app during patching.
     */
    public interface CommandResolver {
        /**
         * @param command Serialized InnerTube command.
         */
        void patch_resolveCommand(byte[] command);
    }

    private static final List<WeakReference<CommandResolver>> resolvers = new CopyOnWriteArrayList<>();

    private CommandResolvers() {
    }

    /**
     * Injection point.
     * Called with the resolver of every command that the app resolves.
     */
    public static void setCommandResolver(CommandResolver resolver) {
        try {
            for (WeakReference<CommandResolver> ref : resolvers) {
                CommandResolver existing = ref.get();
                if (existing == null) {
                    resolvers.remove(ref);
                } else if (existing == resolver) {
                    return;
                }
            }
            resolvers.add(new WeakReference<>(resolver));
        } catch (Exception ex) {
            Logger.printException(() -> "setCommandResolver failure", ex);
        }
    }

    /**
     * @return The resolvers that have resolved a command and still exist, the oldest first.
     */
    public static List<CommandResolver> getCommandResolvers() {
        List<CommandResolver> existing = new ArrayList<>(resolvers.size());
        for (WeakReference<CommandResolver> ref : resolvers) {
            CommandResolver resolver = ref.get();
            if (resolver != null) existing.add(resolver);
        }
        return existing;
    }
}
