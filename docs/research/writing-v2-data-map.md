# 写作数据现状地图（给“数据层 v2 + 无损迁移”用）

只读调研，2026-12-20。路径默认以 `app/src/main/java/com/xycs/lingyuereader/` 为根；测试以 `app/src/test/java/com/xycs/lingyuereader/` 为根。
`Writing.kt` 指 `data/Writing.kt`（`WorkStore`，3197 行）。

---

## 0. 根目录与全局

`WorkStore(File(filesDir, "writing"))`（`AppViewModel.kt:346`）。根下：

| 路径 | 格式 | 读写 | 说明 |
|---|---|---|---|
| `writing/works/<workId>/` | 目录 | `WorkStore.dir()` `Writing.kt:630` | 一部作品；id 必须匹配 `ID = [A-Za-z0-9-]{1,64}`（`Writing.kt:2766`） |
| `writing/history/<workId>/<chapterId>/<at>.txt` | 纯文本 | `snapshot()` `:1542`，`history()` `:1555`，`snapshotText()` `:1561`，`restore()` `:1566` | 章正文历史版本，每章最多 `KEEP_SNAPSHOTS = 40`（`:2742`）；`at` 单调递增（同毫秒 +1，`:1547`）；和最近一版相同不存 |
| `writing/history/<workId>/pack-<docId>/<at>.txt` | 纯文本 | 同上，键 `docKey(docId) = "pack-$docId"`（`:1743`） | 设定文档的历史版本，与章共用目录 |
| `writing/preview/<workId>.epub` | EPUB | `previewFile()` `:651`；生成在 `WritingModel.kt:1114-1116`（tmp+rename） | “当书预览”，随时可重建 |
| `writing/stats.json` | JSON `{goal, days:{"yyyy-MM-dd":n}}` | `stats()` `:1984`，`saveStats()` `:1999`，`strictStats()` `:2006`，`statsOrDamaged()` `:2030` | 全局码字统计（不分作品）；坏了另存 `.damaged` / `.damaged-<ms>` |
| `writing/.restore-writing-<uuid>/` | 目录 `{journal.json, prepared/, previous/, committed, stats.previous, stats.prepared}` | `restoreBackupReportLocked()` `:2673`，`recoverInterruptedRestore()` `:583`，`rollbackRestore()` `:597` | 恢复备份的整部替换日志；启动时（`init` `:391`）回滚/清理 |

系统云备份排除 `writing/history/`、`writing/preview/`（`app/src/main/res/xml/backup_rules.xml`、`data_extraction_rules.xml`；`BackupRulesTest.kt` 钉住）。

**全局 SharedPreferences（写作相关）**

| 文件 | 键 | 写处 | 内容 |
|---|---|---|---|
| `writing_ai.xml` | `suggest_count.<workId>` = `"yyyy-MM-dd|n"` | `WritingAi.kt:610-624`，常量 `:4819` | 写作建议当天已发次数 |
| `writing_companion.xml` | `<workId>/<chapterId>` = analysisId | `AppViewModel.kt:1483-1495` | 本章选定的范本分析（陪写） |
| `writing_editor.xml` | `tabs_tip` | `AppViewModel.kt:1498-1507` | 一次性提示 |

`data/Prefs.kt`（`reader.xml`）里**没有**写作字段。所有写作“设置”都在作品级 `assist.json`。

---

## 1. 一部作品的目录布局（`writing/works/<workId>/`）

文件名常量：`Writing.kt:2743-2763`。图例：**原子**=经 `DurableFiles.write`（tmp+fsync+rename）；**日志**=经 `.pending-save.json` 写作保存日志（`beginSave`/`completeSave`，`Writing.kt:418-458`，组件类型见 `componentFile()` `:408-416`：仅 `text/pack/draft/ledger/commits/pending` 六种）；**碰时间**=写后调 `update(workId){it}` 让 `Work.updatedAt` 单调 +1（恢复备份按它判新旧）。

### 1.1 作品级文件

