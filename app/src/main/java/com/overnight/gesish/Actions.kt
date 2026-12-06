package com.overnight.gesish

import android.content.SharedPreferences
import java.io.IOException

/** 検出ゾーン (設定画面とサービスで共有する) */
enum class Zone(val labelRes: Int) {
    LEFT_TOP(R.string.zone_left_top),
    LEFT_MIDDLE(R.string.zone_left_middle),
    LEFT_BOTTOM(R.string.zone_left_bottom),
    RIGHT_TOP(R.string.zone_right_top),
    RIGHT_MIDDLE(R.string.zone_right_middle),
    RIGHT_BOTTOM(R.string.zone_right_bottom),
    BOTTOM_LEFT(R.string.zone_bottom_left),
    BOTTOM_CENTER(R.string.zone_bottom_center),
    BOTTOM_RIGHT(R.string.zone_bottom_right)
}

/** ジェスチャーの種別。TAP は割り当て対象外 (ラベル表示のみ) */
enum class Kind(val labelRes: Int) {
    SHORT(R.string.kind_swipe),
    SWIPE_HOLD(R.string.kind_swipe_hold),
    HOLD(R.string.kind_hold),
    TAP(R.string.kind_tap)
}

/**
 * 割り当て可能な動作の一覧 (ユーザーが指定した顔ぶれ)。
 * 設定画面のリストはこの並びで出す。
 * command は root シェルで実行するコマンド。CLOSE と APP_LAUNCH は
 * 実行時に組み立てる必要があるので command を持たず、サービス側で分岐する。
 * この他に「アプリを起動」があり、スロットごとに選んだアプリの
 * パッケージ名を "app:<pkg>" の形で同じ保存キーに入れる。
 */
enum class GestureAction(val labelRes: Int, val command: String?) {
    NONE(R.string.action_none, null),
    BACK(R.string.action_back, "input keyevent 4"),
    FORWARD(R.string.action_forward, "input keyevent 125"),
    HOME(R.string.action_home, "input keyevent 3"),
    DRAWER(R.string.action_drawer, "input keyevent 284"),
    CLOSE(R.string.action_close, null),
    RECENTS(R.string.action_recents, "input keyevent 187"),
    // ラストアプリ: リセントを 2 回開いて直前のアプリに戻る。
    // ユーザー補助が使える時はそちらが速い (補助側で 2 回実行)。
    // root フォールバック用に同じ 2 回押しをコマンドでも持つ
    LAST_APP(R.string.action_last_app, "input keyevent 187; sleep 0.4; input keyevent 187"),
    SPLIT(R.string.action_split, "input keyevent --longpress 187");

    companion object {
        fun fromName(name: String?): GestureAction {
            return values().firstOrNull { it.name == name } ?: NONE
        }
    }
}

/** 割り当ての保存キーと初期値 */
object Assignments {
    const val APP_PREFIX = "app:"

    fun key(zone: Zone, kind: Kind): String = "assign_${zone.name}_${kind.name}"

    /** 保存済みの割り当てを読む */
    fun readSaved(prefs: SharedPreferences, zone: Zone, kind: Kind): String? {
        return prefs.getString(key(zone, kind), null)
    }

    /**
     * 初期の割り当て (本人の指定で最小限):
     * 下端のスワイプ 3 つだけ — 左=戻る、中央=ホーム、右=リセント。
     * あとは全部「なし」。使う分だけ自分で足す前提。
     */
    fun defaultFor(zone: Zone, kind: Kind): GestureAction {
        if (kind != Kind.SHORT) return GestureAction.NONE
        return when (zone) {
            Zone.BOTTOM_LEFT -> GestureAction.BACK
            Zone.BOTTOM_CENTER -> GestureAction.HOME
            Zone.BOTTOM_RIGHT -> GestureAction.RECENTS
            else -> GestureAction.NONE
        }
    }
}

