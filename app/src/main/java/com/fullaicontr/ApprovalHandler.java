package com.fullaicontr;

/**
 * Approval-Gate (Cline-Stil): Schreib-Operationen des Agents (write_file, edit_file,
 * delete_file und task – Subagenten können ebenfalls schreiben) können vor der Ausführung
 * vom Nutzer bestätigt werden müssen. Die Verdrahtung liegt bei der UI (MainActivity):
 * prefs.isAgentAutoApprove() == false → Handler registrieren, sonst null (= Auto-Approve).
 * ToolRegistry fragt den Handler über das statische Feld APPROVAL vor jeder Ausführung ab.
 */
public interface ApprovalHandler {
    /** true = erlaubt, false = abgelehnt. Implementierung blockiert ggf. (UI-Dialog). */
    boolean approve(String toolName, String summary);
}
