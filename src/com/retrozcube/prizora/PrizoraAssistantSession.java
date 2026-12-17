package com.retrozcube.prizora;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * The floating pill over whatever app the user is in.
 *
 * Native views only, and deliberately thin: the pill asks, the app
 * answers. Chat, streaming, models, attachments, dictation and live
 * talk already exist in one place with the user's chats and keys,
 * and a second copy of any of them inside an overlay window would be
 * a second thing to keep honest and a far likelier thing to wedge on
 * a real phone. So every button here is a clean, fast handoff into
 * the app -- the typed question is the only thing that happens in
 * the pill itself, and it is sent only because the user pressed
 * send in the pill.
 *
 * Nothing about the app underneath is read. Assist structure and
 * screenshot are disabled, and the callbacks below discard anything
 * a phone sends anyway without looking at it. On the lock screen the
 * pill says to unlock and does nothing else: no chats, no
 * microphone, no model.
 */
public class PrizoraAssistantSession extends VoiceInteractionSession {

    private static final int PILL = Color.rgb(0x15, 0x15, 0x24);
    private static final int EDGE = Color.rgb(0x33, 0x33, 0x4E);
    private static final int INK = Color.rgb(0xF2, 0xF0, 0xFA);
    private static final int FAINT = Color.rgb(0x9B, 0x97, 0xB5);
    private static final int VIOLET = Color.rgb(0x7C, 0x5C, 0xFF);
    private static final int CHIP = Color.rgb(0x22, 0x22, 0x38);

    private FrameLayout root;
    private LinearLayout pill;
    // The last ground the pill was placed on. A session is kept
    // around between invocations, and remembering the navigation
    // bar means the next rise starts in the right place even if
    // the phone is slow handing over fresh insets.
    private int systemLeft, systemRight, systemBottom = -1, keyboardBottom;
    private EditText input;
    private View micButton;
    private View sendButton;
    private View plusButton;
    private View liveButton;
    private LinearLayout actions;
    private boolean locked;

    public PrizoraAssistantSession(Context context) {
        super(context);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        setTheme(R.style.AssistantTheme);
        setDisabledShowContext(SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT);
        setUiEnabled(true);
    }

    // Screen context is not a feature here. If a phone hands any of
    // this over despite being told not to, it is dropped unread.
    @Override
    public void onHandleAssist(Bundle data, android.app.assist.AssistStructure structure,
                               android.app.assist.AssistContent content) { }

    @Override
    public void onHandleScreenshot(Bitmap screenshot) { }