/**
 * root シェルの実行 (自分用アプリなので su 前提で素直に叩く)。
 *
 * v0.8 からシェルは常駐型: su を 1 回だけ起動して使い回す。
 * 以前はコマンドのたびに su -c を新規起動していて、その起動コスト
 * (実測で動作が約 0.5 秒遅れた) が毎回乗っていた。
 * コマンドの終わりは目印行 (echo __GT_DONE_<連番>__:$?) で判定し、
 * 出力と終了コードを呼び出し側へ返す。
 */
object RootShell {
    private const val TIMEOUT_MS = 10_000L
    private val markerRegex = Regex("""__GT_DONE_(\d+)__:(\d+)""")

    private val ioLock = Any()
    private var process: Process? = null
    private var writer: java.io.BufferedWriter? = null
    private var seq = 0

    /** 実行中のコマンド 1 件分。読み取りスレッドがここへ結果を入れる */
    private class Pending {
        val latch = java.util.concurrent.CountDownLatch(1)
        val lines = mutableListOf<String>()
        var exitCode = -1
    }

    @Volatile
    private var current: Pending? = null

    /** シェルが生きていなければ起動する (ioLock の内側で呼ぶこと) */
    private fun ensureStartedLocked(): Boolean {
        val proc = process
        if (proc != null && proc.isAlive) return true
        return try {
            val started = ProcessBuilder("su")
                .redirectErrorStream(true)
                .start()
            process = started
            writer = started.outputStream.bufferedWriter()
            Thread {
                try {
                    started.inputStream.bufferedReader().forEachLine { line ->
                        val match = markerRegex.matchEntire(line.trim())
                        val pending = current
                        if (match != null && pending != null) {
                            pending.exitCode = match.groupValues[2].toIntOrNull() ?: -1
                            pending.latch.countDown()
                        } else if (pending != null) {
                            pending.lines.add(line)
                        }
                    }
                } catch (t: Throwable) {
                    // 読み取り終了時は下の後片付けに任せる
                }
                // シェルが死んだら実行中の呼び出しを失敗で解放する
                current?.latch?.countDown()
                if (process === started) {
                    process = null
                    writer = null
                }
            }.start()
            true
        } catch (e: IOException) {
            false
        }
    }

    /** 事前にシェルを起こしておく (サービス開始時に呼ぶ。初回の動作を速くするため) */
    fun warmUp() {
        synchronized(ioLock) {
            if (ensureStartedLocked()) {
                // 疎通確認も兼ねて空コマンドを流す
                runLocked("true")
            }
        }
    }

    /** ioLock の内側で 1 コマンド実行し、(出力, 終了コード) を返す。失敗時は null */
    private fun runLocked(command: String): Pair<String, Int>? {
        if (!ensureStartedLocked()) return null
        val w = writer ?: return null
        val pending = Pending()
        current = pending
        return try {
            val mySeq = ++seq
            w.write(command)
            w.newLine()
            w.write("echo __GT_DONE_${mySeq}__:\$?")
            w.newLine()
            w.flush()
            val done = pending.latch.await(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!done) {
                // 応答が無いシェルは壊れているとみなして捨てる (次回は新規起動)
                process?.destroy()
                process = null
                writer = null
                null
            } else if (pending.exitCode < 0) {
                null
            } else {
                pending.lines.joinToString("\n") to pending.exitCode
            }
        } catch (e: IOException) {
            process = null
            writer = null
            null
        } catch (e: InterruptedException) {
            null
        } finally {
            if (current === pending) current = null
        }
    }

    /** コマンドを 1 つ実行する。su が無い・拒否されたら false */
    fun exec(command: String): Boolean {
        synchronized(ioLock) {
            return runLocked(command)?.second == 0
        }
    }

    /** 出力ごと返す版 (root テスト用)。失敗したら null */
    fun execWithOutput(command: String): String? {
        synchronized(ioLock) {
            val result = runLocked(command) ?: return null
            return if (result.second == 0) result.first.trim() else null
        }
    }

    /** 常駐シェルを閉じる (サービス終了時) */
    fun close() {
        synchronized(ioLock) {
            try {
                writer?.write("exit")
                writer?.newLine()
                writer?.flush()
            } catch (t: Throwable) {
                // 閉じ際の失敗は無視
            }
            process?.destroy()
            process = null
            writer = null
        }
    }
}
