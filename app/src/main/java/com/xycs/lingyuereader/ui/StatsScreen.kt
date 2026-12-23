package com.xycs.lingyuereader.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.HomeTab
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.DayStats
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.reminder.GoalReminder
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * 阅读统计：今天读了多久、离目标还差多少，近 7 天的柱状图，本周、本月、今年的时长，每日目标，近 20 周的热力图和各本书的时长。
 * 内容直接排在纸上，用细线分段，不垫卡片；一分钟都还没读过时只说怎么才会有数。
 */
@Composable
fun StatsScreen(vm: AppViewModel) {
    val days by vm.stats.days.collectAsStateWithLifecycle()
    val loaded by vm.stats.loaded.collectAsStateWithLifecycle()
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.stats.reload() }
    val today = LocalDate.now()
    val books = remember(shelf) { shelf.filter { it.readMillis >= 60_000 }.sortedByDescending { it.readMillis } }
    val empty = books.isEmpty() && days.values.none { it.millis >= 60_000 }

    ProvideGroupedColors {
        val c = LocalGroupedColors.current
        PaperScaffold(
            containerColor = c.background,
            topBar = {
                PageTopBar(title = "统计")
            },
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + LocalTabBarInset.current + 24.dp),
                overscrollEffect = null,
            ) {
                // 记录还没读出来时先空着：不然每次点进来都先闪一下“还没读过”。
                if (empty && !loaded) return@LazyColumn
                item {
                    if (empty) {
                        NothingRead(onPickBook = { vm.selectTab(HomeTab.Shelf) })
                        GoalSection(vm)
                    } else {
                        Today(vm, days, today)
                        Totals(days, today)
                        GoalSection(vm)
                        Weeks(days, today)
                        Books(vm, books)
                    }
                }
            }
        }
    }
}

/** 一分钟都还没读过：一句话说怎么才会有数，一个按钮去书架。空的柱状图、热力图看着像坏了，不画。 */
@Composable
private fun NothingRead(onPickBook: () -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = Spacing.Page, top = 56.dp, bottom = 32.dp)) {
        Text("读满一分钟，\n这里就开始记。", color = c.label, style = TypeScale.title)
        PrimaryButton("去书架挑一本", onPickBook, Modifier.padding(top = 18.dp), fill = false)
    }
}

/** 今天读了多久，右边是离目标还差多少、连续读了几天；下面是近 7 天的柱状图。 */
@Composable
private fun Today(vm: AppViewModel, days: Map<LocalDate, DayStats>, today: LocalDate) {
    val c = LocalGroupedColors.current
    val settings by vm.settings.reader.collectAsStateWithLifecycle()
    val goal = settings.dailyGoal
    val week = remember(days, today) { ReadingStats.recentMinutes(days, today, CHART_DAYS) }
    val read = week.last()
    val streak = remember(days, today) { ReadingStats.streak(days, today) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("今天", fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
                // 设了目标的按分钟算，好和目标比；没设的和别处一样，够一小时写成几点几时。
                val (number, unit) = if (goal > 0) "$read" to " / $goal 分钟" else minutes(days[today]?.millis ?: 0).split(' ').let { it[0] to " ${it[1]}" }
                Text(
                    buildAnnotatedString {
                        append(number)
                        withStyle(SpanStyle(color = c.secondary, fontSize = TypeScale.Caption, fontWeight = FontWeight.Normal, fontFamily = FontFamily.Default)) { append(unit) }
                    },
                    color = c.label,
                    style = TypeScale.display,
                )
            }
            Column(Modifier.padding(start = 12.dp, bottom = 6.dp), horizontalAlignment = Alignment.End) {
                if (goal > 0) {
                    val done = read >= goal
                    Text(if (done) "今天的目标完成了" else "还差 ${goal - read} 分钟", color = if (done) c.success else c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                }
                if (streak > 0) Text("已连续读 $streak 天", color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
            }
        }
        val names = week.indices.map { i -> if (i == week.lastIndex) "今天" else WEEKDAYS[today.minusDays((week.lastIndex - i).toLong()).dayOfWeek.ordinal] }
        val highest = week.max()
        // 柱子本身 118dp 高，上面留出写数字的一行（跟着系统字号变高）；这一周都没读时只剩一道底线，不留一大块白。
        val chart = if (highest == 0) 40.dp else with(LocalDensity.current) { TypeScale.FootnoteLine.toDp() } + 122.dp
        DayBars(
            week, goal,
            description = "近 7 天每天读的分钟数：" + names.zip(week).joinToString("，") { (name, n) -> "$name $n" },
            modifier = Modifier.padding(top = 8.dp),
            height = chart, gap = BAR_GAP, barWidth = 24.dp,
            topLabel = "$highest",
        )
        // 星期和柱子用同样的格子和间隔，正对着各自那根；读屏已经在图上念过了。
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(BAR_GAP)) {
            names.forEachIndexed { i, name ->
                val now = i == names.lastIndex
                Text(
                    name,
                    color = if (now) c.label else c.secondary,
                    fontSize = TypeScale.Footnote,
                    lineHeight = TypeScale.FootnoteLine,
                    fontWeight = if (now) FontWeight.Medium else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(top = 4.dp),
                )
            }
        }
        Text(
            if (goal > 0 && highest > 0) "近 7 天，虚线是目标" else "近 7 天",
            color = c.secondary,
            fontSize = TypeScale.Footnote,
            lineHeight = TypeScale.FootnoteLine,
            modifier = Modifier.align(Alignment.End).padding(top = 6.dp),
        )
    }
}

