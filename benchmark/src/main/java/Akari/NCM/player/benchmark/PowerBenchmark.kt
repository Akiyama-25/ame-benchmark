package Akari.NCM.player.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.PowerMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class PowerBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    private val packageName = "Akari.NCM.player"
    private val mainActivityComponent = "Akari.NCM.player/.MainActivity"

    private fun prepareAndLaunchApp(device: UiDevice) {
        // 预先授予通知与音频读取权限，避免首次启动弹出系统权限框打断界面与测量
        runCatching {
            device.executeShellCommand("pm grant $packageName android.permission.POST_NOTIFICATIONS")
        }
        runCatching {
            device.executeShellCommand("pm grant $packageName android.permission.READ_MEDIA_AUDIO")
        }
        device.executeShellCommand("am start -W -n $mainActivityComponent")
        device.wait(Until.hasObject(By.pkg(packageName).depth(0)), 10_000)
        device.waitForIdle()
    }

    /**
     * 场景 1：首页启动与前台空载渲染功耗 / 帧耗时（12 秒 × 2 轮）
     */
    @Test
    fun homeIdlePowerAndFrames() = benchmarkRule.measureRepeated(
        packageName = packageName,
        metrics = listOf(
            PowerMetric(PowerMetric.Type.Power()),
            PowerMetric(PowerMetric.Type.Energy()),
            FrameTimingMetric()
        ),
        compilationMode = CompilationMode.None(),
        iterations = 2,
        setupBlock = {
            pressHome()
            prepareAndLaunchApp(device)
        }
    ) {
        Thread.sleep(12_000)
    }

    /**
     * 场景 2：交互滚动 + 尝试进入播放页后的前台功耗与帧渲染对比（20 秒 × 2 轮）
     */
    @Test
    fun uiInteractionPowerAndFrames() = benchmarkRule.measureRepeated(
        packageName = packageName,
        metrics = listOf(
            PowerMetric(PowerMetric.Type.Power()),
            PowerMetric(PowerMetric.Type.Energy()),
            FrameTimingMetric()
        ),
        compilationMode = CompilationMode.None(),
        iterations = 2,
        setupBlock = {
            pressHome()
            prepareAndLaunchApp(device)
        }
    ) {
        val w = device.displayWidth
        val h = device.displayHeight
        // 模拟在首页/歌单/设置之间滑动浏览与界面刷新
        repeat(4) {
            device.swipe(w / 2, (h * 0.72).toInt(), w / 2, (h * 0.28).toInt(), 20)
            Thread.sleep(2_000)
            device.swipe(w / 2, (h * 0.28).toInt(), w / 2, (h * 0.72).toInt(), 20)
            Thread.sleep(2_000)
        }
        Thread.sleep(4_000)
    }
}
