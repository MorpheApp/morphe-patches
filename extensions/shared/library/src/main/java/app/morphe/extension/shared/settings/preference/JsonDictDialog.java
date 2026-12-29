/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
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
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/** Dialog that edits a two-level JSON setting as collapsible key-value sections. */
public final class JsonDictDialog {

    /** @param view A switch for a boolean value, otherwise a text field. */
    private record Field(@Nullable String section, String key, Object defaultValue, TextView view) {

        void show(Object value) {
            if (view instanceof Switch toggle) {
                toggle.setChecked((Boolean) value);
            } else {
                view.setText(JsonDictModel.format(value));
            }
        }

        /** @throws NumberFormatException If the text is not a number, but has to be one. */
        Object value() {
            if (view instanceof Switch toggle) {
                return toggle.isChecked();
            }
            return JsonDictModel.parseEdited(defaultValue, view.getText().toString());
        }

        String name() {
            return section == null ? key : section + "." + key;
        }
    }

    private JsonDictDialog() {
    }

    public static void show(Context context, StringSetting setting) {
        try {
            JSONObject defaults = new JSONObject(setting.defaultValue);
            JSONObject values = JsonDictModel.parse(setting.get(), defaults);
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            List<Field> fields = new ArrayList<>();

            LinearLayout flatRows = rows(context);
            content.addView(flatRows);
            boolean firstSection = true;
            for (Iterator<String> it = defaults.keys(); it.hasNext(); ) {
                String key = it.next();
                Object defaultValue = defaults.get(key);
                if (defaultValue instanceof JSONObject section) {
                    LinearLayout body = rows(context);
                    JSONObject sectionValues = values.getJSONObject(key);
                    for (Iterator<String> fieldKeys = section.keys(); fieldKeys.hasNext(); ) {
                        String fieldKey = fieldKeys.next();
                        fields.add(addField(context, body, key, fieldKey,
                                section.get(fieldKey), sectionValues.get(fieldKey)));
                    }
                    TextView header = CustomDialog.createSectionTitle(context, key);
                    body.setVisibility(firstSection ? View.VISIBLE : View.GONE);
                    firstSection = false;
                    header.setOnClickListener(v -> body.setVisibility(
                            body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
                    content.addView(header);
                    content.addView(body);
                } else {
                    fields.add(addField(context, flatRows, null, key, defaultValue, values.get(key)));
                }
            }
            if (flatRows.getChildCount() == 0) content.removeView(flatRows);

            CustomDialog dialog = new CustomDialog.Builder(context)
                    .setTitle(str(setting.key + "_title"))
                    .addScrollableContent(content)
                    .setOkButton(str("morphe_settings_save"))
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_reset"),
                            () -> fields.forEach(field -> field.show(field.defaultValue())))
                    .keepOpenOnNeutralClick()
                    .build();
            // Stays open if a value is not usable.
            Objects.requireNonNull(dialog.getOkButton()).setOnClickListener(v -> {
                if (save(setting, fields)) {
                    dialog.dismiss();
                }
            });
            dialog.show();
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not show " + setting.key, ex);
        }
    }

    private static LinearLayout rows(Context context) {
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(Dim.dp4, 0, Dim.dp4, 0);
        return rows;
    }

    private static Field addField(Context context, LinearLayout parent, @Nullable String section,
                                  String key, Object defaultValue, Object value) {
        if (defaultValue instanceof Boolean) {
            Switch toggle = CustomDialog.createSwitch(context, key, (Boolean) value);
            toggle.setPadding(Dim.dp2, 0, Dim.dp2, 0);
            parent.addView(toggle);
            return new Field(section, key, defaultValue, toggle);
        }

        TextView label = CustomDialog.createText(context, key, 13f);
        label.setPadding(Dim.dp2, Dim.dp6, Dim.dp2, 0);
        parent.addView(label);

        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine(true);
        if (defaultValue instanceof Number) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        }
        parent.addView(input);
        Field field = new Field(section, key, defaultValue, input);
        field.show(value);
        return field;
    }

    /** @return If the values were saved. Tells the user which value is not a number if they were not. */
    private static boolean save(StringSetting setting, List<Field> fields) {
        try {
            JSONObject root = new JSONObject();
            for (Field field : fields) {
                Object value;
                try {
                    value = field.value();
                } catch (NumberFormatException ex) {
                    Logger.printDebug(() -> "Not a number: " + field.name(), ex);
                    Utils.showToastShort(str("morphe_settings_number_invalid", field.name()));
                    return false;
                }
                JSONObject target = root;
                if (field.section() != null) {
                    target = root.optJSONObject(field.section());
                    if (target == null) {
                        target = new JSONObject();
                        root.put(field.section(), target);
                    }
                }
                target.put(field.key(), value);
            }
            setting.save(root.toString());
            return true;
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not save " + setting.key, ex);
            return false;
        }
    }
}