| 文件 | 格式 / 版本字段 | 读写（类·行） | 关键字段 | 原子/日志/碰时间 | 进备份 |
|---|---|---|---|---|---|
| `work.json` | JSON 对象，**无版本** | `read()` `:667`、`write()` `:677`；编解码 `Work.toJson` `:2770`、`toWork` `:2957` | `id,title,author,synopsis,createdAt,updatedAt,previewBookId,volumes[{id,title,chapters[{id,title,words,updatedAt,status}]}]`；`status` ∈ `ChapterStatus{OUTLINE,DRAFT,REVISION,FINAL}`（`:19`），缺省按字数推断（`:2975-2977`） | 原子；`update()` `:700` 保证 `updatedAt = max(clock, old+1)` | 是（作为 works[] 条目本体） |
| `assist.json` | JSON 对象，**无版本**；唯一“迁移键”`sampleLimit2`（`:2864-2870`） | `assist()` `:1575`、`updateAssist()` `:1587`；编解码 `WorkAssist.toJson` `:2823`、`toAssist` `:2872`；类 `WorkAssist` `:176-314` | 见 §5 全字段表；另含旧“设定集” `entries[{id,kind:BibleKind,name,text}]`（`:157-160`），首次 `pack()` 时迁成设定文档后清空（`:1804-1829`） | 原子；碰时间；**不走日志** | 是（读不出则不放该键，恢复保留本机） |
| `changes.json` | JSON **数组**，无版本 | `changes()` `:904`、`writeChanges()` `:916`、`addChange()` `:923`、`markSynced()` `:932`；`ChangeEntry` `:120-140`，编解码 `:2799-2811` | `id,at,kind∈{UNLOCK,FINALIZE,CANON,CASCADE},chapterId,chapterTitle,reason,canon,synced,textHash?,summaryHash?`；`at` 同毫秒顺延（`:926`） | 原子；碰时间 | 是 |
| `ledger.json` | `{format:1, entries:[LedgerEntry]}`；`StoryLedger.FORMAT=1`（`data/StoryLedger.kt:324`），**未知字段整份拒读**（`:190-208`） | `ledger()` `:941`、`saveLedger()` `:1118`、`applyLedger()` `:957`、`applyLedgerByChapter()` `:987`、`restoreLedger()` `:1146`；`StoryLedger.parse` `StoryLedger.kt:330` | 见 §4 | 原子+日志（kind `ledger`）+碰时间；写前把旧样子存进 `ledger-history/` | 是（只放 `entries` 数组，键 `ledger`） |
| `ledger-history/<at>.json` | `{format:1, entries:[…], label}` | `archiveLedger()` `:1107`（最多 `LEDGER_KEEP=30` 版，`:2757`）、`ledgerVersions()` `:1130`、`ledgerVersion()` `:1141` | `label`=改之前为什么改 | 原子 | **否**（恢复时把被替换的本机账本另存一版“从备份恢复”，`:2581-2589`） |
| `ledger-commits.json` | `{format:1, commits:[{chapterId,chapterNo,at,label,inverse:[op]}]}`；`LedgerCommits.FORMAT=1` | `ledgerCommits()` `:1012`、`saveCommits()` `:1061`、`revertChapterSync()` `:1076`；编解码 `data/LedgerCommits.kt:91-128` | `inverse` 只含 `add/update/remove`，每条带 `expected`（乐观并发），最多 `KEEP=300` 笔按整章裁（`LedgerCommits.kt:36-41`） | 原子+日志（`commits`）+碰时间 | 是（键 `ledgerCommits`，只带还在的章） |
| `sync-pending.json` | `{format:1, pending:[{at,result,picked,edits,aspects,payoffs}], declined:{chapterId:{hash,keys}}}`；`SyncPendings.FORMAT=1` | `syncPending()` `:1030`、`updateSyncPending()` `:1042`；编解码 `data/SyncPending.kt:47-185` | `result`=`ChapterSyncResult{chapterId,title,number,hash,sourceDigest(SHA-256),items[SyncItem],dropped,known,parts,noTools,summary}`；按正文 SHA-256 认 | 原子+日志（`pending`），**不碰时间** | **否**；恢复时清掉（`:2600-2602`） |
| `learn.json` | `{format:1, originals, tallies, dismissed, reasons, reasonExamples, reviewTallies?}`（写 format，**读不校验**） | `learning()` `:1624`、`updateLearning()` `:1637`、`recordAiText()` `:1651`；编解码 `data/EditLearning.kt:540-600` | `originals:{chapterId:[{at,text}]}`=被采纳进正文的 AI 原稿（每章 ≤20k 字/40 段，全作品 ≤200k，`EditLearning.kt:92-95`）；`tallies[{key,kind:BAN|RULE,text,before,after,at,chapters:{id:n}}]`；`dismissed[key]`；`reasons{FixReason:n}`；`reviewTallies{类:{fixed,ignored}}` | 原子；**不碰时间** | 是（键 `learn`，`keep(现有章)`） |
| `handoffs.json` | `{chapterId: ChapterHandoff}`，无版本 | `handoffs()` `:1660`、`saveHandoff()` `:1679`；`data/ChapterHandoff.kt:25-58,123-160` | `scene,people[{name,doing,state}],mood,open[],hook,origin∈{LOCAL,AI,AUTHOR},hash,textAt,at` | 原子；不碰时间 | 是（键 `handoffs`） |
| `digests.json` | `{story?:StoryDigest, volumes:{volumeId:VolumeDigest}}`，无版本 | `digests()` `:1693`、`updateDigests()` `:1709`；`data/StoryDigest.kt:11-45,103-` | story `{text,throughId,throughNo,edited,at,stale?}`；volume `{text,chapters[],edited,at,stale?}` | 原子；不碰时间 | 是（键 `digests`） |
| `ailog.json` | JSON 数组，无版本 | `aiLog()` `:1183`、`writeLog()` `:1192`；`WriteRecord` `data/WritingReview.kt:154-179` | `id,at,chapterId,chapterTitle,kind,ask,text,rating,usage?`，最多 100 条 | 原子 | **否** |
| `style-samples.json` | JSON 数组 `[{sig,fallback,sources,samples[{chapterId,title,kind,text}]}]` | `sampleCache()` `:1724`、`saveSampleCache()` `:1727`；`StyleSamples.encodeCache/decodeCache` `data/StyleSamples.kt:330-352` | 文风范例挑选缓存（可重算） | 原子（失败忽略） | **否** |
| `pack/index.json` | JSON **数组**，无版本 | `readPack()` `:1745`、`writePack()` `:1757`；`PackDoc.toJson/toPackDoc` `:2813-2821` | `id,kind:PackKind,title,priority(0..9),always,updatedAt,words`；未知 kind 读成 `REFERENCE`（`:2818`） | 原子；碰时间；`packEpoch` 自增作废解析缓存（`:1759`） | 是（键 `pack`，每项附 `text`） |
| `pack/<docId>.md` | Markdown 正文 | `packText()` `:1834`、`savePackText()` `:1864`（日志 kind `pack`）、`addPackDoc()` `:1838`、`deletePackDoc()`（先存历史）`:1884`、`restorePackDoc()` `:1897`、`importPack()` `:1910` | — | 原子+日志 | 是（并入 `pack[].text`） |
| `references/` | 目录 | `WritingReferences`（`data/WritingReferences.kt:78-433`），`WorkStore.referenceRoot()` `:636` | 见 1.3 | 原子 | 是（键 `references`，整份备份 24 MiB 预算，`WritingReferenceBackup.kt`） |
| `.pending-save.json` | `{kind,id,digest,beforeDigest,[draft: bodyExists,sourceExists,sourceDigest,beforeBodyExists,beforeSourceExists,beforeSourceDigest,revisionExists,revisionDigest,beforeRevisionExists,beforeRevisionDigest],[day,statsBefore,statsAfter]}` | `beginSave()` `:418`、`recoverPendingSaveLocked()` `:496` | 写作保存日志；存在时该作品拒绝再写、拒绝被恢复覆盖、整部不进备份（`:2082-2086`） | — | 否 |
| `.recovered-save.json` | 同上（改名而来） | `:570-574` | “中断后修复过”守卫：下次恢复先存历史、保留本机候选稿 | — | 否 |
| `.draft-save-previous/{body,source,revision}` | 原字节 | `beginSave()` `:430-439`、`recoverDraftPair()` `:461` | 草稿三件套回滚暂存 | — | 否 |
| `*.damaged` / `*.damaged-<ms>` / `*.tmp` | 原字节 | `DurableFiles` | 坏文件隔离、写盘临时文件 | — | 否 |

### 1.2 每章文件（`<chapterId>` 同样匹配 `ID`）

| 文件 | 格式 / 版本 | 读写 | 关键字段 | 原子/日志/碰时间 | 进备份 |
|---|---|---|---|---|---|
| `<ch>.txt` | 纯文本正文 | `text()` `:1502`、`saveText()` `:1507`/`saveTextLocked()` `:1510`（定稿锁 `check(!old.locked)` `:1520`；`count=false` 时不记码字） | — | 原子+日志（`text`，含码字统计 before/after）+碰时间（章 `words/updatedAt/status`） | 是（`texts` 必须每章都有） |
| `<ch>.card.json` | JSON 对象，**无版本** | `card()` `:1166`、`saveCard()` `:1331`、`updateCard()` `:1353`、`writeCardPlan()` `:1434`、`cardStamp()` `:1162`；编解码 `:2782-2797`；类 `ChapterCard` `:37-111` | `facts,boundary,pov,countdown,hook,threads,summary,plan,auto,updatedAt,beats,beatsDone[],aiOutline,aiBeats,change,moves[{action,text,id}],summaryStale?` | 原子；碰时间；**不走日志**；`updatedAt` 单调 | 是（键 `cards`，有过滤，见 §7 缺口） |
| `<ch>.review.json` | JSON 对象 | `review()` `:1318`、`saveReview()` `:1325`；`ChapterReview` `data/WritingReview.kt:108-150` | `textHash,at,gates[{gate,at,error,issues[{quote,problem,fix,state,category?,severity?,located?,sourceRef?,sourceQuote?,sourceLabel?,sourceLocated?}]}]` | 原子 | **否** |
| `<ch>.draft.txt` | 纯文本（整章候选稿） | `draft()` `:1223`、`draftContent()` `:1227`、`saveDraft()` `:1251`/`saveDraftLocked()` `:1256` | — | 原子+日志（`draft`，三件套一起）+碰时间 | 是（`drafts`，空串=明确无草稿） |
| `<ch>.draft.reference.json` | `{version:1,draftFingerprint,analysisId,sourceFingerprint,chapterLength,verified,blocked,[beatsWritten,beatsTotal]}` ≤2 KiB | `DraftReferenceCodec` `data/DraftReferenceProvenance.kt:36-91` | 草稿 SHA-256 指纹必须对上正文，否则阻止采纳 | 同上 | 是（`draftSources`；缺失/损坏时备份写成 `blocked:true`） |
| `<ch>.draft.revision.json` | `{version:1,currentFingerprint,initialFingerprint,initialText,[alternateFingerprint,alternateText]}` ≤8 MiB | `DraftRevisionCodec` `data/DraftRevisionSnapshot.kt:12-57` | 自动修订前的“创作初稿”和对照版 | 同上；坏了必须先 `keptDamaged` 才能覆盖（`:1265-1271`） | 是（`draftRevisions`） |

