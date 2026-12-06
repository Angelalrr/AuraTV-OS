package com.auratv.os

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.webkit.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var retryCount = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.setBackgroundColor(Color.parseColor("#090d16"))
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            allowUniversalAccessFromFileURLs = true
            cacheMode = WebSettings.LOAD_NO_CACHE
        }

        LauncherGuardService.onWebAction = { cmd -> dispatchWebCmd(cmd) }
        LauncherGuardService.onKeyLearned = { code, name ->
            runOnUiThread {
                webView.evaluateJavascript("window.onRemoteKeyLearned && window.onRemoteKeyLearned($code, '$name');", null)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url?.startsWith("http") == true) retryCount = 0
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true && request.url.toString().startsWith("http")) {
                    if (retryCount < 2) {
                        retryCount++
                        Handler(Looper.getMainLooper()).postDelayed({ loadFreshRemote() }, 3000)
                    } else {
                        showSetupScreen("No se pudo conectar. Revisa el Wi-Fi o tu link de AI Studio.")
                    }
                }
            }
        }

        webView.addJavascriptInterface(TVBridge(), "AndroidTV")
        loadFreshRemote()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tv_cmd")?.let { dispatchWebCmd(it) }
    }

    private fun dispatchWebCmd(cmd: String) {
        runOnUiThread {
            webView.evaluateJavascript("window.onNativeCommand && window.onNativeCommand('$cmd');", null)
        }
    }

    private fun getSavedUrl(): String {
        val saved = getSharedPreferences("tv_prefs", MODE_PRIVATE).getString("custom_repo_url", "") ?: ""
        if (saved.isNotBlank()) return saved
        return BuildConfig.DEFAULT_REMOTE_URL
    }

    private fun loadFreshRemote() {
        val base = getSavedUrl()
        if (base.isBlank()) {
            showSetupScreen("Ingresa el link de tu Web App creada en Google AI Studio:")
            return
        }
        webView.clearCache(true)
        val sep = if (base.contains("?")) "&" else "?"
        webView.loadUrl("${base}${sep}v=${System.currentTimeMillis()}")
    }

    private fun showSetupScreen(msg: String) {
        val cur = getSavedUrl()
        val html = """
            <html><body style="background:#090d16;color:#fff;font-family:sans-serif;display:flex;flex-direction:column;align-items:center;justify-content:center;height:100vh;text-align:center;margin:0;padding:30px;">
            <h1 style="font-size:36px;margin-bottom:10px;color:#fff;">AuraTV OS</h1>
            <p style="color:#cbd5e1;font-size:18px;max-width:600px;">$msg</p>
            <input id="u" value="$cur" placeholder="https://auratv-os.ai.studio" style="width:80%;max-width:540px;padding:16px;font-size:18px;border-radius:12px;border:2px solid #38bdf8;background:#1e293b;color:#fff;margin:20px 0;"/>
            <div>
              <button onclick="AndroidTV.setCustomRepoUrl(document.getElementById('u').value)" style="padding:16px 32px;font-size:20px;font-weight:bold;background:#0284c7;color:#fff;border:none;border-radius:12px;margin:8px;">Conectar TV</button>
              <button onclick="AndroidTV.actualizarDiseño()" style="padding:16px 26px;font-size:18px;background:#334155;color:#fff;border:none;border-radius:12px;margin:8px;">Reintentar</button>
            </div>
            </body></html>
        """.trimIndent()
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    private fun drawableToBase64(drawable: Drawable): String {
        return try {
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 85, stream)
            Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) { "" }
    }

    private fun isGuardEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.contains("$packageName/")
    }

    private fun openInstallPermSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        }
    }

    inner class TVBridge {
        @JavascriptInterface
        fun actualizarDiseño() { runOnUiThread { retryCount = 0; loadFreshRemote() } }

        @JavascriptInterface
        fun getAppVersionCode(): Int = BuildConfig.VERSION_CODE

        @JavascriptInterface
        fun getGithubRepo(): String = BuildConfig.GITHUB_REPO

        @JavascriptInterface
        fun canInstallPackages(): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) packageManager.canRequestPackageInstalls() else true
        }

        @JavascriptInterface
        fun openInstallPermissionSettings() { openInstallPermSettings() }

        @JavascriptInterface
        fun downloadAndInstallApk(apkUrl: String) {
            Thread {
                try {
                    runOnUiThread {
                        webView.evaluateJavascript("window.onApkDownloadProgress && window.onApkDownloadProgress(5, 'Conectando...');", null)
                    }
                    var currentUrl = apkUrl
                    var conn: HttpURLConnection
                    var redirects = 0
                    while (true) {
                        conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                            instanceFollowRedirects = false
                            connectTimeout = 15000
                            readTimeout = 30000
                            setRequestProperty("User-Agent", "AuraTV-Updater")
                        }
                        val code = conn.responseCode
                        if (code in listOf(301, 302, 303, 307, 308) && redirects < 5) {
                            val loc = conn.getHeaderField("Location") ?: break
                            conn.disconnect()
                            currentUrl = URL(URL(currentUrl), loc).toString()
                            redirects++
                        } else break
                    }

                    val total = conn.contentLength
                    val apkFile = File(cacheDir, "update.apk")
                    conn.inputStream.use { input ->
                        FileOutputStream(apkFile).use { output ->
                            val buf = ByteArray(8192)
                            var downloaded = 0L
                            var lastPct = -1
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val pct = ((downloaded * 100) / total).toInt()
                                    if (pct != lastPct && (pct % 5 == 0 || pct == 100)) {
                                        lastPct = pct
                                        runOnUiThread {
                                            webView.evaluateJavascript("window.onApkDownloadProgress && window.onApkDownloadProgress($pct, 'Descargando APK...');", null)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    runOnUiThread {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                            webView.evaluateJavascript("window.onApkDownloadProgress && window.onApkDownloadProgress(100, 'NEED_PERMISSION');", null)
                            openInstallPermSettings()
                        } else {
                            webView.evaluateJavascript("window.onApkDownloadProgress && window.onApkDownloadProgress(100, 'INSTALLING');", null)
                            val uri = FileProvider.getUriForFile(this@MainActivity, "${packageName}.fileprovider", apkFile)
                            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(installIntent)
                        }
                    }
                } catch (e: Exception) {
                    val err = (e.message ?: "Error").replace("'", "")
                    runOnUiThread {
                        webView.evaluateJavascript("window.onApkDownloadProgress && window.onApkDownloadProgress(-1, 'ERROR: $err');", null)
                    }
                }
            }.start()
        }

        @JavascriptInterface
        fun setCustomRepoUrl(url: String) {
            var clean = url.trim()
            if (clean.isNotEmpty() && !clean.startsWith("http")) clean = "https://$clean"
            if (clean.isNotEmpty() && !clean.contains("mode=tv")) {
                clean += if (clean.contains("?")) "&mode=tv" else "?mode=tv"
            }
            getSharedPreferences("tv_prefs", MODE_PRIVATE).edit().putString("custom_repo_url", clean).apply()
            runOnUiThread { retryCount = 0; loadFreshRemote() }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val pm = packageManager
            val leanback = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) }, 0
            )
            val normal = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }, 0
            )
            val combined = ArrayList<ResolveInfo>(leanback.size + normal.size)
            combined.addAll(leanback)
            combined.addAll(normal)

            val list = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            for (info in combined) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName || !seen.add(pkg)) continue
                list.add(JSONObject().apply {
                    put("name", info.loadLabel(pm).toString().trim())
                    put("pkg", pkg)
                    put("icon", drawableToBase64(info.loadIcon(pm)))
                })
            }
            list.sortBy { it.optString("name").lowercase() }

            val arr = JSONArray()
            for (item in list) arr.put(item)
            return arr.toString()
        }

        @JavascriptInterface
        fun launchApp(pkg: String) {
            runOnUiThread {
                try {
                    val launch = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                        ?: packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                    }
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun setLauncherLock(enabled: Boolean, blockedPkgsCsv: String) {
            val ed = getSharedPreferences("tv_prefs", MODE_PRIVATE).edit().putBoolean("launcher_lock", enabled)
            if (blockedPkgsCsv.isNotBlank()) ed.putString("blocked_launchers", blockedPkgsCsv)
            ed.apply()
        }

        @JavascriptInterface
        fun exitToStockLauncher(permanently: Boolean) {
            val prefs = getSharedPreferences("tv_prefs", MODE_PRIVATE)
            if (permanently) prefs.edit().putBoolean("launcher_lock", false).apply()
            else prefs.edit().putLong("allow_exit_until", System.currentTimeMillis() + 60000L).apply()

            val candidates = (prefs.getString("blocked_launchers", "com.google.android.apps.tv.launcherx,com.google.android.tvlauncher,com.mitv.tvhome,com.amazon.tv.launcher") ?: "").split(",")
            for (pkg in candidates) {
                val clean = pkg.trim()
                if (clean.isEmpty()) continue
                val i = packageManager.getLeanbackLaunchIntentForPackage(clean) ?: packageManager.getLaunchIntentForPackage(clean)
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); return }
            }
            openSystemSettings("apps")
        }

        @JavascriptInterface
        fun openSystemSettings(section: String) {
            val action = when (section) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            startActivity(Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }

        @JavascriptInterface
        fun getDeviceInfo(): String {
            val prefs = getSharedPreferences("tv_prefs", MODE_PRIVATE)
            return JSONObject().apply {
                put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                put("androidVersion", Build.VERSION.RELEASE)
                put("guardEnabled", isGuardEnabled())
                put("locked", prefs.getBoolean("launcher_lock", false))
            }.toString()
        }

        @JavascriptInterface
        fun setButtonRules(rulesJson: String) {
            getSharedPreferences("tv_prefs", MODE_PRIVATE).edit().putString("button_rules", rulesJson).apply()
            LauncherGuardService.instance?.reloadRules()
        }

        @JavascriptInterface
        fun getButtonRules(): String = getSharedPreferences("tv_prefs", MODE_PRIVATE).getString("button_rules", "{}") ?: "{}"

        @JavascriptInterface
        fun setLearnKeyMode(enabled: Boolean) { LauncherGuardService.learnMode = enabled }

        @JavascriptInterface
        fun fetchText(urlStr: String, callbackName: String) {
            Thread {
                try {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 10000; readTimeout = 15000
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                    }
                    val b64 = Base64.encodeToString(conn.inputStream.use { it.readBytes() }, Base64.NO_WRAP)
                    runOnUiThread { webView.evaluateJavascript("window['$callbackName']('$b64', null);", null) }
                } catch (e: Exception) {
                    val err = (e.message ?: "Error").replace("'", "")
                    runOnUiThread { webView.evaluateJavascript("window['$callbackName'](null, '$err');", null) }
                }
            }.start()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            webView.evaluateJavascript("window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', keyCode: 27}));", null)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}