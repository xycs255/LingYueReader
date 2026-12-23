package com.xycs.lingyuereader.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 灵阅的单色图标。所有图形共用 24 × 24 画布、圆端笔画和留白比例；
 * 显示颜色由调用处的 Icon tint 决定，以适应动态取色和阅读页主题。
 */
object LingYueIcons {
    private fun glyph(name: String, autoMirror: Boolean = false, draw: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "LingYue.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        ).apply(draw).build()

    private fun ImageVector.Builder.trace(block: PathBuilder.() -> Unit) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    private fun ImageVector.Builder.solid(block: PathBuilder.() -> Unit) {
        path(fill = SolidColor(Color.Black), pathBuilder = block)
    }

    val Back by lazy {
        glyph("Back", autoMirror = true) {
            trace { moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) }
        }
    }

    val Add by lazy {
        glyph("Add") {
            trace { moveTo(12f, 4.5f); lineTo(12f, 19.5f); moveTo(4.5f, 12f); lineTo(19.5f, 12f) }
        }
    }

    val ChevronBackward by lazy {
        glyph("ChevronBackward", autoMirror = true) {
            trace { moveTo(15.5f, 5f); lineTo(8.5f, 12f); lineTo(15.5f, 19f) }
        }
    }

    val ChevronForward by lazy {
        glyph("ChevronForward", autoMirror = true) {
            trace { moveTo(8.5f, 5f); lineTo(15.5f, 12f); lineTo(8.5f, 19f) }
        }
    }

    val ChevronDown by lazy {
        glyph("ChevronDown") {
            trace { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }
        }
    }

    val Check by lazy {
        glyph("Check") {
            trace { moveTo(5f, 12.4f); lineTo(10f, 17f); lineTo(19f, 7f) }
        }
    }

    val Close by lazy {
        glyph("Close") {
            trace { moveTo(5.5f, 5.5f); lineTo(18.5f, 18.5f); moveTo(18.5f, 5.5f); lineTo(5.5f, 18.5f) }
        }
    }

    /** 展开的两页以同一条书脊相连，是应用标志的缩小版。 */
    val Notes by lazy {
        glyph("Notes") {
            trace {
                moveTo(12f, 6.2f)
                curveTo(9.8f, 4.8f, 6.7f, 4.6f, 3.5f, 5.5f)
                lineTo(3.5f, 17.6f)
                curveTo(6.7f, 16.8f, 9.8f, 17f, 12f, 18.5f)
                curveTo(14.2f, 17f, 17.3f, 16.8f, 20.5f, 17.6f)
                lineTo(20.5f, 5.5f)
                curveTo(17.3f, 4.6f, 14.2f, 4.8f, 12f, 6.2f)
                lineTo(12f, 18.5f)
            }
            trace { moveTo(6.7f, 9f); curveTo(7.8f, 8.8f, 8.8f, 8.9f, 9.7f, 9.3f) }
        }
    }

    /** 两张错位的字卡代表生词本，前卡保留三道书写线。 */
    val Translate by lazy {
        glyph("Translate") {
            trace {
                moveTo(8f, 5.2f)
                lineTo(18.3f, 5.2f)
                curveTo(19.4f, 5.2f, 20f, 5.9f, 20f, 7f)
                lineTo(20f, 15f)
            }
            trace {
                moveTo(5.7f, 8.2f)
                lineTo(15.4f, 8.2f)
                curveTo(16.4f, 8.2f, 17f, 8.8f, 17f, 9.8f)
                lineTo(17f, 18.3f)
                curveTo(17f, 19.3f, 16.4f, 19.9f, 15.4f, 19.9f)
                lineTo(5.7f, 19.9f)
                curveTo(4.7f, 19.9f, 4f, 19.3f, 4f, 18.3f)
                lineTo(4f, 9.8f)
                curveTo(4f, 8.8f, 4.7f, 8.2f, 5.7f, 8.2f)
                close()
            }
            trace {
                moveTo(7.5f, 12f); lineTo(13.6f, 12f)
                moveTo(7.5f, 15.7f); lineTo(11.6f, 15.7f)
            }
        }
    }