### 1.3 `references/`（写作范本）

| 路径 | 格式 | 读写 |
|---|---|---|
| `references/<refId>/reference.json` | `{id,title,author,sourceName,sourceBookId,words,fingerprint,importedAt,chapters[{id,index,title,number,words,fingerprint}]}` | `WritingReferences.writeReference/referenceToJson/referenceFromJson` `:267-302` |
| `references/<refId>/<chapterId>.txt` | 范本章正文（SHA-256 必须对上） | `WritingReferences.text()` `:121-127` |
| `references/analyses.json` | 数组 `ReferenceAnalysis{id,referenceId,referenceTitle,chapterId,chapterTitle,targetChapterId,part,start,end,sourceFingerprint,targetFingerprint,body,createdAt,applied}`，≤100 份 | `analyses()` `:222`、`writeAnalyses()` `:238`、`forgetTarget()` `:216` |
| `references/.import-<id>/` | 导入暂存 | `:201`、`cleanStaleImports()` `:211` |

### 1.4 只在内存里、**磁盘上没有**的东西（迁移无可迁）

| 东西 | 位置 | 备注 |
|---|---|---|
| 编辑器里 AI 写/改的结果（最接近 v2“待收块”） | `InlineWrite`、`WriteAiState`（`WritingAi.kt:186-274`） | 离开/转屏即丢；v2 待收块是全新存储 |
| 草稿审读结果与“不改”标记 | `DraftState.assessment/ignoredFindings/reviewDecisions`（`WritingAi.kt:4849-4910`） | 不存盘 |
| 收尾进度 | `FinishRun`（`ChapterFinish.kt:30-90`） | 进程死就从头来 |
| 写法图 | `WritingMethodMap.kt` | 不存盘 |
| 来源标记（哪些字是 AI 写的） | 无 | 唯一近似物是 `learn.json.originals`（§6.4） |

---

## 2. 每个文件 → v2 名词

| 现文件 / 字段 | v2 去处 | 说明 / 不合槽之处 |
|---|---|---|
| `work.json` 卷章结构、title/author/synopsis | 作品元数据（保留原样） | `status` → 章状态点：OUTLINE→未写，DRAFT/REVISION→在写，FINAL→已收尾；**定稿锁取消**（`WorkChapter.locked` `:29`、`saveText` 的锁检查 `:1520`） |
| `<ch>.txt` | 章正文 | 原样 |
| `history/…/<at>.txt` | 历史版本 | 原样；v2 继续用 |
| `history/…/pack-<docId>/` | 设定小节的历史 | 设定若改成单文档多小节，需要决定是按小节还是按整份留历史；旧的 `pack-<docId>` 版本保留只读 |
| `pack/index.json` + `pack/*.md` | 设定小节 / 写法小节 / 状态（导入一次）/ 章纲（拆章）/ 只读附件 | 按 kind 见 §3 |
| `assist.json` | 写法（flavor/style/banned/learned/accepted/declined/sample*）+ 5 项设置（temperature/thinking/briefLimit/knowledgeLimit/…）+ 排版 `format` | 其余约 20 项设置删（§5）。`synced` 是“已整理”标记（章 → SyncMark），v2 收尾标记可沿用；`draftIntents` → 历史版本备注或丢；`draftWorkflows` 丢；`entries`（BibleEntry）已有迁移，v2 要再认一次（旧备份里可能还有） |
| `ledger.json` | 状态（单一事实源） | §4；章号→章 id 的转换是最大风险 |
| `ledger-history/` | 状态的历史版本（只读） | v2 状态按章 patch 撤，旧整份快照保留只读 |
| `ledger-commits.json` | 状态的“每章 patch 记录”（按章撤） | 与 v2“状态更新只在收尾、按章撤”同构，可直接转换：每笔 commit = 某章一次已确认的状态更新的逆操作 |
| `sync-pending.json` | 收尾的“状态更新清单”草稿 | 本机暂存、不进备份；迁移时可丢（重跑收尾）或转成待确认清单；SyncItem 里 `NEW/CONFLICT` 组（写设定包）在 v2 没有直接对应（v2 收尾只改状态，设定改由作者） |
| `<ch>.card.json` | 章纲（要点 + 挂的伏笔 id）+ 章摘要 + 章元数据 | §6.1；**九项+节拍 → 2–6 行要点放不下** |
| `<ch>.draft.txt` (+reference/revision) | 该章一个（或多个）历史版本 | 设计文档八：候选稿 → 历史版本；`initialText`/`alternateText` 各存一版；范本来源（analysisId 等）写进版本备注；不转成待收块 |
| `<ch>.review.json` | 丢（三道审读删除），文件保留只读 | 不进备份，本来就是可重算缓存 |
| `changes.json` | 修订日志（只读附件） | UNLOCK 理由、FINALIZE、CANON（设定变更待同步 `pending = canon && !synced`）、CASCADE；v2 无定稿锁，未同步的 CANON 可转“可能过时”标记 |
| `learn.json` | 写法·学到的偏好（引擎状态）+ 来源标记的推断源 | `originals` 用于推断来源标记（§6.4）；`tallies/dismissed/reasons/reviewTallies` 是“学我的改法”内部状态，保留 |
| `handoffs.json` | 派生数据（前情/下一章接口） | v2 前情用“上一章结尾 1500 字”；`origin=AUTHOR` 的卡是作者手写内容，不能丢 → 保留只读或并入下一章要点草稿 |
| `digests.json` | 前情分层摘要（全书一段 + 卷摘要） | v2 §六第 4 层直接沿用；`edited/stale` 保留 |
| `ailog.json` | 丢（AI 记录评分删除），文件保留 | 不进备份 |
| `style-samples.json` | 丢（缓存） | 但若 v2“样章”要从现有自动范例初始化，可从这里或 `StyleSamples.pick` 现算 |
| `references/` | 只读附件（写作范本删除） | 分析 `body` 是 AI 产出的技法说明，可选择性导入写法；默认只读 |
| `stats.json` | 原样 | 语义变：v2 AI 写的字也计数（现在 `count=false`，`WritingAi.kt:1144`） |
| 待收块、来源标记 | **新文件** | 现无对应持久数据 |

---

