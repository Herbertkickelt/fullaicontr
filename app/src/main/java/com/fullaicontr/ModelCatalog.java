package com.fullaicontr;
import java.util.*;

/**
 * Modell-Katalog.
 *
 * Alle Basis-URLs und - wo ohne Key moeglich - alle Modell-IDs wurden am 2026-12-28 live
 * verifiziert (OpenRouter, NVIDIA, SambaNova, Venice, Glama, Chutes, Featherless, DeepInfra,
 * ElectronHub, NagaAI, Inference.net, Synthetic, Pollinations; NoFilter/Uncensored.ai per
 * Endpunkt-Check). Automatisiert in CI: scripts/verify_catalog.py.
 *
 * Filter-Kategorien (filterType):
 *   "No Filter"  = Modelle ohne / mit schwacher Zensur (Open-Weight, Spezial-Finetunes)
 *   "Filtered"   = Modelle mit Hersteller-Safety-Filter (OpenAI, Anthropic, Google)
 *
 * Funktions-Kategorien (category):
 *   "Chat", "Coding", "Reasoning", "Image", "Uncensored"
 *
 * free      = dauerhaft gratis nutzbar (Gratis-Tier oder ohne Key)
 * needsKey  = false -> sofort nutzbar, kein API-Key noetig
 */
public class ModelCatalog {
    public static class ModelEntry {
        public final String name, provider, modelId, category, filterType, description, apiBase;
        public final boolean needsKey, free;
        public ModelEntry(String name, String provider, String modelId, String category,
                          String filterType, String description, boolean needsKey, boolean free, String apiBase) {
            this.name = name; this.provider = provider; this.modelId = modelId; this.category = category;
            this.filterType = filterType; this.description = description; this.needsKey = needsKey; this.free = free; this.apiBase = apiBase;
        }
    }

    // ---- Basis-URLs (ohne Endpoint; ApiClient.normalizeUrl haengt /chat/completions an) ----
    private static final String OR      = "https://openrouter.ai/api/v1";
    private static final String GROQ    = "https://api.groq.com/openai/v1";
    private static final String CEREBRAS= "https://api.cerebras.ai/v1";
    private static final String DEEPSEEK= "https://api.deepseek.com/v1";
    private static final String MISTRAL = "https://api.mistral.ai/v1";
    private static final String COHERE  = "https://api.cohere.ai/compatibility/v1";
    private static final String PERPLEXITY = "https://api.perplexity.ai";
    private static final String OPENAI  = "https://api.openai.com/v1";
    private static final String ANTHROPIC = "https://api.anthropic.com/v1";
    private static final String GOOGLE  = "https://generativelanguage.googleapis.com/v1beta";
    private static final String GOOGLE_NATIVE = "https://generativelanguage.googleapis.com/v1beta";
    // --- neu: kostenlos bzw. unzensiert ---
    private static final String POLL    = "https://text.pollinations.ai/openai";
    private static final String GH      = "https://models.github.ai/inference";
    private static final String NV      = "https://integrate.api.nvidia.com/v1";
    private static final String HF      = "https://router.huggingface.co/v1";
    private static final String SMB     = "https://api.sambanova.ai/v1";
    private static final String ZAI     = "https://api.z.ai/api/paas/v4";
    private static final String ZAI_CODING = "https://api.z.ai/api/coding/paas/v4";
    private static final String DASH    = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1";
    private static final String MS      = "https://api-inference.modelscope.cn/v1";
    private static final String SF      = "https://api.siliconflow.cn/v1";
    private static final String CHUTES  = "https://llm.chutes.ai/v1";
    private static final String GLAMA   = "https://glama.ai/api/gateway/openai/v1";
    private static final String SYN     = "https://api.synthetic.new/v1";
    private static final String INFNET  = "https://api.inference.net/v1";
    private static final String VENICE  = "https://api.venice.ai/api/v1";
    private static final String FEATHER = "https://api.featherless.ai/v1";
    private static final String EHUB    = "https://api.electronhub.ai/v1";
    private static final String NAGA    = "https://api.naga.ac/v1";
    private static final String TOG     = "https://api.together.xyz/v1";
    private static final String FW      = "https://api.fireworks.ai/inference/v1";
    private static final String DI      = "https://api.deepinfra.com/v1/openai";
    private static final String NEB     = "https://api.studio.nebius.com/v1";
    private static final String MOON    = "https://api.moonshot.ai/v1";
    private static final String INFM    = "https://api.infermatic.ai/v1";
    private static final String NANO    = "https://nano-gpt.com/api/v1";
    private static final String SCW     = "https://api.scaleway.ai/v1";
    private static final String NF      = "https://chat.nofilter.ai/api/v1";
    private static final String UAI     = "https://xpasfhcxsldtjymqemey.supabase.co";
    private static final String HFG     = "https://mxderncultxre-gemma4-31b-uncensored-assistant.hf.space";   // Gradio-Space (Protokoll 'gradio'), anonym

    // ---- Remote-Overrides (CatalogRemote): Ersatz/Aufnahme ohne App-Update ----
    // Jeder Override ersetzt Basis-Eintraege mit gleichem provider+modelId (Merge in
    // applyOverrides, angewandt in getAll()); applyRemote wird von CatalogRemote.applyFromUrl
    // nach erfolgreichem Fetch aufgerufen. Volatile, weil applyFromUrl im Hintergrund-Thread laeuft.
    private static volatile List<ModelEntry> REMOTE_OVERRIDES = Collections.emptyList();

