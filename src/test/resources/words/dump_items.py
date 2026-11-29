import zipfile, json, sys, os, re
from collections import defaultdict
mods = sys.argv[1]; out = sys.argv[2]
models = set(); lang = {}; tags = defaultdict(list)
for f in sorted(os.listdir(mods)):
    if not f.endswith('.jar'): continue
    z = zipfile.ZipFile(os.path.join(mods, f))
    for n in z.namelist():
        m = re.match(r'assets/([a-z0-9_.-]+)/models/item/([a-z0-9_/.-]+)\.json$', n)
        if m: models.add(m.group(1) + ':' + m.group(2)); continue
        m = re.match(r'assets/([a-z0-9_.-]+)/lang/en_us\.json$', n)
        if m:
            try: lang.update(json.loads(z.read(n).decode('utf-8-sig')))
            except Exception as e: print('lang fail', f, e, file=sys.stderr)
            continue
        m = re.match(r'data/([a-z0-9_.-]+)/tags/items?/([a-z0-9_/.-]+)\.json$', n)
        if m:
            try: d = json.loads(z.read(n))
            except Exception: continue
            t = m.group(1) + ':' + m.group(2)
            if d.get('replace'): tags[t] = []
            for v in d.get('values', []):
                tags[t].append(v['id'] if isinstance(v, dict) else v)
def name(i):
    ns, p = i.split(':', 1)
    for k in ('item.%s.%s' % (ns, p.replace('/', '.')), 'block.%s.%s' % (ns, p.replace('/', '.'))):
        if k in lang and '%' not in lang[k]: return lang[k]
items = {i: name(i) for i in models if '/' not in i.split(':')[1]}
items = {i: n for i, n in items.items() if n}
memo = {}
def expand(t, seen=()):
    if t in memo: return memo[t]
    r = set()
    for v in tags.get(t, []):
        if v.startswith('#'):
            if v[1:] not in seen: r |= expand(v[1:], seen + (t,))
        else: r.add(v)
    memo[t] = r; return r
of = defaultdict(list)
for t in sorted(tags):
    for i in expand(t):
        if i in items: of[i].append(t)
with open(out, 'w') as o:
    o.write('# id\tdisplay name (en_us)\titem tags; from the Let\'s Create modpack (Modrinth, MC 1.21.1 NeoForge) + vanilla 1.21.1, read from the jars\n')
    for i in sorted(items):
        o.write(i + '\t' + items[i].replace('\t', ' ') + '\t' + ','.join(of[i]) + '\n')
print(len(items), 'items', len(set(i.split(':')[0] for i in items)), 'namespaces', file=sys.stderr)
