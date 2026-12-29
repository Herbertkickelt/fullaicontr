package com.fullaicontr.tools;

import java.util.Collections;
import java.util.Map;

/**
 * Ein Nutzer-definiertes Custom-Tool aus {@code <Arbeits-Root>/.fullaicontr/tools.json}
 * (siehe {@link CustomToolLoader}). Immutable Wert-Klasse im ChatMessage/ToolResult-Stil
 * (public final Felder, keine Getter-Boilerplate).
 *
 * <p><b>Sicherheit:</b> Custom-Tools laufen über {@link RunTools} (run_command) und sind damit
 * standard-gated (Approval-Gate in ToolRegistry, pauschal unabhängig von {@link #gated}) und
 * unterliegen der Blocklist (destruktive Befehle) sowie dem Shell-Nesting-Verbot. Es findet
 * KEIN Shell-Quoting statt – Argument-Werte werden direkt in den Befehl-String substituiert,
 * daher nur für kontrollierte Umgebungen gedacht.</p>
 */
public class CustomTool {

    /** Tool-Name für das Modell (muss gültig sein: {@code [a-z0-9_]{1,32}}, siehe {@link #isValidName}). */
    public final String name;
    /** Menschenlesbare Beschreibung, geht in das Tool-Schema an das Modell. */
    public final String description;
    /** Befehls-Vorlage mit {@code {param}}-Platzhaltern, z. B. {@code "wc -l {path}"}. */
    public final String command;
    /** Parameter-Name → Typ-Bezeichnung (z. B. {@code {"path":"string"}}); alle Parameter sind Pflicht. */
    public final Map<String, String> params;
    /** Wunsch des Nutzers (aus tools.json); die Ausführung ist TROTZDEM pauschal gated. */
    public final boolean gated;

    public CustomTool(String name, String description, String command, Map<String, String> params, boolean gated) {
        this.name = name == null ? "" : name;
        this.description = description == null ? "" : description;
        this.command = command == null ? "" : command;
        this.params = params == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(params);
        this.gated = gated;
    }

    /** Gültiger Tool-Name: Kleinbuchstaben, Ziffern, Unterstrich, 1–32 Zeichen. */
    public static boolean isValidName(String name) {
        return name != null && name.matches("[a-z0-9_]{1,32}");
    }
}
