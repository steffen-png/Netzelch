package de.netzelch.tickets;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * Zeigt eine Ticketseite. Mit zwei Fingern zoomen, doppelt tippen für Lupe,
 * im Normalzustand nach links/rechts wischen zum Blättern.
 */
final class ZoomView extends View {

    interface SwipeListener {
        /** +1 = nächste Seite, -1 = vorherige. */
        void onSwipe(int direction);
    }

    private static final float MAX_ZOOM = 8f;

    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private Bitmap bitmap;
    private float fitScale = 1f, scale = 1f;
    private SwipeListener swipeListener;

    ZoomView(Context context) {
        super(context);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (isZoomed()) {
                    matrix.postTranslate(-dx, -dy);
                    fixBounds();
                    invalidate();
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (!isZoomed() && swipeListener != null && Math.abs(vx) > Math.abs(vy) * 1.5f
                        && Math.abs(vx) > 600) {
                    swipeListener.onSwipe(vx < 0 ? 1 : -1);
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (isZoomed()) {
                    reset();
                } else {
                    zoomBy(2.5f, e.getX(), e.getY());
                }
                return true;
            }
        });
    }

    void setSwipeListener(SwipeListener l) {
        swipeListener = l;
    }

    void setBitmap(Bitmap b) {
        bitmap = b;
        reset();
    }

    /**
     * Neue Seite mit gleichem Zoom und an derselben Stelle (relativ zur Seitengröße),
     * damit man beim Blättern z. B. auf jeder Seite denselben Bereich sieht.
     */
    void setBitmapKeepView(Bitmap b) {
        if (bitmap == null || b == null || getWidth() == 0 || !isZoomed()) {
            setBitmap(b);
            return;
        }
        float zoom = scale / fitScale;
        // Welche Stelle der alten Seite liegt gerade in der Mitte des Bildschirms?
        float[] center = {getWidth() / 2f, getHeight() / 2f};
        Matrix inverse = new Matrix();
        matrix.invert(inverse);
        inverse.mapPoints(center);
        float nx = center[0] / bitmap.getWidth(), ny = center[1] / bitmap.getHeight();

        bitmap = b;
        reset();
        scale = fitScale * zoom;
        matrix.setScale(scale, scale);
        matrix.postTranslate(getWidth() / 2f - nx * b.getWidth() * scale,
                getHeight() / 2f - ny * b.getHeight() * scale);
        fixBounds();
        invalidate();
    }

    boolean isZoomed() {
        return scale > fitScale * 1.02f;
    }

    void reset() {
        if (bitmap == null || getWidth() == 0) {
            invalidate();
            return;
        }
        int vw = getWidth(), vh = getHeight();
        fitScale = Math.min((float) vw / bitmap.getWidth(), (float) vh / bitmap.getHeight());
        scale = fitScale;
        matrix.setScale(scale, scale);
        matrix.postTranslate((vw - bitmap.getWidth() * scale) / 2f, (vh - bitmap.getHeight() * scale) / 2f);
        invalidate();
    }

    private void zoomBy(float factor, float fx, float fy) {
        float target = Math.max(fitScale, Math.min(fitScale * MAX_ZOOM, scale * factor));
        float f = target / scale;
        scale = target;
        matrix.postScale(f, f, fx, fy);
        fixBounds();
        invalidate();
    }

    /** Hält das Bild im Bild: kleiner als der View → mittig, größer → keine weißen Ränder. */
    private void fixBounds() {
        if (bitmap == null) return;
        RectF r = new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight());
        matrix.mapRect(r);
        float dx = 0, dy = 0;
        int vw = getWidth(), vh = getHeight();
        if (r.width() <= vw) dx = (vw - r.width()) / 2f - r.left;
        else if (r.left > 0) dx = -r.left;
        else if (r.right < vw) dx = vw - r.right;
        if (r.height() <= vh) dy = (vh - r.height()) / 2f - r.top;
        else if (r.top > 0) dy = -r.top;
        else if (r.bottom < vh) dy = vh - r.bottom;
        matrix.postTranslate(dx, dy);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        reset();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bitmap != null) canvas.drawBitmap(bitmap, matrix, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        if (isZoomed() && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }
}
