package Akari.NCM.player.benchmark

import android.util.Log
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PowerBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    private val packageName = "Akari.NCM.player"
    private val mainActivityComponent = "Akari.NCM.player/.MainActivity"
    private val logTag = "AME_BENCH_STATS"

    private data class CpuSnapshot(
        val pid: Int,
        val utimeTicks: Long,
        val stimeTicks: Long,
        val wallTimeMs: Long
    )

    private fun prepareAndLaunchApp(device: UiDevice) {
        runCatching {
            device.executeShellCommand("pm grant $packageName android.permission.POST_NOTIFICATIONS")
            device.executeShellCommand("pm grant $packageName android.permission.READ_MEDIA_AUDIO")
        }
        // 确保不会卡在系统文件选择器等其他 Activity 上
        if (device.currentPackageName == "com.google.android.documentsui") {
            device.pressBack()
            Thread.sleep(600)
        }
        device.executeShellCommand("am start -W -n $mainActivityComponent")
        device.wait(Until.hasObject(By.pkg(packageName).depth(0)), 10_000)
        device.waitForIdle()
    }

    private fun clickFirstText(device: UiDevice, candidates: List<String>, timeoutMs: Long = 2_500): Boolean {
        for (text in candidates) {
            val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
                ?: device.findObject(By.textContains(text))
            if (obj != null && obj.isEnabled) {
                obj.click()
                device.waitForIdle()
                return true
            }
        }
        return false
    }

    private fun isAudioPlaying(device: UiDevice): Boolean {
        val out = runCatching {
            device.executeShellCommand("dumpsys media_session")
        }.getOrDefault("")
        val idx = out.indexOf(packageName)
        if (idx < 0) return false
        val slice = out.substring(idx, minOf(out.length, idx + 1500))
        return slice.contains("state=3") || slice.contains("STATE_PLAYING")
    }

    private fun authorizeAmeBenchFolderViaSaf(device: UiDevice): Boolean {
        Thread.sleep(1_500)
        // 情况 A：根目录已直接可见 AmeBench
        val existing = device.findObject(By.text("AmeBench"))
        if (existing != null) {
            existing.click()
            Thread.sleep(1_200)
            if (clickFirstText(device, listOf("使用此文件夹", "USE THIS FOLDER", "Use this folder"), 3_000)) {
                Thread.sleep(1_000)
                clickFirstText(device, listOf("允许", "ALLOW", "Allow"), 3_000)
                Thread.sleep(2_000)
                return true
            }
        }

        // 情况 B：Android 16 FTL ExternalStorageProvider 隐藏了根目录既有文件夹 -> 直接点“新建文件夹”创建 AmeBench
        if (clickFirstText(device, listOf("新建文件夹", "New folder", "NEW FOLDER"), 3_000)) {
            Thread.sleep(1_000)
            val edit = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 3_000)
            if (edit != null) {
                edit.text = "AmeBench"
                Thread.sleep(500)
                clickFirstText(device, listOf("确定", "OK", "创建", "Create"), 3_000)
                Thread.sleep(1_500)
                if (clickFirstText(device, listOf("使用此文件夹", "USE THIS FOLDER", "Use this folder"), 3_000)) {
                    Thread.sleep(1_000)
                    clickFirstText(device, listOf("允许", "ALLOW", "Allow"), 3_000)
                    Thread.sleep(2_000)
                    return true
                }
            }
        }

        // 失败则退出 DocumentsUI，绝不阻塞在文件选择器上
        repeat(3) {
            if (device.currentPackageName == "com.google.android.documentsui") {
                device.pressBack()
                Thread.sleep(500)
            }
        }
        return false
    }

    private fun copyBenchMediaToAuthorizedDir(device: UiDevice) {
        val files = listOf("bench_track.wav", "bench_track.lrc", "bench_track.png")
        for (name in files) {
            runCatching {
                device.executeShellCommand("cp /sdcard/Download/AmeBench/$name /sdcard/AmeBench/$name")
            }
        }
    }

    private fun ensureLocalTrackImportedAndPlaying(device: UiDevice): Boolean {
        if (isAudioPlaying(device)) {
            device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
            Thread.sleep(1_500)
            return true
        }

        // 先看歌单页是否已有“本地扫描文件夹”
        clickFirstText(device, listOf("歌单"), 2_000)
        Thread.sleep(800)
        var folderPlaylist = device.wait(Until.findObject(By.text("本地扫描文件夹")), 1_500)

        if (folderPlaylist == null) {
            val settingsBtn = device.wait(Until.findObject(By.desc("设置")), 3_000)
            if (settingsBtn != null) {
                settingsBtn.click()
                Thread.sleep(1_000)
                if (clickFirstText(device, listOf("本地音乐"), 3_000)) {
                    Thread.sleep(800)
                    if (clickFirstText(device, listOf("添加本地文件夹"), 3_000)) {
                        val authorized = authorizeAmeBenchFolderViaSaf(device)
                        if (authorized) {
                            copyBenchMediaToAuthorizedDir(device)
                            Thread.sleep(800)
                            clickFirstText(device, listOf("重新扫描本地文件"), 3_000)
                            Thread.sleep(3_000)
                        }
                    }
                }
            }
            // 返回主界面
            repeat(3) {
                if (device.findObject(By.text("歌单")) == null) {
                    device.pressBack()
                    Thread.sleep(600)
                }
            }
            clickFirstText(device, listOf("歌单"), 2_500)
            Thread.sleep(1_500)
            folderPlaylist = device.wait(Until.findObject(By.text("本地扫描文件夹")), 4_000)
        }

        if (folderPlaylist != null) {
            folderPlaylist.click()
            Thread.sleep(1_200)
            val track = device.wait(Until.findObject(By.textContains("bench_track")), 3_000)
                ?: device.findObject(By.textContains("Ame Benchmark"))
            if (track != null) {
                track.click()
                Thread.sleep(2_000)
            }
        }

        // 打开播放页
        device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
        Thread.sleep(1_500)

        // 尝试点击歌词区域展开全屏逐字歌词
        val lyricTrigger = device.findObject(By.textContains("Ame Player"))
            ?: device.findObject(By.textContains("Benchmark"))
            ?: device.findObject(By.textContains("Testing"))
        lyricTrigger?.click()
        Thread.sleep(800)

        return isAudioPlaying(device)
    }

    private fun readCpuSnapshot(device: UiDevice): CpuSnapshot {
        val now = System.currentTimeMillis()
        val pidStr = runCatching {
            device.executeShellCommand("pidof -s $packageName").trim()
        }.getOrDefault("")
        val pid = pidStr.toIntOrNull() ?: return CpuSnapshot(-1, 0L, 0L, now)
        val stat = runCatching {
            device.executeShellCommand("cat /proc/$pid/stat").trim()
        }.getOrDefault("")
        val closeParen = stat.lastIndexOf(')')
        if (closeParen < 0 || closeParen + 2 >= stat.length) {
            return CpuSnapshot(pid, 0L, 0L, now)
        }
        val fields = stat.substring(closeParen + 2).trim().split(Regex("\\s+"))
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: 0L
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: 0L
        return CpuSnapshot(pid, utime, stime, now)
    }

    private fun parseDurationMs(text: String): Double {
        var total = 0.0
        val regex = Regex("(\\d+(?:\\.\\d+)?)\\s*(h|m|s|ms)\\b")
        for (m in regex.findAll(text)) {
            val v = m.groupValues[1].toDoubleOrNull() ?: 0.0
            total += when (m.groupValues[2]) {
                "h" -> v * 3_600_000.0
                "m" -> v * 60_000.0
                "s" -> v * 1_000.0
                else -> v
            }
        }
        return total
    }

    private fun resetCollectors(device: UiDevice) {
        runCatching {
            device.executeShellCommand("dumpsys batterystats --reset")
            device.executeShellCommand("dumpsys gfxinfo $packageName reset")
        }
    }

    private fun logCollectedMetrics(
        device: UiDevice,
        scenario: String,
        iter: Int,
        startCpu: CpuSnapshot,
        endCpu: CpuSnapshot,
        playbackActive: Boolean
    ) {
        val wallMs = (endCpu.wallTimeMs - startCpu.wallTimeMs).coerceAtLeast(1L)
        val samePid = startCpu.pid > 0 && startCpu.pid == endCpu.pid
        val utimeMs = if (samePid) (endCpu.utimeTicks - startCpu.utimeTicks).coerceAtLeast(0L) * 10L else -1L
        val stimeMs = if (samePid) (endCpu.stimeTicks - startCpu.stimeTicks).coerceAtLeast(0L) * 10L else -1L
        val totalCpuMs = if (samePid) utimeMs + stimeMs else -1L
        val cpuPct = if (samePid) (totalCpuMs * 100.0 / wallMs) else -1.0

        val bsOut = runCatching {
            device.executeShellCommand("dumpsys batterystats $packageName")
        }.getOrDefault("")
        val gfxOut = runCatching {
            device.executeShellCommand("dumpsys gfxinfo $packageName")
        }.getOrDefault("")

        val bsPowerMah = Regex("Uid\\s+u\\d+a\\d+\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)\\s*\\(")
            .find(bsOut)?.groupValues?.get(1)?.toDoubleOrNull() ?: -1.0

        var bsCpuUserMs = -1.0
        var bsCpuSysMs = -1.0
        val mCpu1 = Regex("Total cpu time:\\s*u=([^\\n]+?)\\s+s=([^\\n]+)").find(bsOut)
        if (mCpu1 != null) {
            bsCpuUserMs = parseDurationMs(mCpu1.groupValues[1])
            bsCpuSysMs = parseDurationMs(mCpu1.groupValues[2])
        } else {
            val mCpu2 = Regex("CPU:\\s*([^\\n+]+?)\\s+usr\\s*\\+\\s*([^\\n]+?)\\s+krn").find(bsOut)
            if (mCpu2 != null) {
                bsCpuUserMs = parseDurationMs(mCpu2.groupValues[1])
                bsCpuSysMs = parseDurationMs(mCpu2.groupValues[2])
            }
        }
        val bsCpuTotalMs = if (bsCpuUserMs >= 0 && bsCpuSysMs >= 0) bsCpuUserMs + bsCpuSysMs else -1.0

        val bsAudioMs = Regex("(?m)^\\s*Audio:\\s*([^\\n]+?)\\s+realtime")
            .find(bsOut)?.groupValues?.get(1)?.let { parseDurationMs(it) } ?: -1.0

        val bsWakelockMs = Regex("Total wake lock time:\\s*([^\\n]+)")
            .find(bsOut)?.groupValues?.get(1)?.let { parseDurationMs(it) }
            ?: run {
                val matches = Regex("Wake lock [^:]+:\\s*([^\\n]+?)\\s+partial").findAll(bsOut).toList()
                if (matches.isNotEmpty()) matches.sumOf { parseDurationMs(it.groupValues[1]) } else -1.0
            }

        val gfxTotalFrames = Regex("Total frames rendered:\\s*(\\d+)")
            .find(gfxOut)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val gfxJankyPct = Regex("Janky frames:\\s*\\d+\\s*\\(([0-9.]+)%\\)")
            .find(gfxOut)?.groupValues?.get(1)?.toDoubleOrNull() ?: -1.0

        val jsonLine = "{" +
            "\"scenario\":\"$scenario\"," +
            "\"iteration\":$iter," +
            "\"pid\":${endCpu.pid}," +
            "\"samePid\":$samePid," +
            "\"playbackActive\":$playbackActive," +
            "\"wallMs\":$wallMs," +
            "\"procUtimeMs\":$utimeMs," +
            "\"procStimeMs\":$stimeMs," +
            "\"procTotalCpuMs\":$totalCpuMs," +
            "\"procCpuPercent\":${"%.2f".format(cpuPct)}," +
            "\"bsPowerMah\":${"%.4f".format(bsPowerMah)}," +
            "\"bsCpuTotalMs\":${"%.1f".format(bsCpuTotalMs)}," +
            "\"bsAudioMs\":${"%.1f".format(bsAudioMs)}," +
            "\"bsWakelockMs\":${"%.1f".format(bsWakelockMs)}," +
            "\"gfxTotalFrames\":$gfxTotalFrames," +
            "\"gfxJankyPct\":${"%.2f".format(gfxJankyPct)}" +
            "}"
        Log.i(logTag, jsonLine)
    }

    /**
     * 场景 1：播放页真实音频播放 + 逐字歌词 + 模糊封面（25 秒 × 2 轮）
     */
    @Test
    fun playbackLyricsPowerAndFrames() {
        var iter = 0
        var playbackActive = false
        benchmarkRule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 2,
            setupBlock = {
                prepareAndLaunchApp(device)
                playbackActive = ensureLocalTrackImportedAndPlaying(device)
            }
        ) {
            iter += 1
            resetCollectors(device)
            val startCpu = readCpuSnapshot(device)
            // 播放 25 秒，期间轻滑歌词/页面一次确保即使未触发播放也有帧样本不报错
            val w = device.displayWidth
            val h = device.displayHeight
            Thread.sleep(10_000)
            device.swipe(w / 2, (h * 0.65).toInt(), w / 2, (h * 0.45).toInt(), 20)
            Thread.sleep(15_000)
            val endCpu = readCpuSnapshot(device)
            val playingAtEnd = isAudioPlaying(device) || playbackActive
            logCollectedMetrics(device, "playbackLyricsPowerAndFrames", iter, startCpu, endCpu, playingAtEnd)
        }
    }

    /**
     * 场景 2：首页滑动交互 + 空载渲染（16 秒 × 2 轮）
     */
    @Test
    fun uiInteractionPowerAndFrames() {
        var iter = 0
        benchmarkRule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 2,
            setupBlock = {
                pressHome()
                prepareAndLaunchApp(device)
            }
        ) {
            iter += 1
            resetCollectors(device)
            val startCpu = readCpuSnapshot(device)
            val w = device.displayWidth
            val h = device.displayHeight
            repeat(3) {
                device.swipe(w / 2, (h * 0.72).toInt(), w / 2, (h * 0.28).toInt(), 20)
                Thread.sleep(2_000)
                device.swipe(w / 2, (h * 0.28).toInt(), w / 2, (h * 0.72).toInt(), 20)
                Thread.sleep(2_000)
            }
            Thread.sleep(4_000)
            val endCpu = readCpuSnapshot(device)
            logCollectedMetrics(device, "uiInteractionPowerAndFrames", iter, startCpu, endCpu, false)
        }
    }
}
