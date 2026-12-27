package com.retrozcube.prizora;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.Base64;
import android.view.MotionEvent;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.service.voice.VoiceInteractionSession;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.Editable;
import android.text.Html;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The pill over whatever app the user is in, and the small dialog
 * it becomes.
 *
 * 0.8.0 asked here and answered in the app, and a real phone said
 * what was wanted instead: a dialog over the app underneath, the
 * reply in it, and a way to reply back -- and live talk that stays
 * there too. So the pill now expands in place. Typed and spoken
 * questions stream from the model last used (AssistantCore sends
 * what the app would send; AssistantModelClient carries it the way
 * the app's bridge does), the conversation scrolls under a capped
 * height, the model can be switched from the header, and the
 * expand button opens the same chat in the full app. Live talk is
 * the phone's own recognizer and voice in this window: listening,
 * thinking, speaking, captions both ways, Done talking, mute, end,
 * and a tap on the prism to interrupt. The camera stays in full
 * live talk in the app, said plainly on its button -- a camera in
 * an assistant window is the fragile, permission-heavy part, and
 * reliability comes first.
 *
 * The chat is a real Prizora chat, saved to the dialog's own inbox
 * and adopted by the app (AssistantStore says why it never writes
 * the app's files itself). Web search, plugins, photos and files
 * stay in the app; a fresh pill chat had them off anyway. Nothing
 * about the app underneath is read: assist structure and
 * screenshot are disabled, and the callbacks below discard
 * anything a phone sends anyway. On the lock screen the pill says
 * to unlock and does nothing else: no chats, no microphone, no
 * model. The microphone opens only on a tap, and every exit --
 * end, close, tap outside, back, lock -- stops recognizer, voice
 * and request before the window goes.
 *
 * Placement is 0.8.1's, untouched: insets decide the ground, the
 * keyboard is followed frame by frame, and the dialog's height is
 * capped to what is actually left above both.
 */
public class PrizoraAssistantSession extends VoiceInteractionSession {

    private static final int PILL = Color.rgb(0x15, 0x15, 0x24);
    private static final int EDGE = Color.rgb(0x33, 0x33, 0x4E);
    private static final int INK = Color.rgb(0xF2, 0xF0, 0xFA);
    private static final int FAINT = Color.rgb(0x9B, 0x97, 0xB5);
    private static final int VIOLET = Color.rgb(0x7C, 0x5C, 0xFF);
    private static final int CHIP = Color.rgb(0x22, 0x22, 0x38);
    private static final int USER = Color.rgb(0x2C, 0x24, 0x5E);
    private static final int BAD = Color.rgb(0xFB, 0xA5, 0xB5);

    private static final int MODE_PILL = 0;
    private static final int MODE_CHAT = 1;
    private static final int MODE_LIVE = 2;

    private static final int SPEECH_NONE = 0;
    private static final int SPEECH_MIC = 1;
    private static final int SPEECH_LIVE = 2;

    // Live phases. Muted and fault are places to be, not errors to
    // fall through: the dialog says where it is and what a tap does.
    private static final int LIVE_LISTENING = 0;
    private static final int LIVE_THINKING = 1;
    private static final int LIVE_SPEAKING = 2;
    private static final int LIVE_MUTED = 3;
    private static final int LIVE_WAITING = 4; // tap the prism to talk

    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private LinearLayout pill;
    // The last ground the pill was placed on. A session is kept
    // around between invocations, and remembering the navigation
    // bar means the next rise starts in the right place even if
    // the phone is slow handing over fresh insets.
    private int systemLeft, systemRight, systemTop, systemBottom = -1,
            keyboardBottom;
    private LinearLayout header;
    private TextView modelChip;
    private MaxHeightScrollView scroll;
    private LinearLayout messagesLayout;
    private MaxHeightScrollView switchScroll;
    private LinearLayout switchLayout;
    private MaxHeightScrollView liveScroll;
    private LinearLayout livePanel;
    private TextView liveState;
    private TextView userCaption;
    private TextView modelCaption;
    private final List<View> bars = new ArrayList<View>();
    private TextView doneButton;
    private TextView muteButton;
    private LinearLayout notice;
    private TextView noticeText;
    private LinearLayout noticeButtons;
    private LinearLayout inputRow;
    private EditText input;
    private View micButton;
    private View sendButton;
    private View stopButton;
    private View plusButton;
    private View liveButton;
    private LinearLayout actions;
    private boolean locked;
    private boolean shown;
    // Circle to Ask (0.10.0). The screenshot lives in memory for one
    // invocation only, with consent, unlocked; the crop is the only
    // thing that may leave, and only after its preview is approved.
    private Bitmap screenShot;
    private Bitmap pendingCrop;
    private String pendingCropUrl;
    private FrameLayout circleLayer;
    private CircleDrawView circleDraw;
    private LinearLayout circlePanel;
    private ImageView circlePreview;
    private Bitmap chosenCrop;
    private int cropEncodeSeq;
    private LinearLayout cropRow;
    private ImageView cropThumb;
    private TextView cropText;
    private View circleButton;
    // Web search (0.11.5): off by default -- it can spend the
    // user's search-service credits. Settings holds the default,
    // read fresh with the config at every invocation, and the +
    // row carries the same switch for this chat: one tap on, one
    // tap off, no Settings trip. The override lasts this
    // invocation only; the next press follows Settings again.
    private boolean webSearch = false;
    private Boolean webSearchOverride;
    private TextView webButton;
    private long screenShotAt;
    private int lastShowFlags;
    private boolean autoCaptureTried;
    private boolean circleDismissed;   // this invocation said no
    private BroadcastReceiver screenOff;
    // Pill first, circle by drawing (0.10.4): a touch on the screen
    // above the pill, tracked until it is plainly a loop and not a tap.
    private float gestureDownX, gestureDownY;
    private final List<Float> gesturePoints = new ArrayList<Float>();
    private boolean gestureDrawing, gestureRefused;
    private String screenshotDelivered = "not called";
    private boolean pinnedToBottom = true;

    private int mode = MODE_PILL;
    private boolean switchOpen;
    private AssistantStore store;
    private AssistantCore.Config config;
    private boolean configLoading;
    private int configGeneration;
    private int invocation;
    private final List<Runnable> whenConfig = new ArrayList<Runnable>();
    private AssistantCore.Chat chat;
    private boolean awaitingAnswer;
    private final Map<AssistantCore.Message, Holder> holders =
            new IdentityHashMap<AssistantCore.Message, Holder>();

    private static final class Turn {
        AssistantCore.Chat chat;
        AssistantCore.Message msg;
        boolean voice;
        boolean live;
        boolean uiLive = true;      // false once the window went away
        boolean interrupt;          // the user tapped to talk over it
        String handoffKind;         // open this chat once the reply settles
        long startedAt;
        long lastSaveAt;
        AssistantCore.SpeechStreamer speech;
        AssistantModelClient client;
        boolean deltaQueued;   // this turn's, never another turn's
    }

    private Turn turn;

    // Speech recognition, UI thread, one session at a time.
    private SpeechRecognizer recognizer;
    private int speechPurpose = SPEECH_NONE;
    private int speechGeneration;
    private boolean listening;
    private boolean doneRequested;
    private String partial = "";
    /* Typed draft the mic must not eat (audit 0.99.16). */
    private String dictationBase = "";
    private long speechDestroyedAt;
    private float rmsLevel;
    private int liveFaults;
    private int livePhase = LIVE_WAITING;
    private String liveNote = "";

    // Text to speech for live talk.
    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean ttsFailed;
    private final List<String> pendingClauses = new ArrayList<String>();
    private int pendingGeneration;
    private int utterancesOut;
    private int utteranceSeq;
    /* Generation token for every TTS callback (audit 0.99.16):
       stopTts bumps it, utterance ids carry it, and a callback
       settles only an id still outstanding in this generation.
       A late onDone from interrupted speech can no longer eat
       the count of the speech that replaced it. */
    private int ttsGeneration;
    private final java.util.Set<String> phoneUtterances =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<String>());
    private long lastTtsProgressAt;
    // The user's own voice server (0.11.1), and this call's fallback.
    private VoiceServer voiceServer;
    private boolean voiceFallback;
    private String voiceNote = "";
    private final java.util.Set<String> startedServerClauses =
            new java.util.HashSet<String>();
    private final LinkedHashMap<String, String> serverClauses =
            new LinkedHashMap<String, String>();
    private AudioFocusRequest focusRequest;
    private boolean focusHeld;

    public PrizoraAssistantSession(Context context) {
        super(context);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        setTheme(R.style.AssistantTheme);
        updateShowContext();
        setUiEnabled(true);
        store = new AssistantStore(getContext().getFilesDir(),
                SecretKeyStore.opener());
        // Shutting the screen off ends the invocation (0.10.3). A
        // session is kept around between invocations, and the lock
        // screen callback alone did not put the circle layer away:
        // it is not a mode, so a frozen screen from before the
        // screen went off was still up at the next press.
        screenOff = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                ScreenCapture.cancelRequest();
                ScreenCapture.discard();
                clearCircle();
                if (shown) {
                    hide();
                }
            }
        };
        try {
            IntentFilter off = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                getContext().registerReceiver(screenOff, off,
                        Context.RECEIVER_NOT_EXPORTED);
            } else {
                getContext().registerReceiver(screenOff, off);
            }
        } catch (Exception ignored) {
            screenOff = null;   // onHide and the lock screen still clear
        }
    }

    /**
     * Assist structure -- the words and layout underneath -- is off,
     * always. The screenshot is on only while Circle to Ask is, in
     * Settings, by the user's own switch; Android has its own screen
     * data choice on top of that.
     */
    private void updateShowContext() {
        // 0.10.2: AOSP gates the screenshot on assist data being
        // fetched, so disabling SHOW_WITH_ASSIST meant onHandle-
        // Screenshot(null) every time. Circle on: disable neither,
        // and onHandleAssist below discards the structure unread.
        // Circle off: disable both, nothing is collected.
        setDisabledShowContext(ScreenConsent.circleToAsk(getContext())
                ? 0 : SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT);
    }

    @Override
    public void onHandleAssist(Bundle data, android.app.assist.AssistStructure structure,
                               android.app.assist.AssistContent content) { }

    @Override
    public void onHandleScreenshot(Bitmap screenshot) {
        // Android hands this over at invocation, not when the circle
        // button is tapped, so with consent it waits in memory for
        // this invocation and is discarded on every exit. Without
        // consent, or locked, it is not kept at all.
        screenshotDelivered = screenshot == null ? "called with nothing"
                : "called with a " + screenshot.getWidth() + "x"
                        + screenshot.getHeight() + " picture";
        discardScreenshot();
        if (circleVisible()) {
            // A new picture means a new invocation; the old frozen
            // screen goes before anything decides to circle again.
            resetCircleLayer();
        }
        // The keyguard itself, not a field a previous invocation set:
        // this can arrive before onShow updates anything.
        if (screenshot == null || !CircleCore.mayKeepScreenshot(
                ScreenConsent.circleToAsk(getContext()),
                isLockedNow())) {
            if (screenshot == null) {
                maybeAutoCircle();   // straight to Android's dialog
            }
            return;
        }
        screenShotAt = SystemClock.elapsedRealtime();
        try {
            screenShot = screenshot.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Exception e) {
            screenShot = null;
        } catch (OutOfMemoryError e) {
            screenShot = null;
        }
        maybeAutoCircle();
    }

    /** Pill first (0.10.4). The press raises the pill over the
     *  normal screen; circling needs no button and no frozen screen
     *  up front, because a loop drawn on the screen above the pill
     *  IS the request. A tap out there still dismisses, a drag that
     *  cannot circle (no picture, protected, consent off, live talk,
     *  a reply streaming) does nothing rather than dismiss by
     *  accident, and the top bar only appears once drawing starts. */
    private boolean rootTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gestureDownX = x;
                gestureDownY = y;
                gesturePoints.clear();
                gestureDrawing = false;
                gestureRefused = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (gestureDrawing) {
                    forwardToCircle(e, MotionEvent.ACTION_MOVE, x, y);
                    return true;
                }
                if (CircleCore.keepPoint(gesturePoints, x, y, dp(2))) {
                    gesturePoints.add(x);
                    gesturePoints.add(y);
                }
                float dx = x - gestureDownX, dy = y - gestureDownY;
                if (!gestureRefused
                        && dx * dx + dy * dy > dp(16) * dp(16)) {
                    if (!mayDrawCircle()) {
                        gestureRefused = true;   // asked once a gesture
                    } else {
                        hideNotice();
                        hideKeyboard();
                        enterCircle();
                        gestureDrawing = circleVisible();
                        if (gestureDrawing) {
                            // The loop from its real start, not from
                            // where it crossed the threshold.
                            forwardToCircle(e, MotionEvent.ACTION_DOWN,
                                    gestureDownX, gestureDownY);
                            for (int i = 0; i + 1 < gesturePoints.size();
                                    i += 2) {
                                forwardToCircle(e, MotionEvent.ACTION_MOVE,
                                        gesturePoints.get(i),
                                        gesturePoints.get(i + 1));
                            }
                        }
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (gestureDrawing) {
                    gestureDrawing = false;
                    forwardToCircle(e, MotionEvent.ACTION_UP, x, y);
                } else {
                    float ux = x - gestureDownX, uy = y - gestureDownY;
                    if (ux * ux + uy * uy <= dp(16) * dp(16)) {
                        hide();   // a tap outside, as it always was
                    }
                }
                gesturePoints.clear();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (gestureDrawing && circleDraw != null) {
                    circleDraw.clearLoop();
                }
                gestureDrawing = false;
                gesturePoints.clear();
                return true;
            default:
                return true;
        }
    }

    /** Keyguard, fail closed (audit 0.99.16): no manager means
     *  locked, everywhere, not only where a field remembered. */
    private boolean isLockedNow() {
        try {
            KeyguardManager kg = (KeyguardManager)
                    getContext().getSystemService(
                            Context.KEYGUARD_SERVICE);
            return kg == null || kg.isKeyguardLocked();
        } catch (Exception e) {
            return true;
        }
    }

    private boolean screenshotFresh() {
        return screenShot != null && CircleCore.screenshotFresh(
                screenShotAt, SystemClock.elapsedRealtime());
    }

    private boolean mayDrawCircle() {
        return shown && !locked && !isLockedNow() && turn == null
                && !listening
                && mode != MODE_LIVE && !circleVisible()
                && screenshotFresh()
                && ScreenConsent.circleToAsk(getContext())
                && !CircleCore.looksProtected(samplePixels(screenShot));
    }

    private void forwardToCircle(MotionEvent from, int action,
                                 float x, float y) {
        if (circleDraw == null) {
            return;
        }
        MotionEvent e = MotionEvent.obtain(from.getDownTime(),
                from.getEventTime(), action, x, y, 0);
        circleDraw.onTouchEvent(e);
        e.recycle();
    }

    /** Circle to Ask on open (0.10.2): the screen freezes ready to
     *  circle as soon as the assistant is called up, no button tap.
     *  Cancel in the circle layer is the pill, typing and all. If
     *  Android still hands over no screenshot, go straight to its
     *  own capture dialog -- that consent cannot be bypassed by any
     *  app, but there is no Prizora button in front of it either. */
    private void maybeAutoCircle() {
        if (!shown || locked || isLockedNow() || turn != null
                || circleDismissed
                || !ScreenConsent.circleToAsk(getContext())
                || !ScreenConsent.circleOnOpen(getContext())
                || (input != null && input.getText().length() > 0)
                || (circleLayer != null
                        && circleLayer.getVisibility() == View.VISIBLE)) {
            return;
        }
        final int mine = invocation;
        if (screenShot != null) {
            if (CircleCore.looksProtected(samplePixels(screenShot))) {
                return;   // black picture: stay the pill, plainly
            }
            ui.post(new Runnable() {
                @Override public void run() {
                    if (shown && mine == invocation && !circleDismissed
                            && screenShot != null) {
                        hideNotice();
                        hideKeyboard();
                        enterCircle();
                    }
                }
            });
        } else if (!autoCaptureTried) {
            autoCaptureTried = true;
            ui.post(new Runnable() {
                @Override public void run() {
                    if (shown && mine == invocation && !circleDismissed
                            && screenShot == null) {
                        startCapture();
                    }
                }
            });
        }
    }

    private void startCapture() {
        if (isLockedNow() || !ScreenConsent.circleToAsk(getContext())) {
            showNotice("Circle to Ask needs the phone unlocked and "
                    + "its consent on. Nothing was captured.",
                    null, null);
            return;
        }
        int captureGeneration = ScreenCapture.beginRequest();
        ScreenCapture.session = new java.lang.ref.WeakReference<
                PrizoraAssistantSession>(PrizoraAssistantSession.this);
        Intent intent = new Intent(getContext(), CircleCaptureActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("captureGeneration", captureGeneration);
        try {
            startAssistantActivity(intent);
        } catch (Exception e) {
            try {
                getContext().startActivity(intent);
            } catch (Exception e2) {
                /* Both doors shut: no request left dangling, and
                   the pill stays up to say so (audit 0.99.16). */
                ScreenCapture.cancelRequest();
                showNotice("Android would not open its capture "
                        + "dialog, so nothing was captured. Try "
                        + "again in a moment.", null, null);
                return;
            }
        }
        hide();   // the pill is not in the picture
    }

    private void discardScreenshot() {
        if (screenShot != null) {
            screenShot.recycle();
            screenShot = null;
        }
        screenShotAt = 0;
        if (circleLayer != null && circleLayer.getChildCount() > 0) {
            // The layer must not go on holding a recycled picture.
            ((ImageView) circleLayer.getChildAt(0)).setImageBitmap(null);
        }
    }

    private boolean circleVisible() {
        return circleLayer != null
                && circleLayer.getVisibility() == View.VISIBLE;
    }

    /** The circle layer down and the pill back, picture kept: what
     *  a fresh invocation starts from, whatever the last one left
     *  up. onShow never used to do this, so a layer left visible by
     *  a screen-off was the first thing the next press showed. */
    private void resetCircleLayer() {
        if (circleLayer != null) {
            circleLayer.setVisibility(View.GONE);
        }
        if (circlePanel != null) {
            circlePanel.setVisibility(View.GONE);
        }
        if (circleDraw != null) {
            circleDraw.clearLoop();
        }
        clearChosenCrop();
        if (pill != null) {
            pill.setVisibility(View.VISIBLE);
        }
    }

    /** Every exit: layer down, crops and picture gone. A screenshot
     *  present at the next onShow can then only be the one Android
     *  delivered for that invocation. ScreenCapture.wantCircle is
     *  left alone here -- the capture flow hides the session on
     *  purpose and expects to circle when it comes back. */
    /** Crop bitmaps are recycled, views cleared first (audit
     *  0.99.16): a replaced or discarded crop must not leak, and
     *  no view may go on holding a recycled picture. */
    private void clearChosenCrop() {
        if (circlePreview != null) {
            circlePreview.setImageBitmap(null);
        }
        if (chosenCrop != null && chosenCrop != pendingCrop
                && chosenCrop != screenShot) {
            chosenCrop.recycle();
        }
        chosenCrop = null;
    }

    private void clearPendingCropBitmap() {
        if (cropThumb != null) {
            cropThumb.setImageBitmap(null);
        }
        if (pendingCrop != null && pendingCrop != chosenCrop
                && pendingCrop != screenShot) {
            pendingCrop.recycle();
        }
        pendingCrop = null;
    }

    private void clearPendingCrop() {
        clearPendingCropBitmap();
        pendingCropUrl = null;
    }

    private void clearCircle() {
        resetCircleLayer();
        discardScreenshot();
        clearPendingCrop();
        /* The thumbnail row too (audit 0.99.4): clearing the data
           but leaving the picture up showed a discarded crop --
           screen content -- at the next invocation. */
        if (cropRow != null) {
            cropRow.setVisibility(View.GONE);
        }
        if (cropThumb != null) {
            cropThumb.setImageBitmap(null);
        }
    }

    /** A scroll that knows when to stop: the dialog is capped, the
     *  conversation is not. */

    /**
     * The spectrum line, cycling slowly right to left (0.9.3). One
     * repeating gradient translated by the clock: seamless by
     * construction, fourteen seconds a cycle, redrawn twenty times a
     * second only while attached and on screen, and standing still
     * when the phone's animator scale says no animation. A three
     * pixel line should never cost a battery anything worth naming.
     */
    private static final class SpectrumView extends View {
        private static final long CYCLE_MS = 14000;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private LinearGradient gradient;
        private int gradientWidth;
        private final boolean still;

        SpectrumView(Context context) {
            super(context);
            float scale = 1f;
            try {
                scale = android.provider.Settings.Global.getFloat(
                        context.getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            } catch (Exception ignored) { }
            still = scale == 0f;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            if (gradient == null || gradientWidth != w) {
                gradientWidth = w;
                gradient = new LinearGradient(0, 0, w, 0,
                        new int[]{Color.rgb(0x7C, 0x5C, 0xFF),
                                Color.rgb(0x38, 0xBD, 0xF8),
                                Color.rgb(0x34, 0xD3, 0x99),
                                Color.rgb(0xFB, 0xBF, 0x24),
                                Color.rgb(0xF4, 0x72, 0xB6),
                                Color.rgb(0x7C, 0x5C, 0xFF)},
                        null, Shader.TileMode.REPEAT);
                paint.setShader(gradient);
            }
            if (!still) {
                // Right to left: the pattern's offset walks backwards,
                // one whole width a cycle, so the repeat is the seam
                // and there is nothing to jump.
                float phase = (SystemClock.uptimeMillis() % CYCLE_MS)
                        / (float) CYCLE_MS;
                matrix.setTranslate(-phase * w, 0);
                gradient.setLocalMatrix(matrix);
            }
            float r = h / 2f;
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            if (!still && isAttachedToWindow()
                    && getWindowVisibility() == VISIBLE) {
                postInvalidateDelayed(50);
            }
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) {
                invalidate();   // the drift resumes; hidden, it rests
            }
        }
    }

    private static final class MaxHeightScrollView extends ScrollView {
        int maxHeight;

        MaxHeightScrollView(Context context) {
            super(context);
            setFillViewport(false);
            setVerticalScrollBarEnabled(false);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            if (maxHeight > 0) {
                int mode = MeasureSpec.getMode(heightSpec);
                int size = MeasureSpec.getSize(heightSpec);
                int cap = mode == MeasureSpec.UNSPECIFIED
                        ? maxHeight : Math.min(size, maxHeight);
                heightSpec = MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static final class Holder {
        LinearLayout container;
        TextView who;
        TextView body;
        TextView status;
        TextView meta;
        LinearLayout actions;
        LinearLayout appActions;
        TextView sources;
        boolean sourcesOpen;
    }

    @Override
    public View onCreateContentView() {
        Context context = getContext();
        String typed = input == null ? ""
                : String.valueOf(input.getText());
        circleLayer = null;   // any old layer belongs to an old root
        circleDraw = null;
        circlePanel = null;
        circlePreview = null;
        holders.clear();      // old holders point at a detached root
        root = new FrameLayout(context);
        // A whisper of shade so the pill reads over a white app, and
        // a tap anywhere else puts it away and gives the app back.
        root.setBackgroundColor(Color.argb(0x33, 0x05, 0x05, 0x0C));
        // Children get their touches first, so this only ever sees
        // the screen around the pill: a tap there puts Prizora away,
        // a drawn loop there is Circle to Ask (0.10.4).
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                return rootTouch(e);
            }
        });

        pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setBackground(rounded(PILL, EDGE, dp(30)));
        pill.setElevation(dp(12));
        pill.setPadding(dp(10), dp(7), dp(10), dp(10));
        pill.setClickable(true); // taps on the pill never dismiss it

        View handle = new View(context);
        handle.setBackground(rounded(Color.rgb(0x44, 0x44, 0x62), 0, dp(2)));
        LinearLayout.LayoutParams handleParams =
                new LinearLayout.LayoutParams(dp(36), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(7);
        pill.addView(handle, handleParams);

        // The spectrum line the app wears, thin, drifting slowly
        // right to left exactly like the app's (0.9.3).
        View spectrum = new SpectrumView(context);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        lineParams.leftMargin = dp(8);
        lineParams.rightMargin = dp(8);
        lineParams.bottomMargin = dp(6);
        pill.addView(spectrum, lineParams);

        pill.addView(buildHeader(context));

        switchLayout = new LinearLayout(context);
        switchLayout.setOrientation(LinearLayout.VERTICAL);
        switchLayout.setPadding(dp(4), dp(4), dp(4), dp(8));
        switchScroll = new MaxHeightScrollView(context);
        switchScroll.addView(switchLayout);
        switchScroll.setVisibility(View.GONE);
        pill.addView(switchScroll);

        messagesLayout = new LinearLayout(context);
        messagesLayout.setOrientation(LinearLayout.VERTICAL);
        messagesLayout.setPadding(dp(6), dp(4), dp(6), dp(8));
        scroll = new MaxHeightScrollView(context);
        scroll.addView(messagesLayout);
        scroll.setVisibility(View.GONE);
        scroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int x, int y, int oldX, int oldY) {
                // Following a stream is the reader's choice: scrolled
                // up to read means never yanked back down.
                View child = scroll.getChildAt(0);
                if (child != null) {
                    pinnedToBottom = y + scroll.getHeight()
                            >= child.getHeight() - dp(48);
                }
            }
        });
        pill.addView(scroll);

        liveScroll = new MaxHeightScrollView(context);
        liveScroll.addView(buildLivePanel(context));
        liveScroll.setVisibility(View.GONE);
        pill.addView(liveScroll);
        pill.addView(buildNotice(context));
        pill.addView(buildCropRow(context));
        pill.addView(buildInputRow(context));

        actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setVisibility(View.GONE);
        actions.setPadding(dp(4), dp(8), dp(4), dp(2));
        LinearLayout actionsRow = new LinearLayout(context);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(actionsRow);
        actionsRow.addView(chip(context, "Attach in Prizora", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // Photos and files are the app's pipeline, said
                        // on the button. A chat already started here is
                        // the chat that opens; otherwise the attach
                        // sheet in a fresh one, as before.
                        if (chat != null && !chat.messages.isEmpty()) {
                            handOff("open-chat", null, chat.id);
                        } else {
                            handOff("attach", null, null);
                        }
                    }
                }));
        View gap = new View(context);
        actionsRow.addView(gap, new LinearLayout.LayoutParams(dp(8), dp(1)));
        actionsRow.addView(chip(context, "New chat", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { freshChat(); }
                }));
        View gap2 = new View(context);
        actionsRow.addView(gap2, new LinearLayout.LayoutParams(dp(8), dp(1)));
        // Circling is on open now and the web took its pill slot
        // (0.10.3); it lives here for circle-on-open off, and for
        // circling again after a cancel.
        TextView circleChip = chip(context, "Circle to Ask", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        actions.setVisibility(View.GONE);
                        circleTapped();
                    }
                });
        circleButton = circleChip;
        actionsRow.addView(circleChip);
        // The web switch, in the + row where the user asked for it:
        // plain words, current state on the chip, one tap flips
        // it for this chat. Off is the normal state.
        LinearLayout webRow = new LinearLayout(context);
        webRow.setOrientation(LinearLayout.HORIZONTAL);
        webRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams webRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        webRowParams.topMargin = dp(8);
        webButton = chip(context, "Web search: Off", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // Mid-reply the switch cannot change the
                        // search already frozen for this reply
                        // (round 7); flipping it then only lied
                        // about what was running.
                        if (locked || turn != null || awaitingAnswer) return;
                        webSearchOverride = Boolean.valueOf(
                                !effectiveWebSearch());
                        syncWebButton();
                    }
                });
        webButton.setContentDescription(
                "Web search for this chat. Tap to switch it on or off.");
        webRow.addView(webButton);
        actions.addView(webRow, webRowParams);
        syncWebButton();
        pill.addView(actions);

        FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(pill, pillParams);
        // Above the navigation bar from the very first frame, on
        // the bar's own declared height, then exactly once the
        // phone hands over real insets. The session window is the
        // whole screen behind the bars -- a fixed small margin
        // left half the pill under a button navigation bar.
        if (systemBottom < 0) {
            systemBottom = navigationBarHeight();
        }
        placePill();
        watchInsets();
        if (shown) {
            // A cold start can show the session before its window
            // exists. The view that arrives late still gets the
            // state of the invocation that asked for it, locked
            // included, instead of a blank pill nobody set up.
            input.setEnabled(!locked);
            input.setHint(locked ? "Unlock to ask Prizora" : "Ask Prizora");
            if (typed.length() > 0 && !locked) {
                input.setText(typed);
            }
            /* The conversation and the crop row are rebuilt on the
               new root, not left on the detached one (audit
               0.99.13): a recreated content view used to show an
               empty pill over a chat that was still there. */
            if (chat != null && mode == MODE_CHAT) {
                for (AssistantCore.Message msg : chat.messages) {
                    messagesLayout.addView(messageView(msg));
                }
                refreshActionCards();
            }
            syncCropRow();
            syncWebButton();
            if (mode == MODE_LIVE) {
                renderLive();
            }
            renderMode(false);
            syncButtons();
        }
        return root;
    }

    private View buildHeader(Context context) {
        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, dp(2), dp(4));
        header.setVisibility(View.GONE);

        ImageView prism = new ImageView(context);
        prism.setImageResource(R.mipmap.ic_launcher_foreground);
        prism.setScaleType(ImageView.ScaleType.FIT_CENTER);
        header.addView(prism, new LinearLayout.LayoutParams(dp(30), dp(30)));

        modelChip = new TextView(context);
        modelChip.setText("Prizora");
        modelChip.setTextColor(INK);
        modelChip.setTextSize(14);
        modelChip.setSingleLine(true);
        modelChip.setEllipsize(TextUtils.TruncateAt.END);
        modelChip.setGravity(Gravity.CENTER_VERTICAL);
        modelChip.setPadding(dp(12), dp(7), dp(12), dp(7));
        modelChip.setBackground(rounded(CHIP, EDGE, dp(18)));
        modelChip.setContentDescription("Model. Tap to switch.");
        modelChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSwitch(); }
        });
        LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chipParams.leftMargin = dp(6);
        chipParams.rightMargin = dp(6);
        header.addView(modelChip, chipParams);

        ImageView expand = new ImageView(context);
        expand.setImageResource(R.drawable.ic_assistant_expand);
        expand.setPadding(dp(10), dp(10), dp(10), dp(10));
        expand.setContentDescription("Open this chat in Prizora");
        expand.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (chat != null && !chat.messages.isEmpty()) {
                    handOff("open-chat", null, chat.id);
                } else {
                    handOff("new-chat", null, null);
                }
            }
        });
        header.addView(expand, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView close = new TextView(context);
        close.setText("\u00d7");
        close.setTextColor(FAINT);
        close.setTextSize(24);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        header.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return header;
    }

    private View buildLivePanel(Context context) {
        livePanel = new LinearLayout(context);
        livePanel.setOrientation(LinearLayout.VERTICAL);
        livePanel.setGravity(Gravity.CENTER_HORIZONTAL);
        livePanel.setPadding(dp(10), dp(6), dp(10), dp(8));

        ImageView prism = new ImageView(context);
        prism.setImageResource(R.mipmap.ic_launcher_foreground);
        prism.setScaleType(ImageView.ScaleType.FIT_CENTER);
        prism.setContentDescription("Prism. Tap to interrupt or talk.");
        prism.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { prismTapped(); }
        });
        LinearLayout.LayoutParams prismParams =
                new LinearLayout.LayoutParams(dp(92), dp(72));
        prismParams.gravity = Gravity.CENTER_HORIZONTAL;
        livePanel.addView(prism, prismParams);

        LinearLayout barRow = new LinearLayout(context);
        barRow.setOrientation(LinearLayout.HORIZONTAL);
        barRow.setGravity(Gravity.CENTER);
        int[] colours = {Color.rgb(0x7C, 0x5C, 0xFF), Color.rgb(0x38, 0xBD, 0xF8),
                Color.rgb(0x34, 0xD3, 0x99), Color.rgb(0xFB, 0xBF, 0x24),
                Color.rgb(0xF4, 0x72, 0xB6), Color.rgb(0x38, 0xBD, 0xF8),
                Color.rgb(0x7C, 0x5C, 0xFF)};
        bars.clear();
        for (int colour : colours) {
            View bar = new View(context);
            bar.setBackground(rounded(colour, 0, dp(3)));
            LinearLayout.LayoutParams p =
                    new LinearLayout.LayoutParams(dp(6), dp(34));
            p.leftMargin = dp(3);
            p.rightMargin = dp(3);
            p.gravity = Gravity.CENTER_VERTICAL;
            bar.setScaleY(0.25f);
            barRow.addView(bar, p);
            bars.add(bar);
        }
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        livePanel.addView(barRow, barParams);

        liveState = new TextView(context);
        liveState.setTextColor(INK);
        liveState.setTextSize(17);
        liveState.setTypeface(Typeface.DEFAULT_BOLD);
        liveState.setGravity(Gravity.CENTER);
        livePanel.addView(liveState);

        userCaption = new TextView(context);
        userCaption.setTextColor(FAINT);
        userCaption.setTextSize(14);
        userCaption.setGravity(Gravity.CENTER);
        userCaption.setMaxLines(3);
        userCaption.setEllipsize(TextUtils.TruncateAt.END);
        userCaption.setPadding(dp(6), dp(8), dp(6), 0);
        livePanel.addView(userCaption);

        modelCaption = new TextView(context);
        modelCaption.setTextColor(INK);
        modelCaption.setTextSize(16);
        modelCaption.setGravity(Gravity.CENTER);
        modelCaption.setMaxLines(7);
        modelCaption.setEllipsize(TextUtils.TruncateAt.END);
        modelCaption.setPadding(dp(6), dp(6), dp(6), dp(10));
        livePanel.addView(modelCaption);

        doneButton = chip(context, "Done talking", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { doneTalking(); }
                });
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        doneParams.gravity = Gravity.CENTER_HORIZONTAL;
        doneParams.bottomMargin = dp(10);
        livePanel.addView(doneButton, doneParams);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        muteButton = chip(context, "Mute", false, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMute(); }
        });
        row.addView(muteButton);
        row.addView(gap(context));
        row.addView(chip(context, "Camera in app", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // Voice stays here; the camera is full live
                        // talk's, in the same chat when there is one.
                        if (chat != null && !chat.messages.isEmpty()) {
                            handOff("open-live", null, chat.id);
                        } else {
                            handOff("live", null, null);
                        }
                    }
                }));
        row.addView(gap(context));
        row.addView(chip(context, "End", false, new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        }));
        livePanel.addView(row);
        return livePanel;
    }

    private View gap(Context context) {
        View gap = new View(context);
        gap.setLayoutParams(new LinearLayout.LayoutParams(dp(8), dp(1)));
        return gap;
    }

    private View buildNotice(Context context) {
        notice = new LinearLayout(context);
        notice.setOrientation(LinearLayout.VERTICAL);
        notice.setPadding(dp(12), dp(8), dp(12), dp(10));
        notice.setBackground(rounded(CHIP, EDGE, dp(18)));
        notice.setVisibility(View.GONE);
        noticeText = new TextView(context);
        noticeText.setTextColor(INK);
        noticeText.setTextSize(14);
        notice.addView(noticeText);
        noticeButtons = new LinearLayout(context);
        noticeButtons.setOrientation(LinearLayout.VERTICAL);
        noticeButtons.setPadding(0, dp(10), 0, 0);
        notice.addView(noticeButtons);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(6);
        p.rightMargin = dp(6);
        p.bottomMargin = dp(8);
        notice.setLayoutParams(p);
        return notice;
    }

    private View buildInputRow(Context context) {
        inputRow = new LinearLayout(context);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView plus = new TextView(context);
        plus.setText("+");
        plus.setTextColor(INK);
        plus.setTextSize(26);
        plus.setGravity(Gravity.CENTER);
        plus.setContentDescription("Attach, new chat, circle, or web search on and off");
        plusButton = plus;
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (locked) return;
                actions.setVisibility(actions.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
        });
        inputRow.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));

        ImageView prism = new ImageView(context);
        prism.setImageResource(R.mipmap.ic_launcher_foreground);
        prism.setScaleType(ImageView.ScaleType.FIT_CENTER);
        inputRow.addView(prism, new LinearLayout.LayoutParams(dp(34), dp(34)));

        input = new EditText(context);
        input.setHint("Ask Prizora");
        input.setHintTextColor(FAINT);
        input.setTextColor(INK);
        input.setTextSize(17);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setPadding(dp(6), dp(8), dp(6), dp(8));
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setMaxLines(3);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND
                | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId,
                                          android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    ask();
                    return true;
                }
                return false;
            }
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { syncButtons(); }
        });
        inputRow.addView(input, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        micButton = circle(context, R.drawable.ic_assistant_mic, VIOLET,
                "Ask by voice", new View.OnClickListener() {
                    @Override public void onClick(View v) { micTapped(); }
                });
        inputRow.addView(micButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

        sendButton = circle(context, R.drawable.ic_assistant_send, VIOLET,
                "Send", new View.OnClickListener() {
                    @Override public void onClick(View v) { ask(); }
                });
        sendButton.setVisibility(View.GONE);
        inputRow.addView(sendButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView stop = new TextView(context);
        stop.setText("\u25a0");
        stop.setTextColor(Color.WHITE);
        stop.setTextSize(15);
        stop.setGravity(Gravity.CENTER);
        GradientDrawable stopBg = new GradientDrawable();
        stopBg.setShape(GradientDrawable.OVAL);
        stopBg.setColor(VIOLET);
        stop.setBackground(stopBg);
        stop.setContentDescription("Stop");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (turn != null && turn.client != null) {
                    turn.client.cancel();
                }
            }
        });
        stopButton = stop;
        stopButton.setVisibility(View.GONE);
        inputRow.addView(stopButton, new LinearLayout.LayoutParams(dp(48), dp(48)));


        ImageView live = new ImageView(context);
        live.setImageResource(R.drawable.ic_assistant_live);
        live.setPadding(dp(8), dp(8), dp(8), dp(8));
        live.setContentDescription("Live talk");
        liveButton = live;
        live.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startLive(); }
        });
        inputRow.addView(live, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return inputRow;
    }

    // ------------------------------------------------------------------
    // Placement: 0.8.1's ground, and a height that fits what is left

    /** Put the pill on the ground the insets describe. */
    private void placePill() {
        if (pill == null || root == null) {
            return;
        }
        int width = root.getWidth();
        if (width <= 0) {
            width = getContext().getResources()
                    .getDisplayMetrics().widthPixels;
        }
        int[] place = PillLayout.place(width, systemLeft, systemRight,
                systemBottom, keyboardBottom, dp(14), dp(14), dp(640));
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) pill.getLayoutParams();
        if (params == null) {
            return;
        }
        if (params.leftMargin != place[0] || params.rightMargin != place[1]
                || params.bottomMargin != place[2] || params.width != place[3]) {
            params.leftMargin = place[0];
            params.rightMargin = place[1];
            params.bottomMargin = place[2];
            params.width = place[3];
            pill.setLayoutParams(params);
        }
        // The dialog may use what is really left above the bars or
        // the keyboard, and no more: a capped sheet with a scrolling
        // conversation, never a reply disappearing under the status
        // bar or the input under the keyboard. The chrome around the
        // scroll (handle, spectrum, header, input, margins) is held
        // back first, and a tall keyboard simply gets a shorter
        // window onto the same chat.
        int height = root.getHeight();
        if (height <= 0) {
            height = getContext().getResources()
                    .getDisplayMetrics().heightPixels;
        }
        int available = height - place[2] - Math.max(0, systemTop) - dp(14);
        int cap = PillLayout.scrollCap(available, dp(176), dp(480), dp(96));
        if (scroll != null && scroll.maxHeight != cap) {
            scroll.maxHeight = cap;
            scroll.requestLayout();
        }
        if (switchScroll != null && switchScroll.maxHeight != cap) {
            switchScroll.maxHeight = cap;
            switchScroll.requestLayout();
        }
        if (liveScroll != null) {
            // Live has no input row, but landscape is short: the
            // panel scrolls rather than losing End off the top.
            int liveCap = PillLayout.scrollCap(
                    available, dp(92), Integer.MAX_VALUE, dp(160));
            if (liveScroll.maxHeight != liveCap) {
                liveScroll.maxHeight = liveCap;
                liveScroll.requestLayout();
            }
        }
    }

    private int navigationBarHeight() {
        try {
            int id = getContext().getResources().getIdentifier(
                    "navigation_bar_height", "dimen", "android");
            return id > 0 ? getContext().getResources()
                    .getDimensionPixelSize(id) : dp(48);
        } catch (Exception e) {
            return dp(48);
        }
    }

    private void watchInsets() {
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsets onApplyWindowInsets(View v,
                                                            WindowInsets insets) {
                        readInsets(insets);
                        placePill();
                        return insets;
                    }
                });
        if (Build.VERSION.SDK_INT >= 30) {
            // The keyboard arrives as an animation, not a jump:
            // follow it frame by frame so the pill rides up on
            // top of it the way the phone's own assistant does.
            root.setWindowInsetsAnimationCallback(
                    new WindowInsetsAnimation.Callback(
                            WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
                        @Override
                        public WindowInsets onProgress(WindowInsets insets,
                                List<WindowInsetsAnimation> running) {
                            readInsets(insets);
                            placePill();
                            return insets;
                        }
                    });
        }
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) {
                    placePill();
                }
            }
        });
    }

    private void readInsets(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            // Fully qualified: this session class has an Insets of its own.
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            systemLeft = bars.left;
            systemRight = bars.right;
            systemTop = bars.top;
            systemBottom = bars.bottom;
            keyboardBottom = keyboard.bottom;
        } else {
            systemLeft = insets.getSystemWindowInsetLeft();
            systemRight = insets.getSystemWindowInsetRight();
            systemTop = insets.getSystemWindowInsetTop();
            systemBottom = PillLayout.legacySystemBottom(
                    insets.getSystemWindowInsetBottom(),
                    navigationBarHeight());
            keyboardBottom = 0;
        }
    }

    @Override
    public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (root != null) {
            root.requestApplyInsets();
            placePill();
        }
    }

    @Override
    public void onPrepareShow(Bundle args, int showFlags) {
        super.onPrepareShow(args, showFlags);
        // Cold start, dark screen included: the window is wanted,
        // and the screen is to stay awake for it. Nothing heavy
        // happens here -- the setup is read on a thread after the
        // pill is already up, so a first press never waits on files.
        setUiEnabled(true);
        lastShowFlags = showFlags;
        // Not discarded here (0.10.1): a phone may deliver the
        // screenshot before this, and throwing it away as it arrived
        // is the lock-screen bug all over again. Stale ones go in
        // onShow, by age.
        updateShowContext();
        /* Screen snapshot (0.99.68): note the words under the
           pill now, before its window takes focus and the
           active window becomes Prizora itself. Only with
           Screen access on and granted, never over the lock
           screen, kept in memory only, dropped on hide, and
           shared only if a screen question is asked. This is
           the fallback for phones that will not list the
           windows under the pill. */
        try {
            KeyguardManager kg = (KeyguardManager) getContext()
                    .getSystemService(Context.KEYGUARD_SERVICE);
            if (kg == null || !kg.isKeyguardLocked()) {
                PhoneAccess.captureScreenSnapshot(getContext());
            } else {
                PhoneAccess.clearScreenSnapshot();
            }
        } catch (Exception ignored) {
            PhoneAccess.clearScreenSnapshot();
        }
        try {
            setKeepAwake(true);
        } catch (Exception ignored) { }
    }

    /** A re-show is a new invocation, whatever the last one left
     *  running (audit 0.99.13, the stale-pill lead): the microphone,
     *  the voice, a streaming turn, a circled crop and its thumbnail,
     *  a half-drawn loop and a voice-server fallback all belong to
     *  the invocation that made them. resetDialog alone left every
     *  one of those live in the fresh pill -- a recognizer still
     *  listening, speech still playing, an old crop still attached
     *  to the next question, and the old chat marked active for
     *  ever so the app never adopted it. The screenshot Android
     *  just delivered for THIS invocation is not touched here;
     *  onShow judges it by age below. */
    private void endPreviousInvocation() {
        stopListening(true);
        stopTts();
        if (turn != null) {
            turn.uiLive = false;
            if (turn.client != null) {
                turn.client.cancel();
            }
            turn = null;   // finishTurn marks its chat done
        } else if (chat != null) {
            AssistantStore.markDone(chat.id);
        }
        clearPendingCrop();
        clearChosenCrop();
        if (cropRow != null) {
            cropRow.setVisibility(View.GONE);
        }
        if (cropThumb != null) {
            cropThumb.setImageBitmap(null);
        }
        if (circlePreview != null) {
            circlePreview.setImageBitmap(null);
        }
        gesturePoints.clear();
        gestureDrawing = false;
        gestureRefused = false;
        voiceFallback = false;
        voiceNote = "";
        awaitingAnswer = false;
        whenConfig.clear();
        if (ttsFailed) {
            /* A voice engine that failed once is retried next
               invocation, not written off for the session's life. */
            if (tts != null) {
                try { tts.shutdown(); } catch (Exception ignored) { }
                tts = null;
            }
            ttsReady = false;
            ttsFailed = false;
        }
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        boolean wasShown = shown;
        endPreviousInvocation();
        invocation++;
        shown = true;
        autoCaptureTried = false;
        circleDismissed = false;
        webSearch = false;  // until the config lands; Settings then governs
        webSearchOverride = null;
        syncWebButton();
        // Fresh, every time (0.10.3): no layer, loop or crop from a
        // previous invocation, and the pill is the thing that rises.
        // Circle on open may freeze the screen a moment later, but
        // only with this invocation's picture.
        resetCircleLayer();
        KeyguardManager keyguard = (KeyguardManager)
                getContext().getSystemService(Context.KEYGUARD_SERVICE);
        locked = keyguard == null || keyguard.isKeyguardLocked();
        if (locked || (screenShot != null
                && SystemClock.elapsedRealtime() - screenShotAt
                        > (wasShown ? 3000 : 60000))) {
            // Shown again without ever being hidden: a picture more
            // than a moment old is the previous invocation's. One
            // delivered just before this show is this one's, and a
            // late one replaces everything when it lands.
            discardScreenshot();
        }
        if (!locked && screenShot == null) {
            Bitmap captured = ScreenCapture.takeFresh();
            if (captured != null
                    && ScreenConsent.circleToAsk(getContext())) {
                screenShot = captured;
                screenShotAt = SystemClock.elapsedRealtime();
            } else if (captured != null) {
                captured.recycle();
            }
        }
        try {
            Window window = getWindow() == null ? null : getWindow().getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
                window.setGravity(Gravity.BOTTOM);
                // A first press from a dark screen: wake for this
                // window and let it be the locked pill over the lock
                // screen, rather than a session shown to nobody
                // behind it. Locked still means locked below.
                window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (Build.VERSION.SDK_INT >= 30) {
                    // The whole screen, insets ours to honour: the
                    // pill is placed above the bars and rides the
                    // keyboard itself, so Android must not also
                    // resize the window underneath it.
                    window.setDecorFitsSystemWindows(false);
                    window.setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
                } else {
                    window.setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
                }
            }
        } catch (Exception ignored) {
            // The pill still shows in the window Android gave it.
        }
        // Every invocation starts clean: a conversation from an hour
        // ago in another app is in Prizora's drawer, not here, and
        // the setup is read fresh in case it changed.
        resetDialog();
        if (input != null) {
            input.setText("");
            input.setEnabled(!locked);
            input.setHint(locked ? "Unlock to ask Prizora" : "Ask Prizora");
            input.clearFocus();
        }
        if (actions != null) {
            actions.setVisibility(View.GONE);
        }
        syncButtons();
        keyboardBottom = 0;
        placePill();
        if (root != null) {
            root.requestApplyInsets();
        }
        if (!locked) {
            loadConfig();
        }
        if (pill != null) {
            pill.setAlpha(0f);
            pill.setTranslationY(dp(36));
            // Rise a frame later, once fresh insets have had their
            // chance to land, so the pill arrives at its real
            // place instead of rising and then jumping to it.
            final int mine = invocation;
            final boolean[] risen = {false};
            Runnable rise = new Runnable() {
                @Override public void run() {
                    if (risen[0] || mine != invocation || !shown) {
                        return;
                    }
                    risen[0] = true;
                    placePill();
                    pill.animate().alpha(1f).translationY(0f)
                            .setDuration(220).start();
                }
            };
            pill.post(rise);
            // And a plain timer behind it (0.9.0). A screen that has
            // only just woken, a window not attached yet, insets
            // that never come: any of those can leave a posted frame
            // waiting with the pill at alpha zero, which is an
            // assistant that did not appear. Four hundred
            // milliseconds is longer than a frame and shorter than
            // a person pressing again.
            ui.postDelayed(rise, 400);
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (mine == invocation && shown && pill.getAlpha() < 1f) {
                        pill.animate().cancel();
                        pill.setAlpha(1f);
                        pill.setTranslationY(0f);
                        placePill();
                    }
                }
            }, 900);
        }
        if (locked) {
            watchUnlock(invocation);
        }
        if (!locked && screenShot != null && !ScreenCapture.wantCircle) {
            maybeAutoCircle();
        }
        if (!locked && ScreenCapture.wantCircle && screenShot != null) {
            ScreenCapture.cancelRequest();
            final int mine = invocation;
            ui.post(new Runnable() {
                @Override public void run() {
                    if (shown && mine == invocation && !circleDismissed
                            && screenShot != null) {
                        enterCircle();
                    }
                }
            });
        }
    }

    /** The capture service has a frame: come back up and circle it. */
    void captureReady() {
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    show(null, 0);
                } catch (Exception ignored) {
                    // The frame waits a minute; the next invocation
                    // picks it up rather than losing it.
                }
            }
        });
    }

    private String circleDiagnostics() {
        int user = 0;
        try {
            user = getUserDisabledShowContext();
        } catch (Exception ignored) { }
        return "What Android delivered: screenshot " + screenshotDelivered
                + "; screen data "
                + ((user & SHOW_WITH_SCREENSHOT) != 0
                        ? "blocked in Android settings" : "not blocked by you")
                + "; invocation flags " + lastShowFlags + ".";
    }

    /**
     * Locked is a state, not a dead end: unlock with the pill up
     * and it simply becomes the pill. The setup is read only then.
     */
    private void watchUnlock(final int mine) {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (mine != invocation || !shown || !locked) {
                    return;
                }
                if (isLockedNow()) {
                    watchUnlock(mine);
                    return;
                }
                locked = false;
                if (input != null) {
                    input.setEnabled(true);
                    input.setHint("Ask Prizora");
                }
                syncButtons();
                placePill();
                if (root != null) {
                    root.requestApplyInsets();
                }
                loadConfig();
            }
        }, 500);
    }

    @Override
    public void onHide() {
        shown = false;
        PhoneAccess.clearScreenSnapshot();
        try {
            setKeepAwake(false);
        } catch (Exception ignored) { }
        // Every exit stops the microphone, the voice and the
        // request. A reply cut off this way is saved as the reply
        // so far when its thread settles, a moment later; typed
        // words do not linger in a session Android may keep around.
        stopListening(true);
        stopTts();
        clearCircle();
        /* Nothing queued for the setup may start a turn after the
           window went away (audit 0.99.13): the config landing
           later used to answer -- and speak -- while hidden. */
        awaitingAnswer = false;
        whenConfig.clear();
        if (turn != null) {
            turn.uiLive = false;
            if (turn.client != null) {
                turn.client.cancel();
            }
            turn = null;
        } else if (chat != null) {
            AssistantStore.markDone(chat.id);
        }
        if (input != null) {
            input.setText("");
        }
        /* Memory (0.99.64): Android keeps this session alive
           between invocations, and the whole chat + every message
           view + config used to sit in RAM while hidden. The chat
           is saved; the next show starts fresh anyway. A settling
           turn holds its own chat reference and saves from there. */
        clearMessageViews();
        holders.clear();
        chat = null;
        config = null;
        super.onHide();
    }

    @Override
    public void onDestroy() {
        shown = false;
        awaitingAnswer = false;
        whenConfig.clear();
        /* Nothing queued may outlive the session (batch 21):
           the unlock watcher, waiting ticker, TTS watchdog and
           rise timers all capture this session and would keep
           it -- views, bitmaps and all -- in the main queue
           until each next fired and noticed. */
        ui.removeCallbacksAndMessages(null);
        if (turn != null) {
            turn.uiLive = false;
            if (turn.client != null) {
                turn.client.cancel();
            }
            turn = null;
        }
        clearCircle();
        if (screenOff != null) {
            try {
                getContext().unregisterReceiver(screenOff);
            } catch (Exception ignored) { }
            screenOff = null;
        }
        stopListening(true);
        stopTts();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) { }
            tts = null;
        }
        super.onDestroy();
    }

    @Override
    public void onLockscreenShown() {
        // The first-press bug, in one callback. Pressing for the
        // assistant with the screen off wakes the phone, so the
        // lock screen being shown is part of that very invocation
        // -- and hiding here put the pill away as it arrived,
        // while a second press, with the lock screen already up,
        // got no such callback and worked. A fresh pill therefore
        // stays, locked. A conversation is different: a chat, a
        // reply or a microphone never survives into the lock
        // screen, whatever order the phone reports things in.
        if (mode != MODE_PILL || chat != null || turn != null || listening
                || circleVisible()) {
            // A frozen screen is screen content, like a chat: it
            // never survives into the lock screen, and neither does
            // the session that was showing it (0.10.3).
            ScreenCapture.cancelRequest();
            ScreenCapture.discard();
            clearCircle();
            hide();
            return;
        }
        locked = true;
        clearCircle();   // no waiting picture behind the lock either
        stopListening(true);
        stopTts();
        if (input != null) {
            input.setText("");
            input.setEnabled(false);
            input.setHint("Unlock to ask Prizora");
            input.clearFocus();
        }
        syncButtons();
        placePill();
        if (pill != null && shown) {
            pill.setVisibility(View.VISIBLE);
        }
        watchUnlock(invocation);
    }

    /* Drop message views and recycle crop thumbnails (0.99.64):
       removeAllViews alone left native bitmap memory to GC lag. */
    private void clearMessageViews() {
        if (messagesLayout == null) {
            return;
        }
        recycleBitmaps(messagesLayout);
        messagesLayout.removeAllViews();
    }

    private void recycleBitmaps(View view) {
        if (view instanceof android.widget.ImageView) {
            android.widget.ImageView image =
                    (android.widget.ImageView) view;
            android.graphics.drawable.Drawable d = image.getDrawable();
            image.setImageBitmap(null);
            if (d instanceof android.graphics.drawable.BitmapDrawable) {
                Bitmap bmp = ((android.graphics.drawable.BitmapDrawable) d)
                        .getBitmap();
                if (bmp != null && !bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                recycleBitmaps(group.getChildAt(i));
            }
        }
    }

    private void resetDialog() {
        mode = MODE_PILL;
        switchOpen = false;
        chat = null;
        config = null;
        configLoading = false;
        configGeneration++;
        whenConfig.clear();
        awaitingAnswer = false;
        holders.clear();
        livePhase = LIVE_WAITING;
        liveFaults = 0;
        liveNote = "";
        partial = "";
        pinnedToBottom = true;
        clearMessageViews();
        if (userCaption != null) {
            userCaption.setText("");
            modelCaption.setText("");
        }
        hideNotice();
        renderMode(false);
        updateModelChip();
    }

    private void freshChat() {
        if (locked || turn != null) {
            return;
        }
        if (chat != null) {
            AssistantStore.markDone(chat.id);
        }
        stopListening(true);
        stopTts();
        chat = null;
        clearPendingCrop();
        syncCropRow();
        webSearchOverride = null;
        syncWebButton();
        awaitingAnswer = false;
        // Round 14: queued config callbacks belonged to the old
        // chat's question; left queued, one could answer the new
        // chat from the old setup. Same reset as resetDialog.
        whenConfig.clear();
        configLoading = false;
        configGeneration++;
        holders.clear();
        clearMessageViews();
        mode = MODE_PILL;
        switchOpen = false;
        actions.setVisibility(View.GONE);
        hideNotice();
        input.setText("");
        input.setHint("Ask Prizora");
        renderMode(true);
        input.requestFocus();
        showKeyboard();
    }

    // ------------------------------------------------------------------
    // Showing the right shape

    private void renderMode(boolean animate) {
        if (animate && root != null) {
            AutoTransition transition = new AutoTransition();
            transition.setDuration(220);
            TransitionManager.beginDelayedTransition(root, transition);
        }
        boolean expanded = mode != MODE_PILL;
        header.setVisibility(expanded ? View.VISIBLE : View.GONE);
        switchScroll.setVisibility(expanded && switchOpen
                ? View.VISIBLE : View.GONE);
        scroll.setVisibility(mode == MODE_CHAT && !switchOpen
                ? View.VISIBLE : View.GONE);
        liveScroll.setVisibility(mode == MODE_LIVE && !switchOpen
                ? View.VISIBLE : View.GONE);
        inputRow.setVisibility(mode == MODE_LIVE ? View.GONE : View.VISIBLE);
        if (mode == MODE_LIVE) {
            actions.setVisibility(View.GONE);
        }
        if (mode == MODE_CHAT) {
            input.setHint("Reply to Prizora");
        }
        placePill();
        syncButtons();
    }

    private void syncButtons() {
        if (micButton == null) {
            return;
        }
        boolean typed = (input != null
                && String.valueOf(input.getText()).trim().length() > 0)
                || pendingCropUrl != null;
        boolean streaming = turn != null;
        stopButton.setVisibility(streaming && mode != MODE_LIVE
                ? View.VISIBLE : View.GONE);
        micButton.setVisibility(!streaming && !typed
                ? View.VISIBLE : View.GONE);
        sendButton.setVisibility(!streaming && typed
                ? View.VISIBLE : View.GONE);
        float alpha = locked ? 0.35f : 1f;
        micButton.setAlpha(alpha);
        liveButton.setAlpha(streaming ? 0.35f : alpha);
        plusButton.setAlpha(alpha);
        if (circleButton != null) {
            circleButton.setAlpha(streaming ? 0.35f : alpha);
        }
        if (webButton != null) {
            webButton.setAlpha(streaming ? 0.35f : alpha);
        }
    }

    /** Settings by default, the + row switch when tapped. */
    private boolean effectiveWebSearch() {
        if (webSearchOverride != null) {
            return webSearchOverride.booleanValue();
        }
        return config != null && config.webSearch;
    }

    private void syncWebButton() {
        if (webButton == null) {
            return;
        }
        boolean on = effectiveWebSearch();
        webButton.setText(on ? "Web search: On" : "Web search: Off");
        webButton.setTextColor(on ? Color.WHITE : INK);
        webButton.setBackground(rounded(on ? VIOLET : CHIP,
                on ? 0 : EDGE, dp(20)));
    }

    private void showNotice(String text, String[] labels,
                            View.OnClickListener[] taps) {
        noticeText.setText(text);
        noticeButtons.removeAllViews();
        if (labels != null) {
            for (int i = 0; i < labels.length; i++) {
                if (i > 0) {
                    noticeButtons.addView(gap(getContext()));
                }
                TextView button = chip(getContext(), labels[i], i == 0, taps[i]);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                bp.topMargin = i == 0 ? 0 : dp(8);
                noticeButtons.addView(button, bp);
            }
        }
        noticeButtons.setVisibility(labels != null && labels.length > 0
                ? View.VISIBLE : View.GONE);
        notice.setVisibility(View.VISIBLE);
    }

    private void hideNotice() {
        if (notice != null) {
            notice.setVisibility(View.GONE);
        }
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && input != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
            if (input != null) {
                input.clearFocus();
            }
        } catch (Exception ignored) { }
    }

    private void showKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && input != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------
    // The setup and the chat

    private void loadConfig() {
        loadConfig(false);
    }

    private void loadConfig(boolean force) {
        if (!force && (config != null || configLoading)) {
            return;
        }
        if (force) {
            // Round 12: per-turn reload. Config used to load once
            // per invocation, so a search service, key, toggle or
            // connection changed in the app between pill turns
            // (or after freshChat) was ignored until the dialog
            // was dismissed and re-summoned -- the old key kept
            // being sent. Every turn re-reads; the generation
            // guard drops a slower earlier load.
            config = null;
        }
        configLoading = true;
        final int mine = invocation;
        final int generation = ++configGeneration;
        new Thread(new Runnable() {
            @Override public void run() {
                AssistantCore.Config loaded;
                try {
                    loaded = store.load();
                } catch (Throwable e) {
                    loaded = new AssistantCore.Config();
                    loaded.problem = "Prizora's storage could not be "
                            + "read from here, so the dialog does not "
                            + "know your connections. Nothing was "
                            + "changed \u2014 open Prizora, where the "
                            + "recovery tools are.";
                }
                final AssistantCore.Config ready = loaded;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (mine != invocation
                                || generation != configGeneration) {
                            return; // a later load reads its own
                        }
                        config = ready;
                        configLoading = false;
                        syncWebButton();
                        if (chat != null) {
                            applySelection();
                        }
                        updateModelChip();
                        List<Runnable> waiting =
                                new ArrayList<Runnable>(whenConfig);
                        whenConfig.clear();
                        for (Runnable r : waiting) {
                            r.run();
                        }
                    }
                });
            }
        }, "prizora-assistant-load").start();
    }

    private void withConfig(Runnable r) {
        if (config != null) {
            r.run();
            return;
        }
        whenConfig.add(r);
        loadConfig();
    }

    /** A turn always answers from the setup as it is now. */
    private void withFreshConfig(Runnable r) {
        whenConfig.add(r);
        loadConfig(true);
    }

    private AssistantCore.Chat ensureChat() {
        if (chat == null) {
            chat = new AssistantCore.Chat();
            chat.id = AssistantStore.newChatId();
            chat.created = System.currentTimeMillis();
            chat.updated = chat.created;
            AssistantStore.markActive(chat.id);
            applySelection();
        }
        return chat;
    }

    private void applySelection() {
        if (chat == null || config == null || chat.connId != null) {
            return;
        }
        String[] selection = config.initialSelection();
        chat.connId = selection[0];
        chat.model = selection[1];
    }

    private void updateModelChip() {
        if (modelChip == null) {
            return;
        }
        if (chat == null || config == null || chat.model == null) {
            modelChip.setText(config != null && chat != null
                    && chat.connId != null ? "Choose a model  \u25be" : "Prizora");
            return;
        }
        AssistantCore.Connection conn = config.connection(chat.connId);
        String label = AssistantCore.modelDisplayName(conn, chat.model);
        modelChip.setText(label + "  \u25be");
        modelChip.setContentDescription("Model " + label
                + (conn == null ? "" : " on " + conn.name) + ". Tap to switch.");
    }

    private void saveChat() {
        if (chat != null && !chat.messages.isEmpty()) {
            store.save(chat);
        }
    }

    // ------------------------------------------------------------------
    // Asking

    private void ask() {
        if (locked || input == null || turn != null || awaitingAnswer) {
            return;
        }
        String text = AssistantHandoff.capText(String.valueOf(input.getText()));
        if (text.length() == 0 && pendingCropUrl != null) {
            text = CircleCore.DEFAULT_QUESTION;
        }
        if (text.length() == 0) {
            return;
        }
        stopListening(true);
        input.setText("");
        submit(text, false);
    }

    /** A question in the dialog, typed or spoken into the mic. */
    private void submit(String text, final boolean voice) {
        if (locked || turn != null || awaitingAnswer) {
            return;
        }
        boolean wasPill = mode == MODE_PILL;
        mode = MODE_CHAT;
        switchOpen = false;
        actions.setVisibility(View.GONE);
        hideNotice();
        ensureChat();
        addUserMessage(text, true);
        awaitingAnswer = true;
        pinnedToBottom = true;
        renderMode(wasPill);
        // The answer gets the room the keyboard was using; tapping
        // the reply box brings it back above the same dialog.
        hideKeyboard();
        scrollToBottom();
        saveChat();
        if (config == null) {
            showNotice("Thinking\u2026", null, null);
        }
        withFreshConfig(new Runnable() {
            @Override public void run() {
                if (shown && awaitingAnswer && mode == MODE_CHAT) {
                    answerIfReady(voice, false);
                }
            }
        });
    }

    private void addUserMessage(String text, boolean consumeCrop) {
        AssistantCore.Message msg = new AssistantCore.Message("user", text);
        if (consumeCrop && pendingCropUrl != null) {
            msg.image = pendingCropUrl;
            pendingCropUrl = null;
            clearPendingCropBitmap();
            syncCropRow();
        }
        chat.messages.add(msg);
        if (chat.messages.size() == 1 || "New chat".equals(chat.title)) {
            chat.title = AssistantCore.titleFrom(text);
        }
        chat.updated = System.currentTimeMillis();
        if (mode == MODE_CHAT) {
            messagesLayout.addView(messageView(msg));
            refreshActionCards();
        }
    }

    /**
     * A model to answer with, or a plain notice with the way out.
     * The question is already saved either way, so setup opens the
     * same chat and nothing typed is ever thrown away.
     */
    private boolean answerIfReady(boolean voice, boolean live) {
        /* One question, one turn (audit 0.99.13): two queued
           setup callbacks -- a second send, or fresh chat and
           send again, while the setup loaded -- each used to
           start a reply to the same question. */
        if (turn != null || !awaitingAnswer || !shown || locked) {
            return false;
        }
        applySelection();
        updateModelChip();
        if (config.problem != null) {
            awaitingAnswer = false;
            setupNotice(config.problem, "Open Prizora");
            return false;
        }
        AssistantCore.Connection conn = config.connection(chat.connId);
        if (conn == null) {
            awaitingAnswer = false;
            setupNotice("No connection is set up yet, so there is no model "
                    + "to answer. Your question is kept in this chat \u2014 set "
                    + "one up in Prizora and it is right there.", "Open setup");
            return false;
        }
        if (conn.keyLocked) {
            awaitingAnswer = false;
            setupNotice("This connection's saved key could not be "
                    + "unlocked on this phone, so Prizora will not send "
                    + "anything with it. Nothing was deleted \u2014 open "
                    + "Prizora and paste the key again to replace it. "
                    + "Your question is kept in this chat.", "Open Prizora");
            return false;
        }
        if (chat.model == null) {
            final List<AssistantCore.Choice> choices =
                    AssistantCore.modelChoices(config, chat);
            if (!choices.isEmpty()) {
                showNotice("Choose a model for this chat first. Your question "
                        + "is kept either way.",
                        new String[]{"Pick a model", "Choose in Prizora"},
                        new View.OnClickListener[]{
                                new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        hideNotice();
                                        openSwitch();
                                    }
                                },
                                new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        handOff("setup", null, chat.id);
                                    }
                                }});
            } else {
                awaitingAnswer = false;
                setupNotice("This connection has no model chosen yet. Fetch or "
                        + "name one in Prizora \u2014 your question is kept in "
                        + "this chat.", "Choose in Prizora");
            }
            return false;
        }
        runTurn(conn, voice, live);
        return true;
    }

    private void setupNotice(String text, String label) {
        if (mode == MODE_LIVE) {
            livePhase = LIVE_WAITING;
            liveNote = text;
            renderLive();
        }
        showNotice(text, new String[]{label},
                new View.OnClickListener[]{new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        handOff("setup", null, chat == null ? null : chat.id);
                    }
                }});
    }

    private void runTurn(final AssistantCore.Connection conn,
                         boolean voice, boolean live) {
        awaitingAnswer = false;
        switchOpen = false;
        hideNotice();
        renderMode(false);
        final Turn t = new Turn();
        t.chat = chat;
        t.voice = voice;
        t.live = live;
        t.startedAt = SystemClock.elapsedRealtime();
        t.lastSaveAt = t.startedAt;
        t.msg = new AssistantCore.Message("assistant", "");
        t.msg.model = chat.model;
        t.msg.pending = true;
        webSearch = effectiveWebSearch();
        t.msg.searching = false;  // until a search really runs
        chat.search = webSearch;
        final boolean search = webSearch;
        t.speech = new AssistantCore.SpeechStreamer();
        t.client = new AssistantModelClient();
        final AssistantStore storeForCount = store;
        t.client.tavilyCounter =
                new AssistantModelClient.TavilyCounter() {
            @Override public void count(String key) {
                if (storeForCount != null) {
                    storeForCount.noteTavilyPending(key);
                }
            }
        };
        // Round 10: extra searches re-read the search setup, so
        // a service changed in the app mid-reply is refused.
        t.client.searchConfigSupplier =
                new AssistantModelClient.SearchConfigSupplier() {
            @Override public AssistantCore.Config currentSearchConfig() {
                return storeForCount == null ? null
                        : storeForCount.load();
            }
        };
        AssistantCore.Message cropTurn = chat.lastUser();
        if (cropTurn != null && cropTurn.image != null
                && !cropTurn.imageOmitted) {
            cropTurn.imageSentTo = chat.connId + "|" + chat.model;
        }
        chat.messages.add(t.msg);
        turn = t;
        if (mode == MODE_CHAT) {
            messagesLayout.addView(messageView(t.msg));
            pinnedToBottom = true;
            scrollToBottom();
        }
        if (live) {
            livePhase = LIVE_THINKING;
            liveNote = "";
            modelCaption.setText("");
            renderLive();
        }
        saveChat();
        syncButtons();
        startWaitingTicker(t);
        final AssistantCore.Config used = config;
        new Thread(new Runnable() {
            @Override public void run() {
                // Phone data (0.11.14): only kinds the question is
                // about, switched on in Settings -> Permissions,
                // and granted -- re-checked in PhoneAccess.
                String phoneContext = "";
                try {
                    AssistantCore.Message last = t.chat.lastUser();
                    java.util.List<String[]> items =
                            PhoneAccess.contextItems(getContext(),
                                    last == null ? "" : last.content,
                                    true);
                    phoneContext = PhoneAccessCore.contextText(items);
                    if (!items.isEmpty()) {
                        StringBuilder shared = new StringBuilder(
                                "Shared with the model: ");
                        for (int i = 0; i < items.size(); i++) {
                            if (i > 0) shared.append(", ");
                            shared.append(PhoneAccessCore.label(
                                    items.get(i)[0]));
                        }
                        appendNote(t.msg, shared.toString());
                    }
                } catch (Exception ignored) { }
                final AssistantModelClient.Result result = t.client.send(
                        used, conn, t.chat, t.msg, t.voice, search,
                        phoneContext,
                        new AssistantModelClient.Listener() {
                            @Override public void onDelta() { deltaArrived(t); }
                        });
                ui.post(new Runnable() {
                    @Override public void run() { finishTurn(t, result); }
                });
            }
        }, "prizora-assistant-reply").start();
    }

    private void startWaitingTicker(final Turn t) {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (turn != t || !t.uiLive) {
                    return;
                }
                if (t.msg.content.length() == 0) {
                    String hint = AssistantCore.waitingHint(
                            SystemClock.elapsedRealtime() - t.startedAt,
                            config != null && AssistantCore.isLocal(
                                    AssistantCore.detectProvider(
                                            config.connection(t.chat.connId),
                                            t.chat.model)));
                    Holder holder = holders.get(t.msg);
                    if (holder != null && hint.length() > 0) {
                        holder.status.setText(hint);
                    }
                    if (t.live && hint.length() > 0) {
                        liveNote = hint;
                        renderLive();
                    }
                }
                startWaitingTicker(t);
            }
        }, 1000);
    }

    private void deltaArrived(final Turn t) {
        if (t.deltaQueued) {
            return;
        }
        t.deltaQueued = true;
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                t.deltaQueued = false;
                if (!t.uiLive || turn != t || !shown) {
                    return;
                }
                if (SystemClock.elapsedRealtime() - t.lastSaveAt > 1500) {
                    t.lastSaveAt = SystemClock.elapsedRealtime();
                    store.save(t.chat); // mid-reply, like the app
                }
                if (t.live) {
                    String content = t.msg.content;
                    if (!t.interrupt) {
                        for (String clause
                                : t.speech.update(content, false)) {
                            speakClause(clause);
                        }
                    }
                    if (content.length() > 0) {
                        liveNote = voiceNote;
                        livePhase = utterancesOut > 0 || !pendingClauses.isEmpty()
                                ? LIVE_SPEAKING : LIVE_THINKING;
                        modelCaption.setText(tail(
                                AssistantCore.stripForSpeech(content), 700));
                        renderLive();
                    }
                } else {
                    updateMessage(t.msg);
                    if (pinnedToBottom) {
                        scrollToBottom();
                    }
                }
            }
        }, 80);
    }

    private static String tail(String s, int max) {
        return s.length() <= max ? s : "\u2026" + s.substring(s.length() - max);
    }

    /** Notes accumulate (audit 0.99.16): the shared-data note
     *  must survive a stop, a result note and a failed card. */
    private static void appendNote(AssistantCore.Message msg,
                                   String text) {
        if (msg == null || text == null || text.length() == 0) {
            return;
        }
        if (msg.note == null || msg.note.length() == 0) {
            msg.note = text;
        } else if (!msg.note.contains(text)) {
            msg.note = msg.note + " " + text;
        }
    }

    private void finishTurn(final Turn t, AssistantModelClient.Result result) {
        t.msg.pending = false;
        t.msg.searching = false;
        if (result.cancelled) {
            t.msg.interrupted = true;
            appendNote(t.msg, t.msg.content.length() > 0
                    ? "Stopped \u2014 this is the reply so far."
                    : "Stopped before the reply started.");
        }
        if (result.error != null) {
            t.msg.error = result.error;
        }
        appendNote(t.msg, result.note);
        t.chat.updated = System.currentTimeMillis();
        store.save(t.chat);
        boolean wasCurrent = turn == t;
        if (wasCurrent) {
            turn = null;
        }
        if (!t.uiLive || !wasCurrent) {
            // The window went away mid-reply: the chat is saved and
            // no longer owned here, so the app can adopt it.
            AssistantStore.markDone(t.chat.id);
            return;
        }
        syncButtons();
        if (t.handoffKind != null) {
            String kind = t.handoffKind;
            t.handoffKind = null;
            doHandOff(kind, null, t.chat.id);
            return;
        }
        if (t.live) {
            finishLiveTurn(t, result);
            return;
        }
        updateMessage(t.msg);
        if (pinnedToBottom) {
            scrollToBottom();
        }
    }

    // ------------------------------------------------------------------
    // Messages on screen

    private View messageView(final AssistantCore.Message msg) {
        Context context = getContext();
        Holder holder = new Holder();
        holders.put(msg, holder);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        holder.container = box;
        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        boxParams.topMargin = dp(6);
        boxParams.bottomMargin = dp(6);
        box.setLayoutParams(boxParams);

        if ("user".equals(msg.role)) {
            TextView body = new TextView(context);
            body.setText(msg.content);
            body.setTextColor(INK);
            body.setTextSize(16);
            body.setTextIsSelectable(true);
            body.setPadding(dp(14), dp(10), dp(14), dp(10));
            body.setBackground(rounded(USER, 0, dp(20)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            p.gravity = Gravity.END;
            p.leftMargin = dp(44);
            if (msg.image != null) {
                ImageView photo = new ImageView(context);
                Bitmap bmp = decodeDataUrl(msg.image);
                if (bmp != null) {
                    photo.setImageBitmap(bmp);
                }
                photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                photo.setContentDescription("The part of the screen you circled");
                photo.setBackground(rounded(CHIP, EDGE, dp(16)));
                LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                        dp(190), dp(140));
                pp.gravity = Gravity.END;
                pp.bottomMargin = dp(6);
                box.addView(photo, pp);
            }
            box.addView(body, p);
            holder.body = body;
            return box;
        }

        holder.who = new TextView(context);
        holder.who.setTextColor(FAINT);
        holder.who.setTextSize(12);
        holder.who.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(holder.who);

        holder.status = new TextView(context);
        holder.status.setTextColor(FAINT);
        holder.status.setTextSize(14);
        holder.status.setPadding(0, dp(4), 0, dp(4));
        box.addView(holder.status);

        holder.body = new TextView(context);
        holder.body.setTextColor(INK);
        holder.body.setTextSize(16);
        holder.body.setLineSpacing(0, 1.12f);
        holder.body.setTextIsSelectable(true);
        holder.body.setMovementMethod(LinkMovementMethod.getInstance());
        holder.body.setLinkTextColor(Color.rgb(0x8E, 0xD8, 0xFF));
        holder.body.setPadding(0, dp(3), 0, 0);
        box.addView(holder.body);

        holder.sources = new TextView(context);
        holder.sources.setTextColor(FAINT);
        holder.sources.setTextSize(13);
        holder.sources.setPadding(dp(12), dp(8), dp(12), dp(8));
        holder.sources.setBackground(rounded(CHIP, EDGE, dp(16)));
        holder.sources.setMovementMethod(LinkMovementMethod.getInstance());
        holder.sources.setLinkTextColor(Color.rgb(0x8E, 0xD8, 0xFF));
        holder.sources.setVisibility(View.GONE);
        final Holder mine = holder;
        holder.sources.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mine.sourcesOpen = !mine.sourcesOpen;
                updateMessage(msg);
            }
        });
        LinearLayout.LayoutParams srcParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        srcParams.topMargin = dp(8);
        box.addView(holder.sources, srcParams);

        holder.appActions = new LinearLayout(context);
        holder.appActions.setOrientation(LinearLayout.VERTICAL);
        box.addView(holder.appActions);

        holder.meta = new TextView(context);
        holder.meta.setTextSize(13);
        holder.meta.setPadding(0, dp(6), 0, 0);
        box.addView(holder.meta);

        holder.actions = new LinearLayout(context);
        holder.actions.setOrientation(LinearLayout.HORIZONTAL);
        holder.actions.setPadding(0, dp(8), 0, 0);
        box.addView(holder.actions);

        updateMessage(msg);
        return box;
    }

    private boolean isLatestReply(AssistantCore.Message msg) {
        return chat != null && !chat.messages.isEmpty()
                && chat.messages.get(chat.messages.size() - 1) == msg;
    }

    /* A newer message expires older screen cards; redraw them so
       they say so instead of looking tappable. */
    private void refreshActionCards() {
        // Only replies carrying action cards can change state when
        // a newer message lands (0.99.64); re-rendering every prior
        // reply (markdown + HTML + layout) on each question was
        // O(n^2) churn that ratcheted the heap up for the session.
        for (AssistantCore.Message other
                : new java.util.ArrayList<AssistantCore.Message>(
                        holders.keySet())) {
            if (!"user".equals(other.role) && other.content != null
                    && other.content.contains("prizora-action")) {
                updateMessage(other);
            }
        }
    }

    private void updateMessage(final AssistantCore.Message msg) {
        Holder holder = holders.get(msg);
        if (holder == null || "user".equals(msg.role)) {
            return;
        }
        AssistantCore.Connection conn = config == null || chat == null
                ? null : config.connection(chat.connId);
        holder.who.setText(AssistantCore.modelDisplayName(conn,
                msg.model == null ? "Assistant" : msg.model));
        boolean thinking = msg.pending && msg.content.length() == 0;
        holder.status.setVisibility(thinking ? View.VISIBLE : View.GONE);
        String shown = String.valueOf(holder.status.getText());
        if (thinking && (shown.length() == 0
                || shown.startsWith("Searching the web")
                || shown.startsWith("Thinking"))) {
            holder.status.setText(msg.searching
                    ? "Searching the web\u2026" + (msg.searches > 1
                            ? " (" + msg.searches + " of up to "
                            + AssistantSearch.MAX_ROUNDS + ")" : "")
                    : "Thinking\u2026");
        }
        if (!thinking) {
            holder.status.setText("");
        }
        holder.body.setVisibility(msg.content.length() > 0
                ? View.VISIBLE : View.GONE);
        if (msg.content.length() > 0) {
            String html = AssistantCore.markdownHtml(
                    AppActionCore.stripActions(msg.content));
            holder.body.setText(Build.VERSION.SDK_INT >= 24
                    ? Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY)
                    : Html.fromHtml(html));
        }
        String meta = msg.error != null ? msg.error
                : msg.note != null ? msg.note : "";
        if (msg.error != null && msg.note != null) {
            meta = msg.error + " " + msg.note;
        }
        holder.meta.setText(meta);
        holder.meta.setTextColor(msg.error != null ? BAD : FAINT);
        holder.meta.setVisibility(meta.length() > 0 ? View.VISIBLE : View.GONE);

        if (holder.sources != null) {
            // One chip, like the app (0.9.2); the list only on a tap.
            // Hidden while streaming (0.99.43): searching status
            // first, sources with the finished answer.
            boolean have = !msg.pending && !msg.sources.isEmpty();
            holder.sources.setVisibility(have ? View.VISIBLE : View.GONE);
            if (have) {
                String label = msg.sources.size()
                        + (msg.sources.size() == 1 ? " source" : " sources")
                        + (msg.sourcesUsed ? " used" : "")
                        + (msg.searches > 1
                                ? " \u00b7 " + msg.searches + " searches" : "")
                        + (msg.searchLabel == null ? ""
                                : " \u00b7 " + msg.searchLabel);
                if (!holder.sourcesOpen) {
                    holder.sources.setText(label + "  \u25be");
                } else {
                    StringBuilder html = new StringBuilder(
                            AssistantCore.escapeHtml(label + "  \u25b4"));
                    for (int i = 0; i < msg.sources.size(); i++) {
                        AssistantSearch.Source src = msg.sources.get(i);
                        html.append("<br>")
                                .append(src.num >= 1 ? src.num : i + 1)
                                .append(". <a href=\"")
                                .append(AssistantCore.escapeHtml(src.url))
                                .append("\">")
                                .append(AssistantCore.escapeHtml(
                                        src.title.equals(src.url)
                                                ? AssistantCore.hostOf(src.url)
                                                : src.title))
                                .append("</a>");
                    }
                    holder.sources.setText(Build.VERSION.SDK_INT >= 24
                            ? Html.fromHtml(html.toString(),
                                    Html.FROM_HTML_MODE_LEGACY)
                            : Html.fromHtml(html.toString()));
                }
            }
        }
        /* App action cards (0.11.13): tap-to-confirm buttons under
           the reply, same validated actions as the main app. The
           tap is the permission; the user's own app confirms.
           One-use and screen-cards-latest-reply-only, matching
           the web chat (audit 0.99.12): a second tap must not
           create a duplicate event/alarm, and a screen tap
           proposed against an older screen must not fire at
           whatever is on screen now. Used state rides the saved
           chat, so it survives adoption into the app. */
        if (holder.appActions != null) {
            holder.appActions.removeAllViews();
            if (!msg.pending) {
                java.util.List<java.util.Map<String, Object>> cards =
                        AppActionCore.parseActions(msg.content);
                for (int i = 0; i < cards.size(); i++) {
                    final int index = i;
                    final java.util.Map<String, Object> action =
                            cards.get(i);
                    String state = AppActionCore.cardState(action,
                            msg.actionsUsed.contains(
                                    Integer.valueOf(index)),
                            isLatestReply(msg));
                    /* Bound to the app the model saw, named on
                       the card (audit 0.99.16). */
                    AppActionCore.ScreenBinding binding =
                            "live".equals(state)
                                    ? AppActionCore.bindScreenAction(
                                            action,
                                            SystemClock.elapsedRealtime())
                                    : null;
                    boolean screenCard = String.valueOf(
                            action.get("type")).startsWith("screen_");
                    if (screenCard && "live".equals(state)
                            && binding == null) {
                        state = "expired";
                    }
                    if (binding != null) {
                        action.put("screenToken", binding.token);
                    }
                    boolean dead = !"live".equals(state);
                    TextView card = new TextView(getContext());
                    card.setText(AppActionCore.title(action) + "\n"
                            + AppActionCore.detail(action,
                                    binding == null ? null
                                            : binding.label)
                            + ("used".equals(state) ? " \u00b7 Done"
                                    : "expired".equals(state)
                                            ? " \u00b7 expired -- ask"
                                                    + " again for a"
                                                    + " fresh one"
                                            : ""));
                    card.setTextColor(dead ? FAINT : INK);
                    card.setTextSize(14);
                    card.setPadding(dp(14), dp(10), dp(14), dp(10));
                    card.setBackground(rounded(CHIP, EDGE, dp(16)));
                    card.setClickable(!dead);
                    if (!dead) {
                        card.setOnClickListener(
                                new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                /* Re-check at tap time: the reply
                                   may have stopped being the latest
                                   since the card was drawn. */
                                if (!"live".equals(
                                        AppActionCore.cardState(action,
                                                msg.actionsUsed.contains(
                                                        Integer.valueOf(
                                                                index)),
                                                isLatestReply(msg)))) {
                                    updateMessage(msg);
                                    return;
                                }
                                String result = AppActions.run(
                                        getContext(),
                                        AssistantJson.write(action));
                                if ("ok".equals(result)) {
                                    msg.actionsUsed.add(
                                            Integer.valueOf(index));
                                    saveChat();
                                } else {
                                    appendNote(msg, result);
                                }
                                updateMessage(msg);
                            }
                        });
                    }
                    LinearLayout.LayoutParams cp =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    cp.topMargin = dp(8);
                    holder.appActions.addView(card, cp);
                }
            }
        }
        holder.actions.removeAllViews();
        if (msg.pending) {
            holder.actions.setVisibility(View.GONE);
            return;
        }
        holder.actions.setVisibility(View.VISIBLE);
        if (msg.content.length() > 0) {
            final TextView copy = chip(getContext(), "Copy", false, null);
            copy.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try {
                        ClipboardManager clipboard = (ClipboardManager)
                                getContext().getSystemService(
                                        Context.CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            ClipData clip = ClipData.newPlainText(
                                    "Prizora",
                                    AppActionCore.stripActions(msg.content));
                            // A reply can carry a secret the model
                            // echoed (batch 12): no clipboard
                            // preview, as in the main app.
                            PersistableBundle extras =
                                    new PersistableBundle();
                            extras.putBoolean(
                                    "android.content.extra.IS_SENSITIVE",
                                    true);
                            clip.getDescription().setExtras(extras);
                            clipboard.setPrimaryClip(clip);
                            copy.setText("Copied");
                        }
                    } catch (Exception ignored) { }
                }
            });
            holder.actions.addView(copy);
        }
        if (msg.error != null && chat != null && !chat.messages.isEmpty()
                && chat.messages.get(chat.messages.size() - 1) == msg) {
            if (holder.actions.getChildCount() > 0) {
                holder.actions.addView(gap(getContext()));
            }
            holder.actions.addView(chip(getContext(), "Try again", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { retry(msg); }
                    }));
            holder.actions.addView(gap(getContext()));
            holder.actions.addView(chip(getContext(), "Open in Prizora", false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (chat != null) {
                                handOff("open-chat", null, chat.id);
                            }
                        }
                    }));
        }
    }

    private void retry(final AssistantCore.Message failed) {
        /* Latest error only (audit 0.99.16): retrying an old
           failure answered the newest question again and threw
           the old reply away. */
        if (turn != null || awaitingAnswer || locked || !shown
                || chat == null || chat.messages.isEmpty()
                || chat.messages.get(chat.messages.size() - 1) != failed
                || failed.error == null || chat.lastUser() == null) {
            return;
        }
        withConfig(new Runnable() {
            @Override public void run() {
                if (!shown || locked || turn != null || awaitingAnswer
                        || chat == null || chat.messages.isEmpty()
                        || chat.messages.get(
                                chat.messages.size() - 1) != failed) {
                    return;
                }
                applySelection();
                final AssistantCore.Message last = chat.lastUser();
                String recipient = chat.connId + "|" + chat.model;
                if (last != null && last.image != null
                        && last.imageSentTo != null
                        && !last.imageSentTo.equals(recipient)) {
                    /* Fresh consent for a new recipient: the crop
                       was circled for the old model, not this one. */
                    showNotice("That question included your circled "
                            + "photo, sent to the model you had "
                            + "chosen then. Send the photo to "
                            + chat.model + " too?",
                            new String[]{"Send photo", "Retry without",
                                    "Cancel"},
                            new View.OnClickListener[]{
                                    new View.OnClickListener() {
                                        @Override public void onClick(
                                                View v) {
                                            hideNotice();
                                            last.imageOmitted = false;
                                            proceedRetry(failed);
                                        }
                                    },
                                    new View.OnClickListener() {
                                        @Override public void onClick(
                                                View v) {
                                            hideNotice();
                                            last.imageOmitted = true;
                                            proceedRetry(failed);
                                        }
                                    },
                                    new View.OnClickListener() {
                                        @Override public void onClick(
                                                View v) {
                                            hideNotice();
                                        }
                                    }});
                    return;
                }
                proceedRetry(failed);
            }
        });
    }

    private void proceedRetry(AssistantCore.Message failed) {
        if (turn != null || awaitingAnswer || locked || !shown
                || chat == null || chat.messages.isEmpty()
                || chat.messages.get(chat.messages.size() - 1) != failed) {
            return;
        }
        chat.messages.remove(failed);
        Holder holder = holders.remove(failed);
        if (holder != null && holder.container != null) {
            messagesLayout.removeView(holder.container);
        }
        awaitingAnswer = true;
        saveChat();
        withFreshConfig(new Runnable() {
            @Override public void run() {
                if (shown && awaitingAnswer) {
                    answerIfReady(false, false);
                }
            }
        });
    }

    private void scrollToBottom() {
        if (scroll == null) {
            return;
        }
        scroll.post(new Runnable() {
            @Override public void run() {
                View child = scroll.getChildAt(0);
                if (child != null) {
                    scroll.scrollTo(0, Math.max(0,
                            child.getHeight() - scroll.getHeight()));
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // The quick model switch

    private void toggleSwitch() {
        if (locked || turn != null) {
            return;
        }
        // Round 14: switching model mid-question would answer it
        // from a setup the question never chose -- except the
        // recovery pick, where no model is chosen yet.
        if (awaitingAnswer && chat != null && chat.model != null) {
            return;
        }
        if (switchOpen) {
            switchOpen = false;
            renderMode(true);
            if (mode == MODE_LIVE && livePhase == LIVE_WAITING
                    && chat != null && chat.model != null && micAllowed()) {
                startListening(SPEECH_LIVE, 250);
            }
            return;
        }
        withConfig(new Runnable() {
            @Override public void run() { openSwitch(); }
        });
    }

    private void openSwitch() {
        if (!shown || locked || config == null || turn != null) {
            return;
        }
        if (awaitingAnswer && chat != null && chat.model != null) {
            return;
        }
        if (mode == MODE_LIVE && listening) {
            // Picking a model is not a turn: the microphone waits,
            // and opens again on the model chosen.
            stopListening(true);
            livePhase = LIVE_WAITING;
        }
        ensureChat();
        applySelection();
        final List<AssistantCore.Choice> choices =
                AssistantCore.modelChoices(config, chat);
        switchLayout.removeAllViews();
        Context context = getContext();
        if (choices.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("No models are known yet. Fetch or name one in "
                    + "Prizora, and it will be here.");
            empty.setTextColor(FAINT);
            empty.setTextSize(14);
            empty.setPadding(dp(8), dp(8), dp(8), dp(10));
            switchLayout.addView(empty);
            switchLayout.addView(chip(context, "Open Prizora", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            handOff("setup", null, chat.id);
                        }
                    }));
        }
        String lastConn = null;
        boolean many = config.connections.size() > 1;
        for (final AssistantCore.Choice choice : choices) {
            if (many && !choice.connId.equals(lastConn)) {
                lastConn = choice.connId;
                TextView head = new TextView(context);
                head.setText(choice.connName);
                head.setTextColor(FAINT);
                head.setTextSize(12);
                head.setTypeface(Typeface.DEFAULT_BOLD);
                head.setPadding(dp(8), dp(10), dp(8), dp(4));
                switchLayout.addView(head);
            }
            boolean current = choice.connId.equals(chat.connId)
                    && choice.model.equals(chat.model);
            TextView row = new TextView(context);
            row.setText((current ? "\u2713  " : "") + choice.label);
            row.setTextColor(current ? INK : Color.rgb(0xC9, 0xC4, 0xE4));
            row.setTextSize(15);
            row.setSingleLine(true);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            row.setBackground(rounded(current ? USER : CHIP, EDGE, dp(16)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            p.bottomMargin = dp(6);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    chat.connId = choice.connId;
                    chat.model = choice.model;
                    switchOpen = false;
                    updateModelChip();
                    saveChat();
                    renderMode(true);
                    if (awaitingAnswer && turn == null) {
                        answerIfReady(mode == MODE_LIVE, mode == MODE_LIVE);
                    } else if (mode == MODE_LIVE
                            && livePhase == LIVE_WAITING) {
                        startListening(SPEECH_LIVE, 250);
                    }
                }
            });
            switchLayout.addView(row, p);
        }
        switchOpen = true;
        renderMode(true);
    }

    // ------------------------------------------------------------------
    // The microphone, only ever on a tap

    private boolean micAllowed() {
        return getContext().checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void micTapped() {
        if (locked || turn != null || awaitingAnswer) {
            if (awaitingAnswer) {
                showNotice("Wait for this reply first -- then the "
                        + "mic is yours.", null, null);
            }
            return;
        }
        if (listening && speechPurpose == SPEECH_MIC) {
            doneTalking();
            return;
        }
        if (!micAllowed()) {
            mode = mode == MODE_PILL ? MODE_CHAT : mode;
            renderMode(true);
            showNotice("Prizora does not have microphone permission yet. "
                    + "Allow it in Prizora once, and the mic here will work.",
                    new String[]{"Open Prizora"},
                    new View.OnClickListener[]{new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            handOff("voice", null, null);
                        }
                    }});
            return;
        }
        hideNotice();
        hideKeyboard();
        dictationBase = input == null ? ""
                : String.valueOf(input.getText());
        input.setHint("Listening\u2026");
        startListening(SPEECH_MIC, 0);
    }

    private void startListening(final int purpose, long delay) {
        if (locked || !shown) {
            return;
        }
        stopListening(true);
        final int generation = ++speechGeneration;
        speechPurpose = purpose;
        partial = "";
        doneRequested = false;
        rmsLevel = 0;
        if (purpose == SPEECH_LIVE) {
            livePhase = LIVE_LISTENING;
            renderLive();
        }
        long sinceDestroy = SystemClock.elapsedRealtime() - speechDestroyedAt;
        long settle = speechDestroyedAt == 0 ? 0
                : Math.max(0, 250 - sinceDestroy);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (generation == speechGeneration && shown && !locked) {
                    beginListening(generation, purpose);
                }
            }
        }, Math.max(delay, settle));
    }

    private void beginListening(final int generation, final int purpose) {
        if (!shown || locked || generation != speechGeneration) {
            return;
        }
        boolean available;
        try {
            available = SpeechRecognizer.isRecognitionAvailable(getContext());
        } catch (Exception e) {
            available = false;
        }
        if (!micAllowed() || !available) {
            speechFailed(purpose, !micAllowed()
                    ? "Microphone permission is not granted."
                    : "This phone has no speech recognition service.", false);
            return;
        }
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(getContext());
        } catch (Exception e) {
            recognizer = null;
        }
        if (recognizer == null) {
            speechFailed(purpose,
                    "Speech recognition could not start on this phone.", false);
            return;
        }
        listening = true;
        recognizer.setRecognitionListener(new RecognitionListener() {
            private boolean stale() {
                return generation != speechGeneration || !listening;
            }

            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }

            @Override public void onRmsChanged(float rmsdB) {
                if (!stale() && !Float.isNaN(rmsdB)) {
                    rmsLevel = rmsdB;
                }
            }

            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }

            @Override public void onError(int error) {
                if (stale()) {
                    return;
                }
                String heard = partial;
                listening = false;
                destroyRecognizer(false);
                // Done talking owns the turn: words heard are words
                // sent, even when the service ends in no-match.
                if (doneRequested && heard.trim().length() > 0) {
                    heardText(purpose, heard);
                    return;
                }
                if (purpose == SPEECH_LIVE) {
                    if (heard.trim().length() > 0) {
                        /* Words heard are not lost to a recognizer
                           error (audit 0.99.16). */
                        heardText(purpose, heard);
                    } else {
                        liveSpeechError(error);
                    }
                } else if (heard.trim().length() > 0) {
                    insertDictation(heard);
                    showNotice("The microphone stopped, so those "
                            + "words are in the box for you to check.",
                            null, null);
                } else {
                    input.setHint(mode == MODE_CHAT
                            ? "Reply to Prizora" : "Ask Prizora");
                    if ("silence".equals(AssistantCore.speechErrorKind(error))) {
                        showNotice("I didn't hear that. Tap the mic to try "
                                + "again, or type it.", null, null);
                    } else {
                        speechFailed(purpose, speechErrorMessage(error), true);
                    }
                }
            }

            @Override public void onResults(Bundle results) {
                if (stale()) {
                    return;
                }
                String text = firstSpeechResult(results);
                if (text.trim().length() == 0) {
                    text = partial;
                }
                listening = false;
                destroyRecognizer(false);
                if (text.trim().length() > 0) {
                    heardText(purpose, text);
                } else if (purpose == SPEECH_LIVE) {
                    liveSpeechError(SpeechRecognizer.ERROR_NO_MATCH);
                } else {
                    input.setHint(mode == MODE_CHAT
                            ? "Reply to Prizora" : "Ask Prizora");
                    showNotice("I didn't hear that. Tap the mic to try "
                            + "again, or type it.", null, null);
                }
            }

            @Override public void onPartialResults(Bundle results) {
                if (stale()) {
                    return;
                }
                String text = firstSpeechResult(results);
                if (text.length() == 0 || text.equals(partial)) {
                    return;
                }
                partial = text;
                if (purpose == SPEECH_LIVE) {
                    userCaption.setText(text);
                } else {
                    input.setText(joinDraft(dictationBase, text));
                    input.setSelection(input.getText().length());
                }
            }

            @Override public void onEvent(int eventType, Bundle params) { }
        });

        Locale def = Locale.getDefault();
        Locale locale = def != null && "en".equals(def.getLanguage())
                ? def : Locale.US;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                locale.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        /* Prefer on-device recognition where the phone has it
           (audit 0.99.16); a preference, not a demand, so a
           phone without the language pack still hears. */
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE,
                getContext().getPackageName());
        try {
            recognizer.startListening(intent);
        } catch (Exception e) {
            listening = false;
            destroyRecognizer(false);
            if (purpose == SPEECH_LIVE) {
                liveSpeechError(SpeechRecognizer.ERROR_CLIENT);
            } else {
                speechFailed(purpose, "Could not start the microphone.", true);
            }
        }
    }

    private void speechFailed(int purpose, String message, boolean retryable) {
        if (purpose == SPEECH_LIVE) {
            livePhase = LIVE_WAITING;
            liveNote = message + (retryable ? " Tap the prism to try again." : "");
            renderLive();
            return;
        }
        input.setHint(mode == MODE_CHAT ? "Reply to Prizora" : "Ask Prizora");
        showNotice(message, null, null);
    }

    private void liveSpeechError(int code) {
        if (mode != MODE_LIVE || !shown || livePhase == LIVE_MUTED) {
            return;
        }
        String kind = AssistantCore.speechErrorKind(code);
        if ("fault".equals(kind)) {
            liveFaults++;
            if (liveFaults >= 5) {
                livePhase = LIVE_WAITING;
                liveNote = speechErrorMessage(code)
                        + " Tap the prism to try again.";
                renderLive();
                return;
            }
        } else {
            // A quiet room is not a fault, however long it lasts.
            liveFaults = 0;
        }
        startListening(SPEECH_LIVE,
                AssistantCore.speechRestartDelay(kind, liveFaults));
    }

    private static String joinDraft(String base, String heard) {
        String b = base == null ? "" : base;
        String h = heard == null ? "" : heard.trim();
        if (b.trim().length() == 0) return h;
        if (h.length() == 0) return b;
        return b.endsWith(" ") || b.endsWith("\n") ? b + h : b + " " + h;
    }

    /** Dictation lands in the draft for review, like the main
     *  app (audit 0.99.16) -- never auto-sent. */
    private void insertDictation(String heard) {
        if (input == null) {
            return;
        }
        input.setText(joinDraft(dictationBase, heard));
        input.setSelection(input.getText().length());
        input.setHint(mode == MODE_CHAT ? "Reply to Prizora"
                : "Ask Prizora");
        dictationBase = "";
        syncButtons();
    }

    private void heardText(int purpose, String text) {
        if (!shown || locked) {
            return;
        }
        String clean = AssistantHandoff.capText(text);
        partial = "";
        doneRequested = false;
        if (clean.length() == 0) {
            return;
        }
        if (purpose == SPEECH_LIVE) {
            liveFaults = 0;
            liveTurn(clean);
        } else {
            insertDictation(clean);
        }
    }

    /** Done talking: the service still gets its chance to finish,
     *  and silence from it -- Samsung may say nothing -- falls back
     *  to the words already heard. */
    private void doneTalking() {
        if (!listening || recognizer == null) {
            return;
        }
        doneRequested = true;
        final int generation = speechGeneration;
        final int purpose = speechPurpose;
        try {
            recognizer.stopListening();
        } catch (Exception ignored) { }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (generation != speechGeneration || !listening) {
                    return;
                }
                String heard = partial;
                listening = false;
                speechGeneration++;
                destroyRecognizer(true);
                if (heard.trim().length() > 0) {
                    heardText(purpose, heard);
                } else if (purpose == SPEECH_LIVE) {
                    liveNote = "I didn't hear that \u2014 listening again.";
                    renderLive();
                    startListening(SPEECH_LIVE, 350);
                } else {
                    showNotice("I didn't hear that. Tap the mic to try "
                            + "again, or type it.", null, null);
                }
            }
        }, 900);
    }

    private void stopListening(boolean cancel) {
        speechGeneration++;
        listening = false;
        doneRequested = false;
        destroyRecognizer(cancel);
    }

    private void destroyRecognizer(boolean cancelFirst) {
        if (recognizer != null) {
            try {
                if (cancelFirst) {
                    recognizer.cancel();
                }
            } catch (Exception ignored) { }
            try {
                recognizer.destroy();
            } catch (Exception ignored) { }
            recognizer = null;
            speechDestroyedAt = SystemClock.elapsedRealtime();
        }
    }

    private static String firstSpeechResult(Bundle results) {
        if (results == null) {
            return "";
        }
        String stable = firstNonEmpty(
                results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
        // Samsung/Google partials often put the newest words only in
        // the unstable tail; without it there may be nothing to fall
        // back on when stopListening ends in no-match.
        String unstable = firstNonEmpty(
                results.getStringArrayList("android.speech.extra.UNSTABLE_TEXT"));
        String joined = unstable.length() == 0
                || stable.endsWith(unstable)
                ? stable : (stable + " " + unstable).trim();
        /* A recognizer's words are bounded like typed words: a
           hostile or broken service must not grow the partial,
           the input or the caption without limit. */
        return joined.length() > AssistantHandoff.MAX_TEXT
                ? joined.substring(0, AssistantHandoff.MAX_TEXT) : joined;
    }

    private static String firstNonEmpty(ArrayList<String> list) {
        if (list != null) {
            for (String s : list) {
                if (s != null && s.trim().length() > 0) {
                    return s.trim();
                }
            }
        }
        return "";
    }

    private static String speechErrorMessage(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "The speech service timed out. Check the connection.";
            case SpeechRecognizer.ERROR_NETWORK:
                return "The speech service could not reach the network.";
            case SpeechRecognizer.ERROR_AUDIO:
                return "There was a microphone audio problem.";
            case SpeechRecognizer.ERROR_SERVER:
                return "The speech service had a server problem.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "The speech recognizer is busy.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Microphone permission is not granted.";
            case 10:
                return "Too many speech requests. Wait a moment.";
            case 11:
                return "The speech service disconnected.";
            case 12:
                return "This language is not supported for speech recognition.";
            case 13:
                return "This speech language is not available on this phone yet.";
            default:
                return "Speech recognition stopped unexpectedly.";
        }
    }

    // ------------------------------------------------------------------
    // Live talk in the dialog

    private void startLive() {
        if (locked || turn != null || awaitingAnswer) {
            if (awaitingAnswer) {
                showNotice("Wait for this reply first -- then live "
                        + "talk can start.", null, null);
            }
            return;
        }
        stopListening(true);
        hideKeyboard();
        hideNotice();
        actions.setVisibility(View.GONE);
        boolean wasPill = mode == MODE_PILL;
        mode = MODE_LIVE;
        switchOpen = false;
        ensureChat();
        livePhase = LIVE_WAITING;
        liveNote = "";
        voiceFallback = false; // a new call tries the server again
        voiceNote = "";
        userCaption.setText("");
        modelCaption.setText("");
        renderMode(wasPill);
        renderLive();
        startBars();
        withConfig(new Runnable() {
            @Override public void run() {
                if (mode != MODE_LIVE || !shown) {
                    return;
                }
                applySelection();
                updateModelChip();
                initTts();
                if (config.problem != null) {
                    setupNotice(config.problem, "Open Prizora");
                    return;
                }
                if (config.connection(chat.connId) == null) {
                    setupNotice("No connection is set up yet, so there is "
                            + "no model to talk to. Set one up in Prizora "
                            + "first.", "Open setup");
                    return;
                }
                if (chat.model == null) {
                    setupNotice("Choose a model first \u2014 tap the model "
                            + "name above, or choose in Prizora.",
                            "Choose in Prizora");
                    return;
                }
                if (!micAllowed()) {
                    livePhase = LIVE_WAITING;
                    liveNote = "Prizora does not have microphone permission "
                            + "yet. Allow it in Prizora once, and live talk "
                            + "here will work.";
                    renderLive();
                    showNotice(liveNote, new String[]{"Open Prizora"},
                            new View.OnClickListener[]{
                                    new View.OnClickListener() {
                                        @Override public void onClick(View v) {
                                            handOff("live", null, null);
                                        }
                                    }});
                    return;
                }
                startListening(SPEECH_LIVE, 0);
            }
        });
    }

    private void liveTurn(final String text) {
        if (turn != null || awaitingAnswer || mode != MODE_LIVE) {
            /* Words are kept, not dropped (audit 0.99.16): they
               land in the reply box for a typed send. */
            if (input != null) {
                dictationBase = String.valueOf(input.getText());
                insertDictation(text);
            }
            liveNote = "Those words are kept in the reply box -- "
                    + "the last reply was still on its way.";
            if (mode == MODE_LIVE) {
                renderLive();
            }
            return;
        }
        ensureChat();
        userCaption.setText(text);
        modelCaption.setText("");
        /* A circled crop is never silently consumed by a live
           utterance (audit 0.99.16): it stays for a typed send. */
        boolean cropKept = pendingCropUrl != null;
        addUserMessage(text, false);
        if (cropKept) {
            liveNote = "Your circled photo is still waiting for a "
                    + "typed send; it was not sent with that.";
        }
        awaitingAnswer = true;
        saveChat();
        livePhase = LIVE_THINKING;
        renderLive();
        withFreshConfig(new Runnable() {
            @Override public void run() {
                if (shown && awaitingAnswer && mode == MODE_LIVE) {
                    answerIfReady(true, true);
                }
            }
        });
    }

    private void finishLiveTurn(Turn t, AssistantModelClient.Result result) {
        if (mode != MODE_LIVE) {
            return;
        }
        if (t.interrupt) {
            stopTts();
            startListening(SPEECH_LIVE, 250);
            return;
        }
        if (result.error != null) {
            // Shown, not read aloud at length, and no listening loop
            // against a server that is down: a tap starts again.
            stopTts();
            livePhase = LIVE_WAITING;
            liveNote = result.error;
            modelCaption.setText(AssistantCore.stripForSpeech(t.msg.content));
            renderLive();
            return;
        }
        for (String clause : t.speech.update(t.msg.content, true)) {
            speakClause(clause);
        }
        modelCaption.setText(tail(
                AssistantCore.stripForSpeech(t.msg.content), 700));
        if (result.cancelled
                || (utterancesOut == 0 && pendingClauses.isEmpty())) {
            startListening(SPEECH_LIVE, 300);
        } else {
            livePhase = LIVE_SPEAKING;
            renderLive();
            startTtsWatchdog();
        }
    }

    private void prismTapped() {
        if (locked || mode != MODE_LIVE) {
            return;
        }
        if (turn != null) {
            // Talk over it: the request stops, the reply so far is
            // kept, and the microphone opens when it settles.
            turn.interrupt = true;
            stopTts();
            if (turn.client != null) {
                turn.client.cancel();
            }
            return;
        }
        if (livePhase == LIVE_SPEAKING) {
            stopTts();
            startListening(SPEECH_LIVE, 250);
        } else if (livePhase == LIVE_MUTED) {
            toggleMute();
        } else if (livePhase == LIVE_WAITING) {
            hideNotice();
            liveFaults = 0;
            liveNote = "";
            if (config != null && chat != null && chat.model != null
                    && micAllowed()) {
                startListening(SPEECH_LIVE, 0);
            } else {
                startLive();
            }
        }
    }

    private void toggleMute() {
        if (mode != MODE_LIVE) {
            return;
        }
        if (livePhase == LIVE_MUTED) {
            liveNote = "";
            startListening(SPEECH_LIVE, 0);
            return;
        }
        if (turn != null || livePhase == LIVE_SPEAKING) {
            return; // mute is about the microphone, not the reply
        }
        stopListening(true);
        livePhase = LIVE_MUTED;
        renderLive();
    }

    private void renderLive() {
        if (liveState == null) {
            return;
        }
        String state;
        switch (livePhase) {
            case LIVE_LISTENING: state = "Listening\u2026"; break;
            case LIVE_THINKING: state = "Thinking\u2026"; break;
            case LIVE_SPEAKING: state = "Speaking"; break;
            case LIVE_MUTED: state = "Muted"; break;
            default: state = "Tap the prism to talk"; break;
        }
        liveState.setText(state);
        if (liveNote.length() > 0 && livePhase != LIVE_SPEAKING) {
            modelCaption.setText(liveNote);
        }
        doneButton.setVisibility(livePhase == LIVE_LISTENING
                ? View.VISIBLE : View.GONE);
        muteButton.setText(livePhase == LIVE_MUTED ? "Unmute" : "Mute");
        // A phase that animates restarts the bars; waiting and
        // muted let the loop stop itself (batch 26).
        startBars();
    }

    private boolean barsRunning;

    private void startBars() {
        if (barsRunning || bars.isEmpty() || !shown
                || mode != MODE_LIVE) {
            return;
        }
        barsRunning = true;
        ui.post(new Runnable() {
            @Override public void run() {
                if (!shown || mode != MODE_LIVE) {
                    barsRunning = false;
                    return;
                }
                long now = SystemClock.elapsedRealtime();
                for (int i = 0; i < bars.size(); i++) {
                    float scale;
                    if (livePhase == LIVE_LISTENING) {
                        float level = Math.max(0f, Math.min(1f,
                                (rmsLevel + 2f) / 12f));
                        scale = 0.18f + level * (0.45f + 0.4f
                                * (float) Math.abs(Math.sin(now / 130.0 + i * 1.1)));
                    } else if (livePhase == LIVE_SPEAKING) {
                        scale = 0.3f + 0.65f * (float) Math.abs(
                                Math.sin(now / 150.0 + i * 0.9));
                    } else if (livePhase == LIVE_THINKING) {
                        scale = 0.2f + 0.25f * (float) (0.5 + 0.5
                                * Math.sin(now / 420.0 + i * 0.6));
                    } else {
                        scale = 0.16f;
                    }
                    bars.get(i).setScaleY(Math.max(0.1f, Math.min(1f, scale)));
                }
                // Waiting/muted bars are a still picture (batch
                // 26): the loop used to wake the UI thread eight
                // times a second forever to set the same scale.
                // renderLive() restarts it when a phase that
                // animates begins.
                if (livePhase != LIVE_LISTENING
                        && livePhase != LIVE_SPEAKING
                        && livePhase != LIVE_THINKING) {
                    barsRunning = false;
                    return;
                }
                ui.postDelayed(this, 120);
            }
        });
    }

    // ------------------------------------------------------------------
    // The voice

    private void initTts() {
        if (tts != null || ttsFailed) {
            if (ttsReady) {
                applyVoice(); // the chosen voice may have changed
            }
            return;
        }
        try {
            final int generation = ttsGeneration;
            final TextToSpeech[] engine = new TextToSpeech[1];
            engine[0] = new TextToSpeech(getContext(),
                    new TextToSpeech.OnInitListener() {
                        @Override public void onInit(final int status) {
                            ui.post(new Runnable() {
                                @Override public void run() {
                                    /* A replaced engine's init says
                                       nothing about this one. */
                                    if (tts != engine[0]) {
                                        return;
                                    }
                                    if (status != TextToSpeech.SUCCESS
                                            || tts == null) {
                                        ttsFailed = true;
                                        pendingClauses.clear();
                                        if (shown && mode == MODE_LIVE
                                                && turn == null
                                                && livePhase
                                                        == LIVE_SPEAKING
                                                && utterancesOut == 0) {
                                            liveNote = "The phone's voice "
                                                    + "is not available, so "
                                                    + "replies are captions "
                                                    + "for this call.";
                                            startListening(
                                                    SPEECH_LIVE, 300);
                                        }
                                        return;
                                    }
                                    ttsReady = true;
                                    applyVoice();
                                    /* Flush only clauses queued in
                                       the current generation: an
                                       interrupt since init started
                                       must not resurrect its
                                       speech, and clauses queued
                                       after it must not stick. */
                                    List<String> queued =
                                            pendingGeneration == ttsGeneration
                                                    ? new ArrayList<String>(
                                                            pendingClauses)
                                                    : new ArrayList<String>();
                                    pendingClauses.clear();
                                    for (String clause : queued) {
                                        speakPhoneClause(clause);
                                    }
                                }
                            });
                        }
                    });
            tts = engine[0];
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {
                    if (phoneUtterances.contains(id)) {
                        lastTtsProgressAt = SystemClock.elapsedRealtime();
                    }
                }

                @Override public void onDone(String id) {
                    if (phoneUtterances.remove(id)) {
                        utteranceSettled();
                    }
                }

                @Override public void onError(String id) {
                    if (phoneUtterances.remove(id)) {
                        utteranceSettled();
                    }
                }

                @Override public void onStop(String id, boolean interrupted) {
                    // stopTts already settled the count itself.
                }
            });
        } catch (Exception e) {
            tts = null;
            ttsFailed = true; // captions still carry the conversation
        }
    }

    private void applyVoice() {
        if (tts == null || config == null) {
            return;
        }
        try {
            tts.setSpeechRate((float) config.voiceRate);
            if (config.voiceName != null && config.voiceName.length() > 0
                    && tts.getVoices() != null) {
                for (Voice voice : tts.getVoices()) {
                    if (config.voiceName.equals(voice.getName())) {
                        tts.setVoice(voice);
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
            // The phone's default voice is a fine voice.
        }
    }

    /**
     * One streamed clause, whichever voice is chosen (0.11.1). The
     * server queue fetches it while the last sentence plays; the
     * first failure hands everything still waiting to the phone, in
     * order, and this call stays there -- the reply is never lost
     * and live talk never hangs on a computer that went to sleep.
     */
    private void speakClause(String clause) {
        if (clause == null || clause.trim().length() == 0
                || !shown || locked) {
            return;
        }
        if (utterancesOut + pendingClauses.size() >= 100) {
            /* Bounded like the app (audit 0.99.13): a model that
               outruns the voice by a hundred clauses is writing,
               not talking; the reply stands on screen and later
               clauses are spoken again once the queue drains. */
            voiceNote = "That reply was long, so part of it was "
                    + "not read aloud. It is all on screen.";
            liveNote = voiceNote;
            return;
        }
        if (!voiceFallback && config != null
                && config.voiceServerKeyLocked) {
            /* Refused, not keyless (audit 0.99.16). */
            voiceNote = "Your saved voice-server key would not open, "
                    + "so this call is using the phone's voice. "
                    + "Unlock or re-enter it in Settings.";
            liveNote = voiceNote;
            voiceFallback = true;
        }
        if (!voiceFallback && config != null && config.voiceServer != null) {
            if (voiceServer == null) {
                voiceServer = new VoiceServer(
                        AudioAttributes.USAGE_ASSISTANT,
                        new VoiceServerCore.Events() {
                            @Override public void onStart(final String id) {
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        if (serverClauses.containsKey(id)) {
                                            startedServerClauses.add(id);
                                            lastTtsProgressAt =
                                                    SystemClock.elapsedRealtime();
                                        }
                                    }
                                });
                            }

                            @Override public void onDone(final String id) {
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        /* Settle only a clause still
                                           outstanding: a stale done
                                           must not eat a newer
                                           clause's count. */
                                        if (serverClauses.remove(id)
                                                != null) {
                                            startedServerClauses.remove(id);
                                            utteranceSettled();
                                        }
                                    }
                                });
                            }

                            @Override public void onError(
                                    final String id,
                                    final String message) {
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        if (serverClauses.containsKey(id)) {
                                            voiceServerFailed(message);
                                        }
                                    }
                                });
                            }
                        });
            }
            requestFocus();
            String id = "prizora-voice-" + ttsGeneration + "-"
                    + (++utteranceSeq);
            serverClauses.put(id, clause);
            utterancesOut++;
            lastTtsProgressAt = SystemClock.elapsedRealtime();
            if (config.voiceServer.keyBlocked()) {
                voiceNote = "Your voice server address is plain http "
                        + "to a public host, so your key was not sent "
                        + "to it. Use https, or your own Wi-Fi/Tailscale "
                        + "address.";
                liveNote = voiceNote;
            }
            if (!voiceServer.speak(id, config.voiceServer, clause)) {
                /* Rejected is not lost (audit 0.99.16): the clause
                   stays in serverClauses, so the phone fallback
                   re-speaks it in order with the rest waiting. */
                voiceServerFailed("Too much speech was already waiting.");
            }
            return;
        }
        speakPhoneClause(clause);
    }

    /** UI thread: the phone takes over everything still waiting. */
    private void voiceServerFailed(String message) {
        if (voiceFallback) {
            return;
        }
        voiceFallback = true;
        if (voiceServer != null) {
            voiceServer.stop();
        }
        /* A clause already partly heard is not re-spoken whole. */
        List<String> waiting = new ArrayList<String>();
        for (java.util.Map.Entry<String, String> e
                : serverClauses.entrySet()) {
            if (!startedServerClauses.contains(e.getKey())) {
                waiting.add(e.getValue());
            }
        }
        utterancesOut = Math.max(0,
                utterancesOut - serverClauses.size());
        serverClauses.clear();
        startedServerClauses.clear();
        voiceNote = "Your voice server did not answer, so this call "
                + "switched to the phone's voice. " + message;
        liveNote = voiceNote;
        lastTtsProgressAt = SystemClock.elapsedRealtime();
        for (String clause : waiting) {
            speakPhoneClause(clause);
        }
        if (mode == MODE_LIVE) {
            renderLive();
            if (turn == null && livePhase == LIVE_SPEAKING
                    && utterancesOut == 0 && pendingClauses.isEmpty()) {
                startListening(SPEECH_LIVE, 300);
            }
        }
    }

    private void speakPhoneClause(String clause) {
        if (clause == null || clause.trim().length() == 0 || ttsFailed) {
            return;
        }
        initTts();
        if (!ttsReady || tts == null) {
            if (!ttsFailed) {
                if (pendingClauses.isEmpty()) {
                    pendingGeneration = ttsGeneration;
                }
                pendingClauses.add(clause);
            }
            return;
        }
        requestFocus();
        String id = "prizora-assistant-" + ttsGeneration + "-"
                + (++utteranceSeq);
        phoneUtterances.add(id);
        utterancesOut++;
        lastTtsProgressAt = SystemClock.elapsedRealtime();
        int said;
        try {
            said = tts.speak(clause, TextToSpeech.QUEUE_ADD, null, id);
        } catch (Exception e) {
            said = TextToSpeech.ERROR;
        }
        if (said == TextToSpeech.ERROR) {
            phoneUtterances.remove(id);
            utterancesOut = Math.max(0, utterancesOut - 1);
        }
    }

    private void utteranceSettled() {
        ui.post(new Runnable() {
            @Override public void run() {
                lastTtsProgressAt = SystemClock.elapsedRealtime();
                utterancesOut = Math.max(0, utterancesOut - 1);
                if (utterancesOut == 0 && pendingClauses.isEmpty()) {
                    abandonFocus();
                    if (shown && mode == MODE_LIVE && turn == null
                            && livePhase == LIVE_SPEAKING) {
                        startListening(SPEECH_LIVE, 300);
                    }
                }
            }
        });
    }

    /** Generous, but finite: never stuck on Speaking. */
    private void startTtsWatchdog() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (!shown || mode != MODE_LIVE
                        || livePhase != LIVE_SPEAKING || turn != null) {
                    return;
                }
                long idle = SystemClock.elapsedRealtime() - lastTtsProgressAt;
                double rate = config == null ? 1.0 : config.voiceRate;
                if (utterancesOut > 0
                        && idle > AssistantCore.ttsWatchdogMs(160, rate,
                                !serverClauses.isEmpty())) {
                    stopTts();
                    startListening(SPEECH_LIVE, 300);
                    return;
                }
                if (utterancesOut == 0 && pendingClauses.isEmpty()) {
                    startListening(SPEECH_LIVE, 300);
                    return;
                }
                startTtsWatchdog();
            }
        }, 2000);
    }

    private void stopTts() {
        ttsGeneration++;
        phoneUtterances.clear();
        if (voiceServer != null) {
            voiceServer.stop(); // playback and anything still being made
        }
        serverClauses.clear();
        startedServerClauses.clear();
        pendingClauses.clear();
        utterancesOut = 0;
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignored) { }
        }
        abandonFocus();
    }

    private void requestFocus() {
        if (focusHeld) {
            return;
        }
        try {
            AudioManager audio = (AudioManager)
                    getContext().getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) {
                return;
            }
            // Duck whatever is playing underneath for the reply,
            // then give it back: the app under the dialog was in
            // the middle of something.
            focusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .build();
            focusHeld = audio.requestAudioFocus(focusRequest)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception ignored) { }
    }

    private void abandonFocus() {
        if (!focusHeld || focusRequest == null) {
            focusHeld = false;
            return;
        }
        try {
            AudioManager audio = (AudioManager)
                    getContext().getSystemService(Context.AUDIO_SERVICE);
            if (audio != null) {
                audio.abandonAudioFocusRequest(focusRequest);
            }
        } catch (Exception ignored) { }
        focusHeld = false;
    }

    // ------------------------------------------------------------------
    // Into the app, when the app is really what is wanted

    private void handOff(String kind, String text, String chatId) {
        if (locked) {
            hide();
            return;
        }
        if (turn != null && chatId != null) {
            // A reply is streaming into this chat. Stop it, let it
            // save as the reply so far, and open exactly that --
            // never a copy the app adopts while this window is
            // still writing to it.
            turn.handoffKind = kind;
            stopTts();
            if (turn.client != null) {
                turn.client.cancel();
            }
            return;
        }
        doHandOff(kind, text, chatId);
    }

    /** With a one-time token proving the dialog sent it. */
    private void doHandOff(String kind, String text, String chatId) {
        stopListening(true);
        stopTts();
        if (chat != null && !chat.messages.isEmpty()) {
            store.save(chat);
        }
        if (chatId != null) {
            // No longer owned here, so the app may adopt it at once.
            AssistantStore.markDone(chatId);
        }
        if (chat != null) {
            AssistantStore.markDone(chat.id);
        }
        chat = null;
        Intent intent = new Intent(getContext(), MainActivity.class);
        intent.setAction(AssistantHandoff.ACTION);
        intent.putExtra(AssistantHandoff.EXTRA_KIND, kind);
        if (text != null) {
            intent.putExtra(AssistantHandoff.EXTRA_TEXT, text);
        }
        if (chatId != null) {
            intent.putExtra(AssistantHandoff.EXTRA_CHAT, chatId);
        }
        intent.putExtra(AssistantHandoff.EXTRA_TOKEN,
                AssistantHandoff.issueToken());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startAssistantActivity(intent);
        } catch (Exception e) {
            try {
                getContext().startActivity(intent);
            } catch (Exception ignored) {
                // Nothing sensible left to do but put the dialog away.
            }
        }
        hide();
    }

    // ------------------------------------------------------------------
    // Small shared pieces

    private View circle(Context context, int icon, int colour, String label,
                        View.OnClickListener onClick) {
        ImageView button = new ImageView(context);
        button.setImageResource(icon);
        button.setPadding(dp(11), dp(11), dp(11), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(colour);
        button.setBackground(bg);
        button.setContentDescription(label);
        button.setOnClickListener(onClick);
        return button;
    }

    private TextView chip(Context context, String label, boolean primary,
                          View.OnClickListener onClick) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextColor(primary ? Color.WHITE : INK);
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(16), dp(10), dp(16), dp(10));
        chip.setBackground(rounded(primary ? VIOLET : CHIP,
                primary ? 0 : EDGE, dp(20)));
        if (onClick != null) {
            chip.setOnClickListener(onClick);
        }
        return chip;
    }

    private GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (stroke != 0) {
            drawable.setStroke(Math.max(1, dp(1)), stroke);
        }
        return drawable;
    }

    // ------------------------------------------------------------------
    // Circle to Ask (0.10.0): your model, not Google's index. The
    // screen freezes, a finger loops the thing, only that crop --
    // previewed first -- goes to the model the user chose.

    private View buildCropRow(Context context) {
        cropRow = new LinearLayout(context);
        cropRow.setOrientation(LinearLayout.HORIZONTAL);
        cropRow.setGravity(Gravity.CENTER_VERTICAL);
        cropRow.setPadding(dp(8), dp(6), dp(8), dp(6));
        cropRow.setBackground(rounded(CHIP, EDGE, dp(16)));
        cropRow.setVisibility(View.GONE);
        cropThumb = new ImageView(context);
        cropThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cropRow.addView(cropThumb, new LinearLayout.LayoutParams(dp(52), dp(52)));
        cropText = new TextView(context);
        cropText.setTextColor(INK);
        cropText.setTextSize(13);
        cropText.setPadding(dp(10), 0, dp(6), 0);
        cropRow.addView(cropText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView x = new TextView(context);
        x.setText("\u00d7");
        x.setTextColor(FAINT);
        x.setTextSize(22);
        x.setGravity(Gravity.CENTER);
        x.setContentDescription("Remove the circled photo");
        x.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                clearPendingCrop();
                syncCropRow();
                syncButtons();
                if (input != null) {
                    input.setHint(mode == MODE_CHAT
                            ? "Reply to Prizora" : "Ask Prizora");
                }
            }
        });
        cropRow.addView(x, new LinearLayout.LayoutParams(dp(44), dp(48)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(6);
        p.rightMargin = dp(6);
        p.bottomMargin = dp(6);
        cropRow.setLayoutParams(p);
        return cropRow;
    }

    private void syncCropRow() {
        if (cropRow == null) {
            return;
        }
        cropRow.setVisibility(pendingCropUrl == null ? View.GONE : View.VISIBLE);
        cropThumb.setImageBitmap(pendingCrop);
        String model = chat == null ? null : chat.model;
        cropText.setText(model != null && !CircleCore.looksVisionCapable(model)
                ? "Circled. This model may not see photos \u2014 a vision model "
                        + "like Gemma works best. Only this part is sent."
                : "Circled. Only this part is sent to your model.");
    }

    private void circleTapped() {
        if (locked || isLockedNow() || turn != null) {
            return;
        }
        if (screenShot != null && !screenshotFresh()) {
            discardScreenshot();   // stale: capture again below
        }
        actions.setVisibility(View.GONE);
        if (!ScreenConsent.circleToAsk(getContext())) {
            showNotice("Circle to Ask is off. Turn it on in Prizora under "
                    + "Settings \u2192 Default assistant, and Android may also ask "
                    + "about screen data. Nothing about your screen is "
                    + "collected until you do.",
                    new String[]{"Open Prizora", "Not now"},
                    new View.OnClickListener[]{
                            new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    handOff("setup", null,
                                            chat == null ? null : chat.id);
                                }
                            },
                            new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    hideNotice();
                                }
                            }});
            return;
        }
        if (screenShot == null) {
            // Some phones simply will not hand a third-party assistant
            // a screenshot. The feature still works: Android's own
            // capture dialog, one frame, then straight to circling.
            showNotice("This phone did not hand Prizora a screenshot. "
                    + circleDiagnostics() + " Prizora can ask Android to "
                    + "capture the screen instead \u2014 its own dialog, "
                    + "one picture, nothing recorded.",
                    new String[]{"Capture my screen", "Not now"},
                    new View.OnClickListener[]{
                            new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    startCapture();
                                }
                            },
                            new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    hideNotice();
                                }
                            }});
            return;
        }
        if (CircleCore.looksProtected(samplePixels(screenShot))) {
            showNotice("That screen is protected, so Android gave Prizora a "
                    + "black picture. Banking and some video apps do this on "
                    + "purpose, and there is no honest way around it.",
                    new String[]{"OK"},
                    new View.OnClickListener[]{new View.OnClickListener() {
                        @Override public void onClick(View v) { hideNotice(); }
                    }});
            return;
        }
        hideNotice();
        hideKeyboard();
        enterCircle();
    }

    private static int[] samplePixels(Bitmap bmp) {
        int[] out = new int[81];
        int n = 0;
        for (int i = 0; i < 9; i++) {
            for (int k = 0; k < 9; k++) {
                int x = Math.min(bmp.getWidth() - 1,
                        (int) (bmp.getWidth() * (i + 0.5f) / 9f));
                int y = Math.min(bmp.getHeight() - 1,
                        (int) (bmp.getHeight() * (k + 0.5f) / 9f));
                out[n++] = bmp.getPixel(Math.max(0, x), Math.max(0, y));
            }
        }
        return out;
    }

    private void enterCircle() {
        if (screenShot == null || root == null) {
            return;
        }
        /* Rechecked at the door (audit 0.99.16): locked, consent
           gone, or a stale picture all fail closed. */
        if (isLockedNow() || !ScreenConsent.circleToAsk(getContext())
                || !screenshotFresh()) {
            clearCircle();
            if (shown) {
                showNotice("That screen picture is no longer "
                        + "available to circle. Call Prizora up "
                        + "again on the screen you mean.", null, null);
            }
            return;
        }
        Context context = getContext();
        if (circleLayer == null) {
            buildCircleLayer(context);
            root.addView(circleLayer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        ImageView frozen = (ImageView) circleLayer.getChildAt(0);
        frozen.setImageBitmap(screenShot);
        clearChosenCrop();
        circlePanel.setVisibility(View.GONE);
        circleDraw.clearLoop();
        circleLayer.setVisibility(View.VISIBLE);
        pill.setVisibility(View.GONE);
    }

    private void exitCircle() {
        circleDismissed = true;   // not again this invocation
        resetCircleLayer();
        placePill();
    }

    @Override
    public void onBackPressed() {
        if (circleVisible()) {
            exitCircle();   // back from circling is the pill
            return;
        }
        super.onBackPressed();
    }

    private void buildCircleLayer(final Context context) {
        circleLayer = new FrameLayout(context);
        circleLayer.setClickable(true);   // taps never dismiss under it
        ImageView frozen = new ImageView(context);
        frozen.setScaleType(ImageView.ScaleType.FIT_XY);
        circleLayer.addView(frozen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        circleDraw = new CircleDrawView(context);
        circleLayer.addView(circleDraw, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(10), dp(10), dp(10));
        top.setBackground(rounded(Color.argb(0xE6, 0x15, 0x15, 0x24),
                EDGE, dp(22)));
        TextView say = new TextView(context);
        say.setText("Circle anything \u2014 or tap it");
        say.setTextColor(INK);
        say.setTextSize(15);
        say.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(say, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(chip(context, "Cancel", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                clearChosenCrop();      // cancel discards, always
                exitCircle();
            }
        }));
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        topParams.leftMargin = dp(14);
        topParams.rightMargin = dp(14);
        topParams.topMargin = Math.max(dp(14), systemTop + dp(8));
        circleLayer.addView(top, topParams);

        circlePanel = new LinearLayout(context);
        circlePanel.setOrientation(LinearLayout.VERTICAL);
        circlePanel.setPadding(dp(14), dp(12), dp(14), dp(14));
        circlePanel.setBackground(rounded(PILL, EDGE, dp(26)));
        circlePanel.setVisibility(View.GONE);
        circlePreview = new ImageView(context);
        circlePreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        circlePreview.setBackground(rounded(CHIP, EDGE, dp(14)));
        circlePanel.addView(circlePreview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
        TextView note = new TextView(context);
        note.setText("Only this part will be sent, to your model. "
                + "The rest of the screen stays on the phone and is discarded.");
        note.setTextColor(FAINT);
        note.setTextSize(12);
        note.setPadding(dp(2), dp(8), dp(2), dp(10));
        circlePanel.addView(note);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(chip(context, "Redo", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                clearChosenCrop();
                circlePanel.setVisibility(View.GONE);
                circleDraw.clearLoop();
            }
        }));
        View gap = new View(context);
        row.addView(gap, new LinearLayout.LayoutParams(dp(8), dp(1)));
        row.addView(chip(context, "Ask Prizora", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { useCrop(); }
                }));
        circlePanel.addView(row);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        panelParams.leftMargin = dp(14);
        panelParams.rightMargin = dp(14);
        panelParams.bottomMargin = Math.max(dp(14),
                (systemBottom < 0 ? 0 : systemBottom) + dp(10));
        circleLayer.addView(circlePanel, panelParams);
    }

    private void selectionDone(List<Float> points) {
        if (screenShot == null || circleDraw == null
                || isLockedNow()
                || !ScreenConsent.circleToAsk(getContext())
                || !screenshotFresh()) {
            clearCircle();
            return;
        }
        int[] b = CircleCore.cropBounds(points,
                circleDraw.getWidth() > 0 ? circleDraw.getWidth()
                        : root.getWidth(),
                circleDraw.getHeight() > 0 ? circleDraw.getHeight()
                        : root.getHeight(), screenShot.getWidth(),
                screenShot.getHeight(), dp(190));
        if (b == null) {
            return;
        }
        clearChosenCrop();
        try {
            chosenCrop = Bitmap.createBitmap(screenShot, b[0], b[1], b[2], b[3]);
        } catch (Exception e) {
            chosenCrop = null;
            return;
        } catch (OutOfMemoryError e) {
            chosenCrop = null;
            return;
        }
        circlePreview.setImageBitmap(chosenCrop);
        circlePanel.setVisibility(View.VISIBLE);
    }

    private void useCrop() {
        if (chosenCrop == null) {
            return;
        }
        /* Rechecked at use (audit 0.99.16), then encoded off the
           UI thread: a big crop used to freeze the pill while it
           compressed. The result lands only if this invocation,
           unlocked and consented, is still the one waiting. */
        if (isLockedNow() || !ScreenConsent.circleToAsk(getContext())
                || !screenshotFresh()) {
            clearCircle();
            if (shown) {
                showNotice("That circled photo is no longer "
                        + "available. Circle it again on the screen "
                        + "you mean.", null, null);
            }
            return;
        }
        clearPendingCrop();
        final Bitmap crop = chosenCrop;
        chosenCrop = null;   // ownership moves, not a discard
        pendingCrop = crop;
        pendingCropUrl = null;
        final int seq = ++cropEncodeSeq;
        final int mine = invocation;
        exitCircle();
        ensureChat();
        syncCropRow();
        syncButtons();
        input.setHint("Preparing circled photo\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                final String url = encodeCrop(crop);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (seq != cropEncodeSeq || mine != invocation
                                || !shown || pendingCrop != crop) {
                            return;   // superseded; owner cleared it
                        }
                        if (url == null || isLockedNow()
                                || !ScreenConsent.circleToAsk(
                                        getContext())) {
                            clearPendingCrop();
                            syncCropRow();
                            syncButtons();
                            showNotice("That crop could not be "
                                    + "prepared. Circle it again, a "
                                    + "little smaller.",
                                    new String[]{"OK"},
                                    new View.OnClickListener[]{
                                            new View.OnClickListener() {
                                                @Override public void
                                                        onClick(View v) {
                                                    hideNotice();
                                                }
                                            }});
                            return;
                        }
                        pendingCropUrl = url;
                        withConfig(new Runnable() {
                            @Override public void run() {
                                syncCropRow();
                            }
                        });
                        syncCropRow();
                        syncButtons();
                        input.setHint("Ask about this\u2026");
                        input.requestFocus();
                        showKeyboard();
                    }
                });
            }
        }, "prizora-crop-encode").start();
    }

    /** A crop at a size a vision model can read, JPEG, bounded. */
    private static String encodeCrop(Bitmap bmp) {
        Bitmap out = bmp;
        try {
            int biggest = Math.max(bmp.getWidth(), bmp.getHeight());
            if (biggest > 1280) {
                float f = 1280f / biggest;
                out = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(bmp.getWidth() * f)),
                        Math.max(1, Math.round(bmp.getHeight() * f)), true);
            }
            java.io.ByteArrayOutputStream bytes =
                    new java.io.ByteArrayOutputStream();
            if (!out.compress(Bitmap.CompressFormat.JPEG, 88, bytes)) {
                return null;
            }
            if (bytes.size() > 1500000) {
                bytes.reset();
                out.compress(Bitmap.CompressFormat.JPEG, 76, bytes);
            }
            return "data:image/jpeg;base64,"
                    + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            return null;
        } finally {
            if (out != null && out != bmp) {
                out.recycle();   // the scaled copy, not the crop
            }
        }
    }

    private static Bitmap decodeDataUrl(String url) {
        /* Capped and sampled (audit 0.99.16): a hostile or corrupt
           data URL must not allocate without limit for a
           thumbnail, and OOM is a no, not a crash. */
        if (!CircleCore.cropDataUrlOk(url)) {
            return null;
        }
        try {
            int comma = url.indexOf(',');
            byte[] bytes = Base64.decode(url.substring(comma + 1),
                    Base64.NO_WRAP);
            android.graphics.BitmapFactory.Options bounds =
                    new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || (long) bounds.outWidth * bounds.outHeight
                            > 16000000L) {
                return null;
            }
            android.graphics.BitmapFactory.Options opts =
                    new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = 1;
            while (bounds.outWidth / opts.inSampleSize > 512
                    || bounds.outHeight / opts.inSampleSize > 512) {
                opts.inSampleSize *= 2;
            }
            return android.graphics.BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.length, opts);
        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** The frozen screen's dim and the rainbow loop a finger draws. */
    private final class CircleDrawView extends View {
        private final Path path = new Path();
        private final List<Float> points = new ArrayList<Float>();
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);

        CircleDrawView(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(4));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            glow.setStyle(Paint.Style.STROKE);
            glow.setStrokeWidth(dp(10));
            glow.setStrokeCap(Paint.Cap.ROUND);
            glow.setStrokeJoin(Paint.Join.ROUND);
            glow.setColor(Color.argb(0x55, 0x7C, 0x5C, 0xFF));
        }

        void clearLoop() {
            path.reset();
            points.clear();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.argb(0x59, 0x05, 0x05, 0x0C));
            if (points.isEmpty()) {
                return;
            }
            if (stroke.getShader() == null && getWidth() > 0) {
                stroke.setShader(new LinearGradient(0, 0, getWidth(), 0,
                        new int[]{Color.rgb(0xFF, 0x5A, 0x5A),
                                Color.rgb(0xFF, 0xB2, 0x24),
                                Color.rgb(0x34, 0xD3, 0x99),
                                Color.rgb(0x4D, 0xA3, 0xFF),
                                Color.rgb(0x7C, 0x5C, 0xFF),
                                Color.rgb(0xF4, 0x72, 0xB6)},
                        null, Shader.TileMode.CLAMP));
            }
            canvas.drawPath(path, glow);
            canvas.drawPath(path, stroke);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    path.reset();
                    points.clear();
                    path.moveTo(x, y);
                    points.add(x);
                    points.add(y);
                    if (circlePanel != null) {
                        circlePanel.setVisibility(View.GONE);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (CircleCore.keepPoint(points, x, y, dp(2))) {
                        path.lineTo(x, y);
                        points.add(x);
                        points.add(y);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (CircleCore.keepPoint(points, x, y, 0)) {
                        points.add(x);
                        points.add(y);
                    }
                    path.close();
                    invalidate();
                    selectionDone(new ArrayList<Float>(points));
                    return true;
                default:
                    return true;
            }
        }
    }

    private int dp(int value) {
        return Math.round(value
                * getContext().getResources().getDisplayMetrics().density);
    }
}
