/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Calls of the Discord Social SDK RPC service of the Discord app.
 * The app has no public interface definition, so the calls are written out here.
 * <p>
 * The service opens a connection for an application, which takes JSON frames
 * like the Discord desktop RPC, and answers through a callback.
 * <p>
 * Discord documents Rich Presence through the Discord app on Android, but not the Binder interface:
 * https://docs.discord.com/developers/discord-social-sdk/development-guides/setting-rich-presence
 * The same approach is used by https://github.com/Dyskal/morphe-yt-music-discord-rpc
 */
final class DiscordAppIpc {

    static final String SERVICE_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcService";
    private static final String CONNECTION_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcConnection";
    private static final String CALLBACK_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcCallback";

    // Transaction codes follow the order of the methods of each interface.
    private static final int SERVICE_OPEN_CONNECTION = IBinder.FIRST_CALL_TRANSACTION;
    private static final int CONNECTION_SEND = IBinder.FIRST_CALL_TRANSACTION;
    private static final int CONNECTION_CLOSE = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int CALLBACK_MESSAGE = IBinder.FIRST_CALL_TRANSACTION;
    private static final int CALLBACK_CLOSED = IBinder.FIRST_CALL_TRANSACTION + 1;

    private static final String RPC_VERSION = "1";

    private interface Arguments {
        void write(Parcel data);
    }

    private DiscordAppIpc() {
    }

    /**
     * Calls a method and checks the reply for an exception to the Discord app.
     *
     * @return The reply, which the caller must recycle.
     */
    private static Parcel call(IBinder target, String descriptor, int code, Arguments arguments)
            throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            arguments.write(data);
            if (!target.transact(code, data, reply, 0)) {
                throw new RemoteException("Unknown Discord RPC call " + descriptor + " " + code);
            }
            reply.readException();
            return reply;
        } catch (RemoteException | RuntimeException ex) {
            reply.recycle();
            throw ex;
        } finally {
            data.recycle();
        }
    }

    /**
     * @return The connection, or null if the Discord app did not open one.
     */
    @Nullable
    static IBinder openConnection(IBinder service, long applicationId, Callback callback)
            throws RemoteException {
        Parcel reply = call(service, SERVICE_DESCRIPTOR, SERVICE_OPEN_CONNECTION, data -> {
            data.writeLong(applicationId);
            data.writeString(RPC_VERSION);
            data.writeStrongBinder(callback);
        });
        try {
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
        }
    }

    static void send(IBinder connection, String frame) throws RemoteException {
        call(connection, CONNECTION_DESCRIPTOR, CONNECTION_SEND, data -> data.writeString(frame)).recycle();
    }

    static void close(IBinder connection) throws RemoteException {
        call(connection, CONNECTION_DESCRIPTOR, CONNECTION_CLOSE, data -> {
        }).recycle();
    }

    /**
     * Receives the messages of the Discord app, on a Binder thread.
     */
    abstract static class Callback extends Binder {
        /**
         * User id of the Discord app, the only app that may call.
         */
        private final int discordUid;

        Callback(int discordUid) {
            this.discordUid = discordUid;
        }

        abstract void onMessage(@Nullable String frame);

        abstract void onClosed(int code, @Nullable String reason);

        @Nullable
        @Override
        public String getInterfaceDescriptor() {
            return CALLBACK_DESCRIPTOR;
        }

        @Override
        protected boolean onTransact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags)
                throws RemoteException {
            if (code != CALLBACK_MESSAGE && code != CALLBACK_CLOSED) {
                // Includes the interface descriptor query.
                return super.onTransact(code, data, reply, flags);
            }
            if (Binder.getCallingUid() != discordUid) {
                throw new SecurityException("Discord RPC callback from uid " + Binder.getCallingUid());
            }
            data.enforceInterface(CALLBACK_DESCRIPTOR);
            if (code == CALLBACK_MESSAGE) {
                onMessage(data.readString());
            } else {
                final int closeCode = data.readInt();
                onClosed(closeCode, data.readString());
            }
            if (reply != null) {
                reply.writeNoException();
            }
            return true;
        }
    }
}
