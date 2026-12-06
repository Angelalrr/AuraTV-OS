package com.auratv.os

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

class LauncherGuardService : AccessibilityService() {

    data class KeyRule(val shortAction: String?, val longAction: String?)

    companion object {
        var instance: LauncherGuardService? = null
        var learnMode: Boolean = false
        var onKeyLearned: ((Int, String) -> Unit)? = null
        var onWebAction: ((String) -> Unit)? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val rulesMap = HashMap<Int, KeyRule>()
    private var longPressRunnable: Runnable? = null
    private var longTriggered = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        reloadRules()
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    fun reloadRules() {
        rulesMap.clear()
        val raw = getSharedPreferences("tv_prefs", MODE_PRIVATE).getString("button_rules", "{}") ?: "{}"
        try {
            val json = JSONObject(raw)
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val code = k.toIntOrNull() ?: continue
                val obj = json.getJSONObject(k)
                val s = obj.optString("short", "").ifBlank { null }
                val l = obj.optString("long", "").ifBlank { null }
                if (s != null || l != null) rulesMap[code] = KeyRule(s, l)
            }
        } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        val prefs = getSharedPreferences("tv_prefs", MODE_PRIVATE)
        val locked = prefs.getBoolean("launcher_lock", false)
        val allowExitUntil = prefs.getLong("allow_exit_until", 0L)
        if (!locked || System.currentTimeMillis() < allowExitUntil) return

        val def = "com.google.android.apps.tv.launcherx,com.google.android.tvlauncher,com.mitv.tvhome,com.xiaomi.mitv.tvhome,com.amazon.tv.launcher,com.android.tv.launcher,com.droidlogic.launcher,com.tcl.tvhome"
        val blocked = (prefs.getString("blocked_launchers", def) ?: def)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }

        if (pkg in blocked) openMyLauncher("")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (learnMode) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                onKeyLearned?.invoke(code, KeyEvent.keyCodeToString(code))
            }
            return true
        }

        val rule = rulesMap[code] ?: return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                longTriggered = false
                if (rule.longAction != null) {
                    longPressRunnable = Runnable {
                        longTriggered = true
                        executeAction(rule.longAction)
                    }
                    handler.postDelayed(longPressRunnable!!, 550)
                } else if (rule.shortAction != null) {
                    executeAction(rule.shortAction)
                }
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP) {
            longPressRunnable?.let { handler.removeCallbacks(it) }
            longPressRunnable = null
            if (!longTriggered && rule.longAction != null && rule.shortAction != null) {
                executeAction(rule.shortAction)
            }
            longTriggered = false
            return true
        }
        return false
    }

    private fun executeAction(action: String) {
        when {
            action == "disable" -> {}
            action == "home" -> openMyLauncher("")
            action == "tv" -> openMyLauncher("open_tv")
            action.startsWith("tv_channel:") -> openMyLauncher("channel:${action.removePrefix("tv_channel:")}")
            action == "settings" -> openSettings(Settings.ACTION_SETTINGS)
            action == "wifi" -> openSettings(Settings.ACTION_WIFI_SETTINGS)
            action == "accessibility" -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            action.startsWith("app:") -> {
                val pkg = action.removePrefix("app:")
                val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                    ?: packageManager.getLaunchIntentForPackage(pkg)
                intent?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(this) }
            }
            action.startsWith("web:") -> openMyLauncher(action)
        }
    }

    private fun openMyLauncher(cmd: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (cmd.isNotEmpty()) putExtra("tv_cmd", cmd)
        }
        startActivity(intent)
        if (cmd.isNotEmpty()) onWebAction?.invoke(cmd)
    }

    private fun openSettings(action: String) {
        startActivity(Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    override fun onInterrupt() {}
}