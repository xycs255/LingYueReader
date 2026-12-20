# AI 长篇写作产品与开源项目调研（面向手机端网文作者）

> 调研日期：2026-12。方法：WebSearch/WebFetch。多数中文测评属于自媒体或推广文，厂商宣传数字（如“人设遗忘率 11.5%”）都没有经过独立验证。B 站专栏被验证码拦截，小红书、知乎原帖基本抓不到，所以中文作者的声音主要来自媒体报道和 CSDN、人人都是产品经理等转载文章。GitHub API 在本会话不可用，开源项目的许可证是从仓库网页读到的。GPL/AGPL 项目只借鉴思路，不复制代码和提示词。

---

## 一、逐个产品

### 1. Sudowrite（Story Bible / Draft / Write·Describe·Rewrite / Canvas）
- **核心循环**：① 用 Braindump 倒入零散想法，自动整理成 Story Bible（梗概、人物、世界观、文风、大纲）；② 从大纲生成每章的 Scenes（2025-06 起默认用 Scenes，旧的 Beats 被自动迁移）；③ Draft 按 Scene 生成整章正文；④ 选中文字后弹出 Rewrite、Describe、Expand、Quick Edit 等菜单做局部改写；⑤ 写完一章跑一致性检查。
- **记忆机制**：Story Bible 加上 **Saliency Engine**，后者按任务自动判断哪些设定相关。每个条目、每个特质都能设成“自动 / 从不”可见，可以对 AI 隐藏信息，比如反派身份。**Chapter Continuity**（2025-05）需要手动把章节串成链，写作时最多带入前 25 章或 2 万词作为上下文。Series Folder 让多本书共用一份 Bible。
- **修改机制**：选区工具菜单，外加 1000 多个社区插件。
- **特色**：自研小说模型 Muse；“Story Engine”这个名字已降为 legacy 术语，并入 Brainstorm、Story Bible、Draft 三个工具。2026-01 又做了一次 Story Bible 简化，主要是把字段帮助和生成按钮改成需要时才显示。
- **用户抱怨**：官方反馈板上有长帖，列了这些问题：忘记前文、无视明确指令（例如“两人互不认识”，AI 仍让他们互相认出来）、擅自解开作者要保留的悬念、改了又犯、聊天满了上下文清零，“改 AI 的时间比写作还多”。还有人说导入设定后特质重复，需要合并功能。评测普遍认为“输出需要大量重写”“情节被强推”，按额度计费也让人焦虑。
- 来源：https://feedback.sudowrite.com/p/ai-consistency-and-workflow-limitations-overview ，https://feedback.sudowrite.com/changelog/better-narrative-consistency-with-chapter-continuity ，https://feedback.sudowrite.com/en/changelog/new-projects-use-scenes-by-default ，https://docs.sudowrite.com/using-sudowrite/1ow1qkGqof9rtcyGnrWUBS/visibility-settings/4KL8gFeLZP6ep8keUhKVGp ，https://sudowrite.com/llms.txt ，https://kindlepreneur.com/sudowrite-review

### 2. Novelcrafter（Codex / Scene Beats / Chat）
- **核心循环**：① 在 Plan 视图搭大纲，写章和场景的摘要；② 在 Write 视图输入“/”插入 Scene Beat，一个 beat 只写一个瞬间；③ AI 汇总被提到的 Codex 条目、本场景大纲和前文摘要，生成几百字；④ 作者采纳或改写，再写下一个 beat；⑤ 写完回填场景摘要。
- **记忆机制**：Codex 是一个 wiki，条目有别名，正文里出现名字或别名就自动高亮并注入上下文。收集顺序是：被提及的条目 → 手动挂到场景上的条目 → POV 角色 → 全局条目 → 关联子条目，没有描述的条目会被剔除。每个条目可设四档：始终、检测到才带、检测到也不带、从不。**Progressions** 是带时间点的增补：某个设定从第 N 场起才生效，可以选“替换”或“追加”。人设随剧情变化（等级、关系、伤势）就靠这个机制建模。
- **修改机制**：所有内置提示词都能克隆和修改，Prompt Preview 能看到实际发给模型的全文。可以接自己的 API key 或本地模型。
- **用户评价**：结构化能力最强，适合长篇和系列；缺点是复杂、上手难，大纲和人设没有一键生成。
- 来源：https://www.novelcrafter.com/help/faq/ai-and-prompting/codex-context-in-prompting ，https://www.novelcrafter.com/help/docs/codex/progressions-codex-details ，https://kindlepreneur.com/novelcrafter-review/ ，https://www.novelcrafter.com/courses/ultimate-beginners-guide/improving-ai-output-for-scene-beats

