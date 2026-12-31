package com.personal.pyeongnaecommute

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import com.personal.pyeongnaecommute.data.CommuteDirection
import com.personal.pyeongnaecommute.data.CommutePrefs
import com.personal.pyeongnaecommute.data.CommuteRepository
import com.personal.pyeongnaecommute.data.DailyHistoryRow
import com.personal.pyeongnaecommute.data.FetchResult
import com.personal.pyeongnaecommute.data.RouteOption
import com.personal.pyeongnaecommute.data.ScheduleSlot
import com.personal.pyeongnaecommute.databinding.ActivityMainBinding
import com.personal.pyeongnaecommute.notification.CommuteNotifier
import com.personal.pyeongnaecommute.schedule.CommuteScheduler
import com.personal.pyeongnaecommute.util.NaverMapLauncher
import com.personal.pyeongnaecommute.widget.CommuteBarWidgetProvider
import com.personal.pyeongnaecommute.widget.CommuteMiniWidgetProvider
import com.personal.pyeongnaecommute.widget.CommuteSquareWidgetProvider
import com.personal.pyeongnaecommute.widget.CommuteWidgetProvider
import com.personal.pyeongnaecommute.widget.EveningBarWidgetProvider
import com.personal.pyeongnaecommute.widget.EveningCardWidgetProvider
import com.personal.pyeongnaecommute.widget.EveningMiniWidgetProvider
import com.personal.pyeongnaecommute.widget.EveningSquareWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: CommutePrefs
    private val historyAdapter = DailyHistoryAdapter()
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var fetchJob: Job? = null
    private var isUpdatingSwitches = false

    private var currentDirection: CommuteDirection = CommuteDirection.MORNING

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        renderPermissions()
        if (granted) {
            Toast.makeText(this, "알림 권한이 허용되었습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private val dataUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderAll()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = CommutePrefs(this)

        if (handleOpenMapIntentIfNeeded(intent)) {
            return
        }

        // Default tab: honor intent extra if given, otherwise morning before noon, evening from noon
        val intentDir = intent?.getStringExtra(EXTRA_DIRECTION)
        currentDirection = if (intentDir != null) {
            CommuteDirection.fromId(intentDir)
        } else {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (hour < 12) CommuteDirection.MORNING else CommuteDirection.EVENING
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()

        CommuteNotifier.ensureChannel(this)
        CommuteScheduler.scheduleAll(this)

        setupTabs()
        setupRecyclerView()
        setupListeners()
        renderAll()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !CommuteNotifier.hasNotificationPermission(this)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun applySystemBarInsets() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        val initialTopPadding = binding.topBarContainer.paddingTop
        val initialBottomPadding = binding.scrollContent.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.topBarContainer.updatePadding(top = initialTopPadding + bars.top)
            binding.scrollContent.updatePadding(bottom = initialBottomPadding + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleOpenMapIntentIfNeeded(intent)) {
            val dirExtra = intent.getStringExtra(EXTRA_DIRECTION)
            if (dirExtra != null) {
                val target = CommuteDirection.fromId(dirExtra)
                currentDirection = target
                val tabIdx = if (target == CommuteDirection.MORNING) 0 else 1
                binding.tabDirection.getTabAt(tabIdx)?.select()
                renderAll()
            }
        }
    }

    private fun handleOpenMapIntentIfNeeded(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(EXTRA_OPEN_NAVER_MAP, false) == true) {
            val dir = CommuteDirection.fromId(intent.getStringExtra(EXTRA_DIRECTION))
            intent.removeExtra(EXTRA_OPEN_NAVER_MAP)
            NaverMapLauncher.openCarRoute(this, dir)
            if (!::binding.isInitialized) {
                finish()
                return true
            }
        }
        return false
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            dataUpdatedReceiver,
            IntentFilter(CommuteRepository.ACTION_DATA_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        renderAll()
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(dataUpdatedReceiver) }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
    }

    private fun setupTabs() {
        binding.tabDirection.removeAllTabs()
        binding.tabDirection.addTab(binding.tabDirection.newTab().setText("출근  (평내→강변)"))
        binding.tabDirection.addTab(binding.tabDirection.newTab().setText("퇴근  (강변→평내)"))

        val initialIndex = if (currentDirection == CommuteDirection.MORNING) 0 else 1
        binding.tabDirection.getTabAt(initialIndex)?.select()

        binding.tabDirection.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val nextDir = if (tab?.position == 1) CommuteDirection.EVENING else CommuteDirection.MORNING
                if (nextDir != currentDirection) {
                    currentDirection = nextDir
                    renderAll()
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) = Unit
            override fun onTabReselected(tab: TabLayout.Tab?) = Unit
        })
    }

    private fun setupRecyclerView() {
        binding.recyclerHistory.layoutManager = LinearLayoutManager(this)
        binding.recyclerHistory.adapter = historyAdapter
        binding.recyclerHistory.isNestedScrollingEnabled = false
    }

    private fun setupListeners() {
        binding.btnSettings.setOnClickListener { showSettingsDialog() }

        binding.btnRefreshNow.setOnClickListener { triggerManualRefresh(source = "APP") }

        binding.btnOpenNaverMap.setOnClickListener {
            NaverMapLauncher.openCarRoute(this, currentDirection)
        }

        binding.btnAddWidget.setOnClickListener { requestPinWidget() }

        // Interval menu buttons: 10 / 20 / 30 min -> anchor at click time, show exact intervals & refresh now
        binding.btnInterval10.setOnClickListener { onIntervalSelected(10) }
        binding.btnInterval20.setOnClickListener { onIntervalSelected(20) }
        binding.btnInterval30.setOnClickListener { onIntervalSelected(30) }

        binding.switchPeriodicRefresh.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            prefs.setPeriodicRefreshEnabled(currentDirection, isChecked)
            CommuteScheduler.scheduleAll(this)
            renderIntervalSection()
        }

        binding.switchPauseWindow.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            prefs.setPauseWindowEnabled(currentDirection, isChecked)
            CommuteScheduler.scheduleAll(this)
            renderIntervalSection()
        }

        binding.btnPauseStart.setOnClickListener {
            val dir = currentDirection
            TimePickerDialog(
                this,
                { _, hourOfDay, minute ->
                    prefs.setPauseStart(dir, hourOfDay, minute)
                    CommuteScheduler.scheduleAll(this)
                    renderIntervalSection()
                },
                prefs.getPauseStartHour(dir),
                prefs.getPauseStartMinute(dir),
                false
            ).show()
        }

        binding.btnPauseEnd.setOnClickListener {
            val dir = currentDirection
            TimePickerDialog(
                this,
                { _, hourOfDay, minute ->
                    prefs.setPauseEnd(dir, hourOfDay, minute)
                    CommuteScheduler.scheduleAll(this)
                    renderIntervalSection()
                },
                prefs.getPauseEndHour(dir),
                prefs.getPauseEndMinute(dir),
                false
            ).show()
        }

        binding.switchAutoSchedule.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            prefs.setAutoScheduleEnabled(currentDirection, isChecked)
            CommuteScheduler.scheduleAll(this)
            renderScheduleSection()
        }

        binding.switchIncludeWeekends.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitches) return@setOnCheckedChangeListener
            prefs.setIncludeWeekends(currentDirection, isChecked)
            CommuteScheduler.scheduleAll(this)
            renderScheduleSection()
            renderIntervalSection()
            val msg = if (isChecked) {
                "${currentDirection.label} 주말(토·일)에도 자동 동작합니다."
            } else {
                "${currentDirection.label} 평일(월~금)에만 자동 동작합니다."
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        val slotChips = listOf(binding.chipSlot0700, binding.chipSlot0730, binding.chipSlot0740)
        slotChips.forEachIndexed { idx, chip ->
            chip.setOnCheckedChangeListener { _, isChecked ->
                if (isUpdatingSwitches) return@setOnCheckedChangeListener
                val slot = ScheduleSlot.slotsFor(currentDirection)[idx]
                prefs.setSlotEnabled(slot, isChecked)
                CommuteScheduler.scheduleAll(this)
                renderScheduleSection()
            }
            chip.setOnLongClickListener {
                val slot = ScheduleSlot.slotsFor(currentDirection)[idx]
                TimePickerDialog(
                    this,
                    { _, hourOfDay, minute ->
                        prefs.setSlotTime(slot, hourOfDay, minute)
                        CommuteScheduler.scheduleAll(this)
                        CommuteWidgetProvider.updateDirectionWidgets(this, currentDirection)
                        renderAll()
                        Toast.makeText(
                            this,
                            "${currentDirection.label} 알림 시간이 ${prefs.getSlotTimeLabel(slot)}로 변경되었습니다.",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    prefs.getSlotHour(slot),
                    prefs.getSlotMinute(slot),
                    true
                ).show()
                true
            }
        }

        binding.chipGroupRouteOption.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingSwitches || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val selected = when (checkedIds.first()) {
                R.id.chip_route_fast -> RouteOption.TRAFAST
                R.id.chip_route_comfort -> RouteOption.TRACOMFORT
                R.id.chip_route_avoid_toll -> RouteOption.TRAAVOIDTOLL
                else -> RouteOption.TRAOPTIMAL
            }
            prefs.routeOption = selected
            renderHeroSection()
        }

        binding.btnGrantNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnGrantExactAlarm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                runCatching { startActivity(intent) }
            }
        }

        binding.btnIgnoreBattery.setOnClickListener {
            requestBatteryOptimizationExemption()
        }
    }

    private fun onIntervalSelected(intervalMinutes: Int) {
        val dir = currentDirection
        val anchorCal = Calendar.getInstance().apply {
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        prefs.setPeriodicIntervalMinutes(dir, intervalMinutes)
        prefs.setPeriodicAnchorMillis(dir, anchorCal.timeInMillis)
        prefs.setPeriodicRefreshEnabled(dir, true)
        CommuteScheduler.scheduleAll(this)
        renderIntervalSection()

        // Immediately capture the starting point so the first interval chip shows live duration
        triggerManualRefresh(source = "INTERVAL_NOW")
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun triggerManualRefresh(source: String) {
        if (fetchJob?.isActive == true) return
        val dir = currentDirection
        fetchJob = uiScope.launch {
            setRefreshingUi(true)
            CommuteWidgetProvider.updateDirectionWidgets(this@MainActivity, dir, isLoading = true)

            val result = CommuteRepository.fetchAndSave(
                context = this@MainActivity,
                direction = dir,
                source = source,
                slot = null
            )

            CommuteWidgetProvider.updateDirectionWidgets(this@MainActivity, dir, isLoading = false)
            setRefreshingUi(false)
            renderAll()

            when (result) {
                is FetchResult.Success -> {
                    Toast.makeText(
                        this@MainActivity,
                        "${dir.label} 최신 소요시간: 약 ${result.record.formattedDuration()}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is FetchResult.Error -> {
                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setRefreshingUi(loading: Boolean) {
        binding.btnRefreshNow.isEnabled = !loading
        binding.btnRefreshNow.text = if (loading) "조회 중..." else "지금 바로 새로고침"
        binding.progressRefresh.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun renderAll() {
        if (!::binding.isInitialized) return
        renderHeroSection()
        renderIntervalSection()
        renderTodaySlots()
        renderScheduleSection()
        renderPermissions()
        renderHistory()
    }

    private fun renderHeroSection() {
        val dir = currentDirection
        binding.tvRouteHeader.text = dir.routeFullLabel()
        binding.tvHeroTitle.text = "${dir.label} 실시간 차량 소요시간"

        val latest = prefs.getLatestRecord(dir)
        val lastError = prefs.getLastError(dir)

        if (latest != null) {
            binding.tvDurationBig.text = latest.formattedDuration()
            binding.tvEta.text = latest.estimatedArrivalLabel()
            binding.tvDistancePill.text = latest.formattedDistanceKm()
            binding.tvTollPill.text = latest.formattedToll()
            binding.tvOptionPill.text = latest.routeOptionLabel()

            val sourceTag = when (latest.source) {
                "SCHEDULE" -> "${latest.timeLabel} 정시 알림"
                "AUTO_INTERVAL" -> "${latest.timeLabel} 간격 자동갱신"
                "INTERVAL_NOW" -> "${latest.timeLabel} 시점 조회"
                "WIDGET" -> "${latest.timeLabel} 위젯 조회"
                else -> "${latest.timeLabel} 수동 조회"
            }
            binding.tvLastUpdated.text = "${latest.dateKey} · $sourceTag"
        } else {
            binding.tvDurationBig.text = "--분"
            binding.tvEta.text = "아래 버튼으로 지금 조회해 보세요"
            binding.tvDistancePill.text = "거리 --"
            binding.tvTollPill.text = "통행료 --"
            binding.tvOptionPill.text = prefs.routeOption.label
            binding.tvLastUpdated.text = if (prefs.hasApiKey()) {
                "API 키 준비 완료"
            } else {
                "우측 상단 ⚙에서 API 키를 설정해 주세요"
            }
        }

        if (!lastError.isNullOrBlank()) {
            binding.tvErrorBanner.visibility = View.VISIBLE
            binding.tvErrorBanner.text = "최근 오류: $lastError"
        } else if (!prefs.hasApiKey()) {
            binding.tvErrorBanner.visibility = View.VISIBLE
            binding.tvErrorBanner.text = "네이버 클라우드 API 키가 아직 입력되지 않았습니다. 우측 상단 ⚙를 눌러 입력해 주세요."
        } else {
            binding.tvErrorBanner.visibility = View.GONE
        }
    }

    private fun renderIntervalSection() {
        val dir = currentDirection
        val selectedInterval = prefs.getPeriodicIntervalMinutes(dir)
        val enabled = prefs.isPeriodicRefreshEnabled(dir)
        val pauseEnabled = prefs.isPauseWindowEnabled(dir)

        isUpdatingSwitches = true
        binding.switchPeriodicRefresh.isChecked = enabled
        binding.switchPauseWindow.isChecked = pauseEnabled
        binding.switchPauseWindow.isEnabled = enabled
        isUpdatingSwitches = false

        binding.tvIntervalCardTitle.text = "${dir.label} 간격 자동갱신 (10 · 20 · 30분)"
        binding.tvPeriodicStatus.text = CommuteScheduler.getPeriodicRefreshSummary(this, dir)

        styleIntervalButton(binding.btnInterval10, selectedInterval == 10 && enabled)
        styleIntervalButton(binding.btnInterval20, selectedInterval == 20 && enabled)
        styleIntervalButton(binding.btnInterval30, selectedInterval == 30 && enabled)

        val pickersEnabled = enabled && pauseEnabled
        binding.btnPauseStart.isEnabled = pickersEnabled
        binding.btnPauseEnd.isEnabled = pickersEnabled
        binding.layoutPausePickers.alpha = if (pickersEnabled) 1f else 0.45f

        val startLabel = CommuteScheduler.formatKoreanTime(
            prefs.getPauseStartHour(dir),
            prefs.getPauseStartMinute(dir)
        )
        val endLabel = CommuteScheduler.formatKoreanTime(
            prefs.getPauseEndHour(dir),
            prefs.getPauseEndMinute(dir)
        )
        binding.btnPauseStart.text = "종료 시작\n$startLabel"
        binding.btnPauseEnd.text = "종료 끝(재개)\n$endLabel"
        binding.tvPauseDesc.text = if (pauseEnabled) {
            "$startLabel ~ $endLabel 동안 자동갱신 꺼짐"
        } else {
            "24시간 ${selectedInterval}분마다 자동갱신 (종료 시간 미사용)"
        }

        // Render clickable interval timeline points
        val timeline = CommuteScheduler.computeIntervalTimeline(prefs, dir, count = 6)
        val isPausedNow = CommuteScheduler.isCurrentlyPaused(prefs, dir)
        val firstTime = timeline.firstOrNull()?.timeLabel ?: "--:--"
        binding.tvIntervalAnchorInfo.text = when {
            !enabled -> "자동갱신이 꺼져 있습니다. 위에서 10/20/30분 버튼을 누르면 바로 시작됩니다."
            isPausedNow -> "현재 자동 종료 시간대($startLabel~$endLabel) · 재개 시 $firstTime 부터 ${selectedInterval}분 간격"
            else -> "$firstTime 기준 · ${selectedInterval}분 간격 시점 (버튼 다시 누르면 현재 시점으로 재설정)"
        }

        binding.containerIntervalTimeline.removeAllViews()
        val inflater = LayoutInflater.from(this)
        timeline.forEach { point ->
            val chipView = inflater.inflate(R.layout.item_interval_point, binding.containerIntervalTimeline, false)
            val root = chipView.findViewById<View>(R.id.root_interval_chip)
            val tvTime = chipView.findViewById<TextView>(R.id.tv_interval_time)
            val tvVal = chipView.findViewById<TextView>(R.id.tv_interval_value)

            tvTime.text = point.timeLabel
            when {
                point.durationLabel != null -> {
                    tvVal.text = point.durationLabel
                    tvVal.setTextColor(ContextCompat.getColor(this, R.color.naver_green_dark))
                    root.setBackgroundResource(R.drawable.bg_interval_active)
                }
                point.isNextScheduled -> {
                    tvVal.text = "다음"
                    tvVal.setTextColor(ContextCompat.getColor(this, R.color.purple_primary))
                    root.setBackgroundResource(R.drawable.bg_slot_box)
                }
                else -> {
                    tvVal.text = "예정"
                    tvVal.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
                    root.setBackgroundResource(R.drawable.bg_slot_box)
                }
            }
            binding.containerIntervalTimeline.addView(chipView)
        }
    }

    private fun styleIntervalButton(button: MaterialButton, selected: Boolean) {
        if (selected) {
            button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.purple_primary))
            button.setTextColor(ContextCompat.getColor(this, R.color.white))
            button.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.purple_primary))
        } else {
            button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.white))
            button.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            button.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.divider))
        }
    }

    private fun renderTodaySlots() {
        val dir = currentDirection
        val slots = ScheduleSlot.slotsFor(dir)

        binding.tvTodaySlotsTitle.text = "오늘 ${dir.label} 시간대별 소요시간"

        binding.tvTodaySlot1Label.text = prefs.getSlotTimeLabel(slots[0])
        binding.tvTodaySlot2Label.text = prefs.getSlotTimeLabel(slots[1])
        binding.tvTodaySlot3Label.text = prefs.getSlotTimeLabel(slots[2])

        val r1 = prefs.getTodaySlotRecord(slots[0])
        val r2 = prefs.getTodaySlotRecord(slots[1])
        val r3 = prefs.getTodaySlotRecord(slots[2])

        binding.tvToday0700Value.text = r1?.formattedShortDuration() ?: "--"
        binding.tvToday0730Value.text = r2?.formattedShortDuration() ?: "--"
        binding.tvToday0740Value.text = r3?.formattedShortDuration() ?: "--"

        binding.tvToday0700Eta.text = r1?.estimatedArrivalLabel() ?: "대기"
        binding.tvToday0730Eta.text = r2?.estimatedArrivalLabel() ?: "대기"
        binding.tvToday0740Eta.text = r3?.estimatedArrivalLabel() ?: "대기"
    }

    private fun renderScheduleSection() {
        val dir = currentDirection
        val slots = ScheduleSlot.slotsFor(dir)
        val autoEnabled = prefs.isAutoScheduleEnabled(dir)

        isUpdatingSwitches = true
        binding.tvScheduleTitle.text = "${dir.label} 정시 푸시 알림"
        binding.switchAutoSchedule.isChecked = autoEnabled
        binding.switchIncludeWeekends.isChecked = prefs.includeWeekends(dir)

        binding.chipSlot0700.text = prefs.getSlotTimeLabel(slots[0])
        binding.chipSlot0730.text = prefs.getSlotTimeLabel(slots[1])
        binding.chipSlot0740.text = prefs.getSlotTimeLabel(slots[2])

        binding.chipSlot0700.isChecked = prefs.isSlotEnabled(slots[0])
        binding.chipSlot0730.isChecked = prefs.isSlotEnabled(slots[1])
        binding.chipSlot0740.isChecked = prefs.isSlotEnabled(slots[2])

        binding.chipSlot0700.isEnabled = autoEnabled
        binding.chipSlot0730.isEnabled = autoEnabled
        binding.chipSlot0740.isEnabled = autoEnabled

        val optionChipId = when (prefs.routeOption) {
            RouteOption.TRAFAST -> R.id.chip_route_fast
            RouteOption.TRACOMFORT -> R.id.chip_route_comfort
            RouteOption.TRAAVOIDTOLL -> R.id.chip_route_avoid_toll
            RouteOption.TRAOPTIMAL -> R.id.chip_route_optimal
        }
        binding.chipGroupRouteOption.check(optionChipId)
        isUpdatingSwitches = false

        binding.tvNextSchedule.text = CommuteScheduler.getNextScheduledSummary(this, dir)
        binding.btnAddWidget.text = "홈 화면에 ${dir.label} 위젯 추가 (4종 선택)"
    }

    private fun renderPermissions() {
        val needNoti = !CommuteNotifier.hasNotificationPermission(this)
        val needExact = !CommuteScheduler.canScheduleExactAlarms(this)
        val needBattery = !isIgnoringBatteryOptimizations()

        binding.btnGrantNotification.visibility = if (needNoti) View.VISIBLE else View.GONE
        binding.btnGrantExactAlarm.visibility = if (needExact) View.VISIBLE else View.GONE
        binding.btnIgnoreBattery.visibility = if (needBattery) View.VISIBLE else View.GONE

        binding.cardPermissions.visibility =
            if (needNoti || needExact || needBattery) View.VISIBLE else View.GONE
    }

    private fun renderHistory() {
        val dir = currentDirection
        val slots = ScheduleSlot.slotsFor(dir)
        binding.tvHistoryTitle.text = "날짜별 ${dir.label} 기록"
        binding.tvHistorySlotsHeader.text =
            "${prefs.getSlotTimeLabel(slots[0])}  /  ${prefs.getSlotTimeLabel(slots[1])}  /  ${prefs.getSlotTimeLabel(slots[2])}"

        val rows = prefs.getDailyHistory(dir, 30)
        historyAdapter.submitList(rows)
        binding.tvHistoryEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun requestPinWidget() {
        val dir = currentDirection
        val options = arrayOf(
            "① ${dir.label} · 미니 (2×1)",
            "② ${dir.label} · 빅넘버 (2×2)",
            "③ ${dir.label} · 한줄 (4×1)",
            "④ ${dir.label} · 카드 (4×2)"
        )
        val classes: Array<Class<out AppWidgetProvider>> = if (dir == CommuteDirection.MORNING) {
            arrayOf(
                CommuteMiniWidgetProvider::class.java,
                CommuteSquareWidgetProvider::class.java,
                CommuteBarWidgetProvider::class.java,
                CommuteWidgetProvider::class.java
            )
        } else {
            arrayOf(
                EveningMiniWidgetProvider::class.java,
                EveningSquareWidgetProvider::class.java,
                EveningBarWidgetProvider::class.java,
                EveningCardWidgetProvider::class.java
            )
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("추가할 ${dir.label} 위젯 선택 (${dir.routeWidgetShort()})")
            .setItems(options) { _, which ->
                pinWidgetProvider(classes[which])
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun pinWidgetProvider(providerClass: Class<out AppWidgetProvider>) {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, providerClass)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val callback = PendingIntent.getBroadcast(
                this,
                4001,
                Intent(this, providerClass).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.requestPinAppWidget(provider, null, callback)
        } else {
            Toast.makeText(
                this,
                "홈 화면 빈 공간을 길게 눌러 '위젯 > 평내 출퇴근시간'에서 원하는 모양을 추가해 주세요.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val tvKeyStatus = view.findViewById<TextView>(R.id.tv_key_status)
        val etClientId = view.findViewById<TextInputEditText>(R.id.et_client_id)
        val etClientSecret = view.findViewById<TextInputEditText>(R.id.et_client_secret)
        val btnResetEmbedded = view.findViewById<View>(R.id.btn_reset_embedded)
        val btnTestNoti = view.findViewById<View>(R.id.btn_test_noti)
        val btnClearHistory = view.findViewById<View>(R.id.btn_clear_history)

        tvKeyStatus.text = when {
            prefs.isUsingEmbeddedKey() -> "현재 상태: 개인 APK 내장 API 키 사용 중 (정상)"
            prefs.overrideClientId.isNotBlank() -> "현재 상태: 앱에서 직접 입력한 API 키 사용 중"
            else -> "현재 상태: API 키 미설정 (아래에 입력 필요)"
        }

        etClientId.setText(prefs.overrideClientId)
        etClientSecret.setText(prefs.overrideClientSecret)
        btnResetEmbedded.visibility = if (prefs.hasEmbeddedKey()) View.VISIBLE else View.GONE

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("설정 및 API 키")
            .setView(view)
            .setPositiveButton("저장") { _, _ ->
                val newId = etClientId.text?.toString()?.trim().orEmpty()
                val newSecret = etClientSecret.text?.toString()?.trim().orEmpty()
                if (newId.isNotEmpty() || newSecret.isNotEmpty()) {
                    prefs.overrideClientId = newId
                    prefs.overrideClientSecret = newSecret
                    Toast.makeText(this, "API 키를 저장했습니다.", Toast.LENGTH_SHORT).show()
                }
                renderAll()
                CommuteWidgetProvider.updateAllWidgets(this)
            }
            .setNegativeButton("닫기", null)
            .create()

        btnResetEmbedded.setOnClickListener {
            prefs.clearKeyOverrides()
            etClientId.setText("")
            etClientSecret.setText("")
            Toast.makeText(this, "내장 API 키로 복원했습니다.", Toast.LENGTH_SHORT).show()
            renderAll()
            CommuteWidgetProvider.updateAllWidgets(this)
            dialog.dismiss()
        }

        btnTestNoti.setOnClickListener {
            if (!CommuteNotifier.hasNotificationPermission(this)) {
                Toast.makeText(this, "먼저 알림 권한을 허용해 주세요.", Toast.LENGTH_SHORT).show()
            } else {
                CommuteNotifier.showTestNotification(this, currentDirection)
                Toast.makeText(this, "${currentDirection.label} 테스트 알림을 보냈습니다.", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearHistory.setOnClickListener {
            prefs.clearHistory()
            renderAll()
            CommuteWidgetProvider.updateAllWidgets(this)
            Toast.makeText(this, "기록을 초기화했습니다.", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    companion object {
        const val EXTRA_OPEN_NAVER_MAP = "extra_open_naver_map"
        const val EXTRA_DIRECTION = "extra_direction"
    }
}

private class DailyHistoryAdapter : RecyclerView.Adapter<DailyHistoryAdapter.VH>() {

    private var items: List<DailyHistoryRow> = emptyList()

    fun submitList(newItems: List<DailyHistoryRow>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_history_day, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = items[position]
        holder.tvDate.text = row.displayDate
        holder.tv0700.text = row.slot1?.formattedShortDuration() ?: "--"
        holder.tv0730.text = row.slot2?.formattedShortDuration() ?: "--"
        holder.tv0740.text = row.slot3?.formattedShortDuration() ?: "--"

        val manual = row.latestManual
        if (manual != null) {
            holder.tvManual.visibility = View.VISIBLE
            holder.tvManual.text = "수동 ${manual.timeLabel} ${manual.formattedShortDuration()}"
        } else {
            holder.tvManual.visibility = View.GONE
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvDate: TextView = view.findViewById(R.id.tv_history_date)
        val tv0700: TextView = view.findViewById(R.id.tv_history_0700)
        val tv0730: TextView = view.findViewById(R.id.tv_history_0730)
        val tv0740: TextView = view.findViewById(R.id.tv_history_0740)
        val tvManual: TextView = view.findViewById(R.id.tv_history_manual)
    }
}
