package fr.combatfit.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import android.app.Activity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequestCode = 4107

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannels()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }
        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                }
                return try {
                    startActivityForResult(Intent.createChooser(intent, "Choisir une sauvegarde Combat Forge"), fileChooserRequestCode)
                    true
                } catch (e: Exception) {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = null
                    false
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith("file:///android_asset/")) return false
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
                return true
            }
            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript("if(typeof syncNativeTimer==='function')syncNativeTimer();", null)
            }
        }
        webView.addJavascriptInterface(TimerBridge(this), "CombatFitNative")
        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.postDelayed({
            webView.evaluateJavascript("if(typeof syncNativeTimer==='function')syncNativeTimer();", null)
        }, 250)
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == fileChooserRequestCode) {
            val callback = fileChooserCallback
            fileChooserCallback = null
            callback?.onReceiveValue(
                if (resultCode == RESULT_OK) WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                else null
            )
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(RestTimerService.CHANNEL_RUNNING, "Minuteur en cours", NotificationManager.IMPORTANCE_LOW).apply { description = "Compte à rebours de repos CombatFit" })
            manager.createNotificationChannel(NotificationChannel(RestTimerService.CHANNEL_DONE, "Fin du repos", NotificationManager.IMPORTANCE_HIGH).apply { description = "Alerte lorsque le temps de repos est terminé" })
        }
    }
}

class TimerBridge(private val context: Context) {
    @JavascriptInterface fun startTimer(seconds: Int) {
        val intent = Intent(context, RestTimerService::class.java).apply {
            action = RestTimerService.ACTION_START
            putExtra(RestTimerService.EXTRA_SECONDS, seconds.coerceIn(1, 7200))
        }
        ContextCompat.startForegroundService(context, intent)
    }
    @JavascriptInterface fun stopTimer() {
        context.startService(Intent(context, RestTimerService::class.java).setAction(RestTimerService.ACTION_STOP))
    }
    @JavascriptInterface fun isTimerRunning(): Boolean = context.getSharedPreferences(RestTimerService.PREFS, Context.MODE_PRIVATE).getBoolean("running", false)
    @JavascriptInterface fun getEndAt(): Long = context.getSharedPreferences(RestTimerService.PREFS, Context.MODE_PRIVATE).getLong("endAt", 0L)
    @JavascriptInterface fun getRemainingSeconds(): Int = context.getSharedPreferences(RestTimerService.PREFS, Context.MODE_PRIVATE).getInt("remaining", 0)
    @JavascriptInterface fun saveJson(json: String): String {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "combatfit-sauvegarde.json")
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return "Création du fichier refusée"
            resolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                ?: return "Écriture du fichier impossible"
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "OK"
        } catch (e: Exception) {
            e.message ?: "Erreur inconnue"
        }
    }
}
