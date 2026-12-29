package app.prizora.made.shell;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Window;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * The whole runtime of an app made by Prizora (0.99.76): one
 * full-screen WebView running the single HTML page that was
 * packed into assets/app/index.html when the .apk was made.
 *
 * The page is code a model wrote, so it runs with no bridge of
 * any kind -- there is no JavascriptInterface here, nothing to
 * reach Prizora, its chats or its keys with, and Android keeps
 * this app in its own sandbox besides. Internet is off unless
 * the user switched it on while making the app: off means the
 * INTERNET permission was rewritten out of the manifest AND
 * every http/https request is refused here, so the page cannot
 * phone home even by accident. On means ordinary web access
 * (https only; cleartext stays off in the manifest), still with
 * no bridge and no file access beyond this app's own page.
 */
public class ShellActivity extends Activity {

    private WebView web;
    private boolean internet;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        String name = "Made app";
        try {
            JSONObject config = new JSONObject(readAsset("app/config.json"));
            name = config.optString("name", name);
            internet = config.optBoolean("internet", false);
        } catch (Exception ignored) {
            // A missing config means the placeholder shell itself:
            // internet stays off, which is the safe reading.
        }
        setTitle(name);

        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(20, 20, 31));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);   // games keep scores/saves
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);     // its own packed page
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        // Internet on: the page may call web APIs (fetch) like a
        // web app. Its own sandbox is still all it can read.
        s.setAllowUniversalAccessFromFileURLs(internet);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                    WebResourceRequest request) {
                Uri url = request.getUrl();
                String scheme = url.getScheme();
                if ("mailto".equals(scheme) || "tel".equals(scheme)
                        || "sms".equals(scheme)) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, url));
                    } catch (Exception ignored) { }
                    return true;
                }
                if (!internet && ("http".equals(scheme)
                        || "https".equals(scheme))) {
                    return true; // stay on the packed page
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                if (!internet) {
                    String scheme = request.getUrl().getScheme();
                    if ("http".equals(scheme) || "https".equals(scheme)
                            || "ws".equals(scheme) || "wss".equals(scheme)) {
                        return new WebResourceResponse("text/plain",
                                "utf-8", new ByteArrayInputStream(
                                        new byte[0]));
                    }
                }
                return null;
            }
        });
        setContentView(web);
        if (saved != null) {
            web.restoreState(saved);
        } else {
            web.loadUrl("file:///android_asset/app/index.html");
        }
    }

    private String readAsset(String path) throws Exception {
        InputStream in = getAssets().open(path);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) {
            web.saveState(out);
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
