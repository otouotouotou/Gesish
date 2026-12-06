package com.overnight.gesish

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.UserManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * ジェスチャー検出と動作の実行を行うサービス。
 *
 * 画面端に細い帯 (ストリップ) のオーバーレイ窓を置き、帯の中で
 * 始まったタッチを「スワイプ / スワイプホールド / ホールド /
 * タップ」に分類する。タップ以外には設定画面で割り当てた動作を
 * 実行する (自分用なので root 前提。実行は RootShell 経由)。
 * スワイプとみなす距離は設定で変えられる (v0.12〜)。
 *
 * 設計条件 (Vivid の不満から): 当たり判定は画面端の帯だけに置き、
 * それ以外の場所には窓を置かない。下のアプリのタッチを横取りしない。
 */
class GestureService : Service() {

    private var windowManager: WindowManager? = null
    private val stripViews = mutableListOf<View>()
    private var labelView: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hideLabelRunnable = Runnable { hideLabel() }

    /** root コマンドはタッチ処理を止めないよう裏で実行する */
    private val shellExecutor = Executors.newSingleThreadExecutor()

    /** 帯の幅やプレビュー表示が設定で変わったら、帯を作り直して即反映する */
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_STRIP_DP || key == KEY_STRIP_DP_LEFT ||
                key == KEY_STRIP_DP_RIGHT || key == KEY_STRIP_DP_BOTTOM ||
                key == KEY_STRIP_PREVIEW || key == KEY_SETTINGS_OPEN
            ) rebuildStrips()
        }

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    /**
     * 回転への追従。帯はサービス開始時点の画面幅で作るため、
     * 横向きにすると下端 3 分割の幅がずれる。構成変更の通知を
     * 受けて帯を作り直す。少し遅らせるのは、画面寸法が新しい
     * 向きに切り替わってから測るため。スイッチの初期値は OFF
     * (本人の指定)。
     */
    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!prefs().getBoolean(KEY_ROTATE_FOLLOW, false)) return
            handler.postDelayed({ rebuildStrips() }, 300)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** 初期化 (帯の構築など) が済んだか。ロック解除待ちの間は false */
    private var initialized = false

    /**
     * ロック解除の通知を受けて初期化する (起動を早める措置)。
     * 「無効」の意思が設定にあれば、勝手に有効化せずそのまま止まる。
     */
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!prefs().getBoolean(KEY_ENABLED, true)) {
                stopSelf()
                return
            }
            initAfterUnlock()
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        windowManager = getSystemService(WindowManager::class.java)
        // 起動直後 (ロック解除前) に起こされた時は、認証保護ストレージの
        // 設定がまだ読めない。帯の構築などの初期化は解除を待って行う
        val um = getSystemService(UserManager::class.java)
        if (um != null && !um.isUserUnlocked) {
            registerReceiver(
                unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED)
            )
            processRunning = true
            return
        }
        initAfterUnlock()
    }

    /** ロック解除後に行う初期化 (帯の構築・監視の登録・シェルの準備) */
    private fun initAfterUnlock() {
        if (initialized) return
        initialized = true
        buildStrips()
        prefs().registerOnSharedPreferenceChangeListener(prefListener)
        registerReceiver(
            configReceiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED)
        )
        // 常駐 root シェルを先に起こしておく (最初のジェスチャーで
        // su の起動コストを払わないため)
        shellExecutor.execute { RootShell.warmUp() }
        processRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(configReceiver) }
        runCatching { unregisterReceiver(unlockReceiver) }
        if (initialized) {
            prefs().unregisterOnSharedPreferenceChangeListener(prefListener)
        }
        handler.removeCallbacks(hideLabelRunnable)
        hideLabel()
        removeStrips()
        shellExecutor.shutdownNow()
        RootShell.close()
        processRunning = false
        super.onDestroy()
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    // ------------------------------------------------------------------
    // 前面サービスの通知
    // ------------------------------------------------------------------

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_gesture)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIF_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    // ------------------------------------------------------------------
    // 帯 (ストリップ) の配置
    // ------------------------------------------------------------------

    /** エリア別の帯の幅 (dp)。未設定なら旧・共通の幅を引き継ぐ */
    private fun stripDp(key: String): Float {
        return stripDpValue(prefs(), key)
    }

    private fun removeStrips() {
        val wm = windowManager
        for (v in stripViews) {
            try {
                wm?.removeView(v)
            } catch (t: Throwable) {
                // 既に外れていたら何もしない
            }
        }
        stripViews.clear()
    }

    /** 帯の幅の変更を反映する (帯だけ作り直す) */
    private fun rebuildStrips() {
        removeStrips()
        buildStrips()
    }

    private fun buildStrips() {
        val wm = windowManager ?: return
        // エリア別の幅 (v0.11〜)。下端の 3 ゾーンは同じ太さを共有する
        val leftWidth = dp(stripDp(KEY_STRIP_DP_LEFT))
        val rightWidth = dp(stripDp(KEY_STRIP_DP_RIGHT))
        val bottomWidth = dp(stripDp(KEY_STRIP_DP_BOTTOM))
        // 帯の色: 見えるのは設定画面を開いている間だけ (v0.22〜)。
        // 通常使用中は完全透明にする (当たり判定はそのまま効く)。
        // 幅の調整中 (プレビュー) は有効エリアがはっきり分かるよう濃くする
        val preview = prefs().getBoolean(KEY_STRIP_PREVIEW, false)
        val settingsOpen = prefs().getBoolean(KEY_SETTINGS_OPEN, false)
        val stripColor = when {
            preview -> Color.argb(170, 245, 188, 62) // 金色・濃いめ (調整中)
            settingsOpen -> Color.argb(70, 245, 188, 62) // 金色・半透明
            else -> Color.TRANSPARENT // 通常は見えない
        }

        fun stripParams(width: Int, height: Int, gravity: Int): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                this.gravity = gravity
            }
        }

        fun addStrip(zone: Zone, params: WindowManager.LayoutParams) {
            val view = View(this)
            view.setBackgroundColor(stripColor)
            view.setOnTouchListener(StripTouchListener(zone))
            wm.addView(view, params)
            stripViews.add(view)
        }

        // 左右の帯も 3 分割 (v0.27〜)。先に置く (下端との角は
        // 下端側を優先する)
        val screenHeight = resources.displayMetrics.heightPixels
        val thirdH = screenHeight / 3
        val leftZones = listOf(Zone.LEFT_TOP, Zone.LEFT_MIDDLE, Zone.LEFT_BOTTOM)
        val rightZones = listOf(Zone.RIGHT_TOP, Zone.RIGHT_MIDDLE, Zone.RIGHT_BOTTOM)
        for ((i, zone) in leftZones.withIndex()) {
            val h = if (i == 2) screenHeight - thirdH * 2 else thirdH
            val p = stripParams(leftWidth, h, Gravity.TOP or Gravity.START)
            p.y = thirdH * i
            addStrip(zone, p)
        }
        for ((i, zone) in rightZones.withIndex()) {
            val h = if (i == 2) screenHeight - thirdH * 2 else thirdH
            val p = stripParams(rightWidth, h, Gravity.TOP or Gravity.END)
            p.y = thirdH * i
            addStrip(zone, p)
        }
        // 下端は 3 分割 (後に置くので角ではこちらが取る)
        val screenWidth = resources.displayMetrics.widthPixels
        val third = screenWidth / 3
        val bottomZones = listOf(Zone.BOTTOM_LEFT, Zone.BOTTOM_CENTER, Zone.BOTTOM_RIGHT)
        for ((i, zone) in bottomZones.withIndex()) {
            val w = if (i == 2) screenWidth - third * 2 else third
            val p = stripParams(w, bottomWidth, Gravity.BOTTOM or Gravity.START)
            p.x = third * i
            addStrip(zone, p)
        }
    }

    // ------------------------------------------------------------------
    // タッチの分類
    // ------------------------------------------------------------------

    /**
     * 帯 1 本分のタッチ追跡。指が端から内側へ動いた距離 (inward) の
     * 最大値と、押している時間で分類する。
     * - スワイプ: 離した時の inward が「スワイプの距離」(設定値、
     *   初期 15dp) 以上 — 離した瞬間に発火する。短い/長いの
     *   区別はなく1項目にまとめた (本人の命名で「スワイプ」)
     * - スワイプホールド: 「ホールドの時間」(設定値、初期
     *   600ms) 経過時点でまだ触っていて、inward が設定値以上なら、
     *   その場で発火。スワイプとの違いは「離す前に発火するか」
     *   と割り当てが別なこと
     * - ホールド: 設定時間経過時点でまだ触っていて、inward が
     *   設定値未満なら、その場で発火
     * - タップ: それ以外 (設定値未満で離した) — 割り当て対象外、
     *   ラベル表示のみ
     */
    private inner class StripTouchListener(private val zone: Zone) : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var maxInward = 0f
        private var touching = false
        private var fired = false

        private val holdRunnable = Runnable {
            if (touching && !fired) {
                fired = true
                // スワイプの距離は設定値をその場で読む (帯を作り直さなく
                // ても次のジェスチャーから効く)
                val swipeMinPx = dp(
                    prefs().getFloat(KEY_SWIPE_DP, SWIPE_DP_DEFAULT)
                ).toFloat()
                if (maxInward >= swipeMinPx) {
                    onGesture(zone, Kind.SWIPE_HOLD)
                } else {
                    onGesture(zone, Kind.HOLD)
                }
            }
        }

        private fun inward(ev: MotionEvent): Float {
            return when (zone) {
                Zone.LEFT_TOP, Zone.LEFT_MIDDLE, Zone.LEFT_BOTTOM ->
                    ev.rawX - downRawX
                Zone.RIGHT_TOP, Zone.RIGHT_MIDDLE, Zone.RIGHT_BOTTOM ->
                    downRawX - ev.rawX
                else -> downRawY - ev.rawY // 下端 3 ゾーン
            }
        }

        override fun onTouch(v: View, ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    maxInward = 0f
                    touching = true
                    fired = false
                    // ホールドの時間は設定値をその場で読む
                    handler.postDelayed(
                        holdRunnable,
                        prefs().getLong(KEY_HOLD_MS, HOLD_MS_DEFAULT)
                    )
                }
                MotionEvent.ACTION_MOVE -> {
                    val d = inward(ev)
                    if (d > maxInward) maxInward = d
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(holdRunnable)
                    touching = false
                    if (!fired) {
                        val d = inward(ev)
                        if (d > maxInward) maxInward = d
                        // スワイプの距離は設定値をその場で読む (帯を作り
                        // 直さなくても次のジェスチャーから効く)
                        val swipeMinPx = dp(
                            prefs().getFloat(KEY_SWIPE_DP, SWIPE_DP_DEFAULT)
                        ).toFloat()
                        if (maxInward >= swipeMinPx) {
                            onGesture(zone, Kind.SHORT)
                        } else {
                            onGesture(zone, Kind.TAP)
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(holdRunnable)
                    touching = false
                }
            }
            return true
        }
    }

    // ------------------------------------------------------------------
    // 検出 → 動作の実行
    // ------------------------------------------------------------------

    private fun onGesture(zone: Zone, kind: Kind) {
        vibrate(kind)
        val detectText = getString(
            R.string.gesture_detect_format,
            getString(zone.labelRes), getString(kind.labelRes)
        )
        if (kind == Kind.TAP) {
            showLabel(detectText)
            return
        }
        val saved = Assignments.readSaved(prefs(), zone, kind)
        when {
            // スロットに選んだアプリが入っている場合
            saved != null && saved.startsWith(Assignments.APP_PREFIX) -> {
                val pkg = saved.removePrefix(Assignments.APP_PREFIX)
                val label = appLabel(pkg)
                showLabel(label)
                runAction(label) { executeApp(pkg) }
            }
            saved != null -> {
                val action = GestureAction.fromName(saved)
                if (action == GestureAction.NONE) {
                    showLabel(detectText)
                } else {
                    val actionLabel = getString(action.labelRes)
                    showLabel(actionLabel)
                    runAction(actionLabel) { execute(action) }
                }
            }
            else -> {
                val action = Assignments.defaultFor(zone, kind)
                if (action == GestureAction.NONE) {
                    showLabel(detectText)
                } else {
                    val actionLabel = getString(action.labelRes)
                    showLabel(actionLabel)
                    runAction(actionLabel) { execute(action) }
                }
            }
        }
    }

    /**
     * 動作を裏で実行する。失敗したら失敗と分かるようにラベルへ出す
     * (黙って失敗すると切り分けできない)。
     */
    private fun runAction(actionLabel: String, block: () -> Boolean) {
        shellExecutor.execute {
            val ok = try {
                block()
            } catch (t: Throwable) {
                false
            }
            if (!ok) {
                handler.post {
                    showLabel(
                        getString(R.string.action_failed_format, actionLabel)
                    )
                }
            }
        }
    }

    /** 動作を 1 つ実行する (呼び出し側のスレッドで同期実行)。成否を返す */
    private fun execute(action: GestureAction): Boolean {
        // 動作ごとに実行経路を使い分ける (v0.9〜):
        // ユーザー補助でできる動作はそちらが速い。使えない・断られた
        // 場合は root にフォールバックする。
        if (GestureAccessibilityService.performIfAvailable(action) == true) {
            return true
        }
        if (action == GestureAction.CLOSE) {
            // 最前面のアプリを強制終了する。前面パッケージ名は dumpsys から取る。
            // 自分自身 (このアプリ) だけは対象から外す。
            val script = "pkg=\$(dumpsys activity activities | grep -m1 topResumedActivity" +
                " | awk '{print \$3}' | cut -d/ -f1);" +
                " if [ -n \"\$pkg\" ] && [ \"\$pkg\" != \"$packageName\" ];" +
                " then am force-stop \"\$pkg\"; fi"
            return RootShell.exec(script)
        }
        val command = action.command ?: return false
        return RootShell.exec(command)
    }

    /** 選ばれたアプリを root 経由で起動する (背面からの起動制限を避けるため) */
    private fun executeApp(pkg: String): Boolean {
        val component = try {
            packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToString()
        } catch (t: Throwable) {
            null
        }
        val command = if (component != null) {
            "am start -n $component"
        } else {
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        }
        return RootShell.exec(command)
    }

    /** パッケージ名からアプリ名を引く (ラベルの表示用) */
    private fun appLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (t: Throwable) {
            pkg
        }
    }

    // ------------------------------------------------------------------
    // 中央ラベルとバイブ
    // ------------------------------------------------------------------

    private fun showLabel(text: String) {
        // ラベル表示が OFF なら出さない (バイブは別に鳴る。
        // 「動いたことだけ分かればいい」人向けの切り替え、v0.20〜)
        if (!prefs().getBoolean(KEY_LABEL, true)) return
        val wm = windowManager ?: return
        var label = labelView
        if (label == null) {
            label = TextView(this).apply {
                textSize = 22f
                setTextColor(Color.WHITE)
                setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(Color.argb(230, 11, 35, 84)) // 紺
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }
            try {
                wm.addView(label, params)
            } catch (t: Throwable) {
                return
            }
            labelView = label
        }
        label.text = text
        label.visibility = View.VISIBLE
        handler.removeCallbacks(hideLabelRunnable)
        handler.postDelayed(hideLabelRunnable, LABEL_MS)
    }

    private fun hideLabel() {
        labelView?.visibility = View.GONE
    }

    private fun vibrate(kind: Kind) {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        val effect = when (kind) {
            Kind.SHORT -> VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
            Kind.SWIPE_HOLD -> VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE)
            Kind.HOLD -> VibrationEffect.createOneShot(150, VibrationEffect.DEFAULT_AMPLITUDE)
            Kind.TAP -> VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE)
            else -> VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        vibrator.vibrate(effect)
    }

    companion object {
        /**
         * サービスが生きているかどうか。プロセス内の変数で持つのが肝:
         * 設定ファイルに残すと、更新や強制終了でプロセスが死んだ時に
         * 「動いている」という記録だけが取り残されて復帰できなくなる
         * (v0.2 で実際に起きた)。プロセスが死ねばこの変数も消えるので、
         * 記録と実態がずれない。
         */
        @Volatile
        var processRunning = false

        const val PREFS_NAME = "gesture_test"
        const val KEY_STRIP_DP = "strip_dp"

        /** 中央ラベルの表示 ON/OFF (v0.20〜。初期値は ON) */
        const val KEY_LABEL = "label_enabled"

        /**
         * エリア別の帯の幅 (v0.11〜。左端 / 右端 / 下端の 3 系統。
         * 下端の 3 ゾーンは同じ太さを共有する)。未設定のエリアは
         * 旧・共通の幅 (KEY_STRIP_DP) を引き継ぐので、v0.10 までの
         * 設定はそのまま生きる
         */
        const val KEY_STRIP_DP_LEFT = "strip_dp_left"
        const val KEY_STRIP_DP_RIGHT = "strip_dp_right"
        const val KEY_STRIP_DP_BOTTOM = "strip_dp_bottom"

        /** エリア別の幅を読む (設定画面からも同じ読み方をする) */
        fun stripDpValue(prefs: SharedPreferences, key: String): Float {
            return prefs.getFloat(
                key, prefs.getFloat(KEY_STRIP_DP, STRIP_DP_DEFAULT)
            )
        }

        /**
         * ユーザーの「有効にしたい」という意思 (v0.10〜の常時ON化)。
         * これは意思の記録なので設定ファイルに置くのが正しい。
         * 「いま動いているか」は従来どおりプロセス内変数で見る
         * (取り残されると詰むのは状態の方。意思は残るのが正しい)。
         */
        const val KEY_ENABLED = "enabled"

        /** 帯の幅の調整中だけ true にして、有効エリアを濃く表示する */
        const val KEY_STRIP_PREVIEW = "strip_preview"

        /** 設定画面が前面にあるか (v0.22〜。帯を見せるかの切り替え) */
        const val KEY_SETTINGS_OPEN = "settings_open"

        /** 回転に追従するか (初期値 OFF) */
        const val KEY_ROTATE_FOLLOW = "rotate_follow"

        /**
         * スワイプとみなす距離 (dp、v0.12〜)。短スワイプの下限。
         * 初期値は v0.15 で 15dp に変更: 本人の戻るフリックの実測が
         * 15dp くらいだったため (45dp ではタップに落ちていた)。
         * 設定で 15〜45dp に変えられる
         */
        const val KEY_SWIPE_DP = "swipe_dp"
        const val SWIPE_DP_DEFAULT = 15f

        /**
         * ホールド判定までの時間 (ms、v0.14〜)。スワイプしてホールドと
         * ホールドの共通の分岐点。短すぎるとフリックの途中で発火し、
         * 長すぎると待たされる感覚になる
         */
        const val KEY_HOLD_MS = "hold_ms"
        const val HOLD_MS_DEFAULT = 600L
        private const val CHANNEL_ID = "gesture_test"
        private const val NOTIF_ID = 1

        // 判定のしきい値 (検証で調整する前提の初期値)
        const val STRIP_DP_DEFAULT = 24f // 帯の幅のデフォルト
        private const val LABEL_MS = 1000L // 中央ラベルの表示時間
    }
}