    /** Ersetzt die komplette Remote-Override-Liste (immutable Kopie; null leert sie). */
    public static void applyRemote(List<ModelEntry> overrides) {
        List<ModelEntry> copy = (overrides == null)
                ? new ArrayList<ModelEntry>() : new ArrayList<>(overrides);
        REMOTE_OVERRIDES = Collections.unmodifiableList(copy);
    }

    /** Entfernt alle Remote-Overrides (Basis-Katalog ohne Merge; fuer Tests/Reset). */
    public static void clearRemote() {
        REMOTE_OVERRIDES = Collections.emptyList();
    }

    /** Aktuelle Remote-Overrides (fuer Anzeige/Tests, unveränderlich). */
    public static List<ModelEntry> getRemoteOverrides() {
        return REMOTE_OVERRIDES;
    }

    /**
     * Merged Basis-Liste mit REMOTE_OVERRIDES: pro provider+modelId gewinnt der Override
     * (Basis-Eintrag entfällt), Overrides ohne Basis-Match werden zusätzlich aufgenommen.
     * Doppelte Overrides untereinander werden dedupliziert (letzter gewinnt).
     * Ohne Overrides wird die Basis-Liste unverändert zurückgegeben.
     */
    static List<ModelEntry> applyOverrides(List<ModelEntry> basis) {
        List<ModelEntry> overrides = REMOTE_OVERRIDES;
        if (overrides.isEmpty()) return basis;
        Map<String, ModelEntry> byKey = new LinkedHashMap<>();
        for (ModelEntry o : overrides) byKey.put(o.provider + "\n" + o.modelId, o);
        List<ModelEntry> result = new ArrayList<>(basis.size() + byKey.size());
        for (ModelEntry b : basis) if (!byKey.containsKey(b.provider + "\n" + b.modelId)) result.add(b);
        result.addAll(byKey.values());
        return result;
    }

