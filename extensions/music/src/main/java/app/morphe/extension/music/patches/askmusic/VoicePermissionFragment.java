package app.morphe.extension.music.patches.askmusic;

import android.Manifest;
import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

@SuppressWarnings("deprecation")
public final class VoicePermissionFragment extends Fragment {

    public interface Callback {
        void onResult(boolean granted);
    }

    private static final String TAG = "AskMusicVoicePermFragment";
    private static final int REQ_RECORD_AUDIO = 4109;

    @Nullable private Callback callback;

    public static void ensureRecordAudioPermission(Context context, Callback callback) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            callback.onResult(true);
            return;
        }

        Activity activity = findActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            callback.onResult(false);
            return;
        }

        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                FragmentManager fm = activity.getFragmentManager();
                Fragment existing = fm.findFragmentByTag(TAG);
                if (existing != null) {
                    fm.beginTransaction().remove(existing).commitAllowingStateLoss();
                }

                VoicePermissionFragment frag = new VoicePermissionFragment();
                frag.callback = callback;
                fm.beginTransaction().add(frag, TAG).commitAllowingStateLoss();
            } catch (Exception e) {
                callback.onResult(false);
            }
        });
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRetainInstance(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
        } else {
            finishWithResult(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            finishWithResult(granted);
        }
    }

    private void finishWithResult(boolean granted) {
        Callback cb = this.callback;
        this.callback = null;
        try {
            if (getFragmentManager() != null) {
                getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
            }
        } catch (Exception ignored) {}
        if (cb != null) {
            new Handler(Looper.getMainLooper()).post(() -> cb.onResult(granted));
        }
    }

    @Nullable
    private static Activity findActivity(@Nullable Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