### 3. NovelAI（Memory / Author's Note / Lorebook）
- **核心循环**：续写一段 → 作者编辑或重新生成 → 再续写。本质上是“共写文本框”。
- **记忆机制**：Memory 是常驻在上下文最前面的文本；Author's Note 插在接近末尾的位置，影响力最强；Lorebook 按关键词触发注入，支持“且”条件。所有内容共用 8K token 的预算，超出时先砍正文。Context Viewer 能看到最终拼好的上下文。
- **用户抱怨**：8K 上下文太小，“三页前谁说的话都会搞混”；容易复读，复读的句式会自我强化，只能手动删掉再调惩罚参数。新手指南把 Author's Note 称为“弊大于利的遗留功能”。
- 来源：https://docs.novelai.net/en/text/lorebook ，https://tapwavezodiac.github.io/novelaiUKB/Context.html ，https://rentry.co/NovelAI-Quick-Start ，https://redlib.belloworld.it/r/NovelAi/comments/1fp1cbw/8k_context_is_disappointingly_restrictive/lox6apf/

### 4. Raptor Write / Plot Factory / Squibler / Laika（次要）
- **Raptor Write**：Future Fiction Academy 出品的免费网页工具，自带 API key（OpenRouter 等），提示词可定制。只有浏览器版，深度不如 Novelcrafter。https://www.g2.com/products/raptorwrite/reviews ，https://www.geeky-gadgets.com/free-ai-writing-tool-raptor-write/
- **Plot Factory**：以规划和组织为主（世界观、时间线、beats 模式），AI 生成很弱，平板上打字模式有 bug。https://blog.lulu.com/plot-factory-review/
- **Squibler**：主打一键出整本草稿。投诉集中在计费和退订困难、数据丢失、额度消耗快、长项目卡顿、文笔“非常平庸”，而且“只到草稿为止”。https://selfpublishing.com/squibler-review/
- **Laika**：卖点是用作者自己的旧作训练文风。评测认为如果没有大量旧作可喂，它就是个普通 AI。https://aiindigo.com/blog/honesty-in-automation-a-2026-review-of-laika

### 5. 彩云小梦 / Dreamily
- **核心循环**：作者写开头 → AI 一次给出多个续写候选 → 作者挑一个、改写或换风格（脑洞、细节、言情、玄幻等）→ 继续。另有“平行世界”分支。
- **记忆机制**：可以编写世界观、人设和人物关系，作为续写约束。只支持 10 万字以内的作品，长篇能力有限。
- **问题**：早期文风粗糙，经过两次“调教”；内容审核会暂停续写；适合脑洞和短篇，不适合长连载。
- 来源：https://zh.moegirl.org.cn/%E5%BD%A9%E4%BA%91%E5%B0%8F%E6%A2%A6 ，https://apps.apple.com/cn/app/id1564619616

### 6. 笔灵 AI 小说 / 蛙蛙写作 / 豆包（国内工作台）
- **笔灵**：定位网文工作台，填设定可逐章生成或续写。大纲助手“模拟编辑审稿视角”，标出亮点和冲突。测评说它“网文套路感足，缺惊喜，适合出草稿”。https://www.sohu.com/a/962813677_414124
- **蛙蛙写作**：自研垂类模型，做“总纲→章纲”分层，多端同步，有投稿变现闭环。宣称“人设遗忘率 11.5%”，未经验证。https://www.csdn.net/article/2026-06-15/162011925
- **豆包**（通用模型的用法）：有作者分享为每章列“章节任务卡”（标题、核心情节、伏笔衔接）再逐章填充。横评认为它长篇一致性一般，更适合发散灵感。https://www.toutiao.com/zixun/7544899843324512306/
- **同类工作台的共同功能清单**：一句话立项后生成世界观、体系、人设；一纲拆 3–5 章；批量生成和局部重写；伏笔埋设、推进、回收的状态追踪；对已写章节做 OOC 和节奏分析；按作品配置文风。https://gitcode.csdn.net/6a0d5d2110ee7a33f273e271.html

