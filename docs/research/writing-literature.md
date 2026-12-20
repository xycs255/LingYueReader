# AI 写作模式重设计：学术与实践证据综述

> 范围：人机共写小说、长篇一致性、修订与文风、网文连载、移动端、成本与延迟。检索时间 2026-12。证据强度标注：**强**＝多项对照实验或大样本一致结论；**中**＝单项对照实验、较大规模基准，或多项质性研究互相印证；**弱**＝小样本质性研究、预印本自报结果、行业报道。方括号数字对应文末参考文献。

---

## 一、一页结论（最影响决策的 14 条）

1. **职业作者愿意把"把想法写成文字"交给 AI，但要自己掌握规划。** 职业写作者愿意让出部分控制换取产出，前提是自己专注高层规划，由 AI 负责"转写"（translating）[5]。创作型写作者最想控制的是形式层面，也就是转写和审阅 [10]。这正好对应"AI 主笔，我来改"：意图由作者定，成文由 AI 出。
2. **AI 产出的"规划"最常被丢弃，"局部成文"最常被保留。** 30 名作者的实验中，留存率最高的 10 类指令有 9 类是转写型；留存率最低的 10 类里有 7 类是高层规划请求。一半的故事里，AI 初稿最终只留下不到 35% [4]。所以大纲应由作者主导，AI 只给备选，不应替作者生成。
3. **先看 AI 建议、再想自己的意图，会让作者变成"反应式写作者"。** 作者常在自己构思完成之前就看到建议，结果被 AI 定了方向，自己却觉察不到 [13]。带立场的 AI 甚至能改变作者的观点 [14]。产品上应让作者先写下本章意图（几行即可），再出稿。
4. **支架越强，产出越多，归属感越低。** 段落级建议显著提高质量和速度，句子级建议则没有，但段落级建议带来中等程度的归属感和满意度下降 [12]。连续生成会降低作者感、增加编辑量 [49]。作者对 AI 文本的影响越大，归属感越高 [9]。
5. **层级规划确实提升长篇连贯性。** Re3 用"计划→起草→修订"的流程，让情节连贯判定提高 14 个百分点 [15]。DOC 加入细纲和细纲控制后，连贯性再提高 22.5 个百分点、贴纲度提高 28.2 个百分点 [16]。Dramatron 用户评价中，情节梗概层的修改最少，被认为最有用 [2]。
6. **前后矛盾主要是"事实细节"和"时间线"错误，集中出现在故事中段。** 错误数量随长度近似线性增长，矛盾集中在全文 40–60% 处，而被违背的事实多出现在 15–30% 处 [22]。DeepSeek-V3.2 的错误数与长度相关性明显强于 Claude [22]。
7. **不能指望把前文全塞进上下文。** 整本小说的真伪判断题中，开源模型均不高于随机水平，GPT-4o 也只有 55.8%；需要全局推理的题目比单句检索差得多 [23]。长上下文中段的信息最容易被忽略 [24]。显式的结构化状态（人物、事件、未来要求）加检索，是目前最一致的补救办法 [20][25][26][27]。
8. **LLM 自动查"剧情漏洞"的能力很弱，文本越长越差。** 在长篇版本上多数模型接近随机水平；LLM 摘要和续写反而会引入更多漏洞 [21]。一致性检查只能作为"带证据的提示"，不能当作关口去拦截作者。
9. **"AI 味"有可归类的稳定特征，可以针对性处理。** 职业作者对 LLM 段落的修改集中在七类问题：生硬措辞（28%）、句式差（20%）、多余说明（18%）、陈词滥调（17%）、辞藻堆砌、缺少具体细节、时态不一致；先定位后改写的自动编辑有一定效果，但不如人工 [32]。某些套话在 LLM 中的频率是人类文本的 1000 倍以上，按模式抑制可减少约 90% [39]。
10. **作者改过之后，文风仍然偏向 AI。** 81 人的预注册实验显示，后期编辑让文本更接近作者本人，但在风格上仍比作者独立写作更接近 LLM，多样性也更低；作者自己却觉得"像我" [34]。仅凭少样本提示，很难模仿非正式文风 [35]。用作者全部作品微调，才在专家眼中反超人类 [36]。
11. **同质化是群体层面的真实风险。** 指令微调模型显著降低了不同作者之间的内容多样性，人写的部分则不受影响 [29]。AI 点子让个人作品得分更高，但作品之间更相似 [30]。AI 还会把写作风格拉向西方主流 [31]。以"原创"为激励的参与者照搬 AI 文本更少，群体多样性也更高 [47]。
12. **锚定在原文上、可逐条接受的修改，比聊天框好用。** 锚定在文本片段上的 AI 评论带来更有针对性的修订，作者的控制感和归属感也更强 [43]。修改直接写进文档、可核验的界面，比聊天界面更准确高效 [41]。原地并排对比多个变体，任务负荷显著下降（d=1.20）[42]。
13. **AI 批评有用，但常抓不住最大问题，而且偏向说好话。** 模型给出的反馈具体、大体准确，但常错过最主要的问题，也不会判断何时该批评 [45]。以读者画像为角度的反馈被作者认为有用，但往往冗长、不具体 [44]。
14. **强制审查关口会降低过度依赖，但用户最不喜欢。** 认知强制设计显著减少了对 AI 的过度依赖，用户却给这些设计打了最低分 [46]。现有的三道"闸门"属于这一类，应改为不阻塞的提示。

