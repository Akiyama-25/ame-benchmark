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
    private val targetQuery = "Apollo TJ.hangneil"
    private val targetTitleKeyword = "Apollo"

    private data class CpuSnapshot(
        val pid: Int,
        val utimeTicks: Long,
        val stimeTicks: Long,
        val wallTimeMs: Long
    )

    private fun prepareAndLaunchApp(device: UiDevice) {
        runCatching {
            device.executeShellCommand("pm grant $packageName android.permission.POST_NOTIFICATIONS")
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
        val msOut = runCatching {
            device.executeShellCommand("dumpsys media_session")
        }.getOrDefault("")
        val idx = msOut.indexOf(packageName)
        if (idx >= 0) {
            val slice = msOut.substring(idx, minOf(msOut.length, idx + 2000))
            if (slice.contains("state=3") || slice.contains("state=PLAYING") || slice.contains("STATE_PLAYING")) {
                return true
            }
        }
        val audioOut = runCatching {
            device.executeShellCommand("dumpsys audio")
        }.getOrDefault("")
        if (audioOut.contains(packageName) && audioOut.contains("state:started")) {
            return true
        }
        // 兜底：若已在播放页且显示暂停按钮或目标曲目标题
        return device.findObject(By.descContains("暂停")) != null
    }

    /**
     * 通过内置搜索页精准点播 "Apollo - TJ.hangneil"，确保 Baseline 与 Candidate 播放完全一致的曲目，
     * 并进入全屏播放页（真实音频解码 + 模糊封面 + 实时歌词）。
     */
    private fun startTargetTrackPlayback(device: UiDevice): Boolean {
        if (isAudioPlaying(device)) {
            device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
            Thread.sleep(1_500)
            return true
        }

        // 1. 点击顶栏搜索按钮
        val searchBtn = device.wait(Until.findObject(By.desc("搜索")), 4_000)
        if (searchBtn == null) {
            Log.w(logTag, "Search button not found (may already be on player/search screen)")
            device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
            Thread.sleep(1_200)
            return isAudioPlaying(device)
        }
        searchBtn.click()
        Thread.sleep(1_200)

        // 2. 在搜索框输入 "Apollo TJ.hangneil" 并提交搜索
        val edit = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 4_000)
        if (edit != null) {
            edit.click()
            Thread.sleep(400)
            edit.text = targetQuery
            Thread.sleep(500)
            device.pressEnter()
        } else {
            device.executeShellCommand("input text Apollo%sTJ.hangneil")
            Thread.sleep(400)
            device.pressEnter()
        }
        Thread.sleep(3_500)

        // 3. 切到“单曲”标签页，精准查找并点击 "Apollo" 结果行（排除顶部搜索输入框）
        clickFirstText(device, listOf("单曲"), 3_000)
        Thread.sleep(3_000)

        val minResultTop = (device.displayHeight * 0.18).toInt()
        val matchingTrack = device.findObjects(By.textContains(targetTitleKeyword))
            .firstOrNull { node ->
                node.className != "android.widget.EditText" &&
                    node.visibleBounds.top >= minResultTop
            }

        if (matchingTrack != null) {
            Log.i(logTag, "Clicking matched track: ${matchingTrack.text} at ${matchingTrack.visibleBounds}")
            matchingTrack.click()
            for (waitStep in 0 until 7) {
                Thread.sleep(1_000)
                if (isAudioPlaying(device)) break
            }
        } else {
            // 兜底点击单曲列表第一行
            val w = device.displayWidth
            val h = device.displayHeight
            device.click(w / 2, (h * 0.28).toInt())
            for (waitStep in 0 until 7) {
                Thread.sleep(1_000)
                if (isAudioPlaying(device)) break
            }
        }

        // 4. 拉起全屏播放页（带封面模糊背景与实时歌词）
        device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
        Thread.sleep(2_000)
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

    private fun beginCollectors(device: UiDevice) {
        runCatching {
            device.executeShellCommand("dumpsys battery unplug")
            device.executeShellCommand("dumpsys batterystats --reset")
            device.executeShellCommand("dumpsys gfxinfo $packageName reset")
        }
    }

    private fun endAndLogCollectors(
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

        runCatching {
            device.executeShellCommand("dumpsys battery reset")
        }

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
     * 场景 1：精准搜索点播 "Apollo - TJ.hangneil" → 全屏播放页（25 秒 × 2 轮）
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
                playbackActive = startTargetTrackPlayback(device)
            }
        ) {
            iter += 1
            beginCollectors(device)
            val startCpu = readCpuSnapshot(device)
            val w = device.displayWidth
            val h = device.displayHeight
            Thread.sleep(10_000)
            device.swipe(w / 2, (h * 0.62).toInt(), w / 2, (h * 0.45).toInt(), 20)
            Thread.sleep(15_000)
            val endCpu = readCpuSnapshot(device)
            val playingAtEnd = isAudioPlaying(device) || playbackActive
            endAndLogCollectors(device, "playbackLyricsPowerAndFrames", iter, startCpu, endCpu, playingAtEnd)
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
            beginCollectors(device)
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
            endAndLogCollectors(device, "uiInteractionPowerAndFrames", iter, startCpu, endCpu, false)
        }
    }
}