## 3. 设定包 13 类（`PackKind`，`data/WritingPack.kt:18-32`）

字段：`label, priority(默认), always(默认常用), hint`。`PackDoc{id,kind,title,priority,always,updatedAt,words}`（`:35-43`）。导入时按文件名正则认类（`PackImport.rules` `:95-109`、`classify()` `:115-135`）。

| enum | 中文 | 默认 prio / always | 建议 v2 去处 | 备注 |
|---|---|---|---|---|
| `INSTRUCTION` | 工作说明 | 0 / true | **只读附件**；若是普通说明（非“提示词”）可选择并入 写法·规则 | 标题含“提示词/prompt”是项目包阶段模板（`ProjectSources.phaseOf` `data/ChapterWritingTask.kt:91-99`），v2 删项目包模式 → 不能再当规矩生效 |
| `OUTLINE` | 总纲 | 1 / true | 设定·总纲 | 常含结局，建议迁移时提示作者设“对 AI 隐藏到第 N 章” |
| `INVARIANT` | 不变量 | 2 / true | 设定·硬设定（不变量小节） | “要回收的原话和物件”与伏笔重叠，不自动进状态 |
| `VOLUME` | 卷纲细纲 | 2 / false | **章纲**（按 `ChapterOutlines`/`plannedCard()` 拆出每章 → 要点）+ 原文**只读附件** | 有它就触发项目包模式（`hasProject` `ChapterWritingTask.kt:194-196`）；章组/接续（`OutlineEntry.shared`）拆不进单章要点 |
| `CANON` | 硬性设定 | 3 / true | 设定·世界 / 势力 / 名词表 | 一份可能混了世界、势力、年表，按 `##` 小节拆或整份进“世界” |
| `CHARACTER` | 人物档案 | 3 / true | 设定·人物（每人一节，`ChapterBriefs.characters` 能按人拆） | 档案里的“现状”类句子与状态 STATE 重叠，不自动拆 |
| `AWARENESS` | 察觉表 | 4 / true | **状态·知情**（`LedgerImport.entries` 导入一次，`LedgerPack.kt:64-95`）+ 原文**只读附件** | 视角人物不知道的格 → `secret=true` 条目 |
| `FORESHADOW` | 伏笔表 | 4 / true | **状态·伏笔**（同上导入）+ 原文**只读附件** | 现在 UI 还会把“没导入账本的”伏笔表行拼进来显示（`ui/WritingReviewUi.kt:542-558`），v2 之后只认状态 |
| `STYLE` | 写作规范 | 5 / true | 写法·规则（写作规范小节） | 里面的“禁用词”可提示作者挪进禁用套话，不自动 |
| `VOICE` | 称谓与语气 | 5 / true | 设定·人物（说话方式小节）；设计文档三把“称谓语气”归设定 | 也被 `LedgerImport` 用来认人名别名（`LedgerPack.kt:66`） |
| `RULES` | 检查规则 | 5 / false | 写法·规则（机检规则小节） | 必须保持 `CheckRules.parseDocs` 可解析（`data/WritingRules.kt:78-90`） |
| `TECHNIQUE` | 技法参考 | 6 / true | **待定**：设计文档三的表把“技法参考”列在设定的替代项里，但语义是写法；建议进 写法·样章/规则，或只读附件 | 需要产品决定 |
| `REFERENCE` | 资料 | 7 / false | 设定·其他（按需）；标题为 `LEDGER_EXPORT_TITLE = "故事账本（导出）"`（`LedgerPack.kt:122`）的是账本派生物 → **只读附件，不导入** | 未知 kind 也读成 REFERENCE（`Writing.kt:2818`） |

`priority`/`always` 在 v2 没有直接对应（v2 按“本章要点和出场人物挑小节”）。可保留为小节的“常带”标记；`priority` 用作小节排序。
“对 AI 隐藏到第 N 章”现在**没有**任何字段；最接近的是账本 `secret`（但它现在是“发给 AI、只是不许写进正文”，语义不同）。

旧“设定集”`BibleKind{CHARACTER,WORLD,OUTLINE,FORESHADOW,OTHER}`（`Writing.kt:157`）→ 现有迁移映射到 CHARACTER/CANON/OUTLINE/REFERENCE/REFERENCE（`:1811-1817`）。v2 读旧数据时仍要先跑这一步（或直接映射到设定小节）。

---

## 4. 故事账本与重复事实

### 4.1 条目 `LedgerEntry`（`data/StoryLedger.kt:54-188`）

`LedgerKind`（`:13-24`）：`STATE 人物状态`、`EVENT 发生的事`、`KNOW 知情`、`PROMISE 伏笔`、`TIME 时间线`、`HOLD 数值与持有`（受 `assist.holdings` 开关）。

| 字段 | 含义 | v2 状态 |
|---|---|---|
| `id` (UUID) | — | 条目 id（伏笔 id 被章纲 `moves[].id` 引用） |
| `kind` | 见上 | STATE/HOLD→人物现状；KNOW→知情；PROMISE→伏笔；TIME→时间线；**EVENT 在 v2 四类里没有对应**（建议并入时间线或单设“事件”） |
| `text`, `subject`, `aspect`（`LEDGER_ASPECTS` 位置/身体/随身/目标/关系/情绪/身份 `:51`） | 事实、谁、哪方面 | 原样 |
| `from: Int?` / `volume: Int?` / `until: Int?` | **设定章号**（含 `card.plan` 细纲章号）/只知卷号/失效章号 | **v2 要按章 id 记**：迁移需 `chapterNo()`（`data/WritingBrief.kt:1018-1029`）反查章 id；只有 `volume` 的条目无法定到章（保留原值） |
| `payoff`, `done`, `closed`, `lastAdvanced`, `state: PromiseState?`（`PLANTED,ADVANCING,PAUSED,CLOSED,DROPPED`，只存 PAUSED/DROPPED，`ForeshadowLife.kt:8`） | 伏笔：计划收章、已收、收于、最近推进、作者设的暂缓/放弃 | 伏笔：埋于/计划收于/已收 + 暂缓/放弃；同样是章号 |
| `via`, `stance: KnowStance?`（`KNOWS/MISTAKEN/HIDING`；旧数据写成正文前缀“（误会）”，`:30-49`）, `correctedIn`(章 id), `correctedQuote` | 知情 | 原样 |
| `secret` | 只有作者知道 | v2“未到揭晓章的真相不发”：`secret+until` 可映射为“隐藏到第 until 章”，但现语义是**照发给 AI**（`render` 末段 `:551-553`），是行为改变 |
| `quote` | 原句依据 | 原样（QuoteMatch 定位） |
| `chapterId`, `origin ∈ {IMPORT,SYNC,MANUAL}` | 整理来源章 | v2“记在哪章”的天然字段 |
| `recheck` | 改定稿后原句找不到，待复核 | ≈ v2“可能过时” |
| `before`, `delta`, `item` | HOLD 期初/变化/物品 | 人物现状的子类型 |
| `updatedAt` | 改动时间（乐观并发比对的一部分） | 原样 |

去重键 `LedgerEntry.key`（`:138-145`）：`kind|subject|aspect|normalize(knowText)` + STATE/TIME/HOLD 加 `|from` + `|secret` + 非 KNOWS 的 stance。`StoryLedger.apply` 加条时按 key 去重（`:348-401`）。

