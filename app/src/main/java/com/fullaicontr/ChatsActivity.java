package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import org.json.JSONArray;
import org.json.JSONException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Multi-Konversationen (Phase A2): Liste aller gespeicherten Chats (Toolbar + RecyclerView +
 * FAB für neuen Chat). Listenelemente werden dynamisch im Adapter gebaut (kein extra Layout).
 *
 * <p>Ergebnis-Vertrag mit MainActivity: Klick auf eine Session bzw. FAB aktiviert sie und
 * beendet die Activity mit {@link #EXTRA_SESSION_ID} im Ergebnis-Intent – MainActivity
 * schaltet darauf um und lädt die Historie der aktiven Session. Long-Press bietet
 * Umbenennen (EditText-Dialog) und Löschen (Confirm; bei der aktiven Session mit Hinweis,
 * dass MainActivity automatisch neu lädt).</p>
 *
 * <p>Persistenz: komplettes State-JSON über {@link Prefs#getChatSessions()}/
 * {@link Prefs#setChatSessions(String)}; die Logik liegt in {@link ChatSessions}.</p>
 */
public class ChatsActivity extends AppCompatActivity {

    /** Extra im Ergebnis-Intent: ID der gewählten/neu angelegten Session. */
    public static final String EXTRA_SESSION_ID = "com.fullaicontr.extra.SESSION_ID";

    private Prefs prefs;
    private ChatSessions sessions;
    private SessionAdapter adapter;
    private final List<ChatSessions.Session> items = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        sessions = new ChatSessions(prefs.getChatSessions());
        setContentView(R.layout.activity_chats);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());

        RecyclerView recycler = findViewById(R.id.chatsRecycler);
        recycler.setLayoutManager(new LinearLayoutManager(this));
        adapter = new SessionAdapter();
        recycler.setAdapter(adapter);

        findViewById(R.id.fabNewChat).setOnClickListener(v ->
                open(sessions.create(getString(R.string.chats_new_default_title))));

        reload();
    }

    // ---------- Aktionen ----------

    /** Aktualisiert das State-JSON in den Prefs. */
    private void persist() { prefs.setChatSessions(sessions.toJson()); }

    /** Aktiviert die Session, persistiert und liefert das Ergebnis an den Aufrufer zurück. */
    private void open(String id) {
        sessions.setActive(id);
        persist();
        Intent data = new Intent();
        data.putExtra(EXTRA_SESSION_ID, id);
        setResult(RESULT_OK, data);
        finish();
    }

    /** Liest die Session-Liste neu und aktualisiert Adapter + Leerzeile. */
    private void reload() {
        items.clear();
        items.addAll(sessions.list());
        if (adapter != null) adapter.notifyDataSetChanged();
        TextView empty = findViewById(R.id.chatsEmpty);
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Long-Press: Umbenennen oder Löschen. */
    private void showActions(final ChatSessions.Session s) {
        new AlertDialog.Builder(this)
                .setTitle(s.title)
                .setItems(new CharSequence[]{
                                getString(R.string.chats_action_rename),
                                getString(R.string.chats_action_delete)},
                        (d, which) -> {
                            if (which == 0) showRename(s); else confirmDelete(s);
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Umbenennen per EditText-Dialog (Vorbelegung mit dem aktuellen Titel). */
    private void showRename(final ChatSessions.Session s) {
        final EditText input = new EditText(this);
        input.setHint(R.string.chats_rename_hint);
        input.setText(s.title);
        input.setSelection(input.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = dp(20);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(R.string.chats_action_rename)
                .setView(wrap)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    sessions.rename(s.id, input.getText().toString());
                    persist();
                    reload();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Löschen mit Confirm; bei der aktiven Session mit Hinweis auf den Auto-Reload in MainActivity. */
    private void confirmDelete(final ChatSessions.Session s) {
        String msg = getString(R.string.chats_delete_confirm);
        if (s.id.equals(sessions.activeId())) {
            msg += "\n\n" + getString(R.string.chats_delete_active_hint);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.chats_action_delete)
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    sessions.delete(s.id);
                    persist();
                    reload();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---------- Listenzeile (dynamisch, kein extra Layout-File) ----------

    /** Untertitel: "DD.MM. · N Nachrichten" (updatedAt + historyJson-Länge). */
    private String subtitle(ChatSessions.Session s) {
        String date = "";
        try {
            long t = Long.parseLong(s.updatedAt);
            date = new SimpleDateFormat("dd.MM.", Locale.getDefault()).format(new Date(t));
        } catch (NumberFormatException ignored) {}
        int n = 0;
        try { n = new JSONArray(s.historyJson).length(); } catch (JSONException ignored) {}
        return (date.isEmpty() ? "" : date + " · ")
                + getString(R.string.chats_subtitle_messages, n);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /** Baut die Listenzeile: Titel (bold) über Untertitel, wählbar (Klick/Long-Press). */
    private LinearLayout buildItemView() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int h = dp(16), v = dp(12);
        row.setPadding(h, v, h, v);
        TypedValue bg = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, bg, true);
        if (bg.resourceId != 0) row.setBackgroundResource(bg.resourceId);

        TextView title = new TextView(this);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(null, Typeface.BOLD);
        title.setId(android.R.id.text1);
        row.addView(title);

        TextView sub = new TextView(this);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setId(android.R.id.text2);
        row.addView(sub);
        return row;
    }

    private class SessionViewHolder extends RecyclerView.ViewHolder {
        final TextView title, subtitle;
        SessionViewHolder(LinearLayout row) {
            super(row);
            title = row.findViewById(android.R.id.text1);
            subtitle = row.findViewById(android.R.id.text2);
        }
    }

    private class SessionAdapter extends RecyclerView.Adapter<SessionViewHolder> {
        @NonNull
        @Override
        public SessionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new SessionViewHolder(buildItemView());
        }

        @Override
        public void onBindViewHolder(@NonNull SessionViewHolder h, int position) {
            ChatSessions.Session s = items.get(position);
            h.title.setText(s.title);
            h.subtitle.setText(subtitle(s));
            h.itemView.setOnClickListener(v -> open(s.id));
            h.itemView.setOnLongClickListener(v -> { showActions(s); return true; });
        }

        @Override
        public int getItemCount() { return items.size(); }
    }
}
