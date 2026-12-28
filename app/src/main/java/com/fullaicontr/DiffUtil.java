package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/**
 * Unified Diff auf Zeilenbasis mit LCS (DESIGN.md §9): Kontext 3, "--- a/pfad / +++ b/pfad"-Header,
 * "@@ -a,b +c,d @@"-Hunks, Cap 2000 Zeilen (danach "… (gekürzt)"). Identische Texte -> "".
 * Reine Java-Logik, JVM-testbar.
 */
public class DiffUtil {

    private static final int CONTEXT = 3;
    private static final int MAX_DIFF_LINES = 2000;
    /** Obergrenze fuer die LCS-Matrix (Zellen), darueber: grober Ersatz-Hunk. */
    private static final long MAX_LCS_CELLS = 4_000_000L;

    /** true, wenn der Text wie ein Unified Diff aussieht (fuers Rendering). */
    public static boolean isDiff(String s) {
        if (s == null) return false;
        return s.startsWith("--- a/") || s.contains("\n@@ ") || s.startsWith("@@ ");
    }

    public static String unifiedDiff(String oldText, String newText, String path) {
        if (oldText == null) oldText = "";
        if (newText == null) newText = "";
        if (oldText.equals(newText)) return "";
        String[] a = linesOf(oldText);
        String[] b = linesOf(newText);

        List<String> out = new ArrayList<>();
        out.add("--- a/" + path);
        out.add("+++ b/" + path);

        // Gemeinsame Praefix-/Suffix-Strecken abtrennen -> LCS nur ueber den veraenderten Mittelteil
        int pre = 0;
        while (pre < a.length && pre < b.length && a[pre].equals(b[pre])) pre++;
        int suf = 0;
        while (suf < a.length - pre && suf < b.length - pre
                && a[a.length - 1 - suf].equals(b[b.length - 1 - suf])) suf++;
        int an = a.length - pre - suf;
        int bn = b.length - pre - suf;

        List<Integer> mid = new ArrayList<>();   // 0 = gleich, 1 = geloescht, 2 = eingefuegt
        if (an == 0) {
            for (int i = 0; i < bn; i++) mid.add(2);
        } else if (bn == 0) {
            for (int i = 0; i < an; i++) mid.add(1);
        } else if ((long) an * bn > MAX_LCS_CELLS) {
            for (int i = 0; i < an; i++) mid.add(1);
            for (int i = 0; i < bn; i++) mid.add(2);
        } else {
            int[][] dp = new int[an + 1][bn + 1];
            for (int i = an - 1; i >= 0; i--) {
                for (int j = bn - 1; j >= 0; j--) {
                    dp[i][j] = a[pre + i].equals(b[pre + j])
                            ? dp[i + 1][j + 1] + 1
                            : Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
            int i = 0, j = 0;
            while (i < an && j < bn) {
                if (a[pre + i].equals(b[pre + j])) { mid.add(0); i++; j++; }
                else if (dp[i + 1][j] >= dp[i][j + 1]) { mid.add(1); i++; }
                else { mid.add(2); j++; }
            }
            while (i < an) { mid.add(1); i++; }
            while (j < bn) { mid.add(2); j++; }
        }

        // Entry-Liste ueber die GESAMTEN Dateien: tag 0 = '=' (alt+neu), 1 = '-' (nur alt), 2 = '+' (nur neu)
        List<Integer> tags = new ArrayList<>();
        List<String> text = new ArrayList<>();
        for (int k = 0; k < pre; k++) { tags.add(0); text.add(a[k]); }
        int ai = pre, bi = pre;
        for (int op : mid) {
            if (op == 0) { tags.add(0); text.add(a[ai]); ai++; bi++; }
            else if (op == 1) { tags.add(1); text.add(a[ai]); ai++; }
            else { tags.add(2); text.add(b[bi]); bi++; }
        }
        for (int k = a.length - suf; k < a.length; k++) { tags.add(0); text.add(a[k]); }

        // Hunks: geaenderte Positionen sammeln, mit Kontext 3 umschliessen, benachbarte zusammenziehen
        int n = tags.size();
        List<int[]> ranges = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            if (tags.get(k) == 0) continue;
            int s = Math.max(0, k - CONTEXT);
            int e = Math.min(n - 1, k + CONTEXT);
            if (!ranges.isEmpty() && s <= ranges.get(ranges.size() - 1)[1] + CONTEXT) {
                int[] last = ranges.get(ranges.size() - 1);
                last[1] = Math.max(last[1], e);
            } else {
                ranges.add(new int[]{s, e});
            }
        }

        for (int[] r : ranges) {
            int aBefore = 0, bBefore = 0, aLen = 0, bLen = 0;
            for (int k = 0; k < r[0]; k++) {
                int t = tags.get(k);
                if (t == 0 || t == 1) aBefore++;
                if (t == 0 || t == 2) bBefore++;
            }
            List<String> body = new ArrayList<>();
            for (int k = r[0]; k <= r[1]; k++) {
                int t = tags.get(k);
                String line = text.get(k);
                if (t == 0) { aLen++; bLen++; body.add(' ' + line); }
                else if (t == 1) { aLen++; body.add('-' + line); }
                else { bLen++; body.add('+' + line); }
            }
            out.add("@@ -" + rangeStr(aBefore + (aLen > 0 ? 1 : 0), aLen)
                    + " +" + rangeStr(bBefore + (bLen > 0 ? 1 : 0), bLen) + " @@");
            out.addAll(body);
        }

        if (out.size() > MAX_DIFF_LINES) {
            out = new ArrayList<>(out.subList(0, MAX_DIFF_LINES));
            out.add("… (gekürzt)");
        }
        return String.join("\n", out);
    }

    /** GNU-Konvention: len==1 -> nur Start, len==0 -> "start,0" (start = Zeile davor), sonst "start,len". */
    private static String rangeStr(int start, int len) {
        if (len == 1) return String.valueOf(start);
        return start + "," + len;
    }

    /** Text -> Zeilen; "\r\n" wird zu "\n", ein abschliessender Zeilenumbruch erzeugt keine Extra-Zeile. */
    public static String[] linesOf(String s) {
        if (s == null || s.isEmpty()) return new String[0];
        String t = s.replace("\r\n", "\n");
        String[] arr = t.split("\n", -1);
        int len = arr.length;
        if (t.endsWith("\n")) len--;
        String[] out = new String[len];
        System.arraycopy(arr, 0, out, 0, len);
        return out;
    }
}
