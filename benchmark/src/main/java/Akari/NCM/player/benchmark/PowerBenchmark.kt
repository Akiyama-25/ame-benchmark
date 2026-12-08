package Akari.NCM.player.benchmark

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
    private val outputDir = "/sdcard/Download/benchmark"

    private data class CpuSnapshot(
        val pid: Int,
        val utimeTicks: Long,
        val stimeTicks: Long,
        val wallTimeMs: Long
    )

    private fun prepareAndLaunchApp(device: UiDevice) {
        runCatching {
            device.executeShellCommand("mkdir -p $outputDir")
            device.executeShellCommand("pm grant $packageName android.permission.POST_NOTIFICATIONS")
            device.executeShellCommand("pm grant $packageName android.permission.READ_MEDIA_AUDIO")
            // 通知 MediaStore 扫描推送进来的测试音频，方便 DocumentsUI 立即可见
            device.executeShellCommand("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/AmeBench/bench_track.wav")
            device.executeShellCommand("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/AmeBench/bench_track.wav")
        }
        device.executeShellCommand("am start -W -n $mainActivityComponent")
        device.wait(Until.hasObject(By.pkg(packageName).depth(0)), 10_000)
        device.waitForIdle()
    }

    private fun clickFirstText(device: UiDevice, candidates: List<String>, timeoutMs: Long = 2_500): Boolean {
        for (text in candidates) {
            val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
                ?: device.findObject(By.textContains(text))
            if (obj != null) {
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

    private fun navigateSafToAmeBench(device: UiDevice): Boolean {
        // 在 Android DocumentsUI (zh_CN / en) 中选择 AmeBench 目录并授权
        for (step in 0 until 6) {
            Thread.sleep(1_200)
            val benchDir = device.findObject(By.text("AmeBench"))
            if (benchDir != null) {
                benchDir.click()
                Thread.sleep(1_200)
                if (clickFirstText(device, listOf("使用此文件夹", "USE THIS FOLDER", "Use this folder"), 3_000)) {
                    Thread.sleep(1_000)
                    clickFirstText(device, listOf("允许", "ALLOW", "Allow"), 3_000)
                    Thread.sleep(2_500)
                    return true
                }
            }

            // 如果当前已在 Download 或 Music 目录里还没看到 AmeBench，尝试进入子目录
            val downloadDir = device.findObject(By.text("Download"))
                ?: device.findObject(By.text("下载"))
            if (downloadDir != null) {
                downloadDir.click()
                continue
            }
            val musicDir = device.findObject(By.text("Music"))
                ?: device.findObject(By.text("音乐"))
            if (musicDir != null) {
                musicDir.click()
                continue
            }

            // 打开左侧抽屉切换到内部存储或下载目录
            val drawer = device.findObject(By.descContains("显示根目录"))
                ?: device.findObject(By.descContains("Show roots"))
                ?: device.findObject(By.descContains("根目录"))
            if (drawer != null) {
                drawer.click()
                Thread.sleep(1_000)
                val rootItem = device.findObject(By.text("下载"))
                    ?: device.findObject(By.text("Downloads"))
                    ?: device.findObject(By.textContains("Pixel"))
                    ?: device.findObject(By.textContains("内部存储"))
                if (rootItem != null) {
                    rootItem.click()
                    continue
                }
            }
        }
        return false
    }

    private fun ensureLocalTrackImportedAndPlaying(device: UiDevice): Boolean {
        // 若已在播放，直接拉起播放页
        if (isAudioPlaying(device)) {
            device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
            Thread.sleep(1_500)
            return true
        }

        // 先检查歌单页是否已有“本地扫描文件夹”
        clickFirstText(device, listOf("歌单"), 2_000)
        Thread.sleep(800)
        var folderPlaylist = device.wait(Until.findObject(By.text("本地扫描文件夹")), 1_500)

        if (folderPlaylist == null) {
            // 进入设置 -> 本地音乐 -> 添加本地文件夹
            val settingsBtn = device.wait(Until.findObject(By.desc("设置")), 3_000)
            if (settingsBtn != null) {
                settingsBtn.click()
                Thread.sleep(1_000)
                if (clickFirstText(device, listOf("本地音乐"), 3_000)) {
                    Thread.sleep(800)
                    if (clickFirstText(device, listOf("添加本地文件夹"), 3_000)) {
                        navigateSafToAmeBench(device)
                    }
                }
            }
            // 返回主界面并切到歌单页等待扫描完成
            device.executeShellCommand("am start -W -n $mainActivityComponent")
            Thread.sleep(2_500)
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

        // 打开全屏播放页（含模糊封面 + 歌词）
        device.executeShellCommand("am start -n $mainActivityComponent --ez open_player true")
        Thread.sleep(1_500)

        // 尝试点击歌词区域展开全屏逐字歌词
        val lyricTrigger = device.findObject(By.textContains("Ame Player"))
            ?: device.findObject(By.textContains("Benchmark"))
            ?: device.findObject(By.textContains("歌词"))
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
        // fields[0] = state (field 3), so field 14 (utime) is index 11, field 15 (stime) is index 12
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: 0L
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: 0L
        return CpuSnapshot(pid, utime, stime, now)
    }

    private fun resetCollectors(device: UiDevice) {
        runCatching {
            device.executeShellCommand("dumpsys batterystats --reset")
            device.executeShellCommand("dumpsys gfxinfo $packageName reset")
        }
    }

    private fun dumpCollectors(
        device: UiDevice,
        scenario: String,
        iter: Int,
        startCpu: CpuSnapshot,
        endCpu: CpuSnapshot,
        playbackActive: Boolean
    ) {
        val wallMs = (endCpu.wallTimeMs - startCpu.wallTimeMs).coerceAtLeast(1L)
        val samePid = startCpu.pid > 0 && startCpu.pid == endCpu.pid
        // Android USER_HZ = 100 -> 1 tick = 10 ms
        val utimeMs = if (samePid) (endCpu.utimeTicks - startCpu.utimeTicks).coerceAtLeast(0L) * 10L else -1L
        val stimeMs = if (samePid) (endCpu.stimeTicks - startCpu.stimeTicks).coerceAtLeast(0L) * 10L else -1L
        val totalCpuMs = if (samePid) utimeMs + stimeMs else -1L
        val cpuPct = if (samePid) (totalCpuMs * 100.0 / wallMs) else -1.0

        val jsonPayload = """
            {
              "scenario": "$scenario",
              "iteration": $iter,
              "pid": ${endCpu.pid},
              "samePid": $samePid,
              "playbackActive": $playbackActive,
              "wallMs": $wallMs,
              "procUtimeMs": $utimeMs,
              "procStimeMs": $stimeMs,
              "procTotalCpuMs": $totalCpuMs,
              "procCpuPercent": ${"%.2f".format(cpuPct)}
            }
        """.trimIndent()

        runCatching {
            device.executeShellCommand("mkdir -p $outputDir")
            device.executeShellCommand("sh -c 'cat <<\"EOF\" > $outputDir/power_stats_${scenario}_iter${iter}.json\n$jsonPayload\nEOF'")
            device.executeShellCommand("sh -c 'dumpsys batterystats $packageName > $outputDir/batterystats_${scenario}_iter${iter}.txt'")
            device.executeShellCommand("sh -c 'dumpsys gfxinfo $packageName > $outputDir/gfxinfo_${scenario}_iter${iter}.txt'")
        }
    }

    /**
     * 场景 1：播放页真实音频播放 + 逐字歌词 + 模糊封面（25 秒 × 2 轮）
     * 同时采集 FrameTimingMetric、/proc/<pid>/stat CPU 耗时与 dumpsys batterystats UID 统计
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
            Thread.sleep(25_000)
            val endCpu = readCpuSnapshot(device)
            val playingAtEnd = isAudioPlaying(device) || playbackActive
            dumpCollectors(device, "playbackLyricsPowerAndFrames", iter, startCpu, endCpu, playingAtEnd)
        }
    }

    /**
     * 场景 2：首页滑动交互 + 空载渲染（16 秒 × 2 轮）
     * 同时采集 FrameTimingMetric、/proc/<pid>/stat CPU 耗时与 dumpsys batterystats UID 统计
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
            dumpCollectors(device, "uiInteractionPowerAndFrames", iter, startCpu, endCpu, false)
        }
    }
}
