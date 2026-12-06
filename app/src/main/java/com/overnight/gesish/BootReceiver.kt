package com.overnight.gesish

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 端末の再起動後にジェスチャーを自動で効かせる (v0.10〜の常時ON化)。
 * 「有効」の意思が設定に残っていて、オーバーレイ許可もある時だけ
 * サービスを起こす。意思が OFF の時に勝手に起きたりはしない。
 *
 * 起動を早めるため LOCKED_BOOT_COMPLETED でも受ける (v0.36〜)。
 * ただしロック解除前は認証保護ストレージの設定が読めないので、
 * その場合はサービスだけ先に起こし、「有効」の意思の確認と帯の
 * 構築は解除後にサービス側で行う。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON -> {
                if (!canDraw(context)) return
                context.startForegroundService(
                    Intent(context, GestureService::class.java)
                )
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                val prefs = context.getSharedPreferences(
                    GestureService.PREFS_NAME, Context.MODE_PRIVATE
                )
                val enabled = prefs.getBoolean(GestureService.KEY_ENABLED, true)
                if (!enabled) return
                if (!canDraw(context)) return
                context.startForegroundService(
                    Intent(context, GestureService::class.java)
                )
            }
        }
    }

    private fun canDraw(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    companion object {
        private const val ACTION_QUICKBOOT_POWERON =
            "android.intent.action.QUICKBOOT_POWERON"
    }
}