/** 柱状图画几天、两格之间空多少。 */
private const val CHART_DAYS = 7
private val BAR_GAP = 8.dp

private val WEEKDAYS = listOf("一", "二", "三", "四", "五", "六", "日")

/** 本周、本月、今年并排，下面一行阅读速度。 */
@Composable
private fun Totals(days: Map<LocalDate, DayStats>, today: LocalDate) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page).padding(top = 12.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Figure("本周", ReadingStats.total(days, today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today), Modifier.weight(1f))
            Figure("本月", ReadingStats.total(days, today.withDayOfMonth(1), today), Modifier.weight(1f))
            Figure("今年", ReadingStats.total(days, today.withDayOfYear(1), today), Modifier.weight(1f))
        }
        Text(
            "阅读速度约每分钟 ${ReadingStats.charsPerMinute(days, today)} 字",
            color = c.secondary,
            fontSize = TypeScale.Caption,
            lineHeight = TypeScale.CaptionLine,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun Figure(label: String, millis: Long, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier) {
        Text(minutes(millis), color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, fontWeight = FontWeight.Medium)
        Text(label, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, color = c.secondary, modifier = Modifier.padding(top = 2.dp))
    }
}

private fun minutes(millis: Long): String {
    val m = millis / 60_000
    return if (m < 60) "$m 分" else "%.1f 时".format(m / 60f)
}

/** 每日目标：选每天读几分钟；设了以后可以让它晚上还没读够时提醒一下。 */
@Composable
private fun GoalSection(vm: AppViewModel) {
    val c = LocalGroupedColors.current
    val settings by vm.settings.reader.collectAsStateWithLifecycle()
    val goal = settings.dailyGoal
    val context = LocalContext.current
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun ensureNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Hairline(Modifier.padding(horizontal = Spacing.Page))
    PlainSection(rule = true) {
        row {
            Column {
                PickerRow("每天读", listOf(0, 15, 30, 45, 60, 90).map { it to if (it == 0) "不设目标" else "$it 分钟" }, goal) { m ->
                    vm.settings.update { it.copy(dailyGoal = m) }
                    if (m > 0 && settings.goalReminder) ensureNotifications()
                }
                if (goal == 0) {
                    Text(
                        "设一个每天的阅读目标，这里会显示今天读到哪了。",
                        color = c.secondary,
                        fontSize = TypeScale.Caption,
                        lineHeight = TypeScale.CaptionLine,
                        modifier = Modifier.padding(start = Spacing.Page, end = Spacing.Page, bottom = 14.dp),
                    )
                }
            }
        }
        if (goal > 0) {
            row {
                ToggleRow(
                    "晚上 ${GoalReminder.HOUR - 12} 点提醒", settings.goalReminder,
                    subtitle = "到点还没读够才提醒；连着读了几天的，提醒别断了",
                ) { on ->
                    vm.settings.update { it.copy(goalReminder = on) }
                    if (on) ensureNotifications()
                }
            }
        }
    }
}

