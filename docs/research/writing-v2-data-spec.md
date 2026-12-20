# 写作模式 v2 · 数据层方案（PR 2）

依据：`docs/writing-v2.md`、`docs/research/writing-v2-data-map.md`（现状地图）。

## 总原则：就地演进，不另起一套存储

现有存储零件是好的（原子写、保存日志、账本乐观并发和按章撤、恢复交换日志）。推倒重来的是**交互和概念**，不是磁盘格式。所以 v2 数据层：

- 四个名词各自落在**已有文件**上，加字段，不搬家。旧字段一律保留、照读照写（备份也照带），所以“迁移”不删任何东西，降级回旧版也读得到。
- 只有两样是新文件：**待收块**、**来源标记**（现在磁盘上根本没有）。
- 需要换算的（账本章号 → 章 id、细纲卡 → 要点）**只加不改**：新字段写在旧字段旁边，旧值原样留着。

| v2 名词 | 落在哪 | 新增 |
| --- | --- | --- |
| 设定 | `pack/index.json` + `pack/*.md`（13 类文档） | `PackDoc.hideUntil`（章 id，可空）；类 → 分组函数（设定 / 写法 / 状态来源 / 附件），只影响显示与上下文组装 |
| 状态 | `ledger.json`（唯一事实源，已有按章撤 `ledger-commits.json`） | 条目加 `fromId/untilId/payoffId/closedId`（章 id）；章号字段保留；EVENT 显示在“时间线”下 |
| 章纲 | `<ch>.card.json` | `points: [{id, text, done}]`（要点）；`points` 缺省 = 从旧卡推导（见下），作者一改就落盘 |
| 写法 | `assist.json`（口味、黑名单、学到的）+ STYLE/RULES/TECHNIQUE 文档 | `assist.samples: [{id, text, from?}]`（作者样章，1–3 段） |
| 待收块 | **新** `<ch>.blocks.json` | 见下 |
| 来源标记 | **新** `<ch>.marks.json` | 见下 |

## 1. 要点（章纲）

`ChapterCard.points: List<Point>`，`Point{id: String(UUID), text: String, done: Boolean}`，最多 12 条（UI 建议 2–6）。

`points == null`（旧卡/无卡）时由 `ChapterPoints.derive(card, planned)` 推导，**不写盘**：
1. 先物化细纲：`auto != 0` 或无卡文件 → 用 `plannedCard()`（卷纲细纲运行时提取）的结果。
2. 有 `beats` → 每拍一条（`beatsDone` 里的标 done）。
3. 否则：`facts`、`change`、`hook` 各成一条（非空才要）；`boundary/pov/countdown/threads` 不进要点（它们仍在卡里，上下文组装照用）。
4. 结果超过 12 条不截断数据，只在 UI 提示精简。

作者在写作台改要点、收尾预填下一章要点时才写 `points`。`moves`（伏笔动作）不动，章纲页照用。

## 2. 设定隐藏

`PackDoc.hideUntil: String?`（章 id）。上下文组装时：当前章在目录中的序号 < `hideUntil` 章序号 → 该文档不发。章被删 → 视为不隐藏并在设定页标提醒。旧文档无此字段 = 不隐藏。

分组 `PackKind.group`：
- 设定：OUTLINE、INVARIANT、CANON、CHARACTER、VOICE、REFERENCE（标题为“故事账本（导出）”的除外）
- 写法：STYLE、RULES、TECHNIQUE
- 状态来源（导入过一次后只读展示）：AWARENESS、FORESHADOW
- 附件（只读，不发 AI）：INSTRUCTION、VOLUME、账本导出

INSTRUCTION、VOLUME 的“不发 AI”是行为变化，放在 PR 3（上下文组装）做；本 PR 只加分组函数和测试。

## 3. 状态的章 id

`LedgerEntry` 加 `fromId, untilId, payoffId, closedId: String?`。`StoryLedger.FORMAT` 升到 2；解析器接受 format 1（无这些字段）和 2。写盘写 format 2。

一次性补齐 `LedgerIds.fill(entries, chapters, cards)`：用 `chapterNo()`/`planNumber()` 把章号映到当前目录的章 id；映不上（只有 `volume`、章号超出目录）就留空，原章号不动。启动打开作品时若有条目缺 id 且能补，就补一次（走 `applyLedger`，记一版账本历史，label“补章 id”）。

