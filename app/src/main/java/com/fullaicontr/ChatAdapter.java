package com.fullaicontr;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;
import java.util.List;

public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public static final int TYPE_USER = 0;
    public static final int TYPE_BOT = 1;
    public static final int TYPE_SYSTEM = 2;
    /** Tool-Karte des Agent-Modus (DESIGN.md §12) – ViewType passt zu ChatMessage.TYPE_TOOL. */
    public static final int TYPE_TOOL = 3;
    /** Task-Dashboard-Karte (Phase A6): aggregierte Agent-Schritte, lebt nur während des Laufs
     *  (eigener Typ – wird von loadActiveSession/saveHistory wie TYPE_TOOL ignoriert/überlebt
     *  einen Lauf nicht; Runner ruft am Ende setDashboard("")). */
    public static final int TYPE_DASHBOARD = 4;

    // ---- Ansichten (umschaltbar): was ist im Chat sichtbar ----
    public static final int VIEW_ALL = 0;    // alles (Standard)
    public static final int VIEW_AGENT = 1;  // Agent-Loop: Tool-Karten + Agent-Endtexte
    public static final int VIEW_SUBS = 2;   // nur Subagent-Aufrufe (task) + Agent-Endtexte
    public static final int VIEW_TEXT = 3;   // nur Antworten (keine Tool-Karten)

    /** Cap für den Detail-Text einer Tool-Karte (beim Setzen abgeschnitten). */
    static final int TOOL_DETAIL_CAP = 4000;
    /** Cap für gerenderte Diff-Zeilen (danach "… (gekürzt)"). */
    static final int DIFF_LINE_CAP = 2000;

    public static class DisplayMessage {
        public int type;
        public String text;
        public String meta;
        public boolean isError;

        // Agent-Modus (nur bei type == TYPE_TOOL gesetzt)
        public String toolName, toolArgsSummary, toolDetail, toolDiff;
        public int toolStatus;          // 0=running, 1=ok, 2=fail
        public boolean toolExpanded;    // Klick-Zustand der Karte (überlebt RecyclerView-Recycling)
        /** true für Tool-Karten und Agent-Endtexte – Grundlage der Ansichts-Filter. */
        public boolean agentEvent;
        /** true nur bei task-Tool-Karten (Subagent-Delegation). */
        public boolean subagentEvent;
        /** 🖼 Bild-Anhang (nur TYPE_USER, v1): Base64, null = kein Bild. Nur in-memory. */
        public String imageBase64;
        public String retryPrompt;

        public DisplayMessage(int type, String text, String meta, boolean isError) {
            this.type = type; this.text = text; this.meta = meta; this.isError = isError;
            classify();
        }

        /** Agent-/Subagent-Markierung ableiten (Tool-Karten immer; Bot-Texte über Meta "Agent · …"/"Agent · N Tools"). */
        private void classify() {
            agentEvent = type == TYPE_TOOL || (meta != null && meta.startsWith("Agent"));
            subagentEvent = type == TYPE_TOOL && "task".equals(toolName);
        }

        /** Neue Tool-Karte im Zustand "läuft"; Status/Detail/Diff setzt MainActivity per onToolResult. */
        public static DisplayMessage tool(String toolName, String argsSummary) {
            DisplayMessage m = new DisplayMessage(TYPE_TOOL, null, null, false);
            m.toolName = toolName;
            m.toolArgsSummary = argsSummary;
            m.toolStatus = 0;
            m.classify();
            return m;
        }
    }

    private final List<DisplayMessage> items = new ArrayList<>();

    // ANR-Fix A6: Streaming-Chunks throttleen – Daten immer aktualisieren, UI-Notify max. alle 120ms
    private long lastAppendUi = 0;
    private static final long APPEND_UI_MIN_INTERVAL = 120;
    /** Sichtbare Indizes in items, je nach viewMode gefiltert. */
    private final List<Integer> visible = new ArrayList<>();
    private int viewMode = VIEW_ALL;
    private float fontSizeSp = 15f;   // Einstellung "Schriftgröße im Chat" (vorher gespeichert, aber nie angewendet)

    // ---- 📋 Task-Dashboard-Karte (Phase A6) ----
    /** Auf-/Zugeklappt-Zustand der Dashboard-Karte – Adapter-weit (nur EINE Karte existiert),
     *  nicht pro Item, damit der Zustand Render-/Recycling-zyklen überlebt. */
    private boolean dashboardExpanded = false;

    // ---- 👍/👎 Qualitäts-Bewertung (Daumen unter Bot-Antworten) ----
    /** Rückmeldung des Nutzers zur Antwort-Qualität; bewertet den aktuellen Provider
     *  (Supplier, nicht die Message – Vereinfachung, siehe setQualityCallback). */
    public interface QualityCallback {
        void onRate(String provider, boolean good);
    }

    public interface RetryListener {
        void onRetry(String prompt);
    }

    private QualityCallback qualityCallback;
    private java.util.function.Supplier<String> currentProviderSupplier;
    private RetryListener retryListener;

    /**
     * Daumen-UI aktivieren (ohne Callback bleiben die 👍/👎 unsichtbar).
     * Der Supplier liefert den Provider der zuletzt genutzten Antwort
     * (MainActivity: {@code () -> currentProvider}) – die Daumen bewerten immer diesen.
     */
    public void setQualityCallback(QualityCallback cb, java.util.function.Supplier<String> currentProviderSupplier) {
        this.qualityCallback = cb;
        this.currentProviderSupplier = currentProviderSupplier;
        notifyDataSetChanged();   // bestehende Bot-Views ein-/ausblenden
    }

    public void setRetryListener(RetryListener listener) {
        retryListener = listener;
    }

    // ---- ⋮ Overflow-Menü an Bot-Nachrichten (Phase A4) ----
    /** Klick auf das ⋮ unter einer Bot-Antwort; itemIdx = Index in items (NICHT die
     *  sichtbare Position – Mapping über {@code visible}, siehe bindOverflow). */
    public interface MessageMenuListener {
        void onMessageMenu(int itemIdx);
    }

    private MessageMenuListener menuListener;

    /** ⋮-Menü aktivieren (Anschluss in MainActivity: {@code adapter.setMessageMenuListener(...)});
     *  ohne Listener bleibt der Button wirkungslos. */
    public void setMessageMenuListener(MessageMenuListener l) { this.menuListener = l; }

    public void setFontSize(float sp) {
        if (sp <= 0) return;
        boolean changed = fontSizeSp != sp;
        fontSizeSp = sp;
        if (changed) notifyDataSetChanged();
    }

    /** Ansicht umschalten (VIEW_ALL / VIEW_AGENT / VIEW_SUBS / VIEW_TEXT). */
    public void setViewMode(int mode) {
        if (mode == viewMode) return;
        viewMode = mode;
        rebuildVisible();
        notifyDataSetChanged();
    }

    public int getViewMode() { return viewMode; }

    /** Sichtbar-Liste neu aufbauen (nach jeder Mutation oder Filter-Wechsel). */
    private void rebuildVisible() {
        visible.clear();
        for (int i = 0; i < items.size(); i++) {
            DisplayMessage m = items.get(i);
            boolean show;
            switch (viewMode) {
                case VIEW_AGENT: show = m.agentEvent; break;
                case VIEW_SUBS:  show = m.subagentEvent || (m.agentEvent && m.type != TYPE_TOOL); break;
                case VIEW_TEXT:  show = m.type != TYPE_TOOL; break;
                default:         show = true; break;
            }
            if (show) visible.add(i);
        }
    }

    public void add(DisplayMessage m) {
        items.add(m);
        rebuildVisible();
        int position = visible.indexOf(items.size() - 1);
        if (position >= 0) notifyItemInserted(position);
    }

    public void removeLast() {
        if (!items.isEmpty()) {
            items.remove(items.size() - 1);
            rebuildVisible();
            notifyDataSetChanged();
        }
    }

    /** Streaming (Chat): Delta-Text anhängen – an die letzte Bot-Message, sonst neue anlegen.
     *  Aufruf nur vom UI-Thread (MainActivity schaltet runOnUiThread davor).
     *  ANR-Fix A6: text += delta IMMER (Daten konsistent), aber notifyDataSetChanged nur alle
     *  >=120ms – sonst chunk-weise Frame-Flut. Nächster Append nach Interval triggert sowieso;
     *  der ADD-Fallback (neue Message) benachrichtigt immer. */
    public void appendToLast(String delta) {
        if (!items.isEmpty() && items.get(items.size() - 1).type == TYPE_BOT) {
            items.get(items.size() - 1).text += delta;
            long now = SystemClock.elapsedRealtime();
            if (now - lastAppendUi >= APPEND_UI_MIN_INTERVAL) {
                lastAppendUi = now;
                rebuildVisible();
                notifyDataSetChanged();
            }
        } else {
            items.add(new DisplayMessage(TYPE_BOT, delta, null, false));
            rebuildVisible();
            notifyDataSetChanged();
        }
    }

    /** Entfernt das Item an Position idx (Index in ALLEN items, wie get()) – zum Aufräumen
     *  der Live-Streaming-Message vor dem finalen addMessage. */
    public void removeAt(int idx) {
        if (idx >= 0 && idx < items.size()) {
            items.remove(idx);
            rebuildVisible();
            notifyDataSetChanged();
        }
    }

    /** FIX (Review): notifyItemChanged mit ITEMS-Index (wie get()) – wandelt in die Adapter-
     *  Position (visible-Index) um. Vorher führte ein direkter notifyItemChanged(itemsIndex)
     *  bei aktiven Ansichts-Filtern (VIEW_TEXT/VIEW_AGENT/VIEW_SUBS) zu IOOBE/Inkonsistenz.
     *  Unsichtbar (gefiltert) -> kein Update nötig. */
    public void notifyItemAt(int itemIdx) {
        int p = visible.indexOf(itemIdx);
        if (p >= 0) notifyItemChanged(p);
    }

    /** Adapter-Position in der SICHTBAREN Liste für einen Items-Index – Grundlage für
     *  scrollToPosition bei der Verlauf-Suche. Bei gefilterter Ansicht (VIEW_TEXT/VIEW_AGENT/…)
     *  liefert ein ausgeblendeter Item -1, sonst den exakten sichtbaren Index. */
    public int visibleIndexOf(int itemIdx) {
        return visible.indexOf(Integer.valueOf(itemIdx));
    }

    /** Kopie aller Items (ungefiltert) – Grundlage für Verlauf-Suche und Markdown-Export. */
    public java.util.List<DisplayMessage> snapshotItems() {
        return new ArrayList<>(items);
    }

    public DisplayMessage last() {
        return items.isEmpty() ? null : items.get(items.size() - 1);
    }

    /** Direkter Zugriff für Updates (z.B. Tool-Karte nach onToolResult fertigstellen). Position ist Index in ALLEN items. */
    public DisplayMessage get(int position) { return items.get(position); }

    /** Index der letzten Tool-Karte mit gleichem Namen im Zustand "läuft" (0) in ALLEN items, sonst -1. */
    public int findLastRunningTool(String toolName) {
        for (int i = items.size() - 1; i >= 0; i--) {
            DisplayMessage m = items.get(i);
            if (m.type == TYPE_TOOL && m.toolStatus == 0
                    && m.toolName != null && m.toolName.equals(toolName)) return i;
        }
        return -1;
    }

    /** FIX (Review): alle noch laufenden Tool-Karten (Status 0) auf fehlgeschlagen (2) stellen – z.B. nach Stop. */
    public void finalizeRunningTools() {
        boolean any = false;
        for (DisplayMessage m : items) {
            if (m.type == TYPE_TOOL && m.toolStatus == 0) { m.toolStatus = 2; any = true; }
        }
        if (any) notifyDataSetChanged();
    }

    /** 📋 Dashboard-Karte setzen (Phase A6): ersetzt/erstellt die Karte IMMER an Position 0.
     *  Nur ein nicht-leerer Text erzeugt/aktualisiert die Karte; leer → bestehende Karte entfernen
     *  (Aufräumen am Lauf-Ende). Einfach gehalten: notifyDataSetChanged.
     *  Anschluss (MainActivity/Runner): bei jedem Tool-Event
     *  {@code chatAdapter.setDashboard(dashboard.render())}, am Ende {@code setDashboard("")}. */
    public void setDashboard(String renderText) {
        int idx = findDashboardIndex();
        if (renderText == null || renderText.isEmpty()) {
            if (idx >= 0) {
                items.remove(idx);
                rebuildVisible();
                notifyDataSetChanged();
            }
            return;
        }
        if (idx >= 0) {
            items.get(idx).text = renderText;
        } else {
            DisplayMessage m = new DisplayMessage(TYPE_DASHBOARD, renderText, null, false);
            items.add(0, m);
        }
        rebuildVisible();
        notifyDataSetChanged();
    }

    /** Index der Dashboard-Karte in ALLEN items, sonst -1. */
    private int findDashboardIndex() {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).type == TYPE_DASHBOARD) return i;
        }
        return -1;
    }

    public void clear() {
        items.clear();
        rebuildVisible();
        notifyDataSetChanged();
    }

    public int size() { return items.size(); }

    @Override
    public int getItemViewType(int position) {
        return items.get(visible.get(position)).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layoutRes;
        if (viewType == TYPE_USER) layoutRes = R.layout.item_message_user;
        else if (viewType == TYPE_BOT) layoutRes = R.layout.item_message_bot;
        else if (viewType == TYPE_TOOL) layoutRes = R.layout.item_tool_call;
        else if (viewType == TYPE_DASHBOARD) layoutRes = R.layout.item_dashboard;
        else layoutRes = R.layout.item_message_system;
        View v = LayoutInflater.from(parent.getContext()).inflate(layoutRes, parent, false);
        if (viewType == TYPE_TOOL) return new ToolViewHolder(v);
        if (viewType == TYPE_DASHBOARD) return new DashboardViewHolder(v);
        return new MessageViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        DisplayMessage m = items.get(visible.get(position));
        Context ctx = holder.itemView.getContext();

        if (holder instanceof ToolViewHolder) {
            bindToolCard((ToolViewHolder) holder, m, ctx);
            return;
        }
        if (holder instanceof DashboardViewHolder) {
            bindDashboard((DashboardViewHolder) holder, m, ctx);
            return;
        }
        MessageViewHolder h = (MessageViewHolder) holder;

        if (m.type == TYPE_BOT) {
            h.tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
            h.tvText.setTextColor(ContextCompat.getColor(ctx,
                    m.isError ? android.R.color.holo_red_dark : R.color.bubble_bot_text));
            renderBotMessage(h, m, ctx);
            bindThumbs(h, ctx);   // 👍/👎 Qualitäts-Bewertung (nur sichtbar mit gesetztem Callback)
            bindOverflow(h);      // ⋮ Nachrichten-Menü (nur Bot-Layout, siehe bindOverflow)
            bindRetry(h, m);
        } else {
            h.tvText.setText(m.text);
            if (m.type == TYPE_USER) {
                h.tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
                bindUserImage(h, m, ctx);   // 🖼 Bild-Vorschau (vorher alte dynamische ImageViews entfernen)
            }
            // Kopierbar: System-/User-Messages per Long-Press (auch 📁-Zusammenfassungen)
            h.tvText.setOnLongClickListener(v -> { copy(ctx, m.text, "📋 Nachricht kopiert"); return true; });
        }

        if (h.tvMeta != null) {
            if (m.meta != null && !m.meta.isEmpty()) {
                h.tvMeta.setVisibility(View.VISIBLE);
                h.tvMeta.setText(m.meta);
            } else {
                h.tvMeta.setVisibility(View.GONE);
            }
        }
    }

    /** FIX (Review): Bitmap-Cache für Bild-Vorschauen – Streaming rebindet pro Chunk, ohne
     *  Cache würde jedes Bind neu dekodieren. Key = hashCode+":"+Länge (Base64 selbst als
     *  Key wäre zu groß); maxSize = 8 MB, gewichtet mit getByteCount(). */
    private static final android.util.LruCache<String, Bitmap> BITMAP_CACHE =
            new android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
            };

    /** 🖼 Bild-Vorschau bei User-Nachrichten: dynamische ImageView (Tag "chat_image") als
     *  erstes Kind des Sprechblasen-Containers (über tvText). Recycling-sicher: alte
     *  dynamische ImageViews werden vor jedem Bind entfernt. Downsample auf max ~1024 px.
     *  FIX (Review): Decode nur bei Cache-Miss (Streaming rebindet pro Chunk). */
    private void bindUserImage(MessageViewHolder h, DisplayMessage m, Context ctx) {
        ViewGroup container = (ViewGroup) h.tvText.getParent();
        if (container == null) return;
        for (int i = container.getChildCount() - 1; i >= 0; i--) {
            View child = container.getChildAt(i);
            if ("chat_image".equals(child.getTag())) container.removeView(child);
        }
        if (m.imageBase64 == null) return;
        ImageView iv = new ImageView(ctx);
        iv.setTag("chat_image");
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpPx(ctx, 240));
        lp.setMargins(0, 0, 0, dpPx(ctx, 6));   // Abstand zum Text darunter
        iv.setLayoutParams(lp);
        String key = m.imageBase64.hashCode() + ":" + m.imageBase64.length();
        Bitmap bmp = BITMAP_CACHE.get(key);
        if (bmp == null) {
            bmp = decodeSampled(m.imageBase64, 1024);
            if (bmp != null) BITMAP_CACHE.put(key, bmp);
        }
        if (bmp != null) iv.setImageBitmap(bmp);
        container.addView(iv, 0);   // index 0: Bild über dem Text
    }

    /** Base64 -> Bitmap mit inSampleSize-Downsampling (längste Kante ~ maxDim). null bei
     *  Kaputt/OOM – FIX (Review): Throwable statt Exception, damit auch OutOfMemoryError
     *  abgefangen wird (Bild wird übersprungen, kein Crash). */
    private static Bitmap decodeSampled(String b64, int maxDim) {
        try {
            byte[] data = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int dpPx(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * Bot-Antwort: Code-Bloecke (``` ... ```) werden als eigene Box mit Kopier-Button gerendert,
     * davor/dazwischen/danach stehender Text als normale TextViews. Einfache Markdown-Hervorhebungen
     * (**fett**, `code`) werden im Text per Span dargestellt.
     */
    private void renderBotMessage(MessageViewHolder h, DisplayMessage m, Context ctx) {
        List<CodeBlockParser.Segment> segs = CodeBlockParser.parse(m.text);
        boolean hasCode = false;
        for (CodeBlockParser.Segment s : segs) if (s.isCode) { hasCode = true; break; }

        h.contentContainer.removeAllViews();
        if (!hasCode) {
            // Schneller Pfad: kein Code -> eine TextView (wie bisher), aber mit Span-Formatierung
            h.tvText.setVisibility(View.VISIBLE);
            h.contentContainer.setVisibility(View.GONE);
            h.tvText.setText(formatMarkdown(m.text));
            h.tvText.setOnLongClickListener(v -> { copy(ctx, m.text, "📋 Nachricht kopiert"); return true; });
            return;
        }

        h.tvText.setVisibility(View.GONE);
        h.contentContainer.setVisibility(View.VISIBLE);
        for (CodeBlockParser.Segment s : segs) {
            if (s.isCode) {
                h.contentContainer.addView(inflateCodeBlock(ctx, s));
            } else {
                TextView tv = new TextView(ctx);
                tv.setText(formatMarkdown(s.text));
                tv.setTextColor(ContextCompat.getColor(ctx, R.color.bubble_bot_text));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
                tv.setTextIsSelectable(true);
                tv.setOnLongClickListener(v -> { copy(ctx, m.text, "📋 Nachricht kopiert"); return true; });
                h.contentContainer.addView(tv);
            }
        }
    }

    /** 👍/👎 Daumen-Reihe unter der Meta-Zeile von Bot-Antworten: dynamische Views im
     *  Sprechblasen-Container ( Eltern von tvText), nach tvMeta angehängt. Recycling-sicher:
     *  alte Reihe wird vor jedem Bind per Tag ("rate_row", "rate_good", "rate_bad") entfernt.
     *  Ohne gesetzten QualityCallback bleibt die Reihe GONE. */
    private void bindThumbs(MessageViewHolder h, Context ctx) {
        ViewGroup bubble = (ViewGroup) h.tvText.getParent();
        if (bubble == null) return;
        for (int i = bubble.getChildCount() - 1; i >= 0; i--) {
            Object tag = bubble.getChildAt(i).getTag();
            if ("rate_row".equals(tag) || "rate_good".equals(tag) || "rate_bad".equals(tag)) {
                bubble.removeViewAt(i);
            }
        }
        LinearLayout row = new LinearLayout(ctx);
        row.setTag("rate_row");
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(makeThumb(ctx, "👍", "rate_good", true));
        row.addView(makeThumb(ctx, "👎", "rate_bad", false));
        row.setVisibility(qualityCallback == null ? View.GONE : View.VISIBLE);
        bubble.addView(row);   // ans Ende = unter der Meta-Zeile
    }

    /** ⋮ Overflow-Button an Bot-Nachrichten: meldet den ITEMS-Index an menuListener.
     *  RecyclerView-Position → items-Index über {@code visible} (Ansichts-Filter beachten).
     *  msgOverflow existiert nur im item_message_bot-Layout (User/System: null) – Bot-only
     *  per Layout sichergestellt, kein Visibility-Schalten nötig. Recycling-sicher: Listener
     *  wird bei jedem Bind neu gesetzt, {@code getBindingAdapterPosition()} liefert die
     *  aktuelle (nicht die gebundene) Position. */
    private void bindOverflow(MessageViewHolder h) {
        if (h.msgOverflow == null) return;
        h.msgOverflow.setOnClickListener(v -> {
            int vp = h.getBindingAdapterPosition();
            if (vp < 0 || vp >= visible.size()) return;   // aus dem Layout gefallen
            if (menuListener != null) menuListener.onMessageMenu(visible.get(vp));
        });
    }

    private void bindRetry(MessageViewHolder h, DisplayMessage message) {
        View retry = h.itemView.findViewById(R.id.retryErrorButton);
        if (retry == null) return;
        boolean canRetry = message.isError && message.retryPrompt != null && !message.retryPrompt.isEmpty();
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
        retry.setOnClickListener(canRetry && retryListener != null
                ? v -> retryListener.onRetry(message.retryPrompt) : null);
    }

    /** Ein Daumen: textSize 14, padding 8dp; Klick → onRate(currentProvider, good) + Toast. */
    private TextView makeThumb(Context ctx, String glyph, String tag, boolean good) {
        TextView tv = new TextView(ctx);
        tv.setTag(tag);
        tv.setText(glyph);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setPadding(dpPx(ctx, 8), dpPx(ctx, 8), dpPx(ctx, 8), dpPx(ctx, 8));
        tv.setOnClickListener(v -> {
            if (qualityCallback == null) return;
            String provider = currentProviderSupplier == null ? null : currentProviderSupplier.get();
            qualityCallback.onRate(provider, good);
            Toast.makeText(ctx, "Bewertet: " + (good ? "gut" : "schlecht"), Toast.LENGTH_SHORT).show();
        });
        return tv;
    }

    private View inflateCodeBlock(Context ctx, CodeBlockParser.Segment s) {
        View v = LayoutInflater.from(ctx).inflate(R.layout.item_code_block, null, false);
        TextView tvLang = v.findViewById(R.id.tvLang);
        TextView tvCode = v.findViewById(R.id.tvCode);
        TextView btnCopy = v.findViewById(R.id.btnCopy);
        TextView btnExpand = v.findViewById(R.id.btnExpand);
        TextView btnShare = v.findViewById(R.id.btnShare);
        String lang = s.lang == null || s.lang.isEmpty() ? "code" : s.lang.toLowerCase();
        tvLang.setText(lang);
        tvCode.setText(s.text);
        // Zeilen zaehlen rechts neben der Sprache
        int lines = s.text.isEmpty() ? 0 : s.text.split("\n", -1).length;
        tvLang.setText(lang + (lines > 0 ? "  ·  " + lines + " Zeilen" : ""));
        View.OnClickListener copyClick = (b) -> copy(ctx, s.text, "📋 Code kopiert (" + lang + ")");
        btnCopy.setOnClickListener(copyClick);
        btnCopy.setContentDescription("Code kopieren, " + lang);
        btnExpand.setOnClickListener(ignored -> {
            android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
            TextView fullCode = new TextView(ctx);
            fullCode.setText(s.text);
            fullCode.setTextIsSelectable(true);
            fullCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
            fullCode.setTypeface(Typeface.MONOSPACE);
            int padding = dpPx(ctx, 16);
            fullCode.setPadding(padding, padding, padding, padding);
            scroll.addView(fullCode);
            androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(ctx)
                    .setTitle(lang + (lines > 0 ? " · " + lines + " Zeilen" : ""))
                    .setView(scroll)
                    .setNeutralButton("Kopieren", (d, which) -> copyClick.onClick(btnCopy))
                    .setPositiveButton("Schließen", null)
                    .create();
            dialog.show();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
            }
        });
        btnExpand.setContentDescription("Code in Vollbild anzeigen, " + lang);
        btnShare.setOnClickListener(ignored -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, s.text);
            ctx.startActivity(Intent.createChooser(share, "Code teilen"));
        });
        btnShare.setContentDescription("Code teilen, " + lang);
        tvCode.setOnLongClickListener(x -> { copy(ctx, s.text, "📋 Code kopiert (" + lang + ")"); return true; });
        return v;
    }

    private void copy(Context ctx, String text, String toast) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("FullAiContr", text));
        Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show();
    }

    /** Wandelt das Ergebnis des MarkdownFormatter (reines Java, getestet) in einen Android-Span-Text. */
    static CharSequence formatMarkdown(String src) {
        MarkdownFormatter.Result r = MarkdownFormatter.format(src);
        if (!r.hasSpans()) return r.text;
        SpannableString span = new SpannableString(r.text);
        for (int[] range : r.bold) span.setSpan(new StyleSpan(Typeface.BOLD), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (int[] range : r.mono) span.setSpan(new TypefaceSpan("monospace"), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    // =====================================================================================
    // Tool-Karten (Agent-Modus, DESIGN.md §12)
    // =====================================================================================

    private void bindToolCard(ToolViewHolder h, DisplayMessage m, Context ctx) {
        h.tvToolName.setText("🛠 " + (m.toolName == null ? "?" : m.toolName));
        h.tvToolStatus.setText(m.toolStatus == 1 ? "✅" : m.toolStatus == 2 ? "❌" : "⏳");

        // Diff-Kurzform in der Kopfzeile ("+12 −3"), leer ohne Diff
        CharSequence stat = diffStat(m.toolDiff);
        h.tvToolDiffStat.setText(stat);
        h.tvToolDiffStat.setVisibility(stat.length() > 0 ? View.VISIBLE : View.GONE);

        // args-Zusammenfassung (klein, grau)
        h.tvToolArgsSummary.setText(m.toolArgsSummary == null ? "" : m.toolArgsSummary);
        h.tvToolArgsSummary.setVisibility(m.toolArgsSummary == null || m.toolArgsSummary.isEmpty()
                ? View.GONE : View.VISIBLE);

        // Detail: args + output, Cap 4000 Zeichen beim Setzen
        String detail = m.toolDetail == null ? "" : m.toolDetail;
        if (detail.length() > TOOL_DETAIL_CAP) detail = detail.substring(0, TOOL_DETAIL_CAP) + " …";
        final String fDetail = detail;   // final-Kopie für Long-Click-Lambda
        h.tvToolDetail.setText(detail);
        h.tvToolDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);

        // Diff-Block (dunkler Hintergrund, +/- Zeilen farbig), Cap 2000 Zeilen
        CharSequence diff = renderDiff(m.toolDiff);
        h.tvToolDiff.setText(diff);
        h.tvToolDiff.setVisibility(diff.length() > 0 ? View.VISIBLE : View.GONE);

        // Schriftgröße wirkt auch auf die Tool-Karten (Detail/Diff etwas kleiner)
        h.tvToolName.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
        h.tvToolStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
        h.tvToolArgsSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(9f, fontSizeSp - 3f));
        h.tvToolDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(9f, fontSizeSp - 3f));
        h.tvToolDiff.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(9f, fontSizeSp - 3f));

        applyToolExpanded(h, m);
        h.headerRow.setOnClickListener(v -> {
            m.toolExpanded = !m.toolExpanded;
            applyToolExpanded(h, m);
        });
        // Kopierbar: Long-Press kopiert Kopf + Detail + Diff
        h.headerRow.setOnLongClickListener(v -> {
            StringBuilder sb = new StringBuilder("🛠 ").append(m.toolName == null ? "?" : m.toolName);
            if (m.toolStatus == 2) sb.append(" (fehlgeschlagen)");
            if (m.toolArgsSummary != null && !m.toolArgsSummary.isEmpty()) sb.append("  [").append(m.toolArgsSummary).append(']');
            if (fDetail != null && !fDetail.isEmpty()) sb.append('\n').append(fDetail);
            if (m.toolDiff != null && !m.toolDiff.isEmpty()) sb.append("\n--- Diff ---\n").append(m.toolDiff);
            copy(ctx, sb.toString(), "📋 Tool-Karte kopiert");
            return true;
        });
    }

    /** 📋 Dashboard-Karte binden (Phase A6): Text setzen, eingeklappt maxLines=1
     *  (ellipsize=end aus dem Layout), aufgeklappt maxLines=8 – Klick auf die Karte toggelt
     *  den Adapter-weiten Zustand {@code dashboardExpanded} (kein Pro-Item-State, es gibt
     *  nur eine Karte). */
    private void bindDashboard(DashboardViewHolder h, DisplayMessage m, Context ctx) {
        h.tvDashboard.setText(m.text);
        h.tvDashboard.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        h.tvDashboard.setMaxLines(dashboardExpanded ? 8 : 1);
        h.itemView.setOnClickListener(v -> {
            dashboardExpanded = !dashboardExpanded;
            h.tvDashboard.setMaxLines(dashboardExpanded ? 8 : 1);
        });
    }

    private void applyToolExpanded(ToolViewHolder h, DisplayMessage m) {
        h.contentContainer.setVisibility(m.toolExpanded ? View.VISIBLE : View.GONE);
        // tvToolDetail: eingeklappt maxLines=0 (versteckt), ausgeklappt vollständig
        h.tvToolDetail.setMaxLines(m.toolExpanded ? Integer.MAX_VALUE : 0);
    }

    /** Diff-Kurzform "+X −Y" mit grünen/roten Spans; "" wenn kein Diff oder nur Kontextzeilen. */
    static CharSequence diffStat(String diff) {
        if (diff == null || diff.isEmpty()) return "";
        int add = 0, del = 0;
        for (String line : diff.split("\n")) {
            if (line.startsWith("+++")) continue;
            if (line.startsWith("+")) add++;
            else if (line.startsWith("---")) continue;
            else if (line.startsWith("-")) del++;
        }
        if (add == 0 && del == 0) return "";
        String a = "+" + add;
        String d = "−" + del;
        SpannableString sp = new SpannableString(a + " " + d);
        sp.setSpan(new ForegroundColorSpan(SyntaxHighlighter.COLOR_DIFF_ADD), 0, a.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sp.setSpan(new ForegroundColorSpan(SyntaxHighlighter.COLOR_DIFF_DEL), a.length() + 1, sp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    /** Diff als Spannable: "+"-Zeilen grün, "-"-Zeilen rot, "@@"-Zeilen grau fett; Cap 2000 Zeilen. */
    static CharSequence renderDiff(String diff) {
        if (diff == null || diff.isEmpty()) return "";
        String[] lines = diff.replace("\r", "").split("\n", -1);
        boolean truncated = lines.length > DIFF_LINE_CAP;
        int shown = truncated ? DIFF_LINE_CAP : lines.length;
        StringBuilder text = new StringBuilder();
        List<int[]> add = new ArrayList<>(), del = new ArrayList<>(), hunk = new ArrayList<>();
        for (int i = 0; i < shown; i++) {
            String line = lines[i];
            if (text.length() > 0) text.append('\n');
            int start = text.length();
            text.append(line);
            int end = text.length();
            if (line.startsWith("+++")) { hunk.add(new int[]{start, end}); continue; }   // Datei-Header
            if (line.startsWith("---")) { hunk.add(new int[]{start, end}); continue; }
            if (line.startsWith("+")) { add.add(new int[]{start, end}); continue; }
            if (line.startsWith("-")) { del.add(new int[]{start, end}); continue; }
            if (line.startsWith("@@")) hunk.add(new int[]{start, end});
        }
        if (truncated) {
            if (text.length() > 0) text.append('\n');
            int start = text.length();
            text.append("… (gekürzt)");
            hunk.add(new int[]{start, text.length()});
        }
        SpannableString sp = new SpannableString(text);
        for (int[] r : add) sp.setSpan(new ForegroundColorSpan(SyntaxHighlighter.COLOR_DIFF_ADD), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (int[] r : del) sp.setSpan(new ForegroundColorSpan(SyntaxHighlighter.COLOR_DIFF_DEL), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (int[] r : hunk) {
            sp.setSpan(new ForegroundColorSpan(SyntaxHighlighter.COLOR_DIFF_HUNK), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new StyleSpan(Typeface.BOLD), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sp;
    }

    @Override
    public int getItemCount() {
        return visible.size();
    }

    static class MessageViewHolder extends RecyclerView.ViewHolder {
        TextView tvText;
        TextView tvMeta;
        LinearLayout contentContainer;   // nur im Bot-Layout vorhanden
        TextView msgOverflow;            // ⋮ nur im Bot-Layout vorhanden (null bei user/system)
        MessageViewHolder(View itemView) {
            super(itemView);
            tvText = itemView.findViewById(R.id.tvText);
            tvMeta = itemView.findViewById(R.id.tvMeta);
            contentContainer = itemView.findViewById(R.id.contentContainer);
            msgOverflow = itemView.findViewById(R.id.msgOverflow);
        }
    }

    static class ToolViewHolder extends RecyclerView.ViewHolder {
        LinearLayout headerRow;
        LinearLayout contentContainer;
        TextView tvToolName, tvToolStatus, tvToolDiffStat, tvToolArgsSummary, tvToolDetail, tvToolDiff;
        ToolViewHolder(View itemView) {
            super(itemView);
            headerRow = itemView.findViewById(R.id.headerRow);
            contentContainer = itemView.findViewById(R.id.contentContainer);
            tvToolName = itemView.findViewById(R.id.tvToolName);
            tvToolStatus = itemView.findViewById(R.id.tvToolStatus);
            tvToolDiffStat = itemView.findViewById(R.id.tvToolDiffStat);
            tvToolArgsSummary = itemView.findViewById(R.id.tvToolArgsSummary);
            tvToolDetail = itemView.findViewById(R.id.tvToolDetail);
            tvToolDiff = itemView.findViewById(R.id.tvToolDiff);
        }
    }

    /** 📋 Dashboard-Karte (Phase A6): nur der Aggregat-Text. */
    static class DashboardViewHolder extends RecyclerView.ViewHolder {
        TextView tvDashboard;
        DashboardViewHolder(View itemView) {
            super(itemView);
            tvDashboard = itemView.findViewById(R.id.tvDashboard);
        }
    }
}
