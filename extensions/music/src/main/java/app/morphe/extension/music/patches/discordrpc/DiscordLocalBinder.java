/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Based on the wire-compatible Binder adapter from Dyskal/morphe-yt-music-discord-rpc.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Wire-compatible Binder adapter for the official Discord app's local RPC service.
 */
final class DiscordLocalBinder {

    static final String SERVICE = "com.discord.socialsdk.rpc.IDiscordRpcService";
    private static final String CONNECTION = "com.discord.socialsdk.rpc.IDiscordRpcConnection";
    private static final String CALLBACK = "com.discord.socialsdk.rpc.IDiscordRpcCallback";

    private DiscordLocalBinder() {
    }

    @Nullable
    static IBinder connect(IBinder service, long applicationId, IBinder callback) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeLong(applicationId);
            data.writeString("1");
            data.writeStrongBinder(callback);
            transact(service, 1, data, reply);
            return reply.readStrongBinder();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static void sendFrame(IBinder connection, String frame) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CONNECTION);
            data.writeString(frame);
            transact(connection, 1, data, reply);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static void disconnect(IBinder connection) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CONNECTION);
            transact(connection, 2, data, reply);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static void transact(IBinder binder, int code, Parcel data, Parcel reply) throws RemoteException {
        if (!binder.transact(code, data, reply, 0)) {
            throw new RemoteException("Discord RPC transaction unsupported");
        }
        reply.readException();
    }

    abstract static class Callback extends Binder implements IInterface {
        private final int expectedUid;

        Callback(int expectedUid) {
            this.expectedUid = expectedUid;
            attachInterface(this, CALLBACK);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        abstract void onFrame(@Nullable String frame);

        abstract void onClosed(int code);

        @Override
        protected boolean onTransact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) {
                    reply.writeString(CALLBACK);
                }
                return true;
            }
            if (code != 1 && code != 2) {
                return super.onTransact(code, data, reply, flags);
            }
            if (Binder.getCallingUid() != expectedUid) {
                throw new SecurityException("Unexpected Discord RPC callback UID");
            }
            data.enforceInterface(CALLBACK);
            if (code == 1) {
                onFrame(data.readString());
            } else {
                int status = data.readInt();
                data.readString(); // Discard server diagnostic text.
                onClosed(status);
            }
            if (reply != null) {
                reply.writeNoException();
            }
            return true;
        }
    }
}
