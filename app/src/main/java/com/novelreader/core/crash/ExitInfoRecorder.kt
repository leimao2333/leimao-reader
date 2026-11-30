package com.novelreader.core.crash

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.InputStream

/**
 * 把系统记录的「上一次进程是怎么死的」落盘到外部目录（v1.9.7.0）。
 *
 * 为什么需要它：release 包既不是 debuggable（`run-as` 被拒）也没有 root，
 * 应用自己的 `files/crash/` 读不出来；而 [CrashHandler] 只能接住 Java 层未捕获异常，
 * **接不到 ANR 和 native 崩溃** —— 这两类正是「用着用着突然回桌面」的常见形态。
 *
 * 系统其实替我们留了记录（Android 11+ 的 [ApplicationExitInfo]），连 ANR 的
 * 主线程堆栈都能读（`traceInputStream`），只是默认只能从 `dumpsys` 看摘要。
 * 这里在每次启动时把新出现的记录抄到 `Android/data/<pkg>/files/crash/`，
 * `adb pull` 就能直接取走，不用 root、不用 debuggable。
 *
 * 只抄「比上次抄过的时间更新」的那几条，重复启动不会刷屏。
 */
object ExitInfoRecorder {

    private const val TAG = "ExitInfoRecorder"
    private const val LAST_TS = ".last_exit_ts"

    fun record(context: Context) {
        // ApplicationExitInfo 是 API 30 才有的；低版本直接跳过（那边仍只有 CrashHandler）
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val infos: List<ApplicationExitInfo> = historicalInfos(am)
            Log.i(TAG, "sdk=${Build.VERSION.SDK_INT} 历史退出记录 ${infos.size} 条")
            if (infos.isEmpty()) return

            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "crash")
            if (!dir.exists()) dir.mkdirs()
            val lastSeen = File(dir, LAST_TS).takeIf { it.exists() }
                ?.readText()?.trim()?.toLongOrNull() ?: 0L

            var newest = lastSeen
            for (info in infos) {
                // 不必再按包名过滤：getHistoricalProcessExitInfos() 本身就只返回调用方
                // 自己的记录（系统限制），拿到的天然是本应用的
                if (info.timestamp <= lastSeen) continue
                // 用户主动划掉 / 任务被移除这类正常退出不用记
                if (info.reason != ApplicationExitInfo.REASON_CRASH &&
                    info.reason != ApplicationExitInfo.REASON_CRASH_NATIVE &&
                    info.reason != ApplicationExitInfo.REASON_ANR &&
                    info.reason != ApplicationExitInfo.REASON_LOW_MEMORY
                ) continue

                val reasonText = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    else -> "REASON_${info.reason}"
                }
                val target = File(dir, "exit-${info.timestamp}-$reasonText.txt")
                runCatching {
                    val writer = target.bufferedWriter()
                    try {
                        writer.write("timestamp=${info.timestamp}\n")
                        writer.write("reason=$reasonText\n")
                        writer.write("description=${info.description}\n")
                        writer.write("importance=${info.importance}\n")
                        writer.write("pss=${info.pss}kb rss=${info.rss}kb\n")
                        writer.write("--- trace ---\n")
                        // ANR 的主线程栈就在这里面（系统给的是 /data/anr 的那份文本）
                        val trace: InputStream? = info.traceInputStream
                        trace?.use { input ->
                            input.bufferedReader().copyTo(writer)
                        }
                    } finally {
                        writer.close()
                    }
                    Log.i(TAG, "已记录退出信息：${target.name}")
                }
                newest = maxOf(newest, info.timestamp)
            }
            if (newest > lastSeen) File(dir, LAST_TS).writeText(newest.toString())
        }.onFailure {
            Log.w(TAG, "记录退出信息失败", it)
        }
    }

    /**
     * 取历史退出记录。
     *
     * 用反射而不是直接调 `getHistoricalProcessExitInfos()`：该方法在部分 SDK 存根上
     * 解析不到（编译期 Unresolved reference），反射调用最稳，返回值再按类型过滤。
     */
    private fun historicalInfos(am: ActivityManager): List<ApplicationExitInfo> {
        // 不写死方法名：不同 ROM / API 级别上这个接口的签名有差异（实测 Android 14 上
        // 无参的 getHistoricalProcessExitInfos 直接 NoSuchMethod），先扫一遍再挑无参的那个
        val candidates = ActivityManager::class.java.methods
            .filter { it.name.contains("ExitInfo") && !it.name.contains("set") }
        Log.i(TAG, "候选方法: " + candidates.joinToString { "${it.name}/${it.parameterCount}" })
        val method = candidates.firstOrNull { it.parameterCount == 0 } ?: return emptyList()
        val raw = runCatching { method.invoke(am) }
            .onFailure { Log.w(TAG, "反射 ${method.name} 失败", it) }
            .getOrNull() ?: return emptyList()
        val list = raw as? List<*> ?: return emptyList()
        return list.filterIsInstance<ApplicationExitInfo>()
    }
}