### 4.2 改动、乐观并发、按章撤

- 改动类型 `LedgerOp`（`:294-315`）：`Add(entry, exact)`、`Update(entry, expected, exact)`、`Close(id, chapter, quote, chapterId)`、`Remove(id, expected)`、`Advance(id, chapter, quote)`。
- 乐观并发：`Update/Remove` 带 `expected`；账本里那条已不等于 `expected` → `LedgerConflict`，整批不写（`:362-364,377-379`）。UI 编辑、删章 FLAG、撤回都用它。
- 每章整理：`applyLedgerByChapter()`（`Writing.kt:987-1006`）→ 每章算 `LedgerCommits.inverse(before, after, touched)`（`LedgerCommits.kt:63-77`）记一笔 `LedgerCommit`；整批只存一个历史版本。
- 撤回：`revertChapterSync()`（`Writing.kt:1076-1105`）先在内存试跑逆操作，冲突抛 `LedgerCommits.CONFLICT`；再删记录与 `assist.synced[chapterId]`，最后写账本，失败放回。
- 删章：`forgetChaptersLedger()`（`:800-852`）RETRACT=按记录倒回 + `LedgerCommits.retract`（伏笔改回开着、误会改回未解，`LedgerCommits.kt:135-148`），FLAG=标 `recheck` 并记一笔 CASCADE 变更。
- “写某章时什么算已定”：`StoryLedger.established()`（`:403-426`）——SYNC 来的只认非本章、（必要时）已定稿章的；`recheck` 去掉并遮住同人同方面更早的状态。
- 读到第 N 章：`StoryLedger.snapshot()`（`:432-462`）+ `LedgerSnapshot.render()`（`:489-556`）。

v2 映射：`LedgerCommit` 就是“某章的状态 patch 的逆”，可直接转成 v2 的 per-chapter patch 日志（按章撤）；但 v2 需要正向 patch，迁移时由 `inverse` 反推或干脆标“迁移前”基线。

### 4.3 同一事实的多处存放与现在的去重

| 事实 | 存放处 | 现在怎么对齐 / 去重 |
|---|---|---|
| 伏笔 | ① 伏笔表 `pack/*.md`（FORESHADOW，表格行，`ChapterBriefs.foreshadows` `data/WritingBrief.kt:470`，`Foreshadow{what,planted,payoff,done,doc,line,statusColumn,closed}` `:34-43`）② 账本 PROMISE ③ 细纲卡 `moves[{action:PLANT/ADVANCE/PAYOFF/DEFER,text,id}]`（`data/ForeshadowMoves.kt`）④ 线索体检/交接卡 `open[]` 自由文字 | ①→② 只在作者点“从设定包导入”时（`ledgerImportPreview/importLedger` `LedgerPack.kt:108-113`），用 `LedgerImport.same()`=key 相同或 `ChapterBriefs.same()`（规范化后相等或包含且短方≥4 字、≥长方 40%，`WritingBrief.kt:855-862`）去重；UI 展示时 `mergeWritingForeshadows()`（`ui/WritingReviewUi.kt:542-558`）用同一模糊比对把①②合并显示；③→② 靠 `ForeshadowMoves.link()`（连续 ≥4 字相同且唯一最佳，`ForeshadowMoves.kt:73-84`）写入 `ledgerId`，在 `saveCard/updateCard` 时自动做（`Writing.kt:1341-1345`）；标已回收时还会改伏笔表那一行（`WritingModel.kt:994-1001`，`ChapterBriefs.markDone`） |
| 知情 | 察觉表（AWARENESS）、账本 KNOW | 同上，仅导入时去重 |
| 人物现状 | 人物档案（CHARACTER 文本）、账本 STATE、HOLD；交接卡 `people[].state` | 不去重（文档是自由文字） |
| 摘要 | 细纲卡 `summary`、卷摘要、故事至今、`ChapterSyncResult.summary` | 层级关系，不去重；`summaryStale` / `stale` 标过期（`FinalCascade.kt`） |
| 章事实 | 细纲卡 `facts/change`、卷纲细纲文档对应段（`plannedCard` 动态提取）、账本 EVENT | `ChapterCard.auto` 指纹判断“卡是否仍跟随细纲文档”（`WritingOutline.kt:323,379-403`） |

v2 迁移建议：②是基线；①的未导入行按 `LedgerImport.fresh()` 补入（origin=IMPORT）；③的 `ledgerId` 非空 → 章纲挂伏笔 id，空 → 新建伏笔或留作要点文字（**需决定**）；①原文转只读附件。

---

## 5. 写法类数据的精确位置

全部是**作品级**（`assist.json` 或作品目录下文件），除标注“内置”或“全局”。

| 现名 | 存储 | 字段/位置 | v2 写法去处 |
|---|---|---|---|
| 口味 | `assist.json` | `flavor`（`Writing.kt:180`） | 口味一句话 |
| 对文风的要求 | `assist.json` | `style`（`:178`） | 写法·规则（或口味补充） |
| 我的黑名单 | `assist.json` | `banned[]` ≤200，`cleanBanned`（`:239,290`） | 禁用套话 |
| 从改稿学到的 | `assist.json` + `learn.json` | `learned[]` ≤50（`:255`）；候选/计数/不再提在 `learn.json` | 学到的偏好（可删） |
| 采纳/没采纳的改法 | `assist.json` | `accepted[StyleExample{action,before,after,at}]` ≤20，`declined[]` ≤10，`rejected:Int`（`:184-188,163`） | 学到的偏好的例子（或丢，保留只读） |
| 文风范例 | 运行时从定稿章挑（`data/StyleSamples.kt`），设置在 `assist.json`，缓存 `style-samples.json` | `sampleLimit`(+`sampleLimit2`)、`sampleFallback`、`sampleSkip[]`、`sampleShift{}`（`:206-213`） | 样章：v2 样章是作者自写 1–3 段；**不合槽**——现在是自动摘录。可把当前挑中的几段作为“建议样章”给作者确认 |
| 查 AI 腔 | `assist.json` + 内置清单 | `aiCliche`（`:221`）；清单 `data/AiCliche.kt:11`；改稿写法要求 `EDIT_RULES`（`ai/WritePrompts.kt:259`） | 禁用套话的内置部分 |
| 内置写正文要求 | 内置 | `VOICE_RULES`（`ai/WritePrompts.kt:671`）、`proseTail()` `:706`、`voiceTail()` `:283` | 留在代码，不迁 |
| 写作规范 | `pack/*.md` kind `STYLE` | — | 写法·规则 |
| 称谓与语气 | `pack/*.md` kind `VOICE` | — | 设定·人物（说话方式）（设计文档） |
| 技法参考 | `pack/*.md` kind `TECHNIQUE` | — | 待定（§3） |
| 检查规则 | `pack/*.md` kind `RULES`（`CheckRules.parse`） | — | 写法·规则（机检） |
| 写作范本 | `references/`（§1.3） | — | 只读附件 |
| 本章写作要求 | `assist.json` | `draftIntents{chapterId:{instruction,targetLength,workflowChoice?}}`（`:217`） | 历史版本备注 / 丢 |
| 排版 | `assist.json` | `format: FormatSettings`（`data/TextFormat.kt:24-`） | 不是写法，**保留**为作品排版设置 |
| 范本陪写选择 | **全局** prefs `writing_companion.xml` | `<workId>/<chapterId>` | 丢 |

