package com.example.floatingcounter

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

/**
 * 다른 앱 위에 드래그 가능한 캐릭터와 숫자 배지를 띄우는 포그라운드 서비스
 */
class FloatingCharacterService : Service() {

    companion object {
        const val ACTION_START = "com.example.floatingcounter.action.START"
        const val ACTION_STOP = "com.example.floatingcounter.action.STOP"

        private const val CHANNEL_ID = "floating_character_channel"
        private const val NOTIFICATION_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var characterContainer: LinearLayout? = null
    private var ivCharacter: ImageView? = null
    private var tvCountBadge: TextView? = null
    private var tvPlusOne: TextView? = null

    private val pressInterpolator = DecelerateInterpolator()
    private val bounceInterpolator = OvershootInterpolator(2.6f)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT -> {
                val count = CounterPrefs.getCount(this)
                tvCountBadge?.text = count.toString()
                updateNotification(count)
            }
            CounterPrefs.KEY_SIZE_DP -> {
                applyCharacterSize(CounterPrefs.getSizeDp(this))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        CounterPrefs.registerListener(this, prefListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            CounterPrefs.setRunning(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundWithNotification(CounterPrefs.getCount(this))
        showOverlayIfNeeded()
        CounterPrefs.setRunning(this, true)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayView?.post { clampAndUpdatePosition() }
    }

    override fun onDestroy() {
        CounterPrefs.unregisterListener(this, prefListener)
        removeOverlay()
        CounterPrefs.setRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithNotification(count: Int) {
        val notification = buildNotification(count)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(count: Int): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingCharacterService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text, count))
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_close_small,
                getString(R.string.notif_action_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun updateNotification(count: Int) {
        if (!CounterPrefs.isRunning(this)) return
        notificationManager.notify(NOTIFICATION_ID, buildNotification(count))
    }

    @SuppressLint("InflateParams")
    private fun showOverlayIfNeeded() {
        if (overlayView != null) return

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_character, null)
        characterContainer = view.findViewById(R.id.characterContainer)
        ivCharacter = view.findViewById(R.id.ivCharacter)
        tvCountBadge = view.findViewById(R.id.tvCountBadge)
        tvPlusOne = view.findViewById(R.id.tvPlusOne)
        val btnClose = view.findViewById<ImageButton>(R.id.btnCloseOverlay)

        tvCountBadge?.text = CounterPrefs.getCount(this).toString()
        applyCharacterSize(CounterPrefs.getSizeDp(this))

        val displayMetrics = resources.displayMetrics
        val defaultX = (displayMetrics.widthPixels - dpToPx(120)).coerceAtLeast(0)
        val defaultY = (displayMetrics.heightPixels * 0.35f).toInt()

        val initialX = if (CounterPrefs.hasSavedPosition(this)) {
            CounterPrefs.getPosX(this)
        } else {
            defaultX
        }
        val initialY = if (CounterPrefs.hasSavedPosition(this)) {
            CounterPrefs.getPosY(this)
        } else {
            defaultY
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        // X 버튼으로 바로 끄기
        btnClose.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            stopSelf()
        }

        attachDragAndTapListener(view, params)

        overlayView = view
        layoutParams = params
        windowManager.addView(view, params)
        view.post { clampAndUpdatePosition() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapListener(view: View, params: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val target = characterContainer ?: return

        target.setOnTouchListener(object : View.OnTouchListener {
            private var startRawX = 0f
            private var startRawY = 0f
            private var startParamX = 0
            private var startParamY = 0
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = event.rawX
                        startRawY = event.rawY
                        startParamX = params.x
                        startParamY = params.y
                        isDragging = false
                        animatePressDown(v)
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - startRawX
                        val dy = event.rawY - startRawY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            params.x = clampX(startParamX + dx.toInt())
                            params.y = clampY(startParamY + dy.toInt())
                            safeUpdateViewLayout(view, params)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (isDragging) {
                            animateRelease(v, bounce = false)
                            CounterPrefs.savePosition(this@FloatingCharacterService, params.x, params.y)
                        } else {
                            // 탭: 살짝 눌렸다가 튕기며 숫자 +1 저장
                            animateRelease(v, bounce = true)
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val newCount = CounterPrefs.incrementCount(this@FloatingCharacterService)
                            tvCountBadge?.text = newCount.toString()
                            updateNotification(newCount)
                            playPlusOnePop()
                        }
                        isDragging = false
                        return true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        animateRelease(v, bounce = false)
                        isDragging = false
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun animatePressDown(view: View) {
        view.animate().cancel()
        view.pivotX = view.width / 2f
        view.pivotY = view.height * 0.85f
        view.animate()
            .scaleX(1.06f)
            .scaleY(0.84f)
            .translationY(dpToPx(4).toFloat())
            .setDuration(75L)
            .setInterpolator(pressInterpolator)
            .start()
    }

    private fun animateRelease(view: View, bounce: Boolean) {
        view.animate().cancel()
        view.pivotX = view.width / 2f
        view.pivotY = view.height * 0.85f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(if (bounce) 240L else 140L)
            .setInterpolator(if (bounce) bounceInterpolator else DecelerateInterpolator())
            .start()
    }

    private fun playPlusOnePop() {
        val plusOne = tvPlusOne ?: return
        plusOne.animate().cancel()
        plusOne.visibility = View.VISIBLE
        plusOne.alpha = 1f
        plusOne.translationY = dpToPx(8).toFloat()
        plusOne.scaleX = 0.8f
        plusOne.scaleY = 0.8f

        plusOne.animate()
            .translationY(-dpToPx(24).toFloat())
            .scaleX(1.1f)
            .scaleY(1.1f)
            .alpha(0f)
            .setDuration(460L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                plusOne.visibility = View.INVISIBLE
            }
            .start()
    }

    private fun applyCharacterSize(sizeDp: Int) {
        val iv = ivCharacter ?: return
        val px = dpToPx(sizeDp)
        val lp = iv.layoutParams
        lp.width = px
        lp.height = px
        iv.layoutParams = lp
        overlayView?.post { clampAndUpdatePosition() }
    }

    private fun clampAndUpdatePosition() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        params.x = clampX(params.x)
        params.y = clampY(params.y)
        safeUpdateViewLayout(view, params)
    }

    private fun clampX(x: Int): Int {
        val viewWidth = overlayView?.width ?: dpToPx(110)
        val maxX = (resources.displayMetrics.widthPixels - viewWidth).coerceAtLeast(0)
        return x.coerceIn(0, maxX)
    }

    private fun clampY(y: Int): Int {
        val viewHeight = overlayView?.height ?: dpToPx(130)
        val maxY = (resources.displayMetrics.heightPixels - viewHeight).coerceAtLeast(0)
        return y.coerceIn(0, maxY)
    }

    private fun safeUpdateViewLayout(view: View, params: WindowManager.LayoutParams) {
        if (view.isAttachedToWindow) {
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: IllegalArgumentException) {
                // 뷰가 막 제거된 경우 무시
            }
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        try {
            windowManager.removeView(view)
        } catch (_: IllegalArgumentException) {
            // 이미 제거된 경우 무시
        } finally {
            overlayView = null
            layoutParams = null
            characterContainer = null
            ivCharacter = null
            tvCountBadge = null
            tvPlusOne = null
        }
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
}
