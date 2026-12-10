package dk.tekstsamler;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Lille browser i appen. Bruges til at svare "Ja, jeg er over 18", acceptere cookies eller logge ind
 * én gang. Svaret gemmes som sitets cookies, som appen derefter sender med, når den henter siderne.
 */
public class BrowserActivity extends Activity {

    public static final String EXTRA_URL = "url";

    private WebView web;
    private EditText address;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null) url = "https://";

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView help = new TextView(this);
        help.setText("Svar på spørgsmålet om alder, accepter cookies eller log ind. Tryk så \"Færdig\" – appen husker det, når den henter siderne.");
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        help.setPadding(dp(12), dp(8), dp(12), dp(4));
        root.addView(help);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), 0);
        address = new EditText(this);
        address.setSingleLine(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        address.setText(url);
        address.setOnEditorActionListener((v, id, e) -> { go(); return true; });
        bar.addView(address, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button goButton = new Button(this);
        goButton.setText("Gå");
        goButton.setOnClickListener(v -> go());
        bar.addView(goButton);
        root.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        cookies.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !"http".equals(scheme) && !"https".equals(scheme); // tlf:, mailto: o.l. åbnes ikke
            }

            @Override
            public void onPageFinished(WebView view, String u) {
                address.setText(u);
                CookieManager.getInstance().flush();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.INVISIBLE : View.VISIBLE);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(dp(8), dp(4), dp(8), dp(4));
        Button back = new Button(this);
        back.setText("Tilbage");
        back.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); });
        Button clear = new Button(this);
        clear.setText("Glem");
        clear.setOnClickListener(v -> forgetSite());
        Button done = new Button(this);
        done.setText("Færdig");
        done.setOnClickListener(v -> finishAndSave());
        bottom.addView(back, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bottom.addView(clear, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bottom.addView(done, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(bottom);

        // Android 15+ tegner helt ud til kanten – hold afstand til statuslinje, navigationslinje og tastatur
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        web.loadUrl(url);
    }

    private void go() {
        String u = address.getText().toString().trim();
        if (u.isEmpty()) return;
        if (!u.contains("://")) u = "https://" + u;
        web.loadUrl(u);
    }

    private void finishAndSave() {
        CookieManager.getInstance().flush();
        Toast.makeText(this, "Gemt – appen bruger det, når den henter fra sitet", Toast.LENGTH_LONG).show();
        finish();
    }

    /** Glemmer svar/login for alle sites (Androids browser-cookies kan ikke slettes for ét site ad gangen). */
    private void forgetSite() {
        CookieManager.getInstance().removeAllCookies(ok -> {
            CookieManager.getInstance().flush();
            Toast.makeText(this, "Alle gemte svar og logins er glemt", Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else finishAndSave();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
