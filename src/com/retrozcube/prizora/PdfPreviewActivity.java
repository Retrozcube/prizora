package com.retrozcube.prizora;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

/**
 * In-app preview of a PDF Prizora just made (0.11.11), so the user can
 * look before saving anything to Downloads. MainActivity renders the
 * PDF and writes it to one fixed file in the app's private cache;
 * this screen opens it with PdfRenderer, one page at a time, with
 * swipe / Prev / Next, pinch zoom, double-tap zoom and pan. Nothing
 * is saved anywhere the user can see it, and the cache file is
 * deleted when this screen closes.
 *
 * Save and Share live here too, for the natural "looks good, keep
 * it" moment: they finish with a result naming the action, and
 * MainActivity runs the same save/share it would have run from the
 * chat. This screen never writes to Downloads itself.
 */
public class PdfPreviewActivity extends Activity {

    static final String EXTRA_ACTION = "com.retrozcube.prizora.PDF_ACTION";
    static final String ACTION_SAVE = "save";
    static final String ACTION_SHARE = "share";

    private static final int BACKGROUND = Color.rgb(0x0B, 0x0B, 0x12);
    private static final int BAR = Color.rgb(0x15, 0x15, 0x20);
    private static final int SURFACE = Color.rgb(0x1E, 0x1E, 0x30);
    private static final int VIOLET = Color.rgb(0x7C, 0x5C, 0xFF);
    private static final int TEXT = Color.rgb(0xF2, 0xF1, 0xFA);
    private static final int MUTED = Color.rgb(0xA7, 0xA5, 0xC2);

    /**
     * Hand-off from MainActivity, same pattern as PreviewActivity:
     * the PDF is a file in private cache, never an Intent extra.
     * Taken and cleared in onCreate.
     */
    private static File pendingFile;
    private static String pendingTitle;
    private static String pendingSaveLabel;

    static void setPending(File file, String title) {
        setPending(file, title, null);
    }

    /** Word docs preview here too (0.11.12), rendered as a PDF from
     *  the same reply; the Save button then says what it saves. */
    static void setPending(File file, String title, String saveLabel) {
        pendingFile = file;
        pendingTitle = title;
        pendingSaveLabel = saveLabel;
    }

