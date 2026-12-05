package de.netzelch.tickets;

import android.view.View;
import android.view.ViewPropertyAnimator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Blätter-Animation für eine Gruppe von Views: hinausgleiten, Inhalt tauschen, von der
 * anderen Seite hereingleiten. Wird während einer Animation erneut geblättert, springt die
 * laufende sofort ans Ende, damit kein Schritt verloren geht.
 */
final class Slider {

    private static final long OUT_MS = 130, IN_MS = 220;

    private final View[] views;
    private Runnable pending;

    Slider(View... views) {
        this.views = views;
    }

    /** Beendet eine laufende Animation sofort, inklusive Inhaltstausch. */
    void finish() {
        if (pending == null) return;
        Runnable swap = pending;
        pending = null;
        for (View v : views) {
            v.animate().cancel();
            v.setTranslationX(0);
            v.setAlpha(1f);
        }
        swap.run();
    }

    /**
     * @param dir  +1 = vorwärts (Inhalt geht nach links hinaus), -1 = zurück
     * @param swap tauscht den Inhalt, während er unsichtbar ist
     */
    void slide(int dir, Runnable swap) {
        finish();
        View parent = (View) views[0].getParent();
        float distance = 0.5f * (parent != null && parent.getWidth() > 0 ? parent.getWidth() : 1000);
        pending = swap;
        for (int i = 0; i < views.length; i++) {
            ViewPropertyAnimator out = views[i].animate()
                    .translationX(-dir * distance)
                    .alpha(0f)
                    .setDuration(OUT_MS)
                    .setInterpolator(new AccelerateInterpolator());
            if (i == 0) {
                out.withEndAction(() -> {
                    if (pending != swap) return;
                    pending = null;
                    swap.run();
                    for (View v : views) {
                        v.setTranslationX(dir * distance);
                        v.animate()
                                .translationX(0)
                                .alpha(1f)
                                .setDuration(IN_MS)
                                .setInterpolator(new DecelerateInterpolator(1.6f));
                    }
                });
            }
        }
    }

    /** Kurzes Nachfedern: in diese Richtung geht es nicht weiter. */
    void bump(int dir, float px) {
        finish();
        for (View v : views) {
            v.animate().cancel();
            v.animate()
                    .translationX(dir * px)
                    .setDuration(90)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> v.animate()
                            .translationX(0)
                            .setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.5f)));
        }
    }
}
