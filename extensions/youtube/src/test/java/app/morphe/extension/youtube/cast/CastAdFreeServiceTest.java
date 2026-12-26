/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7178
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.Utils;

public class CastAdFreeServiceTest {
    private static class Host extends Service implements CastAdFreeService.RemoteHost {
        final List<Service> registrations = new ArrayList<>();

        @Override public void patch_setRemoteService(Service service) {
            registrations.add(service);
        }

        @Override public IBinder onBind(Intent intent) {
            return null;
        }

        @Override public File getCacheDir() {
            return Utils.getContext().getCacheDir();
        }
    }

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private static Intent command(String action) {
        return new Intent() {
            @Override public String getAction() {
                return action;
            }

            @Override public byte[] getByteArrayExtra(String name) {
                // Force a startup failure after acquiring the host, before any network access.
                return new byte[1];
            }
        };
    }

    @Test
    public void stockStartsAndDestructionNeverTakeOverTheHost() {
        Host host = new Host();
        for (Intent intent : new Intent[]{null, command(null), command("app.morphe.youtube.cast.UNKNOWN")}) {
            assertEquals(CastAdFreeService.NOT_HANDLED,
                    CastAdFreeService.onRemoteStartCommand(host, intent, 0, 1));
        }
        CastAdFreeService.onRemoteDestroy(host);
        assertTrue(host.registrations.isEmpty());
        assertNull(CastAdFreeService.current());
    }

    @Test
    public void oldNotificationCannotStartAnotherCast() {
        Host host = new Host();
        for (String action : List.of(CastAdFreeService.ACTION_PLAY,
                CastAdFreeService.ACTION_PAUSE, CastAdFreeService.ACTION_STOP)) {
            assertEquals(Service.START_NOT_STICKY,
                    CastAdFreeService.onRemoteStartCommand(host, command(action), 0, 2));
        }
        assertTrue(host.registrations.isEmpty());
        assertNull(CastAdFreeService.current());
    }

    @Test
    public void failureReturnsNotificationControlToTheBoundService() {
        Host host = new Host();
        assertEquals(Service.START_NOT_STICKY, CastAdFreeService.onRemoteStartCommand(host,
                command(CastAdFreeService.ACTION_START), 0, 3));
        assertNull(CastAdFreeService.current());
        CastAdFreeService.onRemoteDestroy(host);
        assertEquals(2, host.registrations.size());
        assertNull(host.registrations.get(0));
        assertSame(host, host.registrations.get(1));
    }
}
