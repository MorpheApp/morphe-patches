/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import android.content.Context;
import android.preference.SwitchPreference;
import android.util.AttributeSet;
import android.view.View;
import android.widget.CompoundButton;

/** Explicit consent; enabling from a settings import cannot bind consent to another account. */
@SuppressWarnings("deprecation")
abstract class ConsentSwitchPreference extends SwitchPreference {
    ConsentSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    /** @return If the user consented, which is the state of the switch. */
    abstract boolean isAllowed();

    abstract void disable();

    /** Asks the user to consent, then runs {@code done}. */
    abstract void requestEnable(Runnable done);

    // Morphe synchronizes SwitchPreference values after any settings write. The
    // consent state is authoritative, including while its dialog is committing.
    @Override
    public boolean isChecked() {
        return isAllowed();
    }

    @Override
    protected void onBindView(View view) {
        setChecked(isAllowed());
        super.onBindView(view);
        // SwitchPreference's widget listener bypasses onClick(). Route widget taps
        // through the same consent action as row/accessibility clicks.
        View widget = view.findViewById(android.R.id.switch_widget);
        if (widget instanceof CompoundButton toggle) {
            toggle.setOnCheckedChangeListener(null);
            toggle.setOnClickListener(v -> {
                toggle.setChecked(isAllowed());
                onClick();
            });
        }
    }

    @Override
    protected void onClick() {
        if (isAllowed()) {
            disable();
            setChecked(false);
            return;
        }
        requestEnable(() -> setChecked(isAllowed()));
    }
}