    @Override
    public View onCreateContentView() {
        Context context = getContext();
        root = new FrameLayout(context);
        // A whisper of shade so the pill reads over a white app, and
        // a tap anywhere else puts it away and gives the app back.
        root.setBackgroundColor(Color.argb(0x33, 0x05, 0x05, 0x0C));
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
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

        // The spectrum line the app wears, thin.
        View spectrum = new View(context);
        GradientDrawable line = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(0x7C, 0x5C, 0xFF), Color.rgb(0x38, 0xBD, 0xF8),
                        Color.rgb(0x34, 0xD3, 0x99), Color.rgb(0xFB, 0xBF, 0x24),
                        Color.rgb(0xF4, 0x72, 0xB6)});
        line.setCornerRadius(dp(2));
        spectrum.setBackground(line);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        lineParams.leftMargin = dp(8);
        lineParams.rightMargin = dp(8);
        lineParams.bottomMargin = dp(6);
        pill.addView(spectrum, lineParams);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView plus = new TextView(context);
        plus.setText("+");
        plus.setTextColor(INK);
        plus.setTextSize(26);
        plus.setGravity(Gravity.CENTER);
        plus.setContentDescription("Attach or start a new chat");
        plusButton = plus;
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (locked) return;
                actions.setVisibility(actions.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
        });
        row.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));

        ImageView prism = new ImageView(context);
        prism.setImageResource(R.mipmap.ic_launcher_foreground);
        prism.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(prism, new LinearLayout.LayoutParams(dp(34), dp(34)));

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
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(input, inputParams);

        micButton = circle(context, R.drawable.ic_assistant_mic, VIOLET,
                "Ask by voice", new View.OnClickListener() {
                    @Override public void onClick(View v) { handOff("voice", null); }
                });
        row.addView(micButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

        sendButton = circle(context, R.drawable.ic_assistant_send, VIOLET,
                "Send", new View.OnClickListener() {
                    @Override public void onClick(View v) { ask(); }
                });
        sendButton.setVisibility(View.GONE);
        row.addView(sendButton, new LinearLayout.LayoutParams(dp(48), dp(48)));

        ImageView live = new ImageView(context);
        live.setImageResource(R.drawable.ic_assistant_live);
        live.setPadding(dp(8), dp(8), dp(8), dp(8));
        live.setContentDescription("Live talk");
        liveButton = live;
        live.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { handOff("live", null); }
        });
        row.addView(live, new LinearLayout.LayoutParams(dp(48), dp(48)));
        pill.addView(row);

        actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setVisibility(View.GONE);
        actions.setPadding(dp(4), dp(8), dp(4), dp(2));
        actions.addView(chip(context, "Attach photo or file",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { handOff("attach", null); }
                }));
        View gap = new View(context);
        actions.addView(gap, new LinearLayout.LayoutParams(dp(8), dp(1)));
        actions.addView(chip(context, "New chat", new View.OnClickListener() {
            @Override public void onClick(View v) { handOff("new-chat", null); }
        }));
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
        return root;
    }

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
                if (r - l != or - ol) {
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
            systemBottom = bars.bottom;
            keyboardBottom = keyboard.bottom;
        } else {
            systemLeft = insets.getSystemWindowInsetLeft();
            systemRight = insets.getSystemWindowInsetRight();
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
        }
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        KeyguardManager keyguard = (KeyguardManager)
                getContext().getSystemService(Context.KEYGUARD_SERVICE);
        locked = keyguard != null && keyguard.isKeyguardLocked();
        try {
            Window window = getWindow() == null ? null : getWindow().getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
                window.setGravity(Gravity.BOTTOM);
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
        if (input != null) {
            // Every invocation starts clean: a question half-typed
            // an hour ago in another app is not this question.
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
        if (pill != null) {
            pill.setAlpha(0f);
            pill.setTranslationY(dp(36));
            // Rise a frame later, once fresh insets have had their
            // chance to land, so the pill arrives at its real
            // place instead of rising and then jumping to it.
            pill.post(new Runnable() {
                @Override public void run() {
                    placePill();
                    pill.animate().alpha(1f).translationY(0f)
                            .setDuration(220).start();
                }
            });
        }
    }

    @Override
    public void onHide() {
        // Nothing to release -- no microphone, camera or recognizer
        // is ever opened in the pill -- but typed words do not linger
        // in a session Android may keep around.
        if (input != null) {
            input.setText("");
        }
        super.onHide();
    }

    @Override
    public void onLockscreenShown() {
        hide();
    }

    private void ask() {
        if (locked || input == null) {
            return;
        }
        String text = AssistantHandoff.capText(String.valueOf(input.getText()));
        if (text.length() == 0) {
            return;
        }
        handOff("ask", text);
    }

    /** Into the app, with a one-time token proving the pill sent it. */
    private void handOff(String kind, String text) {
        if (locked) {
            hide();
            return;
        }
        Intent intent = new Intent(getContext(), MainActivity.class);
        intent.setAction(AssistantHandoff.ACTION);
        intent.putExtra(AssistantHandoff.EXTRA_KIND, kind);
        if (text != null) {
            intent.putExtra(AssistantHandoff.EXTRA_TEXT, text);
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
                // Nothing sensible left to do but put the pill away.
            }
        }
        hide();
    }

    private void syncButtons() {
        if (micButton == null) {
            return;
        }
        boolean typed = input != null
                && String.valueOf(input.getText()).trim().length() > 0;
        micButton.setVisibility(typed ? View.GONE : View.VISIBLE);
        sendButton.setVisibility(typed ? View.VISIBLE : View.GONE);
        float alpha = locked ? 0.35f : 1f;
        micButton.setAlpha(alpha);
        liveButton.setAlpha(alpha);
        plusButton.setAlpha(alpha);
    }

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

    private TextView chip(Context context, String label,
                          View.OnClickListener onClick) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextColor(INK);
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(16), dp(10), dp(16), dp(10));
        chip.setBackground(rounded(CHIP, EDGE, dp(20)));
        chip.setOnClickListener(onClick);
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

    private int dp(int value) {
        return Math.round(value
                * getContext().getResources().getDisplayMetrics().density);
    }
}
