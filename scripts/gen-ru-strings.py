#!/usr/bin/env python3
# Builds app/src/main/res/values-ru/strings.xml from Telegram X's Russian pack. Run with python3 -I, inputs as arguments:
#   curl -o /tmp/ru/export.xml https://translations.telegram.org/ru/android_x/export
#   git show upstream/main:app/src/main/res/values/strings.xml > /tmp/ru/upstream.xml
#   python3 -I scripts/gen-ru-strings.py /tmp/ru/export.xml app/src/main/res/values/strings.xml /tmp/ru/upstream.xml app/src/main/res/values-ru/strings.xml
# Keys it leaves English go to <out>.skipped (scripts/ru-english-only.txt lists them with the reason).
import re, sys, html
export, base, upstream, out = sys.argv[1:5]
pat = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)
def load(p):
    return {m.group(1): m.group(2) for m in pat.finditer(open(p, encoding='utf-8').read())}
ru, en, up = load(export), load(base), load(upstream)
ph = re.compile(r'%(\d+\$)?[sdf]')
def args(s): return sorted(set(m.group(0) for m in ph.finditer(s)))
skip = {'language_code', 'language_name', 'language_nameInEnglish', 'language_dateFormatLocale', 'language_rtl', 'language_disable_lowercase', 'language_emoji', 'suggested_language_code', 'translators'}
res, why = {}, {'changed': [], 'telegram': [], 'args': [], 'missing': []}
def russian(k, src, note=True):
    """The pack's [src] for the English key [k], or None with the reason noted."""
    v = en[k]
    r = ru.get(src)
    if r is None:
        if note: why['missing'].append(k)
        return None
    if up.get(k) != v and (up.get(k) or '').lower() != v.lower():  # Suslik's sentence case ("Archive chat") is the same string
        if up.get(k) is not None and up[k].replace('Telegram', 'Суслик') == v:
            r = r.replace('Telegram', 'Суслик').replace('Телеграм', 'Суслик')  # Suslik's name for the app, as in English
        else:
            if note: why['changed'].append(k)
            return None  # Suslik's own English: the pack's would say something else
    if ('Telegram' in r or 'Телеграм' in r) and 'Telegram' not in v:
        if note: why['telegram'].append(k)
        return None
    if args(r) != args(v):
        if note: why['args'].append(k)
        return None
    return r
extra = {}  # after a plural's _other: its _few and _many (Lang counts a plural that has them in Russian)
for k, v in en.items():
    if k in skip or k.startswith('language_'): continue
    r = russian(k, k)
    if r is None: continue
    res[k] = r
for k in list(res):
    if not k.endswith('_other'): continue
    stem = k[:-6]
    few, many = russian(k, stem + '_few', False), russian(k, stem + '_many', False)
    if stem + '_one' in res and few is not None and many is not None:
        extra[k] = [(stem + '_few', few), (stem + '_many', many)]
with open(out, 'w', encoding='utf-8') as f:
    f.write('<?xml version="1.0" encoding="utf-8"?>\n')
    f.write('<!-- Russian for Telegram X\'s strings, from Telegram X\'s Russian pack (translations.telegram.org/ru/android_x).\n')
    f.write('     Generated: "Telegram" becomes "Суслик" as in the English; strings Suslik changed otherwise, ones that would bring "Telegram" back, and ones whose\n')
    f.write('     placeholders differ stay English. Plurals: a translated one has the pack\'s four forms (_one / _few / _many /\n')
    f.write('     _other) and Lang counts it in Russian (suslik_plural_code in strings_suslik.xml); one left English counts in\n')
    f.write('     English. Guard: sus RussianStringsTest. -->\n')
    f.write('<resources xmlns:tools="http://schemas.android.com/tools" tools:ignore="MissingTranslation,ExtraTranslation">\n')
    for k in en:
        if k in res:
            f.write('  <string name="%s">%s</string>\n' % (k, res[k]))
            for name, value in extra.get(k, []):
                f.write('  <string name="%s">%s</string>\n' % (name, value))
    f.write('</resources>\n')
print(len(en), 'base;', len(res), 'translated;', len(extra), 'plurals with few/many;', {k: len(v) for k, v in why.items()})
open(out + '.skipped', 'w').write('\n'.join('%s %s' % (w, k) for w, ks in why.items() for k in ks))