`assist.json` 其余设置及 v2 去留：保留 → `temperature`（`cleanTemperature` 上限 1.1，`:312`）、`thinking`、`briefLimit`、`knowledgeLimit`、（`finish.learn` 或新开关“学我的改法”）；删 → `realtime`、`suggestKinds/suggestGap/suggestCap`、`syncTip`、`beatVariants`、`finish{sync,summary,review,learn,handoff}`、`draftPrep`、`planOptions`、`autoRevise`、`staleForeshadow`、`draftWorkflows`、`holdings`（HOLD 类开关，v2 若保留数值持有则作为状态类型，不再是开关）；保留语义 → `synced{chapterId:{hash,at}}`（“已收尾/已整理”标记，`ChapterSyncs.isSynced` 认新旧两种哈希，`data/WritingSync.kt:143`）。

---

## 6. 章级元数据

### 6.1 细纲卡 `ChapterCard`（`<ch>.card.json`）

| 字段 | 现含义 | v2 |
|---|---|---|
| `facts,boundary,pov,countdown,hook,threads` | 细纲六项（`auto` 指纹覆盖的范围，`outlineHash` `WritingOutline.kt:323`） | 要点（逐条一行，设计文档八） |
| `change` | 本章改变了什么 | 要点一行 |
| `beats` | 一行一拍（`Beats.parse` ≤30 拍，可带“（800字）”，`data/Beats.kt:20-60`） | 要点（每拍一行）；**超过 6 行不合槽**：建议全部保留，UI 提示精简，或把六项合成 1–2 行、节拍作要点 |
| `beatsDone[]` | 已写的拍号 | 要点“已写”标记 / 丢 |
| `aiOutline`, `aiBeats` | AI 拟、待确认 | 要点“待确认”标记 |
| `moves[]` | 伏笔动作（含 `ledgerId`） | 章纲挂的伏笔 id + 动作（埋/收；推进/暂缓 v2 未定义） |
| `summary`, `summaryStale` | 章摘要、过期 | 章摘要 + “可能过时” |
| `plan` | 细纲章号（“楔子”“第12章（上）”等；挪章时自动写入固定章号，`numberPins` `Writing.kt:1487-1500`） | 章元数据“设定章号”——**迁移账本章号时必须用** |
| `auto` | 从卷纲细纲提取时的指纹；≠0 表示卡跟随细纲文档 | 丢；但**迁移必须先物化** `plannedCard()` 的结果（`WritingOutline.kt:379-403`）：没有卡文件或卡是 auto 的章，实际细纲来自 VOLUME 文档的运行时提取，只读 `.card.json` 会丢 |
| `updatedAt` | 卡自己的修改时间（恢复备份逐卡比新旧） | 保留 |

### 6.2 状态、锁、修订日志

- `WorkChapter.status`（`work.json`）+ `locked = status==FINAL`（`Writing.kt:28-30`）。
- `setStatus()`（`:879-899`）：解锁必须写原因，记 `ChangeEntry(UNLOCK, reason, canon, textHash, summaryHash)`；定稿先存一版历史，记 `FINALIZE`。
- 重新定稿后的级联核对：`FinalCascade`（`data/FinalCascade.kt:36-191`，`refinalPending` `:112`，`cascadeFinal` `:124`）比 `textHash`，标账本 `recheck`、卡 `summaryStale`、digests `stale`，记 `CASCADE` 变更。
- v2：锁和理由取消；`changes.json` 整份转只读“修订日志”附件；`recheck/summaryStale/stale` 合并为 v2 的“可能过时”。

### 6.3 候选稿、版本、历史

- 候选稿：`<ch>.draft.txt` + `.draft.reference.json`（含逐拍进度 `beatsWritten/beatsTotal`）+ `.draft.revision.json`（`initialText`、`alternateText`）。三件同一事务（`saveDraftLocked` `Writing.kt:1256-1309`）。
- 采纳：`WritingModel.kt:1015` 处 `recordAiText(..., replace)`；整章替换前存历史；采纳不计码字。
- 历史版本：§0 `history/`。
- v2：每个非空候选稿 → 该章一个历史版本（`initialText`、`alternateText` 各一版），来源信息放版本备注。时间戳用文件 mtime 或 `Work.updatedAt`，并用 `snapshot()` 的单调 `at` 规则避免撞名。

### 6.4 来源标记的唯一线索

`learn.json.originals[chapterId] = [{at, text}]`：每段采纳进正文的 AI 原稿（含编辑器采纳、AI 改稿 `aiEdited` 合并，`EditLearning.kt:146-204`），每章最近 20k 字/40 段，全作品 200k。v2 迁移可用 `QuoteMatch.range()`（`data/DraftWorkflow.kt:121-131`）或段对齐 `EditLearning.compare()`（`:246`）在当前正文里定位，生成“AI 写、作者改过/未改”的初始来源标记，并标“迁移推断”。超出上限被裁掉的早期 AI 字无从恢复。

### 6.5 其它章级

- 审稿结果 `<ch>.review.json`（§1.2）：丢。
- 交接卡 `handoffs.json[chapterId]`：`origin=AUTHOR` 的要保留。
- 已整理标记 `assist.synced[chapterId]`、暂存整理 `sync-pending.json`。

---

## 7. 备份 / 恢复

### 7.1 外层

`AppViewModel.backupData()`（`:2634-2651`）把 `WorkStore.backupReport().bytes` 放成外层 zip 里的 `writing.json`；恢复时 `merge("writing.json") { writingAi.forget(); writing.restoreBackupReport(it) }`（`:2689-2696`）。外层 JSON 上限 `MAX_WRITING_JSON_BYTES = 64 MiB`（`data/WritingReferenceBackup.kt:17`）。

### 7.2 `writing.json` 结构（`backupReportLocked()` `Writing.kt:2072-2263`）

```
{ "format": 1,                      // 写入但恢复时不校验
  "goal": n, "days": {"yyyy-MM-dd": n},   // 码字统计（可缺）
  "works": [ {
     ...Work.toJson 全部字段...,
     "texts":  {chapterId: "正文"},            // 必有，每章必须有（缺即整份拒绝）
     "cards":  {chapterId: ChapterCard},       // 只放“非空”卡（:2159）
     "drafts": {chapterId: "候选稿"|""},        // ""=明确无草稿
     "draftSources":   {chapterId: {...}|null},
     "draftRevisions": {chapterId: {...}|null},
     "assist": WorkAssist,        // 可缺（读不出不放）
     "pack": [PackDoc + "text"],  // 可缺
     "changes": [ChangeEntry],    // 可缺
     "ledger": [LedgerEntry],     // 可缺；注意只是 entries 数组，不含 format
     "ledgerCommits": [commit],   // 可缺
     "learn": LearnData,          // 可缺
     "handoffs": {...},           // 可缺
     "digests": {...},            // 可缺
     "references": {...}          // 可缺，24 MiB 预算
  } ] }
```

