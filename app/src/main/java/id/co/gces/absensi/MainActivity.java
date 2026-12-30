package id.co.gces.absensi;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    // URL PWA Resmi PT. GCES (tanpa mengubah satu huruf pun dari isi PWA)
    private static final String PWA_URL = "https://hrdgces-ui.github.io/gces-absensi/";
    private static final String PWA_HOST = "hrdgces-ui.github.io";

    private WebView mainWebView;
    private View loadingOverlay;
    private View offlineOverlay;
    private TextView offlineMessageText;

    private ValueCallback<Uri[]> fileUploadCallback;
    private PermissionRequest pendingWebPermissionRequest;
    private Dialog activePopupDialog;
    private AlertDialog mockGpsDialog;
    private LocationManager locationManager;
    private LocationListener mockCheckListener;
    private long lastBackPressTime = 0L;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (pendingWebPermissionRequest != null) {
                    boolean camOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                            == PackageManager.PERMISSION_GRANTED;
                    if (camOk) {
                        pendingWebPermissionRequest.grant(pendingWebPermissionRequest.getResources());
                    } else {
                        pendingWebPermissionRequest.deny();
                        Toast.makeText(this, "Izin kamera diperlukan untuk foto absen & scan QR.", Toast.LENGTH_LONG).show();
                    }
                    pendingWebPermissionRequest = null;
                }
                startMockLocationGuard();
            });

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (fileUploadCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    results = WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData());
                    if (results == null && result.getData().getData() != null) {
                        results = new Uri[]{result.getData().getData()};
                    }
                }
                fileUploadCallback.onReceiveValue(results);
                fileUploadCallback = null;
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mainWebView = findViewById(R.id.mainWebView);
        loadingOverlay = findViewById(R.id.loadingOverlay);
        offlineOverlay = findViewById(R.id.offlineOverlay);
        offlineMessageText = findViewById(R.id.offlineMessageText);
        Button btnRetry = findViewById(R.id.btnRetryLoad);

        btnRetry.setOnClickListener(v -> {
            offlineOverlay.setVisibility(View.GONE);
            loadingOverlay.setVisibility(View.VISIBLE);
            mainWebView.loadUrl(PWA_URL);
        });

        setupWebView();
        requestRequiredPermissions();
        setupBackNavigation();

        mainWebView.loadUrl(PWA_URL);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings ws = mainWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setGeolocationEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportMultipleWindows(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setTextZoom(100);
        ws.setLayoutAlgorithm(WebSettings.LayoutAlgorithm.NORMAL);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(mainWebView, true);

        mainWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "";
                String host = uri.getHost() != null ? uri.getHost().toLowerCase() : "";

                if (("https".equals(scheme) || "http".equals(scheme)) && host.endsWith(PWA_HOST)) {
                    return false;
                }
                openExternalUri(uri);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                loadingOverlay.setVisibility(View.GONE);
                // Pengaman agar header tetap 1 baris di berbagai layar HP tanpa mengubah file PWA
                view.evaluateJavascript(
                        "(function(){" +
                        "if(document.getElementById('gces-apk-header-fix')) return;" +
                        "var s=document.createElement('style');" +
                        "s.id='gces-apk-header-fix';" +
                        "s.textContent=" +
                        "'header > div:first-child, header > div:first-child > div:nth-child(2){min-width:0!important;}" +
                        "header h1{white-space:nowrap!important;font-size:clamp(8px,2.3vw,10px)!important;letter-spacing:0.12em!important;}" +
                        "header h2{white-space:nowrap!important;font-size:clamp(16px,4.6vw,21px)!important;letter-spacing:0.06em!important;}';" +
                        "document.head.appendChild(s);" +
                        "})();",
                        null
                );
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    loadingOverlay.setVisibility(View.GONE);
                    offlineOverlay.setVisibility(View.VISIBLE);
                    if (error != null && error.getDescription() != null) {
                        offlineMessageText.setText("Gagal memuat aplikasi PT. GCES.\nPeriksa koneksi internet Anda lalu coba lagi.");
                    }
                }
            }
        });

        mainWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean needsCamera = false;
                    for (String res : request.getResources()) {
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                            needsCamera = true;
                            break;
                        }
                    }
                    if (needsCamera && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.CAMERA)
                            != PackageManager.PERMISSION_GRANTED) {
                        pendingWebPermissionRequest = request;
                        permissionLauncher.launch(new String[]{Manifest.permission.CAMERA});
                    } else {
                        request.grant(request.getResources());
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (fileUploadCallback != null) {
                    fileUploadCallback.onReceiveValue(null);
                }
                fileUploadCallback = filePathCallback;

                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
                try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "Pilih Lampiran Foto / PDF"));
                } catch (Exception e) {
                    fileUploadCallback = null;
                    Toast.makeText(MainActivity.this, "Tidak dapat membuka pemilih file.", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("PT. GCES")
                        .setMessage(message)
                        .setCancelable(false)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Konfirmasi PT. GCES")
                        .setMessage(message)
                        .setCancelable(false)
                        .setPositiveButton("Ya", (d, w) -> result.confirm())
                        .setNegativeButton("Batal", (d, w) -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
                final EditText input = new EditText(MainActivity.this);
                input.setText(defaultValue != null ? defaultValue : "");
                if (message != null && message.toUpperCase().contains("PIN")) {
                    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                }
                int pad = dp(16);
                LinearLayout container = new LinearLayout(MainActivity.this);
                container.setPadding(pad, dp(8), pad, dp(4));
                container.addView(input, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Verifikasi PT. GCES")
                        .setMessage(message)
                        .setView(container)
                        .setCancelable(false)
                        .setPositiveButton("OK", (d, w) -> result.confirm(input.getText().toString()))
                        .setNegativeButton("Batal", (d, w) -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView.HitTestResult hit = view.getHitTestResult();
                if (hit != null
                        && (hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE
                        || hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
                        && hit.getExtra() != null) {
                    String link = hit.getExtra();
                    if (link.startsWith("http://") || link.startsWith("https://")) {
                        openExternalUri(Uri.parse(link));
                        return false;
                    }
                }

                openPrintPreviewPopup(resultMsg);
                return true;
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void openPrintPreviewPopup(Message resultMsg) {
        if (activePopupDialog != null && activePopupDialog.isShowing()) {
            activePopupDialog.dismiss();
        }

        Dialog dialog = new Dialog(this, android.R.style.Theme_Light_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setBackgroundColor(Color.parseColor("#0F172A"));
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView titleView = new TextView(this);
        titleView.setText("Pratinjau Cetak / PDF");
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(14f);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        WebView popupWebView = new WebView(this);
        WebSettings pws = popupWebView.getSettings();
        pws.setJavaScriptEnabled(true);
        pws.setDomStorageEnabled(true);
        pws.setLoadWithOverviewMode(true);
        pws.setUseWideViewPort(true);
        pws.setTextZoom(100);
        pws.setBuiltInZoomControls(true);
        pws.setDisplayZoomControls(false);
        pws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptThirdPartyCookies(popupWebView, true);

        popupWebView.addJavascriptInterface(new PrintBridge(popupWebView), "AndroidPrintBridge");

        Button btnPrint = new Button(this);
        btnPrint.setText("Simpan PDF");
        btnPrint.setAllCaps(false);
        btnPrint.setTextColor(Color.WHITE);
        btnPrint.setBackgroundColor(Color.parseColor("#059669"));
        btnPrint.setPadding(dp(12), dp(4), dp(12), dp(4));
        btnPrint.setOnClickListener(v -> printWebView(popupWebView));

        Button btnClose = new Button(this);
        btnClose.setText("Tutup");
        btnClose.setAllCaps(false);
        btnClose.setTextColor(Color.WHITE);
        btnClose.setBackgroundColor(Color.parseColor("#334155"));
        btnClose.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeLp.leftMargin = dp(8);
        btnClose.setLayoutParams(closeLp);
        btnClose.setOnClickListener(v -> dialog.dismiss());

        topBar.addView(titleView);
        topBar.addView(btnPrint);
        topBar.addView(btnClose);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(popupWebView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            popupWebView.destroy();
            if (activePopupDialog == dialog) activePopupDialog = null;
        });

        final String printHookJs =
                "(function(){ window.print = function(){ if(window.AndroidPrintBridge){ AndroidPrintBridge.printPage(); } }; })();";

        popupWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri != null) {
                    String s = uri.toString();
                    if (s.startsWith("http://") || s.startsWith("https://")) {
                        openExternalUri(uri);
                        dialog.dismiss();
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(printHookJs, null);
            }
        });

        popupWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress == 100) {
                    view.evaluateJavascript(printHookJs, null);
                }
            }

            @Override
            public void onCloseWindow(WebView window) {
                dialog.dismiss();
            }
        });

        activePopupDialog = dialog;
        dialog.show();

        WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popupWebView);
        resultMsg.sendToTarget();
    }

    private class PrintBridge {
        private final WebView targetWebView;

        PrintBridge(WebView targetWebView) {
            this.targetWebView = targetWebView;
        }

        @JavascriptInterface
        public void printPage() {
            runOnUiThread(() -> printWebView(targetWebView));
        }
    }

    private void printWebView(WebView webView) {
        try {
            PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
            if (printManager == null) {
                Toast.makeText(this, "Layanan cetak Android tidak tersedia.", Toast.LENGTH_SHORT).show();
                return;
            }
            String title = webView.getTitle();
            if (title == null || title.trim().isEmpty() || "about:blank".equalsIgnoreCase(title.trim())) {
                title = "Laporan_PT_GCES";
            }
            String safeJobName = title.replaceAll("[^a-zA-Z0-9._ -]", "_");
            PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter(safeJobName);
            PrintAttributes attrs = new PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build();
            printManager.print(safeJobName, adapter, attrs);
        } catch (Exception e) {
            Toast.makeText(this, "Gagal membuka cetak PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openExternalUri(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka tautan ini.", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestRequiredPermissions() {
        List<String> needed = new ArrayList<>();
        String[] perms = new String[]{
                Manifest.permission.CAMERA,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        };
        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (!needed.isEmpty()) {
            permissionLauncher.launch(needed.toArray(new String[0]));
        } else {
            startMockLocationGuard();
        }
    }

    // Pengaman Anti-Fake GPS (Native Android Mock Location Check)
    @SuppressLint("MissingPermission")
    private void startMockLocationGuard() {
        boolean fineOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarseOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        if (!fineOk && !coarseOk) return;

        try {
            if (locationManager == null) {
                locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            }
            if (locationManager == null) return;

            if (mockCheckListener == null) {
                mockCheckListener = new LocationListener() {
                    @Override
                    public void onLocationChanged(@NonNull Location location) {
                        verifyLocationNotMock(location);
                    }

                    @Override
                    public void onProviderEnabled(@NonNull String provider) {}

                    @Override
                    public void onProviderDisabled(@NonNull String provider) {}
                };
            }

            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                Location lastGps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (lastGps != null) verifyLocationNotMock(lastGps);
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 10000L, 10f, mockCheckListener);
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                Location lastNet = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (lastNet != null) verifyLocationNotMock(lastNet);
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000L, 20f, mockCheckListener);
            }
        } catch (Exception ignored) {}
    }

    private void stopMockLocationGuard() {
        try {
            if (locationManager != null && mockCheckListener != null) {
                locationManager.removeUpdates(mockCheckListener);
            }
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void verifyLocationNotMock(Location location) {
        if (location == null) return;
        boolean isMock = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                ? location.isMock()
                : location.isFromMockProvider();
        if (isMock) {
            runOnUiThread(this::showMockLocationBlocker);
        }
    }

    private void showMockLocationBlocker() {
        if (isFinishing() || (mockGpsDialog != null && mockGpsDialog.isShowing())) return;
        mockGpsDialog = new AlertDialog.Builder(this)
                .setTitle("Fake GPS Terdeteksi")
                .setMessage("Sistem mendeteksi lokasi palsu (Mock Location / Fake GPS) aktif pada perangkat Anda.\n\nHarap matikan aplikasi Fake GPS dan nonaktifkan opsi Lokasi Palsu di Pengaturan Developer untuk menggunakan aplikasi PT. GCES.")
                .setCancelable(false)
                .setPositiveButton("Tutup Aplikasi", (d, w) -> finishAffinity())
                .show();
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (activePopupDialog != null && activePopupDialog.isShowing()) {
                    activePopupDialog.dismiss();
                    return;
                }
                if (mainWebView != null && mainWebView.canGoBack()) {
                    mainWebView.goBack();
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < 2000L) {
                    finish();
                } else {
                    lastBackPressTime = now;
                    Toast.makeText(MainActivity.this, "Tekan kembali sekali lagi untuk keluar", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mainWebView != null) mainWebView.onResume();
        startMockLocationGuard();
    }

    @Override
    protected void onPause() {
        stopMockLocationGuard();
        if (mainWebView != null) mainWebView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopMockLocationGuard();
        if (activePopupDialog != null && activePopupDialog.isShowing()) {
            activePopupDialog.dismiss();
        }
        if (mainWebView != null) {
            mainWebView.destroy();
        }
        super.onDestroy();
    }
}