// ---------- 近 20 周 ----------

private const val HEAT_WEEKS = 20

/** 热力图的分档：分钟数下限。 */
private val HEAT_LEVELS = listOf(0L, 1L, 10L, 30L, 60L)

@Composable
private fun heatColor(level: Int): Color {
    val c = LocalGroupedColors.current
    // 纸本：从底槽色往朱色走的几档不透明色，不用半透明叠在底上（深浅在哪种底上都一样）。
    return if (level == 0) c.track else lerp(c.track, c.tint, 0.2f + 0.2f * level)
}

@Composable
private fun Weeks(days: Map<LocalDate, DayStats>, today: LocalDate) {
    val c = LocalGroupedColors.current
    val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(HEAT_WEEKS - 1L)
    val readDays = days.count { (d, s) -> !d.isBefore(start) && s.millis >= 60_000 }
    PageHeading("近 $HEAT_WEEKS 周", Modifier.padding(top = 14.dp)) {
        Text("$readDays 天在读", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page)) {
        Heatmap(days, start, today, description = "近 $HEAT_WEEKS 周有 $readDays 天在读书")
        Row(Modifier.align(Alignment.End).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("少", fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, color = c.secondary)
            HEAT_LEVELS.indices.forEach { i ->
                // 热力图图例的小格和热力图本身一样按格子大小画圆角。
                Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.5.dp)).background(heatColor(i)))
            }
            Text("多", fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, color = c.secondary)
        }
    }
}

/** 每列一周（周一到周日），最右一列是本周；上面标月份，左边隔一行标星期。格子随宽度变大，字跟系统字号走。 */
@Composable
private fun Heatmap(days: Map<LocalDate, DayStats>, start: LocalDate, today: LocalDate, description: String) {
    val c = LocalGroupedColors.current
    val colors = HEAT_LEVELS.indices.map { heatColor(it) }
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val months = remember(start, today) { heatMonths(start, today, HEAT_WEEKS) }
    val monthNames = months.map { (_, month) -> measurer.measure("$month 月", TextStyle(color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)) }
    val weekdayNames = listOf(0, 2, 4, 6).map { it to measurer.measure(WEEKDAYS[it], TextStyle(color = c.secondary, fontSize = TypeScale.Micro, lineHeight = TypeScale.MicroLine)) }
    val density = LocalDensity.current
    val gap = with(density) { 3.dp.toPx() }
    val left = weekdayNames.maxOf { it.second.size.width } + with(density) { 6.dp.toPx() }
    val top = monthNames.maxOf { it.size.height } + with(density) { 2.dp.toPx() }
    fun step(width: Float) = (width - left + gap) / HEAT_WEEKS
    Canvas(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val height = (top + step(constraints.maxWidth.toFloat()) * 7 - gap).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .semantics { contentDescription = description },
    ) {
        val step = step(size.width)
        val side = step - gap
        labelStarts(months.map { left + it.first * step }, monthNames.map { it.size.width.toFloat() }, size.width, gap = 6.dp.toPx())
            .forEachIndexed { i, x -> if (x != null) drawText(monthNames[i], topLeft = Offset(x, 0f)) }
        weekdayNames.forEach { (row, name) -> drawText(name, topLeft = Offset(0f, top + row * step + (side - name.size.height) / 2)) }
        for (w in 0 until HEAT_WEEKS) {
            for (d in 0 until 7) {
                val day = start.plusDays((w * 7 + d).toLong())
                if (day.isAfter(today)) continue
                val minutes = (days[day]?.millis ?: 0) / 60_000
                drawRoundRect(
                    colors[HEAT_LEVELS.indexOfLast { minutes >= it }.coerceAtLeast(0)],
                    topLeft = Offset(left + w * step, top + d * step),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(side * 0.2f),
                )
            }
        }
    }
}