    /** 日历里连续三天的刻度暗示阅读习惯统计。 */
    val Months by lazy {
        glyph("Months") {
            trace {
                moveTo(5.2f, 6.3f); lineTo(18.8f, 6.3f)
                curveTo(19.8f, 6.3f, 20.4f, 7f, 20.4f, 8f)
                lineTo(20.4f, 18.5f)
                curveTo(20.4f, 19.5f, 19.8f, 20.2f, 18.8f, 20.2f)
                lineTo(5.2f, 20.2f)
                curveTo(4.2f, 20.2f, 3.6f, 19.5f, 3.6f, 18.5f)
                lineTo(3.6f, 8f)
                curveTo(3.6f, 7f, 4.2f, 6.3f, 5.2f, 6.3f)
                close()
                moveTo(3.8f, 10.5f); lineTo(20.2f, 10.5f)
                moveTo(8f, 3.8f); lineTo(8f, 8.1f)
                moveTo(16f, 3.8f); lineTo(16f, 8.1f)
            }
            trace {
                moveTo(7.9f, 15.1f); lineTo(7.9f, 17f)
                moveTo(12f, 13.6f); lineTo(12f, 17f)
                moveTo(16.1f, 14.4f); lineTo(16.1f, 17f)
            }
        }
    }

    val ContactsCircle by lazy {
        glyph("ContactsCircle") {
            trace {
                moveTo(20.2f, 12f)
                curveTo(20.2f, 16.5f, 16.5f, 20.2f, 12f, 20.2f)
                curveTo(7.5f, 20.2f, 3.8f, 16.5f, 3.8f, 12f)
                curveTo(3.8f, 7.5f, 7.5f, 3.8f, 12f, 3.8f)
                curveTo(16.5f, 3.8f, 20.2f, 7.5f, 20.2f, 12f)
                close()
                moveTo(12f, 8f)
                curveTo(10.5f, 8f, 9.5f, 9.1f, 9.5f, 10.6f)
                curveTo(9.5f, 12.1f, 10.5f, 13.2f, 12f, 13.2f)
                curveTo(13.5f, 13.2f, 14.5f, 12.1f, 14.5f, 10.6f)
                curveTo(14.5f, 9.1f, 13.5f, 8f, 12f, 8f)
                close()
                moveTo(6.7f, 18.2f)
                curveTo(7.3f, 15.8f, 9.2f, 14.9f, 12f, 14.9f)
                curveTo(14.8f, 14.9f, 16.7f, 15.8f, 17.3f, 18.2f)
            }
        }
    }

    val Delete by lazy {
        glyph("Delete") {
            trace {
                moveTo(4.8f, 7.2f); lineTo(19.2f, 7.2f)
                moveTo(9.1f, 7.2f); lineTo(9.1f, 4.5f)
                lineTo(14.9f, 4.5f); lineTo(14.9f, 7.2f)
                moveTo(6.7f, 7.2f); lineTo(7.6f, 19f)
                curveTo(7.7f, 19.7f, 8.2f, 20.1f, 8.9f, 20.1f)
                lineTo(15.1f, 20.1f)
                curveTo(15.8f, 20.1f, 16.3f, 19.7f, 16.4f, 19f)
                lineTo(17.3f, 7.2f)
                moveTo(10.1f, 10.5f); lineTo(10.5f, 16.8f)
                moveTo(13.9f, 10.5f); lineTo(13.5f, 16.8f)
            }
        }
    }

    /** 收藏在阅读页的含义是书签，因此使用折角页签而非爱心。 */
    val Favorites by lazy {
        glyph("Favorites") {
            trace {
                moveTo(7.2f, 3.7f); lineTo(16.8f, 3.7f)
                curveTo(17.6f, 3.7f, 18.1f, 4.3f, 18.1f, 5.1f)
                lineTo(18.1f, 20.1f)
                lineTo(12f, 16.5f)
                lineTo(5.9f, 20.1f)
                lineTo(5.9f, 5.1f)
                curveTo(5.9f, 4.3f, 6.4f, 3.7f, 7.2f, 3.7f)
                close()
            }
        }
    }

    val FavoritesFill by lazy {
        glyph("FavoritesFill") {
            solid {
                moveTo(7.2f, 3.7f); lineTo(16.8f, 3.7f)
                curveTo(17.6f, 3.7f, 18.1f, 4.3f, 18.1f, 5.1f)
                lineTo(18.1f, 20.1f)
                lineTo(12f, 16.5f)
                lineTo(5.9f, 20.1f)
                lineTo(5.9f, 5.1f)
                curveTo(5.9f, 4.3f, 6.4f, 3.7f, 7.2f, 3.7f)
                close()
            }
        }
    }

    val ListView by lazy {
        glyph("ListView") {
            trace {
                moveTo(9f, 6.3f); lineTo(19.7f, 6.3f)
                moveTo(9f, 12f); lineTo(19.7f, 12f)
                moveTo(9f, 17.7f); lineTo(19.7f, 17.7f)
            }
            trace {
                moveTo(4.5f, 6.3f); lineTo(4.6f, 6.3f)
                moveTo(4.5f, 12f); lineTo(4.6f, 12f)
                moveTo(4.5f, 17.7f); lineTo(4.6f, 17.7f)
            }
        }
    }