    static void clearPending() {
        pendingFile = null;
        pendingTitle = null;
        pendingSaveLabel = null;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private File pdfFile;
    private String saveLabel;
    private ParcelFileDescriptor descriptor;
    private PdfRenderer renderer;
    private int pageCount;
    private int pageIndex;
    private int renderGeneration;
    /* Render queue (M10): one worker, and only the latest page
       asked for is ever rendered -- rapid paging coalesces instead
       of queueing a thread per tap, each rendering a stale page
       while holding the lock onDestroy waited on. */
    private final Object renderLock = new Object();
    private int pendingPage = -1;
    private boolean renderActive;
    private boolean renderDestroyed;

    private ImageView pageView;
    private TextView pageLabel;
    private TextView statusView;
    private Button prevButton;
    private Button nextButton;
    private Button saveButton;
    private Button shareButton;
    private boolean loaded;
    private Bitmap pageBitmap;

    // Zoom/pan state for the page on screen. zoom 1 = whole page
    // fits; offsets are extra translation on top of centring.
    private float zoom = 1f;
    private float offsetX;
    private float offsetY;
    private float lastTouchX;
    private float lastTouchY;
    private float downX;
    private float downY;
    private boolean touching;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pdfFile = pendingFile;
        String title = pendingTitle;
        saveLabel = pendingSaveLabel;
        pendingFile = null;
        pendingTitle = null;
        pendingSaveLabel = null;

        setContentView(buildLayout(
                title == null || title.length() == 0 ? "PDF preview" : title));

        if (pdfFile == null || !pdfFile.isFile()) {
            showStatus("This preview is no longer loaded.\n"
                    + "Go back and tap Preview again.");
            return;
        }
        try {
            descriptor = ParcelFileDescriptor.open(
                    pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
            pageCount = renderer.getPageCount();
        } catch (Exception e) {
            showStatus("That PDF could not be previewed.");
            return;
        }
        if (pageCount <= 0) {
            showStatus("That PDF has no pages to preview.");
            return;
        }
        loaded = true;
        showPage(0);
    }

    @Override
    protected void onDestroy() {
        boolean closeHere;
        synchronized (renderLock) {
            renderDestroyed = true;
            pendingPage = -1;
            renderGeneration++;
            // If a render is in flight the worker owns the renderer
            // and closes it when the page finishes; the UI thread
            // never waits on a render here (M10).
            closeHere = !renderActive;
        }
        if (closeHere) {
            closeRendererAndFile();
        }
        if (pageBitmap != null) {
            pageBitmap.recycle();
            pageBitmap = null;
        }
        super.onDestroy();
    }

    /** Renderer, descriptor and cache file, closed by whichever
     *  thread owns them: the UI thread when idle, the render
     *  worker after its last page when destroyed mid-render. */
    private void closeRendererAndFile() {
        if (renderer != null) {
            try { renderer.close(); } catch (Exception ignored) { }
            renderer = null;
        }
        if (descriptor != null) {
            try { descriptor.close(); } catch (Exception ignored) { }
            descriptor = null;
        }
        // Preview only: the cache copy never outlives this screen.
        if (pdfFile != null) {
            try { pdfFile.delete(); } catch (Exception ignored) { }
            pdfFile = null;
        }
    }

    private View buildLayout(String title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // Top bar: back, document title, page count.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(BAR);
        top.setPadding(dp(4), dp(4), dp(12), dp(4));

        Button back = new Button(this);
        back.setText("\u2039");
        back.setTextColor(TEXT);
        back.setTextSize(24);
        back.setAllCaps(false);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setMinWidth(dp(52));
        back.setMinHeight(dp(52));
        back.setContentDescription("Back to chat");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(TEXT);
        titleView.setTextSize(16);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(titleView);

        pageLabel = new TextView(this);
        pageLabel.setTextColor(MUTED);
        pageLabel.setTextSize(13);
        top.addView(pageLabel);
        root.addView(top);

        // The page itself, with a status line over it for loading
        // and for the honest failure cases.
        FrameLayout stage = new FrameLayout(this);
        stage.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        pageView = new ImageView(this);
        pageView.setScaleType(ImageView.ScaleType.MATRIX);
        pageView.setContentDescription("PDF page. Pinch to zoom, "
                + "swipe for the next page.");
        pageView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        installTouch();
        stage.addView(pageView);

        statusView = new TextView(this);
        statusView.setTextColor(MUTED);
        statusView.setTextSize(15);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(28), dp(28), dp(28), dp(28));
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        statusView.setLayoutParams(statusParams);
        stage.addView(statusView);
        root.addView(stage);

        // Bottom bars: page turning, then Save / Share. Big targets,
        // nothing squeezed: two calm rows.
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(BAR);
        bottom.setPadding(dp(8), dp(4), dp(8), dp(8));

        LinearLayout pager = new LinearLayout(this);
        pager.setOrientation(LinearLayout.HORIZONTAL);
        prevButton = barButton("\u2039  Prev", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showPage(pageIndex - 1);
                    }
                });
        nextButton = barButton("Next  \u203a", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showPage(pageIndex + 1);
                    }
                });
        pager.addView(prevButton);
        pager.addView(nextButton);
        bottom.addView(pager);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        saveButton = barButton(
                saveLabel == null ? "Save as PDF" : saveLabel, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        finishWith(ACTION_SAVE);
                    }
                });
        shareButton = barButton("Share", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        finishWith(ACTION_SHARE);
                    }
                });
        actions.addView(saveButton);
        actions.addView(shareButton);
        bottom.addView(actions);
        root.addView(bottom);
        return root;
    }

    private Button barButton(String text, boolean primary,
                             View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(primary ? Color.WHITE : TEXT);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setBackgroundColor(primary ? VIOLET : SURFACE);
        button.setMinHeight(dp(52));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        button.setLayoutParams(params);
        button.setOnClickListener(onClick);
        return button;
    }

    private void finishWith(String action) {
        if (!loaded) {
            android.widget.Toast.makeText(this,
                    "This preview is no longer loaded. Go back and "
                            + "tap Preview again.",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Intent result = new Intent();
        result.putExtra(EXTRA_ACTION, action);
        setResult(RESULT_OK, result);
        finish();
    }

    private void showStatus(String text) {
        statusView.setText(text);
        statusView.setVisibility(View.VISIBLE);
        pageLabel.setText("");
        prevButton.setEnabled(false);
        nextButton.setEnabled(false);
        prevButton.setAlpha(0.35f);
        nextButton.setAlpha(0.35f);
        if (!loaded && saveButton != null) {
            saveButton.setEnabled(false);
            shareButton.setEnabled(false);
            saveButton.setAlpha(0.35f);
            shareButton.setAlpha(0.35f);
        }
    }

    /**
     * Render one page off the UI thread. Requests coalesce: while
     * a page renders, only the newest request is kept, so swiping
     * through ten pages renders the current one and the last one,
     * not all ten (M10).
     */
    private void showPage(final int index) {
        if (renderer == null || index < 0 || index >= pageCount) {
            return;
        }
        pageIndex = index;
        zoom = 1f;
        offsetX = 0f;
        offsetY = 0f;
        pageLabel.setText("Page " + (index + 1) + " of " + pageCount);
        prevButton.setEnabled(index > 0);
        nextButton.setEnabled(index < pageCount - 1);
        prevButton.setAlpha(index > 0 ? 1f : 0.35f);
        nextButton.setAlpha(index < pageCount - 1 ? 1f : 0.35f);
        statusView.setText("Making the preview\u2026");
        statusView.setVisibility(View.VISIBLE);

        synchronized (renderLock) {
            pendingPage = index;
            renderGeneration++;
            if (renderActive) {
                return;     // the worker picks up the latest request
            }
            renderActive = true;
        }
        new Thread(new Runnable() {
            @Override public void run() { renderLoop(); }
        }, "prizora-pdf-preview").start();
    }

    private void renderLoop() {
        while (true) {
            final int index;
            final int generation;
            synchronized (renderLock) {
                if (renderDestroyed) {
                    renderActive = false;
                    closeRendererAndFile();
                    return;
                }
                if (pendingPage < 0) {
                    renderActive = false;
                    return;
                }
                index = pendingPage;
                pendingPage = -1;
                generation = renderGeneration;
            }
            final int targetWidth = renderWidth();
            Bitmap bitmap = null;
            try {
                if (renderer == null) {
                    // Destroyed between queue and render; loop top
                    // does the closing.
                    continue;
                }
                PdfRenderer.Page page = renderer.openPage(index);
                try {
                    int width = Math.max(1, targetWidth);
                    int height = Math.max(1, Math.round(
                            width * (float) page.getHeight()
                                    / Math.max(1, page.getWidth())));
                    bitmap = Bitmap.createBitmap(
                            width, height, Bitmap.Config.ARGB_8888);
                    new Canvas(bitmap).drawColor(Color.WHITE);
                    page.render(bitmap, null, null,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } finally {
                    page.close();
                }
            } catch (Throwable e) {
                if (bitmap != null) bitmap.recycle();
                bitmap = null;
            }
            final Bitmap done = bitmap;
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    if (generation != renderGeneration
                            || isFinishing() || isDestroyed()) {
                        if (done != null) done.recycle();
                        return;
                    }
                    if (done == null) {
                        statusView.setText(
                                "That page could not be previewed.");
                        statusView.setVisibility(View.VISIBLE);
                        prevButton.setEnabled(pageIndex > 0);
                        nextButton.setEnabled(
                                pageIndex < pageCount - 1);
                        prevButton.setAlpha(pageIndex > 0 ? 1f : 0.35f);
                        nextButton.setAlpha(
                                pageIndex < pageCount - 1 ? 1f : 0.35f);
                        return;
                    }
                    Bitmap old = pageBitmap;
                    pageBitmap = done;
                    pageView.setImageBitmap(done);
                    if (old != null) old.recycle();
                    statusView.setVisibility(View.GONE);
                    applyMatrix();
                }
            });
        }
    }

    /** Wide enough to stay sharp pinched in, capped for memory. */
    private int renderWidth() {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.max(900, Math.min(1800, screen * 3 / 2));
    }

    private void installTouch() {
        final ScaleGestureDetector pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        setZoom(zoom * detector.getScaleFactor(),
                                detector.getFocusX(), detector.getFocusY());
                        return true;
                    }
                });
        final GestureDetector taps = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        setZoom(zoom > 1.05f ? 1f : 2.5f,
                                e.getX(), e.getY());
                        return true;
                    }
                });
        pageView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                pinch.onTouchEvent(event);
                taps.onTouchEvent(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        touching = true;
                        downX = lastTouchX = event.getX();
                        downY = lastTouchY = event.getY();
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_POINTER_UP:
                        // Finger count changed: re-anchor so the page
                        // does not jump when a pinch ends.
                        lastTouchX = event.getX();
                        lastTouchY = event.getY();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (touching && event.getPointerCount() == 1
                                && !pinch.isInProgress() && zoom > 1.01f) {
                            offsetX += event.getX() - lastTouchX;
                            offsetY += event.getY() - lastTouchY;
                            applyMatrix();
                        }
                        lastTouchX = event.getX();
                        lastTouchY = event.getY();
                        break;
                    case MotionEvent.ACTION_UP:
                        if (touching && zoom <= 1.01f
                                && !pinch.isInProgress()) {
                            float dx = event.getX() - downX;
                            float dy = event.getY() - downY;
                            if (Math.abs(dx) > dp(72)
                                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                                showPage(pageIndex + (dx < 0 ? 1 : -1));
                            }
                        }
                        touching = false;
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        touching = false;
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
        pageView.addOnLayoutChangeListener(
                new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v, int left, int top,
                            int right, int bottom, int oldLeft, int oldTop,
                            int oldRight, int oldBottom) {
                        applyMatrix();
                    }
                });
    }

    private void setZoom(float wanted, float focusX, float focusY) {
        float clamped = Math.max(1f, Math.min(4f, wanted));
        if (pageBitmap == null || clamped == zoom) {
            zoom = clamped;
            if (zoom <= 1.01f) { offsetX = 0f; offsetY = 0f; }
            applyMatrix();
            return;
        }
        // Keep the point under the fingers where it is.
        float[] before = translation();
        float ratio = clamped / zoom;
        zoom = clamped;
        float[] centred = centredTranslation();
        offsetX = focusX - (focusX - before[0]) * ratio - centred[0];
        offsetY = focusY - (focusY - before[1]) * ratio - centred[1];
        if (zoom <= 1.01f) { offsetX = 0f; offsetY = 0f; }
        applyMatrix();
    }

    private float baseScale() {
        if (pageBitmap == null || pageView.getWidth() <= 0
                || pageView.getHeight() <= 0) {
            return 1f;
        }
        return Math.min((float) pageView.getWidth() / pageBitmap.getWidth(),
                (float) pageView.getHeight() / pageBitmap.getHeight());
    }

    private float[] centredTranslation() {
        float scale = baseScale() * zoom;
        float bw = pageBitmap == null ? 0 : pageBitmap.getWidth() * scale;
        float bh = pageBitmap == null ? 0 : pageBitmap.getHeight() * scale;
        return new float[]{(pageView.getWidth() - bw) / 2f,
                (pageView.getHeight() - bh) / 2f};
    }

    /** Centred translation plus the pan offset, clamped to the stage. */
    private float[] translation() {
        float[] centred = centredTranslation();
        float scale = baseScale() * zoom;
        float bw = pageBitmap == null ? 0 : pageBitmap.getWidth() * scale;
        float bh = pageBitmap == null ? 0 : pageBitmap.getHeight() * scale;
        float tx = centred[0] + offsetX;
        float ty = centred[1] + offsetY;
        tx = bw <= pageView.getWidth() ? centred[0]
                : Math.max(pageView.getWidth() - bw, Math.min(0f, tx));
        ty = bh <= pageView.getHeight() ? centred[1]
                : Math.max(pageView.getHeight() - bh, Math.min(0f, ty));
        // Store the clamped pan back, so reversing direction does
        // not first have to unwind invisible overshoot.
        offsetX = tx - centred[0];
        offsetY = ty - centred[1];
        return new float[]{tx, ty};
    }

    private void applyMatrix() {
        if (pageBitmap == null || pageView.getWidth() <= 0
                || pageView.getHeight() <= 0) {
            return;
        }
        float scale = baseScale() * zoom;
        float[] t = translation();
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(t[0], t[1]);
        pageView.setImageMatrix(matrix);
    }

    private int dp(int value) {
        return Math.round(value
                * getResources().getDisplayMetrics().density);
    }
}
