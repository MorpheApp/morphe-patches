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

import androidx.annotation.Nullable;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.Utils;

/**
 * The remote controls service only runs a cast in a root mounted app, so a mistake there is easy to miss.
 */
public class CastAdFreeServiceTest {

    private static final class RemoteControlsService extends Service
            implements CastAdFreeService.RemoteControlsServiceInterface {
        /**
         * The services set for the notification controller of the app, in order.
         */
        final List<Service> notificationServices = new ArrayList<>();

        @Override
        public void patch_setNotificationService(@Nullable Service service) {
            notificationServices.add(service);
        }

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }

        @Override
        public File getCacheDir() {
            return Utils.getContext().getCacheDir();
        }
    }

    private final RemoteControlsService service = new RemoteControlsService();

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private static Intent command(@Nullable String action) {
        return new Intent() {
            @Override
            public String getAction() {
                return action;
            }

            @Override
            public byte[] getByteArrayExtra(String name) {
                // Not a valid address, so a cast fails before it uses the network.
                return new byte[1];
            }
        };
    }

    @Test
    public void commandsOfTheAppAreLeftToTheApp() {
        for (Intent intent : new Intent[]{null, command(null), command("android.intent.action.MAIN")}) {
            assertEquals(CastAdFreeService.NOT_HANDLED,
                    CastAdFreeService.onRemoteStartCommand(service, intent, 1));
        }
        assertTrue(service.notificationServices.isEmpty());
    }

    @Test
    public void commandAfterTheCastEndedDoesNotTakeTheServiceFromTheApp() {
        for (String action : List.of(CastAdFreeService.ACTION_PLAY, CastAdFreeService.ACTION_PAUSE,
                CastAdFreeService.ACTION_STOP)) {
            assertEquals(Service.START_NOT_STICKY,
                    CastAdFreeService.onRemoteStartCommand(service, command(action), 1));
        }
        assertTrue(service.notificationServices.isEmpty());
        assertNull(CastAdFreeService.current());
    }

    @Test
    public void failedCastGivesTheServiceBackToTheApp() {
        assertEquals(Service.START_NOT_STICKY, CastAdFreeService.onRemoteStartCommand(service,
                command(CastAdFreeService.ACTION_START), 1));
        assertNull(CastAdFreeService.current());
        assertEquals(2, service.notificationServices.size());
        assertNull(service.notificationServices.get(0));
        assertSame(service, service.notificationServices.get(1));
    }
}
