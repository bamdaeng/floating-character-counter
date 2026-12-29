package com.example.floatingcounter

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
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
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * 다른 앱 위에 순수 캐릭터 이미지만 띄우는 포그라운드 서비스.
 * - 탭: 살짝 눌렸다 튕기며 숫자 +1 저장 (화면에는 숫자 미표시)
 * - 좌우 문지르기(쓰다듬기): 설정한 흔들림 강도만큼 제자리에서 좌우로 흔들림
 * - 한 방향 드래그: 원하는 위치로 이동 & 위치 저장
 * - 가만히 두기: 설정한 주기와 높이로 윈도우가 폴짝 점프 (상단 데드존 없음)
 * - 말풍선: 입력한 대사를 1분에 2번 랜덤한 타이밍에 비터치 오버레이 말풍선으로 표시
 */
class FloatingCharacterService : Service() {

    companion object {
        const val ACTION_START = "com.example.floatingcounter.action.START"
        const val ACTION_STOP = "com.example.floatingcounter.action.STOP"
        const val ACTION_TEST_SPEECH = "com.example.floatingcounter.action.TEST_SPEECH"

        private const val CHANNEL_ID = "floating_character_channel"
        private const val NOTIFICATION_ID = 1001

        private const val SPEECH_WINDOW_MS = 60_000L
        private const val SPEECH_MIN_GAP_MS = 8_000L
        private const val SPEECH_DISPLAY_MS = 3_800L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private val handler = Handler(Looper.getMainLooper())
    private var activeAnimator: AnimatorSet? = null
    private var jumpWindowAnimator: ValueAnimator? = null

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var ivCharacter: ImageView? = null

    // 말풍선은 터치 방해가 없는 별도 오버레이 윈도우로 띄워 캐릭터 위치가 흔들리지 않게 유지
    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var tvSpeechBubble: TextView? = null
    private var ivBubbleTail: ImageView? = null
    private var isBubbleShowing = false
    private var lastSpeechText: String? = null

    private val pressInterpolator = DecelerateInterpolator()
    private val bounceInterpolator = OvershootInterpolator(2.6f)

    private var isUserInteracting = false
    private var isJumping = false
    private var restY = 0

    private val idleJumpRunnable = Runnable {
        val iv = ivCharacter
        if (iv != null && !isUserInteracting && iv.isAttachedToWindow) {
            playIdleJump(iv)
        } else {
            scheduleNextIdleJump()
        }
    }

    private val showSpeechRunnable = Runnable {
        if (CounterPrefs.isSpeechEnabled(this)) {
            showRandomSpeechBubble()
        }
    }

    private val nextMinuteSpeechRunnable = Runnable {
        scheduleMinuteSpeechCycle()
    }

    private val hideSpeechRunnable = Runnable {
        hideSpeechBubble()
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
            CounterPrefs.KEY_JUMP_INTERVAL_SEC -> {
                if (!isUserInteracting && !isJumping) {
                    scheduleNextIdleJump()
                }
            }
            CounterPrefs.KEY_SPEECH_ENABLED, CounterPrefs.KEY_SPEECH_LINES -> {
                if (!CounterPrefs.isSpeechEnabled(this) ||
                    CounterPrefs.getSpeechLineList(this).isEmpty()
                ) {
                    cancelSpeechCycle()
                    hideSpeechBubble()
                } else {
                    scheduleMinuteSpeechCycle()
                }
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
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TEST_SPEECH -> {
                if (overlayView != null) {
                    showRandomSpeechBubble()
                }
                return START_STICKY
            }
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
        overlayView?.post {
            clampAndUpdatePosition()
            if (isBubbleShowing) updateBubblePosition()
        }
    }

    override fun onDestroy() {
        cancelIdleJump()
        cancelSpeechCycle()
        cancelAnimations()
        CounterPrefs.unregisterListener(this, prefListener)
        removeBubbleView()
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

        CharacterImageHelper.loadInto(this, characterView)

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

        restY = initialY

        attachInteractionListener(view, characterView, params)

        overlayView = view
        layoutParams = params
        applyCharacterSize(CounterPrefs.getSizeDp(this))
        windowManager.addView(view, params)
        view.post {
            clampAndUpdatePosition()
            scheduleNextIdleJump()
            scheduleMinuteSpeechCycle()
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
        val petMaxVerticalDrift = dpToPx(48).toFloat()

        characterView.setOnTouchListener(object : View.OnTouchListener {
            private var startRawX = 0f
            private var startRawY = 0f
            private var lastRawX = 0f
            private var startParamX = 0
            private var startParamY = 0
            private var isDragging = false
            private var isPetting = false

            private var lastDirection = 0
            private var distanceInDirection = 0f
            private var directionReversals = 0
            private var petCenterRawX = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isUserInteracting = true
                        cancelIdleJump()
                        cancelAnimations()

                        // 점프 도중 터치해도 항상 기준 위치로 부드럽게 복귀
                        if (isJumping) {
                            isJumping = false
                            params.y = clampY(restY)
                            safeUpdateViewLayout(rootView, params)
                            if (isBubbleShowing) updateBubblePosition()
                        }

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
                                        params.x = clampX(startParamX)
                                        params.y = clampY(startParamY)
                                        restY = params.y
                                        safeUpdateViewLayout(rootView, params)
                                        if (isBubbleShowing) updateBubblePosition()
                                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                                lastDirection = dir
                                distanceInDirection = abs(stepDx)
                            }
                        }

                        if (isPetting) {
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

                            val maxDeg = CounterPrefs.getPetIntensityDeg(this@FloatingCharacterService).toFloat()
                            val petMaxShiftPx = dpToPx(6).toFloat() * (maxDeg / 16f)
                            val radiusPx = dpToPx(22).toFloat()
                            val relativeDx = event.rawX - petCenterRawX
                            if (abs(relativeDx) > radiusPx) {
                                petCenterRawX = event.rawX - radiusPx * (if (relativeDx > 0f) 1f else -1f)
                            }
                            val clampedTilt = ((event.rawX - petCenterRawX) / radiusPx).coerceIn(-1f, 1f)

                            v.animate().cancel()
                            setBottomPivot(v)
                            v.rotation = clampedTilt * maxDeg
                            v.translationX = clampedTilt * petMaxShiftPx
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
                            restY = params.y
                            safeUpdateViewLayout(rootView, params)
                            if (isBubbleShowing) updateBubblePosition()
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
                                restY = params.y
                                CounterPrefs.savePosition(
                                    this@FloatingCharacterService,
                                    params.x,
                                    params.y
                                )
                            }
                            else -> {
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
     * 설정한 쓰다듬기 강도에 맞춰 손을 떼었을 때 좌우로 흔들리는 마무리 애니메이션
     */
    private fun playPetFinishWobble(view: View) {
        cancelAnimations()
        setBottomPivot(view)

        val maxDeg = CounterPrefs.getPetIntensityDeg(this).toFloat()
        val wobble = ObjectAnimator.ofFloat(
            view,
            View.ROTATION,
            view.rotation,
            -maxDeg * 0.78f,
            maxDeg * 0.62f,
            -maxDeg * 0.38f,
            maxDeg * 0.18f,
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
     * 설정한 높이와 주기로 실제 윈도우 Y좌표를 이동해 폴짝 뛰는 점프 애니메이션.
     * 상단 여백 패딩을 키우지 않아 다른 앱 터치를 전혀 가리지 않습니다.
     */
    private fun playIdleJump(view: View) {
        val rootView = overlayView ?: return
        val params = layoutParams ?: return
        val jumpIntervalSec = CounterPrefs.getJumpIntervalSec(this)
        if (jumpIntervalSec <= 0) return

        cancelAnimations()
        setBottomPivot(view)

        val baseY = restY.coerceAtLeast(0)
        val jumpPx = dpToPx(CounterPrefs.getJumpHeightDp(this))
        val targetTopY = (baseY - jumpPx).coerceAtLeast(0)

        isJumping = true

        // 1단계: 살짝 웅크리기
        val crouch = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, 1.08f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, 0.87f)
            )
            duration = 100L
            interpolator = DecelerateInterpolator()
        }

        // 2단계: 윈도우 상승 + 스트레치
        val riseWindow = ValueAnimator.ofInt(baseY, targetTopY).apply {
            duration = 210L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.y = anim.animatedValue as Int
                safeUpdateViewLayout(rootView, params)
                if (isBubbleShowing) updateBubblePosition()
            }
        }
        val riseScale = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1.08f, 0.93f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.87f, 1.09f)
            )
            duration = 210L
            interpolator = DecelerateInterpolator()
        }

        // 3단계: 윈도우 하강 + 착지 스쿼시
        val fallWindow = ValueAnimator.ofInt(targetTopY, baseY).apply {
            duration = 190L
            interpolator = AccelerateInterpolator()
            addUpdateListener { anim ->
                params.y = anim.animatedValue as Int
                safeUpdateViewLayout(rootView, params)
                if (isBubbleShowing) updateBubblePosition()
            }
        }
        val fallScale = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 0.93f, 1.07f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1.09f, 0.90f)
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
            duration = 170L
            interpolator = OvershootInterpolator(2.0f)
        }

        val riseSet = AnimatorSet().apply { playTogether(riseWindow, riseScale) }
        val fallSet = AnimatorSet().apply { playTogether(fallWindow, fallScale) }

        jumpWindowAnimator = fallWindow
        activeAnimator = AnimatorSet().apply {
            playSequentially(crouch, riseSet, fallSet, recover)
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    isJumping = false
                    if (!isUserInteracting) {
                        params.y = clampY(restY)
                        safeUpdateViewLayout(rootView, params)
                        if (isBubbleShowing) updateBubblePosition()
                        scheduleNextIdleJump()
                    }
                }
            })
            start()
        }
    }

    private fun scheduleNextIdleJump() {
        cancelIdleJump()
        val intervalSec = CounterPrefs.getJumpIntervalSec(this)
        if (intervalSec <= 0) return

        val baseMs = intervalSec * 1000L
        val minMs = (baseMs * 7L / 10L).coerceAtLeast(800L)
        val maxMs = (baseMs * 13L / 10L).coerceAtLeast(minMs + 400L)
        val delay = Random.nextLong(minMs, maxMs)
        handler.postDelayed(idleJumpRunnable, delay)
    }

    private fun cancelIdleJump() {
        handler.removeCallbacks(idleJumpRunnable)
    }

    private fun cancelAnimations() {
        activeAnimator?.cancel()
        activeAnimator = null
        jumpWindowAnimator?.cancel()
        jumpWindowAnimator = null
        ivCharacter?.animate()?.cancel()
    }

    // ─────────────── 말풍선 (1분에 2번 랜덤 주기) ───────────────

    private fun scheduleMinuteSpeechCycle() {
        cancelSpeechCycle()
        if (!CounterPrefs.isSpeechEnabled(this)) return
        if (CounterPrefs.getSpeechLineList(this).isEmpty()) return

        // 60초 안에 최소 8초 간격을 두고 랜덤하게 2번 예약
        var first = Random.nextLong(2_000L, 58_000L)
        var second = Random.nextLong(2_000L, 58_000L)
        var attempts = 0
        while (abs(second - first) < SPEECH_MIN_GAP_MS && attempts < 20) {
            second = Random.nextLong(2_000L, 58_000L)
            attempts++
        }
        if (abs(second - first) < SPEECH_MIN_GAP_MS) {
            first = Random.nextLong(2_000L, 26_000L)
            second = Random.nextLong(34_000L, 58_000L)
        }
        val t1 = minOf(first, second)
        val t2 = maxOf(first, second)

        val secondRunnable = Runnable {
            if (CounterPrefs.isSpeechEnabled(this)) {
                showRandomSpeechBubble()
            }
        }
        extraSpeechRunnable = secondRunnable

        handler.postDelayed(showSpeechRunnable, t1)
        handler.postDelayed(secondRunnable, t2)
        handler.postDelayed(nextMinuteSpeechRunnable, SPEECH_WINDOW_MS)
    }

    private fun cancelSpeechCycle() {
        handler.removeCallbacks(showSpeechRunnable)
        handler.removeCallbacks(nextMinuteSpeechRunnable)
        handler.removeCallbacks(hideSpeechRunnable)
        extraSpeechRunnable?.let { handler.removeCallbacks(it) }
        extraSpeechRunnable = null
    }

    private var extraSpeechRunnable: Runnable? = null

    @SuppressLint("InflateParams")
    private fun showRandomSpeechBubble() {
        if (overlayView == null) return
        val lines = CounterPrefs.getSpeechLineList(this)
        if (lines.isEmpty()) return

        val picked = if (lines.size > 1) {
            val candidates = lines.filter { it != lastSpeechText }
            candidates.random()
        } else {
            lines.first()
        }
        lastSpeechText = picked

        ensureBubbleView()
        val bv = bubbleView ?: return
        val tv = tvSpeechBubble ?: return
        tv.text = picked

        updateBubblePosition()

        handler.removeCallbacks(hideSpeechRunnable)
        bv.animate().cancel()
        bv.visibility = View.VISIBLE
        isBubbleShowing = true
        bv.alpha = 0f
        bv.scaleX = 0.72f
        bv.scaleY = 0.72f
        bv.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(OvershootInterpolator(1.8f))
            .start()

        handler.postDelayed(hideSpeechRunnable, SPEECH_DISPLAY_MS)
    }

    private fun hideSpeechBubble() {
        val bv = bubbleView ?: return
        if (!isBubbleShowing) return
        bv.animate().cancel()
        bv.animate()
            .alpha(0f)
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                bv.visibility = View.GONE
                isBubbleShowing = false
            }
            .start()
    }

    @SuppressLint("InflateParams")
    private fun ensureBubbleView() {
        if (bubbleView != null) return
        val view = LayoutInflater.from(this).inflate(R.layout.speech_bubble, null)
        tvSpeechBubble = view.findViewById(R.id.tvSpeechBubble)
        ivBubbleTail = view.findViewById(R.id.ivBubbleTail)
        view.visibility = View.GONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        bubbleView = view
        bubbleParams = params
        windowManager.addView(view, params)
    }

    private fun updateBubblePosition() {
        val bv = bubbleView ?: return
        val bp = bubbleParams ?: return
        val charOverlay = overlayView ?: return
        val cp = layoutParams ?: return

        val screenW = resources.displayMetrics.widthPixels
        val margin = dpToPx(6)

        bv.measure(
            View.MeasureSpec.makeMeasureSpec(screenW - margin * 2, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val bw = bv.measuredWidth.coerceAtLeast(dpToPx(60))
        val bh = bv.measuredHeight.coerceAtLeast(dpToPx(40))

        val charCenterX = cp.x + charOverlay.width / 2
        val desiredX = charCenterX - bw / 2
        val clampedX = desiredX.coerceIn(margin, (screenW - bw - margin).coerceAtLeast(margin))

        // 꼬리가 항상 캐릭터 중심을 가리키도록 미세 이동
        ivBubbleTail?.let { tail ->
            val maxOffset = ((bw / 2) - dpToPx(18)).coerceAtLeast(0).toFloat()
            val offset = (charCenterX - (clampedX + bw / 2)).toFloat().coerceIn(-maxOffset, maxOffset)
            tail.translationX = offset
        }

        val charTopPadding = charOverlay.paddingTop
        val aboveY = cp.y + charTopPadding - bh - dpToPx(2)
        if (aboveY >= dpToPx(8)) {
            ivBubbleTail?.visibility = View.VISIBLE
            bp.y = aboveY
        } else {
            // 화면 맨 위 근처면 캐릭터 아래쪽에 표시
            ivBubbleTail?.visibility = View.GONE
            bp.y = cp.y + charOverlay.height - dpToPx(4)
        }
        bp.x = clampedX
        safeUpdateViewLayout(bv, bp)
    }

    private fun removeBubbleView() {
        val bv = bubbleView ?: return
        try {
            windowManager.removeView(bv)
        } catch (_: IllegalArgumentException) {
            // 이미 제거된 경우 무시
        } finally {
            bubbleView = null
            bubbleParams = null
            tvSpeechBubble = null
            ivBubbleTail = null
            isBubbleShowing = false
        }
    }

    // ─────────────── 크기 & 위치 계산 ───────────────

    private fun applyCharacterSize(sizeDp: Int) {
        val iv = ivCharacter ?: return
        val root = overlayView ?: return
        val px = dpToPx(sizeDp)
        val lp = iv.layoutParams
        lp.width = px
        lp.height = px
        iv.layoutParams = lp

        // 큰 캐릭터를 35°까지 기울여도 잘리지 않도록 좌우 여백 자동 조정
        val padH = dpToPx(max(12, (sizeDp * 0.14f).toInt()))
        val padV = dpToPx(12)
        root.setPadding(padH, padV, padH, padV)

        root.post {
            clampAndUpdatePosition()
            if (isBubbleShowing) updateBubblePosition()
        }
    }

    private fun clampAndUpdatePosition() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        params.x = clampX(params.x)
        params.y = clampY(params.y)
        restY = params.y
        safeUpdateViewLayout(view, params)
    }

    private fun clampX(x: Int): Int {
        val viewWidth = overlayView?.width ?: dpToPx(124)
        val maxX = (resources.displayMetrics.widthPixels - viewWidth).coerceAtLeast(0)
        return x.coerceIn(0, maxX)
    }

    private fun clampY(y: Int): Int {
        val viewHeight = overlayView?.height ?: dpToPx(124)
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
