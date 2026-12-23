#!/usr/bin/env python3
"""把两本中文词典做成灵阅能下载的数据包（App 里“词典”页选了才下，不在安装包里）。

用法（要先 pip install zopfli：比普通的 zip 再小 5%，教育部那本才压得进 20 MB，有的下载源不给更大的文件）：
  python3 tools/build_dict_packs.py moe  <教育部下载的 dict_revised_….zip> <使用說明 .odt> dict-packs
  python3 tools/build_dict_packs.py wikt <kaikki.org 的 zhwiktionary raw-wiktextract-data.jsonl.gz> <数据日期 YYYYMMDD> dict-packs

每个包是一个 zip（文件时间写死，同样的输入做出来逐字节一样）：
  body.txt   一行一条，制表符分列；列里的换行写成 \\n、反斜杠写成 \\\\。
             第一列是除了词头，还能查到它的写法（转成的简体、异形，空格隔开），第二列是词头，后面各列见 MOE_COLUMNS 和 wikt()。
             索引不放进包里（排好的位置压不小，会大出 4 MB），下好后在手机上建。
  note.txt   出处、版本、授权。教育部的《使用說明》要求完整保留，原文放在这里，App 里能看到。

教育部《重編國語辭典修訂本》：CC BY-ND 3.0 台灣，不得修改、不得转成简化字，所以各栏原样照抄，只有索引里的词头转成了简体（查词用）。
中文维基词典：CC BY-SA 4.0，转成简体、只留词头、拼音和释义。
"""
import gzip
import hashlib
import html
import io
import json
import os
import re
import struct
import sys
import unicodedata
import zipfile
import zlib

import zopfli.zlib

HERE = os.path.dirname(os.path.abspath(__file__))
HAN = re.compile("^[\u3400-\u9fff\U00020000-\U000323af〇]")


class Simplify:
    """和 App 里的 ChineseConverter 同一张表、同一种最长匹配。"""

    def __init__(self):
        path = os.path.join(HERE, "../app/src/main/assets/dict/t2s.tsv.gz")
        with gzip.open(path, "rt", encoding="utf-8") as f:
            self.table = dict(line.rstrip("\n").split("\t") for line in f)
        self.heads = {k[0] for k in self.table if len(k) > 1}
        self.longest = max(map(len, self.table))

    def __call__(self, text):
        out, i = [], 0
        while i < len(text):
            n = 1
            if text[i] in self.heads:
                n = next((m for m in range(min(self.longest, len(text) - i), 1, -1) if text[i:i + m] in self.table), 1)
            piece = text[i:i + n]
            out.append(self.table.get(piece, piece))
            i += n
        return "".join(out)


def escape(s):
    return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", " ")


def write_zip(path, files):
    """zipfile 接不上 zopfli，自己写：每个文件一段 deflate，时间一律 1980-01-01。"""
    out, directory = bytearray(), bytearray()
    for name, data in files.items():
        packed = zopfli.zlib.compress(data, numiterations=5)[2:-4]
        head = struct.pack("<HHHHHIIIHH", 20, 0x800, 8, 0, 0x21, zlib.crc32(data), len(packed), len(data), len(name), 0)
        directory += b"PK\x01\x02" + struct.pack("<H", 20) + head + struct.pack("<HHHII", 0, 0, 0, 0, len(out)) + name.encode()
        out += b"PK\x03\x04" + head + name.encode() + packed
    end = b"PK\x05\x06" + struct.pack("<HHHHIIH", 0, 0, len(files), len(files), len(directory), len(out), 0)
    with open(path, "wb") as f:
        f.write(out + directory + end)


def write_pack(path, entries, note):
    """entries：[(别的写法们, [词头, 各列])]。"""
    body = "".join("\t".join([" ".join(keys)] + [escape(c) for c in columns]) + "\n" for keys, columns in entries)
    files = {"note.txt": note.strip().encode("utf-8") + b"\n", "body.txt": body.encode("utf-8")}
    write_zip(path, files)
    raw = open(path, "rb").read()
    print(f"{path}\n  bytes = {len(raw)}\n  sha256 = {hashlib.sha256(raw).hexdigest()}\n  词条 {len(entries)}，别的写法 {sum(len(k) for k, _ in entries)}，解开 {sum(len(d) for d in files.values()) / 1e6:.1f} MB")