### 7. 平台方：起点作家助手（妙笔）/ 番茄作家助手
- **妙笔**：设定、角色、卡文、描写、取名五类“灵感”，角色生成器会产出称号、阵营、功法、轶事。内测作者评价“烂得不行”“乍看华丽、细看注水”“生硬要大改”；编辑说 AI 稿“措辞对但逻辑有问题，像别的网文”。https://www.jiemian.com/article/10533628.html
- **番茄**：提供改写、扩写、续写、梗概和大纲灵感、卡点续写。2024-07 因 AI 训练协议引发作者停更抗议。https://www.woshipm.com/ai/6277725.html
- **2026 年的关键约束**：起点全面禁止 AI 文，编辑说“不要依赖 AI 生成正文，包括润色”，查实后撤榜、屏蔽、下架；番茄 2026-06 一个月处理约 15 万本 AI 文或低质文。手写作者因为爱用省略号、“不是……而是”句式被误判，只能直播码字自证。https://news.pedaily.cn/202607/566952.shtml ，https://www.36kr.com/p/3915063450801288 ，https://tech.ifeng.com/c/8v4HRRkzcNh
  - **对产品的含义**：工具必须保持“作者主导”，AI 的产出要能被作者真正改成自己的东西；不能鼓励整章直出直发。

### 8. ChatGPT / Claude Projects（作者自建流程）
- **常见做法**：项目指令里放故事总览、人物档案（含说话方式、当前状态）、世界规则、时间线和 Do/Avoid 文风清单；每章写完存一份约 150 字的摘要；写新章前检查上一章结尾和未收的线。
- **有作者明确规定 Claude“永远不写正文”**，只负责查一致性：时间线、人物口吻、掉线的伏笔。原因是扩写“技术上合格但没有我的声音”，1500 字里只留几个点子。
- **痛点**：每次开新对话都要重新灌背景，设定用完就散。
- 来源：https://yourcreativeedge.substack.com/p/using-claude-for-long-form-fiction ，https://claudecodehq.com/playbooks/book-bible

### 9. 开源项目（只取思路）
| 项目 | 许可证 | 核心思路 |
|---|---|---|
| YILING0013/AI_NovelGenerator（约 6.7k★） | **AGPL-3.0** | 设定 → 分卷和章节蓝图 → 按蓝图生成草稿 → 审阅后“定稿”入库。早期版本在定稿时会更新全局摘要、角色状态和向量库，并做一致性审校（据旧版 README 的记忆，需复核）。新版有“章节记录”，可按故事位置查看人物、关系、物品、规则的变化。 |
| aiwaves-cn/RecurrentGPT（论文 arXiv:2305.13304） | **GPL-3.0** | 用自然语言模拟 RNN：每步输出“本段正文 + 下一段计划”。短期记忆是每步重写的近况摘要，长期记忆是段落摘要的语义检索。人在环中：从多个计划里选一个、改写或自己写。 |
| MaoXiaoYuZ/Long-Novel-GPT（约 1.3k★） | 页面未标明 | 大纲 → 章节 → 正文三级展开；剧情摘要与正文双向同步；可导入旧书拆解后续写或改写；显示 API 花费。 |
| EthanYoQ/AI-Novel-Writer（Pagekin） | **GPL-3.0** | 设定 → 架构 → 蓝图 → 正文；人物状态按章追踪，时间线可回退；伏笔“到期提醒”；每章只喂蓝图、相关人物、前文摘要、上一章、到期伏笔和检索片段，不喂全书；修改稿按段落 diff，作者批准才覆盖。 |
| raestrada/storycraftr | MIT | CLI 版：世界观 → 大纲 → 章节。 |
| awesome-story-skills 汇总的一批中文项目 | 各异 | ai-novel-studio：模型只能提“状态补丁”，由引擎校验后写入，比如不允许给已出场角色改名。InkAI：章节契约列出伏笔 ID，程序逐章核对。jarvis-write：改大纲后标出受影响的已写章节为“失同步”。sepia：三轮专改 AI 小说通病（因果过于整齐、过早揭底、直白点题）。dsh-novel-forge：代码层面卡住“大纲未批准不许写正文”，并对神秘角色隐藏完整档案。lengdu、book-genesis：用“盲读者”代理复审。fiction-forge 的经验是：自动扫描擅长防止复发，发现新问题还得靠通读。 |
- 来源：https://github.com/YILING0013/AI_NovelGenerator ，https://github.com/aiwaves-cn/RecurrentGPT ，https://github.com/MaoXiaoYuZ/Long-Novel-GPT ，https://raw.githubusercontent.com/ethanyoq/ai-novel-writer/master/README_en.md ，https://raw.githubusercontent.com/UnderleveledBuilder/awesome-story-skills/main/METHODS.en.md

