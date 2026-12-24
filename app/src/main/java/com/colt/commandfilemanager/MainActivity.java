package com.colt.commandfilemanager;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Command File Manager — native shell around the bundled single-file
 * web app (assets/index.html). Works fully offline; the library lives
 * in the app's own WebView storage.
 *
 * Native wiring the web page cannot do alone:
 *  - Import: real Android file picker for <input type="file">
 *    (single + multiple, accept types honored).
 *  - Download: the page downloads via blob: URLs, which a WebView
 *    cannot save by itself. A small injected hook intercepts those
 *    clicks, reads the blob, and hands it to the save bridge below,
 *    which writes it to the Downloads folder via MediaStore.
 *    The bridge is exposed only to the bundled asset page; all
 *    navigation away from it is blocked.
 */
public class MainActivity extends Activity {

    private static final String HOME = "file:///android_asset/index.html";
    private static final int REQUEST_FILES = 1001;

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;

    /** Injected after each page load: route blob downloads to native. */
    private static final String DOWNLOAD_HOOK =
            "(function(){"
            + "if(window.__cfmDownloadHook)return;window.__cfmDownloadHook=true;"
            + "document.addEventListener('click',function(e){"
            + "var a=e.target.closest?e.target.closest('a[download]'):null;"
            + "if(!a||!a.href||a.href.indexOf('blob:')!==0)return;"
            + "e.preventDefault();"
            + "var name=a.download||'download';"
            + "fetch(a.href).then(function(r){return r.blob();})"
            + ".then(function(b){var fr=new FileReader();"
            + "fr.onload=function(){var s=String(fr.result);"
            + "var i=s.indexOf(',');"
            + "AndroidDownload.save(name,b.type||'application/octet-stream',"
            + "i>=0?s.substring(i+1):'');};"
            + "fr.readAsDataURL(b);})"
            + ".catch(function(err){AndroidDownload.failed(String(err));});"
            + "},true);"
            + "})();";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            buildUi();
        } catch (Throwable t) {
            showCrash(t);
        }
    }

    private void buildUi() {
        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);

        web.addJavascriptInterface(new DownloadBridge(), "AndroidDownload");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                // The bundled app is the whole app. Anything else is
                // handed to the system (browser/mail/etc.), never
                // loaded inside, so the download bridge can never be
                // reached by outside content.
                if (url.startsWith("file:///android_asset/")) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse(url)));
                } catch (Exception ignored) {
                    toast("No app on this phone can open that link.");
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(DOWNLOAD_HOOK, null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accept = params.getAcceptTypes();
                List<String> types = new ArrayList<>();
                if (accept != null) {
                    for (String a : accept) {
                        if (a != null && a.contains("/")) {
                            types.add(a.trim());
                        }
                    }
                }
                if (types.isEmpty()) {
                    intent.setType("*/*");
                } else if (types.size() == 1) {
                    intent.setType(types.get(0));
                } else {
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            types.toArray(new String[0]));
                }
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(intent, REQUEST_FILES);
                } catch (Exception e) {
                    fileCallback = null;
                    callback.onReceiveValue(null);
                    toast("No file picker available on this phone.");
                }
                return true;
            }
        });

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            web.loadUrl(HOME);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_FILES || fileCallback == null) {
            return;
        }
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                result = new Uri[n];
                for (int i = 0; i < n; i++) {
                    result[i] = data.getClipData().getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) {
            web.saveState(outState);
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

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void showCrash(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        TextView tv = new TextView(this);
        tv.setText("Command File Manager hit a startup error.\n"
                + "Screenshot this and send it to Muse:\n\n" + sw);
        tv.setTextIsSelectable(true);
        tv.setPadding(40, 40, 40, 40);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        setContentView(scroll);
    }

    /** Save bridge for blob downloads. Bundled page only (see client). */
    public class DownloadBridge {
        @JavascriptInterface
        public void save(String name, String mime, String base64) {
            try {
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                String safeName = (name == null || name.trim().isEmpty())
                        ? "download" : name.trim();
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Downloads.MIME_TYPE,
                            mime == null ? "application/octet-stream" : mime);
                    values.put(MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS);
                    Uri uri = getContentResolver().insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) {
                        throw new IllegalStateException("insert returned null");
                    }
                    try (OutputStream out =
                                 getContentResolver().openOutputStream(uri)) {
                        if (out == null) {
                            throw new IllegalStateException("no output stream");
                        }
                        out.write(bytes);
                    }
                } else {
                    java.io.File dir = getExternalFilesDir(
                            Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) {
                        throw new IllegalStateException("no downloads dir");
                    }
                    java.io.File file = new java.io.File(dir, safeName);
                    try (OutputStream out =
                                 new java.io.FileOutputStream(file)) {
                        out.write(bytes);
                    }
                }
                runOnUiThread(() -> toast(
                        "Saved " + safeName + " to Downloads."));
            } catch (Exception e) {
                runOnUiThread(() -> toast(
                        "Download failed: " + e.getMessage()));
            }
        }

        @JavascriptInterface
        public void failed(String error) {
            runOnUiThread(() -> toast("Download failed: " + error));
        }
    }
}
