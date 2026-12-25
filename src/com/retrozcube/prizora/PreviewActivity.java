package com.retrozcube.prizora;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Sealed preview for model-generated HTML.
 *
 * This is a separate Activity with its own WebView on purpose. A JavaScript
 * bridge attached to a WebView is also visible to iframes inside that
 * WebView, so previewing model code in an iframe of the main app could let
 * that code reach window.PrizoraNative (and, through it, make requests the
 * app would sign with the user's keys). Here there is no bridge at all:
 * no JavaScript interface is attached to this WebView, ever.
 *
 * The page is loaded with no base URL (an opaque, throwaway origin), file
 * and content access are off, DOM storage and databases are off, cookies
 * from other sites are refused, camera/microphone/geolocation are denied,
 * pop-ups are off, and the top frame cannot navigate away. Public web
 * subresources still load, so a preview can use a CDN script, font or
 * image -- but requests to this phone, the local network, link-local and
 * Tailscale addresses are blocked, so preview code cannot probe the
 * user's own servers either. Android never hands ws/wss or WebRTC to
 * shouldInterceptRequest, so since 0.5.2 the preview document itself
 * carries a CSP that allows connect-src over http/https only (where
 * this filter judges every address) and removes the WebRTC
 * constructors; sockets in a preview say plainly why they are off.
 * What it has is exactly the HTML it was given.
 *
 * 0.3.0: reload / copy / save, and a console error strip. Errors are
 * heard natively in onConsoleMessage (the page's own error hook reports
 * through console.error) -- still no bridge in either direction. "Ask
 * model to fix" returns the error text to MainActivity as an activity
 * result, which puts it in the chat composer for the user to review;
 * nothing is ever sent for them, and the page cannot trigger it.
 */
public class PreviewActivity extends Activity {

    private static final int BACKGROUND = Color.rgb(0x0B, 0x0B, 0x12);
    private static final int BAR = Color.rgb(0x15, 0x15, 0x20);
    private static final int TEXT = Color.rgb(0xE8, 0xE8, 0xF0);
    private static final int MUTED = Color.rgb(0xA6, 0xA6, 0xB8);

    /**
     * Hand-off from MainActivity. Preview HTML can be far larger than the
     * ~1 MB binder transaction limit an Intent extra has to fit in (shared
     * with everything else in flight, so it can fail well below that), so
     * it never goes in an Intent. Set on the UI thread just before this
     * Activity is started, taken and cleared in onCreate, so the HTML is
     * not kept alive in a static field after it has been loaded.
     */
    private static String pendingHtml;
    /** The model's original code block (0.4.2), so Copy code copies
     *  that -- not Prizora's wrapped preview document with its hook,
     *  demo markup and console pane. Same hand-off, same clearing. */
    private static String pendingSource;

    static void setPendingHtml(String html, String source) {
        pendingHtml = html;
        pendingSource = source;
    }

    static void clearPendingHtml() {
        pendingHtml = null;
        pendingSource = null;
    }

    static final String EXTRA_FIX_ERRORS = "com.retrozcube.prizora.FIX_ERRORS";
    private static final int REQUEST_SAVE_PREVIEW = 3001;
    private static final int MAX_ERRORS = 20;

    private WebView webView;
    private String html;
    private String sourceCode;
    private final List<String> errors = new ArrayList<String>();
    private LinearLayout errorStrip;
    private LinearLayout errorDetails;
    private Button errorSummary;
    private TextView errorText;
    private boolean errorsOpen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        html = pendingHtml;
        sourceCode = pendingSource;
        pendingHtml = null; // cleared once taken, whatever happens next
        pendingSource = null;

        webView = new WebView(this);
        webView.setBackgroundColor(BACKGROUND);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true); // the point of a preview; it is sandboxed
        s.setDomStorageEnabled(false);
        s.setDatabaseEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        // No shared HTTP cache with the app, and nothing of the preview's
        // kept around for the next one.
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);

        // CookieManager is app-wide; refusing other sites' cookies for this
        // WebView keeps preview subresources out of it.
        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false);
        } catch (Exception ignored) { }

        // Deliberately no bridge of any kind, no download listener, and the
        // default file chooser (which shows nothing) is left in place.
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                request.deny(); // camera, microphone, anything else: no
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                // Native-side hearing only: no interface is exposed to
                // the page, so this cannot become a way back in.
                if (message != null
                        && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    final String text = message.message() == null ? ""
                            : message.message().trim();
                    if (text.length() > 0) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() { addError(text); }
                        });
                    }
                }
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    WebResourceRequest request) {
                // Same-page anchors only. A link, redirect or script in the
                // preview must not navigate this sealed screen to a real
                // site, or bounce the user into another app.
                String url = request.getUrl() == null ? "" : request.getUrl().toString();
                return !url.startsWith("about:blank");
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                                                              WebResourceRequest request) {
                // Covers what shouldOverrideUrlLoading does not: POST
                // navigations, redirects, and every subresource.
                return isBlocked(request) ? blocked() : null;
            }
        });

        setContentView(buildLayout());

        if (html == null || html.trim().length() == 0) {
            // Android recreated this screen after the HTML was taken (for
            // example the process was reclaimed in the background). Say so
            // rather than showing a blank page; the chat still has the code.
            html = "<!doctype html><html><head><meta charset=\"utf-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                    + "</head><body style=\"background:#0b0b12;color:#e8e8f0;"
                    + "font-family:sans-serif;padding:24px;line-height:1.5\">"
                    + "<p>This preview is no longer loaded.</p>"
                    + "<p style=\"color:#a6a6b8\">Go back and tap Preview again.</p>"
                    + "</body></html>";
        }
        // Null base URL: an opaque origin with no relationship to the app's
        // own pages, so there is no storage or same-origin reach to share.
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private Button barButton(String text, String description, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(TEXT);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setBackgroundColor(Color.rgb(0x1E, 0x1E, 0x30));
        button.setMinHeight(dp(48));
        button.setContentDescription(description);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(4), dp(4), dp(4), dp(8));
        button.setLayoutParams(params);
        button.setOnClickListener(onClick);
        return button;
    }

    private void addError(String text) {
        String trimmed = text.length() > 500 ? text.substring(0, 500) + "\u2026" : text;
        if (!errors.isEmpty() && errors.get(errors.size() - 1).equals(trimmed)) {
            return; // a loop shouting the same error is one error
        }
        if (errors.size() >= MAX_ERRORS) {
            return;
        }
        errors.add(trimmed);
        updateErrorStrip();
    }

    private String joinedErrors() {
        StringBuilder out = new StringBuilder();
        for (String error : errors) {
            if (out.length() > 0) out.append('\n');
            out.append(error);
        }
        return out.toString();
    }

    private void updateErrorStrip() {
        if (errorStrip == null) return;
        errorStrip.setVisibility(errors.isEmpty() ? View.GONE : View.VISIBLE);
        errorSummary.setText("\u26a0 " + errors.size()
                + (errors.size() == 1 ? " error" : " errors")
                + (errorsOpen ? "  \u25be" : "  \u2014 tap to see"));
        errorText.setText(joinedErrors());
        errorDetails.setVisibility(errorsOpen && !errors.isEmpty()
                ? View.VISIBLE : View.GONE);
    }

    private void copyToClipboard(String label, String text, String toast) {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SAVE_PREVIEW || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        OutputStream out = null;
        try {
            out = getContentResolver().openOutputStream(data.getData());
            if (out == null) throw new Exception("no stream");
            String toSave = sourceCode != null
                    && sourceCode.trim().length() > 0 ? sourceCode : html;
            out.write((toSave == null ? "" : toSave).getBytes("UTF-8"));
            Toast.makeText(this, "Code saved", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "That preview could not be saved.",
                    Toast.LENGTH_SHORT).show();
        } finally {
            if (out != null) {
                try { out.close(); } catch (Exception ignored) { }
            }
        }
    }

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(BAR);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(16), dp(6), dp(8), 0);

        TextView title = new TextView(this);
        title.setText("Preview \u2014 sealed from Prizora, public internet can load");
        title.setTextColor(TEXT);
        title.setTextSize(14);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(title);

        Button close = new Button(this);
        close.setText("Close");
        close.setTextColor(MUTED);
        close.setTextSize(14);
        close.setAllCaps(false);
        close.setBackgroundColor(Color.TRANSPARENT);
        close.setMinHeight(dp(48));
        close.setMinWidth(dp(64));
        close.setContentDescription("Close preview");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        titleRow.addView(close);
        bar.addView(titleRow);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(8), 0, dp(8), 0);
        actions.addView(barButton("\u21bb Reload", "Run the preview again",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                errors.clear();
                errorsOpen = false;
                updateErrorStrip();
                if (webView != null && html != null) {
                    webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
                }
            }
        }));
        actions.addView(barButton("Copy code", "Copy the preview code",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                // The original block, never the wrapped document.
                copyToClipboard("Prizora code",
                        sourceCode != null && sourceCode.length() > 0 ? sourceCode
                                : (html == null ? "" : html),
                        "Code copied");
            }
        }));
        actions.addView(barButton("Save", "Save the preview as an HTML file",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/html");
                intent.putExtra(Intent.EXTRA_TITLE, "prizora-preview.html");
                try {
                    startActivityForResult(intent, REQUEST_SAVE_PREVIEW);
                } catch (Exception e) {
                    Toast.makeText(PreviewActivity.this,
                            "No app on this phone can save that file.",
                            Toast.LENGTH_SHORT).show();
                }
            }
        }));
        bar.addView(actions);
        root.addView(bar);

        webView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(webView);

        // Console errors, out of the way until there are any.
        errorStrip = new LinearLayout(this);
        errorStrip.setOrientation(LinearLayout.VERTICAL);
        errorStrip.setBackgroundColor(Color.rgb(0x2A, 0x14, 0x1C));
        errorStrip.setVisibility(View.GONE);

        errorSummary = new Button(this);
        errorSummary.setTextColor(Color.rgb(0xFF, 0xC4, 0xC4));
        errorSummary.setTextSize(14);
        errorSummary.setAllCaps(false);
        errorSummary.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        errorSummary.setBackgroundColor(Color.TRANSPARENT);
        errorSummary.setMinHeight(dp(52));
        errorSummary.setPadding(dp(16), 0, dp(16), 0);
        errorSummary.setContentDescription("Show preview errors");
        errorSummary.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                errorsOpen = !errorsOpen;
                updateErrorStrip();
            }
        });
        errorStrip.addView(errorSummary);

        errorDetails = new LinearLayout(this);
        errorDetails.setOrientation(LinearLayout.VERTICAL);
        errorDetails.setVisibility(View.GONE);
        errorText = new TextView(this);
        errorText.setTextColor(Color.rgb(0xFF, 0xD9, 0xD9));
        errorText.setTextSize(13);
        errorText.setPadding(dp(16), dp(4), dp(16), dp(8));
        errorText.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(130)));
        scroll.addView(errorText);
        errorDetails.addView(scroll);

        LinearLayout errorActions = new LinearLayout(this);
        errorActions.setOrientation(LinearLayout.HORIZONTAL);
        errorActions.setPadding(dp(8), 0, dp(8), 0);
        errorActions.addView(barButton("Ask model to fix",
                "Put this error in the chat message box to review and send",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                // The user's tap, an activity result, and nothing else:
                // MainActivity drops the text in the composer unsent.
                Intent result = new Intent();
                result.putStringArrayListExtra(EXTRA_FIX_ERRORS,
                        new ArrayList<String>(errors));
                setResult(RESULT_OK, result);
                finish();
            }
        }));
        errorActions.addView(barButton("Copy error", "Copy the error text",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                copyToClipboard("Preview error", joinedErrors(), "Error copied");
            }
        }));
        errorDetails.addView(errorActions);
        errorStrip.addView(errorDetails);
        root.addView(errorStrip);
        return root;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        // Always back to the chat. The preview cannot navigate anywhere, so
        // walking its anchor history first would only feel like back is
        // broken.
        finish();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            // Stop timers, media and any in-flight requests before the
            // WebView goes, so preview code does not outlive the screen.
            try { webView.stopLoading(); } catch (Exception ignored) { }
            try { webView.loadUrl("about:blank"); } catch (Exception ignored) { }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Request filter
    // ------------------------------------------------------------------

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked",
                null, new ByteArrayInputStream(new byte[0]));
    }

    private static boolean isBlocked(WebResourceRequest request) {
        Uri uri = request == null ? null : request.getUrl();
        if (uri == null) {
            return true;
        }
        String scheme = uri.getScheme() == null ? ""
                : uri.getScheme().toLowerCase(Locale.US);
        if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob")) {
            return false; // the page itself and things it built in memory
        }
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return true; // file, content, intent, and anything invented later
        }
        if (request.isForMainFrame()) {
            return true; // the preview is one page; it does not go anywhere
        }
        return isPrivateHost(uri.getHost());
    }

    /**
     * This phone, the LAN, and the user's own private networks. Hostnames
     * are checked by name and IP literals by range; names are deliberately
     * not resolved here (that would be a DNS lookup per request, and the
     * answer could change before the real request). Public CDNs, fonts and
     * images are unaffected.
     */
    private static boolean isPrivateHost(String host) {
        if (host == null || host.length() == 0) {
            return true;
        }
        String h = host.toLowerCase(Locale.US);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.length() == 0) {
            return true;
        }
        if (h.indexOf(':') >= 0) {
            return isPrivateIpv6(h);
        }
        int[] v4 = parseIpv4(h);
        if (v4 != null) {
            return isPrivateIpv4(v4[0], v4[1], v4[2]);
        }
        if (h.indexOf('.') < 0) {
            return true; // a bare name is a LAN / MagicDNS short name, or a
                         // numeric IP in disguise; no public host looks like this
        }
        return h.equals("localhost") || h.endsWith(".localhost")
                || h.endsWith(".local") || h.endsWith(".internal")
                || h.endsWith(".home.arpa") || h.endsWith(".ts.net");
    }

    private static int[] parseIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.length() == 0 || part.length() > 3) {
                return null;
            }
            for (int j = 0; j < part.length(); j++) {
                if (!Character.isDigit(part.charAt(j))) {
                    return null;
                }
            }
            out[i] = Integer.parseInt(part);
            if (out[i] > 255) {
                return null;
            }
        }
        return out;
    }

    private static boolean isPrivateIpv4(int a, int b, int c) {
        return a == 0 || a == 10 || a == 127          // this network, private, loopback
                || (a == 169 && b == 254)             // link-local
                || (a == 172 && b >= 16 && b <= 31)   // private
                || (a == 192 && b == 168)             // private
                || (a == 192 && b == 0 && (c == 0 || c == 2))
                || (a == 100 && b >= 64 && b <= 127)  // CGNAT, which is Tailscale
                || (a == 198 && (b == 18 || b == 19)) // benchmarking
                || (a == 198 && b == 51 && c == 100)  // TEST-NET-2
                || (a == 203 && b == 0 && c == 113)   // TEST-NET-3
                || a >= 224;                          // multicast and reserved
    }

    private static boolean isPrivateIpv6(String host) {
        String h = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1) : host;
        // An IPv4-mapped address is judged by the address inside it.
        int lastColon = h.lastIndexOf(':');
        if (lastColon >= 0 && h.indexOf('.') > lastColon) {
            int[] v4 = parseIpv4(h.substring(lastColon + 1));
            if (v4 != null) {
                return isPrivateIpv4(v4[0], v4[1], v4[2]);
            }
        }
        return h.equals("::") || h.equals("::1")
                || h.startsWith("::ffff:")
                || h.startsWith("fc") || h.startsWith("fd")          // unique local
                || h.startsWith("fe8") || h.startsWith("fe9")        // link-local
                || h.startsWith("fea") || h.startsWith("feb")
                || h.startsWith("ff");                                // multicast
    }
}