---

## 二、分主题证据

### 1. 职业作者与 AI 共写小说

**发现**
- **Wordcraft 工作坊**（13 名职业作者，8 周）[1]
  - 几乎所有人都遇到过 AI 保持不住文风和叙事声音的问题，默认声音"平淡、最无聊"。
  - 多视角叙事难以维持，类型理解狭窄，常落入套路。
  - 作者主要把 AI 当素材来源，自己做"策展人和编辑"。
  - 作者希望 AI 了解整个故事、能处理长文档，也希望 AI 有判断力，比如指出哪段最有意思。
  - 论文建议把 AI 用在"最耗时、最不享受"的环节。
- **Dramatron**（15 名影视和戏剧从业者）[2]
  - 层级生成（logline→人物→情节节拍→场景→对白）让作者"更早看清故事形状"，各层都能介入。
  - 不足：输出直白、缺少潜台词；各场景并行生成，导致前后不一致。
  - 超过一半的人没有归属感；以 logline 为起点是最常见的批评。
  - 作者希望修改人物表或 logline 后，下游内容随之更新。
- **Chakrabarty 等 2024**（30 名作者）[4]
  - AI 在转写和审阅上比在规划上更有用。
  - "获取反馈"功能受到所有人欢迎。
  - 主要抱怨：陈词滥调、只讲不演、缺少潜台词、结尾说教。
- **价值观与归属感** [5][7][8]
  - 业余作者重视归属感；职业作者愿意让出控制换效率 [5]。
  - 作者会按"真实性、手艺"等价值观决定何时用 AI [7]。
  - 作者的真实性焦虑来自创作过程本身，而不只是成品；读者分辨不出 AI 辅助作品，也不太在意 [8]。
  - 人们不认为 AI 生成的文字归自己，却也不愿公开署 AI；作者的影响越大，归属感越强 [9]。
- **写作阶段**：规划、转写、审阅、监控四个阶段各有对应的设计策略；创作型作者最想控制转写和审阅 [10]。另有一份综述用"任务、用户、技术、交互、生态"五个维度归纳了 115 篇论文 [11]。

**证据强度**：中。质性研究较多，彼此结论一致；可量化的只有 [4][12][9]。

**对本 App 的含义**
- "AI 主笔"站得住，但作者的意图必须先于 AI 草稿进入流程。
- 产品重心应放在"作者定意图 → AI 成文 → 作者高效改"这一条主线上。
- 大纲不必做成卡片墙，但"本章要点"必不可少。
- 作者修改上游设定后，下游内容要能重新生成。

### 2. 长篇生成与一致性

