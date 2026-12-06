package com.overnight.gesish

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/**
 * 動作の「速い実行」担当のユーザー補助サービス (v0.9〜)。
 *
 * 戻る / ホーム / リセントなどは、ユーザー補助の performGlobalAction で
 * システムに直接頼める。root の input コマンドと違ってプロセスを
 * 起動しないので、ほぼ遅れなく実行できる (Vivid 等のジェスチャー
 * アプリが速いのはこの仕組み)。
 *
 * ユーザー補助でできない動作 (閉じる=強制終了、進む、古い Android の
 * 画面分割・ドロワー) は従来どおり root で実行する併用方式。
 * このサービスが無効の間は全て root 側に落ちる。
 */
class GestureAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // イベントは使わない (グローバルアクションの実行専用)
    }

    override fun onInterrupt() {
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        /** 有効になっている間だけここに自分が入る (同一プロセス前提) */
        @Volatile
        var instance: GestureAccessibilityService? = null
            private set

        /**
         * 動作をユーザー補助で実行する。
         * 戻り値: 実行できたら true、システムに断られたら false、
         * ユーザー補助が使えない (無効 / この動作・機種に無い) なら null。
         * null と false のどちらでも呼び出し側は root にフォールバックする。
         */
        fun performIfAvailable(action: GestureAction): Boolean? {
            val service = instance ?: return null
            if (action == GestureAction.LAST_APP) {
                // リセントを 2 回開くと直前のアプリに戻る。
                // 1 回目でリセントが開ききってから 2 回目を送る
                if (!service.performGlobalAction(GLOBAL_ACTION_RECENTS)) {
                    return false
                }
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed({
                        service.performGlobalAction(GLOBAL_ACTION_RECENTS)
                    }, 350)
                return true
            }
            val global = when (action) {
                GestureAction.BACK -> GLOBAL_ACTION_BACK
                GestureAction.HOME -> GLOBAL_ACTION_HOME
                GestureAction.RECENTS -> GLOBAL_ACTION_RECENTS
                GestureAction.SPLIT ->
                    // GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN は Android 12L (API 32) から
                    if (Build.VERSION.SDK_INT >= 32) {
                        GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
                    } else {
                        return null
                    }
                GestureAction.DRAWER ->
                    // GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS は Android 12 (API 31) から
                    if (Build.VERSION.SDK_INT >= 31) {
                        GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS
                    } else {
                        return null
                    }
                else -> return null
            }
            return service.performGlobalAction(global)
        }
    }
}
