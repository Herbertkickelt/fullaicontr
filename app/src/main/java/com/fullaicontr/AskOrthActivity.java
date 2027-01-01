package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import java.util.List;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Browser and provider-discovery entry point for AskOrth. */
public class AskOrthActivity extends AppCompatActivity {
    private WebView webView;
    private ProgressBar progress;
    private final OkHttpClient http = new OkHttpClient.Builder().build();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("AskOrth");
        toolbar.setNavigationIcon(android.R.drawable.ic_media_previous);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.askorth_menu);
        toolbar.setOnMenuItemClickListener(this::onToolbarMenuItem);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setIndeterminate(false);
                progress.setProgress(100);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    String html = "<html><body style='font-family:sans-serif;padding:24px'>"
                            + "<h2>AskOrth nicht erreichbar</h2>"
                            + "<p>Die Domain konnte nicht aufgelöst werden. Prüfe Internet oder DNS "
                            + "und lade die Seite neu.</p>"
                            + "</body></html>";
                    view.loadDataWithBaseURL(AskOrthProviderCatalog.ASKORTH_URL,
                            html, "text/html", "UTF-8", null);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request == null || request.getUrl() == null
                        ? "" : request.getUrl().toString();
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    view.loadUrl(url);
                    return true;
                }
                return false;
            }
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(toolbar);
        root.addView(progress);
        root.addView(webView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        webView.loadUrl(AskOrthProviderCatalog.ASKORTH_URL);
    }

    private boolean onToolbarMenuItem(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_askorth_reload) {
            webView.reload();
            return true;
        }
        if (id == R.id.action_askorth_providers) {
            startActivity(new Intent(this, ProviderKeysActivity.class));
            return true;
        }
        if (id == R.id.action_askorth_discover) {
            discoverProviders();
            return true;
        }
        return false;
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    private void discoverProviders() {
        Toast.makeText(this, "AskOrth-Anbieter werden geprüft …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            StringBuilder found = new StringBuilder();
            for (String url : AskOrthProviderCatalog.candidateUrls(
                    AskOrthProviderCatalog.ASKORTH_URL)) {
                try (Response response = http.newCall(new Request.Builder().url(url)
                        .header("Accept", "application/json").build()).execute()) {
                    if (!response.isSuccessful() || response.body() == null) continue;
                    String body = response.body().string();
                    List<AskOrthProviderCatalog.Entry> entries =
                            AskOrthProviderCatalog.parse(body);
                    for (AskOrthProviderCatalog.Entry entry : entries)
                        found.append(entry.name)
                                .append(entry.model.isEmpty() ? "" : " · " + entry.model)
                                .append('\n');
                } catch (Exception ignored) { }
            }
            String output = found.length() == 0
                    ? "Keine Anbieter-Endpunkte erkannt. Die Website wird weiterhin eingebunden."
                    : found.toString().trim();
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("AskOrth-Anbieter")
                    .setMessage(output)
                    .setPositiveButton("Provider verwalten",
                            (dialog, which) -> startActivity(
                                    new Intent(this, ProviderKeysActivity.class)))
                    .setNeutralButton("Schließen", null).show());
        }, "askorth-discovery").start();
    }
}