`secret` 语义变化（v2：未到揭晓章不发 AI）放 PR 3。

## 4. 待收块 `<ch>.blocks.json`

```json
{"format":1,"blocks":[{"id":"uuid","pointId":"uuid|null","ask":"一句要求|null",
  "anchor":{"before":"前 40 字","after":"后 40 字","offset":1234},
  "text":"AI 写的字","state":"writing|ready|failed","at":1734...}]}
```

- 不放进正文，正文里没有占位符：块挂在锚点上，正文怎么改都能用 `QuoteMatch` 按 before/after 重新定位；都找不到时落在章末并标“位置丢了”。
- 写中断（进程死）：`state=writing` 的块下次打开显示为 ready（已写出的字都在），可重写。
- 收下：正文在锚点处插入块的字（走 `saveText`，存历史），删块，写来源标记，一个保存日志事务（组件类型新增 `blocks`、`marks`）。
- 进备份（键 `blocks`）。

## 5. 来源标记 `<ch>.marks.json`

```json
{"format":1,"textHash":"sha256","spans":[{"start":0,"end":420,"origin":"ai|edited","at":1734...}],"inferred":false}
```

- 正文每次保存时按编辑差异平移/切分区间（纯函数 `Marks.rebase(old, new, spans)`，前后缀对齐 + 中间改动区标 edited），`textHash` 对上才算有效；对不上（外部改过）→ 用 `QuoteMatch` 重定位每段，失败的丢。
- “你改过 x%” = 1 − ai 原样字数 / (ai + edited 字数)。
- 迁移：没有 marks 文件的章，用 `learn.json.originals` 推断（`EditLearning.compare` 段对齐），`inferred=true`，UI 注“推断”。
- 进备份（键 `marks`）。

## 6. 写法样章

`WorkAssist.samples: List<Sample>`，`Sample{id, text, from: chapterId?}`，最多 3 段、每段 ≤1500 字。空的时候写法页显示“从你写的章里挑一段”，候选来自现在的 `StyleSamples.pick`（作者确认才存）。

## 7. 备份

- `writing.json` 仍写 `format:1`（恢复从不检查），新增键 `blocks`、`marks`；`cards`/`pack`/`ledger`/`assist` 里的新字段随对象走。旧版 App 恢复新包会忽略新键，不报错。
- 修备份缺口：只有 `change/moves/aiOutline/aiBeats/summaryStale/points` 的卡也进备份（`Writing.kt:2159` 的过滤）。

## 8. 不做（留给后面的 PR）

UI（写作台、收尾、章纲页、开书）、上下文组装与 secret/附件语义、码字计入 AI 字数、删旧代码。本 PR 只有数据层和测试，界面不变，用户看不出变化。

## 测试

每个新字段：旧文件（无字段）照读、写后再读相等、进备份再恢复相等、坏字段整份隔离而不是静默丢；`ChapterPoints.derive` 覆盖 beats / 六项 / plannedCard / 空卡；`LedgerIds.fill` 覆盖细纲章号 `plan`、挪章 `numberPins`、只有卷号、超出目录；`Marks.rebase` 性质测试（随机编辑序列下区间不越界、不重叠、总长守恒）；待收块锚点在正文前插、后插、删掉锚点附近文字时的定位。

## 实现说明（PR 2 落地时和上面不同、或补充的地方）

