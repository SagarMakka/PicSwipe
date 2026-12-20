package in.picswipe.studio;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.widget.ImageView;

/** Keep pinch/pan and a decision gesture mutually exclusive for the entire touch sequence. */
final class PhotoView extends ImageView {
    interface Listener {
        void drag(float x);

        void choose(boolean keep);

        void toggle();
    }

    final Listener listener;
    final ScaleGestureDetector pinch;
    final GestureDetector taps;
    final Matrix transform = new Matrix();
    final float slop;
    float zoom = 1, px, py, downX, downY, previousX, previousY;
    boolean multi, zoomedStart, swiping, busy;
    boolean review, video, rendered, threshold;
    View card = this;
    VelocityTracker speed;
    final float density = getResources().getDisplayMetrics().density;

    boolean canDecide() {
        return getDrawable() != null || rendered;
    }

    public void onDetachedFromWindow() {
        if (speed != null) {
            speed.recycle();
            speed = null;
        }
        super.onDetachedFromWindow();
    }

    PhotoView(Context c, boolean review, Listener callback) {
        super(c);
        this.review = review;
        listener = callback;
        setScaleType(ScaleType.MATRIX);
        setClickable(true);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        pinch =
                new ScaleGestureDetector(
                        c,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            public boolean onScale(ScaleGestureDetector d) {
                                scale(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                                return true;
                            }
                        });
        pinch.setQuickScaleEnabled(false);
        taps =
                new GestureDetector(
                        c,
                        new GestureDetector.SimpleOnGestureListener() {
                            public boolean onDown(MotionEvent e) {
                                return true;
                            }

                            public boolean onDoubleTap(MotionEvent e) {
                                if (video) return false;
                                multi = true;
                                scale(zoom > 1.02f ? 1 : 2.5f, e.getX(), e.getY());
                                return true;
                            }

                            public boolean onSingleTapConfirmed(MotionEvent e) {
                                if (isAttachedToWindow() && !busy) performClick();
                                return true;
                            }
                        });
    }

    public boolean performClick() {
        super.performClick();
        listener.toggle();
        return true;
    }

    void scale(float desired, float x, float y) {
        float next = Math.max(1, Math.min(6, desired));
        float ratio = next / zoom;
        px = (px - x + getWidth() / 2f) * ratio + x - getWidth() / 2f;
        py = (py - y + getHeight() / 2f) * ratio + y - getHeight() / 2f;
        zoom = next;
        updateMatrix();
    }

    void resetZoom() {
        zoom = 1;
        px = py = 0;
        updateMatrix();
    }

    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        updateMatrix();
    }

    public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        updateMatrix();
    }

    public void setImageBitmap(Bitmap b) {
        super.setImageBitmap(b);
        updateMatrix();
    }

    private void updateMatrix() {
        Drawable dr = getDrawable();
        if (dr == null || transform == null || getWidth() == 0 || getHeight() == 0) return;
        float w = dr.getIntrinsicWidth(), h = dr.getIntrinsicHeight();
        if (w <= 0 || h <= 0) return;
        float fit = Math.min(getWidth() / w, getHeight() / h) * zoom;
        float boundX = Math.max(0, (w * fit - getWidth()) / 2);
        float boundY = Math.max(0, (h * fit - getHeight()) / 2);
        px = Math.max(-boundX, Math.min(px, boundX));
        py = Math.max(-boundY, Math.min(py, boundY));
        transform.setScale(fit, fit);
        transform.postTranslate((getWidth() - w * fit) / 2 + px, (getHeight() - h * fit) / 2 + py);
        setImageMatrix(transform);
    }

    void center() {
        card.animate().cancel();
        card.animate()
                .translationX(0)
                .scaleX(1)
                .scaleY(1)
                .rotation(0)
                .alpha(1)
                .setDuration(145)
                .start();
        listener.drag(0);
    }

    void finishMove(boolean keep) {
        if (busy) return;
        busy = true;
        final int dir = keep ? 1 : -1;
        card.animate().cancel();
        card.animate()
                .translationX(dir * getWidth() * 1.1f)
                .rotation(dir * 6)
                .alpha(.25f)
                .setDuration(145)
                .withEndAction(
                        () -> {
                            if (isAttachedToWindow()) listener.choose(keep);
                        })
                .start();
    }

    public boolean onTouchEvent(MotionEvent e) {
        if (busy) return true;
        int a = e.getActionMasked();
        float x = e.getRawX(), y = e.getRawY();
        if (a == MotionEvent.ACTION_DOWN) {
            threshold = false;
            if (speed != null) speed.recycle();
            speed = VelocityTracker.obtain();
            card.setAlpha(1);
            card.setScaleX(1);
            card.setScaleY(1);

            card.animate().cancel();
            card.setTranslationX(0);
            card.setRotation(0);
            multi = false;
            swiping = false;
            zoomedStart = zoom > 1.01f;
            previousX = downX = x;
            previousY = downY = y;
        }
        if (speed != null) {
            MotionEvent raw = MotionEvent.obtain(e);
            raw.offsetLocation(x - e.getX(), y - e.getY());
            speed.addMovement(raw);
            raw.recycle();
        }
        if (a == MotionEvent.ACTION_POINTER_DOWN) {
            multi = true;
            swiping = false;
            center();
        }
        taps.onTouchEvent(e);
        if (!video) pinch.onTouchEvent(e);
        float dx = x - downX, dy = y - downY;
        if (a == MotionEvent.ACTION_MOVE) {
            if (zoom > 1.01f && e.getPointerCount() == 1 && !multi) {
                px += x - previousX;
                py += y - previousY;
                updateMatrix();
            } else if (review
                    && !multi
                    && !zoomedStart
                    && canDecide()
                    && (swiping || (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.25f))) {
                swiping = true;
                boolean ready = Deck.swipe(dx, dy, getWidth(), false, 0, 0, density) != 0;
                if (ready && !threshold) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                threshold = ready;
                float shrink =
                        1f - .04f * Math.min(1, Math.abs(dx) / Deck.threshold(getWidth(), density));
                card.setScaleX(shrink);
                card.setScaleY(shrink);
                card.setTranslationX(dx);
                card.setRotation(5 * dx / getWidth());
                listener.drag(dx / Deck.threshold(getWidth(), density));
            }
            previousX = x;
            previousY = y;
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            float vx = 0, vy = 0;
            if (speed != null) {
                speed.computeCurrentVelocity(1000);
                vx = speed.getXVelocity();
                vy = speed.getYVelocity();
                speed.recycle();
                speed = null;
            }
            int decision =
                    Deck.swipe(
                            dx,
                            dy,
                            getWidth(),
                            multi || zoomedStart || !canDecide(),
                            vx,
                            vy,
                            density);
            if (swiping && decision != 0 && a == MotionEvent.ACTION_UP) finishMove(decision > 0);
            else if (swiping) center();
            if (zoom <= 1.01f) resetZoom();
        }
        return true;
    }
}
