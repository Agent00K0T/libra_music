# Сканирует теги artist/albumartist и ищет строки с разделителями исполнителей (только чтение)
import os, re, sys, json
from collections import Counter, defaultdict
from concurrent.futures import ProcessPoolExecutor
import mutagen

MAIN = re.compile(r"\s*(?:&|,|;|\bfeat\.?|\bft\.?|\bfeaturing\b)\s*", re.I)
EXTRA = re.compile(r"\s+(?:x|vs\.?|и|and|with)\s+|\s*/\s*", re.I)

def read(path):
    try:
        f = mutagen.File(path, easy=True)
        if not f or not f.tags:
            return path, [], []
        return path, list(f.tags.get("artist", [])), list(f.tags.get("albumartist", []))
    except Exception:
        return path, None, None

def parts(s, rx):
    return [p.strip(" ()[]") for p in rx.split(s) if p.strip(" ()[]")]

def main(root, out):
    files = [os.path.join(root, n) for n in os.listdir(root) if n.lower().endswith((".mp3", ".m4a"))]
    with ProcessPoolExecutor() as ex:
        res = list(ex.map(read, files, chunksize=64))
    errors = [p for p, a, _ in res if a is None]
    strings = Counter()
    multi = 0
    for _, a, aa in res:
        if a is None:
            continue
        if len(a) > 1:
            multi += 1
        for v in a + aa:
            strings[v.strip()] += 1
    single = {s.casefold() for s in strings if not MAIN.search(s) and not EXTRA.search(s)}
    rows = {"collab": [], "partial": [], "suspect": [], "extra": []}
    for s, n in strings.items():
        if MAIN.search(s):
            ps = parts(s, MAIN)
            known = sum(p.casefold() in single for p in ps)
            kind = "collab" if known == len(ps) else ("partial" if known else "suspect")
            rows[kind].append((n, s, ps))
        elif EXTRA.search(s):
            rows["extra"].append((n, s, parts(s, EXTRA)))
    with open(out, "w", encoding="utf-8") as o:
        o.write(f"Файлов: {len(files)}, ошибок чтения: {len(errors)}, уже мульти-исполнитель: {multi}\n")
        o.write(f"Уникальных строк исполнителей: {len(strings)}, без разделителей: {len(single)}\n\n")
        titles = {
            "suspect": "ПОДОЗРИТЕЛЬНЫЕ — ни одна часть не встречается отдельно (возможно, название группы) → проверить",
            "partial": "ЧАСТИЧНО — часть имён встречается отдельно → проверить",
            "collab": "СОВМЕСТНЫЕ — все части встречаются отдельно (скорее всего, разделять)",
            "extra": "ДРУГИЕ ВОЗМОЖНЫЕ РАЗДЕЛИТЕЛИ (x, vs, /, и, and, with) — по умолчанию НЕ разделяем, просмотреть",
        }
        for k in ("suspect", "partial", "collab", "extra"):
            lst = sorted(rows[k], key=lambda r: (-r[0], r[1].casefold()))
            o.write(f"=== {titles[k]}: {len(lst)}\n")
            for n, s, ps in lst:
                o.write(f"{n:5}  {s}    →  {' | '.join(ps)}\n")
            o.write("\n")
        if errors:
            o.write("=== Ошибки чтения\n" + "\n".join(errors) + "\n")
    print({k: len(v) for k, v in rows.items()}, "errors", len(errors), "multi", multi)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