# ---------- 教育部《重編國語辭典修訂本》 ----------

MOE_COLUMNS = {
    "字詞名": "name", "辭條別名": "alias", "字詞號": "id", "部首字": "radical", "總筆畫數": "strokes", "部首外筆畫數": "extra",
    "多音排序": "order", "注音一式": "zhuyin", "變體類型": "variant", "變體注音": "variant_zhuyin", "漢語拼音": "pinyin",
    "變體漢語拼音": "variant_pinyin", "相似詞": "similar", "相反詞": "opposite", "釋義": "definition", "多音參見訊息": "see", "異體字": "is_variant",
}


def read_xlsx(data):
    x = zipfile.ZipFile(io.BytesIO(data))
    text = re.compile(r"<t[^>]*>(.*?)</t>", re.S)

    def plain(s):
        # _x000D_ 是 xlsx 对回车的转义。
        return html.unescape("".join(text.findall(s))).replace("_x000D_", "\r").replace("\r\n", "\n").replace("\r", "\n")

    shared = [plain(m) for m in re.findall(r"<si>(.*?)</si>", x.read("xl/sharedStrings.xml").decode("utf-8"), re.S)]
    sheet = next(n for n in x.namelist() if n.startswith("xl/worksheets/sheet"))
    cell = re.compile(r'<c r="([A-Z]+)\d+"([^>]*?)(?:/>|>(.*?)</c>)', re.S)
    for row in re.finditer(r"<row [^>]*>(.*?)</row>", x.read(sheet).decode("utf-8"), re.S):
        out = {}
        for column, attributes, inner in cell.findall(row.group(1)):
            value = re.search(r"<v>(.*?)</v>", inner or "", re.S)
            if value:
                out[column] = shared[int(value[1])] if 't="s"' in attributes else html.unescape(value[1])
            elif inner:
                out[column] = plain(inner)
        yield out


def moe(source, usage, out):
    z = zipfile.ZipFile(source)
    name = next(n for n in z.namelist() if re.fullmatch(r"dict_revised_\d{4}_\d{8}\.xlsx", n))
    version = re.search(r"(\d{4}_\d{8})", name)[1]
    rows = read_xlsx(z.read(name))
    header = {c: MOE_COLUMNS.get(t.split(" ")[0]) for c, t in next(rows).items()}
    assert set(filter(None, header.values())) == set(MOE_COLUMNS.values()), "栏位变了：" + str(header)
    simple = Simplify()
    entries = []
    for row in rows:
        r = {header[c]: v.strip() for c, v in row.items() if header.get(c)}
        word = r["name"]
        columns = [r.get(k, "") for k in MOE_COLUMNS.values()]
        while columns and not columns[-1]:
            columns.pop()
        # 词头里有造不出的字（写成“&8ff0._104_0.gif;”这样的图片名）的没法拿来查，条目照样留着。
        # 读 zhe、zháo、zhuó 的“著”大陆写“着”，繁简表里不管这个字，另外补上（“著名”这类读 zhù 的不用）。
        keys = {simple(word)}
        if word.count("著") > r.get("pinyin", "").count("zhù"):
            keys.add(simple(word).replace("著", "着"))
        entries.append((sorted(keys - {word}) if "&" not in word else [], columns))
    odt = re.sub(r"</text:p>", "\n", zipfile.ZipFile(usage).read("content.xml").decode("utf-8"))
    odt = html.unescape(re.sub(r"<[^>]+>", "", odt)).strip()
    note = f"""中華民國教育部（Ministry of Education, R.O.C.）。《重編國語辭典修訂本》（版本編號：{version}）網址：http://dict.revised.moe.edu.tw/
授權：創用CC－姓名標示－禁止改作 臺灣3.0版授權條款 http://creativecommons.org/licenses/by-nd/3.0/tw/legalcode

灵阅把下载的表格换了个存法（逐条照抄，没有改动、没有转成简化字），另外给词头做了一份简体索引，好在读简体书时查得到。

以下是教育部要求完整保留的《使用說明》：

{odt}"""
    write_pack(os.path.join(out, f"moe-{version}.zip"), entries, note)


