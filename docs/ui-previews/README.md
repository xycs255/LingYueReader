# UI 实测样稿

这些图片由 Robolectric SDK 36 的 Compose 界面测试生成，用的是测试书、测试作品。除注明外，视口为 411 × 891 dp。它们是实际渲染结果；真机上的帧率、输入法遮挡、模糊折射与触感仍要在手机上看。

| 区域 | 亮色 | 暗色 |
| --- | --- | --- |
| 首页 | [书架](paper-shelf.png) · [写作](paper-writing.png) · [生词本](paper-vocabulary.png) · [统计](paper-stats.png) · [我的](paper-me.png) | [写作](ink-writing.png) |
| 作品与章纲 | [作品页](paper-work.png) · [章纲](paper-outline.png) · [接下来 10 章](paper-outline-next.png) | [作品页](ink-work.png) |
| 开书 | [第 2 步：设定](paper-open-book.png) · [第 3 步：第一卷章纲](paper-open-book-volume.png) | |
| 写作台 | [待收块](paper-desk.png) · [选中改](paper-desk-revise.png) · [体检](paper-desk-check.png) · [收尾](paper-desk-wrap.png) · [底栏“查”](paper-editor-tools.png) · [360 × 640 小屏](paper-editor-compact-tools.png) | [底栏“查”](ink-editor-tools.png) |
| 审稿 | [记下一处](paper-review.png) · [一处一处过](paper-review-round.png)（390 × 844） | [AI 改](ink-review-ai.png) · [听稿](ink-review-listen.png) |
| 资料与设置 | [故事账本·伏笔](paper-ledger.png) · [设定包](paper-pack.png) · [写作 AI](paper-work-ai.png) · [写法](paper-craft.png) | |
| 阅读 | [纸色正文](paper-reader.png) · [紧凑划选](selection-compact.png)（320 × 470） | [目录侧栏](night-catalog.png) · [排版面板](night-typography.png) |
| 设置与统计 | [主题设置](paper-theme.png) · [统计展开态](stats-expanded.png) | [主题设置](ink-theme.png) |

各图画的是什么：

- **作品页**：进度环（总字数、已收尾几章）、“继续写”“设定包”“故事账本”“写作 AI”四张卡片、“审稿”、“更多功能”，下面是章纲（“接下来 10 章”“补摘要”、总纲、各卷）。没设置 AI 服务时“接下来 10 章”写着“要先设置 AI 服务”。
- **章纲**：卷行（章数、已收尾几章、字数、进度条、“⋯”卷菜单），章行（状态点、状态和字数、第一条要点、伏笔记号“埋：……”“收：……”、“可能过时”），每卷末“新的一章”，最下面是操作说明。
- **接下来 10 章**：AI 给的 10 行章纲，逐章勾；已经有要点的章默认不勾，要再勾“替换”才换。
- **开书**：第 2 步四节设定（总纲、主角、主要人物、世界）一节一节“收下 / 重写 / 不要”；第 3 步一章一行要点，可加减、上下移、删，点“建好”建出第一卷。
- **写作台·待收块**：AI 写的那段浅朱底、左边一道朱线，下面一行“收下 / 重写 / 不要 / AI 收到了什么”；底栏右边是 ✦ 推荐和墨色的“写”。
- **写作台·选中改**：正文里原地显示改动，面板里逐处“收这处 / 不要”，或“整段收下 / 都不要”。
- **写作台·体检**：禁用套话、对照状态、读者快检各一条，每条“定位 / AI 改这句 / 不改”，正文上标着对应的位置。
- **写作台·收尾**：体检一句话、本章摘要、状态更新清单（带原句）、下一章要点。
- **底栏“查”**：体检、问题、故事账本三个大图标；360 × 640 的图只模拟小视口，没在真机输入法下验过。
- **审稿**：长按一句记下“待改”，再选哪儿不对；待改的句子有朱线和朱印；AI 改时原处叠着写改前改后；听稿时一颗大的“记一处”；待改页一处一处过。
- **设定包**：顶上“AI 每次带多少”，下面按类的彩色卡片和“其余 N 类”。
- **写作 AI / 写法**：作品的 AI 设置一页（服务商、写正文时先思考、温度、每次写多少、资料上限、学我的改法、写法）和“写法”页（口味、作者样章、黑名单、查 AI 腔、从改稿学到的）。

书名、章名、人名、统计时长和正文都是测试数据。设定包、写作 AI、写法三张图在测试里叫 `pack-light-pack.png`、`simplify-work-ai-top.png`、`simplify-work-craft.png`，放进这里时改了名。
