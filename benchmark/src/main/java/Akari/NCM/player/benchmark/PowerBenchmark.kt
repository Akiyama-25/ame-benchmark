package Akari.NCM.player.benchmark

import android.content.Intent
import android.net.Uri
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.PowerMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class PowerBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    private val packageName = "Akari.NCM.player"

    private fun dismissSystemPermissionDialogs() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val allowRes = listOf(
            "com.android.permissioncontroller:id/permission_allow_button",
            "com.android.permissioncontroller:id/permission_allow_foreground_only_button",
            "com.android.packageinstaller:id/permission_allow_button"
        )
        for (resId in allowRes) {
            device.findObject(By.res(resId))?.click()
        }
    }

    /**
     * 场景 1：首页启动与空载渲染功耗 / 帧率基线（15 秒）
     */
    @Test
    fun homeIdlePowerAndFrames() = benchmarkRule.measureRepeated(
        packageName = packageName,
        metrics = listOf(
            PowerMetric(PowerMetric.Type.Power()),
            PowerMetric(PowerMetric.Type.Energy()),
            FrameTimingMetric()
        ),
        compilationMode = CompilationMode.Partial(),
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            dismissSystemPermissionDialogs()
            device.waitForIdle()
        }
    ) {
        Thread.sleep(15_000)
    }

    /**
     * 场景 2：播放与展开逐字歌词页 30 秒功耗与帧渲染对比
     */
    @Test
    fun playbackAndLyricsPower() = benchmarkRule.measureRepeated(
        packageName = packageName,
        metrics = listOf(
            PowerMetric(PowerMetric.Type.Power()),
            PowerMetric(PowerMetric.Type.Energy()),
            FrameTimingMetric()
        ),
        compilationMode = CompilationMode.Partial(),
        iterations = 3,
        setupBlock = {
            pressHome()
            val sampleFile = File("/sdcard/Music/benchmark_sample.mp3")
            if (sampleFile.exists()) {
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setPackage(packageName)
                    setDataAndType(Uri.fromFile(sampleFile), "audio/mpeg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivityAndWait(viewIntent)
            } else {
                startActivityAndWait()
            }
            dismissSystemPermissionDialogs()
            device.waitForIdle()

            val miniBar = device.wait(Until.findObject(By.res("floating_mini_player_bar")), 3_000)
            miniBar?.click()
            device.waitForIdle()

            val lyricTrigger = device.wait(Until.findObject(By.res("collapsed_lyric_expand_trigger")), 2_000)
            lyricTrigger?.click()
            device.waitForIdle()
        }
    ) {
        Thread.sleep(30_000)
    }
}