/**
 * 热力图上面的月份标在哪一列：第一列，以及有某个月 1 号的那几列。返回（列，月）。
 * [start] 是第一列的周一；1 号还没到的那个月不标（那几格也没画）。
 */
internal fun heatMonths(start: LocalDate, today: LocalDate, weeks: Int): List<Pair<Int, Int>> = (0 until weeks).mapNotNull { w ->
    val end = minOf(start.plusDays(w * 7L + 6), today)
    val first = end.withDayOfMonth(1)
    if (w == 0 || !first.isBefore(start.plusDays(w * 7L))) w to end.monthValue else null
}

/**
 * 一排小字各从哪里画起：对着 [starts]，右边会露到 [right] 外面的往左挪；和后一个挨得太近的不写（返回空）。
 * 从右往左排：第一列常常只剩月底几天，挤的时候让给刚开始的那个月。
 */
internal fun labelStarts(starts: List<Float>, widths: List<Float>, right: Float, gap: Float): List<Float?> {
    var limit = Float.MAX_VALUE
    return starts.indices.reversed().map { i ->
        val x = minOf(starts[i], right - widths[i])
        if (x + widths[i] > limit) null else x.also { limit = it - gap }
    }.reversed()
}

// ---------- 各本书 ----------

/** “各本书”里第 [rank] 本（从 0 数）的进度条颜色：前 [STATS_ACCENT_BOOKS] 本强调色，其余强调色的淡色。 */
internal fun statsBarColor(rank: Int, c: GroupedColors): Color =
    if (rank < STATS_ACCENT_BOOKS) c.tint else lerp(c.fill, c.tint, 0.4f)

internal const val STATS_ACCENT_BOOKS = 3

/** “各本书”先列几本。 */
private const val TOP_BOOKS = 10

/** 各本书读了多久，读得最久的在前（[books] 已经排好）。 */
@Composable
private fun Books(vm: AppViewModel, books: List<BookEntry>) {
    val longest = books.firstOrNull()?.readMillis ?: 1
    // 书多时先列读得最久的几本（每本都带动画，一次全排出来会卡一下），点“查看全部”再展开。
    var showAll by rememberSaveable { mutableStateOf(false) }
    // 点“查看全部”“收起”时多出来、去掉的几行由高度动画平滑长高、缩短（PlainSection 自带）。
    PlainSection(Modifier.padding(top = 14.dp), title = "各本书") {
        if (books.isEmpty()) {
            row { EmptyRow("一本书读满 1 分钟，就会列在这里。") }
        }
        (if (showAll) books else books.take(TOP_BOOKS)).forEachIndexed { rank, b ->
            row { BookTime(b, vm, b.readMillis.toFloat() / longest, rank) }
        }
        if (books.size > TOP_BOOKS) {
            row { ActionRow(if (showAll) "收起" else "查看全部 ${books.size} 本") { showAll = !showAll } }
        }
    }
}

@Composable
private fun BookTime(b: BookEntry, vm: AppViewModel, share: Float, rank: Int) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.fillMaxWidth().testTag("stats-book-${b.id}").padding(horizontal = Spacing.Page, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(40.dp)) {
            BookCover(b.title, b.author.orEmpty(), cover = b.cover?.let { vm.shelf.bookFile(b.id, it) }, compact = true)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(b.title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontFamily = Fonts.Song, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(durationLabel(b.readMillis), color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(start = 12.dp))
            }
            // 读得最久的三本强调色，其余淡一些：每本都是整条强调色时，一屏红条。
            TimeBar(share, statsBarColor(rank, c), Modifier.padding(top = 7.dp).fillMaxWidth())
        }
    }
}

/** 一本书读得多久的横条：最久的那本画满，左边平、右边圆，没有底槽；再短也看得见一小截。 */
@Composable
private fun TimeBar(share: Float, color: Color, modifier: Modifier = Modifier) {
    val shown = animatedFraction(share)
    Canvas(modifier.height(6.dp)) {
        val end = CornerRadius(size.height / 2)
        val bar = Rect(0f, 0f, maxOf(size.height, size.width * shown), size.height)
        drawPath(Path().apply { addRoundRect(RoundRect(bar, topRight = end, bottomRight = end)) }, color)
    }
}