---

## 二、跨产品规律

**几乎所有产品都收敛到的做法**
1. **分层规划**：总纲 → 卷/章纲 → 场景或节拍 → 正文。Sudowrite、Novelcrafter、Long-Novel-GPT、Pagekin、笔灵、蛙蛙都是这个结构。区别只在最小生成单位：Novelcrafter 是一个 beat（几百字），Sudowrite 是 scene 或整章。
2. **结构化设定库加按需注入**：Codex、Story Bible、Lorebook 都是这样做的，没人再把全书塞进上下文。触发方式有三种：关键词/别名匹配、手动挂到场景、全局常驻。
3. **滚动摘要**：每章或每场写完留摘要，后面的生成读摘要而不读全文。
4. **可见性控制**：对 AI 隐藏信息，比如反派身份、尚未揭晓的真相。用来防止 AI 提前揭底，Sudowrite、dsh-novel-forge 都有。
5. **选区局部改写菜单**：扩写、描写、改写、精简。
6. **上下文透明**：NovelAI 的 Context Viewer、Novelcrafter 的 Prompt Preview，进阶用户很看重。

**失败或被放弃的做法**
- **整本一键生成**（Squibler、gpt-author 一类）：被吐槽平庸，在国内平台上还直接违规。
- **关键词触发的纯 Lorebook 方式**：上下文一小就崩，人物状态无法随剧情演进，后来才有了 Progressions 这种带时间点的状态。
- **Sudowrite 的 Beats** 被 Scenes 取代，Story Engine 名称被弃用，说明多套平行的规划概念会把用户搞糊涂，最后都合并成一条主线。
- **“聊天式”续写**：对话一满就失忆，设定散落在聊天记录里无法沉淀。
- **Author's Note 一类“强干预文本框”**：容易用过头，效果不可预测。
- **平台自研模型（妙笔）**：作者觉得质量差，而且侵入了他们认为最有乐趣的创作环节（设定、取名）。

**网文作者的特殊诉求**
- **日更速度**：6000 字以上的日更是常态，需要“从细纲到可改的初稿”这一步足够快，碎片时间里用手机也能推进。
- **大纲 → 细纲 → 正文**：作者习惯先写细纲，一章 3–6 个情节点，再落成正文；“一纲拆多章”是刚需。
- **去 AI 味**：平台审核和读者鉴 AI 都很严。要避开的典型痕迹有：“不是……而是”句式、总结式点题、因果过于整齐、过早揭底、注水描写、四字成语堆砌。网文还要求节奏和爽点，AI 默认的“传统小说腔”不对路。
- **人设不崩**：人物的境界、物品、关系、知情范围随章变化，需要按章节号建模，而不是一张静态卡片。
- **伏笔回收**：要有伏笔台账（埋设章 → 推进 → 计划回收章），到期提醒，还要防止 AI 提前回收。

