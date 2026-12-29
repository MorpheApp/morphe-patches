/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/** Dialog that edits a two-level JSON setting as collapsible key-value sections. */
public final class JsonDictDialog {

    private static final class Field {
        @Nullable
        final String section;
        final String key;
        final Object original;
        @Nullable
        final EditText input;
        @Nullable
        final Switch toggle;

        Field(@Nullable String section, String key, Object original,
              @Nullable EditText input, @Nullable Switch toggle) {
            this.section = section;
            this.key = key;
            this.original = original;
            this.input = input;
            this.toggle = toggle;
        }

        Object value() {
            if (toggle != null) return toggle.isChecked();
            String text = input.getText().toString();
            if (text.trim().equals(JsonDictModel.format(original).trim())) return original;
            return JsonDictModel.parseEdited(original, text);
        }
    }

    private JsonDictDialog() {
    }

    public static void show(Context context, StringSetting setting) {
        JSONObject root = JsonDictModel.parse(setting.get(), setting.defaultValue);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        Map<String, Field> fields = new LinkedHashMap<>();

        List<String> topKeys = keys(root);
        LinearLayout flatRows = rows(context);
        content.addView(flatRows);
        boolean firstSection = true;
        for (String key : topKeys) {
            Object value = root.opt(key);
            if (value instanceof JSONObject section) {
                LinearLayout body = rows(context);
                for (String fieldKey : keys(section)) {
                    addField(context, body, key, fieldKey, section.opt(fieldKey), fields);
                }
                TextView header = CustomDialog.createSectionTitle(context, key);
                boolean expanded = firstSection;
                firstSection = false;
                body.setVisibility(expanded ? View.VISIBLE : View.GONE);
                header.setOnClickListener(v -> body.setVisibility(
                        body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
                content.addView(header);
                content.addView(body);
            } else {
                addField(context, flatRows, null, key, value, fields);
            }
        }
        if (flatRows.getChildCount() == 0) content.removeView(flatRows);

        new CustomDialog.Builder(context)
                .setTitle(str(setting.key + "_title"))
                .addScrollableContent(content)
                .setOkButton(str("morphe_settings_save"),
                        () -> setting.save(rebuild(root, topKeys, fields).toString()))
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), setting::resetToDefault)
                .show();
    }

    private static List<String> keys(JSONObject object) {
        List<String> keys = new ArrayList<>();
        for (Iterator<String> it = object.keys(); it.hasNext(); ) {
            keys.add(it.next());
        }
        return keys;
    }

    private static LinearLayout rows(Context context) {
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(Dim.dp4, 0, Dim.dp4, 0);
        return rows;
    }

    private static void addField(Context context, LinearLayout parent, @Nullable String section,
                                 String key, @Nullable Object original, Map<String, Field> fields) {
        if (original instanceof Boolean) {
            Switch toggle = CustomDialog.createSwitch(context, key, (Boolean) original);
            toggle.setPadding(Dim.dp2, 0, Dim.dp2, 0);
            parent.addView(toggle);
            fields.put(fieldId(section, key), new Field(section, key, original, null, toggle));
            return;
        }

        TextView label = CustomDialog.createText(context, key, 13f);
        label.setPadding(Dim.dp2, Dim.dp6, Dim.dp2, 0);
        parent.addView(label);

        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine(true);
        if (original instanceof Number) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        }
        input.setText(JsonDictModel.format(original));
        parent.addView(input);
        fields.put(fieldId(section, key), new Field(section, key, original, input, null));
    }

    private static String fieldId(@Nullable String section, String key) {
        return section == null ? key : section + "\u0000" + key;
    }

    private static JSONObject rebuild(JSONObject root, List<String> topKeys,
                                      Map<String, Field> fields) {
        try {
            JSONObject out = new JSONObject();
            for (String key : topKeys) {
                Object original = root.opt(key);
                if (original instanceof JSONObject section) {
                    JSONObject copy = new JSONObject();
                    for (String fieldKey : keys(section)) {
                        Field field = fields.get(fieldId(key, fieldKey));
                        copy.put(fieldKey, field != null
                                ? field.value() : section.opt(fieldKey));
                    }
                    out.put(key, copy);
                } else {
                    Field field = fields.get(fieldId(null, key));
                    out.put(key, field != null ? field.value() : original);
                }
            }
            return out;
        } catch (JSONException ex) {
            return root;
        }
    }
}
