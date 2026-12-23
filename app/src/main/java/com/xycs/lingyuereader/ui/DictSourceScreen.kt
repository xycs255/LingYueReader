package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.DictionaryModel
import com.xycs.lingyuereader.dict.DictKey
import com.xycs.lingyuereader.dict.FollowSource
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 接口盒子、天聚数行：填自己申请的密钥，存下后拿一个词试查。 */
@Composable
fun DictSourceScreen(vm: AppViewModel, sourceId: String) {
    val source = FollowSource.of(sourceId)?.takeIf { it.keyed } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = remember(source) { vm.dictionaries.keys.value[source] ?: DictKey() }
    var id by rememberSaveable(source) { mutableStateOf(saved.id) }
    var key by rememberSaveable(source) { mutableStateOf(saved.key) }
    var show by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf(false) }
    // 试查过了：空串是通了，否则是原因。
    var result by remember { mutableStateOf<String?>(null) }
    val site = if (source == FollowSource.APIHZ) "https://www.apihz.cn" else "https://www.tianapi.com"

    SubPageScaffold(title = source.label, onBack = { vm.back() }, snackbar = rememberAppMessages(vm)) { padding ->
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            overscrollEffect = null,
        ) {
            item {
                Column(Modifier.padding(horizontal = Spacing.Page), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        if (source == FollowSource.APIHZ) "国内的接口网站，能查词语、汉字、成语和典故。要用你自己的账号，灵阅不带公用的 Key。"
                        else "国内的接口网站，有一部汉语词典。要用你自己的账号，灵阅不带公用的 Key。",
                        color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine,
                    )
                    if (source.needsId) GroupedTextField(
                        id, { id = it.trim(); result = null }, Modifier.fillMaxWidth(), label = "用户 ID", singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    GroupedTextField(
                        key, { key = it.trim(); result = null }, Modifier.fillMaxWidth(), label = "Key", singleLine = true,
                        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = { if (key.isNotEmpty()) TextAction(if (show) "隐藏" else "显示", { show = !show }) },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val now = DictKey(id, key)
                        PillButton(if (trying) "正在试查……" else "保存并试查", {
                            vm.dictionaries.saveKey(source, now)
                            trying = true
                            result = null
                            scope.launch {
                                try {
                                    result = vm.dictionaries.tryKey(source, now).orEmpty()
                                } finally {
                                    trying = false
                                }
                            }
                        }, style = PillStyle.Filled, enabled = now.complete(source) && !trying)
                        if (result?.isEmpty() == true) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(LingYueIcons.Check, contentDescription = null, tint = c.tint, modifier = Modifier.size(18.dp))
                            Text("通了，查到“${DictionaryModel.SAMPLE}”", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                        }
                    }
                    result?.takeIf { it.isNotEmpty() }?.let { ErrorText("已保存，但没试通：$it") }
                }
                PlainSection(Modifier.padding(top = 20.dp), rule = true) {
                    row { NavRow("还没有账号", subtitle = if (source == FollowSource.APIHZ) "在浏览器里打开官网注册，要手机验证码" else "在浏览器里打开官网注册并实名，再申请“汉语词典”接口") { openUrl(context, site) } }
                    row { Fact(if (source == FollowSource.APIHZ) "每分钟最多 10 次" else "免费用户每天 100 次", "超了会提示，过一会儿再查") }
                    row { Fact("Key 只存在这台手机上", "只发给${source.label}，不进备份") }
                    row { Fact("词条来源它没有说明", "对不上时以别的词典为准") }
                }
                if (saved.key.isNotEmpty() || key.isNotEmpty() || id.isNotEmpty()) {
                    PlainSection(Modifier.padding(top = 8.dp)) {
                        row {
                            ActionRow(if (source.needsId) "清掉 ID 和 Key" else "清掉 Key", destructive = true) {
                                id = ""
                                key = ""
                                result = null
                                vm.dictionaries.saveKey(source, DictKey())
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 一条说明：一行标题、一行小字。 */
@Composable
private fun Fact(title: String, detail: String) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
        Text(detail, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
}
