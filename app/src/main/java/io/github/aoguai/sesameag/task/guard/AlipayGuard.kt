package io.github.aoguai.sesameag.task.guard

import io.github.aoguai.sesameag.model.Model
import io.github.aoguai.sesameag.model.ModelFields
import io.github.aoguai.sesameag.model.ModelGroup
import io.github.aoguai.sesameag.model.modelFieldExt.BooleanModelField
import io.github.aoguai.sesameag.model.modelFieldExt.IntegerModelField
import io.github.aoguai.sesameag.model.withDesc

/**
 * 进程守护模块（仅 dev-mods 构建线）。
 *
 * 负责失活检测与进程重启的开关与节奏配置，实际检测与重启由 [io.github.aoguai.sesameag.guard]
 * 包内的调度器在模块进程中执行。
 */
class AlipayGuard : Model() {

    override fun getName(): String = "进程守护"

    override fun getGroup(): ModelGroup = ModelGroup.GUARD

    override fun getIcon(): String = "svg/group/other.svg"

    override fun getFields(): ModelFields {
        val modelFields = ModelFields()
        modelFields.addField(autoRestartAfterDead)
        modelFields.addField(forceStopBeforeRestart)
        modelFields.addField(checkIntervalSec)
        modelFields.addField(periodicRestartEnabled)
        modelFields.addField(periodicRestartMinutes)
        modelFields.addField(requireScreenOff)
        return modelFields
    }

    companion object {
        /** 检测到 Hook 失活后是否自动结束并重新拉起进程 */
        val autoRestartAfterDead: BooleanModelField =
            BooleanModelField("guardAutoRestart", "失活后自动重启进程", true)
                .withDesc("后台探测进程 Hook 无响应时，自动结束进程并重新拉起；已持久化的任务进度会继续，不从头重跑流程。")

        /** 重启前是否先结束进程（关闭则只做拉起，不发送 force-stop） */
        val forceStopBeforeRestart: BooleanModelField =
            BooleanModelField("guardForceStop", "重启前先结束进程", true)
                .withDesc("开启时先结束目标进程再拉起，确保从初始状态启动；关闭后只发送拉起命令，适合进程已被系统回收、不想额外打断的场景。")

        /** 失活探测的最小间隔 */
        val checkIntervalSec: IntegerModelField =
            IntegerModelField("guardCheckIntervalSec", "失活检查间隔（秒）", 30, 10, 3600)
                .withDesc("后台两次失活探测之间的间隔；间隔越短发现越快，耗电与唤醒次数相应增加。")

        /** 是否按固定周期主动重启进程 */
        val periodicRestartEnabled: BooleanModelField =
            BooleanModelField("guardPeriodicRestart", "定时重启进程", false)
                .withDesc("按固定周期主动重启进程，用于规避长时间运行后模块工作异常。")

        /** 定时重启间隔（分钟） */
        val periodicRestartMinutes: IntegerModelField =
            IntegerModelField("guardPeriodicRestartMinutes", "定时重启间隔（分钟）", 120, 15, 1440)
                .withDesc("开启定时重启后，相邻两次进程重启之间的最小间隔。")

        /** 执行条件：仅熄屏时才执行检测与重启 */
        val requireScreenOff: BooleanModelField =
            BooleanModelField("guardRequireScreenOff", "仅在熄屏时执行", false)
                .withDesc("开启后，屏幕亮着时本轮检查只记录跳过，避免重启打断正在进行的操作。")
    }
}