**发现**
- **层级规划**：Re3 和 DOC 证明"计划—细纲—受控生成—修订"有效 [15][16]。
- **自然语言记忆**：RecurrentGPT 用自然语言的短期和长期记忆替代循环结构，作者可以直接阅读、编辑这些记忆 [17]。
- **多智能体框架**：Agents' Room 拆分出规划和写作两类代理，并共享一个草稿区 [18]。StoryWriter 用"事件大纲→分章规划→按事件压缩历史"的流程 [19]。但独立比较发现，StoryWriter 的总分低于单提示基线，而且没有一个框架在所有粒度上都最好 [28]。所以"多代理越多越好"并无可靠证据。
- **动态大纲与记忆**：DOME 用动态层级大纲加时间知识图谱记忆，并带冲突分析 [20]。第三方摘要称，去掉记忆模块后冲突率从 0.56 升到 4.52（未经原文核实）。
- **显式状态追踪**：SCORE、NstAgent 和"Remember Me"都依赖显式状态，追踪人物、已发生事件、未来要求和关系，并都报告一致性显著提升 [25][26][27]。NstAgent 称在 1 万到 10 万词范围内一致性不随长度下降，但原文没有给出数值。
- **错误分布**：错误类型和位置见结论第 6 条 [22]。续写和扩写任务的错误密度低于从零生成，说明"给足前文加状态"比"凭空写"更稳 [22]。
- **长上下文的局限**：见结论第 7 条 [23][24]。
- **商业产品的做法**：Novelcrafter 的 Codex 会检测正文中出现的名字（含别名），自动把对应条目注入上下文；"进展"（progressions）则让设定条目按时间生效，只有写到对应章节之后才可见 [57]。Sudowrite 用"故事圣经→分章节拍/场景→成文"的流程，2025 年从 Beats 改为更直观的 Scenes [58]。这说明节拍对普通用户可能过于抽象。

**证据强度**
- 层级规划有效：中到强（多篇 ACL 和 ICLR 论文加人工评测）。
- 显式状态降低矛盾：中（方向一致，但多为作者自报，样本小）。
- LLM 自查漏洞不可靠：中到强 [21][22]。

**对本 App 的含义**
- 用一个"故事状态"取代 13 类设定包，结构为人物当前状态、未回收伏笔/悬念、时间线和关键事实、世界规则。
- 每章定稿后由 AI 抽取状态变化，以 diff 形式让作者一键确认。
- 生成时按本章细纲和出场人物检索相关状态条目，而不是塞进全部前文。
- 中段（全书 40–60% 处）的矛盾最多，检索时要优先召回"早期设定的地点、绝对时间、人物关系"。

### 3. 修订、反馈、同质化与作者文风

**发现**
- **修订界面**
  - 修改锚定在原文上、可逐条接受，比聊天框更好 [41][43]。
  - 原地对比多个变体，负荷更低 [42]。
  - InkSync 在 AI 新增事实时提醒作者，并支持事后审计 [41]。这对防止 AI 偷偷新增设定很有用。
- **AI 批评**：AI 批评有用但有偏 [44][45]，详见结论第 13 条。"获取反馈"是最受欢迎的模板 [4]。
- **AI 味**：七类问题见结论第 9 条 [32]。LLM 定位问题片段的精度为 0.46，专家之间的一致率为 0.57，差距不算大 [32]。Antislop 可在推理时用回溯抑制 8000 多种套话模式 [39]。另一项研究给出了"slop"的可解释维度 [40]。
- **文风保持**
  - 少样本模仿对正式文体尚可，对非正式文风困难，模型容易回到通用声音 [35]。
  - 微调作者全集后，MFA 级专家反而更偏好 AI 文本，检测器检出率只有 3% [36]。但作者需要有大量自有文本，还涉及版权与伦理。
  - CIPHER 从用户的历史修改中归纳文字化偏好，再检索注入提示，让后续修改量最低 [37]。
  - GhostWriter 在后台推断文风，并允许作者显式编辑文风描述 [38]。
- **同质化与过度依赖**
  - 同质化证据见结论第 11 条 [29][30][31]。
  - 作者改过之后，文风仍然偏向 AI [34]。
  - 用 LLM 写作的组归属感最低，也最难复述自己写了什么 [48]（样本小，结论需谨慎）。

**证据强度**
- 同质化：强（多项对照实验，包括 Science Advances 的大样本研究）。
- 锚定和差异化修改的界面优势：中。
- 从修改中学习偏好：中（模拟用户实验）。
- 后期编辑残留 AI 风格：中（单项预注册实验）。

