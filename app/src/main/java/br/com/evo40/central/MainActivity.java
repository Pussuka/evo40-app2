package br.com.evo40.central;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.DownloadListener;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    // =========================================================================
    // CONFIGURACAO OPCIONAL PARA CLIENTE FIXO:
    // - Deixe "" (vazio) para APK universal: pede o IP na 1a abertura (ou busca
    //   automaticamente na rede Wi-Fi) e salva no celular do cliente.
    // - Ou coloque ex.: "http://192.168.1.68" para abrir direto nessa central!
    // =========================================================================
    private static final String DEFAULT_SERVER_URL = "";

    private static final String PREFS_NAME = "evo40_prefs";
    private static final String KEY_URL = "server_url";
    private static final int FILE_CHOOSER_REQ = 1001;

    private FrameLayout rootLayout;
    private WebView webView;
    private ScrollView setupView;
    private EditText ipInput;
    private TextView statusLabel;
    private Button btnConnect;
    private Button btnScan;
    private Button btnRetry;

    private ValueCallback<Uri[]> filePathCallback;
    private boolean mainFrameError = false;
    private final AtomicBoolean scanning = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#050A14"));
        setContentView(rootLayout);

        setupWebView();
        buildSetupView();

        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        rootLayout.addView(setupView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        String savedUrl = prefs.getString(KEY_URL, "");
        if (savedUrl.isEmpty() && !DEFAULT_SERVER_URL.isEmpty()) {
            savedUrl = normalizeUrl(DEFAULT_SERVER_URL);
            prefs.edit().putString(KEY_URL, savedUrl).apply();
        }

        if (!savedUrl.isEmpty()) {
            ipInput.setText(stripHttp(savedUrl));
            openCentral(savedUrl);
        } else {
            showSetupScreen("Informe o IP da Central EVO4.0 ou toque em \"Buscar Central na Rede\".", false);
        }
    }

    private void configureWindow() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.parseColor("#050A14"));
        w.setNavigationBarColor(Color.parseColor("#050A14"));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#050A14"));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setAllowFileAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return false; // Mantem tudo dentro do app EVO4.0
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    mainFrameError = true;
                    String desc = (error != null && error.getDescription() != null)
                            ? error.getDescription().toString()
                            : "Sem resposta da central";
                    showSetupScreen(
                            "Não foi possível conectar em " + stripHttp(getSavedUrl()) +
                                    "\nVerifique se o celular está no Wi-Fi da casa.\n(" + desc + ")",
                            true
                    );
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!mainFrameError) {
                    setupView.setVisibility(View.GONE);
                    webView.setVisibility(View.VISIBLE);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = cb;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(intent, "Selecionar arquivo"), FILE_CHOOSER_REQ);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("EVO4.0 Automação")
                        .setMessage(message)
                        .setPositiveButton("Confirmar", (d, which) -> result.confirm())
                        .setNegativeButton("Cancelar", (d, which) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("EVO4.0 Automação")
                        .setMessage(message)
                        .setPositiveButton("OK", (d, which) -> result.confirm())
                        .setOnCancelListener(d -> result.confirm())
                        .show();
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void buildSetupView() {
        setupView = new ScrollView(this);
        setupView.setFillViewport(true);
        setupView.setBackgroundColor(Color.parseColor("#050A14"));

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(dp(22), dp(28), dp(22), dp(28));
        setupView.addView(outer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(22), dp(26), dp(22), dp(24));
        card.setBackground(makeRoundedBg(Color.parseColor("#111C33"), Color.parseColor("#3322D3EE"), dp(20), dp(1)));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        outer.addView(card, cardLp);

        // Logo EVO4.0
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.evo_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setBackground(makeRoundedBg(Color.WHITE, Color.TRANSPARENT, dp(16), 0));
        logo.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(116), dp(116));
        logoLp.bottomMargin = dp(14);
        card.addView(logo, logoLp);

        TextView title = new TextView(this);
        title.setText("EVO4.0 Automação");
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Conexão Direta com a Central");
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(16);
        card.addView(sub, subLp);

        statusLabel = new TextView(this);
        statusLabel.setTextColor(Color.parseColor("#67E8F9"));
        statusLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusLabel.setGravity(Gravity.CENTER);
        statusLabel.setPadding(dp(10), dp(8), dp(10), dp(8));
        statusLabel.setBackground(makeRoundedBg(Color.parseColor("#1A22D3EE"), Color.parseColor("#5522D3EE"), dp(10), dp(1)));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.bottomMargin = dp(16);
        card.addView(statusLabel, stLp);

        TextView fieldLbl = new TextView(this);
        fieldLbl.setText("ENDEREÇO IP DA PLACA MÃE");
        fieldLbl.setTextColor(Color.parseColor("#94A3B8"));
        fieldLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        fieldLbl.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lblLp.bottomMargin = dp(6);
        card.addView(fieldLbl, lblLp);

        ipInput = new EditText(this);
        ipInput.setHint("Ex.: 192.168.1.68");
        ipInput.setHintTextColor(Color.parseColor("#64748B"));
        ipInput.setTextColor(Color.parseColor("#F8FAFC"));
        ipInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        ipInput.setSingleLine(true);
        ipInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        ipInput.setBackground(makeRoundedBg(Color.parseColor("#080E1A"), Color.parseColor("#4494A3B8"), dp(10), dp(1)));
        LinearLayout.LayoutParams inpLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inpLp.bottomMargin = dp(14);
        card.addView(ipInput, inpLp);

        btnConnect = makeStyledButton("CONECTAR", Color.parseColor("#10B981"), Color.parseColor("#042414"));
        btnConnect.setOnClickListener(v -> {
            String raw = ipInput.getText().toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, "Informe o IP da central (ex.: 192.168.1.68)", Toast.LENGTH_SHORT).show();
                return;
            }
            String url = normalizeUrl(raw);
            prefs.edit().putString(KEY_URL, url).apply();
            openCentral(url);
        });
        card.addView(btnConnect, makeBtnParams(dp(10)));

        btnScan = makeStyledButton("BUSCAR CENTRAL NA REDE WI-FI", Color.parseColor("#2563EB"), Color.WHITE);
        btnScan.setOnClickListener(v -> startNetworkScan());
        card.addView(btnScan, makeBtnParams(dp(10)));

        btnRetry = makeStyledButton("TENTAR NOVAMENTE", Color.parseColor("#334155"), Color.WHITE);
        btnRetry.setVisibility(View.GONE);
        btnRetry.setOnClickListener(v -> {
            String u = getSavedUrl();
            if (!u.isEmpty()) openCentral(u);
        });
        card.addView(btnRetry, makeBtnParams(dp(10)));

        TextView foot = new TextView(this);
        foot.setText("Dica: dentro do painel, pressione o botão Voltar do Android caso precise trocar o IP da central.");
        foot.setTextColor(Color.parseColor("#64748B"));
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(6);
        card.addView(foot, footLp);
    }

    private Button makeStyledButton(String text, int bgColor, int txtColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(txtColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        b.setBackground(makeRoundedBg(bgColor, Color.parseColor("#33FFFFFF"), dp(12), dp(1)));
        return b;
    }

    private LinearLayout.LayoutParams makeBtnParams(int bottomMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomMargin;
        return lp;
    }

    private GradientDrawable makeRoundedBg(int fill, int stroke, int radius, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radius);
        if (strokeW > 0) gd.setStroke(strokeW, stroke);
        return gd;
    }

    private void showSetupScreen(String msg, boolean showRetryBtn) {
        mainHandler.post(() -> {
            statusLabel.setText(msg);
            btnRetry.setVisibility(showRetryBtn ? View.VISIBLE : View.GONE);
            webView.setVisibility(View.GONE);
            setupView.setVisibility(View.VISIBLE);
        });
    }

    private void openCentral(String url) {
        mainFrameError = false;
        setupView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        webView.loadUrl(url);
    }

    private String getSavedUrl() {
        return prefs.getString(KEY_URL, "");
    }

    private String normalizeUrl(String raw) {
        String s = raw.trim();
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String stripHttp(String url) {
        if (url == null) return "";
        return url.replace("http://", "").replace("https://", "");
    }

    // Varredura paralela na sub-rede Wi-Fi local procurando /api/public_info da EVO4.0
    private void startNetworkScan() {
        if (!scanning.compareAndSet(false, true)) return;
        btnScan.setEnabled(false);
        btnConnect.setEnabled(false);
        statusLabel.setText("Procurando Central EVO4.0 no Wi-Fi local...\n(aguarde cerca de 3 segundos)");

        new Thread(() -> {
            String foundIp = null;
            String foundTitle = "";
            String localIp = getLocalIpv4();

            if (localIp != null) {
                int lastDot = localIp.lastIndexOf('.');
                if (lastDot > 0) {
                    String prefix = localIp.substring(0, lastDot + 1);
                    ExecutorService pool = Executors.newFixedThreadPool(36);
                    List<Future<String[]>> futures = new ArrayList<>();

                    for (int host = 1; host <= 254; host++) {
                        final String candidate = prefix + host;
                        if (candidate.equals(localIp)) continue;
                        futures.add(pool.submit(() -> probeCentral(candidate)));
                    }

                    for (Future<String[]> f : futures) {
                        try {
                            String[] res = f.get();
                            if (res != null && foundIp == null) {
                                foundIp = res[0];
                                foundTitle = res[1];
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    pool.shutdownNow();
                }
            }

            final String resIp = foundIp;
            final String resTitle = foundTitle;
            mainHandler.post(() -> {
                scanning.set(false);
                btnScan.setEnabled(true);
                btnConnect.setEnabled(true);
                if (resIp != null) {
                    String url = "http://" + resIp;
                    ipInput.setText(resIp);
                    prefs.edit().putString(KEY_URL, url).apply();
                    Toast.makeText(this, "Central encontrada: " + resTitle + " (" + resIp + ")", Toast.LENGTH_SHORT).show();
                    openCentral(url);
                } else if (localIp == null) {
                    statusLabel.setText("Celular sem Wi-Fi local detectado.\nConecte no Wi-Fi da residência e tente novamente.");
                } else {
                    statusLabel.setText("Nenhuma central encontrada automaticamente na rede " + localIp + ".\nDigite o IP manualmente acima (ex.: 192.168.1.68).");
                }
            });
        }).start();
    }

    private String[] probeCentral(String ip) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + "/api/public_info");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(450);
            conn.setReadTimeout(550);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                String body = sb.toString();
                if (body.contains("\"appTitle\"") && body.contains("\"ap_ssid\"")) {
                    String title = extractJsonTitle(body);
                    return new String[]{ip, title};
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private String extractJsonTitle(String json) {
        int idx = json.indexOf("\"appTitle\"");
        if (idx < 0) return "Central EVO4.0";
        int col = json.indexOf(':', idx);
        int q1 = json.indexOf('"', col + 1);
        int q2 = json.indexOf('"', q1 + 1);
        if (q1 > 0 && q2 > q1) return json.substring(q1 + 1, q2);
        return "Central EVO4.0";
    }

    private String getLocalIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress() && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQ) {
            if (filePathCallback != null) {
                Uri[] results = null;
                if (resultCode == RESULT_OK && data != null) {
                    Uri u = data.getData();
                    if (u != null) results = new Uri[]{u};
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (setupView.getVisibility() == View.VISIBLE) {
            if (!getSavedUrl().isEmpty() && !mainFrameError) {
                setupView.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
            } else {
                finish();
            }
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }

        // Menu discreto no botao Voltar: recarregar, trocar IP da central ou sair
        String[] opts = {"Recarregar painel", "Alterar IP da Central", "Sair do aplicativo"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("EVO4.0 Automação")
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        webView.reload();
                    } else if (which == 1) {
                        ipInput.setText(stripHttp(getSavedUrl()));
                        showSetupScreen("Central atual: " + stripHttp(getSavedUrl()), true);
                    } else if (which == 2) {
                        finish();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
