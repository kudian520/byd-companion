package com.bydcompanion.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.bydcompanion.app.cloud.WatchCloud

/** 权限与授权中心：统一检测与跳转，供首次引导弹窗和设置页共用。 */
object PermissionHub {
    enum class State { GRANTED, MISSING }

    data class Item(
        val key: String,
        val title: String,
        val desc: String,
        val state: State,
        val actionText: String
    ) {
        val granted: Boolean get() = state == State.GRANTED
        // 通知栏权限已授予时系统不会再弹授权框，按钮应直达系统通知设置页
        val buttonText: String get() = if (!granted) actionText else if (key == "post") "通知设置" else "重新设置"
    }

    fun items(ctx: Context): List<Item> {
        val cloud = WatchCloud.hasSession() && !WatchCloud.isLoginLost()
        val notify = ChargeNotifyListener.isEnabled(ctx)
        val post = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED

        fun st(ok: Boolean) = if (ok) State.GRANTED else State.MISSING
        return listOf(
            Item("cloud", "云端车辆授权",
                "用比亚迪官方 App 扫码，读取实时电量、充电状态与里程", st(cloud), "去扫码"),
            Item("notify", "通知使用权",
                "官方充电开始/结束提醒一到，立即自动记起止电量", st(notify), "去开启"),
            Item("post", "通知栏提醒",
                "充电开始/完成时弹出状态栏提醒", st(post), "去开启")
        )
    }

    fun allCoreGranted(ctx: Context): Boolean = items(ctx).all { it.granted }

    /** 通知监听链路自检：授权开关 / 服务绑定 / 最近一次收到的通知。 */
    fun notificationSelfCheck(ctx: Context): List<Pair<String, String>> {
        val enabled = ChargeNotifyListener.isEnabled(ctx)
        val connected = ChargeNotifyListener.connected()
        val at = ChargeNotifyListener.connectedAt()
        val lastAt = ChargeNotifyListener.lastConnectedAt()
        val last = ChargeNotifyListener.lastProbe()
        val raw = ChargeNotifyListener.enabledRaw(ctx)
        val mine = raw.split(':').firstOrNull { it.contains(ctx.packageName, true) }.orEmpty()
        return listOf(
            "通知使用权" to (if (enabled) "已开启 ✓" else "未开启 ✗"),
            "授权条目" to (mine.ifEmpty { "(系统授权列表中没有本应用)" }),
            "监听服务" to (if (connected) "已连接 ✓${if (at.isNotEmpty()) " · $at" else ""}"
            else "未连接 ✗ · 上次连接 ${lastAt.ifEmpty { "无" }} · ${ChargeNotifyListener.counts()}"),
            "最近收到" to (last.ifEmpty { "(尚未收到任何通知)" }),
            "云端授权" to (if (WatchCloud.hasSession() && !WatchCloud.isLoginLost()) "已授权 ✓" else "未授权（通知仍记账，里程留空）")
        )
    }

    /** 请求系统重新绑定通知监听服务，用于「开关已开但服务未连接」时恢复。 */
    fun rebindNotifyListener(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        return runCatching {
            android.service.notification.NotificationListenerService.requestRebind(
                android.content.ComponentName(ctx, ChargeNotifyListener::class.java)
            )
            true
        }.getOrDefault(false)
    }

    /**
     * 打开 App 时的免重新授权恢复（无常驻、无闹钟、不跳转授权页）：
     * 1) requestRebind 请求系统重绑；
     * 2) 若仍不连接，短暂禁用再启用监听组件（DONT_KILL_APP），促使系统重新读取已授予的监听条目并绑定。
     * 全程不修改 enabled_notification_listeners；若 ROM 清掉条目会在事件与自检中提示。
     */
    fun restoreNotifyListener(ctx: Context, onDone: ((Boolean) -> Unit)? = null) {
        val app = ctx.applicationContext
        if (!ChargeNotifyListener.isEnabled(app)) {
            onDone?.invoke(false)
            return
        }
        if (Build.VERSION.SDK_INT < 26) {
            onDone?.invoke(false)
            return
        }
        val cn = android.content.ComponentName(app, ChargeNotifyListener::class.java)
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        runCatching {
            android.service.notification.NotificationListenerService.requestRebind(cn)
            // 部分 ROM 仅在监听组件被主动拉起时才重新走系统绑定流程
            app.startService(Intent(app, ChargeNotifyListener::class.java))
            ChargeStore.addEvent("listener", "恢复监听：已请求系统重绑")
        }.onFailure { ChargeStore.addEvent("listener", "恢复监听：重绑请求失败 ${it.message}") }
        h.postDelayed({
            if (ChargeNotifyListener.connected()) {
                ChargeStore.addEvent("listener", "恢复监听：重绑成功 ✓")
                onDone?.invoke(true)
                return@postDelayed
            }
            val pm = app.packageManager
            val before = ChargeNotifyListener.enabledRaw(app)
            runCatching {
                pm.setComponentEnabledSetting(
                    cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
                h.postDelayed({
                    runCatching {
                        pm.setComponentEnabledSetting(
                            cn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP
                        )
                        // 组件恢复启用后再请系统绑一次，ColorOS 上这一步常是真正生效的一次
                        android.service.notification.NotificationListenerService.requestRebind(cn)
                        val after = ChargeNotifyListener.enabledRaw(app)
                        ChargeStore.addEvent(
                            "listener",
                            "恢复监听：组件启停重绑" +
                                if (after == before) "（授权条目保留）" else "（授权条目变化，需检查通知使用权）"
                        )
                    }.onFailure {
                        ChargeStore.addEvent("listener", "恢复监听：组件重启失败 ${it.message}")
                    }
                    h.postDelayed({
                        val ok = ChargeNotifyListener.connected()
                        ChargeStore.addEvent("listener", "恢复监听结果：${if (ok) "已连接 ✓" else "仍未连接 ✗"}")
                        onDone?.invoke(ok)
                    }, 1800)
                }, 250)
            }.onFailure {
                ChargeStore.addEvent("listener", "恢复监听：组件禁用失败 ${it.message}")
                onDone?.invoke(false)
            }
        }, 1200)
    }

    fun launch(
        act: Activity,
        key: String,
        onQr: () -> Unit,
        onPostNotifications: () -> Unit
    ): String {
        when (key) {
            "cloud" -> onQr()
            "post" -> {
                val granted = Build.VERSION.SDK_INT < 33 || act.checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    // 已授权时 requestPermissions 会被系统静默放行，改为直达应用通知设置页管理渠道
                    val ok = runCatching {
                        act.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)
                        })
                    }.isSuccess
                    if (!ok) runCatching { act.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                } else {
                    onPostNotifications()
                }
            }
            "notify" -> {
                // 优先直达本应用的通知使用权详情页，避免机型列表里找不到；失败回退总列表
                val ok = if (Build.VERSION.SDK_INT >= 26) runCatching {
                    act.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                            putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                android.content.ComponentName(act, ChargeNotifyListener::class.java).flattenToString()
                            )
                        }
                    )
                }.isSuccess else false
                if (!ok) runCatching {
                    act.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
        }
        return ""
    }
}
