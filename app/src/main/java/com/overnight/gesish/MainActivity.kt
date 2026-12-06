package com.overnight.gesish

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/**
 * Gesish の設定画面。
 * 設定タブ (帯の幅・スワイプの距離・ホールドの時間などの設定と、
 * 状態まわり) と動作タブ (ゾーン×種別ごとの動作の割り当て) を
 * 切り替える。
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var permitButton: Button
    private lateinit var toggleButton: Button
    private lateinit var a11yButton: Button
    private lateinit var a11yStatusView: TextView
    private lateinit var widthLeftLabel: TextView
    private lateinit var widthLeftSeek: SeekBar
    private lateinit var widthRightLabel: TextView
    private lateinit var widthRightSeek: SeekBar
    private lateinit var widthBottomLabel: TextView
    private lateinit var widthBottomSeek: SeekBar
    private lateinit var swipeLabelView: TextView
    private lateinit var swipeSeekBar: SeekBar
    private lateinit var holdLabelView: TextView
    private lateinit var holdSeekBar: SeekBar
    private lateinit var labelButton: Button
    private lateinit var rotateButton: Button
    private lateinit var navButton: Button
    private lateinit var navResultView: TextView
    private lateinit var rootTestButton: Button
    private lateinit var rootResultView: TextView

    // タブ (設定 / 動作) まわり (v0.23〜)
    private lateinit var settingsRoot: LinearLayout
    private lateinit var assignRoot: LinearLayout
    private lateinit var appListRoot: LinearLayout
    private lateinit var tabSettingsLabel: TextView
    private lateinit var tabAssignLabel: TextView
    private lateinit var tabSettingsBar: View
    private lateinit var tabAssignBar: View
    private var primaryColor = Color.rgb(17, 17, 17)
    private var secondaryColor = Color.rgb(85, 85, 85)
    private var rowBgColor = Color.rgb(238, 238, 238)

    /** 割り当て行 (タップで選択ダイアログを開く) の参照 */
    private data class SlotRow(val zone: Zone, val kind: Kind, val view: TextView)
    private val slotRows = mutableListOf<SlotRow>()

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun isNight(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = isNight()
        val primary = if (night) Color.WHITE else Color.rgb(17, 17, 17)
        val secondary = if (night) Color.rgb(170, 170, 170) else Color.rgb(85, 85, 85)
        val rowBg = if (night) Color.rgb(28, 28, 28) else Color.rgb(238, 238, 238)
        primaryColor = primary
        secondaryColor = secondary
        rowBgColor = rowBg

        fun text(body: String, size: Float, color: Int, bold: Boolean = false): TextView {
            return TextView(this).apply {
                text = body
                textSize = size
                setTextColor(color)
                if (bold) paint.isFakeBoldText = true
            }
        }

        // 外枠: タイトル + タブ (設定 / 動作) + スクロールする中身。
        // タブ切り替えは Vivid 風 (v0.23〜、本人の指定)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(20f), dp(24f), dp(20f))
        }
        // ステータスバー / ナビバー分の余白を確保する
        outer.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.systemWindowInsets
            v.setPadding(dp(24f), dp(20f) + bars.top, dp(24f), dp(20f) + bars.bottom)
            insets
        }
        outer.addView(text("Gesish", 22f, primary, bold = true))

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12f), 0, dp(4f))
        }
        fun makeTab(label: String, onClick: () -> Unit): Pair<TextView, View> {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val labelView = TextView(this).apply {
                text = label
                textSize = 15f
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(6f), 0, dp(6f))
                setOnClickListener { onClick() }
            }
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(2f)
                )
            }
            box.addView(labelView)
            box.addView(bar)
            tabRow.addView(
                box,
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            return labelView to bar
        }
        val (settingsLabel, settingsBar) = makeTab(getString(R.string.tab_settings)) { showTab(false) }
        val (assignLabel, assignBar) = makeTab(getString(R.string.tab_actions)) { showTab(true) }
        tabSettingsLabel = settingsLabel
        tabSettingsBar = settingsBar
        tabAssignLabel = assignLabel
        tabAssignBar = assignBar
        outer.addView(tabRow)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply { addView(content) }
        outer.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        settingsRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(settingsRoot)
        assignRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        content.addView(assignRoot)
        appListRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        content.addView(appListRoot)

        var root: LinearLayout = settingsRoot
        // グループカード (v0.25〜)。中身はこのカードへ addView する
        fun cardBox(): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(rowBgColor)
                    cornerRadius = dp(12f).toFloat()
                }
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            }
        }
        fun gap(h: Float) {
            root.addView(
                View(this),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(h)
                )
            )
        }
        gap(4f)
        root.addView(
            text(getString(R.string.intro_text), 14f, secondary)
        )
        gap(16f)
        permitButton = Button(this).apply {
            text = getString(R.string.open_overlay_permission)
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }
        root.addView(permitButton)
        gap(20f)

        // --- 設定 (上に集める。v0.24〜、カード化 v0.25〜) ---
        root.addView(text(getString(R.string.settings_heading), 15f, primary, bold = true))
        gap(8f)
        val settingsCard = cardBox()
        root.addView(settingsCard)
        root = settingsCard
        // 帯の幅: エリア別にスライダー (1dp 刻み、v0.24〜)。
        // ドラッグ中は帯を濃く表示して有効エリアを見ながら合わせる
        fun widthSlider(
            labelView: TextView, areaLabelRes: Int, key: String
        ): SeekBar {
            return SeekBar(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40f)
                )
                min = WIDTH_MIN_DP
                max = WIDTH_MAX_DP
                setOnSeekBarChangeListener(object :
                    SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        bar: SeekBar?, progress: Int, fromUser: Boolean
                    ) {
                        if (!fromUser) return
                        prefs().edit().putFloat(key, progress.toFloat()).apply()
                        labelView.text = getString(
                            R.string.width_label_format,
                            getString(areaLabelRes), progress
                        )
                    }

                    override fun onStartTrackingTouch(bar: SeekBar?) {
                        prefs().edit()
                            .putBoolean(GestureService.KEY_STRIP_PREVIEW, true)
                            .apply()
                    }

                    override fun onStopTrackingTouch(bar: SeekBar?) {
                        prefs().edit()
                            .putBoolean(GestureService.KEY_STRIP_PREVIEW, false)
                            .apply()
                    }
                })
            }
        }
        widthLeftLabel = text("", 14f, primary)
        root.addView(widthLeftLabel)
        widthLeftSeek = widthSlider(
            widthLeftLabel, R.string.area_left, GestureService.KEY_STRIP_DP_LEFT
        )
        root.addView(widthLeftSeek)
        gap(12f)
        widthRightLabel = text("", 14f, primary)
        root.addView(widthRightLabel)
        widthRightSeek = widthSlider(
            widthRightLabel, R.string.area_right, GestureService.KEY_STRIP_DP_RIGHT
        )
        root.addView(widthRightSeek)
        gap(12f)
        widthBottomLabel = text("", 14f, primary)
        root.addView(widthBottomLabel)
        widthBottomSeek = widthSlider(
            widthBottomLabel, R.string.area_bottom,
            GestureService.KEY_STRIP_DP_BOTTOM
        )
        root.addView(widthBottomSeek)
        gap(12f)
        // スワイプの距離: 値を上に表示して、その下のスライダーで
        // 直接いじる (v0.19〜、選択ダイアログから変更)
        swipeLabelView = text("", 14f, primary)
        root.addView(swipeLabelView)
        swipeSeekBar = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40f)
            )
            min = SWIPE_MIN_DP
            max = SWIPE_MAX_DP
            setOnSeekBarChangeListener(object :
                SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    if (!fromUser) return
                    prefs().edit()
                        .putFloat(
                            GestureService.KEY_SWIPE_DP, progress.toFloat()
                        )
                        .apply()
                    swipeLabelView.text =
                        getString(R.string.swipe_distance_format, progress)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(swipeSeekBar)
        gap(12f)
        // ホールドの時間もスライダー (v0.23〜)。値は上に表示、
        // 200〜1500ms を 50ms 刻み
        holdLabelView = text("", 14f, primary)
        root.addView(holdLabelView)
        holdSeekBar = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40f)
            )
            min = HOLD_MIN_MS / HOLD_STEP_MS
            max = HOLD_MAX_MS / HOLD_STEP_MS
            setOnSeekBarChangeListener(object :
                SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    if (!fromUser) return
                    val value = (progress * HOLD_STEP_MS).toLong()
                    prefs().edit()
                        .putLong(GestureService.KEY_HOLD_MS, value)
                        .apply()
                    holdLabelView.text =
                        getString(R.string.hold_time_format, value)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(holdSeekBar)
        gap(12f)
        labelButton = Button(this).apply {
            setOnClickListener {
                val now = prefs().getBoolean(GestureService.KEY_LABEL, true)
                prefs().edit()
                    .putBoolean(GestureService.KEY_LABEL, !now)
                    .apply()
                refresh()
            }
        }
        root.addView(labelButton)
        gap(8f)
        rotateButton = Button(this).apply {
            setOnClickListener {
                val now = prefs().getBoolean(
                    GestureService.KEY_ROTATE_FOLLOW, false
                )
                prefs().edit()
                    .putBoolean(GestureService.KEY_ROTATE_FOLLOW, !now)
                    .apply()
                refresh()
            }
        }
        root.addView(rotateButton)
        gap(8f)

        // --- 状態は下に集める (v0.24〜)。root テストもここに統合 ---
        root = settingsRoot
        gap(20f)
        root.addView(text(getString(R.string.status_heading), 15f, primary, bold = true))
        gap(8f)
        val statusCard = cardBox()
        root.addView(statusCard)
        root = statusCard
        statusView = text("", 14f, primary)
        root.addView(statusView)
        gap(8f)
        toggleButton = Button(this).apply {
            setOnClickListener {
                // 有効/無効は「意思」として設定に残す (再起動後の自動開始も
                // この意思を見る)。動いているかどうかはプロセス変数で見る
                val next = !isEnabledByUser()
                prefs().edit()
                    .putBoolean(GestureService.KEY_ENABLED, next)
                    .apply()
                if (next) {
                    startGestureService()
                } else {
                    stopService(Intent(this@MainActivity, GestureService::class.java))
                }
                // 状態表示は少し遅れて更新する (サービスの onCreate/onDestroy 待ち)
                toggleButton.postDelayed({ refresh() }, 300)
            }
        }
        root.addView(toggleButton)
        gap(8f)
        a11yButton = Button(this).apply {
            text = getString(R.string.open_accessibility_settings)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        root.addView(a11yButton)
        gap(4f)
        a11yStatusView = text("", 13f, secondary)
        root.addView(a11yStatusView)
        gap(8f)
        rootTestButton = Button(this).apply {
            text = getString(R.string.root_test_button)
            setOnClickListener { runRootTest() }
        }
        root.addView(rootTestButton)
        rootResultView = text("", 13f, secondary)
        rootResultView.visibility = View.GONE
        root.addView(rootResultView)
        gap(8f)
        navButton = Button(this).apply {
            text = getString(R.string.nav_checking)
            setOnClickListener { onNavToggle() }
        }
        root.addView(navButton)
        navResultView = text("", 13f, secondary)
        navResultView.visibility = View.GONE
        root.addView(navResultView)

        buildAssignTab()
        showTab(false)
        setContentView(outer)
        outer.requestApplyInsets()
        // 常時ON (v0.10〜): 有効の意思があり許可もあるのにサービスが
        // 動いていなければ、開いたついでに起こす。開始ボタンを押させる
        // 運用はやめた
        if (isEnabledByUser() && Settings.canDrawOverlays(this) && !isRunning()) {
            startGestureService()
        }
        refresh()
        refreshNavState()
    }

    /** ユーザーの「有効にしたい」という意思 (未設定なら有効が初期値) */
    private fun isEnabledByUser(): Boolean {
        return prefs().getBoolean(GestureService.KEY_ENABLED, true)
    }

    private fun startGestureService() {
        startForegroundService(Intent(this, GestureService::class.java))
    }

    override fun onResume() {
        super.onResume()
        // 設定画面が前面の間だけ帯を見せる (v0.22〜)
        prefs().edit()
            .putBoolean(GestureService.KEY_SETTINGS_OPEN, true)
            .apply()
        refresh()
        refreshNavState()
    }

    override fun onPause() {
        // 割り当て画面へ移る時はそちらが立て直すので、ここで落としてよい
        prefs().edit()
            .putBoolean(GestureService.KEY_SETTINGS_OPEN, false)
            .apply()
        super.onPause()
    }

    private fun prefs() =
        getSharedPreferences(GestureService.PREFS_NAME, MODE_PRIVATE)

    private fun isRunning(): Boolean {
        // 実態はサービス側のプロセス内変数で見る (v0.3〜。
        // 設定ファイルの記録はプロセス死で取り残されるため使わない)
        return GestureService.processRunning
    }

    // ------------------------------------------------------------------
    // 設定: 帯の幅 (v0.24 でエリア別スライダー化。組み立ては
    // onCreate 内、読み書きは GestureService.stripDpValue と同じキー)
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 設定: スワイプの距離 (v0.12〜、v0.19 でスライダー化)
    //
    // スワイプの下限になる「スワイプとみなす距離」。
    // 小さい速いフリックで操作すると届かずタップになる、という
    // 実地の報告から設定に出した。初期値は本人のフリック実測
    // (15dp くらい) に合わせて 15dp (v0.15〜)。
    // v0.19: 選択肢ダイアログからスライダーに変更 (本人の指示)。
    // 値はスライダーの上に表示する。範囲は 10〜60dp、1dp 刻み。
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 設定: ホールドの時間 (v0.14〜、v0.23 でスライダー化)
    //
    // スワイプホールド / ホールドの判定時間。押してホールドの
    // 体感はこの時間で決まるので設定に出した。スワイプの距離と
    // 同じくスライダーで直接いじる形に統一 (本人の指示)。
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 設定: ナビバーを消す (Magisk / KernelSU モジュール方式)
    //
    // policy_control は OOS が読まないため (v0.4 までの方式)、
    // NavTweaks と同じく overlay で framework のナビバー寸法を 0 にする
    // モジュールを /data/adb/modules に置く方式に変えた (v0.5〜)。
    // 反映と解除のどちらにも再起動が要る。モジュールは再起動しても
    // 残るので、消したらずっと消えたままになる。
    // ------------------------------------------------------------------

    private enum class NavModuleState { NONE, INSTALLED, REMOVE_PENDING, UNKNOWN }

    private var navState = NavModuleState.UNKNOWN

    /** モジュールの設置状態を root で読み直して表示に反映する */
    private fun refreshNavState() {
        Thread {
            val out = RootShell.execWithOutput(
                "M=$MODULE_DIR; if [ -f \$M/remove ]; then echo REMOVE;" +
                    " elif [ -d \$M ]; then echo INSTALLED; else echo NONE; fi"
            )
            val state = when (out) {
                "REMOVE" -> NavModuleState.REMOVE_PENDING
                "INSTALLED" -> NavModuleState.INSTALLED
                "NONE" -> NavModuleState.NONE
                else -> NavModuleState.UNKNOWN
            }
            runOnUiThread {
                navState = state
                when (state) {
                    NavModuleState.NONE -> {
                        navButton.text = getString(R.string.nav_hide)
                        navResultView.text = getString(R.string.nav_install_note)
                    }
                    NavModuleState.INSTALLED -> {
                        navButton.text = getString(R.string.nav_restore)
                        navResultView.text =
                            getString(R.string.nav_installed_note)
                    }
                    NavModuleState.REMOVE_PENDING -> {
                        navButton.text = getString(R.string.nav_cancel_removal)
                        navResultView.text =
                            getString(R.string.nav_removal_pending_note)
                    }
                    NavModuleState.UNKNOWN -> {
                        navButton.text = getString(R.string.nav_unknown)
                        navResultView.text = getString(R.string.nav_unknown_note)
                    }
                }
                navResultView.visibility =
                    if (navResultView.text.isNullOrEmpty()) View.GONE
                    else View.VISIBLE
            }
        }.start()
    }

    private fun onNavToggle() {
        when (navState) {
            NavModuleState.NONE -> installNavModule()
            NavModuleState.INSTALLED -> {
                runNavCommand("touch $MODULE_DIR/remove", needReboot = true)
            }
            NavModuleState.REMOVE_PENDING -> {
                runNavCommand("rm -f $MODULE_DIR/remove", needReboot = false)
            }
            NavModuleState.UNKNOWN -> refreshNavState()
        }
    }

    /** モジュールを設置する (overlay APK と module.prop を置く) */
    private fun installNavModule() {
        navButton.isEnabled = false
        Thread {
            val prepared = prepareModuleFiles()
            val ok = prepared && RootShell.exec(
                "M=$MODULE_DIR; mkdir -p \$M/system/product/overlay;" +
                    " cp ${filesDir.absolutePath}/navbar_overlay.apk" +
                    " \$M/system/product/overlay/GestureNavbarOverlay.apk;" +
                    " cp ${filesDir.absolutePath}/module.prop \$M/module.prop;" +
                    " rm -f \$M/remove \$M/disable;" +
                    " chmod 644 \$M/system/product/overlay/GestureNavbarOverlay.apk" +
                    " \$M/module.prop;" +
                    // v0.4 までの policy_control 方式の残りを掃除する
                    " settings delete global policy_control"
            )
            runOnUiThread {
                navButton.isEnabled = true
                refreshNavState()
                if (ok) showRebootDialog()
            }
        }.start()
    }

    private fun runNavCommand(command: String, needReboot: Boolean) {
        navButton.isEnabled = false
        Thread {
            val ok = RootShell.exec(command)
            runOnUiThread {
                navButton.isEnabled = true
                refreshNavState()
                if (ok && needReboot) showRebootDialog()
            }
        }.start()
    }

    /** 同梱の overlay APK と module.prop をアプリ内ファイルに展開する */
    private fun prepareModuleFiles(): Boolean {
        return try {
            val apkOut = File(filesDir, "navbar_overlay.apk")
            assets.open("navbar_overlay.apk").use { input ->
                apkOut.outputStream().use { output -> input.copyTo(output) }
            }
            File(filesDir, "module.prop").writeText(MODULE_PROP)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun showRebootDialog() {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.reboot_message))
            .setPositiveButton(getString(R.string.reboot_now)) { _, _ ->
                Thread { RootShell.exec("reboot") }.start()
            }
            .setNegativeButton(getString(R.string.later), null)
            .show()
    }

    // ------------------------------------------------------------------
    // root テスト
    // ------------------------------------------------------------------

    /** su が許可されているかをその場で確かめる (動作が動かない時の切り分け用) */
    private fun runRootTest() {
        rootTestButton.isEnabled = false
        rootResultView.visibility = View.VISIBLE
        rootResultView.text = getString(R.string.root_test_running)
        Thread {
            val out = RootShell.execWithOutput("id")
            runOnUiThread {
                rootTestButton.isEnabled = true
                rootResultView.text = if (out != null) {
                    getString(R.string.root_test_result_format, out)
                } else {
                    getString(R.string.root_test_failed)
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------
    // タブ切り替えと動作の割り当て (v0.23〜)
    // ------------------------------------------------------------------

    /** 設定タブ / 動作タブの切り替え。アプリ一覧は動作タブの子画面 */
    private fun showTab(assign: Boolean) {
        settingsRoot.visibility = if (assign) View.GONE else View.VISIBLE
        assignRoot.visibility = if (assign) View.VISIBLE else View.GONE
        appListRoot.visibility = View.GONE
        val accent = Color.rgb(200, 150, 30)
        tabSettingsLabel.setTextColor(if (assign) secondaryColor else primaryColor)
        tabSettingsLabel.paint.isFakeBoldText = !assign
        tabSettingsBar.setBackgroundColor(if (assign) Color.TRANSPARENT else accent)
        tabAssignLabel.setTextColor(if (assign) primaryColor else secondaryColor)
        tabAssignLabel.paint.isFakeBoldText = assign
        tabAssignBar.setBackgroundColor(if (assign) accent else Color.TRANSPARENT)
    }

    private fun makeRow(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(primaryColor)
            setBackgroundColor(rowBgColor)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setOnClickListener { onClick() }
        }
    }

    private fun addRowTo(container: LinearLayout, row: View, bottomMargin: Int = 6) {
        container.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { this.bottomMargin = dp(bottomMargin.toFloat()) }
        )
    }

    private fun buildAssignTab() {
        val hint = TextView(this).apply {
            text = getString(R.string.tap_to_change)
            textSize = 13f
            setTextColor(secondaryColor)
            setPadding(0, dp(6f), 0, dp(12f))
        }
        assignRoot.addView(hint)
        slotRows.clear()
        val assignKinds = listOf(Kind.SHORT, Kind.SWIPE_HOLD, Kind.HOLD)
        // 並びは 左端 → 下端 → 右端 (本人の指定)。エリアごとに
        // 見出しで区切る
        val groups = listOf(
            getString(R.string.area_left) to listOf(
                Zone.LEFT_TOP, Zone.LEFT_MIDDLE, Zone.LEFT_BOTTOM
            ),
            getString(R.string.area_bottom) to listOf(
                Zone.BOTTOM_LEFT, Zone.BOTTOM_CENTER, Zone.BOTTOM_RIGHT
            ),
            getString(R.string.area_right) to listOf(
                Zone.RIGHT_TOP, Zone.RIGHT_MIDDLE, Zone.RIGHT_BOTTOM
            )
        )
        for ((index, group) in groups.withIndex()) {
            if (index > 0) {
                // 区切りは線 1 本 (本人の指定)
                val sepTop = View(this)
                assignRoot.addView(
                    sepTop,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(8f)
                    )
                )
                val line = View(this).apply {
                    setBackgroundColor(secondaryColor)
                }
                assignRoot.addView(
                    line,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)
                    )
                )
                val sepBottom = View(this)
                assignRoot.addView(
                    sepBottom,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(10f)
                    )
                )
            }
            val heading = TextView(this).apply {
                text = group.first
                textSize = 15f
                setTextColor(primaryColor)
                paint.isFakeBoldText = true
                setPadding(0, dp(4f), 0, dp(8f))
            }
            assignRoot.addView(heading)
            for (zone in group.second) {
                for (kind in assignKinds) {
                    val row = makeRow("") { showAssignDialog(zone, kind) }
                    addRowTo(assignRoot, row)
                    slotRows.add(SlotRow(zone, kind, row))
                }
            }
        }
        refreshSlots()
    }

    /** スロットの現在の表示名 (未設定なら初期値、アプリならアプリ名) */
    private fun slotDisplay(zone: Zone, kind: Kind): String {
        val saved = Assignments.readSaved(prefs(), zone, kind)
        return when {
            saved == null -> getString(Assignments.defaultFor(zone, kind).labelRes)
            saved.startsWith(Assignments.APP_PREFIX) -> {
                val pkg = saved.removePrefix(Assignments.APP_PREFIX)
                getString(R.string.launch_app_format, appLabel(pkg))
            }
            else -> getString(GestureAction.fromName(saved).labelRes)
        }
    }

    private fun appLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (t: Throwable) {
            pkg
        }
    }

    /** ゾーンの位置だけの短い名前 (見出しがエリアを持つので行は位置のみ) */
    private fun positionLabel(zone: Zone): String {
        return getString(
            when (zone) {
                Zone.LEFT_TOP, Zone.RIGHT_TOP -> R.string.position_top
                Zone.LEFT_MIDDLE, Zone.RIGHT_MIDDLE, Zone.BOTTOM_CENTER ->
                    R.string.position_center
                Zone.LEFT_BOTTOM, Zone.RIGHT_BOTTOM -> R.string.position_bottom
                Zone.BOTTOM_LEFT -> R.string.position_left
                Zone.BOTTOM_RIGHT -> R.string.position_right
            }
        )
    }

    private fun refreshSlots() {
        for (row in slotRows) {
            row.view.text = getString(
                R.string.slot_row_format,
                positionLabel(row.zone), getString(row.kind.labelRes),
                slotDisplay(row.zone, row.kind)
            )
        }
    }

    private fun showAssignDialog(zone: Zone, kind: Kind) {
        val actions = GestureAction.values()
        val items = (actions.map { getString(it.labelRes) } +
            getString(R.string.app_select)).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(
                getString(
                    R.string.gesture_detect_format,
                    getString(zone.labelRes), getString(kind.labelRes)
                )
            )
            .setItems(items) { _, which ->
                if (which < actions.size) {
                    prefs().edit()
                        .putString(Assignments.key(zone, kind), actions[which].name)
                        .apply()
                    refreshSlots()
                } else {
                    showAppList(zone, kind)
                }
            }
            .show()
    }

    /** アプリ一覧を動作タブの子画面として出す */
    private fun showAppList(zone: Zone, kind: Kind) {
        appListRoot.removeAllViews()
        val title = TextView(this).apply {
            text = getString(R.string.app_list)
            textSize = 16f
            setTextColor(primaryColor)
            paint.isFakeBoldText = true
            setPadding(0, dp(6f), 0, dp(10f))
        }
        appListRoot.addView(title)

        // 検索とアイコン付きの行 (本人の指示)。アプリ一覧は
        // 1 回だけ読み込んで、絞り込みは手元のリストに対して行う
        val apps = launcherApps()
        val rowsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun renderRows(query: String) {
            rowsBox.removeAllViews()
            val filtered = if (query.isEmpty()) apps else apps.filter {
                it.label.contains(query, ignoreCase = true)
            }
            if (filtered.isEmpty()) {
                val empty = TextView(this@MainActivity).apply {
                    text = getString(R.string.no_launchable_apps)
                    textSize = 14f
                    setTextColor(secondaryColor)
                }
                rowsBox.addView(empty)
                return
            }
            for (app in filtered) {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setBackgroundColor(rowBgColor)
                    setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                    val iconView = ImageView(this@MainActivity).apply {
                        setImageDrawable(app.icon)
                    }
                    addView(
                        iconView,
                        LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                            marginEnd = dp(10f)
                        }
                    )
                    val labelView = TextView(this@MainActivity).apply {
                        text = app.label
                        textSize = 14f
                        setTextColor(primaryColor)
                    }
                    addView(labelView)
                    setOnClickListener {
                        prefs().edit()
                            .putString(
                                Assignments.key(zone, kind),
                                Assignments.APP_PREFIX + app.pkg
                            )
                            .apply()
                        refreshSlots()
                        showTab(true)
                    }
                }
                addRowTo(rowsBox, row)
            }
        }
        val search = EditText(this).apply {
            hint = getString(R.string.search_hint)
            textSize = 14f
            setTextColor(primaryColor)
            setHintTextColor(secondaryColor)
            isSingleLine = true
            // 背景なしだと地に埋もれて見えないので、行と同じ面を付ける
            background = GradientDrawable().apply {
                setColor(rowBgColor)
                cornerRadius = dp(6f).toFloat()
            }
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable?) {
                    renderRows(e?.toString()?.trim() ?: "")
                }

                override fun beforeTextChanged(
                    c: CharSequence?, a: Int, b: Int, d: Int
                ) {
                }

                override fun onTextChanged(
                    c: CharSequence?, a: Int, b: Int, d: Int
                ) {
                }
            })
        }
        addRowTo(appListRoot, search, 12)
        appListRoot.addView(rowsBox)
        renderRows("")
        settingsRoot.visibility = View.GONE
        assignRoot.visibility = View.GONE
        appListRoot.visibility = View.VISIBLE
    }

    /**
     * 起動できるアプリの一覧。ランチャーにアイコンが出るアプリ
     * だけを対象にする (AppManager のような道具系は出なくてよい、
     * という本人の線引き)。Android 11 以降のパッケージ可視性で
     * 欠けないよう QUERY_ALL_PACKAGES を宣言してある。
     */
    private class AppEntry(
        val label: String,
        val pkg: String,
        val icon: android.graphics.drawable.Drawable?
    )

    private fun launcherApps(): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                val label = try {
                    ri.loadLabel(packageManager).toString()
                } catch (t: Throwable) {
                    pkg
                }
                val icon = try {
                    ri.loadIcon(packageManager)
                } catch (t: Throwable) {
                    null
                }
                AppEntry(label, pkg, icon)
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label }
    }

    // ------------------------------------------------------------------
    // 状態表示
    // ------------------------------------------------------------------

    private fun refresh() {
        val canOverlay = Settings.canDrawOverlays(this)
        val running = isRunning()
        val enabled = isEnabledByUser()
        statusView.text = when {
            !canOverlay -> getString(R.string.status_no_overlay)
            !enabled -> getString(R.string.status_disabled)
            running -> getString(R.string.status_running)
            else -> getString(R.string.status_starting)
        }
        permitButton.visibility = if (canOverlay) View.GONE else View.VISIBLE
        toggleButton.text =
            if (enabled) getString(R.string.disable) else getString(R.string.enable)
        toggleButton.isEnabled = canOverlay
        a11yStatusView.text =
            if (GestureAccessibilityService.instance != null) {
                getString(R.string.a11y_on)
            } else {
                getString(R.string.a11y_off)
            }
        val leftDp = GestureService.stripDpValue(
            prefs(), GestureService.KEY_STRIP_DP_LEFT
        ).toInt()
        val rightDp = GestureService.stripDpValue(
            prefs(), GestureService.KEY_STRIP_DP_RIGHT
        ).toInt()
        val bottomDp = GestureService.stripDpValue(
            prefs(), GestureService.KEY_STRIP_DP_BOTTOM
        ).toInt()
        widthLeftLabel.text = getString(
            R.string.width_label_format, getString(R.string.area_left), leftDp
        )
        if (widthLeftSeek.progress != leftDp) widthLeftSeek.progress = leftDp
        widthRightLabel.text = getString(
            R.string.width_label_format, getString(R.string.area_right), rightDp
        )
        if (widthRightSeek.progress != rightDp) widthRightSeek.progress = rightDp
        widthBottomLabel.text = getString(
            R.string.width_label_format, getString(R.string.area_bottom), bottomDp
        )
        if (widthBottomSeek.progress != bottomDp) widthBottomSeek.progress = bottomDp
        val swipeDp = prefs().getFloat(
            GestureService.KEY_SWIPE_DP, GestureService.SWIPE_DP_DEFAULT
        ).toInt()
        swipeLabelView.text = getString(R.string.swipe_distance_format, swipeDp)
        if (swipeSeekBar.progress != swipeDp) {
            swipeSeekBar.progress = swipeDp
        }
        val holdMs = prefs().getLong(
            GestureService.KEY_HOLD_MS, GestureService.HOLD_MS_DEFAULT
        )
        holdLabelView.text = getString(R.string.hold_time_format, holdMs)
        val holdProgress = (holdMs / HOLD_STEP_MS).toInt()
        if (holdSeekBar.progress != holdProgress) {
            holdSeekBar.progress = holdProgress
        }
        val labelOn = prefs().getBoolean(GestureService.KEY_LABEL, true)
        labelButton.text = getString(
            R.string.label_display_format, if (labelOn) "ON" else "OFF"
        )
        val rotateOn = prefs().getBoolean(
            GestureService.KEY_ROTATE_FOLLOW, false
        )
        rotateButton.text = getString(
            R.string.rotate_follow_format, if (rotateOn) "ON" else "OFF"
        )
    }

    companion object {
        /** スワイプの距離スライダーの範囲 (dp) */
        private const val SWIPE_MIN_DP = 10
        private const val SWIPE_MAX_DP = 60

        /** 帯の幅スライダーの範囲 (dp、1dp 刻み) */
        private const val WIDTH_MIN_DP = 8
        private const val WIDTH_MAX_DP = 48

        /** ホールドの時間スライダーの範囲 (ms、50ms 刻み) */
        private const val HOLD_MIN_MS = 200
        private const val HOLD_MAX_MS = 1500
        private const val HOLD_STEP_MS = 50

        /** ナビバー消しモジュールの置き場所 (Magisk / KernelSU 共通) */
        private const val MODULE_DIR = "/data/adb/modules/gesish_navbar"

        private const val MODULE_PROP = "id=gesish_navbar\n" +
            "name=Gesish NavBar Hider\n" +
            "version=v1\n" +
            "versionCode=1\n" +
            "author=otouotouotou\n" +
            "description=Hides the navigation bar via a framework overlay" +
            " (navigation_bar_height = 0). Managed by Gesish.\n"
    }
}
