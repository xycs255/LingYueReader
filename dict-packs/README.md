# 中文词典数据包

灵阅的中文词典不在安装包里，读者在“我的 → 词典”或查词卡片上选了才下载。这里放的就是 App 下载的文件。

| 文件 | 内容 | 授权 |
|---|---|---|
| `wikt-20261218.zip` | 中文维基词典的汉语词条（2026-12-18 的数据）：转成简体，只留词头、拼音、词性、释义 | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/deed.zh-hans)，作者见各词条页的“历史” |
| `moe-2015_20260929.zip` | 中華民國教育部《重編國語辭典修訂本》（版本編號 2015_20260929），各栏原样照抄，不转简体 | [CC BY-ND 3.0 台灣](http://creativecommons.org/licenses/by-nd/3.0/tw/legalcode)，包里的 `note.txt` 有完整的《使用說明》 |

这两份数据按各自的授权提供，不在本仓库代码的 Apache-2.0 之内。

- 做法、格式见 `tools/build_dict_packs.py`；同样的输入做出来逐字节一样。
- App 按提交号取文件（`dict/DictPacks.kt`），换新版时加新文件、改那里的提交号、大小和 SHA-256。旧文件在 git 历史里还取得到，旧版 App 照常能下。
