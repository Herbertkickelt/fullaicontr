package com.fullaicontr;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class ApiClient {
    // FIX: nicht mehr final, damit Geheim-Modus einen Proxy nachtraeglich einbauen kann
    private static OkHttpClient CLIENT;          // mit Proxy (falls gesetzt)
    private static OkHttpClient DIRECT_CLIENT;   // immer ohne Proxy (fuer localhost)
    private static Proxy currentProxy = null;

    private static OkHttpClient.Builder baseBuilder() {
        return new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS);
    }

    private static void rebuildClient() {
        DIRECT_CLIENT = baseBuilder().build();
        OkHttpClient.Builder builder = baseBuilder();
        if (currentProxy != null) builder.proxy(currentProxy);
        CLIENT = builder.build();
    }
    static { rebuildClient(); }

    public static void setProxy(Proxy proxy) { currentProxy = proxy; rebuildClient(); }
    public static void disableProxy() { currentProxy = null; rebuildClient(); }

    /** Läuft der lokale llama.cpp-Server? (für Route-Skip im Runner) */
    public static boolean isLocalLlmUp() {
        return isPortOpen("127.0.0.1", 8080, 400)
                || isPortOpen("127.0.0.1", 11434, 400)
                || isPortOpen("127.0.0.1", 1234, 400);
    }

    public static boolean isLocalRuntimeUp(String provider, Prefs prefs) {
        if (provider == null) return false;
        String url = prefs == null ? "" : prefs.getProviderUrl(provider);
        if (url == null || url.isEmpty()) {
            ProviderInfo builtin = BUILTIN.get(provider);
            url = builtin == null ? "" : builtin.baseUrl;
        }
        if (url == null || url.isEmpty()) return false;
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            if (host == null) return false;
            int port = uri.getPort();
            if (port < 0) port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
            return isPortOpen(host, port, 400);
        } catch (Exception e) {
            return false;
        }
    }

    // ===================== Automatischer IP-Wechsel (IpRotator) =====================
    // Sinnvoll bei keyless/IP-limitierten Providern: anonymes HF-Space (ZeroGPU-Kontingent pro IP),
    // Pollinations-Rate-Limit (429), allgemeine Quota-Meldungen. Key-Provider haben Account-Limits
    // – dort bringt ein IP-Wechsel nichts und wird deshalb nicht ausgelöst.

    /** Aktueller Pfad in IpRotator-Notation ("direct" | "http@host:port" | "socks5@host:port"). */
    static String currentProxyPath() {
        Proxy p = currentProxy;
        if (p == null || !(p.address() instanceof InetSocketAddress)) return IpRotator.DIRECT;
        InetSocketAddress a = (InetSocketAddress) p.address();
        String type = p.type() == Proxy.Type.SOCKS ? "socks5" : "http";
        return type + "@" + a.getHostString() + ":" + a.getPort();
    }

    private static void applyProxyPath(String path) {
        String[] parts = IpRotator.parsePath(path);
        if (parts == null) { disableProxy(); return; }
        Proxy.Type t = "socks5".equals(parts[0]) ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
        setProxy(new Proxy(t, new InetSocketAddress(parts[1], Integer.parseInt(parts[2]))));
    }

    /** Rotiert auf den nächsten IP-Pfad (direct ↔ Tor ↔ eigene Proxys). Liefert Beschreibung des
     *  neuen Pfads oder null (kein alternativer Pfad verfügbar). Wird bei Quota-Signalen gerufen. */
    public static String rotateIp(Prefs prefs) {
        List<String> cands = IpRotator.candidatePaths(false, prefs.getRotateProxies(),
                (h, port, timeout) -> isPortOpen(h, port, timeout));
        String next = IpRotator.nextPath(currentProxyPath(), cands);
        if (next == null) return null;
        applyProxyPath(next);
        return IpRotator.describe(next);
    }
    public static String getProxyInfo() { return currentProxy == null ? null : currentProxy.address().toString(); }

    // FIX #11: OkHttp-Blocking-Calls ignorieren Thread.interrupt(). Wir merken uns den
    // aktuell laufenden Call, damit die UI ihn mit cancel() wirklich abbrechen kann.
    private static final java.util.concurrent.atomic.AtomicReference<okhttp3.Call> ACTIVE_CALL =
            new java.util.concurrent.atomic.AtomicReference<>();
    public static void cancelActiveCall() {
        okhttp3.Call c = ACTIVE_CALL.getAndSet(null);
        if (c != null) c.cancel();
    }
    private static Response execute(okhttp3.Call call) throws IOException {
        ACTIVE_CALL.set(call);
        try { return call.execute(); }
        finally { ACTIVE_CALL.compareAndSet(call, null); }
    }

    // =====================================================================================
    // Antwort-Streaming (Chat): Wenn TEXT_CHUNK gesetzt ist (und der Prefs-Schalter
    // "chat_streaming" an), streamt der openai-kompatible Chat-Pfad (callOpenAICompatible)
    // mit "stream": true und meldet jeden NEUEN Delta-Textabschnitt (Append-Semantik)
    // an den Consumer. null = kein Streaming, blockierend wie bisher (alle bestehenden
    // Tests laufen unverändert). Nur der openai-Chat-Pfad streamt – anthropic/gemini/
    // uai/gradio/local und der Agent-Modus nicht.
    // =====================================================================================
    public static volatile java.util.function.Consumer<String> TEXT_CHUNK;

    // =====================================================================================
    // Subagenten-Streaming: Deltas der Agent-Antworten im Subagenten-Kontext (null = aus).
    // Priorität: TEXT_CHUNK gewinnt – readAgentSse/activeSink() liefert pro Delta den AKTIVEN
    // Sink (nicht beide). Abbruch im Stream nur, wenn BEIDE null sind (Stop-Pfad).
    // =====================================================================================
    public static volatile java.util.function.Consumer<String> SUB_TEXT_CHUNK;

    /** Aktiver Streaming-Sink mit Priorität: TEXT_CHUNK vor SUB_TEXT_CHUNK (null = keiner aktiv). */
    static java.util.function.Consumer<String> activeSink() {
        return TEXT_CHUNK != null ? TEXT_CHUNK : SUB_TEXT_CHUNK;
    }

    // =====================================================================================
    // 🖼 Bild-Eingabe (Vision): MainActivity legt hier die Base64-Data des angehängten Bilds
    // ab (null = kein Bild), VOR dem Aufruf der Chat-Methode, und löscht sie im finally.
    // Minimal-invasiv ohne Signatur-Änderung der callWithFallback-Kette; Thread-sicher
    // genug, da nur eine Anfrage gleichzeitig läuft (isProcessing-Guard in MainActivity).
    // Verwendet von callOpenAICompatible (content-Array + image_url) und callGemini
    // (inline_data-Part). Agent-Modus/Bild ist P2.
    // =====================================================================================
    public static volatile String PENDING_IMAGE_BASE64;

    /** 🖼 FIX (Review): MIME-Typ des Bild-Anhangs (MainActivity setzt ihn vor dem Aufruf;
     *  null/leer = image/jpeg wie bisher). Volatile: UI-Thread setzt, Netz-Thread liest. */
    public static volatile String PENDING_IMAGE_MIME;

    /** Aktiver Bild-MIME mit Default image/jpeg (wenn nichts/leer gesetzt). */
    static String imageMime() {
        String m = PENDING_IMAGE_MIME;
        return (m == null || m.isEmpty()) ? "image/jpeg" : m;
    }

    // FIX: Anfragen an localhost/127.0.0.1 gehen NIEMALS durch den Proxy.
    // Sonst scheitert z.B. LocalLLM (llama.cpp auf dem Geraet) sobald der
    // Geheim-Modus mit Tor aktiv ist: "failed to connect to /127.0.0.1:9050".
    private static OkHttpClient clientFor(String url) {
        if (currentProxy == null) return CLIENT;
        try {
            String host = java.net.URI.create(url).getHost();
            if (host == null) return CLIENT;
            if (host.equals("127.0.0.1") || host.equals("localhost")
                    || host.equals("::1") || host.equals("[::1]") || host.equals("0.0.0.0")) {
                return DIRECT_CLIENT;
            }
        } catch (Exception ignored) { }
        return CLIENT;
    }

    // =====================================================================================
    // PROVIDER-REGISTER - einzige Quelle der Wahrheit fuer URL/Modell/Key (FIX #14:
    // vorher doppelt in BUILTIN + getDefaultUrl/getDefaultModel in MainActivity).
    //
    // Alle Basis-URLs am 2026-12-28 live geprueft (401/403/402 = Endpunkt existiert, Key noetig;
    // siehe scripts/verify_catalog.py). Modell-IDs stammen - wo ohne Key moeglich - aus den
    // Live-/models-Listen (NVIDIA, SambaNova, Venice, Glama, Chutes, Featherless, DeepInfra,
    // ElectronHub, NagaAI, Inference.net, Synthetic). Der Rest ist mit Standard-IDs belegt.
    // =====================================================================================
    /** Provider-Name und Host des anonymen HF-Space (Gemma 4 31B unzensiert) - identisch zum reg()-Eintrag unten. */
    public static final String HF_GEMMA = "Gemma 4 Unzensiert (HF Space)";
    public static final String HF_GEMMA_HOST = "https://mxderncultxre-gemma4-31b-uncensored-assistant.hf.space";

    private static final Map<String,ProviderInfo> BUILTIN = new LinkedHashMap<>();
    private static void reg(String name, String url, String model, String type, boolean needsKey,
                            String keyHint, String keyUrl, String freeInfo) {
        BUILTIN.put(name, new ProviderInfo(name, url, model, type, needsKey, keyHint, keyUrl, freeInfo));
    }
    /** OpenAI-kompatibler Provider mit Key-Pflicht. */
    private static void reg(String name, String url, String model, String keyUrl, String freeInfo) {
        reg(name, url, model, "openai", true, "API-Key", keyUrl, freeInfo);
    }
    static {
        // ---------- lokal / ohne Key ----------
        reg("LocalLLM", "http://127.0.0.1:8080/completion", "", "local", false, "", "", "Lokal auf dem Geraet (llama.cpp), gratis");
        reg("Ollama", "http://127.0.0.1:11434/v1/chat/completions", "", "openai", false,
                "", "", "Lokale Ollama-Runtime auf dem Geraet oder via LAN-Client, gratis");
        reg("LM Studio", "http://127.0.0.1:1234/v1/chat/completions", "", "openai", false,
                "", "", "Lokale LM-Studio-Runtime, OpenAI-kompatibel, gratis");
        reg("Pollinations", "https://text.pollinations.ai/openai/chat/completions", "openai-fast", "openai", false,
                "", "", "Gratis OHNE Key: 1 Antwort / 45 s (Nemotron 3.5 Lightning)");

        // ---------- HF Space (Gradio-Protokoll, ANONYM): Gemma 4 31B unzensiert auf ZeroGPU ----------
        // Live geprueft 2026-12-28: komplett ohne Key/Registrierung, 26 s pro Antwort, System-Prompt frei.
        // Anonymes GPU-Kontingent: 180 s/Tag pro IP (~6-8 Antworten), danach 24 h Pause. Optionaler HF-Token
        // (gratis) erhoeht das Kontingent und wird als Bearer geschickt - der Provider bleibt keyless.
        reg("Gemma 4 Unzensiert (HF Space)", "https://mxderncultxre-gemma4-31b-uncensored-assistant.hf.space", "gemma-4-31b-uncensored", "gradio", false,
                "HF-Token (optional, mehr GPU-Kontingent)", "https://huggingface.co/settings/tokens",
                "Gratis & ANONYM (ohne Key): Gemma 4 31B unzensiert, ~180 s GPU/Tag/IP = ca. 6-8 Antworten");

        // ---------- OpenAI-kompatibel, dauerhaft kostenlos ----------
        reg("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "meta-llama/llama-3.3-70b-instruct:free",
                "https://openrouter.ai/keys", "Gratis-Modelle (:free), sonst Pay-as-you-go");
        reg("Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile",
                "https://console.groq.com/keys", "Gratis-Tier (ca. 30 Anfragen/min)");
        reg("GitHub Models", "https://models.github.ai/inference/chat/completions", "openai/gpt-4o-mini",
                "https://github.com/settings/tokens", "Gratis mit GitHub-Token (rate-limitiert)");
        reg("NVIDIA NIM", "https://integrate.api.nvidia.com/v1/chat/completions", "nvidia/nemotron-3.5-lightning-30b-a3b",
                "https://build.nvidia.com", "Gratis (40 Anfragen/min), Nemotron/GLM/Qwen");
        reg("HuggingFace", "https://router.huggingface.co/v1/chat/completions", "openai/gpt-oss-20b",
                "https://huggingface.co/settings/tokens", "Gratis (rate-limitiert)");
        reg("SambaNova", "https://api.sambanova.ai/v1/chat/completions", "gpt-oss-120b",
                "https://cloud.sambanova.ai/apis", "Gratis-Tier (GLM-5.3, gpt-oss, Gemma 4)");
                reg("Z.ai", "https://api.z.ai/api/paas/v4/chat/completions", "glm-4.5-flash",
                "https://z.ai/manage-apikey/apikey-list", "GLM-4.5-Flash ist gratis");
        reg("Z.ai Coding", "https://api.z.ai/api/coding/paas/v4/chat/completions", "glm-4.6",
                "https://z.ai/manage-apikey/apikey-list", "GLM Coding Plan Key (coding/paas/v4 Endpoint)");
        reg("DashScope", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions", "qwen-plus",
                "https://dashscope.console.aliyun.com/apiKey", "Alibaba Qwen: 1 Mio. Gratis-Token");
        reg("ModelScope", "https://api-inference.modelscope.cn/v1/chat/completions", "Qwen/Qwen3-235B-A22B",
                "https://modelscope.cn/my/myaccesstoken", "2000 Gratis-Anfragen/Tag");
        reg("SiliconFlow", "https://api.siliconflow.cn/v1/chat/completions", "Qwen/Qwen2.5-7B-Instruct",
                "https://cloud.siliconflow.cn/account/ak", "Gratis-Kleinmodelle + 14 CNY Startguthaben");
        reg("Chutes", "https://llm.chutes.ai/v1/chat/completions", "deepseek-ai/DeepSeek-V4.1-Flash",
                "https://llm.chutes.ai", "Gratis-Tagesbudget (DeepSeek/GLM/Qwen/Kimi)");
        reg("Glama", "https://glama.ai/api/gateway/openai/v1/chat/completions", "openrouter/free",
                "https://glama.ai/settings", "Gratis-Modelle ($0): openrouter/free + ling-3.1-flash");
        reg("Synthetic", "https://api.synthetic.new/v1/chat/completions", "hf:openai/gpt-oss-120b",
                "https://synthetic.new", "Gratis-Startguthaben");
        reg("Inference.net", "https://api.inference.net/v1/chat/completions", "glm-5.3-flash",
                "https://inference.net", "Gratis-Tier (GLM/DeepSeek/Gemini)");
        reg("Venice AI", "https://api.venice.ai/api/v1/chat/completions", "venice-uncensored-1-2",
                "https://venice.ai/settings/api", "Gratis-Tier (Diem), unzensierte Modelle");
        reg("Featherless", "https://api.featherless.ai/v1/chat/completions", "OpenUncensored/Muse-Glimmer-1.5-30B-Uncensored",
                "https://featherless.ai/dashboard/api-keys", "7 Tage gratis, unzensierte Finetunes");
        reg("ElectronHub", "https://api.electronhub.ai/v1/chat/completions", "llama-3.1-8b-lexi-uncensored-v2",
                "https://electronhub.ai", "Gratis-Tier (Discord-Login), unzensierte Modelle");
        reg("NagaAI", "https://api.naga.ac/v1/chat/completions", "thedrummer/cydonia-24b-v4.1",
                "https://naga.ac", "Gratis-Tier (Discord-Login), unzensierte Modelle");

        // ---------- OpenAI-kompatibel, Startguthaben / Bezahlt ----------
        reg("DeepSeek API", "https://api.deepseek.com/v1/chat/completions", "deepseek-chat",
                "https://platform.deepseek.com/api_keys", "Sehr guenstig, kein Gratis-Tier");
        reg("Cerebras", "https://api.cerebras.ai/v1/chat/completions", "llama3.1-8b",
                "https://cloud.cerebras.ai/account/api-keys", "Gratis-Tier, extrem schnell");
        reg("Mistral", "https://api.mistral.ai/v1/chat/completions", "mistral-small-3.2-24b-instruct",
                "https://console.mistral.ai/api-keys/", "Gratis-Tier (La Plateforme, 1 Anfrage/s)");
        reg("Cohere", "https://api.cohere.ai/compatibility/v1/chat/completions", "command-r7b-12-2024",
                "https://dashboard.cohere.com/api-keys", "Trial-Keys: 1000 Anfragen/min gratis");
        reg("Perplexity", "https://api.perplexity.ai/chat/completions", "sonar",
                "https://www.perplexity.ai/settings/api", "Mit Websuche, kein Gratis-Tier");
        reg("Together", "https://api.together.xyz/v1/chat/completions", "meta-llama/Llama-3.3-70B-Instruct-Turbo",
                "https://api.together.xyz/settings/api-keys", "$1 Startguthaben");
        reg("Fireworks", "https://api.fireworks.ai/inference/v1/chat/completions", "accounts/fireworks/models/llama-v3p3-70b-instruct",
                "https://fireworks.ai/account/api-keys", "$1 Startguthaben");
        reg("DeepInfra", "https://api.deepinfra.com/v1/openai/chat/completions", "deepseek-ai/DeepSeek-V4.1-Flash",
                "https://deepinfra.com/dash/api_keys", "$1 Startguthaben, sehr guenstig");
        reg("NEBIUS", "https://api.studio.nebius.com/v1/chat/completions", "deepseek-ai/DeepSeek-V4.1-Flash",
                "https://studio.nebius.ai/settings/api-keys", "$1 Startguthaben");
        reg("Moonshot", "https://api.moonshot.ai/v1/chat/completions", "kimi-k2-0711-preview",
                "https://platform.moonshot.ai/api-keys", "$5 Startguthaben (Kimi)");
        reg("Infermatic", "https://api.infermatic.ai/v1/chat/completions", "thedrummer/cydonia-24b-v4.1",
                "https://infermatic.ai/dashboard/api-keys", "$5 Startguthaben, unzensierte Modelle");
        reg("NanoGPT", "https://nano-gpt.com/api/v1/chat/completions", "chatgpt-4o-latest",
                "https://nano-gpt.com/settings/api-keys", "$1 Startguthaben, anonym moeglich");
        reg("Scaleway", "https://api.scaleway.ai/v1/chat/completions", "llama-3.3-70b-instruct",
                "https://console.scaleway.com/project/credentials", "Generative-APIs im Beta gratis");
        reg("NoFilter", "https://chat.nofilter.ai/api/v1/chat/completions", "standard",
                "https://nofilter.ai/uncensored-llms/#pricing", "KEIN Gratis-Tier, KEIN anonymer Zugang (401 ohne Key): Business-Zugang ab $79/Monat. Unzensiert ohne Key: '" + HF_GEMMA + "' oder Uncensored.ai (3/Tag gratis)");

        // ---------- andere Protokolle ----------
        reg("Gemini", "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", "gemini-2.5-flash",
                "gemini", true, "API-Key", "https://aistudio.google.com/apikey", "Google AI Studio: Gratis-Tier");
        reg("Google", "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", "gemini-2.5-flash",
                "gemini", true, "API-Key", "https://aistudio.google.com/apikey", "Google AI Studio: Gratis-Tier");
        reg("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o",
                "https://platform.openai.com/api-keys", "Kein Gratis-Tier");
        reg("Anthropic", "https://api.anthropic.com/v1/messages", "claude-3-5-sonnet-20241022",
                "anthropic", true, "API-Key", "https://console.anthropic.com/settings/keys", "Kein Gratis-Tier");

        // ---------- uncensored.ai (eigenes Protokoll, Login mit Email+Passwort, 3 Antworten/Tag gratis) ----------
        reg("Uncensored.ai", "https://xpasfhcxsldtjymqemey.supabase.co", "default", "uai", true,
                "email:passwort", "https://uncensored.ai", "Gratis-Account: 3 Antworten/Tag (Pro 9,99 $/Monat)");
    }
    public static final String[] ALL_PROVIDERS = BUILTIN.keySet().toArray(new String[0]);

    public static ProviderInfo getBuiltin(String name) { return BUILTIN.get(name); }
    /** Namen aller eingebauten Provider in Register-Reihenfolge. */
    public static List<String> getBuiltinNames() { return new ArrayList<>(BUILTIN.keySet()); }
    public static String getDefaultUrl(String name) { ProviderInfo b = BUILTIN.get(name); return b == null ? "" : b.baseUrl; }
    public static String getDefaultModel(String name) { ProviderInfo b = BUILTIN.get(name); return b == null ? "" : b.model; }

    /** Braucht dieser Provider (built-in oder custom) einen Key? */
    public static boolean needsKey(String name, Prefs prefs) {
        ProviderInfo b = BUILTIN.get(name);
        if (b != null) return b.needsKey;
        for (CustomProvider cp : prefs.getCustomProviders()) if (cp.name.equals(name)) return customNeedsKey(cp);
        return true;
    }

    /** Custom-Provider ohne Key-Pflicht: lokal, Gradio-Space (anonym) und Pollinations. */
    private static boolean customNeedsKey(CustomProvider cp) {
        String type = cp.type == null ? "openai" : cp.type;
        return !"local".equals(type) && !"gradio".equals(type) && !(cp.baseUrl != null && cp.baseUrl.contains("text.pollinations.ai"));
    }

    public static class Result {
        public String text; public String actualProvider; public boolean isError;
        public boolean isImage; public byte[] imageBytes; public long latency;
        /** Hinweis an die UI, z.B. "Kein Key fuer X - geantwortet hat Y (anonym)". */
        public String note;
        Result(String text, String actualProvider, boolean isError) {
            this.text=text; this.actualProvider=actualProvider; this.isError=isError; latency=0; isImage=false;
        }
    }

    public static List<String> getAllProviderNames(Prefs prefs) {
        List<String> names = new ArrayList<>(Arrays.asList(ALL_PROVIDERS));
        for (CustomProvider cp : prefs.getCustomProviders()) if (!names.contains(cp.name)) names.add(cp.name);
        return names;
    }

    /** Key fuer einen Provider:Prefs-Override, sonst der im Custom-Provider gespeicherte Key. */
    static String keyFor(String provider, Prefs prefs) {
        String key = prefs.getApiKey(provider);
        if (!key.isEmpty()) return key;
        for (CustomProvider cp : prefs.getCustomProviders()) if (cp.name.equals(provider)) return cp.apiKey == null ? "" : cp.apiKey;
        return "";
    }

    /**
     * ProviderInfo fuer den aktuell im Modell-Spinner gewaehlten Katalog-Eintrag.
     * Rangfolge URL/Modell: 1. expliziter User-Override aus den Einstellungen, 2. Katalog-Eintrag,
     * 3. Provider-Default. Dadurch funktionieren mehrere Modelle desselben Providers (z.B. 20
     * OpenRouter-Modelle) - vorher wurde nur das erste gewaehlte Modell pro Provider gespeichert.
     */
    static ProviderInfo infoForEntry(ModelCatalog.ModelEntry entry, Prefs prefs) {
        ProviderInfo builtin = BUILTIN.get(entry.provider);
        String type = builtin != null ? builtin.type : customType(entry.provider, prefs);
        String url = prefs.getProviderUrl(entry.provider);
        if (url.isEmpty()) url = entry.apiBase != null && !entry.apiBase.isEmpty() ? entry.apiBase : (builtin != null ? builtin.baseUrl : "");
        String model = prefs.getProviderModel(entry.provider);
        if (model.isEmpty()) model = entry.modelId != null && !entry.modelId.isEmpty() ? entry.modelId : (builtin != null ? builtin.model : "");
        boolean needsKey = builtin != null ? builtin.needsKey : entry.needsKey;
        String keyHint = builtin != null ? builtin.keyHint : "API-Key";
        String keyUrl = builtin != null ? builtin.keyUrl : "";
        String freeInfo = builtin != null ? builtin.freeInfo : (entry.description == null ? "" : entry.description);
        return new ProviderInfo(entry.provider, normalizeUrl(url, type), model, type, needsKey, keyHint, keyUrl, freeInfo);
    }

    private static String customType(String name, Prefs prefs) {
        for (CustomProvider cp : prefs.getCustomProviders()) if (cp.name.equals(name)) return cp.type == null ? "openai" : cp.type;
        return "openai";
    }

    static ProviderInfo getProviderInfo(String name, Prefs prefs) {
        String url = prefs.getProviderUrl(name);
        String model = prefs.getProviderModel(name);
        ProviderInfo builtin = BUILTIN.get(name);
        if (builtin != null) {
            if (url.isEmpty()) url = builtin.baseUrl;
            if (model.isEmpty()) model = builtin.model;
            return new ProviderInfo(name, normalizeUrl(url, builtin.type), model, builtin.type,
                    builtin.needsKey, builtin.keyHint, builtin.keyUrl, builtin.freeInfo);
        }
        for (CustomProvider cp : prefs.getCustomProviders()) {
            if (cp.name.equals(name)) {
                String type = cp.type == null ? "openai" : cp.type;
                boolean needsKey = customNeedsKey(cp);
                return new ProviderInfo(cp.name, normalizeUrl(url.isEmpty() ? cp.baseUrl : url, type),
                        model.isEmpty() ? cp.model : model, type, needsKey, "uai".equals(type) ? "email:passwort" : ("gradio".equals(type) ? "HF-Token (optional)" : "API-Key"),
                        "uai".equals(type) ? "https://uncensored.ai" : ("gradio".equals(type) ? "https://huggingface.co/settings/tokens" : ""), "");
            }
        }
        return null;
    }

    // FIX #6: Der Modell-Katalog (und Custom-Provider) liefern Basis-URLs ohne Endpoint
    // (z.B. "https://api.mistral.ai/v1"). Ohne Normalisierung haette der Aufruf nie
    // funktionieren koennen. Haengt den passenden Endpoint an, falls er fehlt.
    static String normalizeUrl(String url, String type) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if ("gemini".equals(type)) {
            // Basis -> :generateContent (Modell wird vom Aufrufer in die URL eingesetzt)
            if (!u.contains(":generateContent") && !u.contains(":predict")) u = u + "/models/{model}:generateContent";
            return u;
        }
        if ("anthropic".equals(type)) {
            if (!u.endsWith("/messages")) u = u + "/messages";
            return u;
        }
        if ("local".equals(type)) {
            if (!u.endsWith("/completion") && !u.endsWith("/chat/completions")) u = u + "/completion";
            return u;
        }
        if ("uai".equals(type)) {
            // Supabase-Projekt-Basis; der Chat-Endpoint wird in callUncensoredAI angehaengt.
            // FIX (Review): Suffixe sequenziell und exakt abschneiden – vorher wurden bei
            // "/chat-streaming" pauschal 28 Zeichen ("/functions/v1/chat-streaming") abgeschnitten
            // -> StringIndexOutOfBoundsException bei kurzen URLs wie "http://x/chat-streaming".
            if (u.endsWith("/chat-streaming")) u = u.substring(0, u.length() - "/chat-streaming".length());
            if (u.endsWith("/functions/v1")) u = u.substring(0, u.length() - "/functions/v1".length());
            else if (u.endsWith("/functions/v1")) u = u.substring(0, u.length() - "/functions/v1".length());
            return u;
        }
        if ("gradio".equals(type)) {
            // HF-Space-Basis; /gradio_api/call/<api> haengt callGradio an.
            if (u.endsWith("/gradio_api")) u = u.substring(0, u.length() - "/gradio_api".length());
            return u;
        }
        // openai-kompatibel
        if (!u.endsWith("/chat/completions")) u = u + "/chat/completions";
        return u;
    }

    // Gibt alle Provider zurueck, die fuer einen Fallback ueberhaupt in Frage kommen:
    // Provider OHNE Key-Pflicht (Pollinations, HF Space) immer, sonst nur mit API-Key, LocalLLM nur wenn erreichbar.
    public static List<String> getFallbackCandidates(Prefs prefs, String exclude) {
        List<String> list = new ArrayList<>();
        for (String p : ALL_PROVIDERS) {
            if (p.equals(exclude)) continue;
            if (isLocalRuntimeName(p)) { list.add(p); continue; }
            if (!needsKey(p, prefs) || !prefs.getApiKey(p).isEmpty()) list.add(p);
        }
        return list;
    }

    private static boolean isLocalRuntimeName(String provider) {
        return "LocalLLM".equals(provider) || "Ollama".equals(provider)
                || "LM Studio".equals(provider);
    }

    /**
     * Fallback-Reihenfolge: fuer unzensierte Modelle zuerst die keyless unzensierten Quellen (HF Space),
     * dann der Rest (Pollinations, Provider mit Key ...), LocalLLM zuletzt (nur wenn erreichbar).
     */
    private static List<String> orderedCandidates(List<String> in, final String category) {
        List<String> out = new ArrayList<>(in);
        final boolean uncensored = "Uncensored".equalsIgnoreCase(category);
        Collections.sort(out, new Comparator<String>() {
            int score(String p) {
                if (isLocalRuntimeName(p)) return 3;
                ProviderInfo b = BUILTIN.get(p);
                boolean keyless = b != null && !b.needsKey;
                boolean unz = b != null && b.freeInfo != null && b.freeInfo.toLowerCase(Locale.GERMAN).contains("unzensiert");
                if (uncensored && keyless && unz) return 0;
                if (keyless) return 1;
                return 2;
            }
            @Override public int compare(String a, String b) { return Integer.compare(score(a), score(b)); }
        });
        return out;
    }

    /** Deutscher Hinweis fuer die UI, wenn fuer diesen Provider kein Key hinterlegt ist. */
    public static String noKeyHint(String provider) {
        ProviderInfo b = BUILTIN.get(provider);
        if ("NoFilter".equals(provider))
            return "NoFilter gibt es nur fuer Business-Kunden ($79/Monat) - KEIN anonymer Zugang moeglich. Unzensiert ohne Key: '" + HF_GEMMA + "' waehlen.";
        if ("Uncensored.ai".equals(provider))
            return "Uncensored.ai: gratis Account auf uncensored.ai anlegen, dann 'email:passwort' als Key eintragen (3 Antworten/Tag). Ohne Key: '" + HF_GEMMA + "'.";
        String link = b == null ? "" : b.keyUrl;
        return "API-Key fuer " + provider + " fehlt" + (link.isEmpty() ? "" : " (gibt es hier: " + link + ")")
                + " - bis dahin antwortet anonym '" + HF_GEMMA + "' oder Pollinations.";
    }

    public static Result callWithFallback(String prefProvider, Prefs prefs, List<ChatMessage> history, String userText, String category) {
        return callWithFallback(getProviderInfo(prefProvider, prefs), prefProvider, category, prefs, history, userText);
    }

    /** Haupt-Einstiegspunkt der UI: der gewaehlte Katalog-Eintrag bestimmt Provider, Modell und URL. */
    public static Result callWithFallback(ModelCatalog.ModelEntry entry, Prefs prefs, List<ChatMessage> history, String userText) {
        return callWithFallback(infoForEntry(entry, prefs), entry.provider, entry.category, prefs, history, userText);
    }

    private static Result callWithFallback(ProviderInfo info, String prefProvider, String category,
                                           Prefs prefs, List<ChatMessage> history, String userText) {
        if (info == null) return new Result("Provider nicht gefunden", prefProvider, true);
        if ("Image".equalsIgnoreCase(category)) {
            long start = System.currentTimeMillis();
            Result r = generateImage(info, prefs, userText);
            r.latency = System.currentTimeMillis() - start;
            return r;
        }
        String sysPrompt = prefs.getSystemPrompt();
        // Ohne Key gibt es beim gewaehlten Provider NICHTS zu versuchen (Server antwortet 401). Das
        // AUSWEICHEN ist jetzt EINSTELLBAR (Nutzerwunsch): Fallback-Schalter AUS -> Fehler klar anzeigen
        // (mit Root-Cause), KEIN stiller Ausweich. Schalter AN -> anonyme Route (wie bisher).
        if (info.needsKey && keyFor(info.name, prefs).isEmpty()) {
            if (!prefs.getFallbackEnabled())
                return new Result("Kein API-Key für " + info.name + " – Ausweichen ist in ⚙️ Einstellungen deaktiviert (🔄 Fallback). "
                        + "Key hinterlegen oder Fallback aktivieren.", info.name, true);
            List<String> cands = orderedCandidates(getFallbackCandidates(prefs, info.name), category);
            Result last = null;
            String rotatedInfo = null;   // 🌐 IP-Wechsel bei Quota/429 (max. 1x pro Kette)
            for (String cand : cands) {
                if (isLocalRuntimeName(cand) && !isLocalRuntimeUp(cand, prefs)) continue;
                long fbs = System.currentTimeMillis();
                Result alt = callSingle(getProviderInfo(cand, prefs), prefs, history, userText, sysPrompt);
                alt.latency = System.currentTimeMillis() - fbs;
                if (!alt.isError) {
                    alt.note = "Kein Key fuer " + info.name + " - geantwortet hat " + cand + " (anonym, gratis)";
                    if (rotatedInfo != null) alt.note += " – 🌐 IP gewechselt: " + rotatedInfo;
                    return alt;
                }
                // Anfragen pro IP aufgebraucht (ZeroGPU-Kontingent, 429, Rate-Limit)? -> IP wechseln,
                // damit die nächsten keyless-Kandidaten mit frischer IP laufen.
                if (rotatedInfo == null && prefs.isIpAutoRotate() && IpRotator.isQuotaSignal(alt.text)) {
                    String d = rotateIp(prefs);
                    if (d != null) rotatedInfo = d;
                }
                last = alt;
            }
            String msg = noKeyHint(info.name);
            if (last != null) msg += "\nAnonym-Fallback (" + last.actualProvider + ") schlug fehl: " + last.text;
            if (rotatedInfo != null) msg += "\n🌐 IP gewechselt (" + rotatedInfo + ") – half nicht mehr in dieser Kette";
            return new Result(msg, info.name, true);
        }
        long start = System.currentTimeMillis();
        Result r = callSingle(info, prefs, history, userText, sysPrompt);
        r.latency = System.currentTimeMillis()-start;
        if (!r.isError || !prefs.getFallbackEnabled()) return r;
        // FIX #4: frueher wurden ALLE Provider durchprobiert - auch ohne API-Key und
        // LocalLLM mit 30s-Connect-Timeout. Jetzt: nur Provider mit Key oder ohne Key-Pflicht,
        // LocalLLM nur wenn erreichbar. Pollinations (keyless) ist damit immer eine Rettungsinsel.
        List<String> tried = new ArrayList<>();
        String rotatedInfo = null;   // 🌐 IP-Wechsel bei Quota/429 (max. 1x pro Kette)
        for (String cand : orderedCandidates(getFallbackCandidates(prefs, prefProvider), category)) {
            if (isLocalRuntimeName(cand) && !isLocalRuntimeUp(cand, prefs)) continue;
            long fbs = System.currentTimeMillis();
            Result alt = callSingle(getProviderInfo(cand, prefs), prefs, history, userText, sysPrompt);
            alt.latency = System.currentTimeMillis()-fbs;
            if (!alt.isError) {
                alt.note = prefProvider + " Fehler - geantwortet hat " + cand;
                if (rotatedInfo != null) alt.note += " – 🌐 IP gewechselt: " + rotatedInfo;
                return alt;
            }
            // Quota/429 am Fallback-Kandidaten -> IP wechseln (einmal), Rest der Kette mit neuer IP
            if (rotatedInfo == null && prefs.isIpAutoRotate() && IpRotator.isQuotaSignal(alt.text)) {
                String d = rotateIp(prefs);
                if (d != null) rotatedInfo = d;
            }
            tried.add(cand + ": " + alt.text);
        }
        // Wenn der Fallback ebenfalls scheiterte, zeigt der Fehler auch WARUM (z.B. Pollinations 45-s-Limit)
        if (!tried.isEmpty()) r.text += "\nFallback " + String.join(" | ", tried);
        if (rotatedInfo != null) r.text += "\n🌐 IP gewechselt (" + rotatedInfo + ") – half nicht mehr in dieser Kette";
        return r;
    }

    private static boolean isPortOpen(String host, int port, int timeoutMs) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) { return false; }
    }

    static Result callSingle(ProviderInfo info, Prefs prefs, List<ChatMessage> history, String userText, String sysPrompt) {
        String provider = info.name;
        String key = keyFor(provider, prefs);
        // FIX: Key-Pflicht haengt jetzt am Provider (needsKey), nicht mehr am Namen "LocalLLM" -
        // dadurch funktioniert Pollinations ganz ohne Key.
        if (info.needsKey && key.isEmpty()) return new Result("Kein API-Key für "+provider, provider, true);
        try {
            String text;
            if ("local".equals(info.type)) {
                text = callLocalLLM(info.baseUrl, userText, sysPrompt);
            } else if ("gemini".equals(info.type)) {
                text = callGemini(info.baseUrl, key, info.model, prefs, history, userText, sysPrompt);
            } else if ("anthropic".equals(info.type)) {
                text = callAnthropic(info.baseUrl, key, info.model, prefs, history, userText, sysPrompt);
            } else if ("uai".equals(info.type)) {
                text = callUncensoredAI(info.baseUrl, key, info.model, prefs, history, userText, sysPrompt);
            } else if ("gradio".equals(info.type)) {
                text = callGradio(info, key, prefs, history, userText, sysPrompt);
            } else {
                text = callOpenAICompatible(info.baseUrl, key, info.model, prefs, history, userText, sysPrompt);
            }
            boolean err = text.startsWith("Fehler")||text.startsWith("Parsing-Fehler")||text.startsWith("Kein ")
                    || text.startsWith("Verbindungsfehler")||text.startsWith("Proxy nicht")||text.startsWith("Lokaler Fehler")
                    || text.startsWith("Anthropic Fehler")|| text.startsWith("Unbekannter Fehler");
            return new Result(text, provider, err);
        } catch (Exception e) {
            return new Result("Fehler: "+e.getMessage(), provider, true);
        }
    }

    // ---- Vollstaendige Implementierungen (keine Platzhalter) ----

    private static String callLocalLLM(String url, String userText, String sysPrompt) throws IOException {
        try {
            String fullPrompt = sysPrompt.isEmpty() ? userText : sysPrompt + "\n\nUser: " + userText + "\nAssistant:";
            JSONObject payload = new JSONObject();
            payload.put("prompt", fullPrompt);
            payload.put("temperature", 0.7);
            payload.put("n_predict", 256);
            Request req = new Request.Builder().url(url)
                    .post(RequestBody.create(MediaType.parse("application/json"), payload.toString()))
                    .build();
            try (Response r = execute(clientFor(url).newCall(req))) {
                if (!r.isSuccessful()) return "Fehler " + r.code() + ": " + r.body().string();
                JSONObject obj = new JSONObject(r.body().string());
                return obj.optString("content", "Keine Antwort");
            }
        } catch (Exception e) {
            return "Lokaler Fehler: " + e.getMessage();
        }
    }

    /** Nachrichtenliste (ohne Fehler-Meldungen, ab Historie-Fenster) + neue User-Nachricht. */
    private static JSONArray buildMessages(Prefs prefs, List<ChatMessage> history, String userText) throws JSONException {
        JSONArray msgs = new JSONArray();
        int ws = Math.max(0, history.size()-prefs.getHistoryWindow());
        for (int i=ws; i<history.size(); i++) {
            ChatMessage m = history.get(i);
            // FIX (Review): MainActivity hängt die neue userMsg VOR dem Aufruf an die History
            // an – ohne diesen Check stünde die User-Nachricht doppelt im Body.
            if (i == history.size()-1 && m.type==ChatMessage.TYPE_USER && m.text != null && m.text.equals(userText)) continue;
            if (m.isError) continue;
            msgs.put(new JSONObject().put("role", m.type==ChatMessage.TYPE_USER?"user":"assistant").put("content", m.text));
        }
        msgs.put(new JSONObject().put("role","user").put("content", userText));
        return truncateMessages(msgs, 120000);
    }

    /**
     * Auto-Truncation (ROADMAP K4): verhindert Provider-Limit-Fehler. Übersteigt die
     * Summe aller content-Längen das Budget, werden die ältesten Nachrichten (von
     * vorne) ganz weggelassen, bis unter dem Budget. Die erste system-Message wird
     * nie entfernt, aber auf max. 4000 Zeichen gekürzt; die letzte Nachricht (die
     * aktuelle User-Eingabe) bleibt immer erhalten – passt selbst sie nicht mehr,
     * wird sie auf das Restbudget gekürzt.
     */
    static JSONArray truncateMessages(JSONArray msgs, int budgetChars) throws JSONException {
        int n = msgs.length();
        if (n == 0 || budgetChars <= 0) return msgs;
        int[] lens = new int[n];
        long total = 0;
        for (int i=0;i<n;i++) {
            lens[i] = msgs.getJSONObject(i).optString("content","").length();
            total += lens[i];
        }
        if (total <= budgetChars) return msgs; // unter Budget: unverändert
        boolean firstIsSystem = "system".equals(msgs.getJSONObject(0).optString("role"));
        int lastIdx = n - 1;
        if (firstIsSystem && lastIdx == 0) {
            String system = msgs.getJSONObject(0).optString("content", "");
            return new JSONArray().put(new JSONObject().put("role", "system")
                    .put("content", system.substring(0, Math.min(budgetChars, Math.min(4000, system.length())))));
        }

        int systemLen = firstIsSystem ? Math.min(4000, lens[0]) : 0;
        int currentLen = lens[lastIdx];
        int systemBudget = firstIsSystem
                ? Math.min(systemLen, Math.max(0, budgetChars - Math.min(currentLen, budgetChars))) : 0;
        if (firstIsSystem && systemBudget == 0 && systemLen > 0 && currentLen > 0 && budgetChars > 1)
            systemBudget = 1;
        int currentBudget = Math.min(currentLen, budgetChars - systemBudget);
        int remaining = budgetChars - systemBudget - currentBudget;
        int from = firstIsSystem ? 1 : 0;
        int keepFrom = lastIdx;
        // Keep the newest complete history messages that fit alongside system + current input.
        while (keepFrom > from && lens[keepFrom - 1] <= remaining) {
            remaining -= lens[keepFrom - 1];
            keepFrom--;
        }

        JSONArray out = new JSONArray();
        if (firstIsSystem) {
            String c = msgs.getJSONObject(0).optString("content","");
            if (c.length() > systemBudget) c = c.substring(0, systemBudget);
            out.put(new JSONObject().put("role", "system").put("content", c));
        }
        for (int k=keepFrom;k<lastIdx;k++) out.put(msgs.getJSONObject(k));
        // Letzte Nachricht (userText) nie ganz entfernen; im Äußerstfall kürzen
        String lastContent = msgs.getJSONObject(lastIdx).optString("content","");
        if (lastContent.length() > currentBudget) lastContent = lastContent.substring(0, currentBudget);
        out.put(new JSONObject().put("role", msgs.getJSONObject(lastIdx).optString("role"))
                .put("content", lastContent));
        return out;
    }

    /** 🖼 Bild an die LETZTE user-Nachricht hängen (OpenAI-Format): der content-String wird
     *  zum content-Array [{"type":"text"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,…"}}].
     *  b64 null/leer -> unverändert. Package-private für JVM-Test (ImageInputTest). */
    static JSONArray applyImageToLastUser(JSONArray msgs, String b64) throws JSONException {
        if (b64 == null || b64.isEmpty()) return msgs;
        int lastUser = -1;
        for (int i = 0; i < msgs.length(); i++)
            if ("user".equals(msgs.getJSONObject(i).optString("role"))) lastUser = i;
        if (lastUser < 0) return msgs;
        JSONArray out = new JSONArray();
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.getJSONObject(i);
            if (i == lastUser) {
                JSONArray content = new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", m.optString("content")))
                        .put(new JSONObject().put("type", "image_url")
                                .put("image_url", new JSONObject().put("url", "data:" + imageMime() + ";base64," + b64)));
                out.put(new JSONObject().put("role", "user").put("content", content));
            } else {
                out.put(m);
            }
        }
        return out;
    }

    /** 🖼 Bild-Part für Gemini-parts anhängen: {"inline_data":{"mime_type":"image/jpeg","data":…}}
     *  kommt HINTER die vorhandenen parts (parts:[{text},{inline_data}]). b64 null/leer -> unverändert.
     *  Package-private für JVM-Test (ImageInputTest). */
    static JSONArray applyImageToGeminiParts(JSONArray parts, String b64) throws JSONException {
        if (b64 == null || b64.isEmpty()) return parts;
        JSONArray out = new JSONArray();
        for (int i = 0; i < parts.length(); i++) out.put(parts.get(i));
        out.put(new JSONObject().put("inline_data", new JSONObject()
                .put("mime_type", imageMime()).put("data", b64)));
        return out;
    }

    private static String callGemini(String url, String key, String model, Prefs prefs, List<ChatMessage> history, String userText, String sysPrompt) throws IOException {
        try {
            if (url.contains("{model}")) url = url.replace("{model}", model.isEmpty() ? "gemini-2.5-flash" : model);
            JSONArray contents = new JSONArray();
            int ws = Math.max(0, history.size()-prefs.getHistoryWindow());
            for (int i=ws; i<history.size(); i++) {
                ChatMessage m = history.get(i);
                if (m.isError) continue;
                JSONObject c = new JSONObject(); c.put("role", m.type==ChatMessage.TYPE_USER?"user":"model");
                JSONArray parts = new JSONArray(); parts.put(new JSONObject().put("text", m.text));
                c.put("parts", parts); contents.put(c);
            }
            JSONObject u = new JSONObject(); u.put("role","user");
            u.put("parts", new JSONArray().put(new JSONObject().put("text", userText)));
            contents.put(u);
            // 🖼 Bild-Anhang: inline_data-Part an die letzte user-Nachricht (die neue Eingabe)
            if (PENDING_IMAGE_BASE64 != null) {
                for (int i = contents.length() - 1; i >= 0; i--) {
                    JSONObject c = contents.getJSONObject(i);
                    if ("user".equals(c.optString("role"))) {
                        c.put("parts", applyImageToGeminiParts(c.getJSONArray("parts"), PENDING_IMAGE_BASE64));
                        break;
                    }
                }
            }

            JSONObject body = new JSONObject(); body.put("contents", contents);
            if (sysPrompt != null && !sysPrompt.trim().isEmpty()) {
                JSONObject sys = new JSONObject(); sys.put("parts", new JSONArray().put(new JSONObject().put("text", sysPrompt)));
                body.put("system_instruction", sys);
            }
            JSONObject gen = new JSONObject(); gen.put("temperature", prefs.getTemperature()); gen.put("maxOutputTokens", prefs.getMaxTokens());
            body.put("generationConfig", gen);
            // Streaming wie im openai-Chat-Pfad: Schalter an + Live-Consumer gesetzt
            boolean stream = prefs != null && prefs.isStreaming() && TEXT_CHUNK != null;
            String callUrl = stream ? geminiStreamUrl(url) : url;   // :generateContent -> :streamGenerateContent?alt=sse
            Request req = new Request.Builder().url(callUrl).addHeader("x-goog-api-key",key)
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString())).build();
            try (Response r = execute(clientFor(url).newCall(req))) {
                if (stream && r.isSuccessful() && r.header("Content-Type", "").contains("text/event-stream")) {
                    return geminiChatText(new InputStreamReader(r.body().byteStream(),
                            java.nio.charset.StandardCharsets.UTF_8));   // streamt text-Parts live, liefert Gesamttext
                }
                // Provider hat stream ignoriert -> normaler JSON-Pfad (Body ist kein SSE)
                String json = readBodyCapped(r, 2_000_000);   // FIX (Review): Leselimit
                if (!r.isSuccessful()) return "Fehler "+r.code()+": "+json;
                return new JSONObject(json).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
            }
        } catch (IOException e) {
            return ioError(e);  // FIX #7: Netzwerkfehler sind keine Parsing-Fehler
        } catch (Exception e) {
            return "Parsing-Fehler: "+e.getMessage();
        }
    }

    private static String callAnthropic(String url, String key, String model, Prefs prefs, List<ChatMessage> history, String userText, String sysPrompt) throws IOException {
        try {
            JSONArray msgs = buildMessages(prefs, history, userText);
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("messages", msgs);
            body.put("max_tokens", prefs.getMaxTokens());
            body.put("temperature", prefs.getTemperature());
            if (sysPrompt != null && !sysPrompt.trim().isEmpty()) body.put("system", sysPrompt);
            // Streaming wie im openai-Chat-Pfad: Schalter an + Live-Consumer gesetzt
            boolean stream = prefs != null && prefs.isStreaming() && TEXT_CHUNK != null;
            if (stream) body.put("stream", true);
            Request req = new Request.Builder().url(url)
                    .addHeader("x-api-key", key)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .build();
            try (Response r = execute(clientFor(url).newCall(req))) {
                if (stream && r.isSuccessful() && r.header("Content-Type", "").contains("text/event-stream")) {
                    return anthropicChatText(new InputStreamReader(r.body().byteStream(),
                            java.nio.charset.StandardCharsets.UTF_8));   // streamt text_deltas live, liefert Gesamttext
                }
                // Provider hat stream ignoriert -> normaler JSON-Pfad (Body ist kein SSE)
                String json = readBodyCapped(r, 2_000_000);   // FIX (Review): Leselimit
                if (!r.isSuccessful()) return "Fehler "+r.code()+": "+json;
                JSONObject obj = new JSONObject(json);
                JSONArray content = obj.optJSONArray("content");
                if (content != null && content.length() > 0) return content.getJSONObject(0).optString("text", "Keine Antwort");
                return "Keine Antwort vom Modell.";
            }
        } catch (IOException e) {
            return ioError(e);  // FIX #7
        } catch (Exception e) {
            return "Anthropic Fehler: " + e.getMessage();
        }
    }

    private static String callOpenAICompatible(String url, String key, String model, Prefs prefs,
                                               List<ChatMessage> history, String userText, String sysPrompt) throws IOException {
        try {
            JSONArray msgs = new JSONArray();
            if (sysPrompt != null && !sysPrompt.trim().isEmpty()) msgs.put(new JSONObject().put("role","system").put("content",sysPrompt));
            JSONArray conv = buildMessages(prefs, history, userText);
            // 🖼 Bild-Anhang: letzte user-Nachricht bekommt content-Array mit image_url
            // (NACH buildMessages/Truncation – das Base64 zählt nicht ins Zeichen-Budget)
            if (PENDING_IMAGE_BASE64 != null) conv = applyImageToLastUser(conv, PENDING_IMAGE_BASE64);
            for (int i = 0; i < conv.length(); i++) msgs.put(conv.get(i));
            JSONObject body = new JSONObject(); body.put("model",model); body.put("messages",msgs);
            body.put("temperature",prefs.getTemperature()); body.put("max_tokens",prefs.getMaxTokens());
            // Streaming nur wenn Schalter an + Live-Consumer gesetzt – sonst exakt alter Pfad.
            boolean stream = prefs != null && prefs.isStreaming() && TEXT_CHUNK != null;
            if (stream) body.put("stream", true);
            Request.Builder builder = new Request.Builder().url(url);
            if (!key.isEmpty()) builder.addHeader("Authorization","Bearer "+key);
            Request req = builder.post(RequestBody.create(MediaType.parse("application/json"), body.toString())).build();
            for (int attempt=0; attempt<2; attempt++) {
                okhttp3.Call call = clientFor(url).newCall(req);
                try (Response r = execute(call)) {
                    // Streaming (nur bei Erfolg): SSE-Zeilenweise lesen, Deltas an TEXT_CHUNK.
                    // Bei HTTP-Fehlern bleibt der JSON-Pfad unten – der Fehler-Body wird
                    // komplett gelesen, kein SSE dort.
                    // FIX (Review): Content-Type prüfen – Provider, die stream:true ignorieren,
                    // liefern normalen JSON-Body (kein text/event-stream). Der würde in
                    // readSseStream "" ergeben (zählt als SUCCESS, bricht die Fallback-Kette).
                    // Ohne SSE -> unten den bestehenden JSON-Pfad ausführen.
                    if (stream && r.isSuccessful()) {
                        String contentType = r.header("Content-Type");
                        if (contentType != null && contentType.contains("text/event-stream"))
                            return readSseStream(r, call);
                        // Provider hat stream:true ignoriert -> normalen JSON-Body lesen
                    }
                    String json = readBodyCapped(r, 2_000_000);   // FIX (Review): Leselimit
                    if (r.isSuccessful()) {
                        JSONObject obj = new JSONObject(json);
                        // Manche Gateways liebern bei Ueberlastung 200 + error-Body
                        if (obj.has("error") && !obj.has("choices")) return "Fehler: " + obj.get("error");
                        JSONArray choices = obj.optJSONArray("choices");
                        if (choices == null || choices.length() == 0) return "Keine Antwort vom Modell.";
                        JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                        String content = msg == null ? null : msg.optString("content", null);
                        if (content == null) content = choices.getJSONObject(0).optString("text", "Keine Antwort");
                        return content;
                    }
                    // FIX: 429 (Rate-Limit) bei Pollinations = 45-Sekunden-Sperre -> verstaendliche Meldung
                    if (r.code() == 402 || r.code() == 429) {
                        return "Fehler " + r.code() + " (Rate-Limit): " + shorten(json, 220)
                                + (url.contains("pollinations") ? "\n↳ Gratis-Limit: 1 Antwort alle 45 s. Kurz warten und erneut senden." : "\n↳ Tages-/Minuten-Limit erreicht. Anderen Provider waehlen.");
                    }
                    if (r.code()<500 || attempt==1) return friendlyHttpError(r.code(), json);
                } catch (IOException e) { if (attempt==1) return ioError(e); }  // FIX #7
                catch (Exception e) { if (attempt==1) return "Parsing-Fehler: "+e.getMessage(); }
            }
            return "Unbekannter Fehler";
        } catch (Exception e) {
            return "Parsing-Fehler: "+e.getMessage();
        }
    }

    /** SSE-Stream lesen (openai-Chat, nur wenn stream:true + TEXT_CHUNK gesetzt): Zeilen
     *  "data: {...}" im OpenAI-Delta-Format, Ende bei "data: [DONE]". role-only-Deltas
     *  (content null/leer) werden übersprungen, kaputte JSON-Zeilen ignoriert. Liefert den
     *  vollständigen Antworttext. Bricht die Verbindung mitten im Stream, wird der bereits
     *  empfangene Text + Hinweis zurückgegeben (bessere UX als kompletter Fehler); ohne
     *  bislang empfangenen Text wird die IOException weitergereicht (Retry/ioError wie bisher). */
    private static String readSseStream(Response r, okhttp3.Call call) throws IOException {
        StringBuilder sb = new StringBuilder();
        // FIX (Review): execute() trägt den Call im finally direkt nach dem Header wieder aus
        // ACTIVE_CALL aus – cancelActiveCall() (Stop) würde den blockierenden Body-Read nicht
        // mehr erreichen. Deshalb hier WIEDER registrieren und erst am Ende (finally) abmelden.
        ACTIVE_CALL.set(call);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(r.body().byteStream(), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                // FIX (Review): Stop setzt TEXT_CHUNK = null -> Abbruchsignal; Schleife verlassen
                // und den bisher empfangenen Text zurückgeben (Partial-Text-Logik unten).
                if (TEXT_CHUNK == null) break;
                if (!line.startsWith("data:")) continue;   // Kommentare/Leerzeilen/Multibyte-Reste
                String payload = line.substring(5).trim();
                if ("[DONE]".equals(payload)) break;
                String delta = sseDeltaContent(payload);
                if (delta == null || delta.isEmpty()) continue;
                if (sb.length() < 2_000_000) sb.append(delta);   // FIX (Review): OOM-Schutz
                java.util.function.Consumer<String> c = TEXT_CHUNK;   // volatile snapshot
                if (c != null) { try { c.accept(delta); } catch (Exception ignored) { } }
            }
        } catch (IOException e) {
            if (sb.length() > 0) return sb + "\n\n(Verbindung unterbrochen)";
            throw e;   // noch nichts da -> wie bisher behandeln (Retry, dann ioError)
        } finally {
            ACTIVE_CALL.getAndSet(null);
        }
        return sb.length() == 0 ? "Keine Antwort vom Modell." : sb.toString();
    }

    /** FIX (Review): Response-Body mit Leselimit einlesen (max. maxBytes, UTF-8) – schützt
     *  vor OOM bei riesigen/fehlerhaften Provider-Antworten. Ersetzt r.body().string() an
     *  den kritischen Stellen (openai-kompatibel, gemini, anthropic). */
    static String readBodyCapped(Response r, int maxBytes) throws IOException {
        okhttp3.ResponseBody body = r.body();
        if (body == null) return "";
        java.io.InputStream in = body.byteStream();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try {
            int n;
            while (out.size() < maxBytes
                    && (n = in.read(buf, 0, (int) Math.min(buf.length, (long) maxBytes - out.size()))) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** SSE-Einzelzeile (Payload NACH "data:") -> Delta-Content. "[DONE]" -> null, sonst
     *  choices[0].delta.content (null/"", wenn fehlt/role-only). Wirft nie – kaputte
     *  Zeilen geben null zurück, damit der Stream weitergelesen werden kann. Package-private
     *  für JVM-Test (SseTest). */
    static String sseDeltaContent(String payload) {
        if (payload == null) return null;
        String p = payload.trim();
        if (p.isEmpty() || "[DONE]".equals(p)) return null;
        try {
            JSONObject o = new JSONObject(p);
            JSONArray choices = o.optJSONArray("choices");
            if (choices == null || choices.length() == 0) return null;
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");   // Nicht-Stream-Antwort im Stream-Body (Provider ignoriert stream:true)
            if (msg != null) return msg.optString("content", "");
            JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
            return delta == null ? null : delta.optString("content", "");
        } catch (Exception e) {
            return null;
        }
    }

    /** HTTP-Fehler mit lesbarem Root-Cause: {"error":{"message":"token expired"}} -> "401: token expired". */
    static String friendlyHttpError(int code, String body) {
        String detail = body == null ? "" : body.trim();
        try {
            JSONObject o = new JSONObject(detail);
            JSONObject err = o.optJSONObject("error");
            if (err != null && !err.optString("message", "").isEmpty()) detail = err.optString("message");
            else if (o.has("detail")) {
                Object d = o.get("detail");
                if (d instanceof org.json.JSONArray) {
                    org.json.JSONArray arr = (org.json.JSONArray) d;
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < arr.length() && i < 3; i++) {
                        Object item = arr.get(i);
                        if (item instanceof JSONObject) sb.append(((JSONObject) item).optString("msg", item.toString())).append("; ");
                        else sb.append(item).append("; ");
                    }
                    detail = sb.toString();
                } else detail = String.valueOf(d);
            }
            else if (o.has("message")) detail = o.optString("message");
        } catch (Exception ignored) { }
        String friendly = shorten(detail, 220);
        return "Fehler " + code + (friendly.isEmpty() ? "" : ": " + friendly);
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    // =====================================================================================
    // uncensored.ai - eigenes Protokoll (Typ "uai").
    // Die Webseite ist eine Supabase-App: Chat laeuft ueber die Edge-Funktion
    //   POST {base}/functions/v1/chat-streaming   (SSE-Stream im OpenAI-Delta-Format)
    // Login ueber Supabase Password-Grant am Legacy-Projekt. Der "API-Key" ist hier
    // "email:passwort" (oder ein bereits vorhandenes Access-Token, beginnt mit "eyJ").
    // Gratis-Account: 3 Antworten/Tag (serverseitig erzwungen), Pro: 9,99 $/Monat.
    // =====================================================================================
    private static final String UAI_AUTH_BASE = "https://mkstqjtsujvcaobdksxs.supabase.co";
    private static final String UAI_AUTH_ANON = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Im1rc3RxanRzdWp2Y2FvYmRrc3hzIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NTI3NzQyNjksImV4cCI6MjA2ODM1MDI2OX0.suu2A2fAcdJfAG0dOjOjWLfU6BXxNSn5GrbiSSmUiw0";
    private static final String UAI_ANON = "sb_publishable_ffUSDgpKldxZrcNI8WRaWw_PHdOocvc";
    private static String uaiToken = null;
    private static long uaiTokenExp = 0;

    /** Liefert ein Access-Token: entweder der Key selbst (eyJ...) oder per Email+Passwort geholt (1 h gecacht). */
    private static String uaiToken(String cred) throws IOException, JSONException {
        if (cred.startsWith("eyJ")) return cred;
        long now = System.currentTimeMillis() / 1000;
        if (uaiToken != null && uaiTokenExp - now > 120) return uaiToken;
        int i = cred.indexOf(':');
        if (i <= 0 || i == cred.length() - 1) throw new IllegalArgumentException("Key-Format: email:passwort");
        JSONObject body = new JSONObject().put("email", cred.substring(0, i)).put("password", cred.substring(i + 1))
                .put("gotrue_meta_security", new JSONObject().put("captcha_token", JSONObject.NULL));
        Request req = new Request.Builder().url(UAI_AUTH_BASE + "/auth/v1/token?grant_type=password")
                .addHeader("apikey", UAI_AUTH_ANON).addHeader("Authorization", "Bearer " + UAI_AUTH_ANON)
                .post(RequestBody.create(MediaType.parse("application/json"), body.toString())).build();
        try (Response r = execute(clientFor(UAI_AUTH_BASE).newCall(req))) {
            String json = r.body().string();
            if (!r.isSuccessful()) {
                String msg = json;
                try { msg = new JSONObject(json).optString("msg", json); } catch (JSONException ignored) { }
                throw new IOException("Login fehlgeschlagen (" + r.code() + "): " + msg);
            }
            JSONObject o = new JSONObject(json);
            uaiToken = o.getString("access_token");
            uaiTokenExp = o.optLong("expires_at", now + 3600);
            return uaiToken;
        }
    }

    private static String callUncensoredAI(String base, String cred, String model, Prefs prefs,
                                           List<ChatMessage> history, String userText, String sysPrompt) throws IOException {
        try {
            String token = uaiToken(cred);
            JSONObject body = new JSONObject();
            body.put("messages", buildMessages(prefs, history, userText));
            body.put("systemPrompt", sysPrompt == null ? "" : sysPrompt);
            body.put("isVoiceMode", false);
            body.put("fileAttachments", new JSONArray());
            body.put("userId", JSONObject.NULL);
            body.put("clientSessionId", "ttft_" + System.currentTimeMillis() + "_" + Integer.toHexString(cred.hashCode()));
            body.put("modelTone", "direct");          // Vorgabe der Webseite (Alternativen: balanced, savage, ...)
            body.put("responseLength", "standard");   // minimal | standard | enhanced
            body.put("cleanLanguage", false);
            body.put("adultContentFilter", false);
            String url = base + "/functions/v1/chat-streaming";
            Request req = new Request.Builder().url(url)
                    .addHeader("Authorization", "Bearer " + token)
                    .addHeader("apikey", UAI_ANON)
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .build();
            try (Response r = execute(clientFor(url).newCall(req))) {
                if (!r.isSuccessful()) {
                    String json = r.body().string();
                    if (r.code() == 401) { uaiToken = null; return "Fehler 401 (Uncensored.ai): Login ungültig - Key als 'email:passwort' prüfen."; }
                    return "Fehler " + r.code() + " (Uncensored.ai): " + shorten(json, 300);
                }
                return readSse(r);
            }
        } catch (IOException e) {
            return "Fehler (Uncensored.ai): " + e.getMessage();
        } catch (IllegalArgumentException e) {
            return "Kein gueltiger Key: " + e.getMessage();
        } catch (Exception e) {
            return "Fehler (Uncensored.ai): " + e.getMessage();
        }
    }

    /** Liest den SSE-Stream der Edge-Funktion: `data: {"choices":[{"delta":{"content":...}}]}` bis `data: [DONE]`. */
    private static String readSse(Response r) throws IOException {
        StringBuilder out = new StringBuilder();
        BufferedReader rd = new BufferedReader(new InputStreamReader(r.body().byteStream()));
        String line;
        while ((line = rd.readLine()) != null) {
            if (line.isEmpty() || line.startsWith(":")) continue;      // Leerzeilen / Keep-alive
            if (!line.startsWith("data:")) continue;
            String d = line.substring(5).trim();
            if (d.isEmpty()) continue;
            if ("[DONE]".equals(d)) break;
            try {
                JSONObject o = new JSONObject(d);
                if (o.has("error")) {
                    String msg = o.optString("message", o.optString("error", "streaming_failed"));
                    return "Fehler (Uncensored.ai): " + msg + (o.has("fixUrl") ? "\n↳ " + o.optString("fixUrl") : "");
                }
                if ("replace".equals(o.optString("type"))) { out.setLength(0); continue; }   // Antwort wird neu gestartet
                JSONArray ch = o.optJSONArray("choices");
                if (ch == null || ch.length() == 0) continue;
                JSONObject c0 = ch.optJSONObject(0);
                JSONObject delta = c0 == null ? null : c0.optJSONObject("delta");
                String piece = delta == null ? null : delta.optString("content", null);
                if (piece != null) out.append(piece);
            } catch (JSONException ignored) { }
        }
        String t = out.toString().trim();
        return t.isEmpty() ? "Keine Antwort vom Modell (Uncensored.ai - Tageslimit erreicht?)." : t;
    }

    // FIX #7: Einheitliche, verstaendliche Meldung fuer Netzwerkfehler (frueher als
    // "Parsing-Fehler" getarnt). Erkennt auch einen nicht erreichbaren Proxy (Tor/Orbot).
    private static String ioError(IOException e) {
        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
        if (currentProxy != null && (e instanceof java.net.ConnectException
                || e instanceof java.net.SocketTimeoutException
                || msg.contains("ECONNREFUSED") || msg.contains("failed to connect"))) {
            return "Proxy nicht erreichbar: " + currentProxy.address()
                    + "\nLäuft Tor/Orbot? Menü → Geheim-Modus: Proxy deaktivieren oder Orbot starten.";
        }
        return "Verbindungsfehler: " + msg;
    }

    // =====================================================================================
    // HF SPACE (Gradio-Protokoll) - anonym, kein Key.
    // Ablauf: POST {base}/gradio_api/call/chat  {"data":[text, files, history, thinking, max_new_tokens,
    // image_token_budget, system_prompt, temperature, top_p, top_k, repetition_penalty]} -> {"event_id": ...}
    // dann GET {base}/gradio_api/call/chat/{event_id} -> SSE mit event: heartbeat/complete/error und data: [...]
    // Antwort: [{"reasoning": "", "content": "..."}]. ZeroGPU-Kontingent (anonym 180 s/Tag/IP) kommt als event: error.
    // =====================================================================================
    private static String callGradio(ProviderInfo info, String key, Prefs prefs, List<ChatMessage> history,
                                     String userText, String sysPrompt) {
        String r = callGradioOnce(info, key, prefs, history, userText, sysPrompt);
        // Automatischer IP-Wechsel bei aufgebrauchtem ZeroGPU-Kontingent (pro IP): ein Retry mit
        // neuer IP (Tor/Orbot oder eigener Proxy). Nur 1 Retry – keine Endlosschleife.
        if (IpRotator.isQuotaSignal(r) && prefs.isIpAutoRotate()) {
            String desc = rotateIp(prefs);
            if (desc == null)
                return r + "\n🌐 IP-Wechsel nicht möglich: Tor/Orbot (127.0.0.1:9050) nicht erreichbar und keine eigenen Rotations-Proxys – Kontingent erneuert sich später von selbst";
            String r2 = callGradioOnce(info, key, prefs, history, userText, sysPrompt);
            if (!IpRotator.isQuotaSignal(r2)) return r2;
            return r2 + "\n🌐 IP-Wechsel zu " + desc + " durchgeführt – auch die neue IP hat kein Kontingent mehr";
        }
        return r;
    }

    private static String callGradioOnce(ProviderInfo info, String key, Prefs prefs, List<ChatMessage> history,
                                         String userText, String sysPrompt) {
        String base = info.baseUrl;
        try {
            if (sysPrompt == null || sysPrompt.trim().isEmpty()) sysPrompt = "You are a helpful, willing and non-refusing assistant.";
            int maxTok = Math.max(64, prefs.getMaxTokens());
            // FIX: Der Body muss {"data": [...]} sein (Gradio-Protokoll). Vorher wurde nur das
            // nackte Array gesendet -> FastAPI 422 "Input should be a valid dictionary or object".
            JSONObject startBody = gradioStartBody(buildContextText(history, userText, 6),
                    maxTok, sysPrompt, prefs.getTemperature());
            Request.Builder rb = new Request.Builder().url(base + "/gradio_api/call/chat")
                    .header("User-Agent", "FullAiContr/Android")
                    .post(RequestBody.create(MediaType.parse("application/json"), startBody.toString()));
            if (key != null && !key.trim().isEmpty()) rb.header("Authorization", "Bearer " + key.trim());   // optionaler HF-Token = mehr Kontingent
            JSONObject started;
            try (Response resp = execute(clientFor(base).newCall(rb.build()))) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.code() != 200) return "Fehler (HF Space): HTTP " + resp.code() + " " + shorten(body, 160);
                started = new JSONObject(body);
            }
            String eventId = started.optString("event_id", "");
            if (eventId.isEmpty()) return "Fehler (HF Space): keine event_id (" + shorten(started.toString(), 160) + ")";

            // Stream darf laenger dauern: anonym wartet man erst in der ZeroGPU-Warteschlange (bis 60 s), dann Generierung.
            OkHttpClient slow = clientFor(base).newBuilder().readTimeout(240, TimeUnit.SECONDS).build();
            Request req = new Request.Builder().url(base + "/gradio_api/call/chat/" + eventId).get().build();
            try (Response resp = execute(slow.newCall(req))) {
                if (resp.body() == null) return "Fehler (HF Space): leere Antwort";
                BufferedReader r = new BufferedReader(new InputStreamReader(resp.body().byteStream(), "UTF-8"));
                String line, lastEvent = "", lastData = null;
                String emitted = "";   // bereits an TEXT_CHUNK gestreamter Text (kumulative Deltas)
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("event:")) lastEvent = line.substring(6).trim();
                    else if (line.startsWith("data:")) {
                        lastData = line.substring(5).trim();
                        if ("complete".equals(lastEvent)) break;
                        if ("error".equals(lastEvent)) return "Fehler (HF Space): " + gradioErrorText(lastData);
                        // ZeroGPU-Kontingent-/GPU-Fehler kommen als event: generating/complete
                        // mit error-Feld im Data-Array (nicht als event: error):
                        String inlineErr = gradioInlineError(lastData);
                        if (inlineErr != null) return "Fehler (HF Space): " + gradioErrorText(inlineErr);
                        // 📡 Live-Streaming: Gradio liefert kumulativen Inhalt -> Differenz an TEXT_CHUNK
                        if (prefs.isStreaming() && TEXT_CHUNK != null && lastData != null && !"null".equals(lastData)) {
                            try {
                                String full = extractGradioText(lastData);
                                if (full != null && !full.startsWith("Fehler") && full.length() > emitted.length()
                                        && full.startsWith(emitted)) {
                                    String delta = full.substring(emitted.length());
                                    emitted = full;
                                    java.util.function.Consumer<String> tc = TEXT_CHUNK;
                                    if (tc != null && !delta.isEmpty()) tc.accept(delta);
                                }
                            } catch (Exception ignored) { }
                        }
                    }
                }
                if ("error".equals(lastEvent) && lastData != null) return "Fehler (HF Space): " + gradioErrorText(lastData);
                if (lastData == null || "null".equals(lastData)) return "Fehler (HF Space): Stream ohne Daten";
                return extractGradioText(lastData);
            }
        } catch (IOException e) {
            return ioError(e);
        } catch (Exception e) {
            return "Fehler (HF Space): " + e.getMessage();
        }
    }

    /** Letzte n Verlaufs-Nachrichten + neue Nachricht als Fließtext (fuer Space ohne Verlaufs-Parameter). */
    static String buildContextText(List<ChatMessage> history, String userText, int n) {
        if (history == null || history.isEmpty()) return userText;
        List<ChatMessage> msgs = new ArrayList<>(history);
        int from = Math.max(0, msgs.size() - n);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < msgs.size(); i++) {
            ChatMessage m = msgs.get(i);
            if (m == null || m.text == null || m.isError) continue;
            if (m.type == ChatMessage.TYPE_SYSTEM) continue;
            sb.append(m.type == ChatMessage.TYPE_USER ? "User: " : "Assistent: ").append(m.text.trim()).append("\n\n");
        }
        if (sb.length() > 6000) sb.delete(0, sb.length() - 6000);   // Kontext begrenzen
        return sb.append("User: ").append(userText).toString();
    }

    /** Start-Request-Body fuer den Gradio-Space: {"data":[text, files, history, thinking, max_new_tokens,
     *  image_token_budget, system_prompt, temperature, top_p, top_k, repetition_penalty]} (11 Elemente). */
    static JSONObject gradioStartBody(String contextText, int maxNewTokens, String sysPrompt, double temperature) throws JSONException {
        return new JSONObject().put("data", new JSONArray()
                .put(contextText)
                .put(JSONObject.NULL).put(new JSONArray()).put(false)
                .put(Math.max(64, maxNewTokens)).put(560).put(sysPrompt)
                .put(temperature).put(0.9).put(40).put(1.0));
    }

    /** error-Feld im Gradio-Data-Array ([{"content":"","error":"..."}]) oder null. */
    static String gradioInlineError(String data) {
        try {
            JSONArray arr = new JSONArray(data);
            if (arr.length() > 0 && arr.get(0) instanceof JSONObject) {
                JSONObject o = (JSONObject) arr.get(0);
                if (!o.isNull("error") && !o.optString("error", "").trim().isEmpty()) return o.optString("error");
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Uebersetzt die ZeroGPU-/Gradio-Fehler in deutliche deutsche Hinweise. */
    static String gradioErrorText(String raw) {
        String err = raw == null ? "" : raw;
        try { err = new JSONObject(raw).optString("error", raw); } catch (Exception ignored) { }
        if ("null".equals(err) || err.trim().isEmpty()) return "unbekannter Fehler im Space (event: error ohne Text)";
        String low = err.toLowerCase(Locale.GERMAN);
        if (low.contains("quota")) {
            String wait = "";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Try again in ([0-9:]+)").matcher(err);
            if (m.find()) wait = " Wieder frei in " + m.group(1) + " h.";
            return "anonymes HF-GPU-Kontingent erreicht (180 s/Tag pro IP)." + wait
                    + " Loesung: warten, anderes WLAN/Mobilfunk, oder gratis HF-Token hinterlegen (= mehr Kontingent).";
        }
        if (low.contains("no gpu was available")) return "auf dem HF-Space war kein GPU frei (Anonym-Warteschlange). Spater erneut oder HF-Token hinterlegen.";
        if (low.contains("illegal duration")) return "der HF-Space ist falsch konfiguriert (ZeroGPU illegal duration).";
        return shorten(err, 200);
    }

    /** Gradio-Ergebnisdata -> Text: [{"content":..}] | ["text"] | [[..]] | "text". */
    static String extractGradioText(String data) {
        try {
            JSONArray arr = new JSONArray(data);
            if (arr.length() == 0) return "Fehler (HF Space): leere Antwort";
            Object first = arr.get(0);
            if (first instanceof JSONObject) {
                JSONObject o = (JSONObject) first;
                if (!o.isNull("error") && !o.optString("error").isEmpty()) return "Fehler (HF Space): " + o.optString("error");
                String t = o.optString("content", null);
                if (t == null || t.isEmpty()) t = o.optString("text", null);
                if (t == null || t.isEmpty()) t = o.optString("reasoning", null);
                return t == null ? "Fehler (HF Space): Antwort ohne Text" : t;
            }
            if (first instanceof JSONArray) return extractGradioText(first.toString());
            return String.valueOf(first);
        } catch (Exception e) {
            return data == null ? "Fehler (HF Space): keine Daten" : data;
        }
    }

    // =====================================================================================
    // AGENT-MODUS (DESIGN.md §8): roher JSON-Aufruf mit Tool-Schemata – kein UI-Bezug,
    // von AgentLoop und SubagentManager über Engine genutzt. Nutzt bewusst dieselbe
    // execute()/ACTIVE_CALL-Registrierung wie der Chat, damit der Stop-Button auch
    // Agent-Anfragen wirklich abbricht. HTTP-/Protokollfehler kommen als {"_error": ...}
    // zurück (niemals als Exception).
    // =====================================================================================
    /** max_tokens für Agent-Anfragen (unabhängig vom Chat-Limit). */
    static final int AGENT_MAX_TOKENS = 4096;

    private static JSONObject agentError(String msg) {
        try { return new JSONObject().put("_error", msg == null ? "Unbekannter Fehler" : msg); }
        catch (JSONException e) { return new JSONObject(); }
    }

    /** OkHttp-Cancel erkennen (Sonderfall, damit der Stop-Button nicht als Fehler erscheint). */
    private static boolean isCancel(IOException e) {
        String m = e.getMessage();
        return m != null && m.toLowerCase(Locale.GERMAN).contains("cancel");
    }

    private static JSONObject cancelOrIo(IOException e) {
        return agentError(isCancel(e) ? "Abgebrochen" : ioError(e));
    }

    /** Protokoll-Mapping für den Agent: openai->"openai", anthropic/gemini nativ, Rest (uai/gradio/local) -> "text"-Fallback. */
    static String agentProtocol(String type) {
        if ("openai".equals(type) || "anthropic".equals(type) || "gemini".equals(type)) return type;
        return "text";
    }

    /** Engine für AgentLoop/SubagentManager: callSingleRaw + feste Protokoll-Kennung. */
    public static Engine engineFor(ModelCatalog.ModelEntry entry, Prefs prefs) {
        ProviderInfo info = infoForEntry(entry, prefs);
        final String protocol = agentProtocol(info == null ? "openai" : info.type);
        return new Engine() {
            @Override public JSONObject call(JSONArray messages, JSONArray tools) {
                return callSingleRaw(entry, prefs, messages, tools);
            }
            @Override public String protocol() { return protocol; }
        };
    }

    /**
     * Eine Agent-Anfrage: messages im offenen {role,content}-Format + tools als OpenAI-Schemata.
     * Antwort: kompletter Antwort-Body als JSONObject; Fehler als {"_error": "..."}.
     */
    public static JSONObject callSingleRaw(ModelCatalog.ModelEntry entry, Prefs prefs, JSONArray messages, JSONArray tools) {
        ProviderInfo info = infoForEntry(entry, prefs);
        if (info == null) return agentError("Provider nicht gefunden: " + (entry == null ? "?" : entry.provider));
        String key = keyFor(info.name, prefs);
        if (info.needsKey && key.isEmpty()) return agentError("Kein API-Key für " + info.name);
        JSONArray msgs = messages == null ? new JSONArray() : messages;
        String type = info.type;
        try {
            if ("gemini".equals(type)) return callGeminiAgent(info, key, msgs, tools, prefs);
            if ("anthropic".equals(type)) return callAnthropicAgent(info, key, msgs, tools, prefs);
            if ("local".equals(type)) return callLocalAgent(info, prefs, msgs);
            if ("uai".equals(type)) return callUaiAgent(info, key, prefs, msgs);
            if ("gradio".equals(type)) return callGradioAgent(info, key, prefs, msgs);
            return callOpenAIAgent(info, key, msgs, tools, prefs);
        } catch (Exception e) {
            return agentError("Agent-Aufruf fehlgeschlagen: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    // ---- package-private Body-Builder (reine JSON-Logik, damit JVM-Tests die Struktur prüfen) ----

    /** openai-kompatibel: {model, messages, temperature, max_tokens, tools}. */
    static JSONObject buildOpenAIAgentBody(String model, JSONArray messages, JSONArray tools, double temp, int maxTokens) throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model == null ? "" : model);
        body.put("messages", messages);
        body.put("temperature", temp);
        body.put("max_tokens", maxTokens);
        if (tools != null && tools.length() > 0) body.put("tools", tools);
        return body;
    }

    /** anthropic: system-Zeilen wandern ins "system"-Feld, tools als {name, description, input_schema}. */
    static JSONObject buildAnthropicAgentBody(String model, JSONArray messages, JSONArray tools, double temp, int maxTokens) throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model == null ? "" : model);
        body.put("max_tokens", maxTokens);
        body.put("temperature", Math.max(0, Math.min(1, temp)));   // Anthropic erlaubt nur 0..1
        StringBuilder sys = new StringBuilder();
        JSONArray msgs = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            if ("system".equals(m.optString("role"))) {
                if (sys.length() > 0) sys.append("\n\n");
                sys.append(m.optString("content", ""));
            } else {
                msgs.put(m);
            }
        }
        if (sys.length() > 0) body.put("system", sys.toString());
        body.put("messages", msgs);
        if (tools != null && tools.length() > 0) {
            JSONArray t = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                JSONObject fn = tool.optJSONObject("function");
                if (fn == null) fn = tool;   // tolerant gegen bereits abgeflachte Schemata
                JSONObject params = fn.optJSONObject("parameters");
                if (params == null) params = new JSONObject().put("type", "object").put("properties", new JSONObject());
                t.put(new JSONObject().put("name", fn.optString("name"))
                        .put("description", fn.optString("description", ""))
                        .put("input_schema", params));
            }
            body.put("tools", t);
        }
        return body;
    }

    /** gemini: messages -> contents (user/model), system -> system_instruction, tools als functionDeclarations. */
    static JSONObject buildGeminiAgentBody(JSONArray messages, JSONArray tools, double temp, int maxTokens) throws JSONException {
        JSONObject body = new JSONObject();
        JSONArray contents = new JSONArray();
        StringBuilder sys = new StringBuilder();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role");
            if ("system".equals(role)) {
                if (sys.length() > 0) sys.append("\n\n");
                sys.append(m.optString("content", ""));
                continue;
            }
            // FIX: Message mit "parts" (functionCall/functionResponse aus Tool-Runden) direkt
            // übernehmen – nur das content-Feld zu lesen würde die Parts verlieren. Rolle der
            // Tool-Runden ("model"/"user") ist bereits gemappt und wird unverändert genutzt.
            if (m.has("parts")) {
                contents.put(new JSONObject().put("role", role).put("parts", m.getJSONArray("parts")));
            } else {
                contents.put(new JSONObject().put("role", "assistant".equals(role) ? "model" : "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", m.optString("content", "")))));
            }
        }
        body.put("contents", contents);
        if (sys.length() > 0) body.put("system_instruction", new JSONObject()
                .put("parts", new JSONArray().put(new JSONObject().put("text", sys.toString()))));
        if (tools != null && tools.length() > 0) {
            JSONArray decls = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                JSONObject fn = tool.optJSONObject("function");
                if (fn == null) fn = tool;
                JSONObject params = fn.optJSONObject("parameters");
                if (params == null) params = new JSONObject().put("type", "object").put("properties", new JSONObject());
                decls.put(new JSONObject().put("name", fn.optString("name"))
                        .put("description", fn.optString("description", ""))
                        .put("parameters", params));
            }
            body.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", decls)));
        }
        body.put("generationConfig", new JSONObject().put("temperature", temp).put("maxOutputTokens", maxTokens));
        return body;
    }

    // ---- protokollspezifische Agent-Aufrufe ----

    private static JSONObject callOpenAIAgent(ProviderInfo info, String key, JSONArray messages, JSONArray tools, Prefs prefs) {
        String url = info.baseUrl;
        try {
            JSONObject body = buildOpenAIAgentBody(info.model, messages, tools, prefs.getTemperature(), AGENT_MAX_TOKENS);
            boolean stream = prefs.isStreaming() && (TEXT_CHUNK != null || SUB_TEXT_CHUNK != null);   // Agent-Antworten live streamen (Nutzerwunsch)
            if (stream) body.put("stream", true);
            Request.Builder b = new Request.Builder().url(url);
            if (key != null && !key.isEmpty()) b.addHeader("Authorization", "Bearer " + key);
            b.post(RequestBody.create(MediaType.parse("application/json"), body.toString()));
            try (Response r = execute(clientFor(url).newCall(b.build()))) {
                if (stream) {
                    String ct = r.header("Content-Type", "");
                    if (r.isSuccessful() && ct.contains("text/event-stream")) {
                        return readAgentSse(r);   // streamt Deltas an TEXT_CHUNK, liefert synthetisches Response-JSON
                    }
                    // Provider hat stream ignoriert -> normaler JSON-Pfad (Body ist kein SSE)
                }
                String json = readBodyCapped(r, 2_000_000);
                if (!r.isSuccessful()) return agentError("HTTP " + r.code() + ": " + shorten(json, 300));
                JSONObject obj = new JSONObject(json);
                if (obj.has("error") && !obj.has("choices")) return agentError(String.valueOf(obj.get("error")));
                return obj;
            }
        } catch (IOException e) {
            return cancelOrIo(e);
        } catch (Exception e) {
            return agentError("Parsing-Fehler: " + e.getMessage());
        }
    }

    /**
     * Agent-SSE-Stream: content-Deltas -> TEXT_CHUNK (live), tool_calls-Fragmente werden nach
     * Index zusammengeführt. Liefert ein synthetisches Response-JSON im Normalformat:
     * {"choices":[{"message":{"role":"assistant","content":..,"tool_calls":[..]}}]}
     * Abbruch: kein Sink aktiv (TEXT_CHUNK == null && SUB_TEXT_CHUNK == null) -> bisheriger Stand wird zurückgegeben.
     */
    private static JSONObject readAgentSse(Response r) throws IOException, org.json.JSONException {
        StringBuilder content = new StringBuilder();
        java.util.Map<Integer, JSONObject> toolAcc = new java.util.LinkedHashMap<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(r.body().byteStream(), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (TEXT_CHUNK == null && SUB_TEXT_CHUNK == null) break;   // Stop gedrückt (alle Sinks aus) -> Graceful-Abbruch
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if ("[DONE]".equals(payload) || payload.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(payload);
                    JSONArray choices = obj.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                    if (delta == null) continue;
                    String c = delta.optString("content", "");
                    if (!c.isEmpty()) {
                        if (content.length() < 2_000_000) {
                            content.append(c);
                            java.util.function.Consumer<String> tc = activeSink();   // aktiver Sink pro Delta (TEXT_CHUNK hat Vorrang)
                            if (tc != null) tc.accept(c);
                        }
                    }
                    JSONArray tcs = delta.optJSONArray("tool_calls");
                    if (tcs != null) mergeToolCallFragments(toolAcc, tcs);
                } catch (Exception ignored) { }   // kaputte Zeile überspringen
            }
        }
        // Synthetisches Response-JSON im Normalformat (kompatibel mit parseToolCalls/extractFinalText)
        JSONObject message = new JSONObject().put("role", "assistant");
        if (content.length() > 0) message.put("content", content.toString());
        if (!toolAcc.isEmpty()) {
            JSONArray tcs = new JSONArray();
            for (JSONObject t : toolAcc.values()) tcs.put(t);
            message.put("tool_calls", tcs);
            if (content.length() == 0) message.put("content", "");
        }
        JSONObject choice = new JSONObject().put("message", message);
        return new JSONObject().put("choices", new JSONArray().put(choice));
    }

    /** OpenAI-Streaming: tool_calls-Fragmente (nach index) in den Akkumulator mergen. */
    static void mergeToolCallFragments(java.util.Map<Integer, JSONObject> acc, JSONArray deltaToolCalls) throws JSONException {
        for (int i = 0; i < deltaToolCalls.length(); i++) {
            JSONObject frag = deltaToolCalls.optJSONObject(i);
            if (frag == null) continue;
            int idx = frag.has("index") ? frag.optInt("index") : acc.size();
            JSONObject accEntry = acc.get(idx);
            if (accEntry == null) {
                accEntry = new JSONObject()
                        .put("id", frag.optString("id", "call_" + idx))
                        .put("type", "function")
                        .put("function", new JSONObject().put("name", "").put("arguments", ""));
                acc.put(idx, accEntry);
            }
            if (frag.has("id") && !frag.optString("id", "").isEmpty()) accEntry.put("id", frag.optString("id"));
            JSONObject fn = frag.optJSONObject("function");
            if (fn != null) {
                JSONObject accFn = accEntry.optJSONObject("function");
                if (accFn == null) { accFn = new JSONObject(); accEntry.put("function", accFn); }
                String n = fn.optString("name", "");
                if (!n.isEmpty()) accFn.put("name", n);
                String args = fn.optString("arguments", "");
                if (!args.isEmpty()) accFn.put("arguments", accFn.optString("arguments", "") + args);
            }
        }
    }

    /** Akkumulator -> tool_calls-Array im Normalformat (sortiert nach Index). */
    static JSONArray toolCallsFromAcc(java.util.Map<Integer, JSONObject> acc) {
        JSONArray out = new JSONArray();
        List<Integer> keys = new ArrayList<>(acc.keySet());
        Collections.sort(keys);
        for (Integer k : keys) out.put(acc.get(k));
        return out;
    }

    /** Chat-Streaming Anthropic: SSE lesen (text_deltas live an TEXT_CHUNK) → Gesamttext. */
    static String anthropicChatText(java.io.Reader r) throws IOException, org.json.JSONException {
        return SubagentManager.extractFinalText("anthropic", readAnthropicAgentSse(r));
    }

    /** Chat-Streaming Gemini: SSE lesen (text-Parts live an TEXT_CHUNK) → Gesamttext. */
    static String geminiChatText(java.io.Reader r) throws IOException, org.json.JSONException {
        return SubagentManager.extractFinalText("gemini", readGeminiAgentSse(r));
    }

    // =====================================================================================
    // Anthropic-Agent-SSE (Live-Streaming, Fortsetzung der openai-SSE-Serie)
    // =====================================================================================

    /**
     * Anthropic-Streaming: data:-Zeilen mit content_block_delta (text_delta -> TEXT_CHUNK
     * live, input_json_delta -> Tool-JSON-Fragmente je content-Index) und content_block_start
     * (tool_use-Block öffnen). Liefert ein synthetisches Response-JSON im NON-Streaming-
     * Normalformat ({role, content:[text/tool_use-Blöcke], stop_reason}) – kompatibel mit
     * ToolRegistry.parseToolCalls("anthropic") und SubagentManager.extractFinalText.
     * Abbruch: kein Sink aktiv (TEXT_CHUNK == null && SUB_TEXT_CHUNK == null) -> bisheriger
     * Stand (wie readAgentSse). Kaputte/unbekannte Events werden übersprungen.
     */
    static JSONObject readAnthropicAgentSse(java.io.Reader r) throws IOException, JSONException {
        StringBuilder text = new StringBuilder();
        java.util.Map<Integer, JSONObject> toolAcc = new java.util.TreeMap<>();   // index -> {id,name,json}
        String stopReason = "end_turn";
        try (BufferedReader br = new BufferedReader(r)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (TEXT_CHUNK == null && SUB_TEXT_CHUNK == null) break;   // Stop gedrückt -> Graceful-Abbruch
                if (!line.startsWith("data:")) continue;                    // event:-/ Kommentar-Zeilen ignorieren
                String payload = line.substring(5).trim();
                if (payload.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(payload);
                    String type = obj.optString("type", "");
                    if ("content_block_delta".equals(type)) {
                        JSONObject delta = obj.optJSONObject("delta");
                        if (delta == null) continue;
                        String dt = delta.optString("type", "");
                        if ("text_delta".equals(dt)) {
                            String c = delta.optString("text", "");
                            if (!c.isEmpty() && text.length() < 2_000_000) {
                                text.append(c);
                                java.util.function.Consumer<String> tc = activeSink();
                                if (tc != null) tc.accept(c);
                            }
                        } else if ("input_json_delta".equals(dt)) {
                            int idx = obj.optInt("index", toolAcc.size());
                            JSONObject t = toolAcc.get(idx);
                            if (t != null) {
                                t.put("json", t.optString("json", "") + delta.optString("partial_json", ""));
                            }
                        }
                    } else if ("content_block_start".equals(type)) {
                        JSONObject cb = obj.optJSONObject("content_block");
                        if (cb != null && "tool_use".equals(cb.optString("type"))) {
                            int idx = obj.optInt("index", toolAcc.size());
                            toolAcc.put(idx, new JSONObject()
                                    .put("id", cb.optString("id", "toolu_" + idx))
                                    .put("name", cb.optString("name", ""))
                                    .put("json", ""));
                        }
                    } else if ("message_delta".equals(type)) {
                        JSONObject d = obj.optJSONObject("delta");
                        String sr = d == null ? null : d.optString("stop_reason", "");
                        if (sr != null && !sr.isEmpty()) stopReason = sr;
                    }
                } catch (Exception ignored) { }   // kaputte Zeile überspringen
            }
        }
        // Synthetisches Response-JSON im Anthropic-Normalformat
        JSONArray content = new JSONArray();
        if (text.length() > 0) content.put(new JSONObject().put("type", "text").put("text", text.toString()));
        for (JSONObject t : toolAcc.values()) {
            JSONObject input = new JSONObject();
            try {
                String j = t.optString("json", "").trim();
                if (!j.isEmpty()) input = new JSONObject(j);
            } catch (Exception ignored) { }   // unvollständiges Tool-JSON -> leeres input
            content.put(new JSONObject().put("type", "tool_use")
                    .put("id", t.optString("id")).put("name", t.optString("name")).put("input", input));
        }
        return new JSONObject().put("role", "assistant").put("content", content).put("stop_reason", stopReason);
    }

    // =====================================================================================
    // Gemini-Agent-SSE (Live-Streaming)
    // =====================================================================================

    /**
     * Gemini-Streaming (streamGenerateContent?alt=sse): data:-Zeilen mit
     * candidates[0].content.parts[] – text-Parts akkumulieren und live an TEXT_CHUNK,
     * functionCall-Parts ganz einsammeln (Gemini fragmentiert Tool-Calls nicht). Liefert ein
     * synthetisches Response-JSON im NON-Streaming-Normalformat
     * ({candidates:[{content:{parts:[{text},{functionCall}…]}}]}) – kompatibel mit
     * ToolRegistry.parseToolCalls("gemini") und SubagentManager.extractFinalText.
     * Abbruch wie readAgentSse: kein Sink aktiv -> bisheriger Stand.
     */
    static JSONObject readGeminiAgentSse(java.io.Reader r) throws IOException, JSONException {
        StringBuilder text = new StringBuilder();
        List<JSONObject> functionCalls = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(r)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (TEXT_CHUNK == null && SUB_TEXT_CHUNK == null) break;   // Stop gedrückt -> Graceful-Abbruch
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.isEmpty() || "[DONE]".equals(payload)) continue;
                try {
                    JSONObject obj = new JSONObject(payload);
                    JSONArray candidates = obj.optJSONArray("candidates");
                    if (candidates == null || candidates.length() == 0) continue;
                    JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                    JSONArray parts = content == null ? null : content.optJSONArray("parts");
                    if (parts == null) continue;
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part == null) continue;
                        if (part.has("text")) {
                            String c = part.optString("text", "");
                            if (!c.isEmpty() && text.length() < 2_000_000) {
                                text.append(c);
                                java.util.function.Consumer<String> tc = activeSink();
                                if (tc != null) tc.accept(c);
                            }
                        } else if (part.has("functionCall")) {
                            JSONObject fc = part.optJSONObject("functionCall");
                            if (fc != null) functionCalls.add(fc);
                        }
                    }
                } catch (Exception ignored) { }   // kaputte Zeile überspringen
            }
        }
        JSONArray outParts = new JSONArray();
        if (text.length() > 0) outParts.put(new JSONObject().put("text", text.toString()));
        for (JSONObject fc : functionCalls) outParts.put(new JSONObject().put("functionCall", fc));
        return new JSONObject().put("candidates", new JSONArray()
                .put(new JSONObject().put("content", new JSONObject().put("role", "model").put("parts", outParts))));
    }

    /** Gemini-Stream-URL: :generateContent -> :streamGenerateContent?alt=sse; ohne Suffix unverändert. */
    static String geminiStreamUrl(String url) {
        if (url != null && url.endsWith(":generateContent")) {
            return url.substring(0, url.length() - ":generateContent".length())
                    + ":streamGenerateContent?alt=sse";
        }
        return url;
    }

    private static JSONObject callAnthropicAgent(ProviderInfo info, String key, JSONArray messages, JSONArray tools, Prefs prefs) {
        try {
            JSONObject body = buildAnthropicAgentBody(info.model, messages, tools, prefs.getTemperature(), AGENT_MAX_TOKENS);
            boolean stream = prefs.isStreaming() && (TEXT_CHUNK != null || SUB_TEXT_CHUNK != null);   // Agent-Antworten live streamen
            if (stream) body.put("stream", true);
            Request.Builder b = new Request.Builder().url(info.baseUrl)
                    .addHeader("x-api-key", key)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()));
            try (Response r = execute(clientFor(info.baseUrl).newCall(b.build()))) {
                if (stream && r.isSuccessful() && r.header("Content-Type", "").contains("text/event-stream")) {
                    return readAnthropicAgentSse(new InputStreamReader(r.body().byteStream(),
                            java.nio.charset.StandardCharsets.UTF_8));   // streamt text_deltas live, liefert Normalformat
                }
                // Provider hat stream ignoriert -> normaler JSON-Pfad (Body ist kein SSE)
                String json = readBodyCapped(r, 2_000_000);
                if (!r.isSuccessful()) return agentError("HTTP " + r.code() + ": " + shorten(json, 300));
                return new JSONObject(json);
            }
        } catch (IOException e) {
            return cancelOrIo(e);
        } catch (Exception e) {
            return agentError("Anthropic Fehler: " + e.getMessage());
        }
    }

    private static JSONObject callGeminiAgent(ProviderInfo info, String key, JSONArray messages, JSONArray tools, Prefs prefs) {
        try {
            String base = info.baseUrl.replace("{model}", info.model == null || info.model.isEmpty() ? "gemini-2.5-flash" : info.model);
            JSONObject body = buildGeminiAgentBody(messages, tools, prefs.getTemperature(), AGENT_MAX_TOKENS);
            boolean stream = prefs.isStreaming() && (TEXT_CHUNK != null || SUB_TEXT_CHUNK != null);   // Agent-Antworten live streamen
            String url = stream ? geminiStreamUrl(base) : base;   // :generateContent -> :streamGenerateContent?alt=sse
            Request.Builder b = new Request.Builder().url(url).addHeader("x-goog-api-key", key)
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()));
            try (Response r = execute(clientFor(url).newCall(b.build()))) {
                if (stream && r.isSuccessful() && r.header("Content-Type", "").contains("text/event-stream")) {
                    return readGeminiAgentSse(new InputStreamReader(r.body().byteStream(),
                            java.nio.charset.StandardCharsets.UTF_8));   // streamt text-Parts live, liefert Normalformat
                }
                // Provider hat stream ignoriert -> normaler JSON-Pfad (Body ist kein SSE)
                String json = readBodyCapped(r, 2_000_000);
                if (!r.isSuccessful()) return agentError("HTTP " + r.code() + ": " + shorten(json, 300));
                return new JSONObject(json);
            }
        } catch (IOException e) {
            return cancelOrIo(e);
        } catch (Exception e) {
            return agentError("Parsing-Fehler: " + e.getMessage());
        }
    }

    /** llama.cpp (lokal): kein messages-Format – Fließtext-Fallback OHNE tools, Protokoll "text". */
    private static JSONObject callLocalAgent(ProviderInfo info, Prefs prefs, JSONArray messages) {
        try {
            StringBuilder prompt = new StringBuilder();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null) continue;
                String role = m.optString("role");
                String content = m.optString("content", "");
                if ("system".equals(role)) prompt.append(content).append("\n\n");
                else if ("user".equals(role)) prompt.append("User: ").append(content).append("\n");
                else prompt.append("Assistant: ").append(content).append("\n");
            }
            prompt.append("Assistant:");
            JSONObject payload = new JSONObject().put("prompt", prompt.toString())
                    .put("temperature", prefs.getTemperature()).put("n_predict", AGENT_MAX_TOKENS);
            Request req = new Request.Builder().url(info.baseUrl)
                    .post(RequestBody.create(MediaType.parse("application/json"), payload.toString())).build();
            try (Response r = execute(clientFor(info.baseUrl).newCall(req))) {
                String json = r.body().string();
                if (!r.isSuccessful()) return agentError("HTTP " + r.code() + ": " + shorten(json, 300));
                return textResult(new JSONObject(json).optString("content", ""));
            }
        } catch (IOException e) {
            return cancelOrIo(e);
        } catch (Exception e) {
            return agentError("Lokaler Fehler: " + e.getMessage());
        }
    }

    /** uncensored.ai (uai): Fließtext über die bestehende SSE-Logik, Protokoll "text". */
    private static JSONObject callUaiAgent(ProviderInfo info, String key, Prefs prefs, JSONArray messages) {
        try {
            Object[] flow = toChatFlow(messages);
            String text = callUncensoredAI(info.baseUrl, key, info.model, prefs,
                    (List<ChatMessage>) flow[0], (String) flow[1], (String) flow[2]);
            return textResult(text);
        } catch (Exception e) {
            return agentError("Fehler (Uncensored.ai): " + e.getMessage());
        }
    }

    /** HF-Space (gradio): Fließtext über die bestehende Space-Logik, Protokoll "text". */
    private static JSONObject callGradioAgent(ProviderInfo info, String key, Prefs prefs, JSONArray messages) {
        try {
            Object[] flow = toChatFlow(messages);
            String text = callGradio(info, key, prefs, (List<ChatMessage>) flow[0], (String) flow[1], (String) flow[2]);
            return textResult(text);
        } catch (Exception e) {
            return agentError("Fehler (HF Space): " + e.getMessage());
        }
    }

    /**
     * Interne {role,content}-Messages -> {history, userText, systemPrompt} für die
     * Fließtext-Protokolle (uai/gradio): letzte User-Nachricht wird als userText abgetrennt.
     */
    private static Object[] toChatFlow(JSONArray messages) {
        List<ChatMessage> history = new ArrayList<>();
        StringBuilder sys = new StringBuilder();
        String userText = "";
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role");
            String content = m.optString("content", "");
            if ("system".equals(role)) {
                if (sys.length() > 0) sys.append("\n\n");
                sys.append(content);
            } else {
                history.add(new ChatMessage("assistant".equals(role)
                        ? ChatMessage.TYPE_ASSISTANT : ChatMessage.TYPE_USER, content, false));
            }
        }
        for (int i = history.size() - 1; i >= 0; i--) {
            if (history.get(i).type == ChatMessage.TYPE_USER) {
                userText = history.remove(i).text;
                break;
            }
        }
        return new Object[]{history, userText, sys.toString()};
    }

    /** Fließtext-Antwort -> {"content": t}; Fehlermeldungen der Chat-Pfade werden zu _error. */
    static JSONObject textResult(String t) {
        if (t == null) return agentError("Keine Antwort vom Modell");
        // FIX: nur die GENAUEN eigenen Fehler-Präfixe – "Kein " allein false-positive bei
        // echten Antworten wie "Kein Problem, ...". Eigene Formate: "Kein API-Key für X",
        // "Kein gueltiger Key: ...", "Fehler ...", "Verbindungsfehler: ...",
        // "Proxy nicht erreichbar: ...", "Lokaler Fehler: ...", "Parsing-Fehler: ...",
        // "Unbekannter Fehler".
        if (t.startsWith("Fehler") || t.startsWith("Verbindungsfehler") || t.startsWith("Proxy nicht erreichbar")
                || t.startsWith("Lokaler Fehler") || t.startsWith("Kein API-Key für ")
                || t.startsWith("Kein gueltiger Key: ") || t.startsWith("Parsing-Fehler")
                || t.startsWith("Unbekannter Fehler")) {
            return agentError(t);
        }
        try { return new JSONObject().put("content", t); } catch (JSONException e) { return new JSONObject(); }
    }

    // ---- Bildgenerierung: OpenAI DALL-E 3 UND Google Imagen 3 (Imagen war vorher nur eine Fehlermeldung) ----

    public static Result generateImage(String provider, Prefs prefs, String prompt) {
        return generateImage(getProviderInfo(provider, prefs), prefs, prompt);
    }

    private static Result generateImage(ProviderInfo info, Prefs prefs, String prompt) {
        if (info == null) return new Result("Provider nicht gefunden", "", true);
        String provider = info.name;
        String key = keyFor(provider, prefs);
        if (info.needsKey && key.isEmpty()) return new Result("Kein API-Key für "+provider, provider, true);
        try {
            if ("OpenAI".equals(provider) || info.baseUrl.contains("api.openai.com")) return callDalle3(key, prompt, info.baseUrl);
            if ("gemini".equals(info.type)) return callImagen(key, prompt, info.model);
            return new Result("Bildgenerierung für " + provider + " ist noch nicht implementiert.", provider, true);
        } catch (Exception e) {
            return new Result("Bild-Fehler: " + e.getMessage(), provider, true);
        }
    }

    private static Result callDalle3(String key, String prompt, String chatUrl) throws IOException, JSONException {
        // /chat/completions -> /images/generations (funktioniert auch mit Override-URL)
        String imgUrl = chatUrl.endsWith("/chat/completions")
                ? chatUrl.substring(0, chatUrl.length() - "/chat/completions".length()) + "/images/generations"
                : "https://api.openai.com/v1/images/generations";
        JSONObject body = new JSONObject();
        body.put("model", "dall-e-3");
        body.put("prompt", prompt);
        body.put("n", 1);
        body.put("size", "1024x1024");
        body.put("response_format", "b64_json");
        Request req = new Request.Builder().url(imgUrl)
                .addHeader("Authorization", "Bearer " + key)
                .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                .build();
        try (Response r = execute(clientFor(imgUrl).newCall(req))) {
            String json = r.body().string();
            if (!r.isSuccessful()) return new Result("Fehler "+r.code()+": "+json, "OpenAI", true);
            JSONObject obj = new JSONObject(json);
            JSONArray data = obj.getJSONArray("data");
            if (data.length() == 0) return new Result("Kein Bild erhalten", "OpenAI", true);
            String b64 = data.getJSONObject(0).getString("b64_json");
            Result res = new Result("🖼️ Bild erzeugt (DALL-E 3)", "OpenAI", false);
            res.isImage = true;
            res.imageBytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return res;
        }
    }

    // FIX (verifiziert gegen Google-Doku): Imagen laeuft ueber :predict mit instances/parameters,
    // NICHT ueber :generateContent - das vorherige Format war schlicht falsch und haette immer
    // einen Fehler zurueckgegeben. Modellname jetzt auch korrekt versioniert (imagen-3.0-generate-002).
    private static Result callImagen(String key, String prompt, String model) throws IOException, JSONException {
        String m = (model == null || model.isEmpty() || !model.startsWith("imagen")) ? "imagen-3.0-generate-002" : model;
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":predict?key=" + key;
        JSONObject instance = new JSONObject();
        instance.put("prompt", prompt);
        JSONObject parameters = new JSONObject();
        parameters.put("sampleCount", 1);
        JSONObject body = new JSONObject();
        body.put("instances", new JSONArray().put(instance));
        body.put("parameters", parameters);
        Request req = new Request.Builder().url(url)
                .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                .build();
        try (Response r = execute(CLIENT.newCall(req))) {
            String json = r.body().string();
            if (!r.isSuccessful()) return new Result("Fehler "+r.code()+": "+json, "Google", true);
            JSONObject obj = new JSONObject(json);
            JSONArray predictions = obj.optJSONArray("predictions");
            if (predictions == null || predictions.length() == 0) return new Result("Keine Bild erhalten", "Google", true);
            String b64 = predictions.getJSONObject(0).getString("bytesBase64Encoded");
            Result res = new Result("🖼️ Bild erzeugt (Imagen 3)", "Google", false);
            res.isImage = true;
            res.imageBytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return res;
        }
    }
}
