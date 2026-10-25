package com.noveralabs.arbaeenpaid

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {

    companion object {
        private const val ALARM_CHANNEL_ID = "arbaeen_alarm_channel"
        private const val NOTIFICATION_CHANNEL_ID = "arbaeen_notification_channel"
    }

    private var webView: WebView? = null
    private var activePopupWebView: WebView? = null
    private var ringtonePlayer: Ringtone? = null

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                Color.TRANSPARENT,
                Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                Color.TRANSPARENT,
                Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)

        setupUncaughtExceptionHandler()
        configureLockScreenAndWake()
        createNotificationChannels()
        requestNotificationPermission()

        val rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val mainContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val wvContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.0f
            )
        }

        val wv = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        webView = wv

        wvContainer.addView(wv)
        mainContainer.addView(wvContainer)

        rootLayout.addView(mainContainer)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = userAgentString
                .replace("; wv", "")
                .replace("Version/4.0 ", "")
        }

        wv.addJavascriptInterface(WebAppInterface(), "Android")

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                injectNotificationPolyfill(view)
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()

                if (webView === view) {
                    webView = null
                }

                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    request.grant(request.resources)
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val popupWebView = WebView(this@MainActivity).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        allowFileAccess = true
                        javaScriptCanOpenWindowsAutomatically = true
                        setSupportMultipleWindows(true)
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        userAgentString = settings.userAgentString
                            .replace("; wv", "")
                            .replace("Version/4.0 ", "")
                    }

                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            CookieManager.getInstance().flush()
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onCloseWindow(window: WebView?) {
                            (window?.parent as? ViewGroup)?.removeView(window)
                            window?.destroy()
                            if (activePopupWebView === window) {
                                activePopupWebView = null
                            }
                        }
                    }
                }

                activePopupWebView = popupWebView
                rootLayout.addView(popupWebView)

                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = popupWebView
                resultMsg?.sendToTarget()

                return true
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
            )

            view.setPadding(
                safeInsets.left,
                safeInsets.top,
                safeInsets.right,
                safeInsets.bottom
            )

            insets
        }

        setContentView(rootLayout)

        ViewCompat.requestApplyInsets(rootLayout)

        wv.loadUrl("https://arbaeen-al-nofoos.ai.studio/")

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val popup = activePopupWebView
                    if (popup != null) {
                        if (popup.canGoBack()) {
                            popup.goBack()
                        } else {
                            (popup.parent as? ViewGroup)?.removeView(popup)
                            popup.destroy()
                            activePopupWebView = null
                        }
                    } else {
                        val currentWebView = webView

                        if (currentWebView?.canGoBack() == true) {
                            currentWebView.goBack()
                        } else {
                            finish()
                        }
                    }
                }
            }
        )
    }

    private fun configureLockScreenAndWake() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java)

            val alarmAudioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

            val alarmChannel = NotificationChannel(
                ALARM_CHANNEL_ID,
                "Alarms & Timers",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Channel for high priority alarms and prayer times"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 500)
                setSound(alarmSound, alarmAudioAttributes)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }

            val notificationChannel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "General Notifications",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Channel for general notifications and reminders"
                enableVibration(true)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }

            notificationManager.createNotificationChannel(alarmChannel)
            notificationManager.createNotificationChannel(notificationChannel)
        }
    }

    private fun injectNotificationPolyfill(view: WebView?) {
        val js = """
            (function() {
                if (window.__alarm_polyfilled__) return;
                window.__alarm_polyfilled__ = true;

                function CustomNotification(title, options) {
                    var body = (options && options.body) ? options.body : "";
                    var isAlarm = (options && options.tag === 'alarm') || 
                                  (title && (title.toLowerCase().indexOf('alarm') !== -1 ||
                                             title.indexOf('تنبيه') !== -1 ||
                                             title.indexOf('أذان') !== -1 ||
                                             title.indexOf('منبه') !== -1 ||
                                             title.indexOf('صلاة') !== -1));
                    if (window.Android) {
                        if (isAlarm) {
                            window.Android.playAlarm(title || "تنبيه", body);
                        } else {
                            window.Android.showNotification(title || "إشعار", body);
                        }
                    }
                }
                CustomNotification.permission = "granted";
                CustomNotification.requestPermission = function(cb) {
                    if (cb) cb("granted");
                    return Promise.resolve("granted");
                };
                window.Notification = CustomNotification;

                var origAudioPlay = HTMLAudioElement.prototype.play;
                HTMLAudioElement.prototype.play = function() {
                    if (window.Android && window.Android.onAudioPlay) {
                        window.Android.onAudioPlay(this.src || "");
                    }
                    return origAudioPlay.apply(this, arguments);
                };
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    fun showNativeNotification(title: String, message: String, isAlarm: Boolean) {
        val notificationManager = getSystemService(NotificationManager::class.java)

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(
            if (isAlarm) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION
        ) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

        val channelId = if (isAlarm) ALARM_CHANNEL_ID else NOTIFICATION_CHANNEL_ID

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (title.isNotBlank()) title else getString(R.string.app_name))
            .setContentText(message)
            .setPriority(if (isAlarm) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (isAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 500, 250, 500, 250, 500))
            .setFullScreenIntent(pendingIntent, isAlarm)
            .setContentIntent(pendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        notificationManager.notify(System.currentTimeMillis().toInt(), builder.build())

        if (isAlarm) {
            playAlarmSound(soundUri)
        }
    }

    private fun playAlarmSound(soundUri: Uri?) {
        try {
            stopAlarmSound()
            val uri = soundUri ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ringtonePlayer = RingtoneManager.getRingtone(applicationContext, uri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    isLooping = true
                }
                play()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun stopAlarmSound() {
        try {
            ringtonePlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
            }
            ringtonePlayer = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Suppress("unused")
    private inner class WebAppInterface {
        @JavascriptInterface
        fun showNotification(title: String?, body: String?) {
            runOnUiThread {
                showNativeNotification(title ?: "", body ?: "", isAlarm = false)
            }
        }

        @JavascriptInterface
        fun playAlarm(title: String?, body: String?) {
            runOnUiThread {
                showNativeNotification(title ?: "", body ?: "", isAlarm = true)
            }
        }

        @JavascriptInterface
        fun stopAlarm() {
            runOnUiThread {
                stopAlarmSound()
            }
        }

        @JavascriptInterface
        fun onAudioPlay(src: String?) {
            // Unused hook for optional audio handling
        }
    }

    private fun setupUncaughtExceptionHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                defaultHandler?.uncaughtException(thread, throwable)
            } catch (_: Throwable) {
                exitProcess(1)
            }
        }
    }

    override fun onDestroy() {
        stopAlarmSound()

        activePopupWebView?.let { popup ->
            (popup.parent as? ViewGroup)?.removeView(popup)
            popup.stopLoading()
            popup.removeAllViews()
            popup.destroy()
        }
        activePopupWebView = null

        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.removeAllViews()
            wv.destroy()
        }

        webView = null
        super.onDestroy()
    }
}