**对本 App 的含义**
- 所有 AI 修改都以 diff 呈现，按段或句接受/拒绝，不提供"整章覆盖"。
- 局部重写可给 2–3 个变体，在原位横滑对比。
- 文风只放在一个地方：作者样章（3–5 段代表性原文）、自动从修改中学到的规则（可编辑、可删除），以及一份禁用套话清单。
- 每次作者修改 AI 稿后，后台对比差异，提炼出"作者偏好"候选，交作者确认。
- 发布前可选一次"去 AI 味"检查，只标出七类问题的片段，不自动改写。
- 批评采用问题驱动，例如"本章钩子是否成立""爽点在哪""哪段节奏拖"，不做泛泛的"给点意见"。

### 4. 网文与连载的特点

**发现**
- **日更压力**：日更千字到万字已成行规，有作者因此退出 [55 及相关报道]。Wu 和 Zhu 利用某中文小说平台的数据发现，竞争加剧时作者写得更快，但新意几乎没有提升 [53]。
- **编辑视角的 AI 稿问题** [55]
  - 长篇逻辑跑偏、前后矛盾。
  - 套路多、老梗多，缺乏代入感。
  - 描写多、节奏慢、"干货"少。
  - 多数作者只用 AI 查资料、理思路；有作者因忘删 AI 痕迹被读者发现。
- **平台规则** [54][55]
  - 晋江 2025 年把 AI 辅助分为"文字型"和"创意型"两类并分级。
  - 阅文、番茄、晋江等 16 家平台签署了自律公约。
  - 番茄在投稿时要求申报是否使用 AI，并限制单账号日字数。
  - 读者会通过"不是……而是……"等句式和残留提示词识别 AI 文。
- **作者工作流**：有作者自写约 1000 字的大纲，由 AI 扩写到 4000 多字，自评效果约为本人水平的 50%–70% [55 相关报道，个案]。InkOS 一类开源工具采用"架构师—写手—审计员"三代理，审计员负责查逻辑和过度使用的标点 [54]。
- **基准与理论**：WebNovelBench 用 4000 多部热门网文做"梗概→故事"评测，把 LLM 放进人类作品的分布中比较 [52]。

**证据强度**：弱到中。目前**没有找到**针对中文网文作者使用 AI 的同行评审访谈或实验研究，现有材料以行业报道和平台规则为主。

**对本 App 的含义**
- 主流程要服务"今天写完这一章"：打开即进入本章，上一章结尾和未回收的伏笔就在手边。
- 本章细纲要能在 1–2 分钟内写完，也能由 AI 根据上一章和全书大纲给出建议，作者改几个字即可。
- 检查项要贴合网文读者在意的东西：章末钩子、爽点或冲突密度、节奏拖沓，以及"不是……而是……"等 AI 句式。
- 可考虑记录 AI 参与程度，例如 AI 原文保留比例，方便作者应对平台申报。

### 5. 移动端

**发现**
- **触控控制**：在文本上直接用手势控制 LLM（张开手指扩写、捏合缩写）切实可行，长度加字数提示的效果最好 [50]。论文指出，手机作者需要离开编辑器去聊天应用，是一个痛点。
- **句子级局部支持**：在移动邮件回复中，先选句子再由 AI 局部生成的界面，既保留了少打字、少出错的好处，又让用户可以随时调节 AI 的介入程度（N=126）[51]。
- **建议形式**：在手机上，建议列表与连续生成相比，后者降低作者感，但增加编辑量；两种形式都会让文本变长 [49]。

**证据强度**：弱到中。没有找到专门研究手机端长篇小说写作的工作。

**对本 App 的含义**
- 不要单独的聊天页和草稿页；AI 操作都在正文里，选中段落即可调用。
- 生成时显示目标字数和进度。
- diff 采用逐段卡片加左右滑动接受或拒绝，适合拇指操作。

### 6. 成本与延迟（简述）

