#!/usr/bin/env python3
"""
Verifiziert den Modell-Katalog (ModelCatalog.java) gegen die Live-APIs.
Laeuft in der CI bei jedem Push - bricht den Build ab, wenn ein OpenRouter-Modell
nicht mehr existiert oder als 'free' markiert ist, aber Geld kostet.
Zusaetzlich: jeder Eintrag braucht eine apiBase-URL, und der Parser muss
ueberhaupt Eintraege finden (0 Eintraege = Fehler, kein stummes Durchwinken).
Exit-Code 1 = Fehler (CI rot), 0 = alles OK.
"""
import json, re, sys, urllib.request, os

SRC = os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main', 'java', 'com', 'fullaicontr', 'ModelCatalog.java')
OR_URL = 'https://openrouter.ai/api/v1/models'

def fetch(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'GhostMax-Catalog-Check'})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)

def main():
    src = open(SRC, encoding='utf-8').read()
    # Provider-Register in ApiClient muss jeden im Katalog verwendeten Provider kennen
    api = open(os.path.join(os.path.dirname(SRC), 'ApiClient.java'), encoding='utf-8').read()
    builtin = set(re.findall(r'reg\("([^"]+)",', api))
    # Anonyme Gradio-Spaces (Typ 'gradio', keyless) duerfen needsKey=false sein
    gradio_providers = set(re.findall(r'reg\("([^"]+)",\s*"[^"]+",\s*"[^"]*",\s*"gradio"', api))
    # Konstanten: private static final String OR = "https://..."
    consts = dict(re.findall(r'String\s+(\w+)\s*=\s*"([^"]+)"', src))
    # Kurz-Aliase im getAll(): String U = "Uncensored", NF_ = "No Filter", C = "Chat", ...
    for stmt in re.findall(r'String\s+\w+\s*=\s*"[^"]+"(?:\s*,\s*\w+\s*=\s*"[^"]+")*\s*;', src):
        consts.update(dict(re.findall(r'(\w+)\s*=\s*"([^"]+)"', stmt)))

    ident = r'(?:"([^"]*)"|([A-Za-z_]\w*))'
    pat = re.compile(
        r'new ModelEntry\("([^"]+)",\s*"([^"]+)",\s*' + ident + r',\s*' + ident + r',\s*' + ident + r',\s*' + ident + r',\s*'
        r'(true|false),\s*(true|false),\s*' + ident + r'\s*\)')

    def res(pair):
        lit, name = pair
        if lit is not None:
            return lit
        if name not in consts:
            raise KeyError(f'unbekannte Variable {name} im Katalog')
        return consts[name]

    errors, checked = [], 0
    entries = []
    for m in pat.finditer(src):
        name, prov = m.group(1), m.group(2)
        mid, cat, ft, desc, needs, free, url = res(m.group(3, 4)), res(m.group(5, 6)), res(m.group(7, 8)), \
                                              res(m.group(9, 10)), m.group(11), m.group(12), res(m.group(13, 14))
        checked += 1
        entries.append((name, prov, mid, cat, ft, desc, needs, free, url))
        if not url:
            errors.append(f'{name}: keine apiBase-URL')
        if not url.startswith(('http://', 'https://')):
            errors.append(f'{name}: apiBase ist keine URL: {url}')
        if cat not in ('Chat', 'Coding', 'Reasoning', 'Image', 'Uncensored'):
            errors.append(f'{name}: unbekannte Kategorie {cat!r}')
        if ft not in ('No Filter', 'Filtered'):
            errors.append(f'{name}: unbekannter filterType {ft!r}')
        if needs == 'false' and prov not in ('Pollinations', 'LocalLLM', *gradio_providers):
            errors.append(f'{name}: needsKey=false nur fuer Pollinations/LocalLLM/Gradio-Spaces erlaubt ({prov})')
        if prov in gradio_providers and not url.endswith('.hf.space'):
            errors.append(f'{name}: Gradio-Provider sollte auf .hf.space zeigen ({url})')
        if prov == 'Uncensored.ai' and not url.startswith('https://xpasfhcxsldtjymqemey.supabase.co'):
            errors.append(f'{name}: Uncensored.ai-URL geaendert? {url}')

    if checked < 50:
        errors.append(f'Nur {checked} Katalog-Eintraege erkannt - Parser kaputt oder Katalog leer')

    # Provider-Register-Check: jeder Katalog-Provider muss im Register stehen
    for name, prov, *_ in entries:
        if prov not in builtin:
            errors.append(f'{name}: Provider {prov!r} fehlt im ApiClient-Register (BUILTIN)')

    try:
        data = fetch(OR_URL)['data']
    except Exception as e:
        print(f'::warning::OpenRouter nicht erreichbar ({e}) - Skip Modell-Check')
    else:
        ids = {m['id'] for m in data}
        free_ids = {m['id'] for m in data
                    if str(m.get('pricing', {}).get('prompt', '1')) in ('0', '0.0')
                    and str(m.get('pricing', {}).get('completion', '1')) in ('0', '0.0')}
        for name, prov, mid, cat, ft, desc, needs, free, url in entries:
            if prov == 'OpenRouter':
                if mid not in ids:
                    errors.append(f'{name}: Modell "{mid}" existiert NICHT mehr bei OpenRouter')
                elif (free == 'true') != (mid in free_ids):
                    errors.append(f'{name}: free={free}, aber API sagt free={mid in free_ids} ({mid})')

    print(f'Katalog: {checked} Eintraege geprueft, {len(set(e[1] for e in entries))} Provider, {len(errors)} Fehler')
    for e in errors:
        print(f'  ::error::{e}')
    return 1 if errors else 0

if __name__ == '__main__':
    sys.exit(main())
