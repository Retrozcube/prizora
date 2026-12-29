package com.retrozcube.prizora;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Base64;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLException;

/**
 * Prizora native shell: one full-screen WebView plus a native HTTP bridge.
 *
 * The bundled web app (assets/index.html) does all UI and provider logic.
 * HTTP goes through window.PrizoraNative so there is no CORS at all, which
 * is what lets it talk to local llama.cpp / Ollama / Unsloth servers and to
 * cloud providers alike.
 *
 * Bridge contract:
 *   PrizoraNative.request(id, method, url, headersJson, body, stream)
 *   PrizoraNative.cancel(id)
 * Events are delivered on the UI thread as:
 *   window.__prizoraEvent(id, type, payloadBase64)
 * where payloadBase64 is Base64 (NO_WRAP) of the UTF-8 payload bytes and
 * type is one of:
 *   "status"  payload JSON, e.g. {"status":200,"headers":{...}} -- a
 *            whitelist of response headers, lowercased (content-type,
 *            mcp-session-id, mcp-protocol-version, www-authenticate,
 *            location, retry-after), added in 0.4.0 for MCP plugins
 *   "data"    raw text chunk (streaming: as it arrives, newlines included)
 *   "end"     payload ""
 *   "error"   payload is a human-readable message
 * HTTP error statuses still send status + body data + end; JS decides.
 *
 * Native device contract (0.2.0), same window.PrizoraNative object:
 *   hasPermission(name) -> boolean        name: "audio"|"camera"|"notifications"
 *   requestPermission(name)
 *   speechStart(sessionId) / speechStop() / speechCancel()
 *   ttsInit() / ttsSpeak(id, text, rate, voiceName) / ttsStop()
 *   voiceServerSpeak(id, text, configJson) / voiceServerStop()
 *            (0.11.1) the user's own voice server, same tts events
 *            with "server":true; ttsStop() stops both voices
 *   keepAwake(boolean) / shareText(title, text)
 *   saveTextFile(filename, mime, text) / copyText(text) -> boolean
 *   savePdf(titleHint, markdown) / sharePdf(titleHint, markdown)
 *            (0.11.9) a reply as a real PDF, made on the phone:
 *            save goes to Downloads, share to the system chooser;
 *            both answer on the "file" channel
 *   previewPdf(titleHint, markdown) (0.11.11) the same PDF in an
 *            in-app viewer first, nothing saved; Save/Share tapped
 *            there come back here and run as above
 *   appAction(actionJson) -> "ok" | plain reason (0.11.13) one
 *            tap-to-confirm app action (calendar/maps/alarm/timer/
 *            text draft/dialer/open app/share); validated again in
 *            AppActionCore before any intent is built
 *   exportFile(kind, action, titleHint, markdown, exportId)
 *            (0.11.12) the same three actions for kind
 *            "pdf"|"docx"|"xlsx": a real Word document or
 *            spreadsheet made on the phone, saved to Downloads or
 *            shared; preview shows the spreadsheet as a table and
 *            the Word doc through the PDF viewer. One export at a
 *            time, held until its terminal "file" result, which
 *            echoes exportId (0.99.12)
 *   makeApk(name, html, internet, apkId) (0.99.76) one HTML page
 *            packaged into a real installable .apk on this phone
 *            (ApkMaker + the blank shell asset), saved to
 *            Downloads; installMadeApk() / shareMadeApk() act on
 *            the last one made. Answers on the "apk" channel:
 *            "progress" {"stage"} then "done" {"name","fileName",
 *            "packageName","size","savedToDownloads"} or "error"
 *            {"message"}, echoing apkId
 *   storageRead/Write/Delete/List/Size/ReadBase64/WriteBase64/Info
 *            (0.5.0) app-private files under prizora-data/, atomic
 *            writes with a .bak of the previous copy; paths validated
 *            here, never trusted. shareBackupFile(text) shares one
 *            fixed backup file through the system chooser
 *   notify(title, body) / appVersion() -> String
 *   previewHtml(html) -> boolean  model-generated HTML in PreviewActivity,
 *            a separate WebView with no bridge attached (a bridge on this
 *            WebView would also be visible to an iframe inside it, so
 *            preview code must never be iframed into the app page)
 * Device events are delivered on the UI thread as:
 *   window.__prizoraNativeEvent(channel, type, payloadBase64)
 * where the payload is Base64 (NO_WRAP) UTF-8 JSON, exactly like HTTP events:
 *   "permission" "result"  {"name":...,"granted":bool}
 *   "speech" "ready" {} | "partial"/"final" {"session":id,"text":...}
 *            "level" {"session":id,"rms":float} | "end" {"session":id}
 *            "error" {"session":id,"code":int,"message":...,"restartable":bool}
 *            Terminal per session is "final" then "end", or one "error";
 *            speechCancel() is silent.
 *   "tts" "voices" {"ready":bool,"voices":[{"name","label","locale","network"}]}
 *         "start"/"done" {"id":...} | "error" {"id":...,"message":...}
 *         ttsStop() flushes silently (no done for flushed utterances).
 *   "file" "saved" {"name":...} | "shared" {} | "cancelled" {}
 *          | "error" {"message":...} -- exports add "exportId"
 *   "preview" "fix" {"errors":[...]}  the user tapped "Ask model to fix"
 *            in the sealed preview; JS drops it in the composer, unsent
 * In-app updates (0.2.7), same window.PrizoraNative object:
 *   appVersion() -> String   the installed versionName, from the package
 *   canInstallUpdates() -> boolean   "install unknown apps" allowed?
 *   openInstallSettings() -> boolean that system setting, for this app
 *   downloadUpdate(url, expectedSize, expectedVersion) / cancelUpdateDownload()
 *   installUpdate() -> "ok" | "permission" | "missing" | "error"
 *   "update" "progress" {"percent":int (-1 unknown),"downloaded":n,"total":n}
 *            "done" {"size":n} | "error" {"message":...,"cancelled":bool}
 * The check itself is one ordinary bridge GET from JS (GitHub's latest
 * release, nothing about the user in it); the DOWNLOAD is native and does
 * not trust JS: only an https APK under this project's own GitHub release
 * downloads, redirects only within GitHub's asset hosts, size verified,
 * and the file must really be a newer build of this package before the
 * installer ever sees it. Android then has the last word: an update not
 * signed with this app's key is rejected by the system, whatever we do.
 * Share, attachments and shortcuts (0.7.0), same object again:
 *   incomingReady()        JS is up; flush shares that cold-started us
 *   pickFiles()            the system picker, several files at once
 *   pickPhotos()           the photo picker, read natively (0.9.1)
 *   pinShortcut(kind)      "asked" | "unsupported" (home-screen pin)
 *   "incoming" "share"     {"text","subject","files","photos","errors"}
 *            "shortcut"  {"action":"new-chat"|"live"}
 *   "attachments" "working" {"count"} | "picked" {files,photos,errors}
 *                 "cancelled" {} | "error" {"message"}
 * A file entry is metadata only -- its text is already in
 * attachments/<hash>.txt and photos in media/ -- so a book never
 * crosses the bridge. Extraction is on this phone (FileExtract,
 * PdfText); a PDF with no readable text also carries pagePhotos,
 * rendered here, for the user to choose instead. Nothing shared is
 * ever auto-sent, and the original file is never kept.
 * Default digital assistant (0.8.0), same object again:
 *   assistantStatus() -> JSON {"state":"prizora"|"other"|"none"|
 *            "unknown","current":label} -- RoleManager where it
 *            exists, Settings.Secure where it does not, and
 *            "unknown" said plainly rather than guessed
 *   openAssistantSettings() -> "default-apps"|"voice-input"|
 *            "settings"|"error"
 *   "incoming" "assistant" {"action":"ask"|"staged"|"voice"|"live"|
 *            "attach"|"new-chat"|"open-chat"|"open-live"|"setup",
 *            "text":...,"chatId":...}
 *            Only a tap in the pill can produce anything but
 *            "staged": see AssistantHandoff for the one-time token.
 *   assistantActiveChats() -> JSON [chatId]  (0.9.0) chats a dialog
 *            over another app still has open, so JS adopts only the
 *            waiting ones from assistant/ and never one mid-reply
 *   "incoming" "assistant-sync" {}  the app came back to the front
 * Camera/microphone for WebView getUserMedia are granted in
 * WebChromeClient.onPermissionRequest only when the matching Android runtime
 * permission is already granted, so JS asks via requestPermission first.
 */
public class MainActivity extends Activity {

    private static final String ASSET_URL = "file:///android_asset/index.html";
    private static final int BACKGROUND = Color.rgb(0x0B, 0x0B, 0x12);
    private static final int REQUEST_FILE_CHOOSER = 1001;
    private static final int REQUEST_SAVE_FILE = 1002;
    private static final int REQUEST_PREVIEW = 1003;
    private static final int REQUEST_PICK_FILES = 1004;
    private static final int REQUEST_PICK_PHOTOS = 1005;
    private static final int REQUEST_PDF_PREVIEW = 1006;
    private static final int REQUEST_PERMISSION_AUDIO = 2001;
    private static final int REQUEST_PERMISSION_CAMERA = 2002;
    private static final int REQUEST_PERMISSION_NOTIFICATIONS = 2003;
    private static final int REQUEST_PHONE_BASE = 2100;
    private static final String NOTIFICATION_CHANNEL_ID = "prizora_replies";

    private WebView webView;
    /* WebView media gesture tokens + serialized permission asks
       (audit 0.99.16). UI thread only. */
    private final java.util.Map<String, Long> mediaGestures =
            new java.util.HashMap<String, Long>();
    private String permissionAsking;
    private final java.util.ArrayDeque<String> permissionQueue =
            new java.util.ArrayDeque<String>();
    private ValueCallback<Uri[]> fileChooserCallback;
    private final HttpBridge bridge = new HttpBridge();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // Speech recognition state. Confined to the UI thread (SpeechRecognizer
    // requires it); speechGeneration makes callbacks from a destroyed
    // recognizer recognisably stale.
    private SpeechRecognizer speechRecognizer;
    private String speechSession;
    private int speechGeneration;
    private boolean speechFinished = true;
    private long speechDestroyedAt;
    private long speechLastLevelAt;
    private String speechLastPartial;

    // Text-to-speech state. Setup and queueing happen on the UI thread;
    // UtteranceProgressListener callbacks arrive on other threads, hence the
    // concurrent utterance map.
    private TextToSpeech tts;
    private int ttsGeneration;
    private boolean ttsReady;
    private boolean ttsInitializing;
    private Voice ttsDefaultVoice;
    private final Map<String, Voice> ttsVoicesByName = new HashMap<String, Voice>();
    private final List<PendingSpeech> ttsPending = new ArrayList<PendingSpeech>();
    private final ConcurrentHashMap<String, Utterance> ttsUtterances =
            new ConcurrentHashMap<String, Utterance>();
    private final AtomicInteger ttsCounter = new AtomicInteger();
    // The user's own voice server (0.11.1), made on first use.
    private VoiceServer voiceServer;

    // One Storage Access Framework save at a time (UI thread).
    private boolean savePending;
    private String pendingSaveName;
    private String pendingSaveText;
    private byte[] pendingSaveBytes;

    // The reply behind the PDF preview on screen (0.11.11), so Save
    // or Share tapped in the viewer runs on the same document.
    private String pendingPdfTitleHint;
    private String pendingPdfMarkdown;
    // Which export kind the preview on screen is for (0.11.12):
    // "pdf", "docx" or "xlsx", so Save in the viewer saves that kind.
    private String pendingExportKind;
    /* One export at a time, held until its terminal result --
       saved, shared, cancelled or error -- however long the
       preview stays open. The JS guard used to be a 4-second
       timer, so a slow preview let a second export start and
       the two could cross documents (audit 0.99.12). The id is
       JS's, echoed in the terminal payload so a stale result
       cannot clear a newer operation's guard. */
    private boolean exportInFlight;
    private String exportFlightId;
    private boolean pendingSaveIsExport;

    // Make APK (0.99.76): one packaging at a time, and the last
    // made app's share token so Install/Share act on that file.
    private boolean apkInFlight;
    private String apkFlightId;
    private String lastMadeApkToken;
    private String lastMadeApkName;

    // UI thread only (notifyNative is posted there).
    private int lastNotificationId;

    // One update download at a time, on its own thread. Static
    // (batch 4): an activity recreate must not lose the guard, the
    // cancel flag, or the expected version while the download
    // thread from the previous instance is still running.
    private static final AtomicBoolean updateDownloading =
            new AtomicBoolean(false);
    private static final AtomicBoolean updateCancelRequested =
            new AtomicBoolean(false);
    private static volatile HttpURLConnection updateConnection;
    // The release version JS asked for, so the APK that arrives can be
    // cross-checked against the tag that promised it (0.6.0). Also
    // persisted beside the APK, so install after a process death
    // still knows which version was offered.
    private static volatile String updateExpectedVersion;

    private static class PendingSpeech {
        final String id;
        final String text;
        final double rate;
        final String voiceName;

        PendingSpeech(String id, String text, double rate, String voiceName) {
            this.id = id;
            this.text = text;
            this.rate = rate;
            this.voiceName = voiceName;
        }
    }

    /** One engine utterance: a long ttsSpeak may be split into several. */
    private static class Utterance {
        final String groupId;   // unique per ttsSpeak call
        final String publicId;  // the id JS supplied
        final boolean first;
        final boolean last;