    val More by lazy {
        glyph("More") {
            trace {
                moveTo(5.2f, 12f); lineTo(5.3f, 12f)
                moveTo(12f, 12f); lineTo(12.1f, 12f)
                moveTo(18.8f, 12f); lineTo(18.9f, 12f)
            }
        }
    }

    val Pause by lazy {
        glyph("Pause") {
            trace {
                moveTo(8f, 5.5f); lineTo(8f, 18.5f)
                moveTo(16f, 5.5f); lineTo(16f, 18.5f)
            }
        }
    }

    val Play by lazy {
        glyph("Play") {
            solid {
                moveTo(8.5f, 5.3f)
                curveTo(8.5f, 4.7f, 9.2f, 4.4f, 9.8f, 4.8f)
                lineTo(19.1f, 11.3f)
                curveTo(19.7f, 11.7f, 19.7f, 12.3f, 19.1f, 12.7f)
                lineTo(9.8f, 19.2f)
                curveTo(9.2f, 19.6f, 8.5f, 19.3f, 8.5f, 18.7f)
                close()
            }
        }
    }

    /** 上一句：一道竖线，左指的三角。 */
    val SkipBack by lazy {
        glyph("SkipBack") {
            trace { moveTo(6.5f, 6.5f); lineTo(6.5f, 17.5f) }
            solid {
                moveTo(18f, 6.9f)
                curveTo(18f, 6.1f, 17.2f, 5.7f, 16.6f, 6.2f)
                lineTo(9.8f, 11.3f)
                curveTo(9.3f, 11.7f, 9.3f, 12.3f, 9.8f, 12.7f)
                lineTo(16.6f, 17.8f)
                curveTo(17.2f, 18.3f, 18f, 17.9f, 18f, 17.1f)
                close()
            }
        }
    }

    /** 下一句。 */
    val SkipForward by lazy {
        glyph("SkipForward") {
            trace { moveTo(17.5f, 6.5f); lineTo(17.5f, 17.5f) }
            solid {
                moveTo(6f, 6.9f)
                curveTo(6f, 6.1f, 6.8f, 5.7f, 7.4f, 6.2f)
                lineTo(14.2f, 11.3f)
                curveTo(14.7f, 11.7f, 14.7f, 12.3f, 14.2f, 12.7f)
                lineTo(7.4f, 17.8f)
                curveTo(6.8f, 18.3f, 6f, 17.9f, 6f, 17.1f)
                close()
            }
        }
    }

    val Remove by lazy {
        glyph("Remove") {
            trace { moveTo(4.5f, 12f); lineTo(19.5f, 12f) }
        }
    }

    val Search by lazy {
        glyph("Search") {
            trace {
                moveTo(16.8f, 10.3f)
                curveTo(16.8f, 13.9f, 13.9f, 16.8f, 10.3f, 16.8f)
                curveTo(6.7f, 16.8f, 3.8f, 13.9f, 3.8f, 10.3f)
                curveTo(3.8f, 6.7f, 6.7f, 3.8f, 10.3f, 3.8f)
                curveTo(13.9f, 3.8f, 16.8f, 6.7f, 16.8f, 10.3f)
                close()
                moveTo(15.2f, 15.2f); lineTo(20.3f, 20.3f)
            }
        }
    }

    val Share by lazy {
        glyph("Share") {
            trace {
                moveTo(5f, 13f); lineTo(5f, 18.3f)
                curveTo(5f, 19.3f, 5.7f, 20f, 6.7f, 20f)
                lineTo(17.3f, 20f)
                curveTo(18.3f, 20f, 19f, 19.3f, 19f, 18.3f)
                lineTo(19f, 13f)
                moveTo(12f, 15.2f); lineTo(12f, 4f)
                moveTo(7.9f, 8.2f); lineTo(12f, 4f); lineTo(16.1f, 8.2f)
            }
        }
    }

    val Sort by lazy {
        glyph("Sort") {
            trace {
                moveTo(4f, 6.5f); lineTo(19.5f, 6.5f)
                moveTo(4f, 11.8f); lineTo(15.8f, 11.8f)
                moveTo(4f, 17.1f); lineTo(11.9f, 17.1f)
            }
        }
    }