# ---------- 中文维基词典 ----------

POS = {"名詞": "名", "動詞": "动", "形容詞": "形", "副詞": "副", "成語": "成语", "俗語": "俗语", "諺語": "谚语", "代詞": "代", "連詞": "连",
       "介詞": "介", "數詞": "数", "量詞": "量", "助詞": "助", "感嘆詞": "叹", "專有名詞": "专名", "短語": "短语", "歇後語": "歇后语"}
# “耶和華見證人／耶和华见证人 (Yēhéhuá jiànzhèngrén)”：繁简并列加拼音的链接，转成简体后两边一样，只留一个。
TWICE = re.compile(r"([\u3400-\u9fff\U00020000-\U000323af，、·]+)／\1")
ROMAN = re.compile(r"(?<=[\u3400-\u9fff\U00020000-\U000323af])\s*\([A-Za-z\u00c0-\u024f\u1e00-\u1eff\u0300-\u036f'’ ,\-]*[\u0100-\u024f\u00e0-\u00fc][A-Za-z\u00c0-\u024f\u1e00-\u1eff\u0300-\u036f'’ ,\-]*\)")


def mandarin(sounds):
    """普通话拼音：带数字上标的是粤拼这类方言拼音，不要；“xíng (xing²)”只留前面。"""
    for s in sounds:
        if "Pinyin" in s.get("tags", []) and "Tongyong-Pinyin" not in s["tags"]:
            p = s.get("zh_pron", "").split(" (")[0].strip()
            if p and not re.search("[⁰¹²³⁴-⁹]", p):
                return p
    return ""


# “關於「厨」的發音和釋義，請見「廚」。（此字是「廚」的簡化字。）”：指路用的，不是释义。
SEE_OTHER = re.compile(r"请见「(.+?)」。\s*(?:（此[字词]是(「.+?」的.+?)。）)?")


TONES = {"\u0304": "1", "\u0301": "2", "\u030c": "3", "\u0300": "4"}


def syllables(text):
    """“xíng, háng”拆开，写成 CC-CEDICT 那样的“xing2”，大小写、空格不管。"""
    out = set()
    for p in re.split("[，,/、]", text.lower()):
        letters = unicodedata.normalize("NFD", re.sub("[\\s'’-]", "", p))
        tone = "".join(TONES[ch] for ch in letters if ch in TONES)
        plain = unicodedata.normalize("NFC", "".join(ch for ch in letters if ch not in TONES))
        if plain:
            out.add(plain + (tone or "5"))
    return out


def cedict():
    """自带的 CC-CEDICT：有哪些词，和单字各读什么。繁体写法不同的简体字只算繁体字的读音：“听”是聽 tīng，不算古字 yǐn。"""
    words, own, other = set(), {}, {}
    with gzip.open(os.path.join(HERE, "../app/src/main/assets/dict/cedict.tsv.gz"), "rt", encoding="utf-8") as f:
        for line in f:
            word, traditional, pinyin = line.split("\t")[:3]
            words.add(word)
            if len(word) == 1:
                (own if word == traditional else other).setdefault(word, set()).add(pinyin.strip().lower().replace("u:", "ü"))
    return words, own, other


