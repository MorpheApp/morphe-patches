/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.Utils;

public class RedditAccountsTest {

    private static final String STORE_NAME = "com.reddit.auth_active";

    private File store;

    @Before
    public void setUp() throws IOException {
        TestEnvironment.bootstrap();
        store = new File(Utils.getContext().getFilesDir(), "datastore/" + STORE_NAME + ".preferences_pb");
        Files.createDirectories(store.getParentFile().toPath());
    }

    @After
    public void deleteStore() throws IOException {
        Files.deleteIfExists(store.toPath());
        Utils.getContext().getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
                .edit().remove("active_session_name").apply();
    }

    private static byte[] field(int number, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(number << 3 | 2);
        int length = value.length;
        while (length > 0x7F) {
            out.write(length & 0x7F | 0x80);
            length >>>= 7;
        }
        out.write(length);
        out.writeBytes(value);
        return out.toByteArray();
    }

    private static byte[] entry(String key, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(field(1, key.getBytes(StandardCharsets.UTF_8)));
        out.writeBytes(field(2, value));
        return field(1, out.toByteArray());
    }

    private static byte[] stringEntry(String key, String value) {
        return entry(key, field(5, value.getBytes(StandardCharsets.UTF_8)));
    }

    private void writeStore(byte[]... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] entry : entries) {
            out.writeBytes(entry);
        }
        Files.write(store.toPath(), out.toByteArray());
    }

    @Test
    public void accountIsReadFromTheDataStore() throws IOException {
        writeStore(
                // A boolean, and a string with a length of more than one byte.
                entry("first", new byte[]{1 << 3, 1}),
                stringEntry("long", "x".repeat(300)),
                stringEntry("active_session_name", STORE_NAME + ".some_user"));
        assertEquals("some_user", RedditAccounts.getActive());
    }

    @Test
    public void accountIsReadFromThePreferencesWithoutADataStore() {
        Utils.getContext().getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
                .edit().putString("active_session_name", "other_user").apply();
        assertEquals("other_user", RedditAccounts.getActive());
    }

    @Test
    public void sessionsWithoutAnAccountHaveNoName() throws IOException {
        assertNull(RedditAccounts.getActive());
        for (String name : new String[]{"logged_out_session_pref", "incognito_session_pref", ""}) {
            writeStore(stringEntry("active_session_name", STORE_NAME + "." + name));
            assertNull(name, RedditAccounts.getActive());
        }
    }
}
