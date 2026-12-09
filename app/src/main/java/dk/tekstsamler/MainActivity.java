package dk.tekstsamler;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private EditText urlField, maxField, delayField;
    private CheckBox keepMenus;
    private Button startButton, openButton, shareButton;
    private TextView statusText, logText;
    private ProgressBar progress;
    private ScrollView logScroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String lastLog = "";

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("indstillinger", MODE_PRIVATE);
        setContentView(buildUi());
        urlField.setText(prefs.getString("url", ""));
        handleShare(getIntent());

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    /** Del en side fra Chrome/Samsung Internet til appen, så udfyldes adressen. */
    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        Matcher m = Pattern.compile("https?://\\S+").matcher(text);
        urlField.setText(m.find() ? m.group() : text.trim());
    }

    @Override protected void onResume() { super.onResume(); handler.post(ticker); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(ticker); }

    // ---------------------------------------------------------------- handlinger

    private void startOrStop() {
        if (CrawlState.running) {
            CrawlState.cancelRequested = true;
            CrawlState.status = "Stopper og gemmer det hentede …";
            refresh();
            return;
        }
        String url = urlField.getText().toString().trim();
        if (url.isEmpty()) {
            urlField.setError("Skriv adressen på en hjemmeside");
            return;
        }
        int max = parseInt(maxField.getText().toString(), 1000);
        if (max < 1) max = 1;
        if (max > 100000) max = 100000;
        long delay = Math.round(parseDouble(delayField.getText().toString(), 0.5) * 1000);
        if (delay < 0) delay = 0;

        prefs.edit().putString("url", url).putString("max", String.valueOf(max))
                .putString("delay", delayField.getText().toString())
                .putBoolean("keepMenus", keepMenus.isChecked()).apply();

        CrawlState.reset(max);
        lastLog = "";
        Intent i = new Intent(this, CrawlService.class)
                .putExtra(CrawlService.EXTRA_URL, url)
                .putExtra(CrawlService.EXTRA_MAX, max)
                .putExtra(CrawlService.EXTRA_DELAY, delay)
                .putExtra(CrawlService.EXTRA_KEEP_MENUS, keepMenus.isChecked());
        startForegroundService(i);
        refresh();
    }

    private void openResult() {
        Uri uri = CrawlState.resultUri;
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, CrawlService.DOCX_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Installér Word, Google Docs eller Samsung-dokumentlæser for at åbne filen", Toast.LENGTH_LONG).show();
        }
    }

    private void shareResult() {
        Uri uri = CrawlState.resultUri;
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType(CrawlService.DOCX_MIME)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, CrawlState.resultName)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Del dokument"));
    }

    private void refresh() {
        boolean running = CrawlState.running;
        startButton.setText(running ? (CrawlState.cancelRequested ? "Stopper …" : "Stop og gem") : "Start");
        startButton.setEnabled(!(running && CrawlState.cancelRequested));
        urlField.setEnabled(!running);
        maxField.setEnabled(!running);
        delayField.setEnabled(!running);
        keepMenus.setEnabled(!running);

        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        progress.setMax(Math.max(CrawlState.max, 1));
        progress.setProgress(CrawlState.count);
        statusText.setText(CrawlState.status);

        boolean hasResult = CrawlState.resultUri != null && !running;
        openButton.setVisibility(hasResult ? View.VISIBLE : View.GONE);
        shareButton.setVisibility(hasResult ? View.VISIBLE : View.GONE);

        String log = CrawlState.logText();
        if (!log.equals(lastLog)) {
            lastLog = log;
            logText.setText(log);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ---------------------------------------------------------------- skærmopbygning

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);

        TextView title = new TextView(this);
        title.setText("Tekstsamler");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("Henter al tekst fra en hjemmeside og samler den side for side i ét Word-dokument.");
        intro.setPadding(0, dp(4), 0, dp(16));
        root.addView(intro);

        root.addView(label("Hjemmesidens adresse"));
        urlField = new EditText(this);
        urlField.setHint("fx www.eksempel.dk");
        urlField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlField.setSingleLine(true);
        urlField.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlField.setOnEditorActionListener((v, id, e) -> { if (id == EditorInfo.IME_ACTION_GO) { startOrStop(); return true; } return false; });
        root.addView(urlField);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout c1 = column(), c2 = column();
        c1.addView(label("Højst antal sider"));
        maxField = new EditText(this);
        maxField.setInputType(InputType.TYPE_CLASS_NUMBER);
        maxField.setText(prefs.getString("max", "1000"));
        c1.addView(maxField);
        c2.addView(label("Pause mellem sider (sek.)"));
        delayField = new EditText(this);
        delayField.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        delayField.setText(prefs.getString("delay", "0.5"));
        c2.addView(delayField);
        row.addView(c1);
        row.addView(c2);
        row.setPadding(0, dp(12), 0, 0);
        root.addView(row);

        keepMenus = new CheckBox(this);
        keepMenus.setText("Medtag menuer, sidehoved og sidefod");
        keepMenus.setChecked(prefs.getBoolean("keepMenus", false));
        root.addView(keepMenus);

        startButton = new Button(this);
        startButton.setText("Start");
        startButton.setOnClickListener(v -> startOrStop());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        bp.topMargin = dp(12);
        root.addView(startButton, bp);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)));

        statusText = new TextView(this);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusText.setPadding(0, dp(8), 0, dp(8));
        root.addView(statusText);

        LinearLayout resultRow = new LinearLayout(this);
        resultRow.setOrientation(LinearLayout.HORIZONTAL);
        openButton = new Button(this);
        openButton.setText("Åbn dokument");
        openButton.setOnClickListener(v -> openResult());
        shareButton = new Button(this);
        shareButton.setText("Del");
        shareButton.setOnClickListener(v -> shareResult());
        resultRow.addView(openButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2));
        resultRow.addView(shareButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(resultRow);

        logScroll = new ScrollView(this);
        logText = new TextView(this);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        logScroll.addView(logText);
        root.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        root.setPadding(pad, pad, pad, pad);
        // Android 15 tegner appen helt ud til kanten – hold afstand til statuslinje og tastatur
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
            v.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom);
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.setMarginEnd(dp(8));
        c.setLayoutParams(lp);
        return c;
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setGravity(Gravity.START);
        return t;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static double parseDouble(String s, double def) {
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (Exception e) { return def; }
    }
}