    /** 转一圈的箭头：看看有没有新的。 */
    val Refresh by lazy {
        glyph("Refresh") {
            trace {
                moveTo(19f, 12f)
                arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, 16.95f, 7.05f)
                moveTo(16.95f, 3.3f); lineTo(16.95f, 7.05f); lineTo(13.2f, 7.05f)
            }
        }
    }

    val Timer by lazy {
        glyph("Timer") {
            trace {
                moveTo(19.6f, 13.3f)
                curveTo(19.6f, 17.5f, 16.2f, 20.9f, 12f, 20.9f)
                curveTo(7.8f, 20.9f, 4.4f, 17.5f, 4.4f, 13.3f)
                curveTo(4.4f, 9.1f, 7.8f, 5.7f, 12f, 5.7f)
                curveTo(16.2f, 5.7f, 19.6f, 9.1f, 19.6f, 13.3f)
                close()
                moveTo(9.5f, 3.2f); lineTo(14.5f, 3.2f)
                moveTo(12f, 5.7f); lineTo(12f, 3.2f)
                moveTo(12f, 9.4f); lineTo(12f, 13.3f); lineTo(14.9f, 15f)
            }
        }
    }

    /** 亮度：小圆和八道光。滑块两端一小一大地放。 */
    val Brightness by lazy {
        glyph("Brightness") {
            trace {
                moveTo(15.6f, 12f)
                curveTo(15.6f, 14f, 14f, 15.6f, 12f, 15.6f)
                curveTo(10f, 15.6f, 8.4f, 14f, 8.4f, 12f)
                curveTo(8.4f, 10f, 10f, 8.4f, 12f, 8.4f)
                curveTo(14f, 8.4f, 15.6f, 10f, 15.6f, 12f)
                close()
                moveTo(12f, 3.5f); lineTo(12f, 5.2f)
                moveTo(12f, 18.8f); lineTo(12f, 20.5f)
                moveTo(3.5f, 12f); lineTo(5.2f, 12f)
                moveTo(18.8f, 12f); lineTo(20.5f, 12f)
                moveTo(6f, 6f); lineTo(7.2f, 7.2f)
                moveTo(16.8f, 16.8f); lineTo(18f, 18f)
                moveTo(6f, 18f); lineTo(7.2f, 16.8f)
                moveTo(16.8f, 7.2f); lineTo(18f, 6f)
            }
        }
    }

    /** 星：收入生词本。 */
    val Star by lazy {
        glyph("Star") {
            trace {
                moveTo(12f, 3.6f)
                lineTo(14.6f, 8.9f)
                lineTo(20.4f, 9.7f)
                lineTo(16.2f, 13.8f)
                lineTo(17.2f, 19.6f)
                lineTo(12f, 16.9f)
                lineTo(6.8f, 19.6f)
                lineTo(7.8f, 13.8f)
                lineTo(3.6f, 9.7f)
                lineTo(9.4f, 8.9f)
                close()
            }
        }
    }

    /** 实心星：已在生词本。 */
    val StarFill by lazy {
        glyph("StarFill") {
            solid {
                moveTo(12f, 3.6f)
                lineTo(14.6f, 8.9f)
                lineTo(20.4f, 9.7f)
                lineTo(16.2f, 13.8f)
                lineTo(17.2f, 19.6f)
                lineTo(12f, 16.9f)
                lineTo(6.8f, 19.6f)
                lineTo(7.8f, 13.8f)
                lineTo(3.6f, 9.7f)
                lineTo(9.4f, 8.9f)
                close()
            }
        }
    }

    /** 复制：后面一张纸露出左上角，前面一张完整的圆角纸。 */
    val Copy by lazy {
        glyph("Copy") {
            trace {
                moveTo(9.5f, 8f)
                lineTo(17.5f, 8f)
                curveTo(18.6f, 8f, 19.5f, 8.9f, 19.5f, 10f)
                lineTo(19.5f, 18.5f)
                curveTo(19.5f, 19.6f, 18.6f, 20.5f, 17.5f, 20.5f)
                lineTo(9.5f, 20.5f)
                curveTo(8.4f, 20.5f, 7.5f, 19.6f, 7.5f, 18.5f)
                lineTo(7.5f, 10f)
                curveTo(7.5f, 8.9f, 8.4f, 8f, 9.5f, 8f)
                close()
            }
            trace {
                moveTo(16.5f, 5.5f)
                curveTo(16.5f, 4.4f, 15.6f, 3.5f, 14.5f, 3.5f)
                lineTo(6.5f, 3.5f)
                curveTo(5.4f, 3.5f, 4.5f, 4.4f, 4.5f, 5.5f)
                lineTo(4.5f, 14f)
                curveTo(4.5f, 15.1f, 5.4f, 16f, 6.5f, 16f)
            }
        }
    }

    /** 划线：斜着的笔，笔下一道横线。 */
    val Highlight by lazy {
        glyph("Highlight") {
            trace {
                moveTo(14.8f, 4.6f)
                lineTo(18.4f, 8.2f)
                lineTo(10.2f, 16.4f)
                lineTo(6f, 17.2f)
                lineTo(6.8f, 13f)
                close()
                moveTo(12.6f, 6.8f); lineTo(16.2f, 10.4f)
            }
            trace { moveTo(4f, 20.5f); lineTo(20f, 20.5f) }
        }
    }

    val Tune by lazy {
        glyph("Tune") {
            trace {
                moveTo(4f, 6.2f); lineTo(7f, 6.2f)
                moveTo(11f, 6.2f); lineTo(20f, 6.2f)
                moveTo(4f, 12f); lineTo(12f, 12f)
                moveTo(16f, 12f); lineTo(20f, 12f)
                moveTo(4f, 17.8f); lineTo(9f, 17.8f)
                moveTo(13f, 17.8f); lineTo(20f, 17.8f)
                moveTo(9f, 4.2f)
                curveTo(7.9f, 4.2f, 7f, 5.1f, 7f, 6.2f)
                curveTo(7f, 7.3f, 7.9f, 8.2f, 9f, 8.2f)
                curveTo(10.1f, 8.2f, 11f, 7.3f, 11f, 6.2f)
                curveTo(11f, 5.1f, 10.1f, 4.2f, 9f, 4.2f)
                close()
                moveTo(14f, 10f)
                curveTo(12.9f, 10f, 12f, 10.9f, 12f, 12f)
                curveTo(12f, 13.1f, 12.9f, 14f, 14f, 14f)
                curveTo(15.1f, 14f, 16f, 13.1f, 16f, 12f)
                curveTo(16f, 10.9f, 15.1f, 10f, 14f, 10f)
                close()
                moveTo(11f, 15.8f)
                curveTo(9.9f, 15.8f, 9f, 16.7f, 9f, 17.8f)
                curveTo(9f, 18.9f, 9.9f, 19.8f, 11f, 19.8f)
                curveTo(12.1f, 19.8f, 13f, 18.9f, 13f, 17.8f)
                curveTo(13f, 16.7f, 12.1f, 15.8f, 11f, 15.8f)
                close()
            }
        }
    }

    val VolumeUp by lazy {
        glyph("VolumeUp") {
            trace {
                moveTo(4f, 9f); lineTo(7.5f, 9f)
                lineTo(12f, 5.2f)
                lineTo(12f, 18.8f)
                lineTo(7.5f, 15f)
                lineTo(4f, 15f)
                close()
                moveTo(15.2f, 9f)
                curveTo(16.2f, 9.7f, 16.7f, 10.7f, 16.7f, 12f)
                curveTo(16.7f, 13.3f, 16.2f, 14.3f, 15.2f, 15f)
                moveTo(17.8f, 6.5f)
                curveTo(19.5f, 7.8f, 20.4f, 9.6f, 20.4f, 12f)
                curveTo(20.4f, 14.4f, 19.5f, 16.2f, 17.8f, 17.5f)
            }
        }
    }

    /** 文件夹：自动备份的位置。 */
    val Folder by lazy {
        glyph("Folder") {
            trace {
                moveTo(4f, 7.5f); lineTo(4f, 17.5f)
                quadTo(4f, 19f, 5.5f, 19f); lineTo(18.5f, 19f)
                quadTo(20f, 19f, 20f, 17.5f); lineTo(20f, 9.8f)
                quadTo(20f, 8.3f, 18.5f, 8.3f); lineTo(12.2f, 8.3f)
                lineTo(10.4f, 6f); lineTo(5.5f, 6f)
                quadTo(4f, 6f, 4f, 7.5f)
            }
        }
    }

    /** 书铺的门脸：上面一道檐，下面两根柱子一扇门。 */
    val Store by lazy {
        glyph("Store") {
            trace {
                moveTo(5.2f, 4.8f); lineTo(18.8f, 4.8f); lineTo(20.5f, 9.6f); lineTo(3.5f, 9.6f)
                close()
            }
            trace { moveTo(5f, 9.8f); lineTo(5f, 19.4f); lineTo(19f, 19.4f); lineTo(19f, 9.8f) }
            trace { moveTo(9.6f, 19.2f); lineTo(9.6f, 13.6f); lineTo(14.4f, 13.6f); lineTo(14.4f, 19.2f) }
        }
    }

    /** 往上的箭头进托盘：备份出去。 */
    val Upload by lazy {
        glyph("Upload") {
            trace {
                moveTo(12f, 15f); lineTo(12f, 4.5f)
                moveTo(7.8f, 8.7f); lineTo(12f, 4.5f); lineTo(16.2f, 8.7f)
                moveTo(4.5f, 14.5f); lineTo(4.5f, 17.8f); quadTo(4.5f, 19.5f, 6.2f, 19.5f); lineTo(17.8f, 19.5f); quadTo(19.5f, 19.5f, 19.5f, 17.8f); lineTo(19.5f, 14.5f)
            }
        }
    }

    /** 往下的箭头进托盘：从备份恢复。 */
    val Download by lazy {
        glyph("Download") {
            trace {
                moveTo(12f, 4.5f); lineTo(12f, 15f)
                moveTo(7.8f, 10.8f); lineTo(12f, 15f); lineTo(16.2f, 10.8f)
                moveTo(4.5f, 14.5f); lineTo(4.5f, 17.8f); quadTo(4.5f, 19.5f, 6.2f, 19.5f); lineTo(17.8f, 19.5f); quadTo(19.5f, 19.5f, 19.5f, 17.8f); lineTo(19.5f, 14.5f)
            }
        }
    }

    /** 圆里一个 i：关于。 */
    val Info by lazy {
        glyph("Info") {
            trace {
                moveTo(12f, 3.8f)
                arcTo(8.2f, 8.2f, 0f, true, true, 11.99f, 3.8f)
                moveTo(12f, 11f); lineTo(12f, 16.5f)
            }
            solid {
                moveTo(12f, 7.1f)
                arcTo(1.1f, 1.1f, 0f, true, true, 11.99f, 7.1f)
                close()
            }
        }
    }

    /** 一本合着的书：书架空着时用。 */
    val Book by lazy {
        glyph("Book") {
            trace {
                moveTo(6f, 4.5f); lineTo(17.5f, 4.5f); quadTo(18.5f, 4.5f, 18.5f, 5.5f); lineTo(18.5f, 19.5f); lineTo(7.5f, 19.5f)
                quadTo(5.5f, 19.5f, 5.5f, 17.5f); lineTo(5.5f, 5f); quadTo(5.5f, 4.5f, 6f, 4.5f)
                moveTo(5.5f, 17.5f); quadTo(5.5f, 15.5f, 7.5f, 15.5f); lineTo(18.5f, 15.5f)
                moveTo(9.5f, 8.5f); lineTo(14.5f, 8.5f)
            }
        }
    }

    /** AI：四角星，右上一颗小星。 */
    val Sparkle by lazy {
        glyph("Sparkle") {
            trace {
                moveTo(11f, 4f)
                quadTo(11.9f, 12.1f, 19f, 13f)
                quadTo(11.9f, 13.9f, 11f, 21f)
                quadTo(10.1f, 13.9f, 3f, 13f)
                quadTo(10.1f, 12.1f, 11f, 4f)
                close()
                moveTo(18.5f, 3f); lineTo(18.5f, 7f)
                moveTo(16.5f, 5f); lineTo(20.5f, 5f)
            }
        }
    }

    /** 发送：向上的箭头。 */
    val Send by lazy {
        glyph("Send") {
            trace { moveTo(12f, 19f); lineTo(12f, 5f); moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f) }
        }
    }

    /** 写作：一支斜放的铅笔，笔下一张纸的边。 */
    val Write by lazy {
        glyph("Write") {
            trace {
                moveTo(15.2f, 4.3f)
                lineTo(19.7f, 8.8f)
                lineTo(9.6f, 18.9f)
                lineTo(4.5f, 19.5f)
                lineTo(5.1f, 14.4f)
                close()
                moveTo(13f, 6.5f); lineTo(17.5f, 11f)
            }
            trace { moveTo(13.5f, 19.5f); lineTo(19.5f, 19.5f) }
        }
    }

    /** 撤销：向左回转的箭头。 */
    val Undo by lazy {
        glyph("Undo", autoMirror = true) {
            trace {
                moveTo(9f, 5.5f); lineTo(4.5f, 10f); lineTo(9f, 14.5f)
                moveTo(4.5f, 10f); lineTo(14.5f, 10f)
                curveTo(17.3f, 10f, 19.5f, 12.2f, 19.5f, 15f)
                curveTo(19.5f, 17.5f, 17.5f, 19f, 15f, 19f)
                lineTo(11f, 19f)
            }
        }
    }

    /** 重做：向右回转的箭头。 */
    val Redo by lazy {
        glyph("Redo", autoMirror = true) {
            trace {
                moveTo(15f, 5.5f); lineTo(19.5f, 10f); lineTo(15f, 14.5f)
                moveTo(19.5f, 10f); lineTo(9.5f, 10f)
                curveTo(6.7f, 10f, 4.5f, 12.2f, 4.5f, 15f)
                curveTo(4.5f, 17.5f, 6.5f, 19f, 9f, 19f)
                lineTo(13f, 19f)
            }
        }
    }

    /** 历史版本：带回转箭头的钟。 */
    val History by lazy {
        glyph("History") {
            trace {
                moveTo(4.6f, 9.2f)
                arcTo(7.8f, 7.8f, 0f, true, true, 4.2f, 12f)
                moveTo(4.6f, 4.8f); lineTo(4.6f, 9.2f); lineTo(9f, 9.2f)
                moveTo(12f, 7.8f); lineTo(12f, 12f); lineTo(15f, 14f)
            }
        }
    }

    /** 润色：一支斜放的毛笔，笔头收成尖。和铅笔（写作）分得开。 */
    val Polish by lazy {
        glyph("Polish") {
            trace {
                moveTo(13.2f, 10.8f); lineTo(19.8f, 4.2f)
                moveTo(10.6f, 10.6f); lineTo(13.4f, 13.4f)
                moveTo(10.6f, 10.6f)
                curveTo(7.6f, 11.4f, 6.3f, 13.6f, 5.8f, 16.4f)
                quadTo(5.4f, 18.8f, 4.2f, 19.8f)
                quadTo(9.2f, 20f, 11.6f, 17.4f)
                curveTo(12.9f, 16f, 13.4f, 14.6f, 13.4f, 13.4f)
            }
        }
    }

    /** 快捷标点：一对直角引号「」，左下一个句号圈。 */
    val Punctuation by lazy {
        glyph("Punctuation") {
            trace {
                moveTo(10.5f, 4.5f); lineTo(5.5f, 4.5f); lineTo(5.5f, 11f)
                moveTo(18.5f, 13f); lineTo(18.5f, 19.5f); lineTo(13.5f, 19.5f)
                moveTo(8f, 15.5f)
                arcTo(2.2f, 2.2f, 0f, true, true, 7.99f, 15.5f)
            }
        }
    }

    /** 章节状态：一面燕尾小旗插在杆上。 */
    val Flag by lazy {
        glyph("Flag") {
            trace {
                moveTo(6f, 20.5f); lineTo(6f, 4f)
                moveTo(6f, 4.8f); lineTo(18.5f, 4.8f); lineTo(15.6f, 8.9f); lineTo(18.5f, 13f); lineTo(6f, 13f)
            }
        }
    }

    /** 自动排版：两段文字，段首各空两格。 */
    val Format by lazy {
        glyph("Format", autoMirror = true) {
            trace {
                moveTo(9.5f, 5.5f); lineTo(19.5f, 5.5f)
                moveTo(4.5f, 9.5f); lineTo(19.5f, 9.5f)
                moveTo(4.5f, 13.5f); lineTo(13.5f, 13.5f)
                moveTo(9.5f, 18.5f); lineTo(19.5f, 18.5f)
            }
        }
    }

    /** 预览：一只睁开的眼睛。 */
    val Preview by lazy {
        glyph("Preview") {
            trace {
                moveTo(2.8f, 12f)
                quadTo(12f, 2.6f, 21.2f, 12f)
                quadTo(12f, 21.4f, 2.8f, 12f)
                close()
                moveTo(12f, 9.2f)
                arcTo(2.8f, 2.8f, 0f, true, true, 11.99f, 9.2f)
            }
        }
    }

    /** 外链：一个缺了右上角的方框，一支箭头从框里斜着指出去（项目主页这类打开外面网页的）。和分享（向上箭头出托盘）分得开。 */
    val External by lazy {
        glyph("External", autoMirror = true) {
            trace {
                moveTo(11f, 5f); lineTo(6.7f, 5f)
                curveTo(5.7f, 5f, 5f, 5.7f, 5f, 6.7f)
                lineTo(5f, 17.3f)
                curveTo(5f, 18.3f, 5.7f, 19f, 6.7f, 19f)
                lineTo(17.3f, 19f)
                curveTo(18.3f, 19f, 19f, 18.3f, 19f, 17.3f)
                lineTo(19f, 13f)
                moveTo(11.5f, 12.5f); lineTo(19.5f, 4.5f)
                moveTo(14f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 10f)
            }
        }
    }

    /** 警示：圆角三角形里一道竖线一个点（闪退记录）。和信息（圆里的 i）分得开。 */
    val Warning by lazy {
        glyph("Warning") {
            trace {
                moveTo(10.5f, 4.6f)
                quadTo(12f, 2.2f, 13.5f, 4.6f)
                lineTo(20.6f, 17.2f)
                quadTo(21.9f, 19.6f, 19.2f, 19.6f)
                lineTo(4.8f, 19.6f)
                quadTo(2.1f, 19.6f, 3.4f, 17.2f)
                close()
                moveTo(12f, 9.2f); lineTo(12f, 13.4f)
            }
            solid {
                moveTo(12f, 15.4f)
                arcTo(1.05f, 1.05f, 0f, true, true, 11.99f, 15.4f)
                close()
            }
        }
    }

    /** 灵感：一只灯泡，底下两道灯座。 */
    val Bulb by lazy {
        glyph("Bulb") {
            trace {
                moveTo(9.2f, 15.5f)
                quadTo(9.2f, 13.6f, 7.9f, 12.4f)
                quadTo(6f, 10.6f, 6f, 9.2f)
                quadTo(6f, 3.5f, 12f, 3.5f)
                quadTo(18f, 3.5f, 18f, 9.2f)
                quadTo(18f, 10.6f, 16.1f, 12.4f)
                quadTo(14.8f, 13.6f, 14.8f, 15.5f)
                close()
                moveTo(9.5f, 18.2f); lineTo(14.5f, 18.2f)
                moveTo(10.5f, 20.8f); lineTo(13.5f, 20.8f)
            }
        }
    }

    /** 改名：一行字的底线，上面一道竖着的光标。 */
    val Rename by lazy {
        glyph("Rename", autoMirror = true) {
            trace {
                moveTo(4.5f, 8f); lineTo(11.5f, 8f)
                moveTo(8f, 8f); lineTo(8f, 16f)
                moveTo(16.5f, 5f); lineTo(16.5f, 19f)
                moveTo(14.5f, 5f); lineTo(18.5f, 5f)
                moveTo(14.5f, 19f); lineTo(18.5f, 19f)
                moveTo(4.5f, 19.5f); lineTo(12f, 19.5f)
            }
        }
    }

    /** 不变量、承接边界：一把挂锁，锁梁是半圆、锁身圆角方块，中间一道锁孔。 */
    val Lock by lazy {
        glyph("Lock") {
            trace {
                moveTo(8f, 10.5f); lineTo(8f, 8f)
                arcTo(4f, 4f, 0f, false, true, 16f, 8f)
                lineTo(16f, 10.5f)
                moveTo(7f, 10.5f); lineTo(17f, 10.5f)
                quadTo(18.5f, 10.5f, 18.5f, 12f)
                lineTo(18.5f, 18.5f); quadTo(18.5f, 20f, 17f, 20f)
                lineTo(7f, 20f); quadTo(5.5f, 20f, 5.5f, 18.5f)
                lineTo(5.5f, 12f); quadTo(5.5f, 10.5f, 7f, 10.5f)
                close()
                moveTo(12f, 14f); lineTo(12f, 16.5f)
            }
        }
    }

    /** 硬性设定（年代、地理、势力）：一张三折的地图，折痕两道。 */
    val MapFold by lazy {
        glyph("MapFold") {
            trace {
                moveTo(3.5f, 6.5f); lineTo(9f, 4.5f); lineTo(15f, 6.5f); lineTo(20.5f, 4.5f)
                lineTo(20.5f, 17.5f); lineTo(15f, 19.5f); lineTo(9f, 17.5f); lineTo(3.5f, 19.5f)
                close()
                moveTo(9f, 4.5f); lineTo(9f, 17.5f)
                moveTo(15f, 6.5f); lineTo(15f, 19.5f)
            }
        }
    }

    /** 称谓与语气：一个说话的气泡，左下一个小尾巴，里面两行字。 */
    val Chat by lazy {
        glyph("Chat", autoMirror = true) {
            trace {
                moveTo(6.5f, 4.5f); lineTo(17.5f, 4.5f)
                quadTo(20f, 4.5f, 20f, 7f)
                lineTo(20f, 13f); quadTo(20f, 15.5f, 17.5f, 15.5f)
                lineTo(10f, 15.5f); lineTo(6f, 19.5f); lineTo(6f, 15.5f)
                quadTo(4f, 15.2f, 4f, 13f)
                lineTo(4f, 7f); quadTo(4f, 4.5f, 6.5f, 4.5f)
                close()
                moveTo(8f, 8.5f); lineTo(16f, 8.5f)
                moveTo(8f, 11.8f); lineTo(13f, 11.8f)
            }
        }
    }

    /** 推进的线：两条并行的波浪线，一条在上、一条在下。 */
    val Threads by lazy {
        glyph("Threads") {
            trace {
                moveTo(3.5f, 9f)
                curveTo(6.5f, 5f, 9f, 13f, 12f, 9f)
                curveTo(15f, 5f, 17.5f, 13f, 20.5f, 9f)
                moveTo(3.5f, 16f)
                curveTo(6.5f, 12f, 9f, 20f, 12f, 16f)
                curveTo(15f, 12f, 17.5f, 20f, 20.5f, 16f)
            }
        }
    }
}
