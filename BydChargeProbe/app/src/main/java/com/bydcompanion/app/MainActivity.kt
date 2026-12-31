package com.bydcompanion.app

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.bydcompanion.app.cloud.WatchApiError
import com.bydcompanion.app.cloud.WatchChan
import com.bydcompanion.app.cloud.WatchCloud
import com.bydcompanion.app.cloud.WatchControl
import com.bydcompanion.app.cloud.WatchQrService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/** 比亚迪用车助手 · 正式版：充电明细 / 历史行程 / 车辆（车况+云控）/ 设置，横竖屏自适应。 */
class MainActivity : Activity() {

    companion object {
        private const val TAB_RECORDS = 0
        private const val TAB_TRIPS = 1
        private const val TAB_STATUS = 2
        private const val TAB_SETTINGS = 3
        private const val CTRL_COOLDOWN_MS = 6000L
        private var coldStartUpdateChecked = false

        private val BG = Color.rgb(242, 242, 247)
        private val CARD = Color.WHITE
        private val TEXT = Color.rgb(28, 28, 30)
        private val SUB = Color.rgb(134, 134, 139)
        private val ACCENT = Color.rgb(0, 122, 255)
        private val GREEN = Color.rgb(34, 158, 82)
        private val WARN = Color.rgb(255, 149, 0)
        private val RED = Color.rgb(255, 69, 58)
        private val LINE = Color.rgb(236, 236, 241)
        private val SEG_BG = Color.rgb(232, 232, 238)
        private val SOFT = Color.rgb(246, 246, 249)
        private val TINT = Color.rgb(238, 244, 252)
        private val SHADOW = Color.argb(18, 20, 20, 35)

        private val GROUPS = arrayOf("电量与充电", "里程与能耗", "胎压", "车门与车身", "动力与在线", "告警与油液")

        /** 每组内优先展示的核心字段。 */
        private val PRIORITY = listOf(
            "elecPercent", "chargeState", "chargeGunConnectStatusRaw", "chargeGunConnectStatus",
            "chargingPower", "smallUiSmartChargeTips", "chargeFaultStatus", "bookingChargeState",
            "totalMileage", "hevMileage", "evEndurance", "enduranceMileage", "oilPercent",
            "oilEndurance", "energyConsumption", "totalConsumption",
            "leftFrontTirepressure", "rightFrontTirepressure", "leftRearTirepressure", "rightRearTirepressure",
            "speed", "onlineStatus", "time"
        )

        /** 中文字段对照：key -> (分组, 中文名称)。 */
        private val LABELS: Map<String, Pair<String, String>> = mapOf(
            // 电量与充电
            "elecPercent" to ("电量与充电" to "动力电池电量 SOC (%)"),
            "chargeState" to ("电量与充电" to "充电状态"),
            "chargeGunConnectStatus" to ("电量与充电" to "充电枪连接"),
            "chargeGunConnectStatusRaw" to ("电量与充电" to "充电枪连接"),
            "chargingPower" to ("电量与充电" to "充电功率 (kW)"),
            "chargingState" to ("电量与充电" to "充电状态扩展"),
            "chargingSystem" to ("电量与充电" to "充电系统状态"),
            "connectState" to ("电量与充电" to "连接状态"),
            "rate" to ("电量与充电" to "充电倍率/功率"),
            "powerBattery" to ("电量与充电" to "动力电池状态"),
            "powerBatteryConnection" to ("电量与充电" to "动力电池连接"),
            "bookingChargeState" to ("电量与充电" to "预约充电"),
            "bookingChargingHour" to ("电量与充电" to "预约充电 · 时"),
            "bookingChargingMinute" to ("电量与充电" to "预约充电 · 分"),
            "fullHour" to ("电量与充电" to "预计充满剩余 · 时"),
            "fullMinute" to ("电量与充电" to "预计充满剩余 · 分"),
            "remainingHours" to ("电量与充电" to "剩余充电 · 时"),
            "remainingMinutes" to ("电量与充电" to "剩余充电 · 分"),
            "chargeLeftText" to ("电量与充电" to "充电剩余提示"),
            "chargeCostHour" to ("电量与充电" to "充电计费 · 时"),
            "chargeCostMinute" to ("电量与充电" to "充电计费 · 分"),
            "chargeFaultStatus" to ("电量与充电" to "充电故障状态"),
            "smallUiSmartChargeTips" to ("电量与充电" to "智能充电提示"),
            "planType" to ("电量与充电" to "充电计划类型"),
            "batteryPrepare" to ("电量与充电" to "电池预热准备"),
            "dripCharge" to ("电量与充电" to "涓流充电"),
            "flashCharge" to ("电量与充电" to "快充状态"),
            // 里程与能耗
            "totalMileage" to ("里程与能耗" to "总里程 (km)"),
            "hevMileage" to ("里程与能耗" to "混动里程 (km)"),
            "evEndurance" to ("里程与能耗" to "纯电续航 (km)"),
            "enduranceMileage" to ("里程与能耗" to "综合续航 (km)"),
            "oilPercent" to ("里程与能耗" to "油箱油量 (%)"),
            "oilEndurance" to ("里程与能耗" to "燃油续航 (km)"),
            "energyConsumption" to ("里程与能耗" to "近期能耗"),
            "totalConsumption" to ("里程与能耗" to "百公里综合能耗"),
            "totalConsumptionEn" to ("里程与能耗" to "百公里能耗（英文）"),
            "totalOil" to ("里程与能耗" to "累计耗油 (L)"),
            "totalPower" to ("里程与能耗" to "累计耗电 (kWh)"),
            // 胎压
            "leftFrontTirepressure" to ("胎压" to "左前胎压 (kPa)"),
            "leftFrontTireStatus" to ("胎压" to "左前胎压状态"),
            "rightFrontTirepressure" to ("胎压" to "右前胎压 (kPa)"),
            "rightFrontTireStatus" to ("胎压" to "右前胎压状态"),
            "leftRearTirepressure" to ("胎压" to "左后胎压 (kPa)"),
            "leftRearTireStatus" to ("胎压" to "左后胎压状态"),
            "rightRearTirepressure" to ("胎压" to "右后胎压 (kPa)"),
            "rightRearTireStatus" to ("胎压" to "右后胎压状态"),
            "tirepressureSystem" to ("胎压" to "胎压监测系统"),
            "rapidTireLeak" to ("胎压" to "快速漏气告警"),
            // 车门与车身
            "leftFrontDoor" to ("车门与车身" to "左前门"),
            "rightFrontDoor" to ("车门与车身" to "右前门"),
            "leftRearDoor" to ("车门与车身" to "左后门"),
            "rightRearDoor" to ("车门与车身" to "右后门"),
            "leftFrontDoorLock" to ("车门与车身" to "左前门锁"),
            "rightFrontDoorLock" to ("车门与车身" to "右前门锁"),
            "leftRearDoorLock" to ("车门与车身" to "左后门锁"),
            "rightRearDoorLock" to ("车门与车身" to "右后门锁"),
            "leftFrontWindow" to ("车门与车身" to "左前窗"),
            "rightFrontWindow" to ("车门与车身" to "右前窗"),
            "leftRearWindow" to ("车门与车身" to "左后窗"),
            "rightRearWindow" to ("车门与车身" to "右后窗"),
            "trunkLid" to ("车门与车身" to "后备箱盖"),
            "skylight" to ("车门与车身" to "天窗"),
            "streamingMediaMirror" to ("车门与车身" to "流媒体后视镜"),
            // 动力与在线
            "speed" to ("动力与在线" to "车速 (km/h)"),
            "powerGear" to ("动力与在线" to "电源档位"),
            "pwr" to ("动力与在线" to "动力模式档"),
            "vehicleState" to ("动力与在线" to "车辆状态"),
            "engineStatus" to ("动力与在线" to "发动机状态"),
            "onlineStatus" to ("动力与在线" to "在线状态"),
            "signalStrength" to ("动力与在线" to "信号强度"),
            "time" to ("动力与在线" to "云端快照时间"),
            "transmission" to ("动力与在线" to "变速箱"),
            "transmissionColor" to ("动力与在线" to "变速箱颜色标识"),
            "ect" to ("动力与在线" to "冷却液温度"),
            "ectValue" to ("动力与在线" to "冷却液温度数值"),
            "heatStatus" to ("动力与在线" to "加热状态"),
            // 告警与油液（仅非零时展示）
            "abs" to ("告警与油液" to "ABS 防抱死告警"),
            "esp" to ("告警与油液" to "ESP 车身稳定告警"),
            "eps" to ("告警与油液" to "EPS 转向助力告警"),
            "srs" to ("告警与油液" to "SRS 气囊告警"),
            "brakingSystem" to ("告警与油液" to "制动系统告警"),
            "steeringSystem" to ("告警与油液" to "转向系统告警"),
            "tirepressureSystem" to ("告警与油液" to "胎压系统告警"),
            "engineOil" to ("告警与油液" to "发动机机油"),
            "engineOilColor" to ("告警与油液" to "发动机机油颜色"),
            "brakeFluid" to ("告警与油液" to "刹车油"),
            "brakeFluidColor" to ("告警与油液" to "刹车油颜色"),
            "bladeBatteryCoolant" to ("告警与油液" to "刀片电池冷却液"),
            "bladeBatteryCoolantColor" to ("告警与油液" to "刀片电池冷却液颜色"),
            "longLifeCoolant" to ("告警与油液" to "长效冷却液"),
            "longLifeCoolantColor" to ("告警与油液" to "长效冷却液颜色"),
            "motorCoolantPercent" to ("告警与油液" to "电机冷却液"),
            "motorCoolantColor" to ("告警与油液" to "电机冷却液颜色"),
            "diffOilPercent" to ("告警与油液" to "差速器油"),
            "diffOilColor" to ("告警与油液" to "差速器油颜色"),
            "genTransOilPercent" to ("告警与油液" to "发电/变速箱油"),
            "genTransOilColor" to ("告警与油液" to "发电/变速箱油颜色"),
            "rearTransOilPercent" to ("告警与油液" to "后变速箱油"),
            "rearTransOilColor" to ("告警与油液" to "后变速箱油颜色"),
            "shockOilPercent" to ("告警与油液" to "减震油"),
            "shockOilColor" to ("告警与油液" to "减震油颜色"),
            "oilPressureSystem" to ("告警与油液" to "油压系统"),
            "okLight" to ("告警与油液" to "OK 指示灯"),
            "svs" to ("告警与油液" to "服务告警 SVS"),
            "epb" to ("告警与油液" to "电子驻车 EPB"),
            "forehold" to ("告警与油液" to "前保持"),
            "ins" to ("告警与油液" to "仪表告警"),
            "powerSystem" to ("告警与油液" to "动力系统告警")
        )
    }

    private var tab = TAB_RECORDS
    private lateinit var page: LinearLayout
    private lateinit var headerStatus: TextView
    private lateinit var netBox: LinearLayout
    private lateinit var netStatus: TextView
    private lateinit var tabViews: Array<TextView>
    private val netTasks = LinkedHashMap<Int, String>()
    private var netSeq = 0
    private var qrNetId = 0
    /** 下拉刷新期间把本页相关子任务的结果汇总为一条提示，避免连续弹多条 Toast。 */
    private var batchToastActive = false
    private var batchSuccessBase = ""
    private val batchToasts = ArrayList<Triple<String, String, Boolean>>()
    private var updateState = "idle"
    private var updateRelease: AppUpdater.Release? = null
    private var updateError = ""
    private var updateCur = 0L
    private var updateTotal = 0L
    private val updateCanceled = AtomicBoolean(false)
    private var updateQuietChecked = false
    private var updateNetId = 0
    private var pendingInstallAfterGrant = false