不进备份：`history/`、`ledger-history/`、`ailog.json`、`<ch>.review.json`、`sync-pending.json`、`style-samples.json`、`preview/`、各种日志/守卫文件。有 `.pending-save.json` 的作品整部不进（`:2082-2086`）。

### 7.3 恢复规则（`parseRestoreWork()` `:2265-2503`，`stageRestoreWork()` `:2540-2647`，`restoreBackupReportLocked()` `:2673-2735`）

1. 全量预检：id 格式、去重、每章正文、卡/设定/草稿字段类型（`checkedInteger` `:2019`），坏就整份拒绝、不动本机。
2. 整部跳过：本机 `updatedAt >= 备份`；本机有 `.pending-save.json`；本机 `work.json`/`pack/index.json` 读不出；备份删掉的章在本机还有候选稿或初稿；本机有设定文档/细纲卡的 `updatedAt` 比备份新（`:2419-2449`）。
3. 缺键 = 旧备份没有这项 → 保留本机（drafts、assist、pack、changes、ledger、learn、handoffs、digests、references、ledgerCommits 各自规则，`learn` 还会清掉被换正文章的原稿 `:2614-2623`）。
4. 候选稿与初稿冲突时保留本机（`:2453-2499`）。
5. 本机账本与备份不同 → 先存进暂存目录里的 `ledger-history`（label“从备份恢复”）。本机正文、设定文档恢复前存历史（`snapshotBeforeRestore` `:2649-2660`）。
6. 每部在 `prepared/` 里拼好，写 `journal.json` 后逐部 rename 交换，`committed` 标记；任意时刻进程死，下次启动回滚（`:583-628`）。
7. `sync-pending.json`、`.recovered-save.json` 恢复后清掉；`previewBookId` 保留本机的。

**v2 要点**：v2 的 `writing.json` 应升 `format: 2`，新增键（设定/状态/章纲/写法/待收块/来源标记），**旧键继续写**或至少 `parseRestoreWork` 继续能读 `format:1`/无 format 的旧包；恢复旧包后再跑一次迁移。当前恢复不看 `format`，旧版本 App 读新包时会忽略未知键——若 v2 不再写旧键，旧 App 恢复新包会丢 v2 数据（可接受但应在升级说明里写明）。

**已发现的备份缺口（疑似，需核实后修）**：`cards` 过滤条件 `!isEmpty || summary || plan || auto != 0 || beatsDone`（`Writing.kt:2159`）里 `isEmpty` 只看六项和 `beats`，所以**只有 `change`、`moves`、`aiOutline/aiBeats`、`summaryStale` 的卡不进备份**。v2 迁移不能依赖从备份恢复出来的卡完整。

---

## 8. 值得沿用的零件

| 零件 | 位置 | 用途 |
|---|---|---|
| 原子写 | `DurableFiles.write()` `data/DurableFiles.kt:9-16` | tmp + `fd.sync()` + rename；返回是否成功（调用方都 `check(...)`）。注意：不 fsync 目录 |
| 坏文件隔离 | `DurableFiles.keepDamaged()` `:19-22`、`keptDamaged()` `:28-34` | `.damaged`，内容不同再 `.damaged-<ms>`；“确实存下才允许覆盖” |
| 多组件写作保存日志 | `beginSave/completeSave/recoverPendingSaveLocked` `Writing.kt:418-581` | 先写 marker（含新旧 SHA-256），写组件，改元数据，删 marker；启动修复；可扩展 `componentFile()` 的组件类型给 v2 新文件 |
| 进程内同根锁 | `processLocks` + `withProcessLock()` `Writing.kt:377,388`；加锁顺序先对象后 processLock | 多窗口/多实例 |
| 恢复交换日志 | `restoreBackupReportLocked/rollbackRestore/recoverInterruptedRestore` `:583-628,2673-2735` | 整部替换的崩溃安全 |
| 单调时间戳 | `update()` `:700-707`（`max(clock, old+1)`）、`addChange` `:926`、`snapshot` `:1547`、`archiveLedger` `:1110-1111`、卡 `updatedAt` `:1335,1362` | 恢复新旧判断 |
| 指纹 | `WritingReferences.fingerprint()` SHA-256 hex `data/WritingReferences.kt:94`；`DraftChecks.hash()` `data/DraftWorkflow.kt:137`；`WorkStore.digest()` `Writing.kt:405`；`ChapterSyncs.normalize/hash/digest` `data/WritingSync.kt:129-142`（hash=规范化后 `hashCode`，排版不敏感；digest=SHA-256） | 待收块/来源标记锚定、“正文改过没有” |
| 原句定位 | `QuoteMatch.key/found/locate/range` `data/DraftWorkflow.kt:102-131` | 全半角/引号/空白折叠后定位并映回原文区间；v2 待收块重定位、体检证据、来源标记迁移都能用 |
| 账本乐观并发 + 逆操作 | `StoryLedger.apply` `StoryLedger.kt:348`、`LedgerConflict` `:317`、`LedgerCommits.inverse/retract/trim` `LedgerCommits.kt:36-148` | v2 状态 patch 与按章撤 |
| 严格 JSON 读 | `StoryLedger.fromJson` 字段白名单与类型检查 `:190-292`；`checkedInteger` `Writing.kt:2019` | 防止坏字段被静默丢 |
| 草稿三件套指纹绑定 | `DraftReferenceCodec` / `DraftRevisionCodec` | sidecar 必须与正文 SHA-256 对上，否则阻止采纳——待收块与来源标记 sidecar 可照此设计 |
| 章号与细纲章号 | `chapterNo()`/`planNumber()` `WritingBrief.kt:1006-1029`；挪章固定章号 `numberPins` `Writing.kt:1487` | 账本章号 ↔ 章 id 迁移 |
| 去重比对 | `ChapterBriefs.same()` `WritingBrief.kt:855`、`LedgerImport.same/fresh()` `LedgerPack.kt:97-105`、`ForeshadowMoves.link/common/similarity` `ForeshadowMoves.kt:73-117` | 导入伏笔表/察觉表进状态时去重 |
| 设定包解析缓存 | `packSources()` `Writing.kt:1778-1792`、`packEpoch`、`PackSourceCache` | 设定 v2 读路径可沿用“版本=文件 mtime+size+epoch”模式 |

---

## 9. 钉住现格式的测试（“读旧格式”路径要继续绿）

