/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6866
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package android.content;

import java.util.HashMap;
import java.util.Map;

/**
 * Takes the place of the Android stub, which keeps no action or extras, so tests can read
 * what was sent.
 */
public class Intent {

    private final String action;
    private final Map<String, Object> extras = new HashMap<>();

    public Intent(String action) {
        this.action = action;
    }

    public String getAction() {
        return action;
    }

    public Intent putExtra(String name, int value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, String value) {
        extras.put(name, value);
        return this;
    }

    public int getIntExtra(String name, int defaultValue) {
        return extras.get(name) instanceof Integer value ? value : defaultValue;
    }

    public String getStringExtra(String name) {
        return (String) extras.get(name);
    }
}
