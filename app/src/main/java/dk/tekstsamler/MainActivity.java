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
import android.text.TextUtils;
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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private EditText urlField, nameField, maxField, delayField, threadsField, sitesField, sectionField, monthsField;
    private CheckBox keepMenus, countWords, skipStop, splitTemplate, onlyUnderPath, anonymize, useBrowser;
    private Button addButton, startButton, openButton, shareButton, crashButton;
    private String crashReport;
    private LinearLayout sitesList;
    private TextView sitesHeader, statusText, logText;
    private ProgressBar progress;
    private final ArrayList<String> sites = new ArrayList<>();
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
        if (!prefs.contains("sectionCap") && "1000".equals(prefs.getString("max", null))) {
            prefs.edit().putString("max", "20000").apply(); // ny standard fra version 1.5
        }
        String saved = prefs.getString("sites", prefs.getString("url", ""));
        for (String s : saved.split("\n")) if (!s.trim().isEmpty()) sites.add(s.trim());
        setContentView(buildUi());
        rebuildSites();
        handleShare(getIntent());
        showCrashReport();
        autostart(getIntent());

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    /** Del en side fra Chrome/Samsung Internet til appen, så tilføjes den til listen. */
    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        Matcher m = Pattern.compile("https?://\\S+").matcher(text);
        if (addSite(m.find() ? m.group() : text.trim())) {
            Toast.makeText(this, "Website tilføjet", Toast.LENGTH_SHORT).show();
        }
        intent.setAction(Intent.ACTION_MAIN); // undgå at tilføje igen ved skærmrotation
    }

    /** Hvis appen lukkede pga. en fejl sidst, vises rapporten, så den kan deles. */
    private void showCrashReport() {
        if (CrawlState.running) return;
        App.removePendingDownloads(this);
        crashReport = App.readCrash(this);
        String interrupted = App.interruptedRunReport(this);
        if (crashReport == null && interrupted != null) {
            crashReport = interrupted;
            CrawlState.status = "Sidste hentning blev afbrudt – Android lukkede appen. Tryk \"Del fejlrapport\" og send den, så den kan blive rettet.";
        } else if (crashReport == null) {
            return;
        } else {
            CrawlState.status = "Appen lukkede sidst pga. en fejl. Tryk \"Del fejlrapport\" og send den, så den kan blive rettet.";
        }
        CrawlState.log(crashReport);
        crashButton.setVisibility(View.VISIBLE);
    }

    private void shareCrash() {
        if (crashReport == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Tekstsamler fejlrapport")
                .putExtra(Intent.EXTRA_TEXT, crashReport);
        startActivity(Intent.createChooser(i, "Del fejlrapport"));
        App.clearCrash(this);
        crashReport = null;
        crashButton.setVisibility(View.GONE);
    }

    /** Til automatisk test: adb shell am start -n dk.tekstsamler/.MainActivity --es autostart "url1,url2" --ei automax 200 */
    private void autostart(Intent intent) {
        if (intent == null || CrawlState.running) return;
        String auto = intent.getStringExtra("autostart");
        if (auto == null) return;
        sites.clear();
        addSite(auto);
        int m = intent.getIntExtra("automax", 0);
        if (m > 0) maxField.setText(String.valueOf(m));
        nameField.setText("autotest");
        intent.removeExtra("autostart");
        startOrStop();
    }

    @Override protected void onResume() { super.onResume(); handler.post(ticker); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(ticker); }

    // ---------------------------------------------------------------- websites

    /** Tilføjer en eller flere adresser (adskilt af mellemrum, komma eller linjeskift). */
    private boolean addSite(String input) {
        boolean added = false;
        for (String part : input.split("[\\s,;]+")) {
            String u = part.trim();
            if (u.isEmpty()) continue;
            if (!u.contains("://")) u = "https://" + u;
            if (!u.matches("https?://[^\\s/]+\\.[^\\s]*.*") && !u.matches("https?://[^\\s/]+:\\d+.*")) {
                Toast.makeText(this, "Ugyldig adresse: " + part, Toast.LENGTH_SHORT).show();
                continue;
            }
            boolean dup = false;
            for (String s : sites) if (s.equalsIgnoreCase(u)) dup = true;
            if (dup) continue;
            sites.add(u);
            added = true;
        }
        if (added) {
            saveSites();
            rebuildSites();
        }
        return added;
    }

    private void addFromField() {
        String t = urlField.getText().toString().trim();
        if (t.isEmpty()) return;
        addSite(t);
        urlField.setText("");
    }

    private void saveSites() {
        prefs.edit().putString("sites", TextUtils.join("\n", sites)).apply();
    }

    private final ArrayList<TextView> siteStatusViews = new ArrayList<>();
    private final ArrayList<Button> siteButtons = new ArrayList<>();

    private void rebuildSites() {
        sitesList.removeAllViews();
        siteStatusViews.clear();
        siteButtons.clear();
        boolean running = CrawlState.running;
        for (int i = 0; i < sites.size(); i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView t = new TextView(this);
            t.setText((i + 1) + ".  " + sites.get(i).replaceFirst("^https?://", ""));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            // Under hentning: status for websitet (venter / antal sider / færdig)
            TextView st = new TextView(this);
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            st.setPadding(dp(6), 0, dp(6), 0);
            st.setVisibility(running ? View.VISIBLE : View.GONE);
            row.addView(st);
            siteStatusViews.add(st);

            final String label = CrawlState.label(sites.get(i));
            Button btn = new Button(this, null, android.R.attr.borderlessButtonStyle);
            if (running) {
                btn.setText("Stop");
                btn.setContentDescription("Stop hentning fra " + label);
                btn.setOnClickListener(v -> {
                    CrawlState.stopSite(label);
                    refresh();
                });
                row.addView(btn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)));
            } else {
                // Åbn sitet i appens lille browser (svar "over 18", accepter cookies, log ind)
                Button open = new Button(this, null, android.R.attr.borderlessButtonStyle);
                open.setText("Åbn");
                open.setContentDescription("Åbn " + label + " i appens browser");
                final String siteUrl = sites.get(i);
                open.setOnClickListener(v -> startActivity(new Intent(this, BrowserActivity.class)
                        .putExtra(BrowserActivity.EXTRA_URL, siteUrl)));
                row.addView(open, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)));
                btn.setText("✕");
                btn.setContentDescription("Fjern " + sites.get(i));
                btn.setOnClickListener(v -> {
                    sites.remove(idx);
                    saveSites();
                    rebuildSites();
                });
                row.addView(btn, new LinearLayout.LayoutParams(dp(48), dp(44)));
            }
            siteButtons.add(btn);
            sitesList.addView(row);
        }
        sitesHeader.setText(sites.isEmpty()
                ? "Ingen websites tilføjet endnu"
                : sites.size() + (sites.size() == 1 ? " website" : " websites") + " – ét dokument pr. website. "
                  + "Spørger et site om alder, cookies eller login: tryk \"Åbn\" og svar én gang.");
    }

    // ---------------------------------------------------------------- handlinger

    private void startOrStop() {
        if (CrawlState.running) {
            CrawlState.cancelRequested = true;
            CrawlState.status = "Stopper og gemmer det hentede …";
            refresh();
            return;
        }
        addFromField(); // tæl også en adresse med, der er skrevet men ikke tilføjet
        if (sites.isEmpty()) {
            urlField.setError("Tilføj mindst ét website");
            return;
        }
        String name = nameField.getText().toString().trim();
        if (name.isEmpty()) name = defaultName();
        name = CrawlService.safeName(name.replaceAll("(?i)\\.zip$", "")) + ".zip";

        int max = parseInt(maxField.getText().toString(), 20000);
        if (max < 1) max = 1;
        if (max > 200000) max = 200000;
        int sectionCap = Math.max(0, parseInt(sectionField.getText().toString(), 5000));
        int months = Math.max(0, parseInt(monthsField.getText().toString(), 24));
        long delay = Math.round(parseDouble(delayField.getText().toString(), 0.5) * 1000);
        if (delay < 0) delay = 0;
        int threads = Math.max(1, Math.min(10, parseInt(threadsField.getText().toString(), 4)));
        int parallelSites = Math.max(1, Math.min(8, parseInt(sitesField.getText().toString(), 3)));
        threadsField.setText(String.valueOf(threads));
        sitesField.setText(String.valueOf(parallelSites));

        prefs.edit().putString("max", String.valueOf(max))
                .putString("threads", String.valueOf(threads))
                .putString("sectionCap", String.valueOf(sectionCap))
                .putString("months", String.valueOf(months))
                .putBoolean("anonymize", anonymize.isChecked())
                .putBoolean("browser", useBrowser.isChecked())
                .putBoolean("onlyUnderPath", onlyUnderPath.isChecked())
                .putString("parallelSites", String.valueOf(parallelSites))
                .putString("delay", delayField.getText().toString())
                .putBoolean("keepMenus", keepMenus.isChecked())
                .putBoolean("countWords", countWords.isChecked())
                .putBoolean("skipStop", skipStop.isChecked())
                .putBoolean("splitTemplate", splitTemplate.isChecked()).apply();

        CrawlState.reset(max, sites.size());
        if (crashReport != null) { App.clearCrash(this); crashReport = null; crashButton.setVisibility(View.GONE); }
        lastLog = "";
        Intent i = new Intent(this, CrawlService.class)
                .putStringArrayListExtra(CrawlService.EXTRA_URLS, new ArrayList<>(sites))
                .putExtra(CrawlService.EXTRA_NAME, name)
                .putExtra(CrawlService.EXTRA_MAX, max)
                .putExtra(CrawlService.EXTRA_DELAY, delay)
                .putExtra(CrawlService.EXTRA_THREADS, threads)
                .putExtra(CrawlService.EXTRA_SECTION_CAP, sectionCap)
                .putExtra(CrawlService.EXTRA_MONTHS, months)
                .putExtra(CrawlService.EXTRA_ANONYMIZE, anonymize.isChecked())
                .putExtra(CrawlService.EXTRA_BROWSER, useBrowser.isChecked())
                .putExtra(CrawlService.EXTRA_ONLY_UNDER_PATH, onlyUnderPath.isChecked())
                .putExtra(CrawlService.EXTRA_PARALLEL_SITES, parallelSites)
                .putExtra(CrawlService.EXTRA_KEEP_MENUS, keepMenus.isChecked())
                .putExtra(CrawlService.EXTRA_COUNT_WORDS, countWords.isChecked())
                .putExtra(CrawlService.EXTRA_SKIP_STOP, skipStop.isChecked())
                .putExtra(CrawlService.EXTRA_SPLIT_TEMPLATE, splitTemplate.isChecked());
        startForegroundService(i);
        rebuildSites();
        refresh();
    }

    private static String defaultName() {
        return "Tekstsamling_" + new SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT).format(new Date());
    }

    private void openResult() {
        Uri uri = CrawlState.resultUri;
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, CrawlService.ZIP_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Åbn filen i Mine filer → Overførsler → Tekstsamler", Toast.LENGTH_LONG).show();
        }
    }

    private void shareResult() {
        Uri uri = CrawlState.resultUri;
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType(CrawlService.ZIP_MIME)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, CrawlState.resultName)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Del zip-fil"));
    }

    private boolean wasRunning;

    private void refresh() {
        boolean running = CrawlState.running;
        if (running != wasRunning) {
            wasRunning = running;
            rebuildSites(); // slå ✕-knapper til/fra
            if (!running && CrawlState.resultUri != null) nameField.setText("");
        }
        if (running) {
            for (int i = 0; i < siteStatusViews.size() && i < sites.size(); i++) {
                String label = CrawlState.label(sites.get(i));
                siteStatusViews.get(i).setText(CrawlState.siteStatus(label));
                siteButtons.get(i).setEnabled(!CrawlState.isSiteStopped(label) && !CrawlState.isSiteFinished(label)
                        && !CrawlState.cancelRequested);
            }
        }
        startButton.setText(running ? (CrawlState.cancelRequested ? "Stopper …" : "Stop alle og gem") : "Start");
        startButton.setEnabled(!(running && CrawlState.cancelRequested));
        urlField.setEnabled(!running);
        addButton.setEnabled(!running);
        nameField.setEnabled(!running);
        maxField.setEnabled(!running);
        delayField.setEnabled(!running);
        threadsField.setEnabled(!running);
        sectionField.setEnabled(!running);
        monthsField.setEnabled(!running);
        anonymize.setEnabled(!running);
        useBrowser.setEnabled(!running);
        onlyUnderPath.setEnabled(!running);
        sitesField.setEnabled(!running);
        keepMenus.setEnabled(!running);
        countWords.setEnabled(!running);
        splitTemplate.setEnabled(!running);
        skipStop.setEnabled(!running && countWords.isChecked());

        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        progress.setMax(1000);
        progress.setProgress(CrawlState.progress());
        String active = running ? CrawlState.activeText() : "";
        statusText.setText(active.isEmpty() ? CrawlState.status : active);

        boolean hasResult = CrawlState.resultUri != null && !running;
        openButton.setVisibility(hasResult ? View.VISIBLE : View.GONE);
        shareButton.setVisibility(hasResult ? View.VISIBLE : View.GONE);

        String log = crashReport != null && !running ? crashReport : CrawlState.logTail(80);
        if (!log.equals(lastLog)) {
            lastLog = log;
            logText.setText(log);
        }
    }

    // ---------------------------------------------------------------- skærmopbygning

    private View buildUi() {
        int pad = dp(20);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Tekstsamler");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("Henter al tekst fra et eller flere websites og samler dem i en zip-fil med ét Word-dokument pr. website – med optælling af de mest brugte ord.");
        intro.setPadding(0, dp(4), 0, dp(16));
        root.addView(intro);

        // Tilføj website
        root.addView(label("Tilføj website"));
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        urlField = new EditText(this);
        urlField.setHint("fx www.eksempel.dk");
        urlField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlField.setSingleLine(true);
        urlField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        urlField.setOnEditorActionListener((v, id, e) -> { addFromField(); return true; });
        addRow.addView(urlField, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        addButton = new Button(this);
        addButton.setText("Tilføj");
        addButton.setOnClickListener(v -> addFromField());
        addRow.addView(addButton);
        root.addView(addRow);

        sitesHeader = new TextView(this);
        sitesHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sitesHeader.setPadding(0, dp(8), 0, dp(2));
        root.addView(sitesHeader);
        sitesList = new LinearLayout(this);
        sitesList.setOrientation(LinearLayout.VERTICAL);
        root.addView(sitesList);

        // Filnavn
        TextView nameLabel = label("Navn på zip-filen");
        nameLabel.setPadding(0, dp(12), 0, 0);
        root.addView(nameLabel);
        nameField = new EditText(this);
        nameField.setHint(defaultName() + " (standard)");
        nameField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        nameField.setSingleLine(true);
        root.addView(nameField);

        // Indstillinger
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout c1 = column(), c2 = column();
        c1.addView(label("Højst sider pr. website i alt"));
        maxField = new EditText(this);
        maxField.setInputType(InputType.TYPE_CLASS_NUMBER);
        maxField.setText(prefs.getString("max", "20000"));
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

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout c3 = column(), c4 = column();
        c3.addView(label("Sider samtidig pr. website (1-10)"));
        threadsField = new EditText(this);
        threadsField.setInputType(InputType.TYPE_CLASS_NUMBER);
        threadsField.setText(prefs.getString("threads", "4"));
        c3.addView(threadsField);
        c4.addView(label("Websites samtidig (1-8)"));
        sitesField = new EditText(this);
        sitesField.setInputType(InputType.TYPE_CLASS_NUMBER);
        sitesField.setText(prefs.getString("parallelSites", "3"));
        c4.addView(sitesField);
        row2.addView(c3);
        row2.addView(c4);
        root.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout c5 = column(), c6 = column();
        c5.addView(label("Højst sider pr. afsnit (0 = ingen grænse)"));
        sectionField = new EditText(this);
        sectionField.setInputType(InputType.TYPE_CLASS_NUMBER);
        sectionField.setText(prefs.getString("sectionCap", "5000"));
        c5.addView(sectionField);
        c6.addView(label("Kun sider fra de seneste (måneder, 0 = alle)"));
        monthsField = new EditText(this);
        monthsField.setInputType(InputType.TYPE_CLASS_NUMBER);
        monthsField.setText(prefs.getString("months", "24"));
        c6.addView(monthsField);
        row3.addView(c5);
        row3.addView(c6);
        root.addView(row3);

        onlyUnderPath = new CheckBox(this);
        onlyUnderPath.setText("Hent kun sider under den indtastede adresse (fx forum.dk/biler/ → kun /biler/)");
        onlyUnderPath.setChecked(prefs.getBoolean("onlyUnderPath", true));
        root.addView(onlyUnderPath);

        TextView sectionHelp = new TextView(this);
        sectionHelp.setText("Appen tager et jævnt udsnit: lige mange sider fra hvert afsnit (fx /forum/anmeldelser/), tilfældigt valgt inden for afsnittet.");
        sectionHelp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(sectionHelp);

        anonymize = new CheckBox(this);
        anonymize.setText("Anonymisér: fjern telefonnumre, mails, links og navne, før filen gemmes");
        anonymize.setChecked(prefs.getBoolean("anonymize", true));
        root.addView(anonymize);

        useBrowser = new CheckBox(this);
        useBrowser.setText("Åbn sider der kræver JavaScript i en indbygget browser (langsommere for de sider)");
        useBrowser.setChecked(prefs.getBoolean("browser", true));
        root.addView(useBrowser);

        keepMenus = new CheckBox(this);
        keepMenus.setText("Medtag menuer, sidehoved og sidefod");
        keepMenus.setChecked(prefs.getBoolean("keepMenus", false));
        root.addView(keepMenus);

        splitTemplate = new CheckBox(this);
        splitTemplate.setText("Adskil skabeloner fra brugerskrevet tekst (Skabelon 1, 2, 3 … med teksten fra alle sider der bruger den)");
        splitTemplate.setChecked(prefs.getBoolean("splitTemplate", true));
        root.addView(splitTemplate);

        countWords = new CheckBox(this);
        countWords.setText("Tæl hvor mange gange ordene bruges");
        countWords.setChecked(prefs.getBoolean("countWords", true));
        root.addView(countWords);

        skipStop = new CheckBox(this);
        skipStop.setText("Udelad småord (og, i, at, the, and …) fra ordlisten");
        skipStop.setChecked(prefs.getBoolean("skipStop", true));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.setMarginStart(dp(32));
        root.addView(skipStop, sp);
        countWords.setOnCheckedChangeListener((b, on) -> skipStop.setEnabled(on));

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
        openButton.setText("Åbn zip-fil");
        openButton.setOnClickListener(v -> openResult());
        shareButton = new Button(this);
        shareButton.setText("Del");
        shareButton.setOnClickListener(v -> shareResult());
        resultRow.addView(openButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2));
        resultRow.addView(shareButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(resultRow);

        crashButton = new Button(this);
        crashButton.setText("Del fejlrapport");
        crashButton.setVisibility(View.GONE);
        crashButton.setOnClickListener(v -> shareCrash());
        root.addView(crashButton);

        logText = new TextView(this);
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        logText.setPadding(0, dp(8), 0, 0);
        root.addView(logText);

        root.setPadding(pad, pad, pad, pad);
        // Android 15 tegner appen helt ud til kanten – hold afstand til statuslinje og tastatur
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
            root.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom);
            return WindowInsets.CONSUMED;
        });
        return scroll;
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