def wikt(source, date, out):
    simple = Simplify()
    # 比“是不是同一个字”用：繁简表不管的“著→着”也算。
    same = lambda a, b: simple(a).replace("著", "着") == simple(b).replace("著", "着")
    known_words, own, other = cedict()
    pos_of = {simple(k): v for k, v in POS.items()}
    words = {}
    with gzip.open(source, "rt", encoding="utf-8") as f:
        for line in f:
            if '"lang_code": "zh"' not in line:
                continue
            o = json.loads(line)
            word = o.get("word", "")
            if o.get("lang_code") != "zh" or not HAN.match(word) or len(word) > 20:
                continue
            pos = pos_of.get(simple(o.get("pos_title") or ""), "")
            senses = []
            for s in o.get("senses", []):
                gloss = next((g.strip() for g in reversed(s.get("glosses", [])) if g.strip()), "")
                if not gloss or "no-gloss" in s.get("tags", []):
                    continue
                gloss = ROMAN.sub("", TWICE.sub(r"\1", simple(re.sub(r"\s+", " ", gloss)))).split("==")[0].strip(" ^‡†")
                if "__NOTITLECONVERT__" in gloss:
                    # 指向自己的繁体的没用（那一页的释义合在同一条里）；指向别的字的，留下“「厨」的异体字”。
                    see = SEE_OTHER.search(gloss)
                    gloss = "" if not see or same(see[1], word) else (see[2] or f"同「{see[1]}」")
                # 待补的模板、没解析的源码、只有标点的、拿词自己解释自己的。
                if "{{" in gloss or "*:" in gloss or not re.search(r"\w", gloss) or same(gloss.strip("。"), word):
                    continue
                where = "、".join(simple(t) for t in s.get("raw_tags", []) if HAN.match(t))
                if gloss:
                    senses.append((pos, where, gloss))
            if not senses:
                continue
            key = simple(word)
            pinyin = mandarin(o.get("sounds", []))
            w = words.setdefault(key, dict(traditional="", senses=[], keys={key}))
            if word != key and not w["traditional"]:
                w["traditional"] = word
            w["keys"].add(word)
            w["keys"].update(form["form"] for form in o.get("forms", []) if {"alternative", "Simplified-Chinese"} & set(form.get("tags", [])) and HAN.match(form.get("form", "")) and len(form["form"]) <= 20)
            known = {s for _, s in w["senses"]}
            w["senses"] += [(pinyin, s) for s in senses if s not in known]
    entries = []
    for key in sorted(words):
        w = words[key]
        senses = w["senses"]
        if key in other:
            # 同形古字：“听”读 yǐn，笑的样子；“获”读 hù。真正的“聽”“獲”在繁体页，那一页往往没有释义，只剩这些会张冠李戴，
            # 不要；繁体页有释义时排在最后（“万”读 mò）。
            fits = [s for s in senses if not s[0] or syllables(s[0]) & other[key]]
            senses = fits + [s for s in senses if s not in fits] if any(p for p, _ in fits) else fits
            fits = len(fits)
        else:
            # 常用的读音在前。
            usual = own.get(key, set())
            senses = sorted(senses, key=lambda s: bool(usual and s[0] and not syllables(s[0]) & usual))
            fits = len(senses)
        if not senses:
            continue
        main = next((p for p, _ in senses if p), "")
        # 通用的义项在前，只在某地方言里这么说的排后面。
        senses = sorted(senses[:fits], key=lambda s: bool(s[1][1])) + senses[fits:]
        # 读音和词头上标的不一样的，写在释义前面：“行”的“háng”。
        senses = [(pos, "、".join(filter(None, [p if p and not syllables(p) & syllables(main) else "", where])), gloss) for p, (pos, where, gloss) in senses]
        # 一个词自己有条目时，别的词拿它当异形写法就不算。
        keys = sorted(k for k in w["keys"] if k != key and " " not in k and (simple(k) == key or simple(k) not in words and simple(k) not in known_words))
        entries.append((keys, [key, w["traditional"], main] + ["\x1f".join(s) for s in senses]))
    note = f"""《维基词典》中文版（https://zh.wiktionary.org/），各词条由其编者撰写，词条页的“历史”里有作者名单：https://zh.wiktionary.org/wiki/词条名
授权：CC BY-SA 4.0（https://creativecommons.org/licenses/by-sa/4.0/deed.zh-hans）

数据取自 kaikki.org 用 wiktextract 整理的中文维基词典（{date[:4]}-{date[4:6]}-{date[6:]}，https://kaikki.org/zhwiktionary/）。
灵阅做了改动：只取汉语词条的词头、拼音、词性和释义，转成简体，去掉了例句和词源。改动后的数据同样按 CC BY-SA 4.0 提供。"""
    write_pack(os.path.join(out, f"wikt-{date}.zip"), entries, note)


if __name__ == "__main__":
    {"moe": moe, "wikt": wikt}[sys.argv[1]](*sys.argv[2:])