- **来源标记的类名**：`data` 包里已有书签用的 `Marks`，所以来源标记的计算放在 `SourceMarks`（`SourceMarks.rebase/insert/sync/infer`），数据类是 `ChapterMarks`、`MarkSpan`。
- **来源标记每段多存一份字**（`spans[].text`）：指纹对不上时要“按每段的字重新定位”，只存位置做不到。`rebase` 也不只是前后缀对齐：中间改动区再按字比一遍（`TextDiff`），两次保存之间改了好几处时分成几块，免得把中间没动的 AI 段也标成“改过的”；比不出来（改动太多）才退回整块。
- **正文每次保存**（`saveText`）：这一章有来源标记文件时，标记按改动平移，和正文同一次保存（写作保存日志的附带文件）。没有标记文件的章读的时候按 `learn.json.originals` 推断，不写盘。
- **写作保存日志的附带文件**：日志里多一个 `parts`（`blocks`、`marks`，各记新旧指纹，旧内容暂存在 `.draft-save-previous/part-<类>`）。附带文件先写，正文最后写：正文写好了就是整次保存成了（照常补作品信息、码字统计），正文还是原样就把附带文件换回去、当没发生。
- **备份里的账本章 id 另放**：旧版 App 读账本条目只认它知道的字段，多一项整份拒绝（连带整份备份恢复失败）。所以备份的 `ledger`、`ledgerCommits` 照旧只写章号那一份，章 id 放在新键 `ledgerIds`（和条目一一对应的数组）、`ledgerCommitIds`（和整理记录、倒回改动一一对应）；新版恢复时拼回去，旧版忽略这两个键。磁盘上的 `ledger.json` 按上面写格式 2（旧版 App 读不出，会另存一份、当空账本，不覆盖）。
- **补章 id 顺带更新整理记录**：整理记录里“整理后那一刻的样子”是撤回时的比对基准；补了章 id 的条目，记录里的样子跟着换，不然补完以后哪一章的整理都撤不回。
- **待收块的“写中断”**：`blocks()` 读出来时，还标着 `writing`、开始时间早于这个进程启动的块按 `ready` 显示（只改显示，不写盘）。
- **待收块、来源标记进备份**：每章一项，没有文件的分别放 `[]`、`null`（恢复时把那台手机上的也清掉）；读不出的那一章不放（恢复时保留本机的），报告出来。待收块写盘会改作品时间（它是要进备份的内容），来源标记跟着正文走。
- **收下待收块现在不计码字数**（`count = false`，和别的采纳入口一样）；AI 写的字计入字数是后面的 PR。收下时照旧把这段 AI 原稿记进改稿学习。

## 第 5 步（体检、收尾）加的

- **`ChapterCard.checkSkips: List<String>`**：体检里点了“不改”的条目（键是“类|规则或状态条目 id|所在那一句”，整章的规则用“章#正文指纹”），最多 200 条、留最近的。空的不写这一项；旧版 App、旧卡片、旧备份没有这一项，读成空。随卡片进备份（只有这一项的卡也进），备份里这一项不是数组时整份不认（和别的卡片字段一样）。
- **“可能过时”不另存**：收尾“收好”时在 `WorkAssist.synced` 记下这一章正文的指纹（和“整理进设定包”是同一份），以后正文对不上，这一章记进账本的条目（`chapterId` 是这一章的，加上这一章整理记录改过、现在还在的）算可能过时（`StaleLedger`、`WorkStore.staleLedger`）。只是显示；再收尾一次换成新指纹、或按章撤回去掉指纹，就不算了。指纹、账本、整理记录本来就进备份，恢复后算出来的一样。

## 第 6 步（开书向导、章纲页）加的

- **磁盘格式不变**：开书向导、章纲页只用已有的字段。类型存进 `WorkAssist.flavor`（口味，原来就有、已经是空的才写），卖点存进 `Work.synopsis`（简介），设定四节存成普通设定包文档（总纲类、人物档案类两份、硬性设定类），章纲存进细纲卡的 `points`。
- **`WorkStore.addChapters(workId, volumeId, count)`**：在一卷末尾一次加几章（一次写作品信息），章名按全书章数往下编。开书“建好”、章纲页“接下来几章”建章用；出错时按章删回去（`deleteChapter`，账本按“撤回”处理）。
- **章纲的“可能过时”不另存**：按细纲卡的 `updatedAt`（要点存下的时间）和设定组设定包文档的 `updatedAt`、前面各章的 `updatedAt` 加 `WorkAssist.synced` 的正文指纹现算（`OutlinePlan.rows`）。只是显示，什么都不写；这些本来就进备份，恢复后算出来的一样。
- **章纲页的状态点不另存**：未写 = 正文 0 字；已收尾 = `WorkAssist.synced` 里这一章的指纹和现在的正文对得上；其余在写。
- **状态编号**：组装时先按预算省，再给留下的条目编〔状1〕〔状2〕……；`ContextRecord.refs`、记进 ailog.json 的 `context.refs` 只有发出去的条目。以前省掉的条目也有编号、也记着，AI 引它会对到一条没发过去的状态。旧记录照读。