        Utterance(String groupId, String publicId, boolean first, boolean last) {
            this.groupId = groupId;
            this.publicId = publicId;
            this.first = first;
            this.last = last;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = createMainWebView();
        clearStaleUpdate();
        // Share files prune on startup too (batch 4), not only when
        // the next share happens to be made.
        final android.content.Context appContext =
                getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                // Application context (batch 21): a background
                // thread must not keep this Activity -- and its
                // WebView -- alive for its whole run.
                UpdateProvider.pruneShareDir(appContext, null);
            }
        }, "prizora-share-prune").start();
        sweepPreviewCache();
        sweepPendingDownloads();


        setContentView(webView);

        if (savedInstanceState == null) {
            webView.loadUrl(ASSET_URL);
        } else {
            webView.restoreState(savedInstanceState);
            if (webView.getUrl() == null) {
                webView.loadUrl(ASSET_URL);
            }
        }
        if (savedInstanceState == null) {
            // A share or shortcut that started the app. Only on a
            // fresh create: a recreation carries the same intent,
            // and sharing the same PDF into a second new chat
            // because Android rebuilt us would be a bug, not a feature.
            handleIncomingIntent(getIntent());
        }
    }

    /** The one configured main WebView. Also used to replace one
     *  whose render process died (batch 15), so the replacement
     *  carries exactly the same settings, bridge and clients. */
    private WebView createMainWebView() {
        final WebView view = new WebView(this);
        view.setBackgroundColor(BACKGROUND);
        view.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // No HTTP cache (0.99.64): the page is a bundled asset and
        // every API call goes through the native bridge, so the
        // default Chromium cache only grew renderer memory that
        // clearing a chat never gave back.
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setDatabaseEnabled(true);
        // Prizora itself never zooms (0.4.1). Zoom was already off here,
        // yet a pinch still magnified the whole app on a real phone, so
        // the page locks it too (viewport user-scalable=no,
        // touch-action:pan-x pan-y, multi-touch moves withheld in JS).
        // Overview mode goes off as well: the page is device-width by
        // design and must never be rescaled to fit. The one zoomable
        // thing is the live camera preview, which handles its own
        // pinch; PreviewActivity is a separate WebView and keeps zoom
        // for inspecting a creation, which cannot zoom Prizora.
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(true);       // needed to load the bundled asset
        s.setAllowContentAccess(true);    // file-picker results
        // Camera preview starts from JS after a permission round-trip, so
        // media must not need a fresh user gesture.
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        // Explicitly off, not just left at the default: the native bridge
        // is the network path, and the bundled page (one self-contained
        // asset, so it needs no other file) gets no reach into other files
        // or origins. File/content access above stay on only so the asset
        // itself loads and photo-picker results can be read; DOM storage,
        // localStorage and getUserMedia are unaffected by these two.
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);

        view.addJavascriptInterface(bridge, "PrizoraNative");
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                // Only the bundled page itself may load in this
                // WebView -- it holds the native bridge (batch 12:
                // a bare android_asset/ or about: prefix was wider
                // than the one page the app ships).
                if (url.equals("file:///android_asset/index.html")
                        || url.startsWith("file:///android_asset/index.html#")
                        || url.startsWith("file:///android_asset/index.html?")
                        || url.equals("about:blank")) {
                    return false;
                }
                // External links (docs, model pages, ...) open in the
                // browser instead of replacing the app -- but only
                // the schemes markdown is allowed to produce. Any
                // other scheme (intent:, tel:, sms:, file:, content:,
                // market:) stays put: a rendered link must never be
                // able to fire an arbitrary app intent.
                String scheme = request.getUrl().getScheme();
                if (scheme != null
                        && (scheme.equalsIgnoreCase("http")
                            || scheme.equalsIgnoreCase("https")
                            || scheme.equalsIgnoreCase("mailto"))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse(url)));
                    } catch (Exception ignored) {
                        // No app can handle it; stay put rather than
                        // blank the app.
                    }
                }
                return true;
            }

            @Override
            public boolean onRenderProcessGone(WebView gone,
                                               RenderProcessGoneDetail detail) {
                // The renderer died (batch 15): without this the
                // whole app process dies with it -- PreviewActivity
                // already survived this, the main screen did not.
                // Chats live in files, drafts and staged attachments
                // ride on their chat, and a reply that was streaming
                // is marked interrupted on reload, so a fresh
                // WebView over the same data is the honest recovery.
                // In-flight bridge events for the dead page are
                // ignored by the new page (unknown request ids).
                if (gone == webView && !isFinishing() && !isDestroyed()) {
                    if (fileChooserCallback != null) {
                        try { fileChooserCallback.onReceiveValue(null); }
                        catch (Exception ignored) { }
                        fileChooserCallback = null;
                    }
                    mediaGestures.clear();
                    /* Everything the dead page owned stops with it
                       (batch 21): the microphone, the voice, the
                       keep-screen-on flag, in-flight HTTP and any
                       queued permission asks belonged to a page
                       that no longer exists, and the fresh page
                       knows nothing of them -- a recognizer left
                       listening or a screen kept awake for a
                       live talk that died with the renderer is
                       exactly the leak this replaces. Shares and
                       resume syncs queue again until the new
                       page says it is ready, so nothing arriving
                       during the reload is evaluated into a page
                       with no handler yet. */
                    cancelSpeech();
                    stopTts();
                    try {
                        getWindow().clearFlags(WindowManager
                                .LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } catch (Exception ignored) { }
                    bridge.cancelAll();
                    permissionAsking = null;
                    permissionQueue.clear();
                    synchronized (incomingQueue) {
                        incomingJsReady = false;
                    }
                    WebView fresh = createMainWebView();
                    webView = fresh;
                    setContentView(fresh);
                    try { gone.destroy(); } catch (Exception ignored) { }
                    fresh.loadUrl(ASSET_URL);
                }
                return true;
            }
        });

        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileChooserCallback != null) {
                    fileChooserCallback.onReceiveValue(null);
                }
                fileChooserCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        // Photo attachments: let the picker return several
                        // images at once. createIntent() sets this on current
                        // WebViews, but not every version has, and parseResult
                        // already understands ClipData results.
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    }
                    startActivityForResult(intent, REQUEST_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    fileChooserCallback = null;
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                if (isFinishing() || isDestroyed()) {
                    request.deny();
                    return;
                }
                // getUserMedia (camera preview/snapshot, mic).
                // Three gates (audit 0.99.16): the bundled asset
                // origin only, a fresh media gesture the UI just
                // recorded for that resource, and the Android
                // runtime permission already granted. Anything
                // else -- another origin, a stray script ask with
                // no tap behind it -- is denied outright.
                String origin = request.getOrigin() == null ? ""
                        : request.getOrigin().toString();
                boolean ownOrigin = origin.startsWith(
                        "file:///android_asset")
                        || "file://".equals(origin);
                List<String> granted = new ArrayList<String>();
                String[] wanted = request.getResources();
                if (ownOrigin && wanted != null) {
                    for (String resource : wanted) {
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)
                                && hasNamedPermission("camera")
                                && consumeMediaGesture("camera")) {
                            granted.add(resource);
                        } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)
                                && hasNamedPermission("audio")
                                && consumeMediaGesture("audio")) {
                            granted.add(resource);
                        }
                        // Protected media id, MIDI, anything future: not granted.
                    }
                }
                if (granted.isEmpty()) {
                    request.deny();
                } else {
                    request.grant(granted.toArray(new String[granted.size()]));
                }
            }
        });

        return view;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent); // notification tap brings the existing app forward
        handleIncomingIntent(intent);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_FILE_CHOOSER && fileChooserCallback != null) {
            Uri[] picked = WebChromeClient.FileChooserParams
                    .parseResult(resultCode, data);
            // content:// only (H5): a file:// result would be read
            // with the app's own privileges, and a picker can name
            // any path on the phone, including Prizora's private
            // storage. The system picker grants content Uris.
            java.util.List<Uri> granted = new ArrayList<Uri>();
            if (picked != null) {
                for (Uri uri : picked) {
                    if (uri != null && "content".equals(uri.getScheme())) {
                        granted.add(uri);
                    }
                }
            }
            fileChooserCallback.onReceiveValue(granted.isEmpty() ? null
                    : granted.toArray(new Uri[0]));
            fileChooserCallback = null;
        } else if (requestCode == REQUEST_SAVE_FILE) {
            finishSaveTextFile(resultCode, data);
        } else if (requestCode == REQUEST_PICK_FILES
                || requestCode == REQUEST_PICK_PHOTOS) {
            finishPickFiles(resultCode, data);
        } else if (requestCode == REQUEST_PDF_PREVIEW) {
            // Save / Share tapped inside a file preview (PDF 0.11.11,
            // Word/spreadsheet 0.11.12): run the same save/share the
            // chat buttons run, for the kind previewed. Backing out
            // of the preview does nothing at all.
            String action = resultCode == RESULT_OK && data != null
                    ? data.getStringExtra(PdfPreviewActivity.EXTRA_ACTION)
                    : null;
            if (action == null && resultCode == RESULT_OK && data != null) {
                action = data.getStringExtra(
                        SpreadsheetPreviewActivity.EXTRA_ACTION);
            }
            String titleHint = pendingPdfTitleHint;
            String markdown = pendingPdfMarkdown;
            String kind = exportKind(pendingExportKind);
            pendingPdfTitleHint = null;
            pendingPdfMarkdown = null;
            pendingExportKind = null;
            if (markdown != null
                    && PdfPreviewActivity.ACTION_SAVE.equals(action)) {
                /* Same flight, still held: the save's terminal
                   result is what releases it. */
                saveExportNative(kind, titleHint, markdown);
            } else if (markdown != null
                    && PdfPreviewActivity.ACTION_SHARE.equals(action)) {
                shareExportNative(kind, titleHint, markdown);
            } else if (action != null) {
                finishExport("error", put(new JSONObject(),
                        "message", "That preview is no longer loaded. "
                                + "Tap Preview again."));
            } else {
                /* Backed out of the preview: terminal, releases
                   the single-flight guard. */
                finishExport("cancelled", new JSONObject());
            }
        } else if (requestCode == REQUEST_PREVIEW && resultCode == RESULT_OK && data != null) {
            // "Ask model to fix" in the sealed preview: error text only,
            // capped here as well as there, and JS puts it in the composer
            // for the user to review. The previewed page cannot produce
            // this result; only the user's tap on a native button can.
            ArrayList<String> errors =
                    data.getStringArrayListExtra(PreviewActivity.EXTRA_FIX_ERRORS);
            if (errors != null && !errors.isEmpty()) {
                JSONArray list = new JSONArray();
                for (int i = 0; i < errors.size() && i < 8; i++) {
                    String error = errors.get(i) == null ? "" : errors.get(i);
                    list.put(error.length() > 500 ? error.substring(0, 500) : error);
                }
                emitNative("preview", "fix", put(new JSONObject(), "errors", list));
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        if (requestCode >= REQUEST_PHONE_BASE
                && requestCode < REQUEST_PHONE_BASE
                        + PhoneAccessCore.KINDS.length) {
            String kind = PhoneAccessCore.KINDS[
                    requestCode - REQUEST_PHONE_BASE];
            boolean granted = PhoneAccess.granted(this, kind);
            if (granted && "location".equals(kind)) {
                PhoneAccess.warmLocation(this);
            }
            emitNative("phone", "result",
                    put(put(new JSONObject(), "kind", kind),
                            "granted", granted));
            return;
        }
        String name = requestCode == REQUEST_PERMISSION_AUDIO ? "audio"
                : requestCode == REQUEST_PERMISSION_CAMERA ? "camera"
                : requestCode == REQUEST_PERMISSION_NOTIFICATIONS ? "notifications"
                : null;
        if (name == null) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
            return;
        }
        // An empty grantResults means the request was interrupted: not granted.
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (name.equals(permissionAsking)) {
            permissionAsking = null;
        }
        emitNative("permission", "result",
                put(put(new JSONObject(), "name", name), "granted", granted));
        pumpPermissionQueue();
    }

    @Override
    public void onBackPressed() {
        if (webView == null) {
            super.onBackPressed();
            return;
        }
        // Let the web app close sheets / go back a screen first. It returns
        // true only when it actually handled the press.
        webView.evaluateJavascript(
                "(function(){try{return !!(window.__prizoraBack && window.__prizoraBack());}"
                        + "catch(e){return false;}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (!"true".equals(value)) {
                            MainActivity.super.onBackPressed();
                        }
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Through the incoming queue (batch 10): emitNative alone
        // does not queue, so a resume landing during page load was
        // evaluated into a page with no handler yet and lost --
        // the comment here claimed otherwise. Queued, it replays
        // once JS is ready, in order with any share.
        deliverIncoming("incoming", "assistant-sync", new JSONObject());
        // Back from an Android special-access screen (0.11.14):
        // the Permissions tab re-reads reality.
        deliverIncoming("phone", "resume", new JSONObject());
    }

    /** UI thread. One kind, from its Permissions switch turning on. */
    private void requestPhoneAccess(String kind) {
        if (!PhoneAccessCore.isKind(kind)) {
            return;
        }
        if (PhoneAccess.granted(this, kind)) {
            if ("location".equals(kind)) {
                PhoneAccess.warmLocation(this);
            }
            emitNative("phone", "result",
                    put(put(new JSONObject(), "kind", kind),
                            "granted", true));
            return;
        }
        String[] perms = PhoneAccess.runtimePermissions(kind);
        if (perms != null) {
            int index = 0;
            for (int i = 0; i < PhoneAccessCore.KINDS.length; i++) {
                if (PhoneAccessCore.KINDS[i].equals(kind)) {
                    index = i;
                }
            }
            try {
                requestPermissions(perms, REQUEST_PHONE_BASE + index);
            } catch (Exception e) {
                emitNative("phone", "result",
                        put(put(new JSONObject(), "kind", kind),
                                "granted", false));
            }
            return;
        }
        Intent intent = PhoneAccess.specialAccessIntent(this, kind);
        if (intent != null) {
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) { }
        }
        emitNative("phone", "result",
                put(put(new JSONObject(), "kind", kind),
                        "granted", false));
    }

    // The WebView is deliberately not paused in onPause(): a reply
    // keeps streaming in the background and JS can fire notify() when it
    // lands; TTS keeps reading aloud; and a live recognizer left alone gets
    // a real terminal event from the speech service instead of a UI that
    // thinks it is still listening. JS owns stopping live talk on
    // visibilitychange if it wants that. The one thing onPause does
    // (batch 7) is flush a debounced draft save, so swiping the app
    // away right after typing cannot lose the last keystrokes.
    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) {
            try {
                webView.evaluateJavascript(
                        "window.__prizoraFlushDraft&&window.__prizoraFlushDraft()",
                        null);
            } catch (Exception ignored) { }
        }
    }

    /* Memory pressure (0.99.64): there was no trim handling at
       all, so WebView renderer arenas and the page's render
       caches only ever grew -- clearing a chat freed JS objects
       but nothing asked the renderer to let go. The page drops
       its caches (they rebuild on demand) and Chromium drops
       its cache; a running reply is untouched. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && webView != null) {
            try { webView.clearCache(false); } catch (Exception ignored) { }
            try {
                webView.evaluateJavascript(
                        "window.__prizoraTrimMemory&&window.__prizoraTrimMemory()",
                        null);
            } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onDestroy() {
        speechGeneration++;
        speechFinished = true;
        destroySpeechRecognizer(true);
        destroyTts();
        bridge.shutdown();
        /* The attachment worker (batch 21): its one core thread
           never times out, so without this it -- and through
           the executor, this Activity and its WebView -- lived
           for the rest of the process after the first share or
           pick. shutdown(), not shutdownNow(): a file already
           being read finishes and stages; nothing new starts. */
        attachmentExecutor.shutdown();
        mainHandler.removeCallbacksAndMessages(null);
        if (fileChooserCallback != null) {
            try { fileChooserCallback.onReceiveValue(null); }
            catch (Exception ignored) { }
            fileChooserCallback = null;
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /* Always post, never runOnUiThread (batch 10): that runs
       immediately on the UI thread, so a UI-thread event could
       overtake a background event already queued ahead of it --
       a resume sync landing before the share it followed. One
       FIFO queue for every bridge event keeps their order. */
    /** Deliver one bridge event to JS on the UI thread. */
    private void emit(final String id, final String type, final String payload) {
        final String safeId = id == null ? "" : id.replaceAll("[^A-Za-z0-9_\\-]", "");
        final String b64 = Base64.encodeToString(
                (payload == null ? "" : payload).getBytes(Charset.forName("UTF-8")),
                Base64.NO_WRAP);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__prizoraEvent&&window.__prizoraEvent('"
                                    + safeId + "','" + type + "','" + b64 + "')",
                            null);
                }
            }
        });
    }

    /** Deliver one device event to JS on the UI thread, HTTP-event encoding. */
    private void emitNative(final String channel, final String type, JSONObject payload) {
        final String b64 = Base64.encodeToString(
                (payload == null ? "{}" : payload.toString())
                        .getBytes(Charset.forName("UTF-8")),
                Base64.NO_WRAP);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    // channel/type are internal constants, never JS input.
                    webView.evaluateJavascript(
                            "window.__prizoraNativeEvent&&window.__prizoraNativeEvent('"
                                    + channel + "','" + type + "','" + b64 + "')",
                            null);
                }
            }
        });
    }

    /** JSONObject.put without the checked exception; values here are safe. */
    private static JSONObject put(JSONObject obj, String key, Object value) {
        try {
            obj.put(key, value == null ? JSONObject.NULL : value);
        } catch (Exception ignored) { }
        return obj;
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** The phone's locale when it is English, US English otherwise. */
    private static Locale englishLocale() {
        Locale def = Locale.getDefault();
        return def != null && "en".equals(def.getLanguage()) ? def : Locale.US;
    }

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------

    private static String androidPermission(String name) {
        if ("audio".equals(name)) return Manifest.permission.RECORD_AUDIO;
        if ("camera".equals(name)) return Manifest.permission.CAMERA;
        if ("notifications".equals(name)) return Manifest.permission.POST_NOTIFICATIONS;
        return null;
    }

    private boolean hasNamedPermission(String name) {
        if ("notifications".equals(name) && Build.VERSION.SDK_INT < 33) {
            return true; // no runtime notification permission before Android 13
        }
        String permission = androidPermission(name);
        return permission != null
                && checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean consumeMediaGesture(String name) {
        Long at = mediaGestures.remove(name);
        return at != null && android.os.SystemClock.elapsedRealtime()
                - at.longValue() <= 15000;
    }

    /**
     * UI thread. Always answers with a permission/result event.
     * One Android dialog at a time across every name (audit
     * 0.99.16): parallel asks used to stack dialogs and resolve
     * each other's waiters. A repeat ask for the name already
     * being asked joins it -- its result resolves every waiter.
     */
    private void requestNamedPermission(String name) {
        String permission = androidPermission(name);
        if (permission == null || hasNamedPermission(name)) {
            // Already granted (or a name we do not know): answer now rather
            // than leaving JS waiting on a dialog that will never appear.
            emitNative("permission", "result",
                    put(put(new JSONObject(), "name", orEmpty(name)),
                            "granted", permission != null));
            return;
        }
        if (name.equals(permissionAsking)
                || permissionQueue.contains(name)) {
            return;
        }
        if (permissionAsking != null) {
            permissionQueue.add(name);
            return;
        }
        permissionAsking = name;
        int code = "audio".equals(name) ? REQUEST_PERMISSION_AUDIO
                : "camera".equals(name) ? REQUEST_PERMISSION_CAMERA
                : REQUEST_PERMISSION_NOTIFICATIONS;
        try {
            requestPermissions(new String[]{permission}, code);
        } catch (Exception e) {
            permissionAsking = null;
            emitNative("permission", "result",
                    put(put(new JSONObject(), "name", name), "granted", false));
            pumpPermissionQueue();
        }
    }

    private void pumpPermissionQueue() {
        String next = permissionQueue.poll();
        if (next != null) {
            requestNamedPermission(next);
        }
    }

    // ------------------------------------------------------------------
    // Speech recognition (android.speech.SpeechRecognizer, UI thread)
    // ------------------------------------------------------------------

    private void startSpeech(String sessionId) {
        if (isFinishing() || isDestroyed()) {
            /* Terminal, not silent (batch 24): JS acked the start
               and is waiting on this session. */
            emitSpeechError(orEmpty(sessionId),
                    SpeechRecognizer.ERROR_CLIENT,
                    "Speech recognition could not start on this phone.",
                    false);
            return;
        }
        destroySpeechRecognizer(true); // a previous session ends silently
        final int generation = ++speechGeneration;
        final String session = orEmpty(sessionId);
        speechSession = session;
        speechFinished = false;
        speechLastPartial = null;
        speechLastLevelAt = 0;

        if (!hasNamedPermission("audio")) {
            speechFinished = true;
            emitSpeechError(session, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                    "Microphone permission is not granted.", false);
            return;
        }
        boolean available;
        try {
            available = SpeechRecognizer.isRecognitionAvailable(this);
        } catch (Exception e) {
            available = false;
        }
        if (!available) {
            speechFinished = true;
            emitSpeechError(session, SpeechRecognizer.ERROR_CLIENT,
                    "This phone has no speech recognition service.", false);
            return;
        }

        Runnable begin = new Runnable() {
            @Override
            public void run() {
                if (generation == speechGeneration && !speechFinished) {
                    beginSpeech(generation, session);
                }
            }
        };
        // A recognizer recreated the instant the last one was destroyed is
        // the classic ERROR_RECOGNIZER_BUSY loop (rapid live-talk restarts
        // after a no-match). A short settle delay costs nothing audible.
        long sinceDestroy = SystemClock.elapsedRealtime() - speechDestroyedAt;
        long delay = speechDestroyedAt == 0 ? 0 : Math.max(0, 250 - sinceDestroy);
        if (delay > 0) {
            mainHandler.postDelayed(begin, delay);
        } else {
            begin.run();
        }
    }

    private void beginSpeech(final int generation, final String session) {
        if (isFinishing() || isDestroyed()
                || !hasNamedPermission("audio")) {
            /* Permission can go away during the settle delay. */
            speechFinished = true;
            emitSpeechError(session,
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                    "Microphone permission is not granted.", false);
            return;
        }
        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        } catch (Exception e) {
            speechRecognizer = null;
        }
        if (speechRecognizer == null) {
            speechFinished = true;
            emitSpeechError(session, SpeechRecognizer.ERROR_CLIENT,
                    "Speech recognition could not start on this phone.", false);
            return;
        }

        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            private boolean stale() {
                return generation != speechGeneration || speechFinished;
            }

            @Override
            public void onReadyForSpeech(Bundle params) {
                if (!stale()) {
                    emitNative("speech", "ready", new JSONObject());
                }
            }

            @Override
            public void onBeginningOfSpeech() { }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (stale() || Float.isNaN(rmsdB) || Float.isInfinite(rmsdB)) {
                    return;
                }
                long now = SystemClock.elapsedRealtime();
                if (now - speechLastLevelAt < 100) {
                    return; // ~10 level events a second is plenty for a meter
                }
                speechLastLevelAt = now;
                emitNative("speech", "level",
                        put(put(new JSONObject(), "session", session),
                                "rms", (double) rmsdB));
            }

            @Override
            public void onBufferReceived(byte[] buffer) { }

            @Override
            public void onEndOfSpeech() {
                // Not an event yet: results (or an error) follow, and JS must
                // see "final" before "end" or a restart could eat the words.
            }

            @Override
            public void onError(int error) {
                if (stale()) {
                    return;
                }
                speechFinished = true;
                destroySpeechRecognizer(false);
                emitSpeechError(session, error, speechErrorMessage(error),
                        speechErrorRestartable(error));
            }

            @Override
            public void onResults(Bundle results) {
                if (stale()) {
                    return;
                }
                String text = firstSpeechResult(results);
                speechFinished = true;
                destroySpeechRecognizer(false);
                emitNative("speech", "final",
                        put(put(new JSONObject(), "session", session), "text", text));
                emitNative("speech", "end", put(new JSONObject(), "session", session));
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (stale()) {
                    return;
                }
                String text = firstSpeechResult(partialResults);
                if (text.length() == 0 || text.equals(speechLastPartial)) {
                    return;
                }
                speechLastPartial = text;
                emitNative("speech", "partial",
                        put(put(new JSONObject(), "session", session), "text", text));
            }

            @Override
            public void onEvent(int eventType, Bundle params) { }
        });

        Locale locale = englishLocale();
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                locale.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        /* Prefer on-device recognition (audit 0.99.16). */
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        // Silence timeouts are left to the speech service: the extras for
        // them are honoured inconsistently and cutting the speaker off mid-thought
        // is worse than the service's own end-of-speech detection.
        try {
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            speechFinished = true;
            destroySpeechRecognizer(false);
            emitSpeechError(session, SpeechRecognizer.ERROR_CLIENT,
                    "Could not start the microphone.", true);
        }
    }

    /** stopListening: the service still delivers final (or an error). */
    private void stopSpeech() {
        if (speechRecognizer != null && !speechFinished) {
            try {
                speechRecognizer.stopListening();
            } catch (Exception ignored) { }
        } else if (!speechFinished && speechSession != null) {
            // Stopped during the settle delay, before listening ever began.
            speechGeneration++;
            speechFinished = true;
            emitNative("speech", "end",
                    put(new JSONObject(), "session", speechSession));
        }
    }

    private void cancelSpeech() {
        speechGeneration++; // any callback still in flight is now stale
        speechFinished = true;
        destroySpeechRecognizer(true);
    }

    private void destroySpeechRecognizer(boolean cancelFirst) {
        if (speechRecognizer != null) {
            try {
                if (cancelFirst) {
                    speechRecognizer.cancel();
                }
            } catch (Exception ignored) { }
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) { }
            speechRecognizer = null;
            speechDestroyedAt = SystemClock.elapsedRealtime();
        }
    }

    private static String firstSpeechResult(Bundle results) {
        if (results == null) return "";
        String stable = firstNonEmpty(
                results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
        // Samsung/Google partials often put the newest words only in the
        // unstable tail; without it JS may have no partial to fall back on
        // when stopListening() ends in no-match instead of a final.
        String unstable = firstNonEmpty(
                results.getStringArrayList("android.speech.extra.UNSTABLE_TEXT"));
        String joined = unstable.length() == 0
                || stable.endsWith(unstable)
                ? stable : (stable + " " + unstable).trim();
        return joined.length() > 8000 ? joined.substring(0, 8000) : joined;
    }

    private static String firstNonEmpty(ArrayList<String> list) {
        if (list != null) {
            for (String s : list) {
                if (s != null && s.trim().length() > 0) return s.trim();
            }
        }
        return "";
    }

    private void emitSpeechError(String session, int code, String message,
                                 boolean restartable) {
        JSONObject payload = new JSONObject();
        put(payload, "session", session);
        put(payload, "code", code);
        put(payload, "message", message);
        put(payload, "restartable", restartable);
        emitNative("speech", "error", payload);
    }

    private static String speechErrorMessage(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "The speech service timed out. Check the connection and try again.";
            case SpeechRecognizer.ERROR_NETWORK:
                return "The speech service could not reach the network.";
            case SpeechRecognizer.ERROR_AUDIO:
                return "There was a microphone audio problem.";
            case SpeechRecognizer.ERROR_SERVER:
                return "The speech service had a server problem.";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "No speech was heard.";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "Could not make out any speech.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "The speech recognizer is busy.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Microphone permission is not granted.";
            case 10: // ERROR_TOO_MANY_REQUESTS (API 31)
                return "Too many speech requests. Wait a moment and try again.";
            case 11: // ERROR_SERVER_DISCONNECTED (API 31)
                return "The speech service disconnected.";
            case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 33)
                return "This language is not supported for speech recognition.";
            case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 33)
                return "This speech language is not available on this phone yet.";
            case SpeechRecognizer.ERROR_CLIENT:
                return "Speech recognition stopped unexpectedly.";
            default:
                return "Speech recognition failed (error " + code + ").";
        }
    }

    private static boolean speechErrorRestartable(int code) {
        // Everything transient -- silence, no match, busy, network -- can be
        // retried (JS should back off a little); permission and language
        // problems will fail identically until the user changes something.
        return code != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                && code != 12 && code != 13;
    }

    // ------------------------------------------------------------------
    // Text-to-speech (android.speech.tts.TextToSpeech, setup on UI thread)
    // ------------------------------------------------------------------

    private void initTts(boolean emitIfReady) {
        if (isFinishing() || isDestroyed()) {
            if (emitIfReady) {
                emitTtsVoices();   // ready:false, never silence
            }
            return;
        }
        if (ttsReady) {
            if (emitIfReady) {
                emitTtsVoices();
            }
            return;
        }
        if (ttsInitializing) {
            return; // the init callback emits voices either way
        }
        ttsInitializing = true;
        final int generation = ++ttsGeneration;
        try {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(final int status) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (generation == ttsGeneration) {
                                finishTtsInit(status);
                            }
                        }
                    });
                }
            });
        } catch (Exception e) {
            tts = null;
            finishTtsInit(TextToSpeech.ERROR);
        }
    }

    private void finishTtsInit(int status) {
        ttsInitializing = false;
        if (status != TextToSpeech.SUCCESS || tts == null) {
            ttsReady = false;
            if (tts != null) {
                try { tts.shutdown(); } catch (Exception ignored) { }
                tts = null;
            }
            emitTtsVoices(); // {"ready":false,"voices":[]}
            List<PendingSpeech> pending = new ArrayList<PendingSpeech>(ttsPending);
            ttsPending.clear();
            for (PendingSpeech p : pending) {
                emitTtsError(p.id, "Text-to-speech is not available on this phone.");
            }
            return;
        }

        try {
            int language = tts.setLanguage(englishLocale());
            if (language == TextToSpeech.LANG_MISSING_DATA
                    || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US);
            }
        } catch (Exception ignored) { }
        try {
            ttsDefaultVoice = tts.getDefaultVoice();
        } catch (Exception e) {
            ttsDefaultVoice = null;
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                Utterance u = ttsUtterances.get(utteranceId);
                if (u != null && u.first) {
                    emitNative("tts", "start", put(new JSONObject(), "id", u.publicId));
                }
            }

            @Override
            public void onDone(String utteranceId) {
                Utterance u = ttsUtterances.remove(utteranceId);
                if (u != null && u.last) {
                    emitNative("tts", "done", put(new JSONObject(), "id", u.publicId));
                }
            }

            @Override
            public void onError(String utteranceId) {
                handleError(utteranceId);
            }

            @Override
            public void onError(String utteranceId, int errorCode) {
                // Not calling super: that would route back into onError(id).
                // Removing the utterance first also makes any double call a
                // no-op, so JS gets exactly one error.
                handleError(utteranceId);
            }

            private void handleError(String utteranceId) {
                Utterance u = ttsUtterances.get(utteranceId);
                if (u == null) {
                    return;
                }
                /* Android TTS cannot drop one group from its queue,
                   so an error stops the engine (audit 0.99.13):
                   the failed group's remaining chunks must not
                   speak over whatever JS does next, and every other
                   queued group is settled with its own error
                   instead of being flushed silently and leaving
                   live talk waiting for a done that never comes. */
                failAllTts(u.publicId);
            }

            @Override
            public void onStop(String utteranceId, boolean interrupted) {
                // ttsStop() is JS's own doing; a "done" here could advance a
                // live-talk turn the user just interrupted. Stay silent.
                ttsUtterances.remove(utteranceId);
            }
        });
        ttsReady = true;
        emitTtsVoices();

        List<PendingSpeech> pending = new ArrayList<PendingSpeech>(ttsPending);
        ttsPending.clear();
        for (PendingSpeech p : pending) {
            speakNow(p.id, p.text, p.rate, p.voiceName);
        }
    }

    private void speakTts(String id, String text, double rate, String voiceName) {
        if (isFinishing() || isDestroyed()) {
            emitTtsError(orEmpty(id),
                    "Text-to-speech is not available on this phone.");
            return;
        }
        id = orEmpty(id);
        text = orEmpty(text);
        if (text.trim().length() == 0) {
            emitNative("tts", "done", put(new JSONObject(), "id", id));
            return;
        }
        if (!ttsReady) {
            if (ttsPending.size() >= 100) {
                emitTtsError(id, "Too much speech is already waiting.");
                return;
            }
            ttsPending.add(new PendingSpeech(id, text, rate, orEmpty(voiceName)));
            initTts(false); // queued speech speaks as soon as the engine is up
            return;
        }
        speakNow(id, text, rate, orEmpty(voiceName));
    }

    private void speakNow(String id, String text, double rate, String voiceName) {
        if (tts == null || !ttsReady) {
            emitTtsError(id, "Text-to-speech is not ready.");
            return;
        }
        try {
            Voice voice = voiceName.length() > 0 ? ttsVoicesByName.get(voiceName) : null;
            if (voice == null) {
                voice = ttsDefaultVoice; // "" or a voice this phone no longer has
            }
            if (voice != null) {
                try { tts.setVoice(voice); } catch (Exception ignored) { }
            }
            double r = (Double.isNaN(rate) || Double.isInfinite(rate) || rate <= 0)
                    ? 1.0 : Math.max(0.5, Math.min(2.0, rate));
            tts.setSpeechRate((float) r);

            // Engines reject very long input outright, so a whole read-aloud
            // message is split here; JS still sees one start and one done.
            List<String> chunks = splitSpeech(text);
            if (ttsUtterances.size() + chunks.size() > 300) {
                /* Bounded like every other speech queue: the
                   ready-engine path used to queue without limit. */
                emitTtsError(id, "Too much speech is already waiting.");
                return;
            }
            String groupId = "prizora-" + ttsCounter.incrementAndGet();
            for (int i = 0; i < chunks.size(); i++) {
                String utteranceId = groupId + "-" + i;
                ttsUtterances.put(utteranceId, new Utterance(groupId, id,
                        i == 0, i == chunks.size() - 1));
                int result = tts.speak(chunks.get(i), TextToSpeech.QUEUE_ADD,
                        null, utteranceId);
                if (result == TextToSpeech.ERROR) {
                    /* Earlier chunks must not keep speaking over
                       whatever JS does next with the error, and
                       other groups flushed by the stop are settled
                       with errors of their own, not silence. */
                    failAllTts(id);
                    return;
                }
            }
        } catch (Exception e) {
            emitTtsError(id, "The voice could not speak that text.");
        }
    }

    /** Stop the engine and settle every queued ttsSpeak with an
     *  error, the named one first. Caller is on the UI thread or an
     *  utterance callback; the map is concurrent either way. */
    private void failAllTts(String firstId) {
        java.util.LinkedHashSet<String> ids =
                new java.util.LinkedHashSet<String>();
        if (firstId != null) {
            ids.add(firstId);
        }
        for (Utterance u : ttsUtterances.values()) {
            ids.add(u.publicId);
        }
        ttsUtterances.clear();
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
        for (String id : ids) {
            emitTtsError(id, "The voice could not speak that text.");
        }
    }

    private static List<String> splitSpeech(String text) {
        int max = TextToSpeech.getMaxSpeechInputLength();
        int limit = Math.min(max > 0 ? max : 4000, 1000);
        List<String> chunks = new ArrayList<String>();
        String rest = text.trim();
        while (rest.length() > limit) {
            String head = rest.substring(0, limit);
            int cut = -1;
            String[] breaks = {". ", "! ", "? ", ".\n", "\n", "; ", ", "};
            for (String b : breaks) {
                int at = head.lastIndexOf(b);
                if (at > limit / 2) {
                    cut = Math.max(cut, at + b.trim().length());
                }
            }
            if (cut <= 0) {
                cut = head.lastIndexOf(' ');
            }
            if (cut <= 0) {
                cut = limit;
            }
            String chunk = rest.substring(0, cut).trim();
            if (chunk.length() > 0) {
                chunks.add(chunk);
            }
            rest = rest.substring(cut).trim();
        }
        if (rest.length() > 0) {
            chunks.add(rest);
        }
        return chunks;
    }

    private void stopTts() {
        if (voiceServer != null) {
            voiceServer.stop(); // playback and anything still being made
        }
        ttsPending.clear();
        ttsUtterances.clear(); // before stop(), so flushed callbacks stay silent
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    private void destroyTts() {
        ttsGeneration++;
        ttsReady = false;
        ttsInitializing = false;
        stopTts();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) { }
            tts = null;
        }
    }

    /**
     * One clause from the user's own voice server (0.11.1). The same
     * tts events and ids as the phone voice, marked server, so live
     * talk waits, falls back and finishes exactly one way. The
     * config arrives per clause from the settings JS owns; the key
     * in it goes to that server and nowhere else.
     */
    private void speakVoiceServer(String id, String text, String configJson) {
        if (isFinishing() || isDestroyed()) {
            emitVoiceServerError(orEmpty(id),
                    "That voice server could not be reached.");
            return;
        }
        id = orEmpty(id);
        text = orEmpty(text);
        if (text.trim().length() == 0) {
            emitNative("tts", "done", put(put(new JSONObject(), "id", id),
                    "server", Boolean.TRUE));
            return;
        }
        VoiceServerCore.Config config;
        try {
            JSONObject j = new JSONObject(orEmpty(configJson));
            config = VoiceServerCore.config(
                    j.optString("baseUrl", ""), j.optString("apiKey", ""),
                    j.optString("model", ""), j.optString("voice", ""),
                    j.optDouble("speed", 1.0));
        } catch (Exception e) {
            config = null;
        }
        if (config == null || !config.usable()) {
            emitVoiceServerError(id, "That voice server address does "
                    + "not look usable. Check it in Settings \u2192 AI voice.");
            return;
        }
        if (voiceServer == null) {
            voiceServer = new VoiceServer(AudioAttributes.USAGE_MEDIA,
                    new VoiceServerCore.Events() {
                        @Override public void onStart(String id) {
                            emitNative("tts", "start",
                                    put(put(new JSONObject(), "id", id),
                                            "server", Boolean.TRUE));
                        }

                        @Override public void onDone(String id) {
                            emitNative("tts", "done",
                                    put(put(new JSONObject(), "id", id),
                                            "server", Boolean.TRUE));
                        }

                        @Override public void onError(String id,
                                                      String message) {
                            emitVoiceServerError(id, message);
                        }
                    });
        }
        if (!voiceServer.speak(id, config, text)) {
            emitVoiceServerError(id, "Too much speech is already waiting.");
        }
    }

    private void emitVoiceServerError(String id, String message) {
        emitNative("tts", "error",
                put(put(put(new JSONObject(), "id", orEmpty(id)),
                        "message", message), "server", Boolean.TRUE));
    }

    private void emitTtsError(String id, String message) {
        emitNative("tts", "error",
                put(put(new JSONObject(), "id", orEmpty(id)), "message", message));
    }

    private void emitTtsVoices() {
        JSONArray voices = new JSONArray();
        if (ttsReady && tts != null) {
            for (VoiceEntry entry : englishVoices()) {
                JSONObject v = new JSONObject();
                put(v, "name", entry.name);
                put(v, "label", entry.label);
                put(v, "locale", entry.localeTag);
                put(v, "network", entry.network);
                voices.put(v);
            }
        }
        emitNative("tts", "voices",
                put(put(new JSONObject(), "ready", ttsReady), "voices", voices));
    }

    private static class VoiceEntry {
        String name;
        String label;
        String localeTag;
        String country;
        String variant;
        boolean network;
        int quality;
        int priority;
    }

    /**
     * English voices with human labels. Engine names look like
     * "en-us-x-iom-local" / "en-us-x-iom-network": the same voice twice, so
     * local and network copies are deduped (local wins -- it works offline)
     * and what is left is numbered per accent, "US English 1", "UK English 2".
     * Numbering is by sorted variant, so it is stable for a given voice set;
     * selection is stored by name either way. Not-yet-downloaded voices are
     * skipped, since picking one would silently fall back.
     */
    private List<VoiceEntry> englishVoices() {
        Set<Voice> all = null;
        try {
            all = tts.getVoices();
        } catch (Exception ignored) { }
        ttsVoicesByName.clear();
        Map<String, VoiceEntry> best = new LinkedHashMap<String, VoiceEntry>();
        if (all != null) {
            for (Voice voice : all) {
                if (voice == null || voice.getName() == null
                        || voice.getName().length() == 0) {
                    continue;
                }
                // Cache every voice for selection, even ones not listed, so a
                // name saved earlier keeps working.
                ttsVoicesByName.put(voice.getName(), voice);
                Locale locale = voice.getLocale();
                if (locale == null || !"en".equals(locale.getLanguage())) {
                    continue;
                }
                Set<String> features = voice.getFeatures();
                if (features != null
                        && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
                    continue;
                }
                VoiceEntry entry = new VoiceEntry();
                entry.name = voice.getName();
                entry.country = orEmpty(locale.getCountry()).toUpperCase(Locale.US);
                entry.localeTag = entry.country.length() == 0
                        ? "en" : "en-" + entry.country;
                entry.variant = voiceVariant(entry.name, entry.country);
                entry.network = voice.isNetworkConnectionRequired();
                entry.quality = voice.getQuality();
                entry.priority = voiceLocalePriority(entry.country);
                String key = entry.localeTag + "|" + entry.variant;
                VoiceEntry existing = best.get(key);
                if (existing == null
                        || (existing.network && !entry.network)
                        || (existing.network == entry.network
                                && entry.quality > existing.quality)) {
                    best.put(key, entry);
                }
            }
        }

        List<VoiceEntry> entries = new ArrayList<VoiceEntry>(best.values());
        Collections.sort(entries, new Comparator<VoiceEntry>() {
            @Override
            public int compare(VoiceEntry a, VoiceEntry b) {
                if (a.priority != b.priority) return a.priority - b.priority;
                int byLocale = a.localeTag.compareTo(b.localeTag);
                return byLocale != 0 ? byLocale : a.variant.compareTo(b.variant);
            }
        });

        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (VoiceEntry e : entries) {
            Integer n = counts.get(e.localeTag);
            counts.put(e.localeTag, n == null ? 1 : n + 1);
        }
        Map<String, Integer> seen = new HashMap<String, Integer>();
        for (VoiceEntry e : entries) {
            Integer n = seen.get(e.localeTag);
            n = n == null ? 1 : n + 1;
            seen.put(e.localeTag, n);
            String region = voiceRegionName(e.country);
            String base = region.length() == 0 ? "English" : region + " English";
            e.label = counts.get(e.localeTag) > 1 ? base + " " + n : base;
        }
        return entries;
    }

    /** "en-us-x-iom-local" -> "iom"; "en_US_female" -> "female". */
    private static String voiceVariant(String name, String country) {
        String lower = name.toLowerCase(Locale.US);
        int x = lower.indexOf("-x-");
        if (x >= 0) {
            String rest = lower.substring(x + 3);
            int dash = rest.indexOf('-');
            String variant = dash >= 0 ? rest.substring(0, dash) : rest;
            if (variant.length() > 0) {
                return variant;
            }
        }
        StringBuilder out = new StringBuilder();
        for (String token : lower.split("[-_]")) {
            if (token.length() == 0 || token.equals("en") || token.equals("local")
                    || token.equals("network") || token.equals("default")
                    || token.equals(country.toLowerCase(Locale.US))) {
                continue;
            }
            if (out.length() > 0) {
                out.append('-');
            }
            out.append(token);
        }
        return out.length() == 0 ? "default" : out.toString();
    }

    private int voiceLocalePriority(String country) {
        if (country.equals(orEmpty(englishLocale().getCountry())
                .toUpperCase(Locale.US)) && country.length() > 0) {
            return 0; // the phone's own accent first
        }
        String[] order = {"US", "GB", "AU", "CA", "IE", "NZ", "IN", "ZA"};
        for (int i = 0; i < order.length; i++) {
            if (order[i].equals(country)) {
                return i + 1;
            }
        }
        return country.length() == 0 ? order.length + 2 : order.length + 1;
    }

    private static String voiceRegionName(String country) {
        if (country.equals("US")) return "US";
        if (country.equals("GB")) return "UK";
        if (country.equals("AU")) return "Australian";
        if (country.equals("CA")) return "Canadian";
        if (country.equals("IE")) return "Irish";
        if (country.equals("NZ")) return "New Zealand";
        if (country.equals("IN")) return "Indian";
        if (country.equals("ZA")) return "South African";
        if (country.length() == 0) return "";
        String display = new Locale("en", country).getDisplayCountry(Locale.US);
        return display == null || display.length() == 0 ? country : display;
    }

    // ------------------------------------------------------------------
    // Share, save, clipboard, notifications, screen
    // ------------------------------------------------------------------

    private void shareTextNative(String title, String text) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        if (title != null && title.length() > 0) {
            intent.putExtra(Intent.EXTRA_SUBJECT, title);
        }
        intent.putExtra(Intent.EXTRA_TEXT, orEmpty(text));
        try {
            startActivity(Intent.createChooser(intent,
                    title == null || title.length() == 0 ? "Share" : title));
        } catch (Exception ignored) {
            // No app can take plain text; nothing sensible to report to JS.
        }
    }

    /**
     * A save-dialog name the provider cannot mangle into something
     * else (batch 7): no path separators, controls or bidi
     * overrides, no Windows device name, bounded length with the
     * extension kept. JS names are already slugs; this is the
     * shell not trusting that.
     */
    static String safeSaveName(String filename, String fallback) {
        String name = filename == null ? "" : filename.trim();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || (c >= 0x7F && c <= 0x9F) || c == '/' || c == '\\'
                    || c == ':' || c == '*' || c == '?' || c == '"'
                    || c == '<' || c == '>' || c == '|'
                    || (c >= 0x202A && c <= 0x202E)
                    || (c >= 0x2066 && c <= 0x2069)
                    || c == 0xFEFF || c == 0x061C || c == 0xFFFE
                    || c == 0xFFFF) {
                out.append('-');
            } else {
                out.append(c);
            }
        }
        name = out.toString().trim();
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.length() == 0 || name.equals(".") || name.equals("..")) {
            return fallback;
        }
        String stem = name;
        int dot = name.indexOf('.');
        if (dot > 0) stem = name.substring(0, dot);
        String upper = stem.toUpperCase(java.util.Locale.ROOT);
        if (upper.equals("CON") || upper.equals("PRN") || upper.equals("AUX")
                || upper.equals("NUL") || upper.equals("CONIN$")
                || upper.equals("CONOUT$")
                || upper.matches("(COM|LPT)[1-9]")) {
            name = stem + " document" + name.substring(stem.length());
        }
        if (name.length() > 120) {
            int ext = name.lastIndexOf('.');
            String suffix = ext > 0 && name.length() - ext <= 10
                    ? name.substring(ext) : "";
            name = name.substring(0, 120 - suffix.length()) + suffix;
            char last = name.charAt(name.length() - suffix.length() - 1);
            if (last >= 0xD800 && last <= 0xDBFF) {
                name = name.substring(0, name.length() - suffix.length() - 1)
                        + suffix;
            }
        }
        return name;
    }

    /** UI thread. Storage Access Framework: the user picks where it goes. */
    private void saveTextFileNative(String filename, String mime, String text) {
        if (savePending) {
            emitNative("file", "error", put(new JSONObject(), "message",
                    "Another file save is already open."));
            return;
        }
        pendingSaveName = safeSaveName(filename, "prizora.txt");
        pendingSaveText = orEmpty(text);
        pendingSaveBytes = null;
        pendingSaveIsExport = false;
        savePending = true;

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime != null && mime.contains("/") ? mime : "text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, pendingSaveName);
        try {
            startActivityForResult(intent, REQUEST_SAVE_FILE);
        } catch (Exception e) {
            savePending = false;
            pendingSaveName = null;
            pendingSaveText = null;
            emitNative("file", "error", put(new JSONObject(), "message",
                    "No app on this phone can save files."));
        }
    }

    private void finishSaveTextFile(int resultCode, Intent data) {
        if (!savePending) {
            return;
        }
        final String fallbackName = pendingSaveName;
        final String text = orEmpty(pendingSaveText);
        final byte[] bytes = pendingSaveBytes;
        final boolean wasExport = pendingSaveIsExport;
        savePending = false;
        pendingSaveName = null;
        pendingSaveText = null;
        pendingSaveBytes = null;
        pendingSaveIsExport = false;

        final Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) {
            if (wasExport) {
                finishExport("cancelled", new JSONObject());
            } else {
                emitNative("file", "cancelled", new JSONObject());
            }
            return;
        }
        // A long chat export should not jank the UI thread.
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Temp-then-replace where the provider allows it,
                    // so a failed save cannot truncate the file the
                    // user chose to overwrite (M12).
                    SaveFiles.writeUri(MainActivity.this, uri,
                            bytes != null ? bytes
                                    : text.getBytes(Charset.forName("UTF-8")),
                            fallbackName, "application/octet-stream");
                    JSONObject saved = put(new JSONObject(), "name",
                            displayName(uri, fallbackName));
                    if (wasExport) {
                        finishExport("saved", saved);
                    } else {
                        emitNative("file", "saved", saved);
                    }
                } catch (Exception e) {
                    String msg = e.getMessage();
                    JSONObject failed = put(new JSONObject(), "message",
                            "Could not save the file"
                                    + (msg == null || msg.length() == 0
                                            ? "." : ": " + msg));
                    if (wasExport) {
                        finishExport("error", failed);
                    } else {
                        emitNative("file", "error", failed);
                    }
                }
            }
        }, "prizora-save").start();
    }

    /** The name the user actually saved under, if the provider will say. */
    private String displayName(Uri uri, String fallback) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && name.length() > 0) {
                    return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return orEmpty(fallback);
    }


    /**
     * UI thread. A reply as a file the user keeps (PDF 0.11.9, Word
     * and spreadsheet 0.11.12): made on a background thread from the
     * reply's markdown, saved straight to Downloads through
     * MediaStore where Android allows it (10+), else through the
     * same save picker as text files. Answers on the "file" channel
     * like every save. kind is "pdf", "docx" or "xlsx"; anything
     * else is treated as PDF, never trusted as a path or type.
     */
    private static String exportKind(String kind) {
        return "docx".equals(kind) || "xlsx".equals(kind) ? kind : "pdf";
    }

    private static String exportMime(String kind) {
        return "docx".equals(kind) ? OfficeExportCore.DOCX_MIME
                : "xlsx".equals(kind) ? OfficeExportCore.XLSX_MIME
                : "application/pdf";
    }

    private static String exportLabel(String kind) {
        return "docx".equals(kind) ? "Word document"
                : "xlsx".equals(kind) ? "spreadsheet" : "PDF";
    }

    private static String exportFilename(String kind, String titleHint,
                                         String markdown) {
        return "pdf".equals(kind)
                ? PdfExport.filename(markdown, titleHint)
                : OfficeExportCore.filename(markdown, titleHint,
                        "." + kind);
    }

    private static byte[] exportBytes(String kind, String titleHint,
                                      String markdown) throws Exception {
        return "docx".equals(kind)
                ? OfficeExportCore.docx(markdown, titleHint)
                : "xlsx".equals(kind)
                        ? OfficeExportCore.xlsx(markdown, titleHint)
                        : PdfExport.render(markdown, titleHint);
    }

    /** Claim the one export flight, or refuse. UI thread. */
    private synchronized boolean beginExport(String exportId) {
        if (exportInFlight) {
            return false;
        }
        exportInFlight = true;
        exportFlightId = exportId;
        return true;
    }

    /**
     * Terminal result for the export flight: releases the guard
     * and answers on the "file" channel with the flight's id.
     * Every export path ends here exactly once -- save, share
     * sheet shown, preview backed out of, or error -- so the JS
     * guard is held by the operation, not by a timer.
     */
    private void finishExport(String type, JSONObject payload) {
        String exportId;
        synchronized (this) {
            /* Exactly once (batch 10): a stale preview result
               after a recreate, or any second terminal call, used
               to emit anyway -- and if the next export had already
               begun, it stole that flight's id and released its
               guard early. No flight, no event. */
            if (!exportInFlight) {
                return;
            }
            exportId = exportFlightId;
            exportInFlight = false;
            exportFlightId = null;
        }
        if (exportId != null) {
            put(payload, "exportId", exportId);
        }
        emitNative("file", type, payload);
    }

    /** UI thread. Entry point for every export bridge call. */
    private void startExport(String kind, String action,
                             String titleHint, String markdown,
                             String exportId) {
        if (!beginExport(exportId)) {
            JSONObject refused = put(new JSONObject(), "message",
                    "Still making the last file -- one at a time.");
            if (exportId != null) {
                put(refused, "exportId", exportId);
            }
            emitNative("file", "error", refused);
            return;
        }
        if ("share".equals(action)) {
            shareExportNative(kind, titleHint, markdown);
        } else if ("preview".equals(action)) {
            previewExportNative(kind, titleHint, markdown);
        } else {
            saveExportNative(kind, titleHint, markdown);
        }
    }

    private void saveExportNative(final String kindIn,
                                  final String titleHint,
                                  final String markdown) {
        final String kind = exportKind(kindIn);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String filename =
                            exportFilename(kind, titleHint, markdown);
                    byte[] bytes = exportBytes(kind, titleHint, markdown);
                    if (Build.VERSION.SDK_INT >= 29) {
                        saveExportToDownloads(kind, filename, bytes);
                    } else {
                        saveExportViaPicker(kind, filename, bytes);
                    }
                } catch (Throwable e) {
                    finishExport("error", put(new JSONObject(),
                            "message", "That " + exportLabel(kind)
                                    + " could not be made."));
                }
            }
        }, "prizora-export").start();
    }

    /**
     * IS_PENDING orphans (M12): a save interrupted by the process
     * dying leaves an invisible pending Downloads row forever.
     * Pending rows are only visible to their owner, and no export
     * is in flight when this runs, so any pending row here is an
     * orphan and is deleted. Background thread; best effort.
     */
    private void sweepPendingDownloads() {
        if (Build.VERSION.SDK_INT < 29) return;
        new Thread(new Runnable() {
            @Override public void run() {
                Cursor cursor = null;
                try {
                    // Only rows old enough to be orphans: a save in
                    // flight right now is pending too, and sweeping
                    // it would delete the file being written.
                    long cutoff = System.currentTimeMillis() / 1000L - 600;
                    cursor = getContentResolver().query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            new String[]{MediaStore.MediaColumns._ID},
                            MediaStore.MediaColumns.IS_PENDING + "=1 AND "
                                    + MediaStore.MediaColumns.DATE_ADDED
                                    + "<" + cutoff,
                            null, null);
                    if (cursor == null) return;
                    java.util.List<Long> orphans =
                            new ArrayList<Long>();
                    while (cursor.moveToNext()) {
                        orphans.add(cursor.getLong(0));
                    }
                    cursor.close();
                    cursor = null;
                    for (Long id : orphans) {
                        try {
                            getContentResolver().delete(
                                    android.content.ContentUris
                                            .withAppendedId(
                                                    MediaStore.Downloads
                                                            .EXTERNAL_CONTENT_URI,
                                                    id),
                                    null, null);
                        } catch (Exception ignored) { }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (cursor != null) cursor.close();
                }
            }
        }, "prizora-downloads-sweep").start();
    }

    private void saveExportToDownloads(String kind, String filename,
                                       byte[] bytes) throws Exception {
        String shown = saveBytesToDownloads(filename,
                exportMime(kind), bytes);
        finishExport("saved", put(put(new JSONObject(),
                "name", shown), "kind", kind));
    }

    /** Bytes into Downloads through MediaStore (Android 10+);
     *  returns the name it landed under, which may differ when
     *  a file of that name was already there. */
    private String saveBytesToDownloads(String filename, String mime,
                                        byte[] bytes) throws Exception {
        sweepPendingDownloads();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IllegalStateException("no Downloads");
        try {
            OutputStream out = getContentResolver().openOutputStream(uri, "wt");
            if (out == null) throw new IllegalStateException("not writable");
            try {
                out.write(bytes);
                out.flush();
            } finally {
                out.close();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (getContentResolver().update(uri, done, null, null) < 1) {
                throw new IllegalStateException("not published");
            }
        } catch (Exception e) {
            try { getContentResolver().delete(uri, null, null); }
            catch (Exception ignored) { }
            throw e;
        }
        return displayName(uri, filename);
    }

    /** Android 8/9: no permission-free Downloads, so the user picks. */
    private void saveExportViaPicker(final String kind,
                                     final String filename,
                                     final byte[] bytes) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) {
                    // The user left while the file was made
                    // (batch 21): no picker over whatever they
                    // went to, and the flight still settles.
                    finishExport("cancelled", new JSONObject());
                    return;
                }
                if (savePending) {
                    finishExport("error", put(new JSONObject(),
                            "message", "Another file save is already open."));
                    return;
                }
                pendingSaveName = safeSaveName(filename, "prizora.txt");
                pendingSaveText = null;
                pendingSaveBytes = bytes;
                pendingSaveIsExport = true;
                savePending = true;
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(exportMime(kind));
                intent.putExtra(Intent.EXTRA_TITLE, pendingSaveName);
                try {
                    startActivityForResult(intent, REQUEST_SAVE_FILE);
                } catch (Exception e) {
                    savePending = false;
                    pendingSaveName = null;
                    pendingSaveBytes = null;
                    pendingSaveIsExport = false;
                    finishExport("error", put(new JSONObject(),
                            "message", "No app on this phone can save files."));
                }
            }
        });
    }

    /** UI thread. The same file through the system share chooser. */
    private void shareExportNative(final String kindIn,
                                   final String titleHint,
                                   final String markdown) {
        final String kind = exportKind(kindIn);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String filename =
                            exportFilename(kind, titleHint, markdown);
                    byte[] bytes = exportBytes(kind, titleHint, markdown);
                    final String token = UpdateProvider.newShareToken();
                    UpdateProvider.pruneShareDir(MainActivity.this, token);
                    File file = UpdateProvider.exportFile(
                            MainActivity.this, kind, token);
                    File dir = file.getParentFile();
                    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                        throw new IllegalStateException("no share folder");
                    }
                    SaveFiles.writeFile(file, bytes);
                    // The name the receiving app sees; the URI is fixed.
                    SaveFiles.writeFile(UpdateProvider.exportNameFile(
                                    MainActivity.this, kind, token),
                            filename.getBytes(Charset.forName("UTF-8")));
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) {
                                finishExport("cancelled",
                                        new JSONObject());
                                return;
                            }
                            Intent intent = new Intent(Intent.ACTION_SEND);
                            intent.setType(exportMime(kind));
                            intent.putExtra(Intent.EXTRA_SUBJECT,
                                    filename.replaceAll(
                                            "(?i)\\.(pdf|docx|xlsx)$", ""));
                            android.net.Uri streamUri =
                                    UpdateProvider.exportUri(kind, token);
                            intent.putExtra(Intent.EXTRA_STREAM, streamUri);
                            intent.setClipData(ClipData.newRawUri(
                                    filename, streamUri));
                            intent.addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            Intent chooser = Intent.createChooser(
                                    intent, "Share " + exportLabel(kind));
                            chooser.addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            try {
                                startActivity(chooser);
                                /* The share sheet is up and the
                                   file is tokenised: terminal. */
                                finishExport("shared",
                                        put(new JSONObject(),
                                                "kind", kind));
                            } catch (Exception e) {
                                finishExport("error",
                                        put(new JSONObject(), "message",
                                                "No app on this phone can "
                                                + "take a "
                                                + exportLabel(kind) + "."));
                            }
                        }
                    });
                } catch (Throwable e) {
                    finishExport("error", put(new JSONObject(),
                            "message", "That " + exportLabel(kind)
                                    + " could not be made."));
                }
            }
        }, "prizora-export").start();
    }

    /* ---------------- Make APK (0.99.76) ----------------
       An HTML app from a reply, packaged into a real .apk on
       this phone: ApkMaker fills the blank shell packed in as
       an asset, signs it with the made-app key kept below, and
       the result lands in Downloads with Install/Share beside
       it. Nothing leaves the phone and no server is involved.
       Answers on the "apk" channel: progress, then one terminal
       done/error echoing the id JS sent. */

    private synchronized boolean beginApk(String apkId) {
        if (apkInFlight) {
            return false;
        }
        apkInFlight = true;
        apkFlightId = apkId;
        return true;
    }

    private void finishApk(String type, JSONObject payload) {
        String apkId;
        synchronized (this) {
            if (!apkInFlight) {
                return;
            }
            apkId = apkFlightId;
            apkInFlight = false;
            apkFlightId = null;
        }
        if (apkId != null) {
            put(payload, "apkId", apkId);
        }
        emitNative("apk", type, payload);
    }

    private void apkProgress(String stage) {
        JSONObject payload = put(new JSONObject(), "stage", stage);
        synchronized (this) {
            if (apkFlightId != null) {
                put(payload, "apkId", apkFlightId);
            }
        }
        emitNative("apk", "progress", payload);
    }

    /** UI thread. Entry point for the makeApk bridge call. */
    private void startMakeApk(final String name, final String html,
                              final boolean internet,
                              final String apkId) {
        if (!beginApk(apkId)) {
            JSONObject refused = put(new JSONObject(), "message",
                    "Still making the last app -- one at a time.");
            if (apkId != null) {
                put(refused, "apkId", apkId);
            }
            emitNative("apk", "error", refused);
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    apkProgress("Packaging the app...");
                    byte[] shell = readAssetBytes("shell.bin");
                    Object[] keyAndCert = madeAppKey();
                    java.security.PrivateKey key =
                            (java.security.PrivateKey) keyAndCert[0];
                    byte[] cert = (byte[]) keyAndCert[1];
                    ApkMaker.Result made = ApkMaker.make(shell, name,
                            html, internet, key, cert);
                    apkProgress("Saving to Downloads...");
                    // The install/share copy first, tokenised like
                    // every share, so Install works even where
                    // Downloads cannot be written directly.
                    String token = UpdateProvider.newShareToken();
                    UpdateProvider.pruneShareDir(MainActivity.this, token);
                    File file = UpdateProvider.exportFile(
                            MainActivity.this, "apk", token);
                    File dir = file.getParentFile();
                    if (dir != null && !dir.isDirectory()
                            && !dir.mkdirs()) {
                        throw new IllegalStateException("no share folder");
                    }
                    SaveFiles.writeFile(file, made.apk);
                    SaveFiles.writeFile(UpdateProvider.exportNameFile(
                                    MainActivity.this, "apk", token),
                            made.fileName.getBytes(
                                    Charset.forName("UTF-8")));
                    synchronized (MainActivity.this) {
                        lastMadeApkToken = token;
                        lastMadeApkName = made.fileName;
                    }
                    String savedName = null;
                    if (Build.VERSION.SDK_INT >= 29) {
                        try {
                            savedName = saveBytesToDownloads(
                                    made.fileName, UpdateProvider.MIME,
                                    made.apk);
                        } catch (Exception ignored) {
                            // The .apk exists and Install/Share work;
                            // Downloads failing is a note, not a loss.
                        }
                    }
                    JSONObject done = new JSONObject();
                    put(done, "name", ApkMaker.cleanName(name));
                    put(done, "fileName", made.fileName);
                    put(done, "packageName", made.packageName);
                    put(done, "size", made.apk.length);
                    put(done, "savedToDownloads", savedName != null);
                    if (savedName != null) {
                        put(done, "savedName", savedName);
                    }
                    finishApk("done", done);
                } catch (ApkMaker.Refused r) {
                    finishApk("error", put(new JSONObject(),
                            "message", r.getMessage()));
                } catch (Throwable e) {
                    finishApk("error", put(new JSONObject(), "message",
                            "That app could not be made. "
                                    + "Nothing was saved."));
                }
            }
        }, "prizora-make-apk").start();
    }

    private byte[] readAssetBytes(String path) throws Exception {
        InputStream in = getAssets().open(path);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /**
     * The made-app signing key: generated once on this phone,
     * kept in app-private storage with the private half locked
     * by the same keystore box as saved secrets where that
     * works. The same key signs every made app forever, which
     * is what lets a re-made app install over its old copy.
     * A key file that exists but will not open is an error,
     * never a silent new key -- a new key would strand every
     * made app behind an uninstall.
     * Returns {PrivateKey, certDer}.
     */
    private Object[] madeAppKey() throws Exception {
        File file = new File(new File(getFilesDir(), "made-apps"),
                "signing-key.txt");
        Charset utf8 = Charset.forName("UTF-8");
        if (file.isFile()) {
            String text = new String(readFileBytes(file), utf8);
            String[] lines = text.split("\n");
            if (lines.length < 3 || !"v1".equals(lines[0].trim())) {
                throw new IllegalStateException("key file shape");
            }
            String stored = lines[1].trim();
            String plain;
            if (SecretBox.isEncrypted(stored)) {
                plain = SecretKeyStore.decrypt(stored);
                if (plain == null) {
                    throw new IllegalStateException("key will not open");
                }
            } else if (stored.startsWith("plain:")) {
                plain = stored.substring("plain:".length());
            } else {
                throw new IllegalStateException("key file shape");
            }
            byte[] pkcs8 = android.util.Base64.decode(plain,
                    android.util.Base64.NO_WRAP);
            byte[] cert = android.util.Base64.decode(lines[2].trim(),
                    android.util.Base64.NO_WRAP);
            java.security.PrivateKey key = java.security.KeyFactory
                    .getInstance("RSA").generatePrivate(
                            new java.security.spec.PKCS8EncodedKeySpec(
                                    pkcs8));
            return new Object[]{key, cert};
        }
        java.security.KeyPair pair = ApkMaker.generateKeyPair();
        byte[] cert = ApkMaker.selfSignedCert(pair);
        String plain = android.util.Base64.encodeToString(
                pair.getPrivate().getEncoded(),
                android.util.Base64.NO_WRAP);
        String locked = SecretKeyStore.encrypt(plain);
        String stored = locked != null ? locked : "plain:" + plain;
        String text = "v1\n" + stored + "\n"
                + android.util.Base64.encodeToString(cert,
                        android.util.Base64.NO_WRAP) + "\n";
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("no key folder");
        }
        SaveFiles.writeFile(file, text.getBytes(utf8));
        return new Object[]{pair.getPrivate(), cert};
    }

    private byte[] readFileBytes(File file) throws Exception {
        InputStream in = new java.io.FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Android's own install prompt for the last made app.
     *  "permission" means Prizora may not install apps yet --
     *  JS offers the system setting, plainly. */
    private String installMadeApkNative() {
        String token;
        synchronized (this) {
            token = lastMadeApkToken;
        }
        if (token == null || !UpdateProvider.exportFile(
                this, "apk", token).isFile()) {
            return "missing";
        }
        if (!canInstallUpdatesNative()) {
            return "permission";
        }
        if (isFinishing() || isDestroyed()) {
            return "error";
        }
        final Uri uri = UpdateProvider.exportUri("apk", token);
        final String name;
        synchronized (this) {
            name = lastMadeApkName;
        }
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, UpdateProvider.MIME);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        intent.setClipData(ClipData.newUri(
                                getContentResolver(),
                                name != null ? name : "Made app", uri));
                    } catch (Exception ignored) { }
                    startActivity(intent);
                } catch (Exception e) {
                    // The file is in Downloads; JS says so on error.
                }
            }
        });
        return "ok";
    }

    private boolean shareMadeApkNative() {
        String token;
        String name;
        synchronized (this) {
            token = lastMadeApkToken;
            name = lastMadeApkName;
        }
        if (token == null || !UpdateProvider.exportFile(
                this, "apk", token).isFile()) {
            return false;
        }
        final Uri uri = UpdateProvider.exportUri("apk", token);
        final String shown = name != null ? name : "Made app.apk";
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType(UpdateProvider.MIME);
                intent.putExtra(Intent.EXTRA_SUBJECT, shown);
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.setClipData(ClipData.newRawUri(shown, uri));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(intent,
                        "Share " + shown);
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(chooser);
                } catch (Exception ignored) { }
            }
        });
        return true;
    }

    /**
     * UI thread. The file in an in-app viewer first (PDF 0.11.11,
     * Word and spreadsheet 0.11.12), so the user can look before
     * anything lands in Downloads. A spreadsheet previews as a
     * table of its cells; a Word doc previews through the PDF
     * viewer, rendered from the same reply, with its Save button
     * saying "Save as Word". Save/Share tapped in either viewer
     * return here through onActivityResult and run the ordinary
     * paths above, for the kind that was previewed.
     */
    private void previewExportNative(final String kindIn,
                                     final String titleHint,
                                     final String markdown) {
        final String kind = exportKind(kindIn);
        pendingPdfTitleHint = titleHint;
        pendingPdfMarkdown = markdown;
        pendingExportKind = kind;
        if ("xlsx".equals(kind)) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        final String filename = exportFilename(
                                kind, titleHint, markdown);
                        final java.util.List<OfficeExportCore.Sheet> sheets =
                                OfficeExportCore.sheetsOf(
                                        markdown, titleHint);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    finishExport("cancelled",
                                            new JSONObject());
                                    return;
                                }
                                SpreadsheetPreviewActivity.setPending(
                                        sheets, filename.replaceAll(
                                                "(?i)\\.xlsx$", ""));
                                try {
                                    startActivityForResult(new Intent(
                                            MainActivity.this,
                                            SpreadsheetPreviewActivity.class),
                                            REQUEST_PDF_PREVIEW);
                                } catch (Exception e) {
                                    SpreadsheetPreviewActivity
                                            .clearPending();
                                    finishExport("error",
                                            put(new JSONObject(), "message",
                                                    "That spreadsheet could "
                                                    + "not be previewed."));
                                }
                            }
                        });
                    } catch (Throwable e) {
                        finishExport("error", put(new JSONObject(),
                                "message",
                                "That spreadsheet could not be made."));
                    }
                }
            }, "prizora-export").start();
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String filename =
                            exportFilename(kind, titleHint, markdown);
                    // Word previews as a PDF of the same reply; the
                    // .docx itself is only made on Save / Share.
                    byte[] pdf = PdfExport.render(markdown, titleHint);
                    File dir = new File(getCacheDir(), "pdf-preview");
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        throw new IllegalStateException("no preview folder");
                    }
                    final File file = new File(dir,
                            "preview-" + UpdateProvider.newShareToken()
                                    + ".pdf");
                    SaveFiles.writeFile(file, pdf);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) {
                                finishExport("cancelled",
                                        new JSONObject());
                                return;
                            }
                            PdfPreviewActivity.setPending(file,
                                    filename.replaceAll(
                                            "(?i)\\.(pdf|docx)$", ""),
                                    "docx".equals(kind)
                                            ? "Save as Word" : null);
                            try {
                                startActivityForResult(new Intent(
                                        MainActivity.this,
                                        PdfPreviewActivity.class),
                                        REQUEST_PDF_PREVIEW);
                            } catch (Exception e) {
                                PdfPreviewActivity.clearPending();
                                finishExport("error",
                                        put(new JSONObject(), "message",
                                                "That " + exportLabel(kind)
                                                + " could not "
                                                + "be previewed."));
                            }
                        }
                    });
                } catch (Throwable e) {
                    finishExport("error", put(new JSONObject(),
                            "message", "That " + exportLabel(kind)
                                    + " could not be made."));
                }
            }
        }, "prizora-export").start();
    }

    /** Orphaned preview PDFs from a killed process never linger. */
    private void sweepPreviewCache() {
        try {
            File dir = new File(getCacheDir(), "pdf-preview");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    try { f.delete(); } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
    }

    private boolean copyTextNative(String text) {
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) {
                return false;
            }
            ClipData clip = ClipData.newPlainText("Prizora", orEmpty(text));
            // This path copies API keys as well as chat text, and the shell
            // cannot tell them apart, so everything is marked sensitive:
            // Android 13+ then shows no clipboard preview of the contents.
            // The literal is ClipDescription.EXTRA_IS_SENSITIVE (API 33);
            // older phones ignore an extra they do not know.
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            clipboard.setPrimaryClip(clip);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String clipNotification(String text, int max) {
        String s = text == null ? "" : text;
        if (s.length() <= max) return s;
        s = s.substring(0, max);
        char last = s.charAt(s.length() - 1);
        if (last >= 0xD800 && last <= 0xDBFF) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** Silently does nothing without notification permission. The
     *  tap opens the chat that replied (batch 7), proved by a
     *  one-time token bound to that chat; the lock-screen version
     *  says nothing but that a reply is ready. */
    private void notifyNative(String title, String body, String chatId) {
        if (isFinishing() || isDestroyed()
                || !hasNamedPermission("notifications")) {
            return;
        }
        try {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || !manager.areNotificationsEnabled()) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(
                    NOTIFICATION_CHANNEL_ID, "Prizora replies",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Lets you know when a reply is ready.");
            manager.createNotificationChannel(channel);

            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int requestCode = 0;
            String validChat = AssistantHandoff.chatId(chatId);
            if (validChat != null) {
                String token =
                        AssistantHandoff.issueNotificationToken(validChat);
                if (token != null) {
                    open.setAction(AssistantHandoff.ACTION);
                    open.putExtra(AssistantHandoff.EXTRA_KIND, "open-chat");
                    open.putExtra(AssistantHandoff.EXTRA_CHAT, validChat);
                    open.putExtra(AssistantHandoff.EXTRA_TOKEN, token);
                    /* Distinct data per chat: intent equality ignores
                       extras, so without this every notification
                       would tap through to the newest chat. */
                    open.setData(android.net.Uri.parse(
                            "prizora://chat/" + validChat));
                    requestCode = validChat.hashCode();
                }
            }
            PendingIntent tap = PendingIntent.getActivity(this, requestCode,
                    open, PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);

            String text = clipNotification(orEmpty(body), 500);
            String heading = clipNotification(
                    title == null || title.length() == 0 ? "Prizora" : title,
                    120);
            Notification.Builder builder =
                    new Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
                            .setSmallIcon(R.drawable.ic_stat_prizora)
                            .setContentTitle(heading)
                            .setTimeoutAfter(24L * 3600 * 1000)
                            .setContentText(text)
                            .setContentIntent(tap)
                            .setAutoCancel(true)
                            .setCategory(Notification.CATEGORY_MESSAGE)
                            // Reply text is private: keep it off a locked screen.
                            .setVisibility(Notification.VISIBILITY_PRIVATE)
                            .setPublicVersion(new Notification.Builder(
                                    this, NOTIFICATION_CHANNEL_ID)
                                    .setSmallIcon(R.drawable.ic_stat_prizora)
                                    .setContentTitle("Prizora")
                                    .setContentText("A reply is ready")
                                    .build());
            if (text.length() > 0) {
                builder.setStyle(new Notification.BigTextStyle().bigText(text));
            }
            manager.notify(nextNotificationId(), builder.build());
        } catch (Exception ignored) {
            // A missed heads-up must never take the app down.
        }
    }

    /**
     * A counter starting from the same number every launch would replace a
     * reply notification still sitting in the shade from the last run of
     * the app, so the id comes from the clock. The last id is remembered
     * only to keep a burst in the same millisecond (or a small clock step
     * backwards) from reusing one; the masked clock wrapping round is a
     * far bigger jump, and is taken as the new starting point.
     */
    private int nextNotificationId() {
        int id = (int) (System.currentTimeMillis() & 0x7fffffffL);
        if (id == 0) {
            id = 1;
        }
        if (id <= lastNotificationId && lastNotificationId - id < 100000) {
            id = lastNotificationId + 1;
            if (id <= 0) {
                id = 1;
            }
        }
        lastNotificationId = id;
        return id;
    }

    /**
     * Open model-generated HTML in the sealed preview screen. The HTML is
     * handed over through PreviewActivity's static holder, never an Intent
     * extra: a large preview would blow the binder transaction limit.
     * Returns false only when there is nothing to show or this Activity is
     * on its way out, so JS can say so instead of falling back to showing
     * the code inside the app page.
     */
    private boolean previewHtmlNative(final String html, final String source) {
        if (html == null || html.trim().length() == 0
                || isFinishing() || isDestroyed()) {
            return false;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                PreviewActivity.setPendingHtml(html, source);
                try {
                    startActivityForResult(new Intent(MainActivity.this, PreviewActivity.class),
                            REQUEST_PREVIEW);
                } catch (Exception e) {
                    PreviewActivity.clearPendingHtml();
                }
            }
        });
        return true;
    }

    private String appVersionNative() {
        try {
            String version = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            if (version != null && version.length() > 0) {
                return version;
            }
        } catch (Exception ignored) { }
        // Only if the package manager somehow cannot answer; keep in sync
        // with the manifest (the real value above is the source of truth).
        return "0.4.2";
    }


    // ------------------------------------------------------------------
    // In-app updates (0.2.7)
    //
    // JS asks GitHub what the latest release is and decides whether it is
    // newer; everything that touches a file or the installer happens here,
    // and the URL JS hands over is treated as a suggestion, not a fact.
    // ------------------------------------------------------------------

    /** The only place an update may come from: this project's releases. */
    private static final String UPDATE_PATH_PREFIX =
            "/retrozcube/prizora/releases/download/";
    private static final long UPDATE_MAX_BYTES = 100L * 1024 * 1024;

    private boolean canInstallUpdatesNative() {
        try {
            return getPackageManager().canRequestPackageInstalls();
        } catch (Exception e) {
            return false;
        }
    }

    /** Android's "install unknown apps" screen, already on this app. */
    private boolean openInstallSettingsNative() {
        if (isFinishing() || isDestroyed()) {
            return false;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent intent = new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                } catch (Exception e) {
                    // A few builds hide that screen; the top-level settings
                    // at least get the user somewhere they can search from.
                    try {
                        startActivity(new Intent(Settings.ACTION_SETTINGS));
                    } catch (Exception ignored) { }
                }
            }
        });
        return true;
    }

    private static boolean plainHttps(URL url) {
        return url != null
                && "https".equalsIgnoreCase(url.getProtocol())
                && url.getUserInfo() == null
                && (url.getPort() == -1 || url.getPort() == 443);
    }

    /**
     * An APK attached to a release of this project, and nothing else. No
     * percent-escapes or dot segments either: a real release asset URL is
     * plain, and anything cleverer is not one we want to install.
     */
    private static boolean isProjectReleaseApk(URL url) {
        if (!plainHttps(url) || !"github.com".equalsIgnoreCase(url.getHost())) {
            return false;
        }
        String path = url.getPath() == null ? "" : url.getPath();
        String lower = path.toLowerCase(Locale.US);
        if (!lower.startsWith(UPDATE_PATH_PREFIX)
                || path.indexOf('%') >= 0
                || path.indexOf("..") >= 0
                || path.indexOf('\\') >= 0) {
            return false;
        }
        // Asset identity (batch 4): exactly <tag>/Prizora.apk.
        String[] seg = path.substring(UPDATE_PATH_PREFIX.length())
                .split("/", -1);
        return seg.length == 2
                && normalizedVersion(seg[0]).length() > 0
                && UpdateProvider.FILE_NAME.equals(seg[1]);
    }

    /**
     * Where GitHub may send that download. Release assets redirect to a
     * signed URL on its asset hosts (release-assets these days, objects
     * before that); a redirect back to github.com has to stay inside this
     * project's release downloads, so a login wall or a moved repo fails
     * plainly instead of downloading a web page and calling it an app.
     */
    private static boolean isAllowedUpdateRedirect(URL url) {
        if (!plainHttps(url)) {
            return false;
        }
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.US);
        if (host.equals("objects.githubusercontent.com")
                || host.equals("release-assets.githubusercontent.com")) {
            return true;
        }
        return isProjectReleaseApk(url);
    }

    private int installedVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Why this file must not be installed, or null when it is a newer build
     * of this very package. Signing is deliberately not checked here:
     * Android compares the signature with the installed app itself and
     * refuses a mismatch, which no check of ours could improve on.
     */
    private String updateFileProblem(File file) {
        return updateFileProblem(file, null);
    }

    private static String normalizedVersion(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        return s.matches("\\d+(\\.\\d+){0,3}") ? s : "";
    }

    private String updateFileProblem(File file, String expectedVersion) {
        PackageInfo info;
        try {
            info = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
        } catch (Exception e) {
            info = null;
        }
        if (info == null || !getPackageName().equals(info.packageName)) {
            return "The downloaded file isn't a Prizora app, so it was thrown away. "
                    + "Nothing was installed.";
        }
        if (info.versionCode <= installedVersionCode()) {
            return "That download turned out not to be newer than the Prizora "
                    + "you already have, so nothing was installed.";
        }
        // Tag versus APK (0.6.0): a release labelled one version whose
        // APK is another -- a mislabelled upload, a swapped asset --
        // is refused by name instead of installed on trust. Trailing
        // zero parts are the same version.
        String expected = normalizedVersion(expectedVersion);
        if (expected.length() > 0) {
            String actual = normalizedVersion(info.versionName);
            String[] e = expected.split("\\."), a = actual.split("\\.");
            boolean same = actual.length() > 0;
            for (int i = 0; same && i < Math.max(e.length, a.length); i++) {
                int ev = i < e.length ? Integer.parseInt(e[i]) : 0;
                int av = i < a.length ? Integer.parseInt(a[i]) : 0;
                if (ev != av) same = false;
            }
            if (!same) {
                return "That release said Prizora " + expected + " but the app inside "
                        + "says " + (actual.length() > 0 ? actual : "something unreadable")
                        + ", so it was thrown away. Nothing was installed.";
            }
        }
        return null;
    }

    private void emitUpdateError(String message, boolean cancelled) {
        emitNative("update", "error",
                put(put(new JSONObject(), "message", message), "cancelled", cancelled));
    }

    private boolean downloadUpdateNative(final String url,
            final String expectedSizeText, final String expectedVersion) {
        /* Claim and clear-cancel under one lock (batch 10): a
           cancel landing between the claim and the clear was
           overwritten and the download ran on. */
        synchronized (updateDownloading) {
            if (!updateDownloading.compareAndSet(false, true)) {
                return false; // ack (batch 4): JS must not wait for ever
            }
            updateCancelRequested.set(false);
        }
        updateExpectedVersion = normalizedVersion(expectedVersion);
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    doDownloadUpdate(url, expectedSizeText);
                } finally {
                    updateConnection = null;
                    updateDownloading.set(false);
                }
            }
        }, "prizora-update");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    private void cancelUpdateDownloadNative() {
        synchronized (updateDownloading) {
            updateCancelRequested.set(true);
        }
        HttpURLConnection conn = updateConnection;
        if (conn != null) {
            try { conn.disconnect(); } catch (Exception ignored) { }
        }
    }

    /** Fsync a directory so a rename inside it survives power loss. */
    static void syncDir(File dir) {
        if (dir == null) return;
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(dir);
            try { in.getFD().sync(); } finally { in.close(); }
        } catch (Exception ignored) { }
    }

    private File updateVersionFile() {
        return new File(UpdateProvider.updateFile(this).getParentFile(),
                "expected-version.txt");
    }

    private String persistedExpectedVersion() {
        if (updateExpectedVersion != null
                && updateExpectedVersion.length() > 0) {
            return updateExpectedVersion;
        }
        try {
            File f = updateVersionFile();
            if (f.isFile() && f.length() < 64) {
                byte[] bytes = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    int read = in.read(bytes);
                    return normalizedVersion(new String(bytes, 0,
                            Math.max(0, read), Charset.forName("UTF-8")));
                } finally { in.close(); }
            }
        } catch (Exception ignored) { }
        return "";
    }

    private void doDownloadUpdate(String urlText, String expectedSizeText) {
        long expected = 0;
        try {
            expected = Math.max(0, Long.parseLong(
                    expectedSizeText == null ? "0" : expectedSizeText.trim()));
        } catch (Exception ignored) { }
        if (expected > UPDATE_MAX_BYTES) {
            emitUpdateError("That update is far larger than Prizora should ever be, "
                    + "so it wasn't downloaded.", false);
            return;
        }
        URL url;
        try {
            url = new URL(urlText == null ? "" : urlText);
        } catch (Exception e) {
            url = null;
        }
        if (!isProjectReleaseApk(url)) {
            emitUpdateError("That download address isn't a Prizora release on "
                    + "GitHub, so nothing was downloaded.", false);
            return;
        }
        // The tag in the address must be the version that was offered.
        String want = updateExpectedVersion;
        if (want != null && want.length() > 0) {
            String path = url.getPath() == null ? "" : url.getPath();
            String[] seg = path.substring(UPDATE_PATH_PREFIX.length())
                    .split("/", -1);
            if (seg.length != 2 || !want.equals(normalizedVersion(seg[0]))
                    || !UpdateProvider.FILE_NAME.equals(seg[1])) {
                emitUpdateError("That download address is not the Prizora " + want
                        + " release that was offered, so nothing was downloaded.", false);
                return;
            }
        }

        File target = UpdateProvider.updateFile(this);
        File part = new File(target.getParentFile(), UpdateProvider.FILE_NAME + ".part");
        HttpURLConnection conn = null;
        try {
            if (!target.getParentFile().isDirectory()
                    && !target.getParentFile().mkdirs()) {
                emitUpdateError("Prizora couldn't make room for the download "
                        + "on this phone.", false);
                return;
            }
            // Redirects are followed by hand so every hop can be checked;
            // HttpURLConnection would happily wander off to any host.
            int status = 0;
            for (int hop = 0; hop <= 5; hop++) {
                conn = (HttpURLConnection) url.openConnection();
                updateConnection = conn;
                if (updateCancelRequested.get()) {
                    // Cancelled before the connection existed for
                    // cancel to disconnect: do not connect at all
                    // and sit out the read timeout (batch 10).
                    conn.disconnect();
                    conn = null;
                    updateConnection = null;
                    emitUpdateError("Download cancelled.", true);
                    return;
                }
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setRequestProperty("User-Agent", "Prizora-Android");
                conn.setRequestProperty("Accept", "application/octet-stream");
                // Identity, so the length GitHub reports is the file's own.
                conn.setRequestProperty("Accept-Encoding", "identity");
                status = conn.getResponseCode();
                if (status != 301 && status != 302 && status != 303
                        && status != 307 && status != 308) {
                    break;
                }
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                conn = null;
                updateConnection = null;
                URL next = null;
                try {
                    next = location == null ? null : new URL(url, location);
                } catch (Exception ignored) { }
                if (!isAllowedUpdateRedirect(next)) {
                    emitUpdateError("GitHub sent the download somewhere Prizora "
                            + "doesn't trust, so it stopped. Nothing was installed.",
                            false);
                    return;
                }
                url = next;
                if (hop == 5) {
                    emitUpdateError("The download kept being passed around and "
                            + "never arrived. Try again later.", false);
                    return;
                }
            }
            if (conn == null || status < 200 || status >= 300) {
                emitUpdateError(status == 404
                        ? "That update file isn't on GitHub any more. "
                                + "Check for updates again."
                        : "GitHub wouldn't hand over the download right now "
                                + "(it answered " + status + "). Try again later.",
                        false);
                return;
            }

            long reported = conn.getContentLengthLong();
            long total = expected > 0 ? expected : Math.max(0, reported);
            if (reported > UPDATE_MAX_BYTES) {
                emitUpdateError("That update is far larger than Prizora should "
                        + "ever be, so it wasn't downloaded.", false);
                return;
            }
            long downloaded = 0;
            int lastPercent = -2;
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(part);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (updateCancelRequested.get()) {
                        out.close();
                        part.delete();
                        emitUpdateError("Download cancelled.", true);
                        return;
                    }
                    downloaded += n;
                    if (downloaded > UPDATE_MAX_BYTES) {
                        out.close();
                        part.delete();
                        emitUpdateError("That update is far larger than Prizora "
                                + "should ever be, so it was thrown away.", false);
                        return;
                    }
                    out.write(buf, 0, n);
                    int percent = total > 0
                            ? (int) Math.min(100, downloaded * 100 / total) : -1;
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        emitNative("update", "progress", put(put(put(new JSONObject(),
                                "percent", percent), "downloaded", downloaded),
                                "total", total));
                    }
                }
                out.flush();
                out.getFD().sync();   // whole on disk before rename
            } finally {
                try { in.close(); } catch (Exception ignored) { }
                try { out.close(); } catch (Exception ignored) { }
            }
            if (updateCancelRequested.get()) {
                part.delete();
                emitUpdateError("Download cancelled.", true);
                return;
            }
            // The size GitHub listed for the asset, when it listed one; the
            // length the server itself promised otherwise. A short or
            // padded file never reaches the installer.
            long wanted = expected > 0 ? expected : reported;
            if (downloaded == 0 || (wanted > 0 && downloaded != wanted)) {
                part.delete();
                emitUpdateError("The download didn't arrive whole, so it was "
                        + "thrown away. Try again -- a steadier connection helps.",
                        false);
                return;
            }
            String problem = updateFileProblem(part, updateExpectedVersion);
            if (problem != null) {
                part.delete();
                emitUpdateError(problem, false);
                return;
            }
            if (target.exists() && !target.delete()) {
                part.delete();
                emitUpdateError("An older download is in the way and couldn't "
                        + "be cleared. Try again in a moment.", false);
                return;
            }
            if (!part.renameTo(target)) {
                part.delete();
                emitUpdateError("The download finished but couldn't be kept "
                        + "on this phone. Try again.", false);
                return;
            }
            syncDir(target.getParentFile());
            // Persist which version was offered (batch 4).
            try {
                SaveFiles.writeFile(updateVersionFile(),
                        (updateExpectedVersion == null ? ""
                                : updateExpectedVersion)
                                .getBytes(Charset.forName("UTF-8")));
            } catch (Exception ignored) { }
            emitNative("update", "done", put(new JSONObject(), "size", downloaded));
        } catch (Exception e) {
            try { part.delete(); } catch (Exception ignored) { }
            if (updateCancelRequested.get()) {
                emitUpdateError("Download cancelled.", true);
            } else if (e instanceof UnknownHostException
                    || e instanceof ConnectException) {
                emitUpdateError("Couldn't reach GitHub. Check your internet "
                        + "connection, then try again.", false);
            } else if (e instanceof SocketTimeoutException) {
                emitUpdateError("The download stalled and timed out. "
                        + "Try again -- a steadier connection helps.", false);
            } else {
                emitUpdateError("The download didn't finish. Nothing was "
                        + "installed; try again later.", false);
            }
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) { }
            }
        }
    }

    /**
     * Show Android's own install prompt for the downloaded update.
     * "permission" means the user has not allowed Prizora to install apps
     * yet, "missing" that there is nothing sound to install.
     */
    private String installUpdateNative() {
        File file = UpdateProvider.updateFile(this);
        if (!file.isFile()
                || updateFileProblem(file, persistedExpectedVersion()) != null) {
            return "missing";
        }
        if (!canInstallUpdatesNative()) {
            return "permission";
        }
        if (isFinishing() || isDestroyed()) {
            return "error";
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(UpdateProvider.UPDATE_URI, UpdateProvider.MIME);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        intent.setClipData(ClipData.newUri(getContentResolver(),
                                "Prizora update", UpdateProvider.UPDATE_URI));
                    } catch (Exception ignored) { }
                    startActivity(intent);
                } catch (Exception e) {
                    emitUpdateError("Android wouldn't open its install screen. "
                            + "The download is kept -- try Install again.", false);
                }
            }
        });
        return "ok";
    }

    /** After an update lands, the APK that brought it is just dead weight. */
    private void clearStaleUpdate() {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File file = UpdateProvider.updateFile(MainActivity.this);
                    if (file.isFile() && updateFileProblem(file,
                            persistedExpectedVersion()) != null) {
                        file.delete();
                        try { updateVersionFile().delete(); }
                        catch (Exception ignored) { }
                    }
                    File part = new File(file.getParentFile(),
                            UpdateProvider.FILE_NAME + ".part");
                    if (part.isFile()) {
                        part.delete();
                    }
                } catch (Exception ignored) { }
            }
        }, "prizora-update-cleanup");
        thread.setDaemon(true);
        thread.start();
    }

    // ------------------------------------------------------------------
    // App-private file storage (0.5.0)
    //
    // JS owns the layout (core.json, chats/<id>.json, media/<hash>.jpg,
    // backups/, recovery/); the shell owns the safety. Every path is a
    // short relative name under one private directory -- no absolute
    // paths, no "..", no separators JS did not ask for, and the
    // canonical result is checked to still be inside. Writes are
    // atomic: a temp file in the same directory, flushed and synced,
    // the previous copy kept as <name>.bak, then a rename. A crash or
    // a full disk therefore leaves the old file, the new file, or a
    // missing primary with a good .bak -- never half a JSON document.
    // Calls are synchronous on the bridge thread, which is what lets
    // the web app keep its old load/save meaning; files are one chat
    // or one photo each, so no single call is huge.

    private File storageRoot() {
        return new File(getFilesDir(), "prizora-data");
    }

    private File storageFile(String relative) {
        if (relative == null || relative.length() == 0 || relative.length() > 200
                || relative.startsWith("/") || relative.contains("..")
                || !relative.matches("[A-Za-z0-9._/-]+")) {
            return null;
        }
        try {
            File root = storageRoot().getCanonicalFile();
            File file = new File(root, relative).getCanonicalFile();
            return file.getPath().startsWith(root.getPath() + File.separator)
                    ? file : null;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean storageWriteBytes(String relative, byte[] bytes) {
        /* One writer at a time, app and pill alike (batch 10):
           the attachment thread and a JS save could run the
           .bak rename dance on the same file at once, and one
           writer's backup delete could strand the other's save.
           AssistantStore.WRITE_LOCK is the shared lock. */
        synchronized (AssistantStore.WRITE_LOCK) {
            return storageWriteBytesLocked(relative, bytes);
        }
    }

    private boolean storageWriteBytesLocked(String relative, byte[] bytes) {
        File target = storageFile(relative);
        if (target == null || bytes == null) {
            return false;
        }
        File dir = target.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            return false;
        }
        // Unique temp name (batch 4): two writers (app + pill
        // inbox paths, a retry racing a save) must never share one
        // temp file and rename each other's half-written bytes.
        File temp = new File(dir, target.getName() + ".tmp-"
                + System.nanoTime() + "-"
                + java.util.UUID.randomUUID().toString());
        File bak = new File(dir, target.getName() + ".bak");
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (target.isFile()) {
                if (bak.exists() && !bak.delete()) {
                    temp.delete();
                    return false;
                }
                if (!target.renameTo(bak)) {
                    temp.delete();
                    return false;
                }
            }
            if (!temp.renameTo(target)) {
                // Put the old copy back rather than leave a hole.
                if (!target.exists() && bak.isFile()) {
                    bak.renameTo(target);
                }
                temp.delete();
                return false;
            }
            syncDir(dir);   // the rename itself survives power loss
            return true;
        } catch (Exception e) {
            // Full disk included: JS gets a plain false and keeps the
            // "not saved" banner up. The old file was not touched
            // unless the rename dance above already preserved it.
            try { temp.delete(); } catch (Exception ignored) { }
            return false;
        }
    }

    private byte[] storageReadBytes(String relative) {
        File file = storageFile(relative);
        if (file == null || !file.isFile() || file.length() > 256L * 1024 * 1024) {
            return null;
        }
        InputStream in = null;
        try {
            in = new java.io.FileInputStream(file);
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream((int) Math.min(file.length(), 1 << 20));
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) { }
            }
        }
    }

    private String storageListNative(String relative) {
        JSONArray names = new JSONArray();
        File dir = (relative == null || relative.length() == 0)
                ? storageRoot() : storageFile(relative);
        String[] list = dir == null ? null : dir.list();
        if (list != null) {
            for (String name : list) {
                if (!name.contains(".tmp")) {
                    names.put(name);
                }
            }
        }
        return names.toString();
    }

    private void storageWalk(File dir, String prefix, JSONArray files) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String path = prefix.length() == 0 ? child.getName()
                    : prefix + "/" + child.getName();
            if (child.isDirectory()) {
                storageWalk(child, path, files);
            } else if (!child.getName().contains(".tmp")) {
                files.put(put(put(new JSONObject(), "path", path),
                        "bytes", child.length()));
            }
        }
    }

    private String storageInfoNative() {
        JSONArray files = new JSONArray();
        File root = storageRoot();
        storageWalk(root, "", files);
        long free = 0;
        try {
            free = getFilesDir().getUsableSpace();
        } catch (Exception ignored) { }
        return put(put(new JSONObject(), "files", files), "freeBytes", free).toString();
    }

    /** One tokenised share file per share, served by UpdateProvider
     *  only to the app the user picks. The file is written off the
     *  UI thread (M12) -- a backup can be megabytes -- and only the
     *  chooser itself is shown on it. */
    private void shareBackupNative(final String text) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String token;
                try {
                    token = UpdateProvider.newShareToken();
                    UpdateProvider.pruneShareDir(MainActivity.this, token);
                    File file = UpdateProvider.backupFile(
                            MainActivity.this, token);
                    SaveFiles.writeFile(file, orEmpty(text)
                            .getBytes(Charset.forName("UTF-8")));
                } catch (Exception e) {
                    emitBackupShareError();
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) {
                            /* No chooser after leaving, but the
                               file guard still settles (batch 24). */
                            emitBackupShareError();
                            return;
                        }
                        try {
                            Intent intent = new Intent(Intent.ACTION_SEND);
                            intent.setType("application/json");
                            intent.putExtra(Intent.EXTRA_SUBJECT,
                                    "Prizora backup");
                            android.net.Uri backupUri =
                                    UpdateProvider.backupUri(token);
                            intent.putExtra(Intent.EXTRA_STREAM, backupUri);
                            intent.setClipData(ClipData.newRawUri(
                                    "Prizora backup", backupUri));
                            intent.addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            Intent chooser = Intent.createChooser(intent,
                                    "Share Prizora backup");
                            chooser.addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(chooser);
                            emitNative("file", "shared",
                                    put(new JSONObject(),
                                            "exportId", "not-an-export"));
                        } catch (Exception e) {
                            emitBackupShareError();
                        }
                    }
                });
            }
        }, "prizora-share-backup").start();
    }

    private void emitBackupShareError() {
        /* Tagged not-an-export: this answer must never release an
           export's guard. */
        emitNative("file", "error", put(put(new JSONObject(), "message",
                "That backup could not be shared. Saving it to a file still works."),
                "exportId", "not-an-export"));
    }

    // ------------------------------------------------------------------
    // Share to Prizora, file attachments and shortcuts (0.7.0)
    //
    // Other apps hand us text, links, photos and documents through
    // ACTION_SEND / SEND_MULTIPLE / PROCESS_TEXT, the launcher hands
    // us shortcut taps, and the + sheet hands us whatever the user
    // picks. All three end up in one pipeline: read the bytes (capped,
    // on a background thread, only through the Uri Android granted),
    // turn documents into text on this phone (FileExtract/PdfText),
    // shrink photos, put the results in Prizora's private storage,
    // and tell JS what is waiting. The original file is never kept,
    // nothing is uploaded anywhere, and nothing is ever auto-sent:
    // JS stages it in a composer for the user to look at first.
    //
    // A share that cold-starts the app arrives long before the web
    // app exists, so events queue here until JS says it is ready.
    // That queue is also why a share mid-stream cannot be dropped by
    // a page that happens to be rebuilding itself.

    static final String ACTION_NEW_CHAT = "com.retrozcube.prizora.action.NEW_CHAT";
    static final String ACTION_LIVE_TALK = "com.retrozcube.prizora.action.LIVE_TALK";
    private static final int MAX_ATTACHMENT_BYTES = 64 * 1024 * 1024;
    private static final int MAX_INCOMING_FILES = 10;
    private static final int MAX_SHARED_TEXT = 100000;

    private final List<Object[]> incomingQueue = new ArrayList<Object[]>();
    private boolean incomingJsReady;
    // One extraction at a time, a short queue behind it: repeated
    // shares from another app must not spawn unbounded threads each
    // holding a 64 MB file, or fill storage faster than the user
    // can look at what arrived.
    private final ExecutorService attachmentExecutor = new ThreadPoolExecutor(
            1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(3),
            new ThreadPoolExecutor.AbortPolicy());

    private void deliverIncoming(String channel, String type, JSONObject payload) {
        /* Emit under the lock (batch 10): checking readiness,
           releasing, then emitting let a share that arrived just
           after JS-ready overtake the queued share ahead of it.
           emitNative only posts to the UI thread, so holding the
           lock across it cannot re-enter here. */
        synchronized (incomingQueue) {
            if (!incomingJsReady) {
                if (incomingQueue.size() < 20) {
                    incomingQueue.add(new Object[]{channel, type, payload});
                }
                return;
            }
            emitNative(channel, type, payload);
        }
    }

    private void incomingReadyNative() {
        synchronized (incomingQueue) {
            incomingJsReady = true;
            for (Object[] event : incomingQueue) {
                emitNative((String) event[0], (String) event[1],
                        (JSONObject) event[2]);
            }
            incomingQueue.clear();
        }
    }

    private static String safeStringExtra(Intent intent, String name) {
        try { return intent.getStringExtra(name); }
        catch (Throwable ignored) { return null; }
    }

    private static CharSequence safeCharSequenceExtra(Intent intent, String name) {
        try { return intent.getCharSequenceExtra(name); }
        catch (Throwable ignored) { return null; }
    }

    /** One intent from outside: a shortcut, a share, or nothing. */
    private void handleIncomingIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (AssistantHandoff.ACTION.equals(action)) {
            // The assistant pill, or something dressed as it. The
            // one-time token decides: the user's own tap does what
            // was tapped, anything else can at most stage words
            // unsent, and never opens a microphone.
            String text = AssistantHandoff.capText(
                    safeStringExtra(intent, AssistantHandoff.EXTRA_TEXT));
            String token = safeStringExtra(intent,
                    AssistantHandoff.EXTRA_TOKEN);
            String namedChat = AssistantHandoff.chatId(
                    safeStringExtra(intent, AssistantHandoff.EXTRA_CHAT));
            String decided = AssistantHandoff.decide(
                    safeStringExtra(intent, AssistantHandoff.EXTRA_KIND), text,
                    AssistantHandoff.spendToken(token)
                            || AssistantHandoff.spendNotificationToken(
                                    token, namedChat));
            if (decided != null) {
                JSONObject payload = put(put(new JSONObject(),
                        "action", decided), "text", text);
                // A chat id only ever rides a proven tap: decide()
                // has already refused every named-chat kind without
                // the token, and the id itself must look like one.
                String chatId = namedChat;
                if (chatId != null && !"staged".equals(decided)) {
                    put(payload, "chatId", chatId);
                }
                deliverIncoming("incoming", "assistant", payload);
            }
            return;
        }
        if (ACTION_NEW_CHAT.equals(action) || ACTION_LIVE_TALK.equals(action)) {
            deliverIncoming("incoming", "shortcut", put(new JSONObject(), "action",
                    ACTION_LIVE_TALK.equals(action) ? "live" : "new-chat"));
            return;
        }
        boolean processText = Intent.ACTION_PROCESS_TEXT.equals(action);
        if (!processText && !Intent.ACTION_SEND.equals(action)
                && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return;
        }
        CharSequence shared = processText
                ? safeCharSequenceExtra(intent, Intent.EXTRA_PROCESS_TEXT)
                : safeCharSequenceExtra(intent, Intent.EXTRA_TEXT);
        String text = shared == null ? "" : shared.toString();
        String subject = orEmpty(safeStringExtra(intent, Intent.EXTRA_SUBJECT));
        List<Uri> uris = urisFrom(intent);
        if (text.trim().length() == 0 && subject.trim().length() == 0 && uris.isEmpty()) {
            return;
        }
        final JSONArray notes = new JSONArray();
        if (text.length() > MAX_SHARED_TEXT) {
            text = text.substring(0, MAX_SHARED_TEXT);
            notes.put("That shared text was very long, so only the first part was kept.");
        }
        final String sharedText = text;
        final String sharedSubject = subject.length() > 500
                ? subject.substring(0, 500) : subject;
        final List<Uri> files = uris;
        if (!files.isEmpty()) {
            deliverIncoming("attachments", "working",
                    put(new JSONObject(), "count", files.size()));
        }
        // Reading and extracting can take a second or two for a book;
        // never on the UI thread, and the grant on these Uris lasts
        // as long as this Activity does.
        Runnable work = new Runnable() {
            @Override
            public void run() {
                JSONObject payload = processFiles(files);
                put(payload, "hadFiles", !files.isEmpty());
                put(payload, "text", sharedText);
                put(payload, "subject", sharedSubject);
                JSONArray errors = payload.optJSONArray("errors");
                for (int i = 0; i < notes.length(); i++) {
                    if (errors != null) errors.put(notes.optString(i));
                }
                deliverIncoming("incoming", "share", payload);
            }
        };
        try {
            attachmentExecutor.execute(work);
        } catch (RejectedExecutionException busy) {
            JSONObject payload = new JSONObject();
            put(payload, "files", new JSONArray());
            put(payload, "photos", new JSONArray());
            JSONArray errors = new JSONArray();
            errors.put("Prizora is still reading earlier attachments, so this share was not taken in. Try again in a moment.");
            put(payload, "errors", errors);
            put(payload, "hadFiles", !files.isEmpty());
            put(payload, "text", sharedText);
            put(payload, "subject", sharedSubject);
            deliverIncoming("incoming", "share", payload);
        }
    }

    /** Stream extras and clip data, de-duplicated, capped.
     *  content:// only, from shares and the picker alike (H5): a
     *  file:// Uri is not a grant, and reading it would use the
     *  app's own privileges on whatever path it names -- including
     *  Prizora's private storage, which a hostile picker or share
     *  could point straight at. */
    private List<Uri> urisFrom(Intent intent) {
        List<Uri> out = new ArrayList<Uri>();
        Set<String> seen = new HashSet<String>();
        try {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) addUri(out, seen, (Uri) stream);
        } catch (Throwable ignored) { }
        if (out.size() < MAX_INCOMING_FILES) {
            try {
                ArrayList<Uri> many = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (many != null) {
                    int examined = 0;
                    for (Uri uri : many) {
                        if (++examined > MAX_INCOMING_FILES * 4
                                || out.size() >= MAX_INCOMING_FILES) break;
                        addUri(out, seen, uri);
                    }
                }
            } catch (Throwable ignored) { }
        }
        if (out.size() < MAX_INCOMING_FILES) {
            try {
                ClipData clip = intent.getClipData();
                if (clip != null) {
                    int most = Math.min(clip.getItemCount(), MAX_INCOMING_FILES * 4);
                    for (int i = 0; i < most && out.size() < MAX_INCOMING_FILES; i++) {
                        try { addUri(out, seen, clip.getItemAt(i).getUri()); }
                        catch (Throwable ignored) { }
                    }
                }
            } catch (Throwable ignored) { }
        }
        try {
            if (intent.getData() != null && out.isEmpty()) {
                addUri(out, seen, intent.getData());
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void addUri(List<Uri> out, Set<String> seen, Uri uri) {
        if (uri == null || out.size() >= MAX_INCOMING_FILES) return;
        if (!"content".equals(uri.getScheme())) return;
        String key = uri.toString();
        if (key.length() > 4096) return;
        if (seen.add(key)) out.add(uri);
    }

    /** UI thread. The system picker, several files at once. */
    private void pickFilesNative() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Everything, deliberately: Android's idea of a code file's
        // type is unreliable enough that a tidy filter greys out half
        // of what people attach. Unsupported files are refused in
        // plain words after the pick instead.
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQUEST_PICK_FILES);
        } catch (Exception e) {
            emitNative("attachments", "error", put(new JSONObject(), "message",
                    "No app on this phone can pick files."));
        }
    }

    /**
     * UI thread. Photos through the same native pipeline as files
     * and shares (0.9.1), not the WebView file chooser. A real phone
     * showed why: a photo picked in Google Photos could simply not
     * be there at send -- the chooser result, a cloud item still
     * downloading, and an Image decode in the page all failed or
     * lagged silently, with no loading state and Send live the whole
     * time, so the message went out text-only and the model quite
     * rightly said it had no context. Here the picker is the same
     * GET_CONTENT the WebView asked for (Google Photos included),
     * but the Uris Android granted are read here, on a background
     * thread, shrunk and stored by processFiles, and every failure
     * comes back by name. JS shows the working state and holds Send
     * until the photo is really staged.
     */
    private void pickPhotosNative() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQUEST_PICK_PHOTOS);
        } catch (Exception e) {
            emitNative("attachments", "error", put(new JSONObject(), "message",
                    "No app on this phone can pick photos."));
        }
    }

    private void finishPickFiles(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) {
            emitNative("attachments", "cancelled", new JSONObject());
            return;
        }
        final List<Uri> uris = urisFrom(data);
        if (uris.isEmpty()) {
            // Said yes, handed over nothing: plain, never a silent
            // composer with the attachment missing.
            emitNative("attachments", "error", put(new JSONObject(), "message",
                    "The picker didn't hand over anything Prizora can "
                            + "safely read. Try picking it again from "
                            + "Documents or Downloads."));
            return;
        }
        emitNative("attachments", "working", put(new JSONObject(), "count", uris.size()));
        try {
            attachmentExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    emitNative("attachments", "picked", processFiles(uris));
                }
            });
        } catch (RejectedExecutionException busy) {
            JSONObject payload = new JSONObject();
            put(payload, "files", new JSONArray());
            put(payload, "photos", new JSONArray());
            JSONArray errors = new JSONArray();
            errors.put("Prizora is still reading earlier attachments. Try that pick again in a moment.");
            put(payload, "errors", errors);
            emitNative("attachments", "picked", payload);
        }
    }

    /**
     * Uris to staged attachments. Each file succeeds or fails on its
     * own, by name, so one bad pick never costs the other four.
     * Document text lands in attachments/<hash>.txt and photos in
     * media/ -- JS gets small metadata, never a book over the bridge.
     */
    private JSONObject processFiles(List<Uri> uris) {
        JSONArray files = new JSONArray();
        JSONArray photos = new JSONArray();
        JSONArray errors = new JSONArray();
        long batchBytes = 0;
        for (Uri uri : uris) {
            String name = cleanFileName(displayName(uri, "Shared file"));
            try {
                String mime = getContentResolver().getType(uri);
                // Batch cap BEFORE reading (batch 4): the provider's
                // declared size decides first, and the stream itself
                // is capped at what the batch has left, so peak
                // memory never holds a file already known too big.
                long declared = declaredSize(uri);
                if (declared > 0 && batchBytes + declared
                        > 128L * 1024 * 1024) {
                    errors.put(name + " was not read: those attachments together are over 128 MB. Send some first, then add the rest.");
                    continue;
                }
                long room = 128L * 1024 * 1024 - batchBytes;
                byte[] bytes = readCapped(uri,
                        (int) Math.min(MAX_ATTACHMENT_BYTES, room));
                if (bytes != null) batchBytes += bytes.length;
                if (bytes == null && room < MAX_ATTACHMENT_BYTES) {
                    errors.put(name + " was not read: those attachments together are over 128 MB. Send some first, then add the rest.");
                    continue;
                }
                if (bytes == null) {
                    errors.put(name + " is over 64 MB, which is more than Prizora will "
                            + "read in one go. A smaller copy, or the part you need, works.");
                    continue;
                }
                FileExtract.Result got = FileExtract.extract(name, mime, bytes);
                if ("image".equals(got.kind)) {
                    String stored = storePhoto(bytes);
                    if (stored == null) {
                        errors.put(isHeicLike(name, mime, bytes)
                                ? name + " is a HEIC/HEIF photo this phone "
                                        + "couldn't decode. A JPG copy of "
                                        + "it will work."
                                : name + " couldn't be read as a photo. "
                                        + "A JPG or PNG works.");
                    } else {
                        photos.put(put(put(new JSONObject(), "ref", stored), "name", name));
                    }
                    continue;
                }
                if (got.error != null) {
                    errors.put(name + ": " + got.error);
                    continue;
                }
                JSONObject file = new JSONObject();
                put(file, "name", name);
                put(file, "kind", got.kind);
                put(file, "bytes", bytes.length);
                put(file, "pages", got.pages);
                put(file, "chars", got.text.length());
                put(file, "tokens", FileExtract.estimateTokens(got.text));
                put(file, "quality", got.quality);
                put(file, "clipped", got.truncated);
                if (got.text.length() > 0) {
                    String stored = storeAttachmentText(got.text);
                    if (stored == null) {
                        errors.put(name + " was read, but its text couldn't be saved -- "
                                + "the phone's storage may be full.");
                        continue;
                    }
                    put(file, "stored", stored);
                }
                if ("pdf".equals(got.kind) && !"good".equals(got.quality)) {
                    // A scan, or glyphs with no names: render the first
                    // pages now, while the bytes are here, so the user
                    // can choose photos for a vision model instead of
                    // sending mojibake. The PDF itself is not kept.
                    JSONArray pages = new JSONArray();
                    for (String ref : renderPdfPages(bytes, 3)) {
                        pages.put(ref);
                    }
                    put(file, "pagePhotos", pages);
                }
                files.put(file);
            } catch (Throwable e) {
                // A hostile file can exhaust memory inside a parser;
                // that file fails by name, the app does not.
                errors.put(name + " couldn't be read safely. It may have moved, be damaged, or be too much for this phone to unpack.");
            }
        }
        JSONObject out = new JSONObject();
        put(out, "files", files);
        put(out, "photos", photos);
        put(out, "errors", errors);
        return out;
    }

    private static String cleanFileName(String name) {
        String n = name == null ? "" : name;
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) {
            n = n.substring(slash + 1);
        }
        n = n.replaceAll("[\\u0000-\\u001F\\u007F]", "").trim();
        if (n.length() == 0) {
            n = "Shared file";
        }
        return n.length() > 120 ? n.substring(0, 120) : n;
    }

    /** The provider's declared size, or -1 when it will not say. */
    private long declaredSize(Uri uri) {
        android.database.Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()
                    && !cursor.isNull(0)) {
                return cursor.getLong(0);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Exception ignored) { }
            }
        }
        return -1;
    }

    /** The whole file, or null when it is over the cap. A provider
     *  that hangs (batch 4) is cut off: a watchdog closes the
     *  stream at the deadline, so one stuck provider cannot hold
     *  the single attachment thread for ever. */
    private byte[] readCapped(Uri uri, final int cap) throws Exception {
        final InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new IllegalStateException("not readable");
        }
        final long deadline = SystemClock.elapsedRealtime() + 120000L;
        Thread watchdog = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(120000L); } catch (Exception ignored) { }
                try { in.close(); } catch (Exception ignored) { }
            }
        }, "prizora-provider-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            long declared = declaredSize(uri);
            int hint = declared > 0
                    ? (int) Math.min(cap, declared) : 32768;
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                    Math.max(8192, hint));
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) > 0) {
                if (SystemClock.elapsedRealtime() > deadline) {
                    throw new IllegalStateException("provider timed out");
                }
                if (out.size() + n > cap) {
                    return null;
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            watchdog.interrupt();
            try { in.close(); } catch (Exception ignored) { }
        }
    }

    private static String hashName(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                out.append(String.format(Locale.US, "%02x", digest[i] & 0xFF));
            }
            return out.toString();
        } catch (Exception e) {
            return String.valueOf(Math.abs(java.util.Arrays.hashCode(bytes)));
        }
    }

    /** Same size is not same content (batch 4). */
    private static boolean sameContent(File file, byte[] bytes) {
        try {
            byte[] have = new byte[bytes.length];
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            try {
                int off = 0, n;
                while (off < have.length
                        && (n = in.read(have, off, have.length - off)) > 0) {
                    off += n;
                }
                return off == have.length
                        && java.util.Arrays.equals(have, bytes);
            } finally { in.close(); }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean attachmentStorageFull(long adding) {
        try {
            long total = 0;
            for (String dir : new String[]{"attachments", "media"}) {
                File folder = storageFile(dir);
                File[] files = folder == null ? null : folder.listFiles();
                if (files != null) {
                    for (File f : files) {
                        total += Math.max(0, f.length());
                        if (total + adding > 512L * 1024 * 1024) return true;
                    }
                }
            }
            return total + adding > 512L * 1024 * 1024;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String storeAttachmentText(String text) {
        byte[] bytes = text.getBytes(Charset.forName("UTF-8"));
        String name = hashName(bytes) + "-" + text.length() + ".txt";
        File existing = storageFile("attachments/" + name);
        if (existing != null && existing.isFile() && existing.length() == bytes.length
                && sameContent(existing, bytes)) {
            return name;        // the same document, attached again
        }
        if (attachmentStorageFull(bytes.length)) return null;
        return storageWriteBytes("attachments/" + name, bytes) ? name : null;
    }

    private String storeJpeg(byte[] jpeg) {
        String name = hashName(jpeg) + "-" + jpeg.length + ".jpg";
        File existing = storageFile("media/" + name);
        if (existing != null && existing.isFile() && existing.length() == jpeg.length
                && sameContent(existing, jpeg)) {
            return name;
        }
        if (attachmentStorageFull(jpeg.length)) return null;
        return storageWriteBytes("media/" + name, jpeg) ? name : null;
    }

    /**
     * A shared or picked photo, shrunk the way the web picker shrinks
     * one (1280px, readable text kept), uprighted from its EXIF, and
     * stored as a plain JPEG -- which also leaves the original's
     * location and camera metadata behind, as it should.
     */
    /** HEIC/HEIF/AVIF by magic, name or type: phones that cannot
     *  decode them should say that, not "not a photo" (M13). */
    private static boolean isHeicLike(String name, String mime, byte[] bytes) {
        String type = mime == null ? "" : mime.toLowerCase(Locale.US);
        if (type.contains("heic") || type.contains("heif")
                || type.contains("avif")) {
            return true;
        }
        String ext = FileExtract.extensionOf(name);
        if ("heic".equals(ext) || "heif".equals(ext) || "avif".equals(ext)) {
            return true;
        }
        if (bytes != null && bytes.length >= 12) {
            String brand = new String(bytes, 4, 8,
                    Charset.forName("ISO-8859-1"));
            return brand.startsWith("ftypheic") || brand.startsWith("ftypheix")
                    || brand.startsWith("ftyphevc")
                    || brand.startsWith("ftypmif1")
                    || brand.startsWith("ftypavif");
        }
        return false;
    }

    private String storePhoto(byte[] bytes) {
        Bitmap bitmap = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > 30000 || bounds.outHeight > 30000
                    || (long) bounds.outWidth * bounds.outHeight > 120000000L) {
                return null;
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (bitmap == null) {
                return null;
            }
            bitmap = upright(bitmap, bytes);
            bitmap = fitWithin(bitmap, 1280);
            bitmap = flattenOnWhite(bitmap);
            byte[] jpeg = encodeJpeg(bitmap, 85);
            int side = 1024;
            while (jpeg != null && jpeg.length > 1100000 && side >= 320) {
                bitmap = fitWithin(bitmap, side);
                jpeg = encodeJpeg(bitmap, side > 640 ? 78 : 68);
                side = side * 3 / 4;
            }
            return jpeg == null || jpeg.length > 1600000 ? null : storeJpeg(jpeg);
        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            return null;
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    private static Bitmap fitWithin(Bitmap bitmap, int maxSide) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int biggest = Math.max(w, h);
        if (biggest <= maxSide) {
            return bitmap;
        }
        float scale = (float) maxSide / biggest;
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), true);
        if (scaled != bitmap) {
            bitmap.recycle();
        }
        return scaled;
    }

    private static Bitmap upright(Bitmap bitmap, byte[] bytes) {
        try {
            int orientation = new ExifInterface(new ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
            Matrix matrix = new Matrix();
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
                matrix.postRotate(90);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                matrix.postRotate(180);
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
                matrix.postRotate(270);
            } else if (orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL) {
                matrix.postScale(-1, 1);
            } else if (orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL) {
                matrix.postScale(1, -1);
            } else if (orientation == ExifInterface.ORIENTATION_TRANSPOSE) {
                matrix.postRotate(90);
                matrix.postScale(-1, 1);
            } else if (orientation == ExifInterface.ORIENTATION_TRANSVERSE) {
                matrix.postRotate(270);
                matrix.postScale(-1, 1);
            } else {
                return bitmap;
            }
            Bitmap turned = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (turned != bitmap) {
                bitmap.recycle();
            }
            return turned;
        } catch (Exception e) {
            return bitmap;
        }
    }

    /**
     * JPEG has no transparency, and the encoder turns clear pixels
     * black (M13): a transparent logo arrived as a black box.
     * Composite onto white first, the way it would print.
     */
    private static Bitmap flattenOnWhite(Bitmap bitmap) {
        if (bitmap == null || !bitmap.hasAlpha()) {
            return bitmap;
        }
        Bitmap flat = Bitmap.createBitmap(bitmap.getWidth(),
                bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(flat);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(bitmap, 0, 0, null);
        flat.setHasAlpha(false);
        bitmap.recycle();
        return flat;
    }

    private static byte[] encodeJpeg(Bitmap bitmap, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        return bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                ? out.toByteArray() : null;
    }

    /**
     * The first pages of a PDF with no readable text, drawn by
     * Android's own renderer at a size a vision model can read.
     * Three, because three photos is what a message carries; the UI
     * says plainly when a longer scan was cut there.
     */
    private List<String> renderPdfPages(byte[] bytes, int most) {
        List<String> out = new ArrayList<String>();
        File temp = null;
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
        try {
            temp = File.createTempFile("prizora-pages", ".pdf", getCacheDir());
            FileOutputStream stream = new FileOutputStream(temp);
            try {
                stream.write(bytes);
            } finally {
                stream.close();
            }
            descriptor = ParcelFileDescriptor.open(temp,
                    ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
            int count = Math.min(most, renderer.getPageCount());
            for (int i = 0; i < count; i++) {
                PdfRenderer.Page page = renderer.openPage(i);
                Bitmap bitmap = null;
                try {
                    int pageW = Math.max(1, page.getWidth());
                    int pageH = Math.max(1, page.getHeight());
                    double scale = Math.min(1280.0 / pageW, 1800.0 / pageH);
                    scale = Math.min(4, scale);
                    int width = Math.max(1, Math.min(1280, (int) Math.round(pageW * scale)));
                    int height = Math.max(1, Math.min(1800, (int) Math.round(pageH * scale)));
                    if ((long) width * height > 1280L * 1800L) continue;
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.WHITE);
                    page.render(bitmap, null, null,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    byte[] jpeg = encodeJpeg(bitmap, 85);
                    if (jpeg != null && jpeg.length > 1300000) {
                        jpeg = encodeJpeg(bitmap, 72);
                    }
                    String stored = jpeg == null ? null : storeJpeg(jpeg);
                    if (stored != null) {
                        out.add(stored);
                    }
                } finally {
                    if (bitmap != null) {
                        bitmap.recycle();
                    }
                    page.close();
                }
            }
        } catch (Throwable ignored) {
            // A PDF Android will not draw either: JS says so, and the
            // text choice (if any) is still there.
        } finally {
            if (renderer != null) {
                try { renderer.close(); } catch (Exception ignored) { }
            }
            if (descriptor != null) {
                try { descriptor.close(); } catch (Exception ignored) { }
            }
            if (temp != null) {
                temp.delete();
            }
        }
        return out;
    }

    /**
     * "Add Live talk to the home screen", when the launcher allows an
     * app to ask. Returns "asked" (the launcher shows its own prompt;
     * Android never tells us the answer) or "unsupported", and JS
     * words both honestly. The long-press shortcuts exist either way.
     */
    private String pinShortcutNative(String kind) {
        try {
            if (Build.VERSION.SDK_INT < 26) {
                return "unsupported";
            }
            ShortcutManager manager = getSystemService(ShortcutManager.class);
            if (manager == null || !manager.isRequestPinShortcutSupported()) {
                return "unsupported";
            }
            boolean live = "live".equals(kind);
            Intent intent = new Intent(this, MainActivity.class);
            intent.setAction(live ? ACTION_LIVE_TALK : ACTION_NEW_CHAT);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ShortcutInfo info = new ShortcutInfo.Builder(this,
                    live ? "live-talk" : "new-chat")
                    .setShortLabel(live ? "Live talk" : "New chat")
                    .setLongLabel(live ? "Live talk with Prizora" : "New Prizora chat")
                    .setIcon(Icon.createWithResource(this,
                            live ? R.drawable.ic_shortcut_live
                                    : R.drawable.ic_shortcut_new))
                    .setIntent(intent)
                    .build();
            return manager.requestPinShortcut(info, null) ? "asked" : "unsupported";
        } catch (Exception e) {
            return "unsupported";
        }
    }


    // ------------------------------------------------------------------
    // Default digital assistant (0.8.0): status and the way to the
    // setting. The pill itself is PrizoraAssistantSession; nothing
    // here can make Prizora the assistant, because Android quite
    // rightly leaves that choice to the user in system settings.

    private String assistantStatusNative() {
        JSONObject out = new JSONObject();
        String state = "unknown";
        String current = "";
        try {
            boolean held = false;
            boolean known = false;
            if (Build.VERSION.SDK_INT >= 29) {
                android.app.role.RoleManager roles = (android.app.role.RoleManager)
                        getSystemService(Context.ROLE_SERVICE);
                if (roles != null && roles.isRoleAvailable(
                        android.app.role.RoleManager.ROLE_ASSISTANT)) {
                    held = roles.isRoleHeld(
                            android.app.role.RoleManager.ROLE_ASSISTANT);
                    known = true;
                }
            }
            String service = Settings.Secure.getString(getContentResolver(),
                    "voice_interaction_service");
            if (service == null || service.trim().length() == 0) {
                service = Settings.Secure.getString(getContentResolver(), "assistant");
            }
            if (held || AssistantHandoff.isOwnComponent(service, getPackageName())) {
                state = "prizora";
                current = "Prizora";
            } else if (service != null && service.trim().length() > 0) {
                state = "other";
                current = appLabelFor(service);
            } else if (known) {
                state = "none";
            }
        } catch (Exception ignored) {
            // A phone that will not say gets "unknown", not a guess.
        }
        put(out, "state", state);
        put(out, "current", current);
        return out.toString();
    }

    private String appLabelFor(String flattened) {
        try {
            int slash = flattened.indexOf('/');
            String pkg = (slash < 0 ? flattened
                    : flattened.substring(0, slash)).trim();
            CharSequence label = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0));
            return label == null ? "" : label.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Default apps first, on purpose: it is the screen with
     * "Digital assistant app" on it on Samsung and stock alike, and
     * it also shows how to switch back. A role-request prompt is
     * prettier when it works and a dead end when a phone swallows it.
     */
    private String openAssistantSettingsNative() {
        String[][] tries = {
                {Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, "default-apps"},
                {Settings.ACTION_VOICE_INPUT_SETTINGS, "voice-input"},
                {Settings.ACTION_SETTINGS, "settings"}};
        for (String[] attempt : tries) {
            try {
                Intent intent = new Intent(attempt[0]);
                if (intent.resolveActivity(getPackageManager()) == null) {
                    continue;
                }
                startActivity(intent);
                return attempt[1];
            } catch (Exception ignored) {
                // The next, plainer screen.
            }
        }
        return "error";
    }

    /** window.PrizoraNative */
    public class HttpBridge {
        // Bounded (0.99.64): a cached pool made a thread per
        // concurrent request, each holding the full request body
        // (whole history + photos) while slow servers hung.
        private final ExecutorService pool = new ThreadPoolExecutor(
                4, 8, 30, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<Runnable>(64),
                new ThreadPoolExecutor.AbortPolicy());
        private final ConcurrentHashMap<String, HttpURLConnection> active =
                new ConcurrentHashMap<String, HttpURLConnection>();
        private final Set<String> cancelled =
                ConcurrentHashMap.newKeySet();
        // Ids queued or running. cancel() only records one of these, so
        // cancelling a request that has already finished (a Stop tap racing
        // the last token, a second cancel, an id JS no longer tracks) cannot
        // leave an entry behind for the life of the process. Transitions
        // between the two sets happen under requestStateLock, so a cancel
        // landing exactly as a request finishes is either seen by that
        // request or finds nothing pending -- never a stranded entry.
        private final Set<String> pending =
                ConcurrentHashMap.newKeySet();
        private final Object requestStateLock = new Object();

        @JavascriptInterface
        public void request(final String id, final String method, final String url,
                            final String headersJson, final String body,
                            final boolean stream) {
            if (id == null || id.length() == 0) {
                return;
            }
            synchronized (requestStateLock) {
                cancelled.remove(id);
                pending.add(id);
                if (cancelled.size() > 256) {
                    // Backstop only: pending ids are the only ones that can
                    // still matter, so nothing in flight is un-cancelled.
                    cancelled.retainAll(pending);
                }
            }
            try {
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        doRequest(id, method, url, headersJson, body, stream);
                    }
                });
            } catch (RuntimeException e) {
                // Pool shut down or saturated (0.99.64): tell the
                // page plainly instead of leaving it waiting.
                forget(id);
                emit(id, "error", "Too many requests at once -- try again in a moment.");
            }
        }

        @JavascriptInterface
        public void cancel(final String id) {
            if (id == null) {
                return;
            }
            synchronized (requestStateLock) {
                if (pending.contains(id)) {
                    cancelled.add(id);
                }
            }
            final HttpURLConnection conn = active.remove(id);
            if (conn != null) {
                // disconnect() can block briefly; keep it off the JS thread.
                try {
                    pool.execute(new Runnable() {
                        @Override
                        public void run() {
                            try { conn.disconnect(); } catch (Exception ignored) { }
                        }
                    });
                } catch (RuntimeException shuttingDown) {
                    // Pool already shut down (batch 10): disconnect
                    // here rather than throw into the bridge thread.
                    try { conn.disconnect(); } catch (Exception ignored) { }
                }
            }
        }

        // ---- Device bridge (0.2.0). JS calls arrive on the bridge thread;
        // anything touching UI, speech, TTS setup or intents is posted to
        // the UI thread, which is also where that state lives.

        @JavascriptInterface
        public boolean hasPermission(String name) {
            return hasNamedPermission(name);
        }

        /* Bridge acks (batch 24 chaos): calls whose failure would
           strand JS state return true only once accepted here.
           A bridge throw then reads as "not accepted" in JS,
           which rolls back its guard/queue/pending flag instead
           of waiting for a terminal event that is not coming.
           True means accepted, not finished: the terminal event
           still governs completion, and the native paths below
           emit one on their own failures too. */
        @JavascriptInterface
        public boolean requestPermission(final String name) {
            runOnUiThread(new Runnable() {
                @Override public void run() { requestNamedPermission(name); }
            });
            return true;
        }

        /** The UI is about to ask getUserMedia for this resource,
         *  from a user tap: the one fresh gesture the WebView
         *  permission gate will honour (audit 0.99.16). */
        @JavascriptInterface
        public void mediaGesture(final String name) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if ("camera".equals(name) || "audio".equals(name)) {
                        mediaGestures.put(name,
                                android.os.SystemClock.elapsedRealtime());
                    }
                }
            });
        }

        // ---- Phone access (0.11.14). Status and context are reads;
        // request is the one place an Android permission prompt or
        // special-access screen is opened, and only from the
        // Permissions tab switch being turned on.

        @JavascriptInterface
        public String phoneStatus() {
            return PhoneAccess.statusJson(MainActivity.this);
        }

        @JavascriptInterface
        public boolean phoneRequest(final String kind) {
            runOnUiThread(new Runnable() {
                @Override public void run() { requestPhoneAccess(kind); }
            });
            return true;
        }

        /**
         * Switch turned off (audit 0.99.16): record the no
         * natively first and say whether it stuck, so the UI
         * only claims "off" when the deny or its own verified
         * save makes that true. Also forgets anything kept.
         */
        @JavascriptInterface
        public boolean phoneOff(final String kind) {
            return PhoneAccess.deny(MainActivity.this, kind);
        }

        /** Switch turned on and saved: clear the native no. */
        @JavascriptInterface
        public boolean phoneOn(final String kind) {
            return PhoneAccess.allow(MainActivity.this, kind);
        }

        @JavascriptInterface
        public String phoneContext(String question) {
            return PhoneAccess.contextJson(MainActivity.this,
                    question == null ? "" : question);
        }

        @JavascriptInterface
        public boolean speechStart(final String sessionId) {
            runOnUiThread(new Runnable() {
                @Override public void run() { startSpeech(sessionId); }
            });
            return true;
        }

        @JavascriptInterface
        public void speechStop() {
            runOnUiThread(new Runnable() {
                @Override public void run() { stopSpeech(); }
            });
        }

        @JavascriptInterface
        public void speechCancel() {
            runOnUiThread(new Runnable() {
                @Override public void run() { cancelSpeech(); }
            });
        }

        @JavascriptInterface
        public boolean ttsInit() {
            runOnUiThread(new Runnable() {
                @Override public void run() { initTts(true); }
            });
            return true;
        }

        @JavascriptInterface
        public boolean ttsSpeak(final String id, final String text, final double rate,
                             final String voiceName) {
            runOnUiThread(new Runnable() {
                @Override public void run() { speakTts(id, text, rate, voiceName); }
            });
            return true;
        }

        @JavascriptInterface
        public void ttsStop() {
            runOnUiThread(new Runnable() {
                @Override public void run() { stopTts(); }
            });
        }

        @JavascriptInterface
        public boolean voiceServerSpeak(final String id, final String text,
                                     final String configJson) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    speakVoiceServer(id, text, configJson);
                }
            });
            return true;
        }

        @JavascriptInterface
        public void voiceServerStop() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (voiceServer != null) {
                        voiceServer.stop();
                    }
                }
            });
        }

        @JavascriptInterface
        public void keepAwake(final boolean awake) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (awake) {
                        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } else {
                        getWindow().clearFlags(
                                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                }
            });
        }

        @JavascriptInterface
        public boolean shareText(final String title, final String text) {
            runOnUiThread(new Runnable() {
                @Override public void run() { shareTextNative(title, text); }
            });
            return true;
        }

        @JavascriptInterface
        public boolean saveTextFile(final String filename, final String mime,
                                 final String text) {
            runOnUiThread(new Runnable() {
                @Override public void run() { saveTextFileNative(filename, mime, text); }
            });
            return true;
        }

        @JavascriptInterface
        public void savePdf(final String titleHint, final String markdown) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    startExport("pdf", "save", titleHint, markdown, null);
                }
            });
        }

        @JavascriptInterface
        public void sharePdf(final String titleHint, final String markdown) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    startExport("pdf", "share", titleHint, markdown, null);
                }
            });
        }

        @JavascriptInterface
        public void previewPdf(final String titleHint,
                               final String markdown) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    startExport("pdf", "preview", titleHint, markdown, null);
                }
            });
        }

        /** A reply as PDF / Word / spreadsheet (0.11.12): kind is
         *  "pdf"|"docx"|"xlsx", action "save"|"share"|"preview".
         *  Both are whitelisted natively, never trusted. The
         *  export id is echoed in the terminal result so JS can
         *  tell its own operation's answer from a stale one. */
        @JavascriptInterface
        public boolean exportFile(final String kind, final String action,
                               final String titleHint,
                               final String markdown,
                               final String exportId) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    startExport(kind, action, titleHint, markdown,
                            exportId);
                }
            });
            return true;
        }

        /** Make APK (0.99.76): package one HTML page into a real
         *  .apk on this phone, save it to Downloads, answer on
         *  the "apk" channel. installMadeApk/shareMadeApk act on
         *  the last app made. */
        @JavascriptInterface
        public boolean makeApk(final String name, final String html,
                               final boolean internet,
                               final String apkId) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    startMakeApk(name, html, internet, apkId);
                }
            });
            return true;
        }

        @JavascriptInterface
        public String installMadeApk() {
            return installMadeApkNative();
        }

        @JavascriptInterface
        public boolean shareMadeApk() {
            return shareMadeApkNative();
        }

        @JavascriptInterface
        public String appAction(final String actionJson) {
            return AppActions.run(MainActivity.this, actionJson);
        }

        /**
         * Bind a screen card to the app the model saw (audit
         * 0.99.16): {token,label,expiresAt} or "" when there is
         * no fresh look to bind to. The card names the label;
         * the run consumes the token once, in that app, in time.
         */
        @JavascriptInterface
        public String screenActionBind(final String actionJson) {
            try {
                java.util.Map<String, Object> raw = AssistantJson.object(
                        AssistantJson.parse(actionJson));
                java.util.Map<String, Object> a =
                        AppActionCore.validate(raw);
                AppActionCore.ScreenBinding b = a == null ? null
                        : AppActionCore.bindScreenAction(a,
                                SystemClock.elapsedRealtime());
                if (b == null) {
                    return "";
                }
                java.util.Map<String, Object> out =
                        new java.util.LinkedHashMap<String, Object>();
                out.put("token", b.token);
                out.put("label", b.label);
                /* The binding clock is monotonic (batch 24), so a
                   wall jump cannot extend it; JS only caches the
                   card, so it gets the remaining window as a
                   wall-clock expiry. Native consume re-checks. */
                long remaining = Math.max(0L, b.expiresAt
                        - SystemClock.elapsedRealtime());
                out.put("expiresAt", Long.valueOf(
                        System.currentTimeMillis() + remaining));
                return AssistantJson.write(out);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean copyText(String text) {
            return copyTextNative(text);
        }

        @JavascriptInterface
        public void notify(final String title, final String body,
                           final String chatId) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    notifyNative(title, body, chatId);
                }
            });
        }

        /** Screenshot-proof only while JS says a key is revealed. */
        @JavascriptInterface
        public boolean setSecureWindow(final boolean secure) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        if (secure) {
                            getWindow().addFlags(android.view.WindowManager
                                    .LayoutParams.FLAG_SECURE);
                        } else {
                            getWindow().clearFlags(android.view.WindowManager
                                    .LayoutParams.FLAG_SECURE);
                        }
                    } catch (Exception ignored) { }
                }
            });
            return true;
        }

        @JavascriptInterface
        public String appVersion() {
            return appVersionNative();
        }

        @JavascriptInterface
        public boolean previewHtml(String html, String source) {
            return previewHtmlNative(html, source);
        }

        @JavascriptInterface
        public boolean canInstallUpdates() {
            return canInstallUpdatesNative();
        }

        @JavascriptInterface
        public boolean openInstallSettings() {
            return openInstallSettingsNative();
        }

        @JavascriptInterface
        public boolean downloadUpdate(String url, String expectedSize, String expectedVersion) {
            return downloadUpdateNative(url, expectedSize, expectedVersion);
        }

        @JavascriptInterface
        public void cancelUpdateDownload() {
            cancelUpdateDownloadNative();
        }

        @JavascriptInterface
        public String installUpdate() {
            return installUpdateNative();
        }


        // ---- File storage (0.5.0). Synchronous on the bridge thread;
        // the shell validates every path and writes atomically.

        @JavascriptInterface
        public String storageRead(String relative) {
            byte[] bytes = storageReadBytes(relative);
            return bytes == null ? null : new String(bytes, Charset.forName("UTF-8"));
        }

        @JavascriptInterface
        public boolean storageWrite(String relative, String text) {
            return text != null && storageWriteBytes(relative,
                    text.getBytes(Charset.forName("UTF-8")));
        }

        @JavascriptInterface
        public String storageReadBase64(String relative) {
            byte[] bytes = storageReadBytes(relative);
            return bytes == null ? null : Base64.encodeToString(bytes, Base64.NO_WRAP);
        }

        @JavascriptInterface
        public boolean storageWriteBase64(String relative, String base64) {
            if (base64 == null) {
                return false;
            }
            try {
                return storageWriteBytes(relative, Base64.decode(base64, Base64.NO_WRAP));
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean storageDelete(String relative) {
            File file = storageFile(relative);
            return file != null && (!file.exists() || file.delete());
        }

        @JavascriptInterface
        public boolean storageClearTavilyPending(String expected,
                                                  String restJson) {
            // One fixed file, compare-and-clear under the shared
            // write lock (round 15); JS cannot aim this elsewhere.
            return new AssistantStore(getFilesDir())
                    .clearTavilyPending(expected, restJson);
        }

        @JavascriptInterface
        public long storageSize(String relative) {
            File file = storageFile(relative);
            return file != null && file.isFile() ? file.length() : -1;
        }

        @JavascriptInterface
        public String storageList(String relative) {
            return storageListNative(relative);
        }

        @JavascriptInterface
        public String storageInfo() {
            return storageInfoNative();
        }

        // ---- Secrets at rest (0.11.0). The web app decides which
        // fields are secrets; the shell owns the key, which lives
        // in Android's keystore and can never be read out of it --
        // not by JS, not by this class. One value at a time, both
        // ways null on any failure, and an encryption is only ever
        // handed back after it has been decrypted again and matched
        // (SecretBox), so JS can keep the plaintext it had whenever
        // the answer is null. Nothing here logs a value.

        @JavascriptInterface
        public String secretsStatus() {
            return SecretKeyStore.status();
        }

        @JavascriptInterface
        public String secretEncrypt(String plain) {
            return SecretKeyStore.encrypt(plain);
        }

        @JavascriptInterface
        public String secretDecrypt(String stored) {
            return SecretKeyStore.decrypt(stored);
        }

        @JavascriptInterface
        public boolean shareBackupFile(final String text) {
            shareBackupNative(text);
            return true;
        }

        // ---- Share, attachments, shortcuts (0.7.0)

        @JavascriptInterface
        public void incomingReady() {
            runOnUiThread(new Runnable() {
                @Override public void run() { incomingReadyNative(); }
            });
        }

        @JavascriptInterface
        public boolean pickFiles() {
            runOnUiThread(new Runnable() {
                @Override public void run() { pickFilesNative(); }
            });
            return true;
        }

        @JavascriptInterface
        public boolean pickPhotos() {
            runOnUiThread(new Runnable() {
                @Override public void run() { pickPhotosNative(); }
            });
            return true;
        }

        @JavascriptInterface
        public String pinShortcut(String kind) {
            return pinShortcutNative(kind);
        }

        // ---- Default digital assistant (0.8.0)

        @JavascriptInterface
        public String assistantStatus() {
            return assistantStatusNative();
        }

        @JavascriptInterface
        public String openAssistantSettings() {
            return openAssistantSettingsNative();
        }

        /** Chats an assistant dialog still owns (0.9.0), so adoption
         *  never takes one mid-reply. Same process, so this is exact:
         *  a dialog that died with the process owns nothing. */
        @JavascriptInterface
        public String assistantActiveChats() {
            return AssistantStore.activeIdsJson();
        }

        /** Circle to Ask consent (0.10.0): native, so the assistant
         *  service can answer before any page exists. */
        @JavascriptInterface
        public boolean circleToAsk() {
            return ScreenConsent.circleToAsk(MainActivity.this);
        }

        @JavascriptInterface
        public boolean setCircleToAsk(boolean on) {
            return ScreenConsent.setCircleToAsk(MainActivity.this, on);
        }

        @JavascriptInterface
        public boolean circleOnOpen() {
            return ScreenConsent.circleOnOpen(MainActivity.this);
        }

        @JavascriptInterface
        public boolean setCircleOnOpen(boolean on) {
            return ScreenConsent.setCircleOnOpen(MainActivity.this, on);
        }

        /** Cancel every in-flight request but keep the pool
         *  (batch 21): the page died, the Activity and its
         *  replacement page did not. */
        void cancelAll() {
            java.util.List<HttpURLConnection> live;
            synchronized (requestStateLock) {
                cancelled.addAll(pending);
                live = new ArrayList<HttpURLConnection>(
                        active.values());
                active.clear();
            }
            for (final HttpURLConnection c : live) {
                try {
                    pool.execute(new Runnable() {
                        @Override public void run() {
                            try { c.disconnect(); }
                            catch (Exception ignored) { }
                        }
                    });
                } catch (RuntimeException shuttingDown) {
                    try { c.disconnect(); } catch (Exception ignored) { }
                }
            }
        }

        void shutdown() {
            for (HttpURLConnection c : active.values()) {
                try { c.disconnect(); } catch (Exception ignored) { }
            }
            active.clear();
            synchronized (requestStateLock) {
                pending.clear();
                cancelled.clear();
            }
            pool.shutdownNow();
        }

        private void forget(String id) {
            synchronized (requestStateLock) {
                pending.remove(id);
                cancelled.remove(id);
            }
        }

        private boolean isCancelled(String id) {
            return cancelled.contains(id);
        }

        private void send(String id, String type, String payload) {
            if (!isCancelled(id)) {
                emit(id, type, payload);
            }
        }

        private void doRequest(String id, String method, String url,
                               String headersJson, String body, boolean stream) {
            HttpURLConnection conn = null;
            try {
                String verb = (method == null || method.length() == 0)
                        ? "GET" : method.toUpperCase(Locale.US);
                Map<String, String> requestHeaders =
                        new LinkedHashMap<String, String>();
                boolean hasContentType = false;
                boolean hasAcceptEncoding = false;
                if (headersJson != null && headersJson.trim().length() > 0) {
                    JSONObject headers = new JSONObject(headersJson);
                    Iterator<String> keys = headers.keys();
                    while (keys.hasNext()) {
                        String name = keys.next();
                        String value = headers.optString(name, "");
                        String lower = name.toLowerCase(Locale.US);
                        // Hop-by-hop / computed headers HttpURLConnection owns.
                        if (lower.equals("host") || lower.equals("content-length")
                                || lower.equals("connection")) {
                            continue;
                        }
                        if (lower.equals("content-type")) hasContentType = true;
                        if (lower.equals("accept-encoding")) hasAcceptEncoding = true;
                        requestHeaders.put(name, value);
                    }
                }
                if (stream && !hasAcceptEncoding) {
                    // Avoid gzip buffering so tokens arrive as they are sent.
                    requestHeaders.put("Accept-Encoding", "identity");
                }
                boolean hasBody = body != null && body.length() > 0
                        && !verb.equals("GET") && !verb.equals("HEAD");
                if (hasBody && !hasContentType) {
                    requestHeaders.put("Content-Type",
                            "application/json; charset=utf-8");
                }
                // Redirects are followed by hand in HttpRedirects (0.5.2):
                // the platform's own following kept custom auth headers
                // on the way to a different host and mangled MCP POSTs.
                // Same origin keeps everything; a different server gets
                // a bodyless GET with public headers only, or nothing.
                final String requestId = id;
                conn = HttpRedirects.execute(verb, url, requestHeaders,
                        hasBody ? body.getBytes(Charset.forName("UTF-8")) : null,
                        20000, stream ? 300000 : 180000,
                        new HttpRedirects.Listener() {
                            @Override public boolean cancelled() {
                                return isCancelled(requestId);
                            }
                            @Override public void opened(HttpURLConnection c) {
                                active.put(requestId, c);
                            }
                        });
                if (isCancelled(id)) {
                    return;
                }

                int status = conn.getResponseCode();
                // 0.4.0: a few response headers ride along, lowercased.
                // MCP needs Mcp-Session-Id (and content type, to tell a
                // JSON answer from an SSE stream); location lets JS say
                // plainly where a refused redirect wanted to go, after
                // HttpRedirects declined to carry anything there. A
                // whitelist, not everything: cookies and the rest of a
                // server's headers are none of the page's business.
                JSONObject statusJson = new JSONObject();
                statusJson.put("status", status);
                JSONObject responseHeaders = new JSONObject();
                String[] wanted = {"Content-Type", "Mcp-Session-Id",
                        "MCP-Protocol-Version", "WWW-Authenticate",
                        "Location", "Retry-After"};
                // Locale.US, always (batch 23): a Turkish-locale
                // phone lowercases the I in Mcp-Session-Id to a
                // dotless i, and the page's lookup by the ASCII
                // name then misses -- the MCP session silently
                // never carries over.
                for (String name : wanted) {
                    String value = conn.getHeaderField(name);
                    if (value != null && value.length() > 0) {
                        responseHeaders.put(name.toLowerCase(Locale.US), value);
                    }
                }
                statusJson.put("headers", responseHeaders);
                send(id, "status", statusJson.toString());

                InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (in != null) {
                    // A Reader never splits a multi-byte UTF-8 character across
                    // chunks, and returns what has arrived, so SSE lines are
                    // forwarded promptly with their newlines intact.
                    Reader reader = new InputStreamReader(in, Charset.forName("UTF-8"));
                    try {
                        char[] buf = new char[8192];
                        String held = ""; // trailing high surrogate, if any
                        int n;
                        while ((n = reader.read(buf)) != -1) {
                            if (isCancelled(id)) {
                                return;
                            }
                            if (n == 0) {
                                continue;
                            }
                            String chunk = held + new String(buf, 0, n);
                            held = "";
                            if (chunk.length() > 0
                                    && Character.isHighSurrogate(chunk.charAt(chunk.length() - 1))) {
                                held = chunk.substring(chunk.length() - 1);
                                chunk = chunk.substring(0, chunk.length() - 1);
                            }
                            if (chunk.length() > 0) {
                                send(id, "data", chunk);
                            }
                        }
                        if (held.length() > 0) {
                            send(id, "data", held);
                        }
                    } finally {
                        try { reader.close(); } catch (Exception ignored) { }
                    }
                }
                send(id, "end", "");
            } catch (Exception e) {
                if (!isCancelled(id)) {
                    send(id, "error", friendly(e, url));
                }
            } finally {
                active.remove(id);
                forget(id);
                if (conn != null) {
                    try { conn.disconnect(); } catch (Exception ignored) { }
                }
            }
        }

        private String friendly(Exception e, String url) {
            String host = url == null ? "the server" : url;
            try {
                URL u = new URL(url);
                host = u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
            } catch (Exception ignored) { }

            if (e instanceof UnknownHostException) {
                return "Could not find " + host
                        + ". Check the address, and that Tailscale / Wi-Fi is connected.";
            }
            if (e instanceof ConnectException) {
                return "Could not connect to " + host
                        + ". Is the server running and reachable from this phone?";
            }
            if (e instanceof SocketTimeoutException) {
                return "Timed out waiting for " + host
                        + ". The server may still be loading a model.";
            }
            if (e instanceof SSLException) {
                return "Secure connection to " + host + " failed: " + e.getMessage();
            }
            String msg = e.getMessage();
            return (msg == null || msg.length() == 0)
                    ? e.getClass().getSimpleName() + " talking to " + host
                    : e.getClass().getSimpleName() + ": " + msg;
        }
    }
}
