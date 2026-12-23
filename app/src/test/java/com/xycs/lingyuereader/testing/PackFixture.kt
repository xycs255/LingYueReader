package com.xycs.lingyuereader.testing

import com.xycs.lingyuereader.dict.DictPack
import com.xycs.lingyuereader.dict.DictPackFiles
import com.xycs.lingyuereader.dict.DictPacks
import java.io.File

/** 几条假的词典数据，摆成下载装好的样子（files/dict-packs/<id>/）。 */
object PackFixture {
    /** 列：别的写法、词头、繁体、拼音、义项（词性␟范围␟释义）…… */
    val WIKTIONARY = listOf(
        "踌躕 躊躇\t踌躇\t躊躇\tchóuchú\t动\u001f\u001f徘徊\t动\u001f\u001f犹豫；反复思量\t形\u001f\u001f从容自得\t形\u001f\u001f忐忑不安",
        "\t灯花\t\tdēnghuā\t名\u001f\u001f灯芯烧完结成的花状物",
    )

    val MOE = listOf(
        moe("躊躇", "踌躇", "chóu chú", "1.猶豫不決。唐．白居易〈長恨歌〉：「天旋地轉迴龍馭，到此躊躇不能去。」\\n2.自得的樣子。《儒林外史》第五二回：「只管獨自坐著躊躇。」", "躑躅、踟躕", "堅決、果斷"),
        moe("頷首", "颔首", "hàn shǒu", "點頭以示准許。宋．歐陽修〈贈杜默〉詩：「先生頷首遣，教以勿驕矜。」"),
        moe("行", "", "xìng", "[名]\\n行為舉止。如：「品行」、「操行」。", order = "2"),
        moe("行", "", "xíng", "[動]\\n1.走、走路。如：「直行」。\\n2.往。", order = "1"),
        moe("多如牛毛", "", "duō rú niú máo", "語本《北史．文苑傳．序》：「學者如牛毛，成者如麟角。」形容非常多。如：「新頒布的工作細則，多如牛毛。」"),
    )

    private fun moe(name: String, simple: String, pinyin: String, definition: String, similar: String = "", opposite: String = "", order: String = "0") =
        listOf(simple, name, "", "", "", "", "", order, "", "", "", pinyin, "", similar, opposite, definition).joinToString("\t")

    fun install(root: File, pack: DictPack, lines: List<String>, version: String = pack.version) {
        val dir = File(root, pack.id).apply { deleteRecursively(); mkdirs() }
        File(dir, "body.txt").writeText(lines.joinToString("") { it + "\n" })
        File(dir, "note.txt").writeText("出处和授权\n")
        DictPackFiles.buildIndex(File(dir, "body.txt"), File(dir, "index.tsv"))
        File(dir, "version").writeText(version)
    }

    fun installBoth(root: File) {
        install(root, DictPacks.WIKTIONARY, WIKTIONARY)
        install(root, DictPacks.MOE, MOE)
    }
}
