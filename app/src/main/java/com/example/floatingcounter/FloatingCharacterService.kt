package com.example.floatingcounter

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import kotlin.math.abs
import kotlin.random.Random

/**
 * 다른 앱 위에 순수 캐릭터 이미지만 띄우는 포그라운드 서비스.
 * - 탭: 살짝 눌렸다 튕기며 숫자 +1 저장 (화면에는 숫자 미표시)
 * - 좌우 문지르기(쓰다듬기): 제자리에서 신나게 좌우로 흔들림
 * - 한 방향 드래그: 원하는 위치로 이동 & 위치 저장
 * - 가만히 두기: 가끔 혼자 폴짝 점프
 * - 끄기: 메인 앱의 [캐릭터 끄기] 또는 상단 알림의 [끄기]
 */
class FloatingCharacterService : Service() {

    companion object {
        const val ACTION_START = "com.example.floatingcounter.action.START"
        const val ACTION_STOP = "com.example.floatingcounter.action.STOP"

        private const val CHANNEL_ID = "floating_character_channel"
        private const val NOTIFICATION_ID = 1001

        private const val IDLE_JUMP_MIN_DELAY_MS = 3500L
        private const val IDLE_JUMP_MAX_DELAY_MS = 6500L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private val handler = Handler(Looper.getMainLooper())
    private var activeAnimator: AnimatorSet? = null

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var ivCharacter: ImageView? = null

    private val pressInterpolator = DecelerateInterpolator()
    private val bounceInterpolator = OvershootInterpolator(2.6f)

    private var isUserInteracting = false

    private val idleJumpRunnable = object : Runnable {
        override fun run() {
            val iv = ivCharacter
            if (iv != null && !isUserInteracting && iv.isAttachedToWindow) {
                playIdleJump(iv)
            }
            scheduleNextIdleJump()
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT -> {
                updateNotification(CounterPrefs.getCount(this))
            }
            CounterPrefs.KEY_SIZE_DP -> {
                applyCharacterSize(CounterPrefs.getSizeDp(this))
            }
            CounterPrefs.KEY_IMAGE_VERSION -> {
                ivCharacter?.let { CharacterImageHelper.loadInto(this, it) }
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
        cancelIdleJump()
        cancelAnimations()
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
        val characterView = view.findViewById<ImageView>(R.id.ivCharacter)
        ivCharacter = characterView

        // 기본 캐릭터 또는 사용자가 앱 안에서 고른 커스텀 이미지 불러오기
        CharacterImageHelper.loadInto(this, characterView)
        applyCharacterSize(CounterPrefs.getSizeDp(this))

        val displayMetrics = resources.displayMetrics
        val defaultX = (displayMetrics.widthPixels - dpToPx(130)).coerceAtLeast(0)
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

        attachInteractionListener(view, characterView, params)

        overlayView = view
        layoutParams = params
        windowManager.addView(view, params)
        view.post {
            clampAndUpdatePosition()
            scheduleNextIdleJump()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachInteractionListener(
        rootView: View,
        characterView: ImageView,
        params: WindowManager.LayoutParams
    ) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val petStrokeThreshold = dpToPx(8).toFloat()
        val petMaxVerticalDrift = dpToPx(44).toFloat()
        val petMaxShiftPx = dpToPx(6).toFloat()

        characterView.setOnTouchListener(object : View.OnTouchListener {
            private var startRawX = 0f
            private var startRawY = 0f
            private var lastRawX = 0f
            private var startParamX = 0
            private var startParamY = 0
            private var isDragging = false
            private var isPetting = false

            // 좌우 방향 전환 감지용 (쓰다듬기 판별)
            private var lastDirection = 0 // -1: 왼쪽, 1: 오른쪽
            private var distanceInDirection = 0f
            private var directionReversals = 0
            private var petCenterRawX = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isUserInteracting = true
                        cancelIdleJump()
                        cancelAnimations()

                        startRawX = event.rawX
                        startRawY = event.rawY
                        lastRawX = event.rawX
                        petCenterRawX = event.rawX
                        startParamX = params.x
                        startParamY = params.y

                        isDragging = false
                        isPetting = false
                        lastDirection = 0
                        distanceInDirection = 0f
                        directionReversals = 0

                        animatePressDown(v)
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val totalDx = event.rawX - startRawX
                        val totalDy = event.rawY - startRawY
                        val stepDx = event.rawX - lastRawX
                        lastRawX = event.rawX

                        // 좌우 왕복 문지르기 감지 -> 쓰다듬기 모드 진입
                        if (!isPetting && abs(totalDy) < petMaxVerticalDrift && abs(stepDx) > 1.5f) {
                            val dir = if (stepDx > 0f) 1 else -1
                            if (lastDirection == 0) {
                                lastDirection = dir
                                distanceInDirection = abs(stepDx)
                            } else if (dir == lastDirection) {
                                distanceInDirection += abs(stepDx)
                            } else {
                                if (distanceInDirection >= petStrokeThreshold) {
                                    directionReversals++
                                    if (directionReversals >= 1) {
                                        isPetting = true
                                        isDragging = false
                                        petCenterRawX = (startRawX + event.rawX) / 2f
                                        // 살짝 이동했던 위치가 있으면 원래 자리로 부드럽게 고정
                                        params.x = clampX(startParamX)
                                        params.y = clampY(startParamY)
                                        safeUpdateViewLayout(rootView, params)
                                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                                lastDirection = dir
                                distanceInDirection = abs(stepDx)
                            }
                        }

                        if (isPetting) {
                            // 방향 전환 시 부드러운 햅틱 반응 & 중심점 부드럽게 보정
                            if (abs(stepDx) > 1.5f) {
                                val dir = if (stepDx > 0f) 1 else -1
                                if (dir != lastDirection) {
                                    if (distanceInDirection >= petStrokeThreshold) {
                                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    lastDirection = dir
                                    distanceInDirection = abs(stepDx)
                                } else {
                                    distanceInDirection += abs(stepDx)
                                }
                            }

                            val radiusPx = dpToPx(22).toFloat()
                            val relativeDx = event.rawX - petCenterRawX
                            if (abs(relativeDx) > radiusPx) {
                                petCenterRawX = event.rawX - radiusPx * (if (relativeDx > 0f) 1f else -1f)
                            }
                            // 손가락 좌우 움직임에 맞춰 귀엽게 좌우 기울기 + 살짝 눌림
                            val clampedTilt = ((event.rawX - petCenterRawX) / radiusPx).coerceIn(-1f, 1f)
                            val targetRotation = clampedTilt * 16f
                            val targetShiftX = clampedTilt * petMaxShiftPx

                            v.animate().cancel()
                            setBottomPivot(v)
                            v.rotation = targetRotation
                            v.translationX = targetShiftX
                            v.translationY = dpToPx(2).toFloat()
                            v.scaleX = 1.05f
                            v.scaleY = 0.94f
                            return true
                        }

                        if (!isDragging && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            params.x = clampX(startParamX + totalDx.toInt())
                            params.y = clampY(startParamY + totalDy.toInt())
                            safeUpdateViewLayout(rootView, params)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        isUserInteracting = false
                        when {
                            isPetting -> {
                                playPetFinishWobble(v)
                            }
                            isDragging -> {
                                animateRelease(v, bounce = false)
                                CounterPrefs.savePosition(
                                    this@FloatingCharacterService,
                                    params.x,
                                    params.y
                                )
                            }
                            else -> {
                                // 탭: 살짝 눌렸다가 통통 튀며 숫자 +1 조용히 저장
                                animateRelease(v, bounce = true)
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                val newCount = CounterPrefs.incrementCount(this@FloatingCharacterService)
                                updateNotification(newCount)
                            }
                        }
                        isDragging = false
                        isPetting = false
                        scheduleNextIdleJump()
                        return true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        isUserInteracting = false
                        animateRelease(v, bounce = false)
                        isDragging = false
                        isPetting = false
                        scheduleNextIdleJump()
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun setBottomPivot(view: View) {
        if (view.width > 0 && view.height > 0) {
            view.pivotX = view.width / 2f
            view.pivotY = view.height * 0.92f
        }
    }

    private fun animatePressDown(view: View) {
        view.animate().cancel()
        setBottomPivot(view)
        view.animate()
            .scaleX(1.07f)
            .scaleY(0.84f)
            .translationY(dpToPx(4).toFloat())
            .setDuration(75L)
            .setInterpolator(pressInterpolator)
            .start()
    }

    private fun animateRelease(view: View, bounce: Boolean) {
        view.animate().cancel()
        setBottomPivot(view)
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .rotation(0f)
            .translationX(0f)
            .translationY(0f)
            .setDuration(if (bounce) 240L else 140L)
            .setInterpolator(if (bounce) bounceInterpolator else DecelerateInterpolator())
            .start()
    }

    /**
     * 쓰다듬고 손을 떼었을 때 신나서 좌우로 살랑살랑 흔들리는 마무리 애니메이션
     */
    private fun playPetFinishWobble(view: View) {
        cancelAnimations()
        setBottomPivot(view)

        val wobble = ObjectAnimator.ofFloat(
            view,
            View.ROTATION,
            view.rotation,
            -12f,
            10f,
            -6f,
            3f,
            0f
        ).apply {
            duration = 520L
            interpolator = DecelerateInterpolator()
        }
        val settleScaleX = ObjectAnimator.ofFloat(view, View.SCALE_X, view.scaleX, 1f).apply {
            duration = 280L
        }
        val settleScaleY = ObjectAnimator.ofFloat(view, View.SCALE_Y, view.scaleY, 1f).apply {
            duration = 280L
        }
        val settleX = ObjectAnimator.ofFloat(view, View.TRANSLATION_X, view.translationX, 0f).apply {
            duration = 280L
        }
        val settleY = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, view.translationY, 0f).apply {
            duration = 280L
        }

        activeAnimator = AnimatorSet().apply {
            playTogether(wobble, settleScaleX, settleScaleY, settleX, settleY)
            start()
        }
    }

    /**
     * 가만히 있을 때 혼자 웅크렸다가 폴짝 뛰어오르는 점프 애니메이션
     */
    private fun playIdleJump(view: View) {
        cancelAnimations()
        setBottomPivot(view)

        val crouchY = dpToPx(3).toFloat()
        val jumpHeight = -dpToPx(20).toFloat()

        // 1단계: 살짝 웅크리기
        val crouch = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, 1.08f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, 0.87f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, crouchY)
            )
            duration = 110L
            interpolator = DecelerateInterpolator()
        }

        // 2단계: 폴짝 점프 상승
        val rise = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1.08f, 0.93f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.87f, 1.09f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, crouchY, jumpHeight)
            )
            duration = 200L
            interpolator = DecelerateInterpolator()
        }

        // 3단계: 착지
        val fall = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.93f, 1.07f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1.09f, 0.90f),
                ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, jumpHeight, 0f)
            )
            duration = 190L
            interpolator = AccelerateInterpolator()
        }

        // 4단계: 말랑하게 제자리 복귀
        val recover = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1.07f, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.90f, 1f)
            )
            duration = 180L
            interpolator = OvershootInterpolator(2.0f)
        }

        activeAnimator = AnimatorSet().apply {
            playSequentially(crouch, rise, fall, recover)
            start()
        }
    }

    private fun scheduleNextIdleJump() {
        cancelIdleJump()
        val delay = Random.nextLong(IDLE_JUMP_MIN_DELAY_MS, IDLE_JUMP_MAX_DELAY_MS)
        handler.postDelayed(idleJumpRunnable, delay)
    }

    private fun cancelIdleJump() {
        handler.removeCallbacks(idleJumpRunnable)
    }

    private fun cancelAnimations() {
        activeAnimator?.cancel()
        activeAnimator = null
        ivCharacter?.animate()?.cancel()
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
        val viewWidth = overlayView?.width ?: dpToPx(124)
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
            ivCharacter = null
        }
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
}
