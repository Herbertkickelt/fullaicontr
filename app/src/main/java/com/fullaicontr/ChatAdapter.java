package com.fullaicontr;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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

    public static class DisplayMessage {
        public int type;
        public String text;
        public String meta;
        public boolean isError;

        public DisplayMessage(int type, String text, String meta, boolean isError) {
            this.type = type; this.text = text; this.meta = meta; this.isError = isError;
        }
    }

    private final List<DisplayMessage> items = new ArrayList<>();
    private float fontSizeSp = 15f;   // Einstellung "Schriftgröße im Chat" (vorher gespeichert, aber nie angewendet)

    public void setFontSize(float sp) {
        if (sp <= 0) return;
        boolean changed = fontSizeSp != sp;
        fontSizeSp = sp;
        if (changed) notifyDataSetChanged();
    }

    public void add(DisplayMessage m) {
        items.add(m);
        notifyItemInserted(items.size() - 1);
    }

    public void removeLast() {
        if (!items.isEmpty()) {
            int idx = items.size() - 1;
            items.remove(idx);
            notifyItemRemoved(idx);
        }
    }

    public DisplayMessage last() {
        return items.isEmpty() ? null : items.get(items.size() - 1);
    }

    public void clear() {
        int n = items.size();
        items.clear();
        notifyItemRangeRemoved(0, n);
    }

    public int size() { return items.size(); }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layoutRes;
        if (viewType == TYPE_USER) layoutRes = R.layout.item_message_user;
        else if (viewType == TYPE_BOT) layoutRes = R.layout.item_message_bot;
        else layoutRes = R.layout.item_message_system;
        View v = LayoutInflater.from(parent.getContext()).inflate(layoutRes, parent, false);
        return new MessageViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        DisplayMessage m = items.get(position);
        MessageViewHolder h = (MessageViewHolder) holder;
        Context ctx = h.itemView.getContext();

        if (m.type == TYPE_BOT) {
            h.tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
            renderBotMessage(h, m, ctx);
        } else {
            h.tvText.setText(m.text);
            if (m.type == TYPE_USER) h.tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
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

    private View inflateCodeBlock(Context ctx, CodeBlockParser.Segment s) {
        View v = LayoutInflater.from(ctx).inflate(R.layout.item_code_block, null, false);
        TextView tvLang = v.findViewById(R.id.tvLang);
        TextView tvCode = v.findViewById(R.id.tvCode);
        TextView btnCopy = v.findViewById(R.id.btnCopy);
        String lang = s.lang == null || s.lang.isEmpty() ? "code" : s.lang.toLowerCase();
        tvLang.setText(lang);
        tvCode.setText(s.text);
        // Zeilen zaehlen rechts neben der Sprache
        int lines = s.text.isEmpty() ? 0 : s.text.split("\n", -1).length;
        tvLang.setText(lang + (lines > 0 ? "  ·  " + lines + " Zeilen" : ""));
        View.OnClickListener copyClick = (b) -> copy(ctx, s.text, "📋 Code kopiert (" + lang + ")");
        btnCopy.setOnClickListener(copyClick);
        tvCode.setOnLongClickListener(x -> { copy(ctx, s.text, "📋 Code kopiert (" + lang + ")"); return true; });
        return v;
    }

    private void copy(Context ctx, String text, String toast) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("GhostMax", text));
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

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class MessageViewHolder extends RecyclerView.ViewHolder {
        TextView tvText;
        TextView tvMeta;
        LinearLayout contentContainer;   // nur im Bot-Layout vorhanden
        MessageViewHolder(View itemView) {
            super(itemView);
            tvText = itemView.findViewById(R.id.tvText);
            tvMeta = itemView.findViewById(R.id.tvMeta);
            contentContainer = itemView.findViewById(R.id.contentContainer);
        }
    }
}
