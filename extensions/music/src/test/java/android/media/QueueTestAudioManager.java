package android.media;

import android.view.KeyEvent;

/** Android's mockable jar has a package-private constructor and no media service. */
public final class QueueTestAudioManager extends AudioManager {
    private final Runnable next;
    private int events;
    public QueueTestAudioManager(Runnable next) { this.next = next; }
    @Override public void dispatchMediaKeyEvent(KeyEvent event) {
        if (++events % 2 == 0) next.run();
    }
}