数据层（`data/`）：
- 作品/备份/恢复总体：`WritingTest.kt`（`backupRestoresWorksAndKeepsNewerLocalCopies` :190、`legacyBackupWithoutOptionalWritingComponentsStillRestoresText` :312、`olderBackupKeepsLegacyPackAndCardEditsWhoseWorkTimestampDidNotChange` :378、`olderCardAndPackObjectsMayOmitNewOptionalFields` :420、`startupRecoversInterruptedRestoreJournal` :464 等）、`WritingDataFixTest.kt`（直接写 `assist.json`/`changes.json`/`work.json`/`.card.json` 坏文件，:146、:196、:225）、`WritingSafetyTest.kt`（`legacyBackupWithoutDraftsPreservesTheLocalDraft` :120、`legacyAssistAndBackupWithoutReviewRequirementRemainReadable` :198）。
- 保存日志/中断修复：`WritingCommitRecoveryTest.kt`（`.pending-save.json`、`.draft.reference.json`，:30–:274）。
- 草稿三件套：`WritingDraftRevisionTest.kt`、`DraftRevisionSnapshotTest.kt`、`DraftWorkflowTest.kt`、`BeatsTest.kt`（`beatProgressIsStoredWithTheCandidateAndSurvivesBackup` :161）。
- 细纲卡：`WritingPlanTest.kt`（`oldDataWithoutStatusIsDerivedFromWords` :33、`cardsAreSavedDeletedWithTheChapterAndCarriedByBackups` :92）、`AiDraftedCardTest.kt`（:55）、`ChapterChangeFieldsTest.kt`（:56、:82）、`BeatsTest.kt`（:102）、`ChapterMoveTest.kt`、`DataLayerFixesTest.kt`、`WritingOutlineTest.kt`。
- 设定包：`WritingPackTest.kt`（`damagedManifestIsRejectedInsteadOfReclassifyingDocuments` :198、`oldSettingsAreMigratedIntoDocuments` :258（BibleEntry 迁移）、`packTravelsWithTheBackup` :327）、`ProjectPackImportTest.kt`、`WritingPackUseTest.kt`。
- 账本：`StoryLedgerTest.kt`（`legacyEntriesMayOmitOptionalFieldsAndUseExactNumericStrings` :196、`damagedLedgerIsKeptAndReadAsEmpty` :233、`backupCarriesTheLedger` :244、`damagedBackupLedgerNeverReplacesExistingLedger` :255、`restoringABackupKeepsTheLocalLedgerInHistory` :313、`aMisbeliefIsKeptAsAStanceAndOldPrefixedEntriesStillRead` :359、:414）、`LedgerCommitTest.kt`（:113、:155）、`ForeshadowLifeTest.kt`（:115）、`HoldingsTest.kt`（:127）、`LedgerBriefTest.kt`、`FinalCascadeTest.kt`、`ForeshadowSeedTest.kt`。
- 整理暂存：`SyncPendingTest.kt`（:45–:190）、`WritingSyncTest.kt`（`formattingChangesInvalidatePendingSnapshotButKeepLegacySyncedHash` :533、`aMisbeliefWrittenByTheOldVersionIsNotProposedAgain` :1166）。
- assist 字段：`WorkAssistFinishTest.kt`（:27、:48）、`WorkAssistTemperatureTest.kt`（:19、:57、:80、:100）、`AiClicheTest.kt`（`fieldsSurviveJsonBackupAndOldDataDefaults` :99）、`StyleSamplesTest.kt`（`theDefaultLimitGrewAndOldDefaultsFollowIt` :229）、`TextFormatTest.kt`（`settingsGoWithTheBackup` :313）、`WritingRound2Test.kt`（`oldSuggestKindsWithCanonStillRead` :102、`oldConsistencyRecordsStillRead` :118、`issueMarksAndDeclinedEditsAreStored` :128）。
- 学习/交接/前情：`EditLearningTest.kt`（:169、:300、:336）、`ChapterHandoffTest.kt`（:76、:111）、`StoryDigestTest.kt`（:250）、`WritingBriefTest.kt`（`summariesAndDraftsAreStored` :242）。
- 范本：`WritingReferencesTest.kt`（`legacyBackupWithoutReferencesPreservesExistingLocalReferencesAndAnalyses` :263、`orphanAnalysesFromOlderVersionsAreSkippedInBackupAndRestore` :407 等）、`WritingReferenceImportTest.kt`。
- 旧任务编译对照：`LegacyChapterTask.kt`、`ChapterWritingTaskTest.kt`、`ChapterTaskMemoryTest.kt`。

上层：`BackupRulesTest.kt`（系统备份排除项）、`AppViewModelTest.kt`、`WritingModelSafetyTest.kt`（写 `.card.json`）、`ProjectDraftFlowTest.kt`（`.draft.revision.json`）、`ReferenceWriterTest.kt`（`.draft.reference.json`）、`ChapterFinishFlowTest.kt`、`EditLearningFlowTest.kt`、`HandoffFlowTest.kt`、`DigestFlowTest.kt`；`ai/WriteSyncPromptsTest.kt`、`ai/WritePromptsTest.kt`（BibleEntry）。UI：`ui/LedgerUiTest.kt`、`ui/LedgerRoutesUiTest.kt`、`ui/WritingSyncUiTest.kt`、`ui/WritingWorkOverviewUiTest.kt` 等会经 `WorkStore` 造数据。

---

## 10. 迁移时不合槽 / 有风险的点（汇总）

1. **账本按章号、v2 按章**：`from/until/payoff/closed/lastAdvanced` 都是“设定章号”（考虑 `card.plan`），只有 `volume` 的条目定不到章；迁移需按当前目录 + 细纲章号反查，原值建议一并保留。
2. **EVENT（发生的事）** 在 v2 状态四类（现状、知情、伏笔、时间线）里没位置。
3. **`secret` 语义变化**：现在照发给 AI；v2 是隐藏。
4. **细纲卡 9 项 + 最多 30 拍 → 2–6 行要点**放不下；`beatsDone`、`aiOutline/aiBeats`、伏笔动作的 ADVANCE/DEFER 在 v2 未定义。
5. **细纲卡要先物化**：`auto != 0` 或无卡文件的章，实际细纲来自 VOLUME 文档的运行时提取（`plannedCard`）。
6. **伏笔动作 `ledgerId` 为空**的条目：变新伏笔还是留文字，需决定。
7. **项目包文档**（INSTRUCTION 里的“提示词”、VOLUME、合订本）：v2 不再生效，只能当只读附件。
8. **技法参考**归设定还是写法，设计文档与语义冲突。
9. **文风范例**是自动摘录，v2 样章是作者自写。
10. **待收块、来源标记**现无持久数据；来源标记只能从 `learn.json.originals` 推断，且被上限裁过。
11. **交接卡 `origin=AUTHOR`** 是作者手写内容，不能当缓存丢。
12. **备份缺口**：只有 `change/moves/AI 标记` 的卡不进备份（`Writing.kt:2159`）。
13. 不碰 `Work.updatedAt` 的文件（`learn.json`、`handoffs.json`、`digests.json`、`sync-pending.json`、`ailog.json`、`style-samples.json`）改了不会让备份“更新”；v2 新文件要决定是否碰时间（恢复新旧判断全靠它和卡/设定文档自己的 `updatedAt`）。
14. 版本字段不统一：`ledger.json`/`ledger-commits.json`/`sync-pending.json`/`learn.json`/草稿 sidecar 有，`work.json`/`assist.json`/`card.json`/`index.json`/`changes.json`/`handoffs.json`/`digests.json` 没有；外层 `writing.json` 的 `format:1` 恢复时不检查。v2 建议每个新文件带 `format`，并在作品目录放一个迁移标记（如 `v2.json{format,migratedAt,from}`），旧文件改名留一份（设计文档八“旧文件改名留一版”）。
15. ID 正则：`WorkStore.ID = [A-Za-z0-9-]{1,64}`，`EditLearning.ID` 多允许 `_`；v2 新 id 用 UUID 即可两边都过。