---

## 三、10 条设计建议（按对手机端单人网文作者的价值排序）

1. **“细纲卡 → 分段起草 → 当场改”作为唯一主循环**。每章是一张细纲卡，3–6 个情节点，每点一句话。AI 一次只起草一个情节点（800–1500 字），作者改完再推进下一个。理由：Novelcrafter 的经验是“一个 beat 一个瞬间”，节奏才不赶；手机屏幕也适合小块审阅；作者对每一段都有实质修改，也符合平台“作者主导”的要求。
2. **按章节号演进的人物/设定状态（Progressions + 状态补丁）**。人物卡分两层：核心层只读（性格底色、说话方式），状态层随章变化（境界、伤势、持有物、关系、**知道什么**）。每章定稿后，AI 提出“状态变更建议”列表，作者逐条勾选确认才写入，参考 ai-novel-studio 和 Story-Editor 的做法。这是解决“人设崩”和“角色知道不该知道的事”最直接的手段。
3. **伏笔台账加到期提醒加禁止提前揭底**。每条伏笔记录埋设章、计划回收章和状态。生成时只注入“本章到期”和“本章可推进”的伏笔，未到期的真相对 AI 隐藏，参考 Sudowrite 可见性设置和 dsh-novel-forge。写到计划回收章时主动提醒作者。
4. **按需注入的上下文组装，并且可预览**。只喂这些：本章细纲卡、出场人物当前状态、相关设定（别名匹配加手动挂载）、前 N 章摘要、上一章结尾原文、到期伏笔。提供“本次 AI 看到了什么”的折叠视图，类似 Prompt Preview 和 Context Viewer，方便作者排查 AI 为什么写错。
5. **定稿即沉淀**。点“本章完成”时自动生成三样东西：约 150 字的章节摘要、状态变更建议、新出现的专名和伏笔候选，作者一屏确认即可。这样记忆维护变成顺手的事，不需要作者单独花时间。
6. **去 AI 味作为独立的“体检”而不是“润色”**。本地规则扫描高频 AI 句式（“不是……而是”、总结点题、排比套话、成语堆砌、过度心理旁白），在原文上高亮标记，由作者自己改或逐条采纳建议。不提供“一键润色全章”。思路参考 sepia 的三类通病和 CHI 2025 论文对 AI 文风缺陷的分类（arXiv:2409.14509）。这样既能降低被鉴 AI 的风险，又不触碰起点“不许 AI 润色”的红线。
7. **一纲拆多章、细纲候选多选一**。由卷纲或章纲生成 2–3 套细纲方案，作者挑选、拼合、改写。借鉴 RecurrentGPT 的“给计划候选、由人选”和彩云小梦的多候选。创意决策始终在作者手里，AI 负责提供可选项。
8. **改动后的影响标记**。作者修改前面的设定或细纲时，标出可能受影响的已写章节和后续细纲（“失同步”标记，参考 jarvis-write），不自动改正文。修改稿一律按段落 diff 展示，作者批准才覆盖（参考 Pagekin）。
9. **“读者视角”章末快检**。写完一章，可选跑一次轻量检查：人物 OOC、和前文矛盾、本章爽点和钩子是否成立、节奏是否注水。结论必须引用原文作为证据（参考 ainovel-cli 的 Editor）。只给意见，不改文。
10. **文风锚点与作者样文**。让作者提供 2–3 段自己的满意章节作为风格样本，同时维护一份 Do/Avoid 清单（参考 Laika、Sudowrite Style 和 Claude Projects 的用法）。手机端可以一键把某段“设为样文”。另外显示今日字数和 token 花费（参考 Long-Novel-GPT），服务日更节奏和成本感知。

**明确不建议做的**：整章或整本一键直出；聊天式主界面（失忆、设定无法沉淀）；同时存在多套平行的规划概念（Sudowrite 合并 Beats 和 Story Engine 就是前车之鉴）；强干预的“作者注”自由文本框；未经作者确认就自动改写记忆库。