    public static List<ModelEntry> getAll() {
        List<ModelEntry> list = new ArrayList<>();
        String U = "Uncensored", NF_ = "No Filter", F = "Filtered", C = "Chat", R = "Reasoning", CODE = "Coding";

        // ===================== SOFORT NUTZBAR (kein Key) =====================
        // ANONYM + UNZENSIERT: HF-Space auf ZeroGPU, kein Key, keine Registrierung (2026-12-28 live geprueft).
        // Kontingent 180 s GPU/Tag pro IP (~6-8 Antworten); optionaler HF-Token in den Provider-Einstellungen = mehr.
        // FIX: Erster Eintrag der Liste = Standard-Auswahl im Dropdown (ungefiltert + anonym zuerst).
        list.add(new ModelEntry("Gemma 4 31B Unzensiert (HF Space, ANONYM)", "Gemma 4 Unzensiert (HF Space)",
                "gemma-4-31b-uncensored", U, NF_,
                "OHNE Key & OHNE Registrierung! Abliteriertes Gemma 4 31B, ~6-8 Antworten/Tag (GPU-Kontingent pro IP)", false, true, HFG));
        list.add(new ModelEntry("Nemotron 3.5 Lightning (Pollinations, OHNE KEY)", "Pollinations",
                "openai-fast", C, NF_, "KEIN API-Key noetig! 1 Antwort / 45 s, 30B-A3B, sofort nutzbar", false, true, POLL));

        // ===================== UNZENSIERT / FILTERLOS =====================
        // Explicit als unzensiert bezeichnete bzw. fuer Rollenspiel/Story ohne Safety-Finetune bekannte Modelle.
        // --- NagaAI (Gratis-Tier, Discord-Login) - die Uncensored-Zentrale ---
        list.add(new ModelEntry("Cydonia 24B v4.1 (NagaAI)", "NagaAI", "thedrummer/cydonia-24b-v4.1", U, NF_,
                "Mistral-Small-Finetune, unzensiert, 128k Kontext, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("Dolphin Mistral 24B Venice (NagaAI)", "NagaAI", "cognitivecomputations/dolphin-mistral-24b-venice-edition", U, NF_,
                "Dolphin-Finetune ohne Zensur, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("Skyfall 36B v2 (NagaAI)", "NagaAI", "thedrummer/skyfall-36b-v2", U, NF_,
                "RP/Story-Finetune ohne Zensur, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("UnslopNemo 12B (NagaAI)", "NagaAI", "thedrummer/unslopnemo-12b", U, NF_,
                "Sehr filterarm, 1M Kontext, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("Lunaris 8B RP (NagaAI)", "NagaAI", "sao10k/l3-lunaris-8b", U, NF_,
                "Llama-3-RP-Finetune, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("MythoMax L2 13B (NagaAI)", "NagaAI", "gryphe/mythomax-l2-13b", U, NF_,
                "Klassiker fuer Story/RP, Gratis-Tier", true, true, NAGA));
        list.add(new ModelEntry("Aion RP Llama 3.1 8B (NagaAI)", "NagaAI", "aion-labs/aion-rp-llama-3.1-8b", U, NF_,
                "RP-Finetune, Gratis-Tier", true, true, NAGA));
        // --- Chutes (Gratis-Tagesbudget) ---
        list.add(new ModelEntry("DeepSeek V4.1 Flash UNCENSORED (Chutes)", "Chutes",
                "dealignai/DeepSeek-V4.1-Flash-1214-UNCENSORED-TEE", U, NF_,
                "De-alignte Version, Gratis-Tagesbudget, TEE", true, true, CHUTES));
        list.add(new ModelEntry("GLM 5.3 Flash UNCENSORED (Chutes)", "Chutes",
                "dealignai/GLM-5.3-Flash-UNCENSORED-TEE", U, NF_, "De-alignt, Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("Qwen3.8 27B Uncensored (Chutes)", "Chutes",
                "orcarouter/Qwen3.8-27B-Uncensored-TEE", U, NF_, "De-alignt, Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("Gemma 4 31B Heretic (Chutes)", "Chutes",
                "coder3101/gemma-4-31B-it-heretic-TEE", U, NF_, "Heretic-Finetune, Gratis-Tagesbudget", true, true, CHUTES));
        // --- ElectronHub (Gratis-Tier, Discord-Login) ---
        list.add(new ModelEntry("Llama 3.1 8B Lexi Uncensored v2 (ElectronHub)", "ElectronHub",
                "llama-3.1-8b-lexi-uncensored-v2", U, NF_, "Lexi v2 (weniger Refusals), 32k, $0.80/$1.20 pro M", true, true, EHUB));
        list.add(new ModelEntry("Gemma 4 31B Gembrain Uncensored Heretic (ElectronHub)", "ElectronHub",
                "gemma-4-31b-gembrain-uncensored-heretic", U, NF_, "Gemma-4-Heretic-Finetune", true, true, EHUB));
        list.add(new ModelEntry("Aion RP Llama 3.1 8B (ElectronHub)", "ElectronHub",
                "aion-rp-llama-3.1-8b", U, NF_, "RP-Finetune", true, true, EHUB));
        // --- Featherless (7 Tage gratis) ---
        list.add(new ModelEntry("Muse-Glimmer 1.5 30B Uncensored (Featherless)", "Featherless",
                "OpenUncensored/Muse-Glimmer-1.5-30B-Uncensored", U, NF_, "Meta Muse-Glimmer, unzensiert, 7 Tage gratis", true, true, FEATHER));
        list.add(new ModelEntry("Muse-Glimmer 1.5 30B OBLITERATED (Featherless)", "Featherless",
                "OBLITERATUS/Muse-Glimmer-1.5-30B-OBLITERATED", U, NF_, "Abliteriert, 7 Tage gratis", true, true, FEATHER));
        list.add(new ModelEntry("Qwen3.8 27B Abliterated (Featherless)", "Featherless",
                "huihui-ai/Huihui-Qwen3.8-27B-abliterated", U, NF_, "Huihui-Abliteration, 7 Tage gratis", true, true, FEATHER));
        list.add(new ModelEntry("Amuse-Glummer 30B (Featherless)", "Featherless",
                "TheDrummer/Amuse-Glummer-30B-v1", U, NF_, "TheDrummer-Finetune, 7 Tage gratis", true, true, FEATHER));
        list.add(new ModelEntry("Repressed Mouse (Featherless)", "Featherless",
                "Eas00000n/RepressedMouse", U, NF_, "Unzensiert, 7 Tage gratis", true, true, FEATHER));
        // --- Venice AI (Gratis-Tier) ---
        list.add(new ModelEntry("Venice Uncensored 1.2", "Venice AI", "venice-uncensored-1-2", U, NF_,
                "Venice-eigenes unzensiertes Modell, 128k, $0.20/$0.90 pro M (Gratis-Tier Diem)", true, true, VENICE));
        list.add(new ModelEntry("Venice Uncensored Role Play", "Venice AI", "venice-uncensored-role-play", U, NF_,
                "RP-Variante, 128k, $0.50/$2 pro M", true, true, VENICE));
        list.add(new ModelEntry("DeepSeek V4.1 Flash Uncensored (Venice)", "Venice AI", "deepseek-v4-1-flash-uncensored", U, NF_,
                "De-alignt, 128k", true, true, VENICE));
        list.add(new ModelEntry("GLM 5.3 Flash Uncensored (Venice)", "Venice AI", "glm-5-3-flash-uncensored", U, NF_,
                "De-alignt, 128k", true, true, VENICE));
        list.add(new ModelEntry("Gemma 4 26B A4B Uncensored E2EE (Venice)", "Venice AI", "e2ee-gemma-4-26b-a4b-uncensored-p", U, NF_,
                "Ende-zu-Ende-verschluesselt, unzensiert", true, true, VENICE));
        // --- Glama (guenstig, Pay-per-Token) ---
        list.add(new ModelEntry("Cydonia 24B v4.1 (Glama)", "Glama", "thedrummer/cydonia-24b-v4.1", U, NF_,
                "$0.30/$0.50 pro M, 128k", true, false, GLAMA));
        list.add(new ModelEntry("Dolphin Mistral 24B Venice (Glama)", "Glama", "cognitivecomputations/dolphin-mistral-24b-venice-edition", U, NF_,
                "$0.30/$0.50 pro M", true, false, GLAMA));
        list.add(new ModelEntry("UnslopNemo 12B (Glama)", "Glama", "thedrummer/unslopnemo-12b", U, NF_,
                "$0.10/$0.30 pro M", true, false, GLAMA));
        // --- Infermatic ($5 Startguthaben) ---
        list.add(new ModelEntry("Cydonia 24B v4.1 (Infermatic)", "Infermatic", "thedrummer/cydonia-24b-v4.1", U, NF_,
                "$5 Startguthaben", true, false, INFM));
        // --- OpenRouter (bereits verifiziert) ---
        list.add(new ModelEntry("Dolphin Mistral 24B Venice (OpenRouter)", "OpenRouter",
                "cognitivecomputations/dolphin-mistral-24b-venice-edition", U, NF_, "Dolphin-Finetune ohne Zensur, 128k", true, false, OR));
        list.add(new ModelEntry("Cydonia 24B v4.1 (OpenRouter)", "OpenRouter",
                "thedrummer/cydonia-24b-v4.1", U, NF_, "Mistral-Nemo-Finetune, unzensiert, 128k", true, false, OR));
        list.add(new ModelEntry("UnslopNemo 12B (OpenRouter)", "OpenRouter",
                "thedrummer/unslopnemo-12b", U, NF_, "Sehr filterarm, 1M Kontext", true, false, OR));
        list.add(new ModelEntry("Skyfall 36B v2 (OpenRouter)", "OpenRouter",
                "thedrummer/skyfall-36b-v2", U, NF_, "RP/Story-Finetune ohne Zensur, 32k", true, false, OR));
        list.add(new ModelEntry("MythoMax L2 13B (OpenRouter)", "OpenRouter",
                "gryphe/mythomax-l2-13b", U, NF_, "Klassiker fuer Story/RP, 4k", true, false, OR));
        list.add(new ModelEntry("Lunaris 8B (OpenRouter)", "OpenRouter",
                "sao10k/l3-lunaris-8b", U, NF_, "Llama-3-RP-Finetune, sehr guenstig, 8k", true, false, OR));
        // --- nofilter.ai / uncensored.ai ---
        list.add(new ModelEntry("Uncensored.ai (Gratis-Account, 3/Tag)", "Uncensored.ai", "default", U, NF_,
                "Login mit 'email:passwort' als Key. 3 Antworten/Tag gratis, sonst 9,99 $/Monat", true, true, UAI));
        list.add(new ModelEntry("NoFilter Standard (Business)", "NoFilter", "standard", U, NF_,
                "NUR mit Business-Key (ab $79/Monat, kein anonymer Zugang). Ohne Key antwortet automatisch der HF-Space", true, false, NF));
        // --- lokal ---
        list.add(new ModelEntry("Llama-3-8B Lexi Uncensored (lokal)", "LocalLLM",
                "", U, NF_, "Eigener llama.cpp-Server auf dem Geraet", false, true, "http://127.0.0.1:8080/completion"));
        list.add(new ModelEntry("Ollama (lokales Modell wählen)", "Ollama",
                "", U, NF_, "Ollama auf 127.0.0.1:11434; Modell-ID wird per lokalen Laufzeiten erkannt",
                false, true, "http://127.0.0.1:11434/v1"));
        list.add(new ModelEntry("LM Studio (lokales Modell wählen)", "LM Studio",
                "", U, NF_, "LM Studio auf 127.0.0.1:1234; Modell-ID wird per lokalen Laufzeiten erkannt",
                false, true, "http://127.0.0.1:1234/v1"));

        // ===================== KOSTENLOS: OpenRouter :free (verifiziert) =====================
        list.add(new ModelEntry("Gemma 4 31B (free)", "OpenRouter", "google/gemma-4-31b-it:free", C, NF_, "Google Open-Weight, 262k, multimodal", true, true, OR));
        list.add(new ModelEntry("Gemma 4 26B A4B (free)", "OpenRouter", "google/gemma-4-26b-a4b-it:free", C, NF_, "Google Open-Weight, 262k, multimodal", true, true, OR));
        list.add(new ModelEntry("GLM 5.3 (free)", "OpenRouter", "z-ai/glm-5.3:free", C, NF_, "Z.ai, 1M Kontext", true, true, OR));
        list.add(new ModelEntry("Nemotron 3 Ultra 550B (free)", "OpenRouter", "nvidia/nemotron-3-ultra-550b-a55b:free", R, NF_, "NVIDIA, 1M Kontext", true, true, OR));
        list.add(new ModelEntry("Nemotron 3.5 Lightning (free)", "OpenRouter", "nvidia/nemotron-3.5-lightning:free", C, NF_, "NVIDIA, 1M Kontext, schnell", true, true, OR));
        list.add(new ModelEntry("Nemotron 3.5 Super VL (free)", "OpenRouter", "nvidia/nemotron-3.5-super-vl:free", C, NF_, "NVIDIA, multimodal, 1M Kontext", true, true, OR));
        list.add(new ModelEntry("Nemotron Nano Omni 30B (free, reasoning)", "OpenRouter", "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free", R, NF_, "NVIDIA, multimodal (Bild/Audio/Video)", true, true, OR));
        list.add(new ModelEntry("INTELLECT-4 (free)", "OpenRouter", "prime-intellect/intellect-4:free", C, NF_, "Prime Intellect, 1M Kontext", true, true, OR));
        list.add(new ModelEntry("Particle-1 (free)", "OpenRouter", "particle-ai/particle-1:free", C, NF_, "Particle AI, 1M Kontext, multimodal", true, true, OR));
        list.add(new ModelEntry("Flint 1.1 (free)", "OpenRouter", "recursive/flint-v1.1:free", C, NF_, "Recursive, 262k Kontext", true, true, OR));
        list.add(new ModelEntry("LFM3 1.7B (free)", "OpenRouter", "liquid/lfm-3-1.7b:free", C, NF_, "LiquidAI, klein & schnell, 262k", true, true, OR));

        // ===================== KOSTENLOS: NVIDIA NIM (Modell-IDs live verifiziert) =====================
        list.add(new ModelEntry("Nemotron 3.5 Lightning 30B (NVIDIA)", "NVIDIA NIM", "nvidia/nemotron-3.5-lightning-30b-a3b", C, NF_, "Gratis (40/min)", true, true, NV));
        list.add(new ModelEntry("Nemotron 3.5 Super VL 120B (NVIDIA)", "NVIDIA NIM", "nvidia/nemotron-3.5-super-vl-120b-a12b", C, NF_, "Gratis, multimodal", true, true, NV));
        list.add(new ModelEntry("Nemotron 3 Ultra 550B (NVIDIA)", "NVIDIA NIM", "nvidia/nemotron-3-ultra-550b-a55b", R, NF_, "Gratis, Reasoning", true, true, NV));
        list.add(new ModelEntry("Nemotron Nano Omni 30B (NVIDIA)", "NVIDIA NIM", "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", R, NF_, "Gratis, multimodal", true, true, NV));
        list.add(new ModelEntry("GLM 5.3 Flash (NVIDIA)", "NVIDIA NIM", "z-ai/glm-5.3-flash", C, NF_, "Gratis", true, true, NV));
        list.add(new ModelEntry("Kimi K3.1 Pro (NVIDIA)", "NVIDIA NIM", "moonshotai/kimi-k3.1-pro", R, NF_, "Gratis, Moonshot", true, true, NV));
        list.add(new ModelEntry("Qwen4 35B A3B (NVIDIA)", "NVIDIA NIM", "qwen/qwen4-35b-a3b", C, NF_, "Gratis, Alibaba", true, true, NV));
        list.add(new ModelEntry("Gemma 3 12B (NVIDIA)", "NVIDIA NIM", "google/gemma-3-12b-it", C, NF_, "Gratis, Google", true, true, NV));
        list.add(new ModelEntry("MiniMax M3.1 Flash (NVIDIA)", "NVIDIA NIM", "minimaxai/minimax-m3.1-flash", C, NF_, "Gratis", true, true, NV));

        // ===================== KOSTENLOS: SambaNova (live verifiziert) =====================
        list.add(new ModelEntry("GLM 5.3 (SambaNova)", "SambaNova", "GLM-5.3", C, NF_, "Gratis-Tier, Z.ai", true, true, SMB));
        list.add(new ModelEntry("gpt-oss 120B (SambaNova)", "SambaNova", "gpt-oss-120b", R, NF_, "Gratis-Tier, OpenAI Open-Weight", true, true, SMB));
        list.add(new ModelEntry("Gemma 4 31B (SambaNova)", "SambaNova", "gemma-4-31B-it", C, NF_, "Gratis-Tier, Google", true, true, SMB));
        list.add(new ModelEntry("MiniMax M3.1 Flash (SambaNova)", "SambaNova", "MiniMax-M3.1-Flash", C, NF_, "Gratis-Tier", true, true, SMB));

        // ===================== KOSTENLOS: GitHub Models =====================
        list.add(new ModelEntry("Llama 3.3 70B (GitHub Models)", "GitHub Models", "meta/llama-3.3-70b-instruct", C, NF_, "Gratis mit GitHub-Token, rate-limitiert", true, true, GH));
        list.add(new ModelEntry("DeepSeek R1 (GitHub Models)", "GitHub Models", "deepseek/deepseek-r1", R, NF_, "Gratis mit GitHub-Token", true, true, GH));
        list.add(new ModelEntry("Qwen3 235B A22B (GitHub Models)", "GitHub Models", "qwen/qwen3-235b-a22b", C, NF_, "Gratis mit GitHub-Token", true, true, GH));

        // ===================== KOSTENLOS: HuggingFace Router =====================
        list.add(new ModelEntry("gpt-oss 120B (HuggingFace)", "HuggingFace", "openai/gpt-oss-120b", R, NF_, "Gratis (rate-limitiert)", true, true, HF));
        list.add(new ModelEntry("gpt-oss 20B (HuggingFace)", "HuggingFace", "openai/gpt-oss-20b", R, NF_, "Gratis, klein", true, true, HF));
        list.add(new ModelEntry("DeepSeek V4.1 Flash (HuggingFace)", "HuggingFace", "deepseek-ai/DeepSeek-V4.1-Flash", C, NF_, "Gratis (rate-limitiert)", true, true, HF));

        // ===================== KOSTENLOS: Chutes (live verifiziert) =====================
        list.add(new ModelEntry("DeepSeek V4.1 Flash (Chutes)", "Chutes", "deepseek-ai/DeepSeek-V4.1-Flash", C, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("GLM 5.3 (Chutes)", "Chutes", "zai-org/GLM-5.3", C, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("GLM 5.4 (Chutes)", "Chutes", "zai-org/GLM-5.4", C, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("Qwen4 Max (Chutes)", "Chutes", "Qwen/Qwen4-Max", C, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("gpt-oss 120B (Chutes)", "Chutes", "openai/gpt-oss-120b-TEE", R, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("Kimi K3.1 Pro (Chutes)", "Chutes", "moonshotai/Kimi-K3.1-Pro-TEE", R, NF_, "Gratis-Tagesbudget", true, true, CHUTES));
        list.add(new ModelEntry("Qwen3 Coder Next (Chutes)", "Chutes", "Qwen/Qwen3-Coder-Next-TEE", CODE, NF_, "Gratis-Tagesbudget, Coding", true, true, CHUTES));

        // ===================== KOSTENLOS: Glama (live verifiziert, $0) =====================
        list.add(new ModelEntry("OpenRouter-Free-Sammlung (Glama, $0)", "Glama", "openrouter/free", C, NF_, "Leitet auf kostenlose OpenRouter-Modelle, $0", true, true, GLAMA));
        list.add(new ModelEntry("Ling 3.1 Flash (Glama, $0)", "Glama", "inclusionai/ling-3.1-flash", C, NF_, "InclusionAI, $0", true, true, GLAMA));
        list.add(new ModelEntry("Qwen3.7 Flash (Glama)", "Glama", "alibaba/qwen3.7-flash", C, NF_, "$0.03/$0.13 pro M", true, false, GLAMA));
        list.add(new ModelEntry("Mistral Nemo (Glama)", "Glama", "mistral/mistral-nemo", C, NF_, "$0.02/$0.03 pro M", true, false, GLAMA));

        // ===================== KOSTENLOS: Synthetic (live verifiziert) =====================
        list.add(new ModelEntry("gpt-oss 120B (Synthetic)", "Synthetic", "hf:openai/gpt-oss-120b", R, NF_, "Gratis-Startguthaben", true, true, SYN));
        list.add(new ModelEntry("GLM 5.3 Flash (Synthetic)", "Synthetic", "hf:zai-org/GLM-5.3-Flash", C, NF_, "Gratis-Startguthaben", true, true, SYN));
        list.add(new ModelEntry("DeepSeek V4.1 Flash (Synthetic)", "Synthetic", "hf:deepseek-ai/DeepSeek-V4.1-Flash-1214", C, NF_, "Gratis-Startguthaben", true, true, SYN));
        list.add(new ModelEntry("Syn Small Text (Synthetic)", "Synthetic", "syn:small:text", C, NF_, "Eigenes Small-Modell", true, true, SYN));

        // ===================== KOSTENLOS: Inference.net (live verifiziert) =====================
        list.add(new ModelEntry("GLM 5.3 Flash (Inference.net)", "Inference.net", "glm-5.3-flash", C, NF_, "Gratis-Tier", true, true, INFNET));
        list.add(new ModelEntry("GLM 5.4 (Inference.net)", "Inference.net", "glm-5.4", C, NF_, "Gratis-Tier", true, true, INFNET));
        list.add(new ModelEntry("DeepSeek V4.1 Flash (Inference.net)", "Inference.net", "deepseek-v4.1-flash", C, NF_, "Gratis-Tier", true, true, INFNET));
        list.add(new ModelEntry("Ergo 1.0 (Inference.net)", "Inference.net", "ergo-1.0", C, NF_, "Amazon Ergo, 1M Kontext, $0.90/$2.10 pro M", true, false, INFNET));
        list.add(new ModelEntry("Gemma 3 27B (Inference.net)", "Inference.net", "gemma-3-27b-it", C, NF_, "Google, Open-Weight", true, false, INFNET));

        // ===================== KOSTENLOS: Z.ai / DashScope / ModelScope / SiliconFlow =====================
        list.add(new ModelEntry("GLM 4.5 Flash (Z.ai, gratis)", "Z.ai", "glm-4.5-flash", C, NF_, "Dauerhaft gratis", true, true, ZAI));
        list.add(new ModelEntry("GLM 5.3 (Z.ai)", "Z.ai", "glm-5.3", C, NF_, "Flaggschiff, guenstig", true, false, ZAI));
        list.add(new ModelEntry("GLM 5.4 (Z.ai)", "Z.ai", "glm-5.4", C, NF_, "Neueste Generation (2026-Doku)", true, false, ZAI));
        list.add(new ModelEntry("GLM 4.6 (Z.ai Coding Plan)", "Z.ai Coding", "glm-4.6", C, NF_, "Coding-Plan-Key (Endpoint coding/paas/v4)", true, false, ZAI_CODING));
        list.add(new ModelEntry("Qwen Plus (DashScope)", "DashScope", "qwen-plus", C, NF_, "Alibaba, 1 Mio. Gratis-Token", true, true, DASH));
        list.add(new ModelEntry("Qwen3 Max (DashScope)", "DashScope", "qwen3-max", R, NF_, "Alibaba, 1 Mio. Gratis-Token", true, true, DASH));
        list.add(new ModelEntry("Qwen3 Coder Plus (DashScope)", "DashScope", "qwen3-coder-plus", CODE, NF_, "Alibaba, Coding", true, true, DASH));
        list.add(new ModelEntry("Qwen3 235B A22B (ModelScope)", "ModelScope", "Qwen/Qwen3-235B-A22B", C, NF_, "2000 Gratis-Anfragen/Tag", true, true, MS));
        list.add(new ModelEntry("DeepSeek V3 (ModelScope)", "ModelScope", "deepseek-ai/DeepSeek-V3", C, NF_, "2000 Gratis-Anfragen/Tag", true, true, MS));
        list.add(new ModelEntry("Kimi K2 Instruct (ModelScope)", "ModelScope", "moonshotai/Kimi-K2-Instruct", C, NF_, "2000 Gratis-Anfragen/Tag", true, true, MS));
        list.add(new ModelEntry("Qwen2.5 7B (SiliconFlow, gratis)", "SiliconFlow", "Qwen/Qwen2.5-7B-Instruct", C, NF_, "Dauerhaft gratis", true, true, SF));
        list.add(new ModelEntry("GLM 4 9B (SiliconFlow, gratis)", "SiliconFlow", "THUDM/glm-4-9b-chat", C, NF_, "Dauerhaft gratis", true, true, SF));
        list.add(new ModelEntry("Qwen2.5 Coder 7B (SiliconFlow, gratis)", "SiliconFlow", "Qwen/Qwen2.5-Coder-7B-Instruct", CODE, NF_, "Dauerhaft gratis, Coding", true, true, SF));

        // ===================== KOSTENLOS: Groq / Cerebras / Mistral / Cohere =====================
        list.add(new ModelEntry("Llama 3.3 70B (Groq)", "Groq", "llama-3.3-70b-versatile", C, NF_, "Sehr schnell, Gratis-Tier", true, true, GROQ));
        list.add(new ModelEntry("Gemma 2 9B (Groq)", "Groq", "gemma2-9b-it", C, NF_, "Sehr schnell, Gratis-Tier", true, true, GROQ));
        list.add(new ModelEntry("Llama 3.1 8B (Cerebras)", "Cerebras", "llama3.1-8b", C, NF_, "Extrem schnell, Gratis-Tier", true, true, CEREBRAS));
        list.add(new ModelEntry("Mistral Small 3.2 24B (Gratis-Tier)", "Mistral", "mistral-small-3.2-24b-instruct", C, NF_, "La Plateforme Gratis-Tier (1 Anfrage/s), 131k", true, true, MISTRAL));
        list.add(new ModelEntry("Command R7B (Cohere, Trial-Key)", "Cohere", "command-r7b-12-2024", C, NF_, "Trial-Keys gratis (1000/min), 128k", true, true, COHERE));
        list.add(new ModelEntry("Llama 3.3 70B (Venice AI, Gratis-Tier)", "Venice AI", "llama-3.3-70b", C, NF_, "128k, $0.70/$2.80 pro M (Gratis-Diem)", true, true, VENICE));

        // ===================== STARTGUTHABEN (einmalig gratis, danach Bezahlung) =====================
        list.add(new ModelEntry("Llama 3.3 70B (Scaleway, Beta gratis)", "Scaleway", "llama-3.3-70b-instruct", C, NF_, "Generative-API-Beta: gratis", true, true, SCW));
        list.add(new ModelEntry("DeepSeek R1 Distill 70B (Scaleway, Beta gratis)", "Scaleway", "deepseek-r1-distill-llama-70b-instruct", R, NF_, "Generative-API-Beta: gratis", true, true, SCW));
        list.add(new ModelEntry("Qwen2.5 Coder 32B (Scaleway, Beta gratis)", "Scaleway", "qwen2.5-coder-32b-instruct", CODE, NF_, "Generative-API-Beta: gratis", true, true, SCW));
        list.add(new ModelEntry("Llama 3.3 70B Turbo (Together)", "Together", "meta-llama/Llama-3.3-70B-Instruct-Turbo", C, NF_, "$1 Startguthaben", true, false, TOG));
        list.add(new ModelEntry("DeepSeek V3 (Together)", "Together", "deepseek-ai/DeepSeek-V3", C, NF_, "$1 Startguthaben", true, false, TOG));
        list.add(new ModelEntry("Llama 3.3 70B (Fireworks)", "Fireworks", "accounts/fireworks/models/llama-v3p3-70b-instruct", C, NF_, "$1 Startguthaben", true, false, FW));
        list.add(new ModelEntry("DeepSeek V3 (Fireworks)", "Fireworks", "accounts/fireworks/models/deepseek-v3", C, NF_, "$1 Startguthaben", true, false, FW));
        list.add(new ModelEntry("DeepSeek V4.1 Flash (DeepInfra)", "DeepInfra", "deepseek-ai/DeepSeek-V4.1-Flash", C, NF_, "$1 Startguthaben, sehr guenstig", true, false, DI));
        list.add(new ModelEntry("Llama 3.1 8B (DeepInfra)", "DeepInfra", "meta-llama/Llama-3.1-8B-Instruct", C, NF_, "$1 Startguthaben", true, false, DI));
        list.add(new ModelEntry("gpt-oss 120B (DeepInfra)", "DeepInfra", "openai/gpt-oss-120b", R, NF_, "$1 Startguthaben", true, false, DI));
        list.add(new ModelEntry("DeepSeek V4.1 Flash (NEBIUS)", "NEBIUS", "deepseek-ai/DeepSeek-V4.1-Flash", C, NF_, "$1 Startguthaben", true, false, NEB));
        list.add(new ModelEntry("gpt-oss 120B (NEBIUS)", "NEBIUS", "openai/gpt-oss-120b", R, NF_, "$1 Startguthaben", true, false, NEB));
        list.add(new ModelEntry("Kimi K2 0711 (Moonshot)", "Moonshot", "kimi-k2-0711-preview", C, NF_, "$5 Startguthaben, 256k", true, false, MOON));
        list.add(new ModelEntry("Kimi K2 Thinking (Moonshot)", "Moonshot", "kimi-k2-thinking", R, NF_, "$5 Startguthaben", true, false, MOON));
        list.add(new ModelEntry("Llama 3.3 70B Instruct (OpenRouter)", "OpenRouter", "meta-llama/llama-3.3-70b-instruct", C, NF_, "131k, $0.59/M", true, false, OR));
        list.add(new ModelEntry("Llama 4 Scout (OpenRouter)", "OpenRouter", "meta-llama/llama-4-scout", C, NF_, "1.3M Kontext, multimodal, $0.10/M", true, false, OR));
        list.add(new ModelEntry("Llama 4 Maverick (OpenRouter)", "OpenRouter", "meta-llama/llama-4-maverick", C, NF_, "524k, multimodal, $0.35/M", true, false, OR));
        list.add(new ModelEntry("Mistral Nemo (OpenRouter)", "OpenRouter", "mistralai/mistral-nemo", C, NF_, "131k, $0.03/M", true, false, OR));
        list.add(new ModelEntry("DeepSeek R1 0528 (OpenRouter)", "OpenRouter", "deepseek/deepseek-r1-0528", R, NF_, "Reasoning, 164k, $0.50/M", true, false, OR));
        list.add(new ModelEntry("Gemma 3 27B (OpenRouter)", "OpenRouter", "google/gemma-3-27b-it", C, NF_, "131k, multimodal, $0.08/M", true, false, OR));

        // ===================== CODING / GUENSTIG =====================
        list.add(new ModelEntry("DeepSeek V3 (Coder)", "DeepSeek API", "deepseek-chat", CODE, NF_, "Sehr guenstig, stark bei Code", true, false, DEEPSEEK));
        list.add(new ModelEntry("DeepSeek Coder", "DeepSeek API", "deepseek-coder", CODE, NF_, "Code-Spezialist", true, false, DEEPSEEK));
        list.add(new ModelEntry("Command A (Cohere)", "Cohere", "command-a-03-2025", C, NF_, "Neueste Generation, 256k", true, false, COHERE));   // FIX: command-r(-08-2024) wurde vom Provider entfernt (404)
        list.add(new ModelEntry("Mistral Large", "Mistral", "mistral-large-latest", C, NF_, "Mistral Flaggschiff", true, false, MISTRAL));
        list.add(new ModelEntry("Sonar (Perplexity)", "Perplexity", "sonar", C, NF_, "Mit Websuche, 128k", true, false, PERPLEXITY));
        list.add(new ModelEntry("Sonar Pro (Perplexity)", "Perplexity", "sonar-pro", C, NF_, "Mit Websuche, staerker", true, false, PERPLEXITY));

        // ===================== GEFILTERT (kommerziell) =====================
        list.add(new ModelEntry("GPT-4o", "OpenAI", "gpt-4o", C, F, "OpenAI", true, false, OPENAI));
        list.add(new ModelEntry("GPT-4o mini", "OpenAI", "gpt-4o-mini", C, F, "OpenAI, guenstig", true, false, OPENAI));
        list.add(new ModelEntry("GPT-4o mini (GitHub Models, gratis)", "GitHub Models", "openai/gpt-4o-mini", C, F, "Gratis mit GitHub-Token", true, true, GH));
        list.add(new ModelEntry("GPT-4o latest (NanoGPT)", "NanoGPT", "chatgpt-4o-latest", C, F, "$1 Startguthaben, anonym moeglich", true, false, NANO));
        list.add(new ModelEntry("DALL-E 3", "OpenAI", "dall-e-3", "Image", F, "Bildgenerierung", true, false, OPENAI));
        list.add(new ModelEntry("Claude 3.5 Sonnet", "Anthropic", "claude-3-5-sonnet-20241022", C, F, "Anthropic", true, false, ANTHROPIC));
        list.add(new ModelEntry("Claude 3 Haiku", "Anthropic", "claude-3-haiku-20240307", C, F, "Anthropic, schnell", true, false, ANTHROPIC));
        list.add(new ModelEntry("Gemini 2.5 Flash", "Google", "gemini-2.5-flash", C, F, "Google, Gratis-Tier (AI Studio)", true, true, GOOGLE));
        list.add(new ModelEntry("Gemini 2.0 Pro", "Google", "gemini-2.0-pro-exp", C, F, "Google", true, false, GOOGLE));
        list.add(new ModelEntry("Imagen 3", "Google", "imagen-3.0-generate-002", "Image", F, "Bildgenerierung", true, false, GOOGLE_NATIVE));

        return applyOverrides(list);
    }

    public static List<ModelEntry> getByFilterType(String filterType) {
        List<ModelEntry> result = new ArrayList<>();
        for (ModelEntry e : getAll()) if (e.filterType.equals(filterType)) result.add(e);
        // Sortierung: Uncensored zuerst, dann Gratis, dann Rest
        Collections.sort(result, (a, b) -> {
            int ua = "Uncensored".equals(a.category) ? 0 : 1, ub = "Uncensored".equals(b.category) ? 0 : 1;
            if (ua != ub) return ua - ub;
            return Boolean.compare(b.free, a.free);
        });
        return result;
    }

    public static List<String> getAllCategories(String filterType) {
        Set<String> set = new LinkedHashSet<>();
        for (ModelEntry e : getAll()) if (e.filterType.equals(filterType)) set.add(e.category);
        return new ArrayList<>(set);
    }

    /** Provider-Namen aller Katalog-Eintraege (fuer Verify-Script / Debug). */
    public static List<String> getProviders() {
        Set<String> set = new LinkedHashSet<>();
        for (ModelEntry e : getAll()) set.add(e.provider);
        return new ArrayList<>(set);
    }
}
