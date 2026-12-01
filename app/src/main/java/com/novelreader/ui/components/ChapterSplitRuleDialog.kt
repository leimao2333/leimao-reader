package com.novelreader.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.novelreader.core.local.ChapterSplitRules

/**
 * 本地 TXT 分章规则选择对话框（v1.9.8.0）。
 *
 * 本地书导入此前只有一套自动识别，排版特殊（`【第1章】`、纯数字编号、`***` 分隔）
 * 就会整本一章。这里把内置规则列出来给用户选，并允许输入自定义正则。
 *
 * @param ruleId 当前选中的规则 id（一般是上次用过的）
 * @param customPattern 上次输入的自定义正则
 * @param onConfirm 确认时回调（选中的规则 id, 自定义正则）
 */
@Composable
fun ChapterSplitRuleDialog(
    ruleId: String,
    customPattern: String,
    onDismiss: () -> Unit,
    onConfirm: (ruleId: String, customPattern: String) -> Unit,
    title: String = "选择分章规则",
    confirmText: String = "开始导入",
) {
    var selected by remember(ruleId) { mutableStateOf(ruleId) }
    var pattern by remember(customPattern) { mutableStateOf(customPattern) }

    val customValid = ChapterSplitRules.isValidPattern(pattern)
    val confirmEnabled = selected != ChapterSplitRules.CUSTOM || customValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "规则命中哪一行，哪一行就是章节标题；切不出来会自动回退到智能识别。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                ChapterSplitRules.BUILTIN.forEach { rule ->
                    RuleRow(
                        selected = selected == rule.id,
                        name = rule.name,
                        hint = rule.pattern.takeIf { it.isNotBlank() },
                        onClick = { selected = rule.id },
                    )
                }
                RuleRow(
                    selected = selected == ChapterSplitRules.CUSTOM,
                    name = "自定义正则",
                    hint = null,
                    onClick = { selected = ChapterSplitRules.CUSTOM },
                )
                if (selected == ChapterSplitRules.CUSTOM) {
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, end = 4.dp, bottom = 4.dp),
                        label = { Text("每行匹配的正则") },
                        placeholder = { Text("""^\s*第\s*\d+\s*章""") },
                        isError = pattern.isNotBlank() && !customValid,
                        supportingText = {
                            Text(
                                when {
                                    pattern.isBlank() -> """例：^\s*【?第[0-9一二三四五六七八九十]+[章节]"""
                                    customValid -> "正则合法"
                                    else -> "正则语法不合法"
                                },
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        selected,
                        if (selected == ChapterSplitRules.CUSTOM) pattern.trim() else "",
                    )
                },
                enabled = confirmEnabled,
            ) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun RuleRow(
    selected: Boolean,
    name: String,
    hint: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
