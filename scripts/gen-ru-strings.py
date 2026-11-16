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
for k, v in en.items():
    if k in skip or k.startswith('language_'): continue
    src = k
    if k.endswith('_other'):
        stem = k[:-6]
        src = stem + '_many' if stem + '_many' in ru else k
    r = ru.get(src)
    if r is None:
        why['missing'].append(k); continue
    if up.get(k) != v:
        if up.get(k) is not None and up[k].replace('Telegram', 'Суслик') == v:
            r = r.replace('Telegram', 'Суслик').replace('Телеграм', 'Суслик')  # Suslik's name for the app, as in English
        else:
            why['changed'].append(k); continue  # Suslik's own English: the pack's would say something else
    if ('Telegram' in r or 'Телеграм' in r) and 'Telegram' not in v:
        why['telegram'].append(k); continue
    if args(r) != args(v):
        why['args'].append(k); continue
    res[k] = r
with open(out, 'w', encoding='utf-8') as f:
    f.write('<?xml version="1.0" encoding="utf-8"?>\n')
    f.write('<!-- Russian for Telegram X\'s strings, from Telegram X\'s Russian pack (translations.telegram.org/ru/android_x).\n')
    f.write('     Generated: "Telegram" becomes "Суслик" as in the English; strings Suslik changed otherwise, ones that would bring "Telegram" back, and ones whose\n')
    f.write('     placeholders differ stay English. Plurals: Lang counts in English (_one / _other), so _other takes the\n')
    f.write('     pack\'s _many. Guard: sus RussianStringsTest. -->\n')
    f.write('<resources xmlns:tools="http://schemas.android.com/tools" tools:ignore="MissingTranslation,ExtraTranslation">\n')
    for k in en:
        if k in res:
            f.write('  <string name="%s">%s</string>\n' % (k, res[k]))
    f.write('</resources>\n')
print(len(en), 'base;', len(res), 'translated;', {k: len(v) for k, v in why.items()})
open(out + '.skipped', 'w').write('\n'.join('%s %s' % (w, k) for w, ks in why.items() for k in ks))