- DeepSeek 的上下文缓存默认开启，按前缀单元完整匹配；把稳定内容放在前、变动内容放在后，命中率最高 [56]。
- 这与"中段信息易被忽略"的发现 [24] 并不冲突，可按以下顺序组织上下文：
  1. 系统提示和写作规范（稳定）。
  2. 作品总设定和文风样章（较稳定）。
  3. 本章检索出的状态条目。
  4. 上一章结尾原文。
  5. 本章细纲和具体指令（放在最后，最受关注）。
- 长章节应流式输出，让作者边看边判断；一致性检查等可以异步完成。

---

## 三、由证据导出的设计原则

| # | 原则 | 主要依据 |
|---|---|---|
| P1 | **一条主路径**：章节页即写作台，按"本章意图→AI 出稿→作者改→确认状态更新"走完，取消独立草稿页和多入口 | [1][2][4][5][13][50] |
| P2 | **作者先落意图**：出稿前必须有作者写或确认的本章要点（3–8 条），AI 只提建议，不替作者决定 | [4][10][13][14] |
| P3 | **轻量层级**：全书大纲→阶段或卷→本章细纲→正文，只保留这三层，中间层可选；修改上游后可提示重新生成下游 | [2][15][16][58] |
| P4 | **状态而非档案**：一个随章节演进的"故事状态"（人物、伏笔、时间线、规则），由 AI 抽取、作者确认；生成时按需检索，不全量注入 | [17][20][22][23][25][26][27][57] |
| P5 | **检查是提示，不是关口**：成稿后异步做一次带证据片段的一致性和 AI 味检查，以精确率为先，作者可忽略 | [21][22][32][45][46] |
| P6 | **所有 AI 修改皆为可逐条接受的 diff**，并标出 AI 新增的事实或设定 | [41][42][43] |
| P7 | **文风单一来源加从修改中学习**：样章、自动学到的偏好、禁用套话清单放在一处，学到的规则作者可见可删 | [34][35][37][38][39] |
| P8 | **在情节层保留发散**：剧情走向给多个差异明显的备选，并提示"反套路"；行文层不追求多样，追求贴合作者 | [29][30][31][47][2] |
| P9 | **问题驱动的批评**：以网文读者视角，就钩子、爽点、节奏、人物动机给出有针对性的问题，不做泛评 | [4][44][45][55] |
| P10 | **保留作者的影响与痕迹**：显示 AI 原文留存比例，让作者能看到自己的修改分量 | [8][9][12][54] |
| P11 | **上下文按稳定性排序**并流式输出 | [24][56] |

---

## 四、开放问题与证据薄弱处

1. **中文网文作者缺乏一手研究**：日更场景下 AI 介入的最佳程度、平台申报的影响，以及读者对 AI 辅助的接受度，都只有报道级证据。建议在 App 内埋点，例如 AI 原文留存率、每章编辑时长、被拒绝的 diff 比例，形成自己的证据。
2. **"AI 主笔"的长期效应**：归属感下降 [12]、文风残留 [34]、认知投入降低 [48] 都是短期实验的结果，在数百章的跨度上会如何累积，目前未知。
3. **状态追踪的实际收益**：多数论文为作者自报，缺少独立复现和数值 [25][26][27]；DOME 的冲突率数据来自第三方摘要。用 DeepSeek 抽取状态的准确率需要自测。
4. **LLM 一致性检查的可用性**：长文本上接近随机 [21]。基于熵的预警 [22] 能否在 API 场景下拿到 logprobs，需要验证。
5. **中文 AI 味的模式库**：Antislop 和 LAMP 的分类基于英文 [32][39]，中文套话（如"不是……而是……""嘴角勾起一抹弧度"）需要自建清单并持续更新。
6. **微调与提示之争**：微调对文风的提升最显著 [36]，但需要作者有足够的自有文本，也受 API 能力限制；能否用"从修改中学到的偏好"[37] 接近微调的效果，没有直接证据。
7. **节拍粒度**：Sudowrite 放弃 Beats、改用 Scenes [58]，说明过细的节拍对作者负担较重；网文"细纲"的最佳粒度（每章 3 条还是 10 条）没有实证研究。

---

## 五、参考文献