    private var lastQr: Bitmap? = null
    private var qrMsg = ""
    private var briefJson: JSONObject? = null
    private var briefMsg = ""
    private var briefLoading = false
    private var ctrlMsg = ""
    private var ctrlBusy: WatchControl.Cmd? = null
    private var ctrlOverrideAt = 0L
    private var ctrlOverride: JSONObject? = null
    private var ctrlCooldownUntil = 0L
    private var lastForegroundSyncAt = 0L
    private var showDiag = false
    private var diagText = ""
    private var lastRestoreAt = 0L
    private var capacityEdit: EditText? = null
    private var priceEditView: EditText? = null
    private var priceStatusView: TextView? = null
    private val expandedChargeIds = mutableSetOf<Long>()
    private var searchKey = ""
    private val chargePageSize = 20
    private var chargeVisibleCount = 20
    private var chargeLoadingMore = false
    private var chargeMoreHint: TextView? = null
    private var recordMode = 0 // 0 充电记录 / 1 加油记录
    private val fuelPageSize = 20
    private var fuelVisibleCount = 20
    private var fuelLoadingMore = false
    private var fuelMoreHint: TextView? = null
    private val expandedFuelIds = mutableSetOf<Long>()
    private var tripRows: MutableList<CarTripStore.Trip> = ArrayList()
    private var tripMsg = ""
    private var tripFilter = 0 // 0 全部 / 1 0耗电0公里 / 2 有电耗 / 3 有里程
    private var tripLoading = false
    private var tripAutoTried = false
    private val tripPageSize = 20
    private var tripVisibleCount = 20
    private var tripLoadingMore = false
    private var tripListBox: LinearLayout? = null
    private var tripMoreHint: TextView? = null
    private var tripCountHint: TextView? = null
    private var recordsBox: LinearLayout? = null
    private var scrollView: PullRefreshScrollView? = null
    private var lastRenderedTab = -1
    private var authPromptShown = false
    private var authDialog: AlertDialog? = null
    private var permDialog: AlertDialog? = null
    private var permDialogContainer: LinearLayout? = null
    private val handler = Handler(Looper.getMainLooper())
    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) = refreshAll()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        WatchCloud.attach(this)
        WatchControl.attach(this)
        CredentialManager.init(this)
        JianguoyunConfig.init(this)
        CarTripStore.init(this)
        FuelStore.init(this)
        FuelEngine.init(this)
        ChargeEngine.init(this)
        ChargeAutoSync.init(this)
        ChargePollService.ensureRunning(this)
        ChargeAutoSync.netListener = object : ChargeAutoSync.NetListener {
            override fun begin(label: String): Int = beginNet(label)
            override fun step(id: Int, label: String) = stepNet(id, label)
            override fun end(id: Int) = endNet(id)
            override fun result(title: String, body: String, ok: Boolean, manual: Boolean) =
                netToast(title, body, ok, manual)
        }
        tripRows = CarTripStore.load()
        FuelStore.recalcUsedLiters()
        if (briefJson == null) briefJson = ChargeStore.lastSnapshot()
        val ov = ChargeStore.ctrlOverride()
        ctrlOverrideAt = ov?.first ?: 0L
        ctrlOverride = ov?.second
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        root.addView(buildHeader())
        root.addView(buildTabs())
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 28.dp)
        }
        val scroll = PullRefreshScrollView(this).apply {
            setContent(page)
            onPullRefresh = { onPullRefresh() }
            onLoadMore = { onListLoadMore() }
        }
        scrollView = scroll
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        render()
        if (savedInstanceState == null) {
            updateQuietChecked = true
            scheduleColdStartUpdateCheck()
            FuelPriceAuto.refreshIfAuto(this) { r -> applyAutoPriceUi(r) }
            // 紧随其后的 onResume 由防抖跳过，冷启动只同步一轮
            lastForegroundSyncAt = System.currentTimeMillis()
            handler.post {
                maybePromptPermissions()
                maybePromptAuth()
                syncOnForeground(force = true)
            }
        }
    }

    /** 自动油价结果只就地更新输入框与状态文字，不重建整页，避免打断输入。 */
    private fun applyAutoPriceUi(r: FuelPriceAuto.Result?) {
        if (!FuelStore.priceAuto()) return
        if (r != null) {
            if (priceEditView?.hasFocus() != true)
                priceEditView?.setText(String.format("%.2f", r.price))
            priceStatusView?.text = FuelPriceAuto.statusText()
        } else {
            priceStatusView?.text = FuelPriceAuto.statusText() + "（获取失败，可点「自动」重试）"
        }
    }

    /** 未捕获异常落盘，下次启动回填到应用内日志，方便真机复现后复制诊断。 */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sb = StringBuilder("[crash] ${e.javaClass.simpleName}: ${e.message} @ ${t.name}\n")
                e.stackTrace?.take(12)?.forEach {
                    sb.append("  at ${it.className}.${it.methodName}:${it.lineNumber}\n")
                }
                java.io.File(filesDir, "last_crash.txt").writeText(sb.toString())
            }
            previous?.uncaughtException(t, e)
        }
        runCatching {
            val f = java.io.File(filesDir, "last_crash.txt")
            if (f.exists()) {
                val text = f.readText()
                f.delete()
                text.lineSequence().filter { it.isNotBlank() }.take(14).forEach { AppLog.add(it) }
            }
        }
    }

    override fun onDestroy() {
        ChargeAutoSync.netListener = null
        runCatching { authDialog?.dismiss() }
        runCatching { permDialog?.dismiss() }
        authDialog = null
        permDialog = null
        permDialogContainer = null
        super.onDestroy()
    }

    /** 首次打开弹一次权限清单；已授权项显示绿色，返回 App 后自动刷新状态。 */
    private fun maybePromptPermissions() {
        if (CredentialManager.get("perm_guide_shown_v26", "0") == "1") return
        CredentialManager.put("perm_guide_shown_v26", "1")
        if (PermissionHub.allCoreGranted(this)) return
        showPermissionDialog()
    }

    private fun permissionBadge(state: PermissionHub.State): Pair<String, Int> = when (state) {
        PermissionHub.State.GRANTED -> "已授权" to GREEN
        PermissionHub.State.MISSING -> "未授权" to RED
    }

    private fun launchPermission(item: PermissionHub.Item) {
        if (item.key == "cloud") {
            permDialog?.dismiss()
            permDialog = null
            permDialogContainer = null
            authPromptShown = true
        }
        val msg = PermissionHub.launch(
            this, item.key,
            onQr = { startQr() },
            onPostNotifications = {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
                }
            }
        )
        if (msg.isNotEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    /** 构建可交互的权限清单弹窗；点「去开启」不关闭弹窗，返回即可看到变绿。 */
    private fun showPermissionDialog() {
        if (isFinishing) return
        if (permDialog?.isShowing == true) {
            refreshPermissionDialog()
            return
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 18.dp, 20.dp, 12.dp)
        }
        wrap.addView(label("权限与授权", 12f, ACCENT, bold = true))
        wrap.addView(label("需要的权限与授权", 18f, TEXT, bold = true)
            .apply { setPadding(0, 4.dp, 0, 0) })
        wrap.addView(label("逐项点去开启，返回后自动变为「已授权」", 12.5f, SUB)
            .apply { setPadding(0, 7.dp, 0, 10.dp) })
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = (resources.displayMetrics.heightPixels * 0.56).toInt().coerceIn(180.dp, 520.dp)
        wrap.addView(ScrollView(this).apply {
            addView(container)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxH)
        }, LinearLayout.LayoutParams(MATCH_PARENT, maxH))
        permDialogContainer = container
        refreshPermissionDialog()
        val clear = {
            permDialog = null
            permDialogContainer = null
        }
        wrap.addView(action("我知道了", true) { permDialog?.dismiss() }.apply { isSingleLine = true },
            LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 12.dp })
        permDialog = AlertDialog.Builder(this)
            .setView(wrap)
            .setCancelable(true)
            .setOnDismissListener { clear() }
            .show()
    }

    /** 刷新权限清单弹窗每一项的授权状态。 */
    private fun refreshPermissionDialog() {
        val c = permDialogContainer ?: return
        c.removeAllViews()
        PermissionHub.items(this).forEach { item ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(SOFT, 10f)
                setPadding(12.dp, 9.dp, 12.dp, 9.dp)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = 8.dp }
            }
            val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
            val badge = permissionBadge(item.state)
            top.addView(label(item.title, 13.5f, TEXT, bold = true), lpWeight(1f).apply { rightMargin = 8.dp })
            top.addView(label(badge.first, 12f, badge.second, bold = true), lpWrap())
            box.addView(top)
            box.addView(label(item.desc, 11.5f, SUB).apply { setPadding(0, 4.dp, 0, 0) })
            val br = row().apply { setPadding(0, 6.dp, 0, 0); gravity = Gravity.END }
            br.addView(action(
                item.buttonText,
                !item.granted,
                true
            ) { launchPermission(item) })
            box.addView(br)
            c.addView(box)
        }
    }

    /** 未授权或登录失效时，打开 App 即弹窗提示扫码；本次启动只弹一次。 */
    private fun maybePromptAuth() {
        if (permDialog?.isShowing == true) return
        if (authPromptShown || isFinishing) return
        val lost = WatchCloud.isLoginLost()
        if (WatchCloud.hasSession() && !lost) return
        authPromptShown = true

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22.dp, 20.dp, 22.dp, 12.dp)
        }
        box.addView(label("云端车况授权", 12f, ACCENT, bold = true))
        box.addView(label(if (lost) "云端登录已失效" else "连接您的爱车", 19f, TEXT, bold = true)
            .apply { setPadding(0, 4.dp, 0, 0) })
        box.addView(label(
            if (lost) "重新用「比亚迪官方 App」扫码并点确认，即可恢复实时车况与远程控制。"
            else "扫码授权后可读取实时车况并远程控制车辆；不授权也能自动记录充电。",
            12.5f, SUB
        ).apply { setPadding(0, 7.dp, 0, 0) })

        val tips = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SOFT, 10f)
            setPadding(14.dp, 12.dp, 14.dp, 12.dp)
        }
        val lines = if (lost) listOf(
            "打开「比亚迪官方 App」，扫码并在手机上点确认",
            "已保存的充电记录与坚果云备份不会丢失"
        ) else listOf(
            "打开「比亚迪官方 App」，扫码并在手机上点确认",
            "授权后补齐电量、里程、胎压与远程控车",
            "不授权也能靠官方充电提醒自动记账，里程留空"
        )
        lines.forEachIndexed { i, t ->
            val r = row().apply { if (i > 0) setPadding(0, 8.dp, 0, 0) }
            r.addView(label("·", 14f, ACCENT, bold = true).apply { setPadding(0, 0, 8.dp, 0) })
            r.addView(label(t, 12.5f, TEXT), lpWeight(1f))
            tips.addView(r)
        }
        box.addView(tips, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 14.dp })

        val dlg = AlertDialog.Builder(this).setView(box).setCancelable(false).create()
        box.addView(action(if (lost) "重新扫码" else "立即扫码", true) {
            authDialog = null
            dlg.dismiss()
            startQr()
        }.apply { isSingleLine = true },
            LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 16.dp })
        box.addView(ghost("稍后再说") {
            authDialog = null
            dlg.dismiss()
        }.apply { isSingleLine = true; setPadding(0, 8.dp, 0, 0) },
            LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        authDialog = dlg
        dlg.show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onResume() {
        super.onResume()
        runCatching {
            if (ChargeNotifyListener.isEnabled(this) &&
                System.currentTimeMillis() - lastRestoreAt > 5000L
            ) {
                lastRestoreAt = System.currentTimeMillis()
                PermissionHub.restoreNotifyListener(this) { _ ->
                    runCatching { if (!isFinishing) render() }
                }
            }
        }
        if (permDialog?.isShowing == true) refreshPermissionDialog()
        runCatching {
            registerReceiver(updateReceiver, IntentFilter().apply {
                addAction(ChargeEngine.ACTION_UPDATED)
                addAction(FuelEngine.ACTION_UPDATED)
                addAction(ChargePollService.ACTION_STATE)
            })
        }
        ChargePollService.ensureRunning(this)
        if (pendingInstallAfterGrant && !AppUpdater.needsInstallPermission(this)) {
            pendingInstallAfterGrant = false
            val apk = AppUpdater.apkFile(this)
            if (apk.isFile && AppUpdater.install(this, apk)) {
                updateRelease?.tag?.takeIf { it.isNotEmpty() }?.let { AppUpdater.markIgnored(this, it) }
                updateState = "downloaded"
            }
        }
        render()
        syncOnForeground()
    }

    override fun onPause() {
        runCatching { unregisterReceiver(updateReceiver) }
        super.onPause()
    }

    // ────────────────────────── 顶部与 Tab ──────────────────────────

    private fun buildHeader(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(CARD)
        setPadding(20.dp, 18.dp, 20.dp, 16.dp)
        addView(label("比亚迪用车助手", 22f, TEXT, bold = true))
        headerStatus = label("", 11.5f, SUB)
        headerStatus.setPadding(0, 4.dp, 0, 0)
        addView(headerStatus)
        netBox = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 10.dp, 0, 0)
        }
        netStatus = label("", 11.5f, ACCENT, bold = true)
        netBox.addView(netStatus)
        netBox.addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            if (Build.VERSION.SDK_INT >= 21) indeterminateTintList =
                android.content.res.ColorStateList.valueOf(ACCENT)
            max = 100
        }, LinearLayout.LayoutParams(MATCH_PARENT, 4.dp).apply { topMargin = 6.dp })
        addView(netBox)
    }

    // ────────────────────────── 网络进度与结果通知 ──────────────────────────

    private fun beginNet(label: String): Int = synchronized(netTasks) {
        val id = ++netSeq
        netTasks[id] = label
        updateNetBar()
        id
    }

    private fun stepNet(id: Int, label: String) = synchronized(netTasks) {
        if (netTasks.containsKey(id)) {
            netTasks[id] = label
            updateNetBar()
        }
    }

    private fun endNet(id: Int) = synchronized(netTasks) {
        netTasks.remove(id)
        if (id == qrNetId) qrNetId = 0
        updateNetBar()
    }

    private fun updateNetBar() {
        val labels = synchronized(netTasks) { netTasks.values.toList() }
        netBox.post {
            netBox.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
            if (labels.isNotEmpty()) {
                netStatus.text = if (labels.size == 1) "正在${labels.last()}…"
                else "正在执行 ${labels.size} 项网络任务：${labels.last()}…"
            }
        }
    }

    /** 网络任务结束后弹出应用内提示；手动操作必弹，后台自动任务仅失败时弹，避免开机连着刷屏。 */
    private fun netToast(title: String, body: String, ok: Boolean, always: Boolean = true) {
        // 自动备份 / 云端对齐的回调在 IO 线程，Toast 必须在主线程，否则抛异常可导致进程退出
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { netToast(title, body, ok, always) }
            return
        }
        if (!always && ok) return
        val text = if (body.isBlank()) title else "$title：$body"
        val collected = synchronized(batchToasts) {
            if (!batchToastActive) false
            else {
                batchToasts.add(Triple(title, body, ok))
                true
            }
        }
        if (collected) return
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
    }

    private fun beginBatchToast(successBase: String) = synchronized(batchToasts) {
        batchToastActive = true
        batchSuccessBase = successBase
        batchToasts.clear()
    }

    /** 汇总本页下拉刷新的结果，只弹一条：全部成功提示本页同步情况，有失败只列失败项。 */
    private fun finishBatchToast() {
        val (items, base) = synchronized(batchToasts) {
            batchToastActive = false
            val copy = batchToasts.toList()
            val b = batchSuccessBase
            batchSuccessBase = ""
            batchToasts.clear()
            copy to b
        }
        if (items.isEmpty()) return
        val fails = items.filter { !it.third }
        val brief = items.firstOrNull { it.first == "车况刷新成功" }?.second.orEmpty()
        val text = when {
            fails.isEmpty() ->
                if (brief.isBlank()) base else "$base · $brief"
            fails.size == items.size ->
                "刷新失败：" + fails.joinToString("；") { it.second.ifBlank { it.first } }
            else ->
                "部分未同步：" + fails.joinToString("；") { "${it.first}：${it.second}" }
        }
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun buildTabs(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(16.dp, 10.dp, 16.dp, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = round(SEG_BG, 11f)
            setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        }
        val names = arrayOf("充电记录", "历史行程", "车辆", "设置")
        tabViews = Array(names.size) { i ->
            val tv = label(names[i], 12.5f, SUB, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, 9.dp, 0, 9.dp)
                setOnClickListener {
                    tab = i
                    if (i == TAB_TRIPS && !tripAutoTried) syncCarTrips(false)
                    render()
                }
            }
            box.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            tv
        }
        wrap.addView(box)
        return wrap
    }

    private fun render() {
        updateHeader()
        for (i in tabViews.indices) {
            val on = i == tab
            tabViews[i].background = if (on) round(CARD, 9f) else null
            tabViews[i].setTextColor(if (on) TEXT else SUB)
        }
        if (lastRenderedTab != tab) {
            scrollView?.scrollTo(0, 0)
            lastRenderedTab = tab
        }
        scrollView?.pullEnabled = (tab != TAB_SETTINGS)
        scrollView?.loadMoreEnabled = (tab == TAB_TRIPS || tab == TAB_RECORDS)
        page.removeAllViews()
        when (tab) {
            TAB_RECORDS -> renderRecords()
            TAB_TRIPS -> renderTrips()
            TAB_STATUS -> renderVehicle()
            else -> renderSettings()
        }
    }

    private fun updateHeader() {
        val has = WatchCloud.hasSession()
        val lost = WatchCloud.isLoginLost()
        val auth = when {
            lost -> "登录失效 · 请重新扫码"
            has -> "云端已授权"
            else -> "未授权"
        }
        val nls = if (ChargeNotifyListener.isEnabled(this)) "通知监听已开启" else "通知监听未开启"
        val auto = if (ChargeEngine.autoEnabled()) "自动记录已开" else "自动记录已关"
        headerStatus.text = "$auth   ·   $nls   ·   $auto"
        headerStatus.setTextColor(if (lost) RED else SUB)
    }

    // ────────────────────────── ① 充电记录 ──────────────────────────

    private fun renderRecords() {
        val modeBar = row().apply { setPadding(0, 0, 0, 10.dp) }
        for ((id, title) in arrayOf(0 to "充电记录", 1 to "加油记录")) {
            val on = recordMode == id
            modeBar.addView(label(title, 12.5f, if (on) Color.WHITE else ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(10.dp, 8.dp, 10.dp, 8.dp)
                background = round(if (on) ACCENT else TINT, 9f)
                setOnClickListener {
                    if (recordMode != id) {
                        recordMode = id
                        searchKey = ""
                        chargeVisibleCount = chargePageSize
                        fuelVisibleCount = fuelPageSize
                        scrollView?.scrollTo(0, 0)
                        render()
                    }
                }
            }, lpWeight(1f).apply { rightMargin = if (id == 0) 8.dp else 0 })
        }
        page.addView(modeBar)

        val json = briefJson ?: ChargeStore.lastSnapshot()
        val snap = ChargeStore.parseSnap(json ?: JSONObject())
        val active = runCatching { ChargeStore.active() }.getOrNull()
        val rows = runCatching { ChargeStore.list() }.getOrDefault(emptyList())
        val sum = runCatching { ChargeStore.summary(rows) }
            .getOrDefault(ChargeStore.Summary(0, 0.0, 0.0, 0.0, false))

        if (recordMode == 0) {
            val c = card()
            val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
            val state = when {
                !WatchCloud.hasSession() -> "待授权"
                active != null || snap.chargeState == 1 -> "充电中"
                else -> "未充电"
            }
            top.addView(label(if (state == "充电中") "● 充电中" else "○ $state", 13f,
                if (state == "充电中") GREEN else SUB, bold = true), lpWeight(1f))
            top.addView(label("下拉刷新", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
            c.addView(top)

            val hero = row().apply { gravity = Gravity.BOTTOM; setPadding(0, 12.dp, 0, 12.dp) }
            hero.addView(label(if (snap.soc == null) "--" else "${snap.soc.toInt()}%", 44f, TEXT, bold = true), lpWrap())
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(12.dp, 0, 0, 5.dp)
            }
            right.addView(label("总里程 ${fmtKm(snap.totalOdo)} km", 12.5f, SUB))
            right.addView(label("EV ${fmtKm(snap.evOdo)} km", 12.5f, SUB))
            right.addView(label("HEV ${fmtKm(snap.hevOdo)} km", 12.5f, SUB))
            hero.addView(right, lpWeight(1f))
            c.addView(hero)
            c.addView(divider())

            val info = row()
            info.addView(kvCol("充电功率",
                if (snap.power == null) "--" else "${snap.power} kW", 15f), lpWeight(1f))
            info.addView(kvCol("云端时间", cloudTimeText(json), 13f), lpWeight(1.2f))
            c.addView(info)

            val hint = when {
                !WatchCloud.hasSession() -> "未扫码授权：充电通知仍自动记账（里程留空）；扫码可补齐云端车况"
                WatchCloud.isLoginLost() -> "云端登录已失效，请到「车辆」重新扫码"
                !ChargeEngine.autoEnabled() -> "自动记录已关闭，可在「设置」开启；手动增删改照常可用"
                !ChargeNotifyListener.isEnabled(this) -> "开启通知使用权后自动记账；也可点「新增记录」手动补录"
                snap.soc == null -> "下拉页面读取实时电量、充电状态与里程"
                else -> "通知监听已开启 · 官方充电提醒到达即自动记账"
            }
            val hintRow = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 0) }
            hintRow.addView(label(hint, 11.5f, if (WatchCloud.isLoginLost()) RED else SUB), lpWeight(1f))
            if (!WatchCloud.hasSession() || !ChargeNotifyListener.isEnabled(this) ||
                WatchCloud.isLoginLost() || !ChargeEngine.autoEnabled()
            ) {
                val needQr = !WatchCloud.hasSession() || WatchCloud.isLoginLost()
                hintRow.addView(ghost(if (needQr) "去扫码" else "去设置") {
                    if (needQr) startQr()
                    else {
                        tab = TAB_SETTINGS
                        render()
                    }
                }, lpWrap().apply { leftMargin = 8.dp })
            }
            c.addView(hintRow)
            page.addView(c)
        } else {
            val oil = num(json, "oilPercent")?.takeIf { it in 0.0..100.0 }
            val c = card()
            val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(label("● 加油记录", 13f, ACCENT, bold = true), lpWeight(1f))
            top.addView(label("下拉刷新", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
            c.addView(top)

            val hero = row().apply { gravity = Gravity.BOTTOM; setPadding(0, 12.dp, 0, 12.dp) }
            hero.addView(label(if (oil == null) "--" else "${fmtNum(oil)}%", 44f, TEXT, bold = true), lpWrap())
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(12.dp, 0, 0, 5.dp)
            }
            right.addView(label("总里程 ${fmtKm(snap.totalOdo)} km", 12.5f, SUB))
            right.addView(label("EV ${fmtKm(snap.evOdo)} km", 12.5f, SUB))
            right.addView(label("HEV ${fmtKm(snap.hevOdo)} km", 12.5f, SUB))
            hero.addView(right, lpWeight(1f))
            c.addView(hero)
            c.addView(divider())

            val info = row()
            info.addView(kvCol("油箱油量", if (oil == null) "--" else "${fmtNum(oil)}%", 15f), lpWeight(1f))
            info.addView(kvCol("燃油续航", fmtKm(num(json, "oilEndurance")), 15f), lpWeight(1f))
            info.addView(kvCol("云端时间", cloudTimeText(json), 13f), lpWeight(1.2f))
            c.addView(info)
            val p = FuelEngine.pending()
            val busyNow = FuelEngine.isBusy()
            val startOilTxt = if (p?.startOilPct == null) "--" else String.format("%.1f", p.startOilPct)
            c.addView(label(
                when {
                    busyNow -> "正在获取云端最新快照…"
                    p != null -> "加油进行中 · ${ChargeStore.fmt("MM-dd HH:mm").format(Date(p.startMs))} 开始 · " +
                        "起始油量 $startOilTxt% · 总里程 ${fmtKm(p.startOdo)} km"
                    else -> "点「开始加油」记下起始油量与里程，加完再点「结束加油」自动生成记录；缺失字段可在列表编辑补录。"
                }, 11.5f, if (p != null || busyNow) ACCENT else SUB
            ).apply { setPadding(0, 10.dp, 0, 0) })

            val fuelBtnRow = row().apply { setPadding(0, 10.dp, 0, 0) }
            val fb = briefJson ?: ChargeStore.lastSnapshot()
            if (p == null) {
                fuelBtnRow.addView(action(if (busyNow) "正在读取快照…" else "开始加油", true) {
                    FuelEngine.toggle(this@MainActivity, fb)
                }, lpWeight(1f))
            } else {
                fuelBtnRow.addView(action(if (busyNow) "正在获取最新快照…" else "结束加油", true) {
                    FuelEngine.toggle(this@MainActivity, fb)
                }, lpWeight(1f).apply { rightMargin = 8.dp })
                fuelBtnRow.addView(action("取消", false) {
                    FuelEngine.cancel()
                }, lpWrap())
            }
            c.addView(fuelBtnRow)
            page.addView(c)
        }

        // 汇总（按当前分段）
        val sc = card()
        sc.addView(label(if (recordMode == 0) "充电累计汇总" else "加油累计汇总", 12f, SUB, bold = true))
        val sRow = row().apply { setPadding(0, 10.dp, 0, 0) }
        if (recordMode == 0) {
            sRow.addView(kvCol("累计次数", "${sum.count} 次", 15f), lpWeight(0.8f))
            sRow.addView(kvCol("累计电量", String.format("%.1f 度", sum.totalKwh), 15f), lpWeight(1f))
            sRow.addView(kvCol("累计费用", if (sum.totalFee > 0) money(sum.totalFee) else "—", 15f), lpWeight(1f))
            sRow.addView(kvCol("累计时长", String.format("%.1f 小时", sum.totalMinutes / 60.0), 15f), lpWeight(1f))
        } else {
            val fsum = runCatching { FuelStore.summary() }.getOrDefault(FuelStore.Summary(0, 0.0, 0.0))
            val avg = if (fsum.totalLiters > 0) fsum.totalFee / fsum.totalLiters else 0.0
            sRow.addView(kvCol("累计次数", "${fsum.count} 次", 15f), lpWeight(0.8f))
            sRow.addView(kvCol("累计油量", String.format("%.1f L", fsum.totalLiters), 15f), lpWeight(1f))
            sRow.addView(kvCol("累计油费", if (fsum.totalFee > 0) money(fsum.totalFee) else "—", 15f), lpWeight(1f))
            sRow.addView(kvCol("平均油价", if (avg > 0) String.format("%.2f 元/L", avg) else "—", 14f), lpWeight(1f))
        }
        sc.addView(sRow)
        page.addView(sc)

        // 查 + 增
        val q = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(2.dp, 0, 2.dp, 10.dp) }
        val search = EditText(this).apply {
            setText(searchKey)
            setHint(if (recordMode == 0) "搜索场所 / 备注 / 日期 / 费用" else "搜索油站 / 标号 / 备注 / 金额")
            textSize = 13.5f
            setTextColor(TEXT)
            setHintTextColor(SUB)
            setPadding(14.dp, 10.dp, 14.dp, 10.dp)
            background = round(CARD, 10f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchKey = s?.toString().orEmpty()
                    chargeVisibleCount = chargePageSize
                    fuelVisibleCount = fuelPageSize
                    renderRecordList()
                }
            })
        }
        q.addView(search, lpWeight(1f).apply { rightMargin = 8.dp })
        q.addView(action(if (recordMode == 0) "＋ 新增记录" else "＋ 新增加油", true, true) {
            if (recordMode == 0) showRecordEditor(null) { render() }
            else showFuelEditor(null) { render() }
        }, lpWrap())
        page.addView(q)

        recordsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(recordsBox)
        renderRecordList()
    }

    /** 触底分发：历史行程页与充电 / 加油列表共用同一套 20 条分页机制。 */
    private fun onListLoadMore() {
        if (tab == TAB_TRIPS) onTripLoadMore()
        else if (tab == TAB_RECORDS) {
            if (recordMode == 0) onChargeLoadMore() else onFuelLoadMore()
        }
    }

    private fun renderRecordList() {
        if (recordMode == 1) renderFuelList() else renderChargeList()
    }

    private fun renderChargeList() {
        val box = recordsBox ?: return
        box.removeAllViews()
        chargeMoreHint = null
        val rows = runCatching { ChargeStore.list(limit = 10000, keyword = searchKey) }.getOrDefault(emptyList())
        if (rows.isEmpty()) {
            scrollView?.loadMoreEnabled = false
            box.addView(card().apply {
                addView(label(if (searchKey.isEmpty()) "暂无充电记录" else "没有匹配的记录", 15f, TEXT, bold = true))
                addView(label(
                    if (searchKey.isEmpty())
                        "充电开始与结束时会自动记账；云端读不到的费用、场所等可点「编辑」或「+ 新增记录」手动补充。"
                    else "换个关键词试试，或清空搜索框。",
                    12f, SUB
                ).apply { setPadding(0, 6.dp, 0, 0) })
            })
            return
        }
        val total = rows.size
        val count = minOf(chargeVisibleCount.coerceAtLeast(chargePageSize), total)
        chargeVisibleCount = count
        for (i in 0 until count) box.addView(buildRecordCard(rows[i]))
        chargeMoreHint = label("", 12f, if (count < total) ACCENT else SUB, bold = count < total).apply {
            gravity = Gravity.CENTER
            setPadding(0, 12.dp, 0, 8.dp)
        }
        box.addView(chargeMoreHint)
        updateChargeMoreHint(total, count)
        scrollView?.notifyLoadMoreReady()
    }

    private fun updateChargeMoreHint(total: Int, count: Int) {
        chargeMoreHint?.apply {
            text = if (count < total) "上拉加载更多（还有 ${total - count} 条）" else "已显示全部 $total 条充电记录"
            setTextColor(if (count < total) ACCENT else SUB)
            setOnClickListener { onChargeLoadMore() }
        }
        scrollView?.loadMoreEnabled = (count < total)
    }

    /** 触底后增量追加下一批 20 条充电记录，不重建整页，避免滚动位置跳动。 */
    private fun onChargeLoadMore() {
        if (tab != TAB_RECORDS || chargeLoadingMore) return
        val rows = runCatching { ChargeStore.list(limit = 10000, keyword = searchKey) }.getOrDefault(emptyList())
        val total = rows.size
        if (chargeVisibleCount >= total) {
            scrollView?.notifyLoadMoreReady()
            return
        }
        val from = minOf(chargeVisibleCount, total)
        val to = minOf(from + chargePageSize, total)
        chargeLoadingMore = true
        chargeMoreHint?.text = "正在加载更多…"
        val box = recordsBox
        val hint = chargeMoreHint
        if (box != null) {
            var insertAt = hint?.let { box.indexOfChild(it) } ?: -1
            for (i in from until to) {
                val v = buildRecordCard(rows[i])
                if (insertAt >= 0) {
                    box.addView(v, insertAt)
                    insertAt++
                } else box.addView(v)
            }
        }
        chargeVisibleCount = to
        chargeLoadingMore = false
        updateChargeMoreHint(total, to)
        scrollView?.notifyLoadMoreReady()
    }

    private fun renderFuelList() {
        val box = recordsBox ?: return
        box.removeAllViews()
        fuelMoreHint = null
        val rows = runCatching { FuelStore.list(keyword = searchKey) }.getOrDefault(emptyList())
        if (rows.isEmpty()) {
            scrollView?.loadMoreEnabled = false
            box.addView(card().apply {
                addView(label(if (searchKey.isEmpty()) "暂无加油记录" else "没有匹配的记录", 15f, TEXT, bold = true))
                addView(label(
                    if (searchKey.isEmpty())
                        "点「＋ 新增加油」补录油站、金额与升数；填任意两项即可自动算第三项。"
                    else "换个关键词试试，或清空搜索框。",
                    12f, SUB
                ).apply { setPadding(0, 6.dp, 0, 0) })
            })
            return
        }
        val total = rows.size
        val count = minOf(fuelVisibleCount.coerceAtLeast(fuelPageSize), total)
        fuelVisibleCount = count
        for (i in 0 until count) box.addView(buildFuelCard(rows[i]))
        fuelMoreHint = label("", 12f, if (count < total) ACCENT else SUB, bold = count < total).apply {
            gravity = Gravity.CENTER
            setPadding(0, 12.dp, 0, 8.dp)
        }
        box.addView(fuelMoreHint)
        updateFuelMoreHint(total, count)
        scrollView?.notifyLoadMoreReady()
    }

    private fun updateFuelMoreHint(total: Int, count: Int) {
        fuelMoreHint?.apply {
            text = if (count < total) "上拉加载更多（还有 ${total - count} 条）" else "已显示全部 $total 条加油记录"
            setTextColor(if (count < total) ACCENT else SUB)
            setOnClickListener { onFuelLoadMore() }
        }
        scrollView?.loadMoreEnabled = (count < total)
    }

    /** 触底后增量追加下一批 20 条加油记录，不重建整页，避免滚动位置跳动。 */
    private fun onFuelLoadMore() {
        if (tab != TAB_RECORDS || recordMode != 1 || fuelLoadingMore) return
        val rows = runCatching { FuelStore.list(keyword = searchKey) }.getOrDefault(emptyList())
        val total = rows.size
        if (fuelVisibleCount >= total) {
            scrollView?.notifyLoadMoreReady()
            return
        }
        val from = minOf(fuelVisibleCount, total)
        val to = minOf(from + fuelPageSize, total)
        fuelLoadingMore = true
        fuelMoreHint?.text = "正在加载更多…"
        val box = recordsBox
        val hint = fuelMoreHint
        if (box != null) {
            var insertAt = hint?.let { box.indexOfChild(it) } ?: -1
            for (i in from until to) {
                val v = buildFuelCard(rows[i])
                if (insertAt >= 0) {
                    box.addView(v, insertAt)
                    insertAt++
                } else box.addView(v)
            }
        }
        fuelVisibleCount = to
        fuelLoadingMore = false
        updateFuelMoreHint(total, to)
        scrollView?.notifyLoadMoreReady()
    }

    private fun buildRecordCard(r: ChargeStore.Row): View {
        val rc = card()
        val fDay = ChargeStore.fmt("MM月dd日 EEE")
        val fFull = ChargeStore.fmt("MM-dd HH:mm")

        // 头部：日期、状态、纯文字操作（不放场所，避免长地址挤压）
        val h = row().apply { gravity = Gravity.CENTER_VERTICAL }
        h.addView(label(fDay.format(Date(r.startMs)), 14f, TEXT, bold = true), lpWeight(1f))
        h.addView(label(if (r.isCharging) "充电中" else "已完成", 11.5f,
            if (r.isCharging) GREEN else SUB, bold = true), lpWrap().apply { rightMargin = 8.dp })
        h.addView(ghost("编辑") { showRecordEditor(r) { render() } }, lpWrap().apply { rightMargin = 2.dp })
        h.addView(ghost("删除", RED) { confirmDelete(r) }, lpWrap())
        rc.addView(h)

        // 起止时间 + 自动结算时长
        val tLine = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 7.dp, 0, 0) }
        tLine.addView(label(
            (if (r.startMs > 0) fFull.format(Date(r.startMs)) else "—") + "  →  " +
                (r.endMs?.let { fFull.format(Date(it)) } ?: "进行中"),
            12.5f, SUB
        ), lpWeight(1f))
        if (r.durationMin > 0) {
            tLine.addView(label("用时 " + durationText(r.durationMin), 12f, ACCENT, bold = true))
        }
        rc.addView(tLine)

        // 费用主视觉：总费用突出显示，电费 / 服务费收在总费用下方，右侧为充电度数
        val feeMain = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 0) }
        val totalCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        totalCol.addView(label("充电总费用", 11f, SUB))
        totalCol.addView(label(money(r.totalFee), 24f, ACCENT, bold = true)
            .apply { setPadding(0, 2.dp, 0, 0) })
        totalCol.addView(label("电费 ${money(r.energyFee)}  ·  服务费 ${money(r.serviceFee)}", 12f, SUB)
            .apply { setPadding(0, 3.dp, 0, 0) })
        val kwh = r.kwhValue()
        val kwhCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        kwhCol.addView(label("充电度数", 11f, SUB))
        kwhCol.addView(label(
            kwh?.let { (if (r.kwhEstimated) "约 " else "") + String.format("%.2f", it) + " 度" } ?: "—",
            16.5f, ACCENT, bold = true
        ).apply { setPadding(0, 3.dp, 0, 0) })
        feeMain.addView(totalCol, lpWeight(1f))
        feeMain.addView(kwhCol, lpWrap().apply { leftMargin = 8.dp })
        rc.addView(feeMain)

        // 充电场所：独立整行，长地址自动换行，不与其他元素挤在一起
        val placeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SOFT, 10f)
            setPadding(12.dp, 10.dp, 12.dp, 11.dp)
        }
        placeBox.addView(label("充电场所", 11f, SUB, bold = true))
        placeBox.addView(label(r.place.ifEmpty { "未填写" }, 14f,
            if (r.place.isEmpty()) SUB else TEXT, bold = r.place.isNotEmpty())
            .apply { setPadding(0, 4.dp, 0, 0) })
        placeBox.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 12.dp }
        rc.addView(placeBox)

        // 详情区：默认收起，点击「展开详情」查看全部
        val detailBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        detailBox.addView(divider().apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1.dp)
            .apply { topMargin = 4.dp; bottomMargin = 10.dp } })

        // 充电时里程
        detailBox.addView(label("充电时里程（km）", 11.5f, SUB, bold = true))
        val m = row().apply { setPadding(0, 6.dp, 0, 0) }
        m.addView(kvCol("总公里数", odoKm(r.startOdo), 13f), lpWeight(1f).apply { rightMargin = 8.dp })
        m.addView(kvCol("EV公里数", odoKm(r.startEvOdo), 13f), lpWeight(1f).apply { rightMargin = 8.dp })
        m.addView(kvCol("HEV公里数", odoKm(r.startHevOdo), 13f), lpWeight(1f))
        detailBox.addView(m)

        // 距上次充电期间行驶
        detailBox.addView(label("距上次充电期间行驶（km）", 11.5f, ACCENT, bold = true)
            .apply { setPadding(0, 12.dp, 0, 2.dp) })
        val run = row()
        run.addView(kvCol("总行驶", runKm(r.runTotal), 13.5f, ACCENT), lpWeight(1f).apply { rightMargin = 8.dp })
        run.addView(kvCol("EV行驶", runKm(r.runEv), 13.5f, ACCENT), lpWeight(1f).apply { rightMargin = 8.dp })
        run.addView(kvCol("HEV行驶", runKm(r.runHev), 13.5f, ACCENT), lpWeight(1f))
        detailBox.addView(run)

        detailBox.addView(divider().apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1.dp)
            .apply { topMargin = 12.dp; bottomMargin = 10.dp } })

        // 起止电量百分比：次要信息，置于列表下方
        val socCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        socCol.addView(label("起止电量", 11f, SUB))
        socCol.addView(label(numTxt(r.startSoc, 0) + "% → " + numTxt(r.endSoc, 0) + "%", 15f, SUB, bold = true))
        r.socDelta?.let { d ->
            if (d > 0) socCol.addView(label("+${String.format("%.0f", d)}%", 11f, GREEN, bold = true)
                .apply { setPadding(0, 2.dp, 0, 0) })
        }
        detailBox.addView(socCol)

        if (r.note.isNotEmpty()) {
            detailBox.addView(label("备注：${r.note}", 12f, SUB).apply { setPadding(0, 10.dp, 0, 0) })
        }
        val empty = listOf(
            r.startSoc, r.endSoc, r.startOdo, r.startEvOdo, r.startHevOdo,
            r.totalFee, r.energyFee, r.serviceFee
        ).count { it == null } + if (r.place.isEmpty()) 1 else 0
        if (empty > 0) {
            detailBox.addView(label("还有 $empty 项空缺 · 点「编辑」补充", 11f, SUB)
                .apply { setPadding(0, 10.dp, 0, 0) })
        }
        val expanded = expandedChargeIds.contains(r.id)
        detailBox.visibility = if (expanded) View.VISIBLE else View.GONE

        val expandLine = row().apply { gravity = Gravity.CENTER; setPadding(0, 6.dp, 0, 0) }
        val expandBtn = ghost(if (expanded) "收起详情  ▴" else "展开详情  ▾") {
            val open = detailBox.visibility != View.VISIBLE
            detailBox.visibility = if (open) View.VISIBLE else View.GONE
            if (open) expandedChargeIds.add(r.id) else expandedChargeIds.remove(r.id)
            (it as TextView).text = if (open) "收起详情  ▴" else "展开详情  ▾"
        }
        expandLine.addView(expandBtn, lpWeight(1f))
        rc.addView(expandLine)
        rc.addView(detailBox)
        return rc
    }

    private fun confirmDelete(r: ChargeStore.Row) {
        styledDialog(
            eyebrow = "删除确认",
            title = "删除充电记录",
            desc = "删除 ${ChargeStore.fmt("yyyy-MM-dd HH:mm").format(Date(r.startMs))} 的记录？删除后不可恢复。",
            primary = "删除",
            danger = true
        ) {
            ChargeStore.delete(r.id)
            Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
            render()
        }
    }

    /** 新增 / 编辑共用表单：自动填入的值可改，空缺的手动补；每个字段可选预设或手输。 */
    private fun buildFuelCard(r: FuelStore.Row): View {
        val rc = card()
        val fDay = ChargeStore.fmt("MM月dd日 EEE")
        val fFull = ChargeStore.fmt("MM-dd HH:mm")

        val h = row().apply { gravity = Gravity.CENTER_VERTICAL }
        h.addView(label(fDay.format(Date(r.startMs)), 14f, TEXT, bold = true), lpWeight(1f))
        if (r.grade.isNotEmpty()) {
            h.addView(label(r.grade, 11.5f, ACCENT, bold = true), lpWrap().apply { rightMargin = 8.dp })
        }
        h.addView(ghost("编辑") { showFuelEditor(r) { render() } }, lpWrap().apply { rightMargin = 2.dp })
        h.addView(ghost("删除", RED) { confirmDeleteFuel(r) }, lpWrap())
        rc.addView(h)

        val tLine = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 7.dp, 0, 0) }
        tLine.addView(label(
            fFull.format(Date(r.startMs)) + (if (r.src.isNotEmpty()) "  ·  ${r.src}" else ""),
            12.5f, SUB
        ), lpWeight(1f))
        rc.addView(tLine)

        // 费用主视觉：总金额突出，右侧加油量
        val feeMain = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp, 0, 0) }
        val feeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        feeCol.addView(label("加油总费用", 11f, SUB))
        feeCol.addView(label(money(r.totalFeeValue()), 24f, ACCENT, bold = true)
            .apply { setPadding(0, 2.dp, 0, 0) })
        val literCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        literCol.addView(label("加油量", 11f, SUB))
        literCol.addView(label(
            r.litersValue()?.let { (if (r.litersEstimated) "约 " else "") + String.format("%.2f", it) + " L" } ?: "—",
            16.5f, ACCENT, bold = true
        ).apply { setPadding(0, 3.dp, 0, 0) })
        feeMain.addView(feeCol, lpWeight(1f))
        feeMain.addView(literCol, lpWrap().apply { leftMargin = 8.dp })
        rc.addView(feeMain)

        // 单价与距上次加油期间耗油：同一行并排展示
        val avg = r.priceValue()
        val priceUseLine = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 7.dp, 0, 0) }
        priceUseLine.addView(label(
            if (avg == null) "单价 —" else "单价 ${String.format("%.2f", avg)} 元/L",
            11f, SUB
        ), lpWrap().apply { rightMargin = 8.dp })
        priceUseLine.addView(label(
            "距上次加油期间耗油 " + (r.usedLiters?.let { String.format("%.2f", it) + " L" } ?: "—"),
            11f, ACCENT
        ), lpWeight(1f).apply { gravity = Gravity.END })
        rc.addView(priceUseLine)

        val placeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SOFT, 10f)
            setPadding(12.dp, 10.dp, 12.dp, 11.dp)
        }
        placeBox.addView(label("加油站", 11f, SUB, bold = true))
        placeBox.addView(label(r.place.ifEmpty { "未填写" }, 14f,
            if (r.place.isEmpty()) SUB else TEXT, bold = r.place.isNotEmpty())
            .apply { setPadding(0, 4.dp, 0, 0) })
        placeBox.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 12.dp }
        rc.addView(placeBox)

        // 详情区：默认收起，点击「展开详情」查看全部
        val detailBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        detailBox.addView(divider().apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1.dp).apply { topMargin = 4.dp; bottomMargin = 10.dp }
        })
        detailBox.addView(label("加油前后油量", 11.5f, SUB, bold = true))
        detailBox.addView(label(
            (r.startOilPct?.let { "${fmtNum(it)}%" } ?: "—") + " → " + (r.endOilPct?.let { "${fmtNum(it)}%" } ?: "—"),
            15f, SUB, bold = true
        ).apply { setPadding(0, 4.dp, 0, 0) })

        detailBox.addView(label("加油时里程（km）", 11.5f, SUB, bold = true)
            .apply { setPadding(0, 12.dp, 0, 2.dp) })
        val m = row().apply { setPadding(0, 6.dp, 0, 0) }
        m.addView(kvCol("总公里数", odoKm(r.startOdo), 13f), lpWeight(1f).apply { rightMargin = 8.dp })
        m.addView(kvCol("EV公里数", odoKm(r.startEvOdo), 13f), lpWeight(1f).apply { rightMargin = 8.dp })
        m.addView(kvCol("HEV公里数", odoKm(r.startHevOdo), 13f), lpWeight(1f))
        detailBox.addView(m)

        detailBox.addView(label("距上次加油期间行驶（km）", 11.5f, ACCENT, bold = true)
            .apply { setPadding(0, 12.dp, 0, 2.dp) })
        val run = row()
        run.addView(kvCol("总行驶", runKm(r.runTotal), 13.5f, ACCENT), lpWeight(1f).apply { rightMargin = 8.dp })
        run.addView(kvCol("EV行驶", runKm(r.runEv), 13.5f, ACCENT), lpWeight(1f).apply { rightMargin = 8.dp })
        run.addView(kvCol("HEV行驶", runKm(r.runHev), 13.5f, ACCENT), lpWeight(1f))
        detailBox.addView(run)

        if (r.note.isNotEmpty()) {
            detailBox.addView(label("备注：${r.note}", 12f, SUB).apply { setPadding(0, 10.dp, 0, 0) })
        }
        val empty = listOf(
            r.liters, r.totalFee, r.pricePerL, r.startOilPct, r.endOilPct,
            r.startOdo, r.startEvOdo, r.startHevOdo
        ).count { it == null } + if (r.place.isEmpty()) 1 else 0
        if (empty > 0) {
            detailBox.addView(label("还有 $empty 项空缺 · 点「编辑」补充", 11f, SUB)
                .apply { setPadding(0, 10.dp, 0, 0) })
        }
        val expanded = expandedFuelIds.contains(r.id)
        detailBox.visibility = if (expanded) View.VISIBLE else View.GONE

        val expandLine = row().apply { gravity = Gravity.CENTER; setPadding(0, 6.dp, 0, 0) }
        expandLine.addView(ghost(if (expanded) "收起详情  ▴" else "展开详情  ▾") {
            val open = detailBox.visibility != View.VISIBLE
            detailBox.visibility = if (open) View.VISIBLE else View.GONE
            if (open) expandedFuelIds.add(r.id) else expandedFuelIds.remove(r.id)
            (it as TextView).text = if (open) "收起详情  ▴" else "展开详情  ▾"
        }, lpWeight(1f))
        rc.addView(expandLine)
        rc.addView(detailBox)
        return rc
    }

    private fun confirmDeleteFuel(r: FuelStore.Row) {
        styledDialog(
            eyebrow = "删除确认",
            title = "删除加油记录",
            desc = "删除 ${ChargeStore.fmt("yyyy-MM-dd HH:mm").format(Date(r.startMs))} 的加油记录？删除后不可恢复。",
            primary = "删除",
            danger = true
        ) {
            FuelStore.delete(r.id)
            Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
            render()
        }
    }

    private fun showFuelEditor(src: FuelStore.Row?, onDone: () -> Unit) {
        val r = src ?: FuelStore.Row()
        val fFull = ChargeStore.fmt("yyyy-MM-dd HH:mm")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 18.dp, 20.dp, 12.dp)
        }
        val scroll = ScrollView(this).apply { addView(form) }

        fun section(title: String) {
            form.addView(label(title, 13f, ACCENT, bold = true).apply { setPadding(0, 12.dp, 0, 4.dp) })
        }
        fun input(init: String?, hint: String, numeric: Boolean = false): EditText = EditText(this).apply {
            setText(init.orEmpty())
            setHint(hint)
            textSize = 14f
            setTextColor(TEXT)
            setHintTextColor(Color.rgb(170, 170, 175))
            setPadding(10.dp, 8.dp, 10.dp, 8.dp)
            background = round(SOFT, 10f)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        fun withPreset(et: EditText, key: String): View {
            val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(et, lpWeight(1f))
            line.addView(action("预设", false, true) { showPresetPicker(key, et) },
                lpWrap().apply { leftMargin = 6.dp })
            return line
        }
        fun field(
            init: String?, hint: String, numeric: Boolean = false,
            picker: Boolean = false, presetKey: String? = null
        ): EditText {
            form.addView(label(hint, 12f, SUB).apply { setPadding(0, 8.dp, 0, 4.dp) })
            val et = input(init, "空着即为未填写", numeric)
            when {
                picker -> {
                    val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    line.addView(et, lpWeight(1f))
                    line.addView(action("选时间", false, true) { pickDateTime(et) },
                        lpWrap().apply { leftMargin = 6.dp })
                    form.addView(line)
                }
                presetKey != null -> form.addView(withPreset(et, presetKey))
                else -> form.addView(et, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            return et
        }

        form.addView(label(if (src == null) "新增加油记录" else "编辑加油记录 #${r.id}", 16f, TEXT, bold = true))
        form.addView(label(
            "金额 / 升数 / 单价填任意两项自动算第三项，只填一项按默认油价 ${String.format("%.2f", FuelStore.defaultPrice())} 元/L 推算；手填值始终优先。",
            11.5f, SUB
        ).apply { setPadding(0, 4.dp, 0, 0) })

        section("加油时间（北京时间）")
        val etTime = field(fFull.format(Date(r.startMs)), "加油时间", picker = true)

        section("金额、升数与单价")
        val etLiters = field(numTxt(r.liters, 2).takeIf { it != "—" }, "加油量 (L)", true,
            presetKey = PresetManager.FUEL_LITERS)
        val etFee = field(numTxt(r.totalFee, 2).takeIf { it != "—" }, "加油总费用 (元)", true,
            presetKey = PresetManager.FUEL_TOTAL_FEE)
        val etPrice = field(numTxt(r.pricePerL, 2).takeIf { it != "—" }, "油价 (元/L，留空自动计算)", true,
            presetKey = PresetManager.FUEL_PRICE)

        var autoLiters = r.litersEstimated
        var autoFee = r.totalFeeValue() == null
        var autoPrice = r.priceEstimated
        var syncingFuel = false
        fun syncFuel(source: EditText, changed: String) {
            if (syncingFuel) return
            syncingFuel = true
            try {
                var l = numOf(etLiters.text)
                var f = numOf(etFee.text)
                var p = numOf(etPrice.text)
                if (changed == "liters") {
                    if (autoFee) f = null
                    if (autoPrice) p = null
                } else if (changed == "fee") {
                    if (autoLiters) l = null
                    if (autoPrice) p = null
                } else {
                    if (autoLiters) l = null
                    if (autoFee) f = null
                }
                val res = FuelStore.inferFuel(l, f, p)
                fun setIfDiff(et: EditText, v: Double?, digits: Int) {
                    if (et === source) return // 不回写正在输入的字段，避免打断连续输入
                    val txt = v?.let { numTxt(it, digits) } ?: ""
                    if (et.text.toString() != txt) et.setText(txt)
                }
                setIfDiff(etLiters, res.liters, 2)
                setIfDiff(etFee, res.totalFee, 2)
                setIfDiff(etPrice, res.pricePerL, 2)
                autoLiters = res.autoLiters
                autoFee = res.autoFee
                autoPrice = res.autoPrice
            } finally {
                syncingFuel = false
            }
        }
        fun watchFuel(et: EditText, changed: String) {
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (syncingFuel) return
                    when (changed) {
                        "liters" -> autoLiters = false
                        "fee" -> autoFee = false
                        "price" -> autoPrice = false
                    }
                    syncFuel(et, changed)
                }
            })
        }
        watchFuel(etLiters, "liters")
        watchFuel(etFee, "fee")
        watchFuel(etPrice, "price")
        if (r.totalFee == null && r.liters == null && r.pricePerL == null) {
            etPrice.setText(numTxt(FuelStore.defaultPrice(), 2))
        } else {
            syncFuel(etLiters, "init")
        }

        section("油量与里程（可选）")
        val etStartOil = field(numTxt(r.startOilPct, 0).takeIf { it != "—" }, "加油前油量 (%)", true)
        val etEndOil = field(numTxt(r.endOilPct, 0).takeIf { it != "—" }, "加油后油量 (%)", true)
        form.addView(label("填本次加油时的表显读数；与上一次加油相比的行驶里程自动算出。",
            11f, SUB).apply { setPadding(0, 8.dp, 0, 4.dp) })
        val etOdo = field(numTxt(r.startOdo, 1).takeIf { it != "—" }, "总公里数", true,
            presetKey = PresetManager.TOTAL_ODO)
        val etEv = field(numTxt(r.startEvOdo, 1).takeIf { it != "—" }, "EV公里数", true,
            presetKey = PresetManager.EV_ODO)
        val etHev = field(numTxt(r.startHevOdo, 1).takeIf { it != "—" }, "HEV公里数", true,
            presetKey = PresetManager.HEV_ODO)
        val runPreview = label("", 12.5f, ACCENT, bold = true)
        fun refreshRun() {
            val at = parseBeijingTime(etTime.text.toString()) ?: r.startMs
            val prev = FuelStore.prevOdometer(at, r.id)
            fun diff(cur: EditText, old: Double?): String {
                val c = numOf(cur.text)
                return if (c != null && old != null && c >= old) "+${fmtKm(c - old)} km" else "—"
            }
            runPreview.text = if (prev.first == null && prev.second == null && prev.third == null)
                "上次加油无里程读数，本次将作为后续基准"
            else
                "距上次加油行驶：总 ${diff(etOdo, prev.first)} · EV ${diff(etEv, prev.second)} · HEV ${diff(etHev, prev.third)}"
        }
        val runWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshRun()
        }
        etTime.addTextChangedListener(runWatcher)
        etOdo.addTextChangedListener(runWatcher)
        etEv.addTextChangedListener(runWatcher)
        etHev.addTextChangedListener(runWatcher)
        refreshRun()
        form.addView(runPreview.apply { setPadding(0, 8.dp, 0, 0) })

        val etUsed = field(
            r.usedLiters?.takeIf { r.usedSrc == "手动" }?.let { numTxt(it, 2) },
            "期间耗油 (L)（留空自动统计）", true
        )
        form.addView(label(
            "上次加油至本次加油之间的耗油量：优先累加车机行程油耗，缺行程时按油表百分比估算；填数字则固定为手动值。",
            11f, SUB
        ).apply { setPadding(0, 6.dp, 0, 0) })

        section("加油站与备注")
        val etPlace = field(r.place, "加油站（如：中国石化 XX 站）", presetKey = PresetManager.FUEL_PLACE)
        val etGrade = field(r.grade, "油品标号（如：92# / 95#）", presetKey = PresetManager.FUEL_GRADE)
        val etNote = field(r.note, "备注（可选）", presetKey = PresetManager.NOTE)

        lateinit var dlg: AlertDialog
        val btns = row().apply { setPadding(0, 14.dp, 0, 0) }
        if (src != null) {
            btns.addView(ghost("删除", RED) {
                confirmDeleteFuel(r)
                dlg.dismiss()
            }, lpWrap().apply { rightMargin = 8.dp })
        }
        btns.addView(action("取消", false) { dlg.dismiss() }, lpWeight(1f).apply { rightMargin = 8.dp })
        btns.addView(action("保存", true) {
            val at = parseBeijingTime(etTime.text.toString())
            if (at == null || at <= 0L) {
                Toast.makeText(this, "请选择有效的加油时间", Toast.LENGTH_SHORT).show()
                return@action
            }
            val inf = FuelStore.inferFuel(numOf(etLiters.text), numOf(etFee.text), numOf(etPrice.text))
            val usedManual = numOf(etUsed.text)
            val out = r.copy(
                startMs = at,
                liters = inf.liters,
                totalFee = inf.totalFee,
                pricePerL = inf.pricePerL,
                startOilPct = numOf(etStartOil.text),
                endOilPct = numOf(etEndOil.text),
                startOdo = numOf(etOdo.text),
                startEvOdo = numOf(etEv.text),
                startHevOdo = numOf(etHev.text),
                usedLiters = usedManual,
                usedSrc = if (usedManual != null) "手动" else "",
                place = etPlace.text.toString().trim(),
                grade = etGrade.text.toString().trim(),
                note = etNote.text.toString().trim(),
                src = r.src.ifEmpty { "手动" }
            )
            FuelStore.upsert(out)
            Toast.makeText(this, if (src == null) "已新增记录" else "已保存修改", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
            onDone()
        }, lpWeight(1f))
        form.addView(btns)

        dlg = AlertDialog.Builder(this).setView(scroll).setCancelable(true).create().also { it.show() }
    }

    private fun showRecordEditor(src: ChargeStore.Row?, onDone: () -> Unit) {
        val r = src ?: ChargeStore.Row()
        val fFull = ChargeStore.fmt("yyyy-MM-dd HH:mm")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 18.dp, 20.dp, 12.dp)
        }
        val scroll = ScrollView(this).apply { addView(form) }

        fun section(title: String) {
            form.addView(label(title, 13f, ACCENT, bold = true).apply { setPadding(0, 12.dp, 0, 4.dp) })
        }
        fun input(init: String?, hint: String, numeric: Boolean = false): EditText = EditText(this).apply {
            setText(init.orEmpty())
            setHint(hint)
            textSize = 14f
            setTextColor(TEXT)
            setHintTextColor(Color.rgb(170, 170, 175))
            setPadding(10.dp, 8.dp, 10.dp, 8.dp)
            background = round(SOFT, 10f)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        fun withPreset(et: EditText, key: String, compact: Boolean = false): View {
            val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(et, lpWeight(1f))
            line.addView(action(if (compact) "▾" else "预设", false, true) {
                showPresetPicker(key, et)
            }, lpWrap().apply { leftMargin = if (compact) 2.dp else 6.dp })
            return line
        }
        fun field(
            init: String?, hint: String, numeric: Boolean = false,
            picker: Boolean = false, presetKey: String? = null
        ): EditText {
            form.addView(label(hint, 12f, SUB).apply { setPadding(0, 8.dp, 0, 4.dp) })
            val et = input(init, "空着即为未填写", numeric)
            when {
                picker -> {
                    val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    line.addView(et, lpWeight(1f))
                    line.addView(action("选时间", false, true) { pickDateTime(et) },
                        lpWrap().apply { leftMargin = 6.dp })
                    form.addView(line)
                }
                presetKey != null -> form.addView(withPreset(et, presetKey))
                else -> form.addView(et, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            return et
        }

        form.addView(label(if (src == null) "新增充电记录" else "编辑充电记录 #${r.id}", 16f, TEXT, bold = true))
        form.addView(label(
            "自动填入的值可改；云端没有的数据留空。每项可点「预设」选常用值，也可直接手动填写。",
            11.5f, SUB
        ).apply { setPadding(0, 4.dp, 0, 0) })

        section("起止时间（北京时间）")
        val etStart = field(if (r.startMs > 0) fFull.format(Date(r.startMs)) else "", "充电开始时间", picker = true)
        val etEnd = field(r.endMs?.let { fFull.format(Date(it)) }, "充电结束时间（留空=充电中）", picker = true)
        val durText = label("", 13f, ACCENT, bold = true)
        fun refreshDuration() {
            val s = parseBeijingTime(etStart.text.toString())
            val e = parseBeijingTime(etEnd.text.toString())
            durText.text = if (s != null && e != null && e > s)
                "自动结算：" + durationText((e - s) / 60000.0)
            else "填好起止时间后自动结算"
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshDuration()
        }
        etStart.addTextChangedListener(watcher)
        etEnd.addTextChangedListener(watcher)
        refreshDuration()
        val durRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8.dp, 0, 0)
        }
        durRow.addView(label("充电时长", 12f, SUB), lpWeight(1f))
        durRow.addView(durText, lpWrap())
        form.addView(durRow)

        section("电量与充电度数")
        form.addView(label(
            "按电池容量 ${String.format("%.2f", ChargeStore.capacityKwh())} kWh、损耗补偿 " +
                "${(ChargeStore.lossRate() * 100).toInt()}% 推算桩端度数（手填度数优先）：" +
                "两百分比算度数；度数 + 一个百分比算另一个百分比；仅度数则默认充至 100%。",
            11f, SUB
        ).apply { setPadding(0, 2.dp, 0, 4.dp) })
        val etStartSoc = field(numTxt(r.startSoc, 0).takeIf { it != "—" }, "充电开始电量 (%)", true, presetKey = PresetManager.START_SOC)
        val etEndSoc = field(numTxt(r.endSoc, 0).takeIf { it != "—" }, "结束时电量 (%)", true, presetKey = PresetManager.END_SOC)
        val etKwh = field(numTxt(r.kwh, 2).takeIf { it != "—" }, "充电度数 (kWh，留空自动计算)", true, presetKey = PresetManager.KWH)

        // 三项互相推算：手填优先，自动补齐的字段随输入源变化实时重算
        var autoKwh = false
        var autoStartSoc = false
        var autoEndSoc = false
        var syncingEnergy = false
        fun syncEnergy(source: EditText, field: String) {
            if (syncingEnergy) return
            syncingEnergy = true
            try {
                var s = numOf(etStartSoc.text)
                var e = numOf(etEndSoc.text)
                var k = numOf(etKwh.text)
                if (field == "kwh") {
                    if (autoStartSoc) s = null
                    if (autoEndSoc) e = null
                } else {
                    if (autoKwh) k = null
                    if (field == "start" && autoEndSoc) e = null
                    if (field == "end" && autoStartSoc) s = null
                }
                val res = ChargeStore.inferEnergy(s, e, k, autoKwh, autoStartSoc, autoEndSoc)
                fun setIfDiff(et: EditText, v: Double?, digits: Int) {
                    if (et === source) return // 不回写正在输入的字段，避免打断连续输入
                    val txt = v?.let { numTxt(it, digits) } ?: ""
                    if (et.text.toString() != txt) et.setText(txt)
                }
                setIfDiff(etStartSoc, res.startSoc, 0)
                setIfDiff(etEndSoc, res.endSoc, 0)
                setIfDiff(etKwh, res.kwh, 2)
                autoKwh = res.autoKwh
                autoStartSoc = res.autoStartSoc
                autoEndSoc = res.autoEndSoc
            } finally {
                syncingEnergy = false
            }
        }
        fun watchEnergy(et: EditText, field: String) {
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (syncingEnergy) return
                    when (field) {
                        "start" -> autoStartSoc = false
                        "end" -> autoEndSoc = false
                        "kwh" -> autoKwh = false
                    }
                    syncEnergy(et, field)
                }
            })
        }
        watchEnergy(etStartSoc, "start")
        watchEnergy(etEndSoc, "end")
        watchEnergy(etKwh, "kwh")

        section("本次充电时里程（km）")
        form.addView(label("填本次充电开始时的表显读数；与上一次充电相比的行驶里程自动算出。",
            11f, SUB).apply { setPadding(0, 2.dp, 0, 4.dp) })
        val etOdo = field(numTxt(r.startOdo, 1).takeIf { it != "—" }, "总公里数", true,
            presetKey = PresetManager.TOTAL_ODO)
        val etEv = field(numTxt(r.startEvOdo, 1).takeIf { it != "—" }, "EV公里数", true,
            presetKey = PresetManager.EV_ODO)
        val etHev = field(numTxt(r.startHevOdo, 1).takeIf { it != "—" }, "HEV公里数", true,
            presetKey = PresetManager.HEV_ODO)
        val runPreview = label("", 12.5f, ACCENT, bold = true)
        fun refreshRun() {
            val at = parseBeijingTime(etStart.text.toString()) ?: r.startMs
            val prev = ChargeStore.prevOdometer(at, r.id)
            fun diff(cur: EditText, old: Double?): String {
                val c = numOf(cur.text)
                return if (c != null && old != null && c >= old) "+${fmtKm(c - old)} km" else "—"
            }
            runPreview.text = if (prev.first == null && prev.second == null && prev.third == null)
                "上次充电无里程读数，本次将作为后续基准"
            else
                "距上次充电行驶：总 ${diff(etOdo, prev.first)} · EV ${diff(etEv, prev.second)} · HEV ${diff(etHev, prev.third)}"
        }
        val runWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refreshRun()
        }
        etStart.addTextChangedListener(runWatcher)
        etOdo.addTextChangedListener(runWatcher)
        etEv.addTextChangedListener(runWatcher)
        etHev.addTextChangedListener(runWatcher)
        refreshRun()
        form.addView(runPreview.apply { setPadding(0, 8.dp, 0, 0) })

        section("充电费用（元，留空表示未填写）")
        val etFee = field(numTxt(r.totalFee, 2).takeIf { it != "—" }, "充电总费用", true, presetKey = PresetManager.TOTAL_FEE)
        val etEnergyFee = field(numTxt(r.energyFee, 2).takeIf { it != "—" }, "电费", true, presetKey = PresetManager.ENERGY_FEE)
        val etServiceFee = field(numTxt(r.serviceFee, 2).takeIf { it != "—" }, "服务费", true, presetKey = PresetManager.SERVICE_FEE)
        form.addView(label("填了电费 + 服务费且总费用为空时，自动合计总费用。", 11f, SUB)
            .apply { setPadding(0, 6.dp, 0, 0) })

        section("充电场所与备注")
        val etPlace = field(r.place, "充电场所（如：家充 / 特来电 XX 站）", presetKey = PresetManager.PLACE)
        val etNote = field(r.note, "备注（可选）", presetKey = PresetManager.NOTE)

        lateinit var dlg: AlertDialog
        val btns = row().apply { setPadding(0, 14.dp, 0, 0) }
        if (src != null) {
            btns.addView(ghost("删除", RED) {
                confirmDelete(r)
                dlg.dismiss()
            }, lpWrap().apply { rightMargin = 8.dp })
        }
        btns.addView(action("取消", false) { dlg.dismiss() }, lpWeight(1f).apply { rightMargin = 8.dp })
        btns.addView(action("保存", true) {
            val startMs = parseBeijingTime(etStart.text.toString()) ?: r.startMs
            val endMs = parseBeijingTime(etEnd.text.toString())
            if (endMs != null && endMs <= startMs) {
                Toast.makeText(this, "结束时间需晚于开始时间", Toast.LENGTH_SHORT).show()
                return@action
            }
            val energyFee = numOf(etEnergyFee.text)
            val serviceFee = numOf(etServiceFee.text)
            var totalFee = numOf(etFee.text)
            if (totalFee == null && (energyFee != null || serviceFee != null)) {
                totalFee = (energyFee ?: 0.0) + (serviceFee ?: 0.0)
            }
            val energy = ChargeStore.inferEnergy(
                numOf(etStartSoc.text), numOf(etEndSoc.text), numOf(etKwh.text)
            )
            val out = r.copy(
                startMs = startMs,
                endMs = endMs,
                startSoc = energy.startSoc,
                endSoc = energy.endSoc,
                kwh = energy.kwh,
                startOdo = numOf(etOdo.text),
                startEvOdo = numOf(etEv.text),
                startHevOdo = numOf(etHev.text),
                totalFee = totalFee,
                energyFee = energyFee,
                serviceFee = serviceFee,
                place = etPlace.text.toString().trim(),
                note = etNote.text.toString().trim(),
                status = if (endMs == null) "charging" else "complete",
                srcStart = r.srcStart.ifEmpty { "手动" },
                srcEnd = if (endMs != null) r.srcEnd.ifEmpty { "手动" } else r.srcEnd
            )
            ChargeStore.upsert(out)
            Toast.makeText(this, if (src == null) "已新增记录" else "已保存修改", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
            onDone()
        }, lpWeight(1f))
        form.addView(btns)

        dlg = AlertDialog.Builder(this).setView(scroll).setCancelable(true).create().also { it.show() }
    }

    /** 点字段右侧「预设」：选已有预设、手动填写、临时新增预设或管理该字段预设。 */
    private fun showPresetPicker(key: String, et: EditText) {
        val name = PresetManager.FIELDS[key] ?: key
        val items = PresetManager.list(key)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dlg: AlertDialog
        items.forEach { v -> list.addView(dialogRow(v) { dlg.dismiss(); et.setText(v) }) }
        list.addView(dialogRow("新增预设…") { dlg.dismiss(); promptAddPreset(key, et) })
        list.addView(dialogRow("管理「$name」预设") { dlg.dismiss(); showPresetManager(key) })
        val maxH = (resources.displayMetrics.heightPixels * 0.42).toInt().coerceIn(160.dp, 420.dp)
        val scroll = ScrollView(this).apply { addView(list) }
        dlg = styledDialog(
            eyebrow = "字段预设",
            title = "$name · 选预设或手填",
            content = scroll,
            primary = "手动填写"
        ) { et.requestFocus() }
        scroll.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxH)
    }

    private fun promptAddPreset(key: String, et: EditText) {
        val name = PresetManager.FIELDS[key] ?: key
        val box = EditText(this).apply {
            setText(et.text.toString())
            setHint("输入预设值")
            textSize = 14f
            setTextColor(TEXT)
            setHintTextColor(SUB)
            setPadding(12.dp, 8.dp, 12.dp, 8.dp)
            background = round(SOFT, 10f)
        }
        styledDialog(
            eyebrow = "字段预设",
            title = "新增「$name」预设",
            content = box,
            primary = "保存并填入"
        ) {
            val v = box.text.toString().trim()
            if (v.isNotEmpty() && PresetManager.add(key, v)) {
                et.setText(v)
                Toast.makeText(this, "已添加预设：$v", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "预设为空、重复或超出上限", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 设置页入口：先选字段；从表单进入时直达该字段。 */
    private fun showPresetManager(initialKey: String? = null) {
        if (initialKey != null) {
            showPresetManageFor(initialKey)
            return
        }
        val keys = PresetManager.FIELDS.keys.toTypedArray()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dlg: AlertDialog
        keys.forEachIndexed { i, k ->
            list.addView(dialogRow(PresetManager.FIELDS[k] ?: k) {
                dlg.dismiss()
                showPresetManageFor(k)
            })
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.5).toInt().coerceIn(180.dp, 480.dp)
        val scroll = ScrollView(this).apply { addView(list) }
        dlg = styledDialog(
            eyebrow = "字段预设",
            title = "选择要管理的字段",
            content = scroll
        )
        scroll.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxH)
    }

    private fun showPresetManageFor(key: String) {
        val name = PresetManager.FIELDS[key] ?: key
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }
        val scroll = ScrollView(this).apply { addView(form) }
        fun redraw() {
            form.removeAllViews()
            val items = PresetManager.list(key)
            if (items.isEmpty()) {
                form.addView(label("暂无预设", 13f, SUB).apply { setPadding(0, 6.dp, 0, 6.dp) })
            }
            for (v in items) {
                val r = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 5.dp, 0, 5.dp) }
                r.addView(label(v, 13.5f, TEXT).apply { setPadding(0, 0, 8.dp, 0) }, lpWeight(1f))
                r.addView(ghost("删除", RED) {
                    PresetManager.remove(key, v)
                    redraw()
                }, lpWrap())
                form.addView(r)
                form.addView(View(this).apply {
                    setBackgroundColor(LINE)
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1.dp)
                })
            }
            val addRow = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 10.dp, 0, 0) }
            val et = EditText(this).apply {
                setHint("输入新的预设值")
                textSize = 14f
                setTextColor(TEXT)
                setHintTextColor(SUB)
                setPadding(10.dp, 8.dp, 10.dp, 8.dp)
                background = round(SOFT, 10f)
            }
            addRow.addView(et, lpWeight(1f).apply { rightMargin = 8.dp })
            addRow.addView(action("添加", true, true) {
                val v = et.text.toString().trim()
                if (v.isNotEmpty() && PresetManager.add(key, v)) redraw()
                else Toast.makeText(this, "预设为空、重复或超出上限", Toast.LENGTH_SHORT).show()
            }, lpWrap())
            form.addView(addRow)
        }
        redraw()
        val maxH = (resources.displayMetrics.heightPixels * 0.5).toInt().coerceIn(180.dp, 480.dp)
        styledDialog(
            eyebrow = "字段预设",
            title = "$name · 预设值",
            desc = "填记录时可选预设快速填入，也可随时手动输入。",
            content = scroll
        )
        scroll.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxH)
    }

    private fun pickDateTime(et: EditText) {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        runCatching {
            ChargeStore.fmt("yyyy-MM-dd HH:mm").parse(et.text.toString().trim())?.let { cal.time = it }
        }
        DatePickerDialog(this, { _, y, m, d ->
            TimePickerDialog(this, { _, h, mi ->
                et.setText(String.format("%04d-%02d-%02d %02d:%02d", y, m + 1, d, h, mi))
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun parseBeijingTime(s: String): Long? {
        val t = s.trim()
        if (t.isEmpty()) return null
        for (p in arrayOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm", "MM-dd HH:mm")) {
            runCatching {
                val f = ChargeStore.fmt(p)
                f.isLenient = false
                return f.parse(t)?.time
            }
        }
        return null
    }

    private fun numOf(s: CharSequence?): Double? =
        s?.toString()?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }

    private fun numTxt(v: Double?, digits: Int): String = v?.let {
        val s = String.format("%.${digits}f", it)
        when {
            s.endsWith(".00") -> s.dropLast(3)
            digits == 1 && s.endsWith(".0") -> s.dropLast(2)
            else -> s
        }
    } ?: "—"

    private fun fmtKm(v: Double?): String = numTxt(v, 1)

    private fun odoKm(v: Double?): String = v?.let { "${fmtKm(it)} km" } ?: "—"

    private fun runKm(v: Double?): String = v?.let { "+${fmtKm(it)} km" } ?: "—"

    private fun money(v: Double?): String = v?.let { "¥" + String.format("%.2f", it) } ?: "—"

    // ────────────────────────── ② 历史行程（车机上传，手机查看） ──────────────────────────

    private fun tripNum(v: Double, digits: Int = 1, unit: String = ""): String =
        if (v.isNaN()) "—" else String.format("%.${digits}f%s", v, unit)

    private fun renderTrips() {
        val c0 = card()
        c0.addView(label("历史行程", 15f, TEXT, bold = true))
        c0.addView(label(
            "行程以车机为准：车机启动时只读 EC_database.db 并上传至坚果云，手机仅下载查看。",
            12f, SUB
        ).apply { setPadding(0, 8.dp, 0, 0) })
        val meta = row().apply { setPadding(0, 10.dp, 0, 0); gravity = Gravity.CENTER_VERTICAL }
        meta.addView(label(
            if (tripLoading) "正在同步…"
            else tripMsg.ifEmpty { "已载入 ${tripRows.size} 条行程" },
            11.5f, ACCENT
        ), lpWeight(1f))
        meta.addView(label("下拉同步", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
        c0.addView(meta)
        page.addView(c0)

        // 汇总
        var sumKm = 0.0
        var sumKwh = 0.0
        var sumFuel = 0.0
        var sumMs = 0L
        for (t in tripRows) {
            if (!t.distanceKm.isNaN()) sumKm += t.distanceKm
            if (!t.energyKwh.isNaN()) sumKwh += t.energyKwh
            if (!t.fuelL.isNaN()) sumFuel += t.fuelL
            if (t.endMs > t.startMs) sumMs += t.endMs - t.startMs
        }
        val c1 = card()
        c1.addView(label("行程汇总", 12f, SUB, bold = true))
        val s1 = row().apply { setPadding(0, 10.dp, 0, 0) }
        s1.addView(kvCol("行程数", "${tripRows.size} 次", 14f), lpWeight(0.7f))
        s1.addView(kvCol("累计里程", tripNum(sumKm, 1, " km"), 14f, ACCENT), lpWeight(1.1f))
        s1.addView(kvCol("累计电耗", tripNum(sumKwh, 1, " 度"), 14f), lpWeight(1f))
        s1.addView(kvCol("累计油耗", tripNum(sumFuel, 1, " L"), 14f), lpWeight(0.9f))
        c1.addView(s1)
        c1.addView(label("累计行驶时长 ${sumMs / 3600000} 小时 ${(sumMs % 3600000) / 60000} 分",
            11f, SUB).apply { setPadding(0, 8.dp, 0, 0) })
        val firstMs = tripRows.filter { it.startMs > 0 }.minByOrNull { it.startMs }?.startMs
        if (firstMs != null) {
            c1.addView(label("统计自 ${ChargeStore.fmt("yyyy-MM-dd").format(Date(firstMs))}（车机能耗库首次记录）",
                11f, SUB).apply { setPadding(0, 4.dp, 0, 0) })
        }
        page.addView(c1)

        // 筛选
        val zero = tripRows.count {
            (it.energyKwh.isNaN() || it.energyKwh <= 0.01) &&
                (it.distanceKm.isNaN() || it.distanceKm <= 0.01)
        }
        val hasKwh = tripRows.count { !it.energyKwh.isNaN() && it.energyKwh > 0.01 }
        val hasKm = tripRows.count { !it.distanceKm.isNaN() && it.distanceKm > 0.01 }
        val wrap = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val fr = row().apply { setPadding(0, 0, 0, 10.dp) }
        val items = arrayOf(
            0 to "全部 (${tripRows.size})",
            1 to "0耗电0公里 ($zero)",
            2 to "有电耗 ($hasKwh)",
            3 to "有里程 ($hasKm)"
        )
        for ((id, text) in items) {
            val selected = tripFilter == id
            fr.addView(label(text, 12f, if (selected) Color.WHITE else ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(10.dp, 7.dp, 10.dp, 7.dp)
                background = round(if (selected) ACCENT else TINT, 9f)
                setOnClickListener { tripFilter = id; tripVisibleCount = tripPageSize; render() }
            }, lpWrap().apply { rightMargin = 6.dp })
        }
        wrap.addView(fr)
        page.addView(wrap)

        val shown = filteredTrips()
        tripListBox = null
        tripMoreHint = null
        tripCountHint = null
        if (shown.isEmpty()) {
            scrollView?.loadMoreEnabled = false
            page.addView(card().apply {
                addView(label(if (tripRows.isEmpty()) "暂无历史行程" else "没有符合筛选条件的行程",
                    15f, TEXT, bold = true))
                addView(label(
                    if (tripRows.isEmpty())
                        "配置坚果云后下拉页面，即可同步并查看车机上传的历史行程。"
                    else "换个筛选条件试试。",
                    12f, SUB
                ).apply { setPadding(0, 6.dp, 0, 0) })
            })
            return
        }
        val total = shown.size
        val count = minOf(tripVisibleCount.coerceAtLeast(tripPageSize), total)
        tripVisibleCount = count
        tripCountHint = label("显示最近 $count 条（共 $total 条）· 点条目看详情",
            11.5f, SUB).apply { setPadding(2.dp, 0, 2.dp, 8.dp) }
        page.addView(tripCountHint)

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tripListBox = box
        for (i in 0 until count) box.addView(buildTripCard(shown[i], total - i))
        tripMoreHint = label("", 12f, if (count < total) ACCENT else SUB, bold = count < total).apply {
            gravity = Gravity.CENTER
            setPadding(0, 12.dp, 0, 8.dp)
        }
        box.addView(tripMoreHint)
        page.addView(box)
        updateTripMoreHint(total, count)
        scrollView?.notifyLoadMoreReady()
    }

    private fun filteredTrips(): List<CarTripStore.Trip> = tripRows.filter { t ->
        when (tripFilter) {
            1 -> (t.energyKwh.isNaN() || t.energyKwh <= 0.01) &&
                    (t.distanceKm.isNaN() || t.distanceKm <= 0.01)
            2 -> !t.energyKwh.isNaN() && t.energyKwh > 0.01
            3 -> !t.distanceKm.isNaN() && t.distanceKm > 0.01
            else -> true
        }
    }.sortedByDescending { it.startMs }

    private fun updateTripMoreHint(total: Int, count: Int) {
        tripMoreHint?.apply {
            text = if (count < total) "上拉加载更多（还有 ${total - count} 条）" else "已显示全部 $total 条行程"
            setTextColor(if (count < total) ACCENT else SUB)
            setOnClickListener { onTripLoadMore() }
        }
        scrollView?.loadMoreEnabled = (count < total)
    }

    /** 触底后增量追加下一批 20 条，不重建整页，避免滚动位置跳动。 */
    private fun onTripLoadMore() {
        if (tab != TAB_TRIPS || tripLoadingMore) return
        val shown = filteredTrips()
        val total = shown.size
        if (tripVisibleCount >= total) {
            scrollView?.notifyLoadMoreReady()
            return
        }
        val from = minOf(tripVisibleCount, total)
        val to = minOf(from + tripPageSize, total)
        tripLoadingMore = true
        tripMoreHint?.text = "正在加载更多…"
        val box = tripListBox
        val hint = tripMoreHint
        if (box != null) {
            var insertAt = hint?.let { box.indexOfChild(it) } ?: -1
            for (i in from until to) {
                val v = buildTripCard(shown[i], total - i)
                if (insertAt >= 0) {
                    box.addView(v, insertAt)
                    insertAt++
                } else box.addView(v)
            }
        }
        tripVisibleCount = to
        tripLoadingMore = false
        tripCountHint?.text = "显示最近 $to 条（共 $total 条）· 点条目看详情"
        updateTripMoreHint(total, to)
        scrollView?.notifyLoadMoreReady()
    }

    /** 缓存刷新时仅当行程数据实际变化才回到第一页，避免打断正在浏览的分页。 */
    private fun reloadTripRows() {
        val rows = CarTripStore.load()
        if (rows.size != tripRows.size || rows.firstOrNull()?.startMs != tripRows.firstOrNull()?.startMs) {
            tripRows = rows
            tripVisibleCount = tripPageSize
        }
    }

    /** 按设置的电池容量 / 油箱容积，把行程能耗折算为容量百分比。 */
    private fun tripPct(value: Double, capacity: Double): String =
        if (value.isNaN() || value <= 0 || capacity <= 0) "—"
        else String.format("%.1f", value / capacity * 100) + "%"

    /** 数值与百分比同行并排，不新增列、不折行。 */
    private fun tripValueCol(k: String, v: String, pct: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(k, 11f, SUB))
            val line = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 3.dp, 0, 0) }
            line.addView(label(v, 13f, TEXT, bold = true), lpWrap().apply { rightMargin = 4.dp })
            if (pct != "—") line.addView(label(pct, 10.5f, ACCENT), lpWrap())
            addView(line)
        }

    private fun buildTripCard(t: CarTripStore.Trip, idx: Int): View = card().apply {
        setOnClickListener { showTripDetail(t) }
        val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("#$idx  ${t.startTime()} → ${t.endTime()}", 13f, TEXT, bold = true), lpWeight(1f))
        top.addView(label(t.duration(), 11.5f, SUB), lpWrap())
        addView(top)
        val m = row().apply { setPadding(0, 8.dp, 0, 0) }
        m.addView(kvCol("里程", tripNum(t.distanceKm, 1, " km"), 13.5f, ACCENT), lpWeight(1f))
        m.addView(tripValueCol("电耗", tripNum(t.energyKwh, 2, " 度"),
            tripPct(t.energyKwh, ChargeStore.capacityKwh())), lpWeight(1f))
        m.addView(tripValueCol("油耗", tripNum(t.fuelL, 2, " L"),
            tripPct(t.fuelL, FuelEngine.tankLiters())), lpWeight(1f))
        addView(m)
    }

    /** 行程详情：iOS 分组卡片风格，时间轴 + 大号指标 + 行程小结。 */
    private fun showTripDetail(t: CarTripStore.Trip) {
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val c = card().apply {
            setPadding(20.dp, 20.dp, 20.dp, 16.dp)
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        }

        // 标题栏
        c.addView(label("历史行程", 12f, ACCENT, bold = true))
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 4.dp, 0, 0) }
        head.addView(label("行程详情", 18f, TEXT, bold = true), lpWeight(1f))
        head.addView(ghost("✕", SUB) { dialog.dismiss() }, lpWrap())
        c.addView(head)
        val dateText = if (t.startMs > 0) ChargeStore.fmt("yyyy年M月d日 E").format(Date(t.startMs)) else ""
        if (dateText.isNotEmpty()) {
            c.addView(label(dateText, 12f, SUB).apply { setPadding(0, 4.dp, 0, 0) })
        }

        c.addView(divider())

        // 时间轴
        val tl = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val startBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("出发", 11f, SUB))
            addView(label(if (t.startMs > 0) ChargeStore.fmt("HH:mm").format(Date(t.startMs)) else "-",
                20f, TEXT, bold = true).apply { setPadding(0, 2.dp, 0, 0) })
        }
        tl.addView(startBox, lpWeight(1f))
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(View(this@MainActivity).apply {
                setBackgroundColor(LINE)
                layoutParams = LinearLayout.LayoutParams(28.dp, 1.dp)
            })
            addView(label("→", 18f, ACCENT, bold = true).apply { setPadding(3.dp, 0, 3.dp, 0) })
            addView(View(this@MainActivity).apply {
                setBackgroundColor(LINE)
                layoutParams = LinearLayout.LayoutParams(28.dp, 1.dp)
            })
        }
        tl.addView(mid, lpWrap())
        val endBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.RIGHT
            addView(label("到达", 11f, SUB))
            addView(label(if (t.endMs > 0) ChargeStore.fmt("HH:mm").format(Date(t.endMs)) else "-",
                20f, TEXT, bold = true).apply { setPadding(0, 2.dp, 0, 0) })
        }
        tl.addView(endBox, lpWeight(1f))
        c.addView(tl)
        c.addView(label("用时 ${t.duration()}", 11.5f, ACCENT, bold = true).apply {
            background = round(TINT, 9f)
            setPadding(12.dp, 5.dp, 12.dp, 5.dp)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 10.dp; gravity = Gravity.CENTER_HORIZONTAL })

        // 三项核心指标
        val metrics = row().apply { setPadding(0, 16.dp, 0, 0) }
        fun metric(name: String, value: String, color: Int): View = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SOFT, 12f)
            setPadding(8.dp, 12.dp, 8.dp, 12.dp)
            gravity = Gravity.CENTER_HORIZONTAL
            addView(label(value, 18f, color, bold = true))
            addView(label(name, 11f, SUB).apply { setPadding(0, 5.dp, 0, 0) })
        }
        metrics.addView(metric("里程 km", tripNum(t.distanceKm, 1), ACCENT),
            lpWeight(1f).apply { rightMargin = 6.dp })
        metrics.addView(metric("电耗 度", tripNum(t.energyKwh, 2), TEXT),
            lpWeight(1f).apply { rightMargin = 6.dp })
        metrics.addView(metric("油耗 L", tripNum(t.fuelL, 2), TEXT), lpWeight(1f))
        c.addView(metrics)

        // 行程小结（仅由真实列精确计算）
        val notes = ArrayList<String>()
        val hours = if (t.endMs > t.startMs) (t.endMs - t.startMs) / 3600000.0 else 0.0
        val km = if (!t.distanceKm.isNaN() && t.distanceKm > 0) t.distanceKm else 0.0
        if (hours > 0 && km > 0) notes.add("平均速度 ${tripNum(km / hours, 1, " km/h")}")
        if (km > 0 && !t.energyKwh.isNaN() && t.energyKwh > 0)
            notes.add("百公里电耗 ${tripNum(t.energyKwh / km * 100, 1, " 度")}")
        if (!t.energyKwh.isNaN() && t.energyKwh > 0)
            notes.add("耗电占电池 ${tripPct(t.energyKwh, ChargeStore.capacityKwh())}（容量 ${String.format("%.2f", ChargeStore.capacityKwh())} kWh）")
        if (!t.fuelL.isNaN() && t.fuelL > 0)
            notes.add("油耗占油箱 ${tripPct(t.fuelL, FuelEngine.tankLiters())}（油箱 ${String.format("%.0f", FuelEngine.tankLiters())} L）")
        if (km > 0 && !t.fuelL.isNaN() && t.fuelL > 0)
            notes.add("百公里油耗 ${tripNum(t.fuelL / km * 100, 2, " L")}")
        if (notes.isNotEmpty()) {
            val sumBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(SOFT, 12f)
                setPadding(14.dp, 12.dp, 14.dp, 12.dp)
            }
            sumBox.addView(label("行程小结", 11.5f, SUB, bold = true))
            for (n in notes) {
                sumBox.addView(label("·  $n", 12.5f, TEXT).apply { setPadding(0, 5.dp, 0, 0) })
            }
            c.addView(sumBox, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 12.dp })
        }

        c.addView(divider())
        c.addView(action("关闭", true) { dialog.dismiss() }.apply { isSingleLine = true },
            LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val cardWidth = minOf(
            maxOf(resources.displayMetrics.widthPixels - 72.dp, 220.dp),
            400.dp
        )
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24.dp, 24.dp, 24.dp, 24.dp)
            addView(c, LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val sv = ScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(inner)
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
    }

    /** 自动或手动下载车机行程（BydCompanion/car_trips.json），车机为唯一来源，仅本地缓存查看。 */
    private fun syncCarTrips(manual: Boolean) {
        if (!manual && !CarTripSync.shouldAutoRun()) return
        tripAutoTried = true
        CarTripSync.markRun()
        tripLoading = true
        if (manual) tripMsg = "正在同步…"
        val netId = beginNet(if (manual) "同步历史行程" else "自动同步历史行程")
        render()
        CoroutineScope(Dispatchers.IO).launch {
            val out = CarTripSync.run(this@MainActivity)
            runOnUiThread {
                tripLoading = false
                reloadTripRows()
                if (manual) tripVisibleCount = tripPageSize
                tripMsg = out.message
                netToast(if (out.ok) "历史行程同步完成" else "历史行程同步失败",
                    out.message, out.ok, manual)
                endNet(netId)
                render()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (permDialog?.isShowing == true) refreshPermissionDialog()
    }

    // ────────────────────────── ③ 车辆（实时车况 + 远程控制） ──────────────────────────

    private val ctrlLockFields = setOf(
        "leftFrontDoorLock", "rightFrontDoorLock", "leftRearDoorLock", "rightRearDoorLock"
    )
    private val ctrlWindowFields = setOf(
        "leftFrontWindow", "rightFrontWindow", "leftRearWindow", "rightRearWindow"
    )
    private val ctrlFields = ctrlLockFields + ctrlWindowFields + setOf("trunkLid", "powerGear")

    /**
     * 用下发后的新鲜快照更新云端基准，并按期望值逐字段清掉已到位的本地覆盖。
     * 例如「开窗透气 → 锁车」时锁车联动升窗，即使门锁判据不足也能把四窗转正；
     * 未到位的字段继续由 displayBrief() 叠加本地覆盖，不会闪回旧状态。
     * @param expected 期望值来源；锁车传 null，按「四门已锁 / 四窗已关」的联动语义判定。
     * @return 是否清掉了至少一项本地覆盖
     */
    private fun mergeFreshSnapshot(snap: JSONObject, expected: JSONObject?): Boolean {
        val cur = ctrlOverride?.let { JSONObject(it.toString()) } ?: JSONObject()
        var cleared = false
        for (k in ctrlFields) {
            val v = snap.opt(k)?.toString()?.trim() ?: continue
            val n = v.toIntOrNull() ?: continue
            if (n < 0 || n == 999 || n == -999) continue
            val want = expected?.opt(k)?.toString()?.trim()
                ?: when (k) {
                    in ctrlLockFields -> "2"
                    in ctrlWindowFields -> "1"
                    else -> null
                }
            if (want != null && v == want && cur.has(k)) {
                cur.remove(k)
                cleared = true
            }
        }
        briefJson = JSONObject(snap.toString())
        if (cur.length() == 0) {
            if (ctrlOverride != null) {
                ctrlOverride = null
                ctrlOverrideAt = 0L
                ChargeStore.clearCtrlOverride()
                return true
            }
            return false
        }
        if (cleared) {
            ctrlOverride = cur
            ChargeStore.saveCtrlOverride(cur, ctrlOverrideAt)
        }
        return cleared
    }

    /** 展示用车况：本地控制态覆盖云端旧快照，直到刷新车况或云端出现更新快照。 */
    private fun displayBrief(): JSONObject? {
        val ov = ctrlOverride ?: return briefJson
        val out = briefJson?.let { JSONObject(it.toString()) } ?: JSONObject()
        val it = ov.keys()
        while (it.hasNext()) {
            val k = it.next()
            out.put(k, ov.opt(k))
        }
        return out
    }

    /** 车况与控制合并为一页：总览 + 车身姿态图 + 状态化控制卡 + 精简车况分组。 */
    private fun renderVehicle() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val d = displayBrief()
        val vis = visualOf(d)
        val canCtrl = WatchControl.ready()

        // ── 总览卡 ──
        val hero = card()
        val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("车辆", 18f, TEXT, bold = true), lpWrap().apply { rightMargin = 8.dp })
        val (srcText, srcBg, srcFg) = if (ctrlOverride != null)
            Triple("本地状态", Color.rgb(255, 244, 230), WARN)
        else if (d != null)
            Triple("云端快照", TINT, ACCENT)
        else
            Triple("未读取", SOFT, SUB)
        top.addView(label(srcText, 11f, srcFg, bold = true).apply {
            background = round(srcBg, 8f)
            setPadding(8.dp, 3.dp, 8.dp, 3.dp)
        }, lpWrap().apply { rightMargin = 8.dp })
        top.addView(View(this), lpWeight(1f))
        top.addView(label("下拉刷新", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
        hero.addView(top)
        if (d != null) {
            val timeLine = (if (ctrlOverride != null) "本地记忆 · " else "") +
                "云端快照 ${cloudTimeText(d)}" + if (ctrlOverride == null) " · 北京时间" else ""
            hero.addView(label(timeLine, 11.5f, SUB).apply { setPadding(0, 4.dp, 0, 0) })
        }
        if (d != null) {
            val soc = intOf(d, "elecPercent")
            val oil = num(d, "oilPercent")?.takeIf { it in 0.0..100.0 }
            val charging = chargingOf(d)
            val power = num(d, "chargingPower")
            val energy = row().apply { setPadding(0, 10.dp, 0, 2.dp) }
            energy.addView(kvCol("电量", if (soc == null) "--" else "$soc%", 26f),
                lpWeight(1f).apply { rightMargin = 6.dp })
            energy.addView(kvCol("油箱油量", if (oil == null) "--" else "${fmtNum(oil)}%", 26f),
                lpWeight(1f))
            hero.addView(energy)
            hero.addView(label(
                if (charging) "● 充电中${if (power != null) " · ${fmtNum(power)} kW" else ""}"
                else "○ 未充电 · 动力电池 SOC",
                12f, if (charging) GREEN else SUB, bold = charging
            ).apply { setPadding(0, 6.dp, 0, 2.dp) })
            // 云端 hevMileage 偶有大于总里程的脏值：判为无效，EV/HEV 均如实显示 "--"
            val totalOdo = num(d, "totalMileage")?.takeIf { it >= 0 }
            val hevOdo = num(d, "hevMileage")?.takeIf { totalOdo != null && it in 0.0..totalOdo }
            val evOdo = if (totalOdo != null && hevOdo != null) totalOdo - hevOdo else null
            val odo = row().apply { setPadding(0, 6.dp, 0, 0) }
            odo.addView(kvCol("总里程 km", fmtKm(totalOdo), 14f), lpWeight(1f).apply { rightMargin = 6.dp })
            odo.addView(kvCol("EV里程 km", fmtKm(evOdo), 14f), lpWeight(1f).apply { rightMargin = 6.dp })
            odo.addView(kvCol("HEV里程 km", fmtKm(hevOdo), 14f), lpWeight(1f))
            hero.addView(odo)
            val rng = row().apply { setPadding(0, 10.dp, 0, 2.dp) }
            rng.addView(kvCol("纯电续航 km", fmtKm(num(d, "evEndurance")), 14f), lpWeight(1f).apply { rightMargin = 6.dp })
            rng.addView(kvCol("燃油续航 km", fmtKm(num(d, "oilEndurance")), 14f), lpWeight(1f).apply { rightMargin = 6.dp })
            rng.addView(kvCol("综合续航 km", fmtKm(num(d, "enduranceMileage")), 14f), lpWeight(1f))
            hero.addView(rng)
        } else {
            hero.addView(label(
                if (briefLoading) "正在向云端请求实时车况…" else
                    if (briefMsg.isNotEmpty()) briefMsg else "扫码授权后下拉页面，即可读取电量、里程、胎压并远程控制。",
                12.5f, SUB
            ).apply { setPadding(0, 10.dp, 0, 2.dp) })
        }
        if (!canCtrl && !WatchCloud.isLoginLost()) {
            hero.addView(label("尚未扫码授权，云端车况与远程控制暂不可用", 11.5f, SUB)
                .apply { setPadding(0, 10.dp, 0, 0) })
        }
        page.addView(hero)

        // ── 授权引导：仅未授权 / 扫码中 / 登录失效时展开，平时不占版面 ──
        if (lastQr != null || !canCtrl || qrMsg.isNotEmpty()) {
            val authCard = card()
            authCard.addView(label("云端授权", 15f, TEXT, bold = true))
            val qr = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                visibility = if (lastQr == null) View.GONE else View.VISIBLE
                if (lastQr != null) setImageBitmap(lastQr)
            }
            val side = minOf(qrSizePx(), 220.dp)
            val qrLp = if (landscape) {
                LinearLayout.LayoutParams(side, side).apply { gravity = Gravity.CENTER_VERTICAL; rightMargin = 14.dp }
            } else {
                LinearLayout.LayoutParams(side, side).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 8.dp }
            }
            val ops = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            ops.addView(label(qrMsg.ifEmpty {
                if (WatchCloud.isLoginLost()) "云端登录已失效，请用官方比亚迪 App 重新扫码并点确认。"
                else "用官方比亚迪 App 扫码并点确认后，即可显示实时车况与远程控制。"
            }, 12.5f, if (WatchCloud.isLoginLost()) RED else SUB)
                .apply { setPadding(0, 8.dp, 0, 10.dp) })
            val b1 = row()
            b1.addView(action(if (WatchCloud.hasSession()) "重新扫码授权" else "扫码授权", true) { startQr() },
                lpWeight(1f))
            ops.addView(b1)
            if (landscape) {
                val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(qr, qrLp)
                line.addView(ops, lpWeight(1f))
                authCard.addView(line)
            } else {
                authCard.addView(qr, qrLp)
                authCard.addView(ops)
            }
            page.addView(authCard)
        }

        // ── 车身姿态图：四轮胎压气泡 + 门锁 / 门窗 / 尾门状态 ──
        if (d != null &&
            (vis.tireKpa != null || vis.lockState != null || vis.bodyClosed != null || vis.trunkLid != null)
        ) {
            val vc = card()
            val h = row().apply { gravity = Gravity.CENTER_VERTICAL }
            h.addView(label("车况一览", 14.5f, TEXT, bold = true), lpWeight(1f))
            h.addView(label("胎压 · 门窗 · 尾门", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
            vc.addView(h)
            vc.addView(VehicleDiagramView(this).apply { visual = vis },
                LinearLayout.LayoutParams(MATCH_PARENT, if (landscape) 196.dp else 220.dp)
                    .apply { topMargin = 4.dp })

            val winKnown = vis.windows?.filterNotNull().orEmpty()
            val winOpen = winKnown.count { it != 1 }
            val gear = intOf(d, "powerGear")
            val online = intOf(d, "onlineStatus")
            val powerTxt = buildString {
                if (gear == 1) append("熄火")
                if (online == 1) { if (isNotEmpty()) append(" · "); append("在线") }
                else if (online == 0) { if (isNotEmpty()) append(" · "); append("离线") }
            }.ifEmpty { "--" }
            val chips = row().apply { weightSum = 4f; isBaselineAligned = false; setPadding(0, 8.dp, 0, 0) }
            val chipData = listOf(
                Triple("门锁", when (vis.lockState) { true -> "已上锁"; false -> "未上锁"; null -> "--" },
                    when (vis.lockState) { true -> GREEN; false -> WARN; null -> SUB }),
                Triple("车窗", if (winKnown.isEmpty()) "--" else if (winOpen == 0) "四窗已关" else "$winOpen 窗未关",
                    if (winKnown.isEmpty()) SUB else if (winOpen == 0) GREEN else WARN),
                Triple("后备箱", when (vis.trunkLid) { 0 -> "已关闭"; null -> "--"; else -> "已开启" },
                    when (vis.trunkLid) { 0 -> GREEN; null -> SUB; else -> WARN }),
                Triple("电源/在线", powerTxt, if (online == 1) GREEN else SUB)
            )
            chipData.forEachIndexed { i, (t, v, c) ->
                chips.addView(statusChip(t, v, c), lpWeight(1f).apply { if (i > 0) leftMargin = 6.dp })
            }
            vc.addView(chips)
            page.addView(vc)
        }

        // ── 远程控制：卡片实时带出对应车况状态 ──
        addControlCards(d, vis, canCtrl, landscape)

        // ── 其余车况分组（已融合进总览 / 姿态图 / 控制卡的字段不再重复列出） ──
        if (d != null) {
            val skipGroups = setOf("胎压", "车门与车身")
            val skipLabels = setOf(
                "动力电池电量 SOC (%)", "充电状态", "充电功率 (kW)",
                "总里程 (km)", "混动里程 (km)", "油箱油量 (%)", "燃油续航 (km)",
                "纯电续航 (km)", "综合续航 (km)",
                "在线状态", "电源档位", "车速 (km/h)", "云端快照时间"
            )
            for ((g, items) in effectiveGroups(d, skipGroups, skipLabels)) {
                if (items.isEmpty()) continue
                val gc = card()
                gc.addView(label(g, 13f, if (g == "告警与油液") RED else ACCENT, bold = true))
                for ((k, v) in items) {
                    val lr = row().apply { setPadding(0, 5.dp, 0, 0) }
                    lr.addView(label(k, 12.5f, SUB), lpWeight(1f).apply { rightMargin = 10.dp })
                    lr.addView(label(v, 12.5f, if (g == "告警与油液") RED else TEXT, bold = true)
                        .apply { gravity = Gravity.END }, lpWrap())
                    gc.addView(lr)
                }
                page.addView(gc)
            }
        }

        // ── 页尾授权管理（已授权时才出现） ──
        if (canCtrl) {
            val fm = card()
            fm.addView(label("云端授权", 13.5f, TEXT, bold = true))
            val vin = CredentialManager.get(CredentialManager.BLE_WATCH_VIN, "")
            val masked = if (vin.length >= 10) "${vin.take(6)}****${vin.takeLast(4)}" else vin
            fm.addView(label(if (masked.isEmpty()) "已绑定车辆" else "已绑定车辆 VIN：$masked",
                12f, SUB).apply { setPadding(0, 6.dp, 0, 10.dp) })
            val ar = row()
            ar.addView(action("重新扫码", false) { startQr() }, lpWeight(1f).apply { rightMargin = 8.dp })
            ar.addView(action("清除授权", false) {
                styledDialog(
                    eyebrow = "云端授权",
                    title = "清除云端授权",
                    desc = "清除后需重新用官方比亚迪 App 扫码，已保存的充电记录不会删除。",
                    primary = "清除",
                    danger = true
                ) {
                    WatchQrService.cancel()
                    endNet(qrNetId)
                    WatchQrService.clearSession()
                    WatchCloud.clearLoginLost()
                    lastQr = null
                    qrMsg = ""
                    briefJson = null
                    briefMsg = ""
                    ctrlMsg = ""
                    ctrlOverride = null
                    ctrlOverrideAt = 0L
                    ChargeStore.clearCtrlOverride()
                    render()
                }
            }, lpWeight(1f))
            fm.addView(ar)
            page.addView(fm)
        }

        val note = card()
        note.addView(label("小提示", 13f, ACCENT, bold = true))
        note.addView(label(
            "云端这个通道不返回执行终态，结果如实显示「已下发」；锁车后约 1 秒起读实时车况复核门锁。" +
                "后备箱与车窗合为单卡，按当前车况切换开/关、关窗/透气动作；关窗/透气需车辆熄火（关窗为四窗全关，不支持单扇），开/关尾门需电动尾门且只动尾门、不改变四门门锁。" +
                "熄火走 CLOSEAIR（关空调指令），下发后本地记住「已熄火」。" +
                "顶部「云端快照」为车机最近一次上报，「本地状态」为下发后本地记住的值，下拉页面同步云端并以云端为准。",
            11.5f, SUB
        ).apply { setPadding(0, 6.dp, 0, 0) })
        page.addView(note)
    }

    private fun fmtNum(v: Double): String =
        if (v == v.toInt().toDouble()) "${v.toInt()}" else String.format("%.1f", v)

    private fun visualOf(d: JSONObject?): VehicleVisual {
        if (d == null) return VehicleVisual()
        fun i(k: String): Int? = intOf(d, k)?.takeIf { it != -999 && it != -1 && it != 999 && it >= 0 }
        val tires = arrayOf(
            i("leftFrontTirepressure"), i("rightFrontTirepressure"),
            i("leftRearTirepressure"), i("rightRearTirepressure")
        )
        val tstat = arrayOf(
            i("leftFrontTireStatus"), i("rightFrontTireStatus"),
            i("leftRearTireStatus"), i("rightRearTireStatus")
        )
        val locks = arrayOf(
            i("leftFrontDoorLock"), i("rightFrontDoorLock"),
            i("leftRearDoorLock"), i("rightRearDoorLock")
        )
        val wins = arrayOf(
            i("leftFrontWindow"), i("rightFrontWindow"),
            i("leftRearWindow"), i("rightRearWindow")
        )
        val lockState = when {
            locks.all { it == 2 } -> true
            locks.any { it != null && it != 2 } -> false
            else -> null
        }
        return VehicleVisual(
            tireKpa = tires.takeIf { it.any { v -> v != null } },
            tireStatus = tstat.takeIf { it.any { v -> v != null } },
            doorLocks = locks.takeIf { it.any { v -> v != null } },
            windows = wins.takeIf { it.any { v -> v != null } },
            trunkLid = i("trunkLid"),
            locked = lockState
        )
    }

    /** 姿态图下方的状态小卡：标题 + 状态值，水平居中。 */
    private fun statusChip(title: String, value: String, color: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = 56.dp
            background = round(SOFT, 10f)
            setPadding(4.dp, 8.dp, 4.dp, 8.dp)
            addView(label(title, 10f, SUB).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(label(value, 12f, color, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, 3.dp, 0, 0)
            }, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    // ────────────────────────── ④ 远程控制 ──────────────────────────

    private data class CtrlUi(
        val icon: Int, val hint: String, val detail: String, val tip: String
    )

    private fun ctrlUi(cmd: WatchControl.Cmd): CtrlUi = when (cmd) {
        WatchControl.Cmd.LOCK -> CtrlUi(
            R.drawable.ic_ctrl_lock, "",
            "将向车辆下发「锁车」指令，四门上锁。",
            "锁车后约 1 秒起自动拉车况复核，锁好立即出结果。请勿连续频繁下发。")
        WatchControl.Cmd.UNLOCK -> CtrlUi(
            R.drawable.ic_ctrl_unlock, "请确认周边安全",
            "将向车辆下发「解锁」指令，四门解锁。",
            "解锁属于高风险操作，请确认车辆周围环境安全。请勿连续频繁下发。")
        WatchControl.Cmd.FIND -> CtrlUi(
            R.drawable.ic_ctrl_find, "",
            "车辆会响应灯光/鸣笛，方便在停车场找到它。",
            "寻车为一次性动作，车况里没有对应状态，请留意车辆响应。请勿连续频繁下发。")
        WatchControl.Cmd.CLOSEWINDOW -> CtrlUi(
            R.drawable.ic_ctrl_window, "需车辆熄火",
            "将向车辆下发「关车窗」指令，四门车窗全部关闭（不支持只关单扇）。",
            "需在车辆熄火状态下使用，否则云端会返回 code=283。请勿连续频繁下发。")
        WatchControl.Cmd.DOWNWINDOW -> CtrlUi(
            R.drawable.ic_ctrl_vent, "需车辆熄火",
            "将向车辆下发「车窗透气」指令，四门车窗各降透气档。",
            "需在车辆熄火状态下使用，否则云端会返回 code=283。请勿连续频繁下发。")
        WatchControl.Cmd.OPENTRUNK -> CtrlUi(
            R.drawable.ic_ctrl_trunk_open, "需电动尾门",
            "将向车辆下发「开后备箱」指令，只开启电动尾门，不改变四门门锁。",
            "需车辆配备电动尾门；与官方 App 一致，开尾门不会解锁车辆，关尾门也不会自动落锁。" +
                "请勿连续频繁下发。")
        WatchControl.Cmd.CLOSETRUNK -> CtrlUi(
            R.drawable.ic_ctrl_trunk_close, "需电动尾门",
            "将向车辆下发「关后备箱」指令，关闭电动尾门。",
            "需车辆配备电动尾门。请勿连续频繁下发。")
        WatchControl.Cmd.OFF -> CtrlUi(
            R.drawable.ic_ctrl_off, "关空调联动",
            "将向车辆下发「熄火」指令；扫码通道底层为 CLOSEAIR（关空调指令），实测可联动车辆熄火。",
            "部分车型只关空调、不动发动机；下发后本地会记住已熄火状态，下拉页面可核对真实电源档位。" +
                "请勿连续频繁下发。")
    }

    /** 控制卡动态定义：后备箱与车窗按当前车况决定动作；判据不足时 cmd=null 并禁用。 */
    private data class CtrlSlot(
        val title: String,
        val icon: Int,
        val hint: String,
        val hintColor: Int,
        val cmd: WatchControl.Cmd?,
        val local: Boolean = false
    )

    /** 6 张控制卡：锁车 / 解锁 / 寻车 / 车窗(关窗↔透气) / 后备箱(开↔关) / 熄火。 */
    private fun ctrlSlots(d: JSONObject?, vis: VehicleVisual): List<CtrlSlot> {
        val lockUi = ctrlUi(WatchControl.Cmd.LOCK)
        val unlockUi = ctrlUi(WatchControl.Cmd.UNLOCK)
        val findUi = ctrlUi(WatchControl.Cmd.FIND)
        val offUi = ctrlUi(WatchControl.Cmd.OFF)
        val (lockHint, lockColor) = ctrlHint(WatchControl.Cmd.LOCK, d, vis, lockUi.hint)
        val (findHint, findColor) = ctrlHint(WatchControl.Cmd.FIND, d, vis, findUi.hint)
        val (offHint, offColor) = ctrlHint(WatchControl.Cmd.OFF, d, vis, offUi.hint)
        val unknown = "状态未知 · 请刷新"

        val winSlot = run {
            val wins = vis.windows
            val local = ctrlOverride?.has("leftFrontWindow") == true
            when {
                wins == null || wins.size != 4 || wins.any { it == null } ->
                    CtrlSlot("车窗", R.drawable.ic_ctrl_window, unknown, SUB, null)
                wins.all { it == 1 } ->
                    CtrlSlot("车窗透气", R.drawable.ic_ctrl_vent, "四窗已关", GREEN,
                        WatchControl.Cmd.DOWNWINDOW, local)
                else -> {
                    val open = wins.count { it != 1 }
                    CtrlSlot("关车窗", R.drawable.ic_ctrl_window, "$open 窗未关", WARN,
                        WatchControl.Cmd.CLOSEWINDOW, local)
                }
            }
        }
        val trunkSlot = run {
            val local = ctrlOverride?.has("trunkLid") == true
            when {
                vis.trunkLid == null ->
                    CtrlSlot("后备箱", R.drawable.ic_ctrl_trunk_open, unknown, SUB, null)
                vis.trunkLid == 0 ->
                    CtrlSlot("开后备箱", R.drawable.ic_ctrl_trunk_open, "尾门已关", GREEN,
                        WatchControl.Cmd.OPENTRUNK, local)
                else ->
                    CtrlSlot("关后备箱", R.drawable.ic_ctrl_trunk_close, "尾门已开", WARN,
                        WatchControl.Cmd.CLOSETRUNK, local)
            }
        }
        return listOf(
            CtrlSlot("锁车", lockUi.icon, lockHint, lockColor, WatchControl.Cmd.LOCK),
            CtrlSlot("解锁", unlockUi.icon, unlockUi.hint, SUB, WatchControl.Cmd.UNLOCK),
            CtrlSlot("寻车", findUi.icon, findHint, findColor, WatchControl.Cmd.FIND),
            winSlot,
            trunkSlot,
            CtrlSlot("熄火", offUi.icon, offHint, offColor, WatchControl.Cmd.OFF,
                ctrlOverride?.has("powerGear") == true)
        )
    }

    /** 6 张云控卡片，后备箱与车窗按当前状态切换动作，其余带出对应实时车况。 */
    private fun addControlCards(d: JSONObject?, vis: VehicleVisual, canCtrl: Boolean, landscape: Boolean) {
        val cols = if (landscape) 4 else 3
        val ctrl = card()
        val ch = row().apply { gravity = Gravity.CENTER_VERTICAL }
        ch.addView(label("远程控制", 17f, TEXT, bold = true), lpWeight(1f))
        ch.addView(label("点击卡片二次确认", 11f, SUB).apply { gravity = Gravity.END }, lpWrap())
        ctrl.addView(ch)
        ctrl.addView(label("经比亚迪云端下发，后备箱与车窗按当前状态切换动作；状态未知时请先下拉刷新。请勿连续频繁下发。", 11.5f, SUB)
            .apply { setPadding(0, 5.dp, 0, 0) })
        if (!canCtrl) {
            ctrl.addView(label("尚未扫码授权或登录已失效，授权后即可使用", 11.5f, RED, bold = true)
                .apply { setPadding(0, 8.dp, 0, 0) })
        }
        if (ctrlMsg.isNotEmpty()) {
            val ok = ctrlMsg.contains("已下发") || ctrlMsg.contains("已上锁")
            val fail = ctrlMsg.contains("失败") || ctrlMsg.contains("未全部上锁")
            ctrl.addView(label(ctrlMsg, 12.5f,
                if (fail) RED else if (ok) GREEN else SUB, bold = ok || fail)
                .apply { setPadding(0, 10.dp, 0, 0) })
        }

        val cellMinH = if (landscape) 94.dp else 102.dp
        val cooldown = System.currentTimeMillis() < ctrlCooldownUntil
        ctrlSlots(d, vis).chunked(cols).forEachIndexed { rowIdx, rowSlots ->
            val r = row().apply {
                weightSum = cols.toFloat()
                isBaselineAligned = false
            }
            rowSlots.forEach { slot ->
                var hint = slot.hint
                if (slot.local && slot.cmd != null && hint.isNotBlank()) hint = "$hint · 本地"
                val busy = ctrlBusy != null && ctrlBusy == slot.cmd
                val c = controlCard(slot, hint,
                    canCtrl && slot.cmd != null && ctrlBusy == null && !cooldown, busy, cellMinH)
                // 每卡左右各 4dp、weight 均分：列宽严格一致，末行单卡也不会被拉满整行
                r.addView(c, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    leftMargin = 4.dp
                    rightMargin = 4.dp
                })
            }
            ctrl.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 12.dp + if (rowIdx > 0) 8.dp else 0 })
        }
        page.addView(ctrl)
    }

    /** 卡片上的实时状态短标；无车况判据时退回条件提示。 */
    private fun ctrlHint(
        cmd: WatchControl.Cmd, d: JSONObject?, vis: VehicleVisual, fallback: String
    ): Pair<String, Int> {
        val empty = if (fallback.isEmpty()) " " else fallback
        return when (cmd) {
            WatchControl.Cmd.LOCK -> when (vis.lockState) {
                true -> "● 已上锁" to GREEN
                false -> "● 未上锁" to WARN
                null -> empty to SUB
            }
            WatchControl.Cmd.FIND -> when (intOf(d, "onlineStatus")) {
                1 -> "车辆在线" to GREEN
                0 -> "车辆离线" to SUB
                else -> empty to SUB
            }
            WatchControl.Cmd.OFF -> when (intOf(d, "powerGear")) {
                1 -> "● 已熄火" to GREEN
                3 -> "● 已上电" to WARN
                else -> empty to SUB
            }
            else -> empty to SUB
        }
    }

    /** 紧凑等高卡片式指令按钮：图标 + 标题 + 实时状态/条件短标，整卡居中可点。 */
    private fun controlCard(
        slot: CtrlSlot, hint: String, enabled: Boolean, busy: Boolean, minH: Int
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = minH
        background = round(SOFT, 12f)
        setPadding(8.dp, 11.dp, 8.dp, 11.dp)
        isEnabled = enabled
        isClickable = enabled
        alpha = if (enabled) 1f else 0.45f
        setOnClickListener { slot.cmd?.let { confirmControl(it) } }

        addView(ImageView(context).apply {
            setImageResource(slot.icon)
            drawable?.setTint(ACCENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(28.dp, 28.dp).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(label(if (busy) "${slot.title}中…" else slot.title, 13f, TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 7.dp, 0, 0)
        }, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(label(hint, 10f, slot.hintColor, bold = slot.hintColor != SUB).apply {
            gravity = Gravity.CENTER
            setPadding(0, 3.dp, 0, 0)
        }, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // ────────────────────────── ⑤ 设置 ──────────────────────────

    /** 充电兜底监测开关：默认关，仅在自动记账与扫码授权都就绪时允许开启。 */
    private fun togglePollFallback() {
        if (ChargePollService.enabled()) {
            ChargePollService.setEnabled(false)
            ChargePollService.stop(this)
            Toast.makeText(this, "已关闭充电兜底监测", Toast.LENGTH_SHORT).show()
            render()
            return
        }
        if (!ChargeEngine.autoEnabled()) {
            styledDialog(
                eyebrow = "充电兜底监测",
                title = "请先开启自动记账",
                desc = "兜底监测只负责按间隔读取车况并交给自动记账状态机；当前自动记账已关闭，开启后再启用兜底监测。",
                primary = "知道了"
            )
            return
        }
        if (!WatchCloud.hasSession()) {
            styledDialog(
                eyebrow = "充电兜底监测",
                title = "请先扫码授权云端通道",
                desc = "兜底监测需要读取车况快照，请先在「车辆」页完成扫码授权后再开启。",
                primary = "知道了"
            )
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
            Toast.makeText(this, "请先允许「通知栏提醒」，再开启兜底监测", Toast.LENGTH_SHORT).show()
            return
        }
        ChargePollService.setEnabled(true)
        ChargePollService.start(this)
        render()
        // 前台服务若被系统拦截（通知权限 / 后台启动限制），回滚开关并明确告知，避免「看着开了却没运行」
        handler.postDelayed({
            if (!isFinishing) {
                when {
                    ChargePollService.isRunning() -> {
                        ChargePollService.refreshNotification(this)
                        Toast.makeText(this, "已开启 · 通知栏可点此关闭", Toast.LENGTH_SHORT).show()
                    }
                    ChargePollService.enabled() -> {
                        ChargePollService.setEnabled(false)
                        render()
                        styledDialog(
                            eyebrow = "充电兜底监测",
                            title = "系统未允许后台监测启动",
                            desc = "请先允许本应用的「通知栏提醒」与后台运行权限，再重新开启兜底监测。官方充电通知记账不受影响。",
                            primary = "去设置通知权限",
                            onPrimary = { launchPermission(PermissionHub.items(this).first { it.key == "post" }) }
                        )
                    }
                }
            }
        }, 800)
    }

    private fun renderSettings() {
        if (!updateQuietChecked) {
            updateQuietChecked = true
            checkAppUpdate(true)
        }
        val autoOn = ChargeEngine.autoEnabled()

        val pc = card()
        pc.addView(label("权限与授权", 15f, TEXT, bold = true))
        pc.addView(label("逐项点击开启，返回后自动更新状态", 12f, SUB)
            .apply { setPadding(0, 4.dp, 0, 10.dp) })
        PermissionHub.items(this).forEach { item ->
            val badge = permissionBadge(item.state)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(SOFT, 10f)
                setPadding(12.dp, 9.dp, 12.dp, 9.dp)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = 8.dp }
            }
            val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(label(item.title, 13.5f, TEXT, bold = true), lpWeight(1f).apply { rightMargin = 8.dp })
            top.addView(label(badge.first, 12f, badge.second, bold = true), lpWrap())
            box.addView(top)
            val bottom = row().apply { setPadding(0, 4.dp, 0, 0); gravity = Gravity.CENTER_VERTICAL }
            bottom.addView(label(item.desc, 11.5f, SUB), lpWeight(1f).apply { rightMargin = 8.dp })
            bottom.addView(action(item.buttonText, !item.granted, true) {
                launchPermission(item)
            }, lpWrap())
            box.addView(bottom)
            pc.addView(box)
        }
        page.addView(pc)

        val cs = card()
        cs.addView(label("通知监听自检", 15f, TEXT, bold = true))
        cs.addView(label("仅靠官方比亚迪 App 充电提醒即时记账并优先取通知电量；无定时闹钟、无常驻服务、不保活。充电前打开一次本 App 会自动免授权恢复监听，也可点下方「恢复监听」", 12f, SUB)
            .apply { setPadding(0, 4.dp, 0, 10.dp) })
        PermissionHub.notificationSelfCheck(this).forEach { (k, v) ->
            val lr = row().apply { setPadding(0, 5.dp, 0, 0); gravity = Gravity.CENTER_VERTICAL }
            lr.addView(label(k, 12.5f, SUB), lpWrap().apply { rightMargin = 10.dp })
            lr.addView(label(v, 12f, TEXT, bold = true).apply { gravity = Gravity.END }, lpWeight(1f))
            cs.addView(lr)
        }
        val rs = row().apply { setPadding(0, 10.dp, 0, 0) }
        rs.addView(action("直达通知使用权", true) {
            launchPermission(PermissionHub.items(this).first { it.key == "notify" })
        }, lpWeight(1f).apply { rightMargin = 6.dp })
        rs.addView(action("恢复监听", false) {
            lastRestoreAt = System.currentTimeMillis()
            PermissionHub.restoreNotifyListener(this) { ok ->
                runCatching {
                    if (!isFinishing) {
                        if (!ok) Toast.makeText(this, "系统仍未绑定监听，授权条目见上方自检", Toast.LENGTH_SHORT).show()
                        render()
                    }
                }
            }
        }, lpWeight(1f))
        cs.addView(rs)
        val rs2 = row().apply { setPadding(0, 8.dp, 0, 0) }
        rs2.addView(action("刷新", false) { render() }, lpWeight(1f).apply { rightMargin = 6.dp })
        rs2.addView(action("复制诊断", false) {
            val lines = PermissionHub.notificationSelfCheck(this).map { "${it.first}：${it.second}" }
            val ev = runCatching { ChargeStore.events(10).map { it.second } }.getOrDefault(emptyList())
            val report = listOf(
                "比亚迪用车助手 v${appVersion().first} (code ${appVersion().second}) · ${packageName}",
                "系统 Android ${Build.VERSION.SDK_INT}"
            ) + lines + listOf("── 最近事件 ──") + ev
            runCatching {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("诊断信息", report.joinToString("\n")))
                Toast.makeText(this, "诊断信息已复制，可粘贴发我", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(this, "复制失败：$it", Toast.LENGTH_SHORT).show() }
        }, lpWeight(1f))
        cs.addView(rs2)
        page.addView(cs)

        val c1 = card()
        c1.addView(label("自动记录", 15f, TEXT, bold = true))
        val ar1 = row().apply { setPadding(0, 8.dp, 0, 0); gravity = Gravity.CENTER_VERTICAL }
        ar1.addView(label("自动记账开关", 13f, TEXT), lpWeight(1f))
        ar1.addView(action(if (autoOn) "已开启 · 点此关闭" else "已关闭 · 点此开启", autoOn, true) {
            ChargeEngine.setAutoEnabled(!autoOn)
            Toast.makeText(this, if (autoOn) "已关闭自动记录" else "已开启自动记录", Toast.LENGTH_SHORT).show()
            render()
        }, lpWrap())
        c1.addView(ar1)
        c1.addView(label(
            "官方比亚迪 App 弹出开始/结束充电提醒时立即记账，起止电量优先取通知中的「当前电量」。默认无常驻服务；若手机杀后台导致监听断开，重新打开本 App 即可恢复。偶尔漏通知时可在下方开启低频兜底监测。",
            12f, SUB
        ).apply { setPadding(0, 8.dp, 0, 10.dp) })

        val pollOn = ChargePollService.enabled()
        val pollRunning = ChargePollService.isRunning()
        val pollInterval = ChargePollService.intervalSec()
        val pollStatus = when {
            !pollOn -> "未开启"
            pollRunning -> "运行中 · 每 ${pollInterval}s"
            else -> "已开启 · 回前台自动续上"
        }
        val pb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SOFT, 10f)
            setPadding(12.dp, 10.dp, 12.dp, 10.dp)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val pr = row().apply { gravity = Gravity.CENTER_VERTICAL }
        pr.addView(label("充电兜底监测", 13f, TEXT, bold = true), lpWeight(1f).apply { rightMargin = 8.dp })
        pr.addView(label(pollStatus, 11.5f, if (pollOn && pollRunning) GREEN else SUB, bold = true), lpWrap())
        pb.addView(pr)
        pb.addView(label(
            "以官方通知为主；手动开启后按间隔拉一次车况补记，充电结束或满 2 小时自动停止，期间有一条低优先级常驻通知，点一下即可停止。",
            11.5f, SUB
        ).apply { setPadding(0, 5.dp, 0, 8.dp) })
        val pr3 = row().apply { gravity = Gravity.CENTER_VERTICAL }
        pr3.addView(label("轮询间隔", 12f, SUB), lpWrap().apply { rightMargin = 10.dp })
        for (sec in ChargePollService.INTERVALS) {
            pr3.addView(action("${sec}s", sec == pollInterval, true) {
                val changed = sec != ChargePollService.intervalSec()
                ChargePollService.setIntervalSec(sec)
                if (changed && ChargePollService.isRunning()) {
                    ChargePollService.stop(this)
                    handler.postDelayed({
                        if (!isFinishing) {
                            ChargePollService.start(this)
                            render()
                        }
                    }, 300)
                } else render()
            }, lpWrap().apply { rightMargin = 6.dp })
        }
        pb.addView(pr3)
        c1.addView(pb)
        val br = row().apply { setPadding(0, 10.dp, 0, 0) }
        br.addView(action(if (pollOn) "关闭兜底监测" else "开启兜底监测", false) {
            togglePollFallback()
        }, lpWeight(1f).apply { rightMargin = 8.dp })
        br.addView(action("立即采样", false) {
            ChargeEngine.sample("手动")
            Toast.makeText(this, "已触发一次采样，稍后刷新查看", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ refreshAll() }, 5000)
        }, lpWeight(1f))
        c1.addView(br)
        page.addView(c1)

        val c2 = card()
        c2.addView(label("车辆参数", 15f, TEXT, bold = true))
        c2.addView(label("电池容量用于按充电前后电量差估算桩端度数；损耗补偿折算充电桩/电表与进电池净电量的差（默认 8%，可调 0~30%，不影响手填度数）。默认油价用于加油记录推算金额；油箱容积用于「开始/结束加油」按油量百分比差估算升数（海狮 05 DM-i 默认 65 L）。",
            12f, SUB).apply { setPadding(0, 6.dp, 0, 10.dp) })
        val cap = row().apply { gravity = Gravity.CENTER_VERTICAL }
        cap.addView(label("容量 (kWh)", 13f, TEXT), lpWrap().apply { rightMargin = 8.dp })
        val capEdit = EditText(this).apply {
            setText(ChargeStore.capacityKwh().toString())
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 14f
            setTextColor(TEXT)
            setPadding(10.dp, 6.dp, 10.dp, 6.dp)
            background = round(SOFT, 10f)
        }
        capacityEdit = capEdit
        cap.addView(capEdit, LinearLayout.LayoutParams(120.dp, ViewGroup.LayoutParams.WRAP_CONTENT))
        cap.addView(action("保存", true) {
            val v = capacityEdit?.text?.toString()?.toDoubleOrNull()
            if (v != null && v > 0.1 && v < 200) {
                ChargeStore.setCapacityKwh(v)
                Toast.makeText(this, "已保存电池容量：$v kWh", Toast.LENGTH_SHORT).show()
                render()
            } else {
                Toast.makeText(this, "请输入 0.1 ~ 200 之间的容量", Toast.LENGTH_SHORT).show()
            }
        }, lpWrap().apply { leftMargin = 8.dp })
        c2.addView(cap)

        val loss = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 10.dp, 0, 0) }
        loss.addView(label("损耗补偿 (%)", 13f, TEXT), lpWrap().apply { rightMargin = 8.dp })
        val lossEdit = EditText(this).apply {
            setText(String.format("%.0f", ChargeStore.lossRate() * 100.0))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 14f
            setTextColor(TEXT)
            setPadding(10.dp, 6.dp, 10.dp, 6.dp)
            background = round(SOFT, 10f)
        }
        loss.addView(lossEdit, LinearLayout.LayoutParams(120.dp, ViewGroup.LayoutParams.WRAP_CONTENT))
        loss.addView(action("保存", true) {
            val pct = lossEdit.text?.toString()?.toDoubleOrNull()
            if (pct != null && pct in 0.0..30.0) {
                ChargeStore.setLossRate(pct / 100.0)
                Toast.makeText(this, "已保存损耗补偿：$pct%", Toast.LENGTH_SHORT).show()
                render()
            } else {
                Toast.makeText(this, "请输入 0 ~ 30 之间的百分比", Toast.LENGTH_SHORT).show()
            }
        }, lpWrap().apply { leftMargin = 8.dp })
        c2.addView(loss)

        val fuelPrice = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 10.dp, 0, 0) }
        fuelPrice.addView(label("默认油价 (元/L)", 13f, TEXT), lpWrap().apply { rightMargin = 8.dp })
        val priceEdit = EditText(this).apply {
            setText(String.format("%.2f", FuelStore.defaultPrice()))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 14f
            setTextColor(TEXT)
            setPadding(10.dp, 6.dp, 10.dp, 6.dp)
            background = round(SOFT, 10f)
        }
        priceEditView = priceEdit
        fuelPrice.addView(priceEdit, LinearLayout.LayoutParams(108.dp, ViewGroup.LayoutParams.WRAP_CONTENT))
        fuelPrice.addView(action("保存", true, small = true) {
            val v = priceEdit.text?.toString()?.toDoubleOrNull()
            if (v != null && v > 0.1 && v < 50.0) {
                FuelStore.setDefaultPrice(v)
                FuelStore.setPriceAuto(false)
                Toast.makeText(this, "已保存默认油价：$v 元/L（手动）", Toast.LENGTH_SHORT).show()
                render()
            } else {
                Toast.makeText(this, "请输入 0.1 ~ 50 之间的油价", Toast.LENGTH_SHORT).show()
            }
        }, lpWrap().apply { leftMargin = 8.dp })
        fuelPrice.addView(action("自动", false, small = true) {
            FuelStore.setPriceAuto(true)
            priceStatusView?.text = "自动获取中…"
            FuelPriceAuto.refresh(this) { r ->
                if (isFinishing || isDestroyed) return@refresh
                applyAutoPriceUi(r)
                if (r != null)
                    Toast.makeText(applicationContext, "已按定位油价更新：${r.meta}", Toast.LENGTH_SHORT).show()
                else
                    Toast.makeText(applicationContext, "自动获取失败，保留原油价", Toast.LENGTH_SHORT).show()
            }
        }, lpWrap().apply { leftMargin = 8.dp })
        c2.addView(fuelPrice)
        priceStatusView = label(FuelPriceAuto.statusText(), 11.5f, SUB).apply { setPadding(0, 5.dp, 0, 0) }
        c2.addView(priceStatusView)

        val tank = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 10.dp, 0, 0) }
        tank.addView(label("油箱容积 (L)", 13f, TEXT), lpWrap().apply { rightMargin = 8.dp })
        val tankEdit = EditText(this).apply {
            setText(String.format("%.0f", FuelEngine.tankLiters()))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 14f
            setTextColor(TEXT)
            setPadding(10.dp, 6.dp, 10.dp, 6.dp)
            background = round(SOFT, 10f)
        }
        tank.addView(tankEdit, LinearLayout.LayoutParams(120.dp, ViewGroup.LayoutParams.WRAP_CONTENT))
        tank.addView(action("保存", true) {
            val v = tankEdit.text?.toString()?.toDoubleOrNull()
            if (v != null && v in 20.0..200.0) {
                FuelEngine.setTankLiters(v)
                Toast.makeText(this, "已保存油箱容积：$v L", Toast.LENGTH_SHORT).show()
                render()
            } else {
                Toast.makeText(this, "请输入 20 ~ 200 之间的容积", Toast.LENGTH_SHORT).show()
            }
        }, lpWrap().apply { leftMargin = 8.dp })
        c2.addView(tank)
        page.addView(c2)

        val cp = card()
        cp.addView(label("字段预设", 15f, TEXT, bold = true))
        val configured = PresetManager.FIELDS.keys.count { PresetManager.list(it).isNotEmpty() }
        val presetSummary = if (configured == 0) "尚未配置预设" else "已配置 $configured 个字段的预设"
        cp.addView(label("给场所、电量、度数、里程、费用、备注等字段设置常用值；填记录时可选预设，也可手动输入。$presetSummary",
            12f, SUB).apply { setPadding(0, 6.dp, 0, 10.dp) })
        cp.addView(action("管理预设值", true) { showPresetManager() }, lpWrap())
        page.addView(cp)

        val cj = card()
        cj.addView(label("坚果云同步（WebDAV）", 15f, TEXT, bold = true))
        val jcfg = JianguoyunConfig.get()
        val jStatus = when {
            !jcfg.isReady -> "未配置"
            jcfg.lastSyncAt > 0L ->
                "已配置：${jcfg.account} · 上次 ${ChargeStore.fmt("MM-dd HH:mm").format(Date(jcfg.lastSyncAt))}"
            else -> "已配置：${jcfg.account}"
        }
        cj.addView(label(jStatus, 13f, if (jcfg.isReady) GREEN else SUB)
            .apply { setPadding(0, 8.dp, 0, 6.dp) })
        cj.addView(label(
            "在坚果云网页版「安全选项 → 第三方应用管理」生成应用密码。配置后：打开 App 或回前台自动刷新车况并与坚果云比对合并，" +
                "其他页面下拉只同步本页相关内容；充电、加油记录有增删改时各自自动上传备份，无改动不上传；手动「覆盖云端」以本地为准直接覆盖、不合并；" +
                "历史行程以车机为准，手机仅下载查看。三条云端路径均可在「修改配置」中分别指定。",
            12f, SUB
        ).apply { setPadding(0, 0, 0, 10.dp) })
        val jr1 = row()
        jr1.addView(action(if (jcfg.isReady) "修改配置" else "配置坚果云", true, true) {
            showJianguoyunConfig()
        }, lpWeight(1f).apply { rightMargin = 8.dp })
        jr1.addView(action("测试连接", false, true) {
            webDav("测试坚果云连接", { cfg -> JianguoyunSync.test(cfg) })
        }, lpWeight(1f))
        cj.addView(jr1)
        val jr2 = row().apply { setPadding(0, 8.dp, 0, 0) }
        jr2.addView(action("覆盖云端", false, true) {
            webDav("覆盖云端备份", { cfg ->
                ChargeAutoSync.uploadManual(cfg)
            }) { it }
        }, lpWeight(1f).apply { rightMargin = 8.dp })
        jr2.addView(action("下载合并", false, true) {
            webDav("下载合并云端", { cfg ->
                "下载合并完成：" + ChargeAutoSync.downloadMergeAll(cfg)
            })
        }, lpWeight(1f))
        cj.addView(jr2)
        val jr3 = row().apply { setPadding(0, 8.dp, 0, 0) }
        jr3.addView(action("立即同步行程", false, true) { syncCarTrips(true) }, lpWeight(1f))
        cj.addView(jr3)
        if (jcfg.lastSyncMsg.isNotEmpty()) {
            cj.addView(label("上次结果：${jcfg.lastSyncMsg}", 11.5f, SUB)
                .apply { setPadding(0, 8.dp, 0, 0) })
        }
        page.addView(cj)

        val c3 = card()
        c3.addView(label("云端授权", 15f, TEXT, bold = true))
        val vin = CredentialManager.get(CredentialManager.BLE_WATCH_VIN, "")
        val masked = if (vin.length >= 10) "${vin.take(6)}****${vin.takeLast(4)}" else vin
        c3.addView(label(
            when {
                WatchCloud.isLoginLost() -> "登录失效，请重新扫码授权"
                WatchCloud.hasSession() -> "已授权车辆 VIN：$masked"
                else -> "未授权"
            }, 13f, if (WatchCloud.isLoginLost()) RED else TEXT
        ).apply { setPadding(0, 8.dp, 0, 10.dp) })
        val ar = row()
        ar.addView(action("重新扫码", false) {
            tab = TAB_STATUS
            render()
            startQr()
        }, lpWeight(1f).apply { rightMargin = 8.dp })
        ar.addView(action("清空充电记录", false) {
            styledDialog(
                eyebrow = "数据清理",
                title = "清空充电记录",
                desc = "将删除本机所有充电明细与采样事件，且不可恢复。",
                primary = "确认清空",
                danger = true
            ) {
                ChargeStore.clearRecords()
                Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
                render()
            }
        }, lpWeight(1f))
        c3.addView(ar)
        page.addView(c3)

        val c4 = card()
        val dr = row()
        dr.addView(label("诊断与日志", 14f, TEXT, bold = true), lpWeight(1f))
        dr.addView(action(if (showDiag) "收起" else "展开", false, true) {
            showDiag = !showDiag
            render()
        }, lpWrap())
        c4.addView(dr)
        if (showDiag) {
            val tools = row().apply { setPadding(0, 10.dp, 0, 8.dp) }
            tools.addView(action("加密通道自检", false, true) {
                val self = WatchChan.selftest(this)
                diagText = if (self.isEmpty()) "加密通道自检：全部通过" else "加密通道自检失败：\n$self"
                render()
            }, lpWeight(1f).apply { rightMargin = 6.dp })
            tools.addView(action("采样事件", false, true) {
                val ev = ChargeStore.events(40)
                diagText = if (ev.isEmpty()) "(暂无事件)" else ev.joinToString("\n") { it.second }
                render()
            }, lpWeight(1f).apply { rightMargin = 6.dp })
            tools.addView(action("运行日志", false, true) {
                val live = AppLog.text()
                diagText = live.ifBlank { "(暂无日志)" }
                render()
            }, lpWeight(1f))
            c4.addView(tools)
            if (diagText.isNotEmpty()) {
                c4.addView(scrollText(diagText, 11f, SUB))
            }
        }
        page.addView(c4)

        val c5 = card()
        val about = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }
        icon.layoutParams = LinearLayout.LayoutParams(44.dp, 44.dp).apply { rightMargin = 12.dp }
        val (verName, verCode) = appVersion()
        val aboutCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aboutCol.addView(label("比亚迪用车助手", 15f, TEXT, bold = true))
        aboutCol.addView(label("版本 v$verName · 正式版", 12f, SUB).apply { setPadding(0, 3.dp, 0, 0) })
        about.addView(icon)
        about.addView(aboutCol, lpWeight(1f))
        c5.addView(about)
        listOf(
            "版本号" to "v$verName",
            "版本代码" to verCode.toString(),
            "应用包名" to packageName,
            "作者" to "酷点"
        ).forEach { (k, v) ->
            val lr = row().apply { setPadding(0, 8.dp, 0, 0); gravity = Gravity.CENTER_VERTICAL }
            lr.addView(label(k, 12.5f, SUB), lpWeight(1f).apply { rightMargin = 10.dp })
            lr.addView(label(v, 12.5f, TEXT, bold = true).apply { gravity = Gravity.END }, lpWrap())
            c5.addView(lr)
        }
        c5.addView(label("仓库地址", 12.5f, SUB).apply { setPadding(0, 8.dp, 0, 0) })
        c5.addView(label(AppUpdater.REPO_URL, 11.5f, ACCENT).apply {
            setPadding(0, 3.dp, 0, 0)
            setOnClickListener { openRepoUrl() }
        })
        c5.addView(label(
            "自动记录每次充电的起止电量、时长与度数，查看实时车况与历史行程，并支持坚果云备份与同步。\n\n" +
                "充电起止电量优先取官方充电通知；实时车况、远程控制与充电状态均走比亚迪云端扫码授权。\n\n" +
                "非比亚迪官方应用，仅供个人车辆数据记录使用。",
            12f, SUB
        ).apply { setPadding(0, 12.dp, 0, 2.dp) })
        buildUpdateSection(c5)
        page.addView(c5)
    }

    private fun appVersion(): Pair<String, Long> {
        val pi = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val name = pi?.versionName ?: "—"
        val code = if (Build.VERSION.SDK_INT >= 28) {
            pi?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            pi?.versionCode?.toLong() ?: 0L
        }
        return name to code
    }

    // ────────────────────────── 关于页 · 在线更新 ──────────────────────────

    private fun fmtSize(bytes: Long): String = when {
        bytes <= 0 -> "--"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun buildUpdateSection(c: LinearLayout) {
        val head = row().apply { setPadding(0, 14.dp, 0, 0) }
        head.addView(label("在线更新", 13.5f, TEXT, bold = true), lpWeight(1f))
        val notice = updateRelease != null && updateState != "latest"
        if (notice) {
            head.addView(View(this).apply {
                background = round(RED, 4f)
            }, LinearLayout.LayoutParams(8.dp, 8.dp).apply { leftMargin = 6.dp })
        }
        c.addView(head)

        val (text, color, bold) = when (updateState) {
            "checking" -> Triple("正在检查最新版本…", ACCENT, false)
            "latest" -> Triple("当前已是最新版本", SUB, false)
            "available" -> {
                val r = updateRelease
                Triple("发现新版本：${r?.version ?: ""}" +
                    (if (r != null && r.size > 0) "（${fmtSize(r.size)}）" else ""), ACCENT, true)
            }
            "downloading" -> {
                val r = updateRelease
                val pct = if (updateTotal > 0) (updateCur * 100 / updateTotal).toInt().coerceAtMost(100) else 0
                Triple("正在下载 ${r?.assetName ?: "安装包"}… $pct%" +
                    "（${fmtSize(updateCur)} / ${fmtSize(updateTotal)}）", ACCENT, false)
            }
            "error" -> Triple("更新失败：$updateError", RED, false)
            "downloaded" -> Triple("安装包已下载，请在系统安装界面确认完成更新", GREEN, false)
            else -> Triple("可检查云端是否有新版本", SUB, false)
        }
        c.addView(label(text, 12f, color, bold = bold).apply { setPadding(0, 6.dp, 0, 0) })

        if (updateState == "available") {
            val body = updateRelease?.body?.trim().orEmpty()
            val scroll = BoundedScrollView(this, (300f * resources.displayMetrics.density).toInt()).apply {
                background = round(SOFT, 10f)
                isVerticalScrollBarEnabled = true
                addView(label(body.ifEmpty { "（无更新说明）" }, 12f, TEXT)
                    .apply { setPadding(12.dp, 10.dp, 12.dp, 10.dp) })
            }
            c.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 8.dp })
        }
        if (updateState == "downloading") {
            c.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                if (updateTotal > 0) progress = (updateCur * 100 / updateTotal).toInt().coerceAtMost(100)
                else isIndeterminate = true
                if (Build.VERSION.SDK_INT >= 21) indeterminateTintList =
                    android.content.res.ColorStateList.valueOf(ACCENT)
            }, LinearLayout.LayoutParams(MATCH_PARENT, 6.dp).apply { topMargin = 8.dp })
        }

        val buttons = row().apply { setPadding(0, 10.dp, 0, 0) }
        val primary: Pair<String, () -> Unit>
        val secondary: Pair<String, () -> Unit>?
        when (updateState) {
            "downloading" -> {
                primary = "取消下载" to ::cancelAppUpdateDownload
                secondary = null
            }
            "available" -> {
                primary = "下载并安装" to ::downloadAppUpdate
                secondary = "忽略此版本" to ::ignoreAppUpdate
            }
            "error" -> {
                primary = "重试" to ::downloadAppUpdate
                secondary = "检查更新" to { checkAppUpdate(false) }
            }
            "downloaded" -> {
                primary = "再次安装" to ::installDownloadedUpdate
                secondary = "检查更新" to { checkAppUpdate(false) }
            }
            else -> {
                primary = "检查更新" to { checkAppUpdate(false) }
                secondary = null
            }
        }
        buttons.addView(action(primary.first, true, true, { primary.second() }),
            lpWeight(1f).apply { rightMargin = if (secondary == null) 0.dp else 8.dp })
        if (secondary != null) {
            buttons.addView(action(secondary.first, false, true, { secondary.second() }), lpWeight(1f))
        }
        c.addView(buttons)
    }

    private fun checkAppUpdate(quiet: Boolean) {
        if (updateState == "checking" || updateState == "downloading") return
        updateState = "checking"
        updateError = ""
        if (!quiet) render()
        val netId = beginNet("检查更新")
        if (!quiet) updateNetId = netId
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val rel = withContext(Dispatchers.IO) { AppUpdater.check(this@MainActivity, quiet) }
                updateRelease = rel
                updateState = if (rel == null) "latest" else "available"
                netToast(if (rel == null) "当前已是最新版本" else "发现新版本：${rel.version}", "", true, always = !quiet)
            } catch (t: Throwable) {
                if (quiet) {
                    updateState = "idle"
                } else {
                    updateState = "error"
                    updateError = t.message ?: t.javaClass.simpleName
                    netToast("检查更新失败", updateError, false)
                }
            } finally {
                endNet(netId)
                if (updateNetId == netId) updateNetId = 0
                render()
            }
        }
    }

    private fun downloadAppUpdate() {
        val rel = updateRelease ?: return
        if (updateState == "downloading") return
        updateCanceled.set(false)
        updateCur = 0L
        updateTotal = rel.size
        updateState = "downloading"
        updateError = ""
        render()
        val netId = beginNet("下载更新包")
        updateNetId = netId
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    AppUpdater.download(this@MainActivity, rel, { cur, total ->
                        runOnUiThread {
                            if (updateState != "downloading") return@runOnUiThread
                            updateCur = cur
                            updateTotal = total
                            stepNet(netId, "下载更新包 ${fmtSize(cur)} / ${fmtSize(total)}")
                            render()
                        }
                    }, updateCanceled)
                }
                val ok = AppUpdater.install(this@MainActivity, file)
                AppUpdater.markIgnored(this@MainActivity, rel.tag)
                updateState = "downloaded"
                if (ok) {
                    pendingInstallAfterGrant = AppUpdater.needsInstallPermission(this@MainActivity)
                } else {
                    pendingInstallAfterGrant = true
                    AppUpdater.openInstallPermissionSettings(this@MainActivity)
                }
            } catch (t: Throwable) {
                if (updateCanceled.get()) {
                    updateState = "available"
                } else {
                    updateState = "error"
                    updateError = t.message ?: t.javaClass.simpleName
                    netToast("更新包下载失败", updateError, false)
                }
            } finally {
                endNet(netId)
                if (updateNetId == netId) updateNetId = 0
                render()
            }
        }
    }

    private fun installDownloadedUpdate() {
        val apk = AppUpdater.apkFile(this)
        if (!apk.isFile) {
            downloadAppUpdate()
            return
        }
        if (AppUpdater.install(this, apk)) {
            updateRelease?.tag?.takeIf { it.isNotEmpty() }?.let { AppUpdater.markIgnored(this, it) }
            updateState = "downloaded"
            if (AppUpdater.needsInstallPermission(this)) pendingInstallAfterGrant = true
        } else {
            pendingInstallAfterGrant = true
            AppUpdater.openInstallPermissionSettings(this)
        }
        render()
    }

    private fun cancelAppUpdateDownload() {
        updateCanceled.set(true)
    }

    private fun ignoreAppUpdate() {
        val rel = updateRelease ?: return
        AppUpdater.markIgnored(this, rel.tag)
        updateState = "latest"
        Toast.makeText(this, "已忽略版本 ${rel.version}", Toast.LENGTH_SHORT).show()
        render()
    }

    private fun openRepoUrl() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.REPO_URL))) }
            .onFailure { Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show() }
    }

    /** 冷启动延迟静默检查：整个进程仅一次，尊重忽略标记，失败静默不打扰。 */
    private fun scheduleColdStartUpdateCheck() {
        if (coldStartUpdateChecked) return
        coldStartUpdateChecked = true
        handler.postDelayed({ coldStartCheckUpdate() }, 2500L)
    }

    private fun coldStartCheckUpdate() {
        if (updateState == "checking" || updateState == "downloading") return
        CoroutineScope(Dispatchers.IO).launch {
            val result = runCatching { AppUpdater.check(this@MainActivity, true) }
            val rel = result.getOrNull()
            if (rel == null && result.isFailure) {
                updateQuietChecked = false
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed ||
                    updateState == "checking" || updateState == "downloading") return@withContext
                if (rel == null) {
                    updateState = "latest"
                    if (tab == TAB_SETTINGS) render()
                    return@withContext
                }
                updateRelease = rel
                updateState = "available"
                if (tab == TAB_SETTINGS) render()
                showColdStartUpdateDialog(rel)
            }
        }
    }

    /** 冷启动发现新版本弹窗：取消只关弹窗，不写忽略标记，下次冷启动仍会提示。 */
    private fun showColdStartUpdateDialog(rel: AppUpdater.Release) {
        if (isFinishing || isDestroyed) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 18.dp, 20.dp, 14.dp)
        }
        box.addView(label("发现新版本", 13f, SUB))
        box.addView(label(rel.version, 18f, ACCENT, bold = true).apply {
            setPadding(0, 3.dp, 0, 0)
            isSingleLine = true
        })
        val body = rel.body.trim().ifEmpty { "（无更新说明）" }
        box.addView(BoundedScrollView(this, (300f * resources.displayMetrics.density).toInt()).apply {
            background = round(SOFT, 10f)
            isVerticalScrollBarEnabled = true
            addView(label(body, 12.5f, TEXT).apply { setPadding(12.dp, 10.dp, 12.dp, 10.dp) })
        }, LinearLayout.LayoutParams(MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 12.dp })

        val dlg = AlertDialog.Builder(this).setView(box).setCancelable(true).create()
        box.addView(action("下载并安装", true, false, {
            dlg.dismiss()
            updateRelease = rel
            downloadAppUpdate()
        }).apply { isSingleLine = true },
            LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 14.dp })
        val secondary = row().apply { setPadding(0, 10.dp, 0, 0) }
        secondary.addView(action("取消", false, false, { dlg.dismiss() }).apply { isSingleLine = true },
            lpWeight(1f).apply { rightMargin = 8.dp })
        secondary.addView(action("忽略此版本", false, false, {
            dlg.dismiss()
            updateRelease = rel
            ignoreAppUpdate()
        }).apply { isSingleLine = true }, lpWeight(1f))
        box.addView(secondary)
        dlg.show()
    }

    // ────────────────────────── 数据与交互 ──────────────────────────

    private fun refreshAll() {
        briefJson = ChargeStore.lastSnapshot() ?: briefJson
        render()
    }

    /**
     * 限制内容最大高度的 ScrollView，避免长表单把弹窗底部按钮顶出屏幕；
     * 嵌套在页面滚动容器里时，先自己消费滚动，到顶 / 到底再把事件交还外层。
     */
    private class BoundedScrollView(ctx: Context, private val maxPx: Int) : ScrollView(ctx) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            super.onMeasure(widthSpec, android.view.View.MeasureSpec.makeMeasureSpec(maxPx, android.view.View.MeasureSpec.AT_MOST))
        }

        private var startY = 0f
        private var handedToParent = false

        override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = ev.y
                    handedToParent = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - startY
                    val range = computeVerticalScrollRange() - height
                    val atEdge = range <= 0 || (scrollY <= 0 && dy > 0) ||
                        (scrollY >= range - 2 && dy < 0)
                    if (atEdge != handedToParent) {
                        handedToParent = atEdge
                        parent?.requestDisallowInterceptTouchEvent(!atEdge)
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }

    private fun showJianguoyunConfig() {
        val cfg = JianguoyunConfig.get()
        val scroller = BoundedScrollView(this, (resources.displayMetrics.heightPixels * 0.56).toInt()).apply {
            isScrollContainer = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 4.dp)
        }
        scroller.addView(box)
        fun edit(hint: String, value: String, password: Boolean = false): EditText =
            EditText(this).apply {
                setHint(hint)
                setText(value)
                textSize = 14f
                setTextColor(TEXT)
                setHintTextColor(SUB)
                inputType = if (password)
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT
                setPadding(10.dp, 8.dp, 10.dp, 8.dp)
                background = round(SOFT, 10f)
            }
        fun field(hint: String, value: String, password: Boolean = false): EditText =
            edit(hint, value, password).also {
                box.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = 8.dp })
            }
        fun pathField(title: String, value: String, desc: String): EditText {
            box.addView(label(title, 13f, TEXT, bold = true).apply { setPadding(0, 10.dp, 0, 0) })
            val et = edit(title, value)
            box.addView(et, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 4.dp })
            box.addView(label(desc, 11.5f, SUB).apply { setPadding(0, 4.dp, 0, 0) })
            return et
        }
        val serverEt = field("服务器地址（默认坚果云）", cfg.server)
        val accountEt = field("坚果云账号（邮箱）", cfg.account)
        val passEt = field("应用密码", cfg.password, password = true)
        val chargePathEt = pathField(
            "充电记录路径", cfg.remotePath,
            "存充电起止时间、电量百分比、充电度数与电费 / 服务费；官方通知自动记账和手动补录都写这里。"
        )
        val fuelPathEt = pathField(
            "加油记录路径", cfg.fuelPath,
            "存加油时间、金额、升数、单价、油量百分比与里程；仅手动记账，与充电分开统计。"
        )
        val tripsPathEt = pathField(
            "车机行程路径", cfg.tripsPath,
            "存车机上传的行驶里程与能耗；手机端只读下载查看，需与车机端「保存位置」保持一致。"
        )
        box.addView(label(
            "应用密码在坚果云网页版「安全选项 → 第三方应用管理」中生成，不是登录密码；只保存在本机。" +
                "三条路径可分别修改，留空恢复默认。",
            11.5f, SUB
        ).apply { setPadding(0, 10.dp, 0, 4.dp) })

        styledDialog(
            eyebrow = "坚果云同步",
            title = "坚果云 WebDAV 配置",
            content = scroller,
            primary = "保存"
        ) {
            JianguoyunConfig.save(
                serverEt.text.toString(),
                accountEt.text.toString(),
                passEt.text.toString(),
                chargePathEt.text.toString(),
                fuelPathEt.text.toString(),
                tripsPathEt.text.toString()
            )
            Toast.makeText(this, "坚果云配置已保存", Toast.LENGTH_SHORT).show()
            render()
        }
    }

    /** 后台执行坚果云 WebDAV 操作，统一显示进度并弹出结果通知。 */
    private fun webDav(
        label: String,
        task: (JianguoyunConfig.Config) -> String,
        decorate: (String) -> String = { it }
    ) {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) {
            Toast.makeText(this, "请先配置坚果云账号与应用密码", Toast.LENGTH_SHORT).show()
            showJianguoyunConfig()
            return
        }
        val netId = beginNet(label)
        render()
        CoroutineScope(Dispatchers.IO).launch {
            val msg = try {
                val result = decorate(task(cfg))
                JianguoyunConfig.setLastSync(result)
                AppLog.add("[坚果云] $result")
                result
            } catch (t: Throwable) {
                val err = "坚果云失败：${t.message ?: t.javaClass.simpleName}"
                AppLog.add("[坚果云] $err")
                err
            }
            runOnUiThread {
                endNet(netId)
                reloadTripRows()
                val ok = !msg.contains("失败") && !msg.contains("异常")
                netToast(if (ok) "$label 完成" else "$label 失败", msg, ok)
                render()
            }
        }
    }

    private fun startQr() {
        tab = TAB_STATUS
        qrMsg = "正在初始化加密通道与二维码…"
        qrNetId = beginNet("扫码授权")
        render()
        WatchQrService.start(this) { ev ->
            runOnUiThread {
                qrMsg = ev.message
                when (ev.stage) {
                    "init" -> stepNet(qrNetId, "初始化扫码通道")
                    "qr" -> {
                        lastQr = ev.qr
                        qrMsg = "请用「比亚迪官方 App」扫码并点确认（${ev.round} 轮有效）"
                        stepNet(qrNetId, "等待扫码确认（第 ${ev.round} 轮）")
                    }
                    "ok" -> {
                        lastQr = null
                        ChargeEngine.sample("扫码授权完成")
                        briefJson = ChargeStore.lastSnapshot()
                        endNet(qrNetId)
                        netToast("扫码授权成功", "云端车辆通道已授权，可以刷新车况与远程控制", true)
                    }
                    "fail" -> {
                        lastQr = null
                        endNet(qrNetId)
                        netToast("扫码授权失败", ev.message, false)
                    }
                }
                render()
            }
        }
    }

    /** 下拉刷新：按当前页面只同步相关内容，不触发其它页面的网络请求；结果汇总为一条提示。 */
    private fun onPullRefresh() {
        val successBase = when (tab) {
            TAB_RECORDS -> "已同步车况与消费记录"
            TAB_TRIPS -> "历史行程已同步"
            TAB_STATUS -> "车况已更新"
            else -> {
                scrollView?.finishRefresh()
                return
            }
        }
        beginBatchToast(successBase)
        when (tab) {
            TAB_RECORDS -> {
                chargeVisibleCount = chargePageSize
                fuelVisibleCount = fuelPageSize
                readBrief(silent = false)
                ChargeAutoSync.syncOnLaunch()
            }
            TAB_TRIPS -> syncCarTrips(true)
            TAB_STATUS -> readBrief(silent = false)
            else -> Unit
        }
        waitNetIdle {
            finishBatchToast()
            scrollView?.finishRefresh()
        }
    }

    private fun waitNetIdle(onDone: () -> Unit) {
        handler.post(object : Runnable {
            override fun run() {
                val busy = synchronized(netTasks) { netTasks.isNotEmpty() }
                if (busy) handler.postDelayed(this, 150L) else onDone()
            }
        })
    }

    /**
     * 冷启动与后台切前台的统一数据对齐：车况快照 + 坚果云充电记录 + 车机历史行程。
     * 20 秒短时防抖，避免启动瞬间和频繁切前台重复请求；行程下载内部另有 30 秒节流。
     * 车况走静默刷新：仅当云端快照确实新于本地覆盖时才解除本地控制态，不冲掉刚下发的云控状态。
     */
    private fun syncOnForeground(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastForegroundSyncAt < 20_000L) return
        lastForegroundSyncAt = now
        readBrief(silent = true)
        ChargeAutoSync.syncOnLaunch()
        syncCarTrips(false)
        runCatching { reloadTripRows() }
        render()
    }

    /** silent=true 用于启动自动刷新：未授权/失败静默跳过，不弹提示。 */
    private fun readBrief(silent: Boolean = false) {
        if (silent && (!WatchCloud.hasSession() || WatchCloud.isLoginLost())) return
        val netId = beginNet(if (silent) "自动刷新车况" else "刷新车况")
        if (!silent) {
            briefLoading = true
            briefMsg = "正在向云端请求实时车况…"
            render()
        }
        val trigger = if (silent) "启动读车况" else "手动读车况"
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val data = withContext(Dispatchers.IO) { WatchCloud.brief() }
                briefJson = data
                // 手动刷新无条件以云端为准；启动静默刷新仅在云端快照更新时解除本地控制态
                val cloudMs = data.optLong("time", 0L) * 1000L
                if (!silent || (ctrlOverride != null && cloudMs > ctrlOverrideAt + 1000L)) {
                    ctrlOverride = null
                    ctrlOverrideAt = 0L
                    ChargeStore.clearCtrlOverride()
                }
                briefMsg = "读取成功"
                ChargeEngine.handleSnapshot(data, trigger)
                qrMsg = ""
                val soc = num(data, "elecPercent")?.toInt()
                val odo = fmtKm(num(data, "totalMileage"))
                netToast("车况刷新成功",
                    "电量 ${soc?.let { "$it%" } ?: "--"} · 总里程 $odo km · 云端时间 ${cloudTimeText(data)}",
                    true, !silent)
            } catch (t: Throwable) {
                val msg = when (t) {
                    is WatchApiError -> t.message.orEmpty()
                    else -> "${t.javaClass.simpleName}: ${t.message}"
                }
                if (silent) {
                    AppLog.add("[车况] 启动自动刷新未成功：$msg")
                } else {
                    briefMsg = "读取失败：$msg"
                }
                netToast("车况刷新失败", msg, false)
            } finally {
                endNet(netId)
                briefLoading = false
                render()
            }
        }
    }

    /** 二次确认弹窗：与行程详情同款白卡风格，避免误触下发车辆指令。 */
    private fun confirmControl(cmd: WatchControl.Cmd) {
        if (!WatchControl.ready()) {
            Toast.makeText(this, "请先扫码授权", Toast.LENGTH_SHORT).show()
            return
        }
        val ui = ctrlUi(cmd)
        val detail = ui.detail
        val winSwitch = cmd == WatchControl.Cmd.CLOSEWINDOW || cmd == WatchControl.Cmd.DOWNWINDOW
        val tip = "指令经比亚迪云端下发，本通道不返回执行终态，结果显示「已下发」。" + ui.tip +
            if (winSwitch) " 下方可随时在「关车窗」与「车窗透气」间改选。" else ""

        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val c = card().apply {
            setPadding(20.dp, 20.dp, 20.dp, 20.dp)
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        }

        // 标题行：蓝色小标签 + 标题 + 关闭
        c.addView(label("远程控制", 12f, ACCENT, bold = true))
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 4.dp, 0, 0) }
        head.addView(label("确认${cmd.title}？", 18f, TEXT, bold = true), lpWeight(1f))
        head.addView(ghost("✕", SUB) { dialog.dismiss() }, lpWrap())
        c.addView(head)
        c.addView(divider())

        c.addView(label(detail, 13.5f, TEXT).apply { setLineSpacing(0f, 1.35f) })
        c.addView(label(tip, 11.5f, SUB).apply {
            background = round(SOFT, 10f)
            setPadding(12.dp, 10.dp, 12.dp, 10.dp)
            setLineSpacing(0f, 1.3f)
        }, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 14.dp })

        // 底部按钮：车窗给「关车窗 / 车窗透气」二选一（当前卡片推荐的动作高亮），其余为取消 / 确认下发
        fun dlgBtn(text: String, primary: Boolean, click: (View) -> Unit): TextView =
            label(text, 12.5f, if (primary) Color.WHITE else ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(6.dp, 10.dp, 6.dp, 10.dp)
                background = round(if (primary) ACCENT else TINT, 10f)
                setOnClickListener(click)
            }
        val btns = row().apply { setPadding(0, 18.dp, 0, 0) }
        if (winSwitch) {
            btns.weightSum = 3f
            btns.addView(dlgBtn("取消", false) { dialog.dismiss() },
                lpWeight(1f).apply { rightMargin = 6.dp })
            btns.addView(dlgBtn("关车窗", cmd == WatchControl.Cmd.CLOSEWINDOW) {
                dialog.dismiss()
                runControl(WatchControl.Cmd.CLOSEWINDOW)
            }, lpWeight(1f).apply { rightMargin = 6.dp })
            btns.addView(dlgBtn("车窗透气", cmd == WatchControl.Cmd.DOWNWINDOW) {
                dialog.dismiss()
                runControl(WatchControl.Cmd.DOWNWINDOW)
            }, lpWeight(1f))
        } else {
            btns.addView(dlgBtn("取消", false) { dialog.dismiss() },
                lpWeight(1f).apply { rightMargin = 10.dp })
            btns.addView(dlgBtn("确认下发", true) {
                dialog.dismiss()
                runControl(cmd)
            }, lpWeight(1f))
        }
        c.addView(btns)

        val cardWidth = minOf(
            maxOf(resources.displayMetrics.widthPixels - 72.dp, 240.dp),
            380.dp
        )
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24.dp, 24.dp, 24.dp, 24.dp)
            addView(c, LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val sv = ScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(inner)
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.5f)
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
    }

    private fun runControl(cmd: WatchControl.Cmd) {
        if (ctrlBusy != null) return
        val sentAt = System.currentTimeMillis()
        ctrlBusy = cmd
        ctrlMsg = "正在下发「${cmd.title}」…"
        val netId = beginNet("下发${cmd.title}")
        render()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val r = withContext(Dispatchers.IO) { WatchControl.send(cmd) }
                if (!r.ok) {
                    ctrlMsg = r.detail
                    netToast("${cmd.title}下发失败", ctrlMsg, false)
                    return@launch
                }
                if (cmd != WatchControl.Cmd.LOCK) {
                    // 合并写入本地状态覆盖，避免连续下发互相覆盖；下发后短暂冷却防连点发反指令
                    val at = System.currentTimeMillis()
                    val patch = JSONObject(ctrlOverride?.toString() ?: "{}")
                    when (cmd) {
                        WatchControl.Cmd.OFF -> patch.put("powerGear", 1)
                        WatchControl.Cmd.OPENTRUNK -> patch.put("trunkLid", 1)
                        WatchControl.Cmd.CLOSETRUNK -> patch.put("trunkLid", 0)
                        WatchControl.Cmd.CLOSEWINDOW -> {
                            patch.put("leftFrontWindow", 1)
                            patch.put("rightFrontWindow", 1)
                            patch.put("leftRearWindow", 1)
                            patch.put("rightRearWindow", 1)
                        }
                        WatchControl.Cmd.DOWNWINDOW -> {
                            patch.put("leftFrontWindow", "5")
                            patch.put("rightFrontWindow", "5")
                            patch.put("leftRearWindow", "5")
                            patch.put("rightRearWindow", "5")
                        }
                        else -> Unit
                    }
                    if (patch.length() > 0) {
                        ctrlOverrideAt = at
                        ctrlOverride = patch
                        ChargeStore.saveCtrlOverride(patch, at)
                    }
                    ctrlCooldownUntil = at + CTRL_COOLDOWN_MS
                } else {
                    ctrlCooldownUntil = System.currentTimeMillis() + CTRL_COOLDOWN_MS
                }
                ctrlMsg = r.detail
                render()
                if (cmd == WatchControl.Cmd.FIND) {
                    netToast("寻车已下发", ctrlMsg, true)
                    return@launch
                }
                // 下发成功后自动拉新鲜车况复核并转正（含锁车联动升窗）
                ctrlMsg = "${cmd.title}已下发，正在拉车况复核…"
                stepNet(netId, "${cmd.title}后复核车况")
                render()
                val v = withContext(Dispatchers.IO) { WatchControl.verify(cmd, sentAt) }
                val snap = v.snapshot
                if (snap == null) {
                    ctrlMsg = "${cmd.title}已下发 · 未取得新鲜车况，请稍后手动刷新"
                } else if (v.matched == true) {
                    briefJson = snap
                    ChargeEngine.handleSnapshot(snap, "${cmd.title}复核")
                    ctrlOverride = null
                    ctrlOverrideAt = 0L
                    ChargeStore.clearCtrlOverride()
                    ctrlMsg = "${cmd.title}已下发 · 车况复核：已生效"
                } else {
                    val expected = if (cmd == WatchControl.Cmd.LOCK) null else ctrlOverride
                    val cleared = mergeFreshSnapshot(snap, expected)
                    ctrlMsg = when {
                        cleared && ctrlOverride == null -> "${cmd.title}已下发 · 车况复核：状态已同步"
                        cleared -> "${cmd.title}已下发 · 车况复核：部分状态已同步，其余以本地状态显示"
                        v.matched == false -> "${cmd.title}已下发 · 车况复核：暂未看到变化，以本地状态显示"
                        else -> "${cmd.title}已下发 · 未取得车况判据，以本地状态显示"
                    }
                }
                netToast("${cmd.title}已下发", ctrlMsg, true)
                render()
                val remain = ctrlCooldownUntil - System.currentTimeMillis()
                if (remain > 0) {
                    delay(remain)
                    render()
                }
            } catch (t: Throwable) {
                ctrlMsg = "${cmd.title}异常：${t.message}"
                netToast("${cmd.title}下发异常", ctrlMsg, false)
                render()
            } finally {
                endNet(netId)
                ctrlBusy = null
                render()
            }
        }
    }

    private fun chargingOf(d: JSONObject?): Boolean = intOf(d, "chargeState") == 1

    private fun cloudTimeText(d: JSONObject?): String {
        val sec = num(d, "time")?.toLong() ?: 0L
        return if (sec > 0) ChargeStore.fmt("yyyy-MM-dd HH:mm:ss").format(Date(sec * 1000L)) else "--"
    }

    private fun isMeaningful(v: Any?): Boolean {
        if (v == null) return false
        val s = v.toString().trim()
        if (s.isEmpty() || s.equals("null", true)) return false
        val n = s.toDoubleOrNull() ?: return true
        return n != -999.0 && n != -1.0
    }

    private fun effectiveGroups(
        d: JSONObject,
        skipGroups: Set<String> = emptySet(),
        skipLabels: Set<String> = emptySet()
    ): List<Pair<String, List<Pair<String, String>>>> {
        val bucket = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (g in GROUPS) bucket[g] = ArrayList()
        val keys = ArrayList<String>()
        val it = d.keys()
        while (it.hasNext()) keys.add(it.next())
        val ordered = keys.sortedWith(
            compareBy<String> { val i = PRIORITY.indexOf(it); if (i < 0) 1000 else i }.thenBy { it }
        )
        for (k in ordered) {
            if (k == "chargeGunConnectStatus" && d.has("chargeGunConnectStatusRaw")) continue
            val mapped = LABELS[k] ?: continue
            val v = d.opt(k)
            if (!isMeaningful(v)) continue
            val group = mapped.first
            val label = mapped.second
            if (group in skipGroups || label in skipLabels) continue
            if (group == "告警与油液") {
                val n = v?.toString()?.trim()?.toDoubleOrNull()
                if (n == 0.0) continue
                bucket[group]!!.add(label to "异常/告警 ($v)")
                continue
            }
            bucket[group]!!.add(label to formatField(k, v))
        }
        return GROUPS.map { it to bucket[it]!!.toList() }
    }

    private fun formatField(k: String, v: Any?): String {
        val s = v?.toString()?.trim().orEmpty()
        return when (k) {
            "time" -> cloudTimeText(briefJson)
            "chargeState" -> when (s) {
                "1" -> "充电中 (1)"
                "0" -> "未充电 (0)"
                "15" -> "未充电 / 待机 (15)"
                else -> s
            }
            "chargeGunConnectStatus", "chargeGunConnectStatusRaw" -> when (s) {
                "1" -> "已插枪 (1)"
                "0" -> "未插枪 (0)"
                else -> s
            }
            "bookingChargeState" -> if (s == "1") "已开启 (1)" else if (s == "0") "未开启 (0)" else s
            "onlineStatus" -> if (s == "1") "在线 (1)" else s
            "powerGear" -> if (s == "1") "熄火 (1)" else s
            "leftFrontTireStatus", "rightFrontTireStatus", "leftRearTireStatus", "rightRearTireStatus" ->
                if (s == "0") "正常 (0)" else s
            "leftFrontDoor", "rightFrontDoor", "leftRearDoor", "rightRearDoor",
            "trunkLid" -> if (s == "0") "关闭 (0)" else s
            "leftFrontDoorLock", "rightFrontDoorLock", "leftRearDoorLock", "rightRearDoorLock" ->
                if (s == "2") "已上锁 (2)" else s
            "leftFrontWindow", "rightFrontWindow", "leftRearWindow", "rightRearWindow" ->
                if (s == "1") "已关闭 (1)" else s
            else -> s
        }
    }

    private fun num(d: JSONObject?, vararg keys: String): Double? {
        if (d == null) return null
        for (k in keys) {
            val v = d.opt(k) ?: continue
            val n = when (v) {
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull()
                else -> null
            }
            if (n != null && n.isFinite()) return n
        }
        return null
    }

    private fun intOf(d: JSONObject?, vararg keys: String): Int? {
        if (d == null) return null
        for (k in keys) {
            val v = d.opt(k) ?: continue
            val n = when (v) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull()
                else -> null
            }
            if (n != null) return n
        }
        return null
    }

    private fun durationText(min: Double): String {
        val total = min.toInt()
        val h = total / 60
        val m = total % 60
        return if (h > 0) "$h 小时 $m 分" else "$m 分钟"
    }

    private fun qrSizePx(): Int {
        val dm = resources.displayMetrics
        val short = minOf(dm.widthPixels, dm.heightPixels)
        val ratio = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 0.62f else 0.72f
        return (short * ratio).toInt().coerceIn(200, 440)
    }

    // ────────────────────────── 基础控件 ──────────────────────────

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    private fun round(fill: Int, radius: Float, stroke: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius * resources.displayMetrics.density
            if (stroke != Color.TRANSPARENT) setStroke(1.dp, stroke)
        }

    /**
     * 统一弹窗骨架：蓝色小标签 + 粗体主标题 + 灰字说明 + 可选内容区 + 全宽主按钮 + 取消。
     * 全 App 确认、输入、列表弹框共用同一视觉语言，按钮强制单行。
     */
    private fun styledDialog(
        eyebrow: String,
        title: String,
        desc: String? = null,
        content: View? = null,
        primary: String? = null,
        danger: Boolean = false,
        cancelable: Boolean = true,
        onPrimary: ((AlertDialog) -> Unit)? = null,
        onDismiss: (() -> Unit)? = null
    ): AlertDialog {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 18.dp, 20.dp, 12.dp)
        }
        box.addView(label(eyebrow, 12f, if (danger) RED else ACCENT, bold = true))
        box.addView(label(title, 18f, TEXT, bold = true).apply { setPadding(0, 4.dp, 0, 0) })
        if (!desc.isNullOrEmpty()) {
            box.addView(label(desc, 12.5f, SUB).apply { setPadding(0, 7.dp, 0, 0) })
        }
        if (content != null) {
            box.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = 14.dp })
        }
        val dlg = AlertDialog.Builder(this).setView(box).setCancelable(cancelable)
            .setOnDismissListener { onDismiss?.invoke() }.create()
        val mainBtn = if (primary == null) {
            ghost("完成") { dlg.dismiss() }.apply { isSingleLine = true; setPadding(0, 8.dp, 0, 0) }
        } else {
            label(primary, 13.5f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(14.dp, 10.dp, 14.dp, 10.dp)
                background = round(if (danger) RED else ACCENT, 10f)
                isSingleLine = true
                setOnClickListener {
                    dlg.dismiss()
                    onPrimary?.invoke(dlg)
                }
            }
        }
        box.addView(mainBtn, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 16.dp })
        if (primary != null) {
            box.addView(ghost("取消") { dlg.dismiss() }.apply { isSingleLine = true; setPadding(0, 6.dp, 0, 0) },
                LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        dlg.show()
        return dlg
    }

    /** 弹窗内统一圆角列表行。 */
    private fun dialogRow(text: String, click: () -> Unit): TextView =
        label(text, 13.5f, TEXT).apply {
            setPadding(14.dp, 11.dp, 14.dp, 11.dp)
            background = round(SOFT, 10f)
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = 8.dp }
            setOnClickListener { click() }
        }

    /** 柔和投影 + 纯白圆角卡，接近原生分组列表的轻盈质感。 */
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val shadow = round(SHADOW, 16f)
        val front = round(CARD, 16f)
        background = android.graphics.drawable.LayerDrawable(arrayOf(shadow, front)).apply {
            setLayerInset(1, 0, 0, 0, 2.dp)
        }
        setPadding(16.dp, 16.dp, 16.dp, 18.dp)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 12.dp
        }
    }

    private fun row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun lpWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun lpWeight(w: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w)

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun kvCol(k: String, v: String, valueSize: Float = 14f, valueColor: Int = TEXT): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(k, 11f, SUB))
            addView(label(v, valueSize, valueColor, bold = true).apply { setPadding(0, 3.dp, 0, 0) })
        }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1.dp).apply {
            topMargin = 10.dp
            bottomMargin = 10.dp
        }
    }

    /** 无边框文字按钮，克制、干净。 */
    private fun ghost(text: String, color: Int = ACCENT, click: (View) -> Unit): TextView =
        label(text, 12.5f, color, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(8.dp, 5.dp, 8.dp, 5.dp)
            setOnClickListener(click)
        }

    private fun action(text: String, primary: Boolean, small: Boolean = false, click: (View) -> Unit): TextView =
        label(text, if (small) 12.5f else 13.5f, if (primary) Color.WHITE else ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(if (small) 14.dp else 14.dp, if (small) 8.dp else 10.dp,
                if (small) 14.dp else 14.dp, if (small) 8.dp else 10.dp)
            background = when {
                primary -> round(ACCENT, 10f)
                small -> null
                else -> round(TINT, 10f)
            }
            setOnClickListener(click)
        }

    private fun scrollText(s: String, size: Float, color: Int): TextView = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        setTextIsSelectable(true)
        movementMethod = ScrollingMovementMethod()
        setBackgroundColor(SOFT)
        setPadding(10.dp, 8.dp, 10.dp, 8.dp)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 220.dp).apply { topMargin = 8.dp }
    }
}