1. Ippolito, D., Yuan, A., Coenen, A., Burnam, S. (2022). *Creative Writing with an AI-Powered Writing Assistant: Perspectives from Professional Writers.* arXiv. https://arxiv.org/abs/2211.05030
2. Mirowski, P., Mathewson, K., Pittman, J., Evans, R. (2023). *Co-Writing Screenplays and Theatre Scripts with Language Models: An Evaluation by Industry Professionals.* CHI 2023. https://arxiv.org/abs/2209.14958
3. Lee, M., Liang, P., Yang, Q. (2022). *CoAuthor: Designing a Human-AI Collaborative Writing Dataset.* CHI 2022. https://arxiv.org/abs/2201.06796
4. Chakrabarty, T., Padmakumar, V., Brahman, F., Muresan, S. (2024). *Creativity Support in the Age of Large Language Models: An Empirical Study Involving Emerging Writers.* C&C 2024. https://arxiv.org/abs/2309.12570
5. Biermann, O. C., Ma, N. F., Yoon, D. (2022). *From Tool to Companion: Storywriters Want AI Writers to Respect Their Personal Values and Writing Strategies.* DIS 2022. https://www.cs.ubc.ca/news/2022/06/dis-conference-paper-ubc-shows-what-writers-want-or-dont-want-ai
6. Gero, K. I., Long, T., Chilton, L. (2023). *Social Dynamics of AI Support in Creative Writing.* CHI 2023. https://iamtaolong.github.io/assets/documents/2023_SocialDynamics_CHI.pdf
7. Guo, A. et al. (2025). *From Pen to Prompt: How Creative Writers Integrate AI into their Writing Practice.* C&C 2025. https://arxiv.org/abs/2411.03137
8. Hwang, A. H.-C., Liao, Q. V., Blodgett, S. L., Olteanu, A., Trischler, A. (2025). *"It was 80% me, 20% AI": Seeking Authenticity in Co-Writing with LLMs.* CSCW 2025. https://arxiv.org/abs/2411.13032
9. Draxler, F. et al. (2024). *The AI Ghostwriter Effect.* ACM TOCHI 31(2). https://arxiv.org/abs/2303.03283
10. Reza, M. et al. (2025). *Co-Writing with AI, on Human Terms: Aligning Research with User Demands Across the Writing Process.* PACMHCI (CSCW 2025). https://arxiv.org/abs/2504.12488
11. Lee, M., Gero, K. I. et al. (2024). *A Design Space for Intelligent and Interactive Writing Assistants.* CHI 2024. https://arxiv.org/abs/2403.14117
12. Dhillon, P. S. et al. (2024). *Shaping Human-AI Collaboration: Varied Scaffolding Levels in Co-writing with Language Models.* CHI 2024. https://arxiv.org/abs/2402.11723
13. Bhat, A., Aubin Le Quéré, M., Naaman, M., Jakesch, M. (2026). *Reactive Writers: How Co-Writing with AI Changes How We Engage with Ideas.* CHI 2026. https://arxiv.org/abs/2603.10374
14. Jakesch, M., Bhat, A., Buschek, D., Zalmanson, L., Naaman, M. (2023). *Co-Writing with Opinionated Language Models Affects Users' Views.* CHI 2023. https://arxiv.org/abs/2302.00560
15. Yang, K., Tian, Y., Peng, N., Klein, D. (2022). *Re3: Generating Longer Stories With Recursive Reprompting and Revision.* EMNLP 2022. https://aclanthology.org/2022.emnlp-main.296
16. Yang, K., Klein, D., Peng, N., Tian, Y. (2023). *DOC: Improving Long Story Coherence With Detailed Outline Control.* ACL 2023. https://arxiv.org/abs/2212.10077
17. Zhou, W. et al. (2023). *RecurrentGPT: Interactive Generation of (Arbitrarily) Long Text.* arXiv. https://arxiv.org/abs/2305.13304
18. Huot, F. et al. (2025). *Agents' Room: Narrative Generation through Multi-step Collaboration.* ICLR 2025. https://arxiv.org/abs/2410.02603
19. Xia, H. et al. (2025). *StoryWriter: A Multi-Agent Framework for Long Story Generation.* arXiv. https://arxiv.org/abs/2506.16445
20. Wang, Q. et al. (2025). *Generating Long-form Story Using Dynamic Hierarchical Outlining with Memory-Enhancement (DOME).* NAACL 2025. https://arxiv.org/abs/2412.13575
21. Ahuja, K., Sclar, M., Tsvetkov, Y. (2025). *Finding Flawed Fictions: Evaluating Complex Reasoning in Language Models via Plot Hole Detection.* arXiv. https://arxiv.org/abs/2504.11900
22. *Lost in Stories: Consistency Bugs in Long Story Generation by LLMs (ConStory-Bench).* (2026). arXiv. https://arxiv.org/abs/2603.05890
23. Karpinska, M. et al. (2024). *One Thousand and One Pairs: A "novel" challenge for long-context language models (NoCha).* EMNLP 2024. https://aclanthology.org/2024.emnlp-main.948
24. Liu, N. F. et al. (2024). *Lost in the Middle: How Language Models Use Long Contexts.* TACL 12. https://aclanthology.org/2024.tacl-1.9/
25. *SCORE: Story Coherence and Retrieval Enhancement for AI Narratives.* (2025). arXiv. https://arxiv.org/abs/2503.23512
26. Wan, Z., Chen, J. (2026). *Scaling Long-Form Story Generation via Narrative State Tracking.* arXiv. https://arxiv.org/abs/2609.35759
27. Tan, A. et al. (2026). *Remember Me: Enhancing Long-term Character Persistence in LLM-Generated Stories using Knowledge Graphs.* ICCC 2026. https://arxiv.org/abs/2612.02922
28. *A Multi-Framework Comparison of Outline Stages in Long-Form Generation with LLMs.* (2026). arXiv. https://arxiv.org/abs/2608.26177
29. Padmakumar, V., He, H. (2024). *Does Writing with Language Models Reduce Content Diversity?* ICLR 2024. https://arxiv.org/abs/2309.05196
30. Doshi, A. R., Hauser, O. P. (2024). *Generative AI enhances individual creativity but reduces the collective diversity of novel content.* Science Advances 10(28). https://pubmed.ncbi.nlm.nih.gov/38996021/
31. Agarwal, D., Naaman, M., Vashistha, A. (2025). *AI Suggestions Homogenize Writing Toward Western Styles and Diminish Cultural Nuances.* CHI 2025. https://arxiv.org/abs/2409.11360
32. Chakrabarty, T., Laban, P., Wu, C.-S. (2025). *Can AI writing be salvaged? Mitigating Idiosyncrasies and Improving Human-AI Alignment in the Writing Process through Edits.* CHI 2025. https://arxiv.org/abs/2409.14509
33. Chakrabarty, T. et al. (2024). *Art or Artifice? Large Language Models and the False Promise of Creativity.* CHI 2024. https://arxiv.org/abs/2309.14556
34. Baumler, C. et al. (2026). *Can You Make It Sound Like You? Post-Editing LLM-Generated Text for Personal Style.* ACL 2026. https://arxiv.org/abs/2604.24444
35. Wang et al. (2025). *Catch Me If You Can? Not Yet: LLMs Still Struggle to Imitate the Implicit Writing Styles of Everyday Authors.* Findings of EMNLP 2025. https://arxiv.org/abs/2509.14543
36. Chakrabarty, T., Ginsburg, J., Dhillon, P. (2025). *Readers Prefer Outputs of AI Trained on Copyrighted Books over Expert Human Writers.* arXiv. https://arxiv.org/abs/2510.13939
37. Gao, G. et al. (2024). *Aligning LLM Agents by Learning Latent Preference from User Edits (PRELUDE/CIPHER).* NeurIPS 2024. https://arxiv.org/abs/2404.15269
38. Yeh, C. et al. (2024/2025). *GhostWriter: Augmenting Collaborative Human-AI Writing Experiences Through Personalization and Agency.* arXiv. https://arxiv.org/abs/2402.08855
39. *Antislop: A Comprehensive Framework for Identifying and Eliminating Repetitive Patterns in Language Models.* (2025). ICLR 2026. https://arxiv.org/abs/2510.15061
40. Shaib, C. et al. (2025). *Measuring AI "Slop" in Text.* arXiv. https://arxiv.org/abs/2509.19163
41. Laban, P., Vig, J., Hearst, M., Xiong, C., Wu, C.-S. (2023). *Beyond the Chat: Executable and Verifiable Text-Editing with LLMs (InkSync).* arXiv. https://arxiv.org/abs/2309.15337
42. Reza, M. et al. (2024). *ABScribe: Rapid Exploration & Organization of Multiple Writing Variations in Human-AI Co-Writing.* CHI 2024. https://arxiv.org/abs/2310.00117
43. Lou, M., Crowley, J., Dodson, S., Yoon, D. (2025). *AnchoredAI: Contextual Anchoring of AI Comments Improves Writer Agency and Ownership.* arXiv. https://arxiv.org/abs/2509.16128
44. Benharrak, K., Zindulka, T., Lehmann, F., Heuer, H., Buschek, D. (2024). *Writer-Defined AI Personas for On-Demand Feedback Generation.* CHI 2024. https://arxiv.org/abs/2309.10433
45. Rashkin, H., Clark, E., Huot, F., Lapata, M. (2025). *Help Me Write a Story: Evaluating LLMs' Ability to Generate Writing Feedback.* ACL 2025. https://aclanthology.org/2025.acl-long.1254
46. Buçinca, Z., Malaya, M. B., Gajos, K. Z. (2021). *To Trust or to Think: Cognitive Forcing Functions Can Reduce Overreliance on AI.* CSCW 2021. https://arxiv.org/abs/2102.09692
47. Jo, N., Raghavan, M. (2026). *Incentives Shape How Humans Co-Create with Generative AI.* arXiv. https://arxiv.org/abs/2604.03529
48. Kosmyna, N. et al. (2025). *Your Brain on ChatGPT: Accumulation of Cognitive Debt when Using an AI Assistant for Essay Writing Task.* arXiv. https://arxiv.org/abs/2506.08872
49. Lehmann, F., Markert, N., Dang, H., Buschek, D. (2022). *Suggestion Lists vs. Continuous Generation: Interaction Design for Writing with Generative Models on Mobile Devices.* MuC 2022. https://arxiv.org/abs/2208.00870
50. Zindulka, T., Sekowski, J., Lehmann, F., Buschek, D. (2025). *Exploring Mobile Touch Interaction with Large Language Models.* CHI 2025. https://arxiv.org/abs/2502.07629
51. Zindulka, T., Goller, S., Lehmann, F., Buschek, D. (2025). *Content-Driven Local Response: Supporting Sentence-Level and Message-Level Mobile Email Replies.* CHI 2025. https://arxiv.org/abs/2502.06430
52. Lin, Zheng, Wang (2026). *WebNovelBench: Placing LLM Novelists on the Web Novel Distribution.* Findings of EACL 2026. https://arxiv.org/abs/2505.14818
53. Wu, Y., Zhu, F. (2018). *Competition, Contracts, and Worker Efforts in Creative Production.* NBER Summer Institute 工作论文. https://conference.nber.org/conf_papers/f115188/f115188.pdf
54. Rest of World (2026). *China's web novel authors and AI.* https://restofworld.org/2026/china-ai-web-novels/
55. 中国作家网/封面新闻 (2025-02-26). 《AI 闯入网文赛道 网文编辑：工作量多了 50%》. https://www.chinawriter.com.cn/n1/2025/0226/c404027-40426506.html；另见新京报关于日更压力的报道 https://m.bjnews.com.cn/detail/160198856315797.html
56. DeepSeek API Docs. *Context Caching.* https://api-docs.deepseek.com/guides/kv_cache
57. Novelcrafter Docs. *Codex mentions / Progressions.* https://www.novelcrafter.com/help/docs/codex/codex-mentions ；https://docs.novelcrafter.com/en/articles/8675593-progression-additions
58. Sudowrite Docs/Changelog. *Beats & Chapter Prose*；*Setting the scene (Beats→Scenes, 2025-02).* https://docs.sudowrite.com/using-sudowrite/1ow1qkGqof9rtcyGnrWUBS/beats--chapter-prose/v7UCtPmdHTU9mkwFKCutw2 ；https://feedback.sudowrite.com/changelog/notebook-setting-the-scene-for-better-prose
