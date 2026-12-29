package com.example.floatingcounter

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.floatingcounter.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

/**
 * 권한 설정, 캐릭터 이미지 변경, 슬라이더 설정(크기/점프/쓰다듬기), 말풍선 대사 설정, 켜기/끄기 화면
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionUi()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionUi()
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        binding.btnChangeImage.isEnabled = false
        Thread {
            val saved = CharacterImageHelper.saveCustomImage(this, uri)
            runOnUiThread {
                binding.btnChangeImage.isEnabled = true
                if (saved) {
                    refreshCharacterPreview()
                    Toast.makeText(this, R.string.toast_image_updated, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, R.string.toast_image_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            CounterPrefs.KEY_COUNT -> {
                binding.tvMainCount.text = CounterPrefs.getCount(this).toString()
            }
            CounterPrefs.KEY_RUNNING -> {
                updateToggleButton()
            }
            CounterPrefs.KEY_IMAGE_VERSION -> {
                refreshCharacterPreview()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        syncSlidersAndSpeechUi()
        setupListeners()
        refreshCharacterPreview()
    }

    override fun onStart() {
        super.onStart()
        CounterPrefs.registerListener(this, prefListener)
        binding.tvMainCount.text = CounterPrefs.getCount(this).toString()
        refreshCharacterPreview()
        updatePermissionUi()
        updateToggleButton()
    }

    override fun onStop() {
        CounterPrefs.unregisterListener(this, prefListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
        updateToggleButton()
    }

    private fun setupListeners() {
        // 미리보기 캐릭터를 눌러도 톡톡 +1 체험 가능
        binding.ivPreview.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            v.animate().cancel()
            v.pivotX = v.width / 2f
            v.pivotY = v.height * 0.88f
            v.animate()
                .scaleX(1.07f)
                .scaleY(0.84f)
                .setDuration(70L)
                .withEndAction {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(2.6f))
                        .start()
                }
                .start()
            val next = CounterPrefs.incrementCount(this)
            binding.tvMainCount.text = next.toString()
        }

        // 갤러리에서 캐릭터 이미지 선택 (권한 없이 시스템 포토 피커 사용)
        binding.btnChangeImage.setOnClickListener {
            pickImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        // 기본 캐릭터 이미지로 되돌리기
        binding.btnResetImage.setOnClickListener {
            CharacterImageHelper.resetToDefault(this)
            refreshCharacterPreview()
            Toast.makeText(this, R.string.toast_image_reset, Toast.LENGTH_SHORT).show()
        }

        // 오버레이 권한 설정 화면 열기
        binding.btnOverlayPermission.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }

        // 알림 권한 요청 (Android 13+)
        binding.btnNotifPermission.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // 캐릭터 띄우기 / 끄기
        binding.btnToggleOverlay.setOnClickListener {
            if (CounterPrefs.isRunning(this)) {
                stopFloatingService()
            } else {
                startFloatingService()
            }
        }

        // 숫자 초기화 확인 다이얼로그
        binding.btnResetCount.setOnClickListener {
            val current = CounterPrefs.getCount(this)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_dialog_title)
                .setMessage(getString(R.string.reset_dialog_message, current))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_confirm) { _, _ ->
                    CounterPrefs.setCount(this, 0)
                    binding.tvMainCount.text = "0"
                    Toast.makeText(this, R.string.toast_reset_done, Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        // 1. 캐릭터 크기 슬라이더 (50~240dp)
        binding.sliderSize.addOnChangeListener { _, value, fromUser ->
            val sizeDp = value.roundToInt()
            binding.tvSizeValue.text = getString(R.string.size_value_fmt, sizeDp)
            updatePreviewSize(sizeDp)
            if (fromUser) {
                CounterPrefs.setSizeDp(this, sizeDp)
            }
        }

        // 2. 점프 주기 슬라이더 (0=끄기, 1~20초)
        binding.sliderJumpInterval.addOnChangeListener { _, value, fromUser ->
            val seconds = value.roundToInt()
            binding.tvJumpIntervalValue.text = formatJumpInterval(seconds)
            if (fromUser) {
                CounterPrefs.setJumpIntervalSec(this, seconds)
            }
        }

        // 3. 점프 높이 슬라이더 (5~60dp)
        binding.sliderJumpHeight.addOnChangeListener { _, value, fromUser ->
            val heightDp = value.roundToInt()
            binding.tvJumpHeightValue.text = getString(R.string.jump_height_fmt, heightDp)
            if (fromUser) {
                CounterPrefs.setJumpHeightDp(this, heightDp)
            }
        }

        // 4. 쓰다듬기 흔들림 강도 슬라이더 (5~35°)
        binding.sliderPetIntensity.addOnChangeListener { _, value, fromUser ->
            val deg = value.roundToInt()
            binding.tvPetIntensityValue.text = getString(R.string.pet_intensity_fmt, deg)
            if (fromUser) {
                CounterPrefs.setPetIntensityDeg(this, deg)
            }
        }

        // 말풍선 켜기 / 끄기 스위치
        binding.switchSpeechEnabled.setOnCheckedChangeListener { _, isChecked ->
            CounterPrefs.setSpeechEnabled(this, isChecked)
        }

        // 말풍선 대사 저장
        binding.btnSaveSpeech.setOnClickListener {
            val raw = binding.etSpeechLines.text?.toString().orEmpty()
            CounterPrefs.setSpeechLinesRaw(this, raw)
            val savedLines = CounterPrefs.getSpeechLineList(this)
            binding.etSpeechLines.setText(savedLines.joinToString("\n"))
            updateSpeechCountLabel(savedLines.size)
            if (savedLines.isEmpty()) {
                Toast.makeText(this, R.string.toast_speech_cleared, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.toast_speech_saved, savedLines.size),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        // 말풍선 즉시 테스트
        binding.btnTestSpeech.setOnClickListener {
            val raw = binding.etSpeechLines.text?.toString().orEmpty()
            // 입력창에 적힌 내용이 아직 저장 전이라도 자연스럽게 저장 후 테스트
            if (raw.trim() != CounterPrefs.getSpeechLinesRaw(this).trim()) {
                CounterPrefs.setSpeechLinesRaw(this, raw)
                updateSpeechCountLabel(CounterPrefs.getSpeechLineList(this).size)
            }
            if (CounterPrefs.getSpeechLineList(this).isEmpty()) {
                Toast.makeText(this, R.string.toast_speech_empty_test, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!CounterPrefs.isRunning(this)) {
                Toast.makeText(this, R.string.toast_speech_need_overlay, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val testIntent = Intent(this, FloatingCharacterService::class.java).apply {
                action = FloatingCharacterService.ACTION_TEST_SPEECH
            }
            startService(testIntent)
        }
    }

    private fun syncSlidersAndSpeechUi() {
        // 이전 버전(v1.1.0)에 저장된 값(예: 72, 92, 116)이 stepSize에 안 맞아도 크래시 없이 보정
        val sizeDp = snapToStep(
            CounterPrefs.getSizeDp(this),
            CounterPrefs.MIN_SIZE_DP,
            CounterPrefs.MAX_SIZE_DP,
            5
        )
        CounterPrefs.setSizeDp(this, sizeDp)
        binding.sliderSize.value = sizeDp.toFloat()
        binding.tvSizeValue.text = getString(R.string.size_value_fmt, sizeDp)
        updatePreviewSize(sizeDp)

        val intervalSec = snapToStep(
            CounterPrefs.getJumpIntervalSec(this),
            CounterPrefs.MIN_JUMP_INTERVAL_SEC,
            CounterPrefs.MAX_JUMP_INTERVAL_SEC,
            1
        )
        binding.sliderJumpInterval.value = intervalSec.toFloat()
        binding.tvJumpIntervalValue.text = formatJumpInterval(intervalSec)

        val heightDp = snapToStep(
            CounterPrefs.getJumpHeightDp(this),
            CounterPrefs.MIN_JUMP_HEIGHT_DP,
            CounterPrefs.MAX_JUMP_HEIGHT_DP,
            5
        )
        CounterPrefs.setJumpHeightDp(this, heightDp)
        binding.sliderJumpHeight.value = heightDp.toFloat()
        binding.tvJumpHeightValue.text = getString(R.string.jump_height_fmt, heightDp)

        val petDeg = snapToStep(
            CounterPrefs.getPetIntensityDeg(this),
            CounterPrefs.MIN_PET_INTENSITY_DEG,
            CounterPrefs.MAX_PET_INTENSITY_DEG,
            1
        )
        binding.sliderPetIntensity.value = petDeg.toFloat()
        binding.tvPetIntensityValue.text = getString(R.string.pet_intensity_fmt, petDeg)

        binding.switchSpeechEnabled.isChecked = CounterPrefs.isSpeechEnabled(this)
        val lines = CounterPrefs.getSpeechLineList(this)
        binding.etSpeechLines.setText(lines.joinToString("\n"))
        updateSpeechCountLabel(lines.size)
    }

    private fun snapToStep(value: Int, min: Int, max: Int, step: Int): Int {
        val clamped = value.coerceIn(min, max)
        val steps = ((clamped - min).toFloat() / step).roundToInt()
        return (min + steps * step).coerceIn(min, max)
    }

    private fun formatJumpInterval(seconds: Int): String =
        if (seconds <= 0) getString(R.string.jump_interval_off)
        else getString(R.string.jump_interval_fmt, seconds)

    private fun updateSpeechCountLabel(count: Int) {
        binding.tvSpeechCount.text = if (count <= 0) {
            getString(R.string.speech_count_empty)
        } else {
            getString(R.string.speech_count_fmt, count)
        }
    }

    private fun updatePreviewSize(actualSizeDp: Int) {
        // 실제 오버레이는 최대 240dp까지 커지되, 메인 카드 미리보기는 보기 좋게 64~168dp로 스케일
        val previewDp = actualSizeDp.coerceIn(56, 168)
        val px = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            previewDp.toFloat(),
            resources.displayMetrics
        ).toInt()
        val lp = binding.ivPreview.layoutParams
        lp.width = px
        lp.height = px
        binding.ivPreview.layoutParams = lp
    }

    private fun refreshCharacterPreview() {
        CharacterImageHelper.loadInto(this, binding.ivPreview)
        binding.btnResetImage.visibility =
            if (CharacterImageHelper.hasCustomImage(this)) View.VISIBLE else View.GONE
    }

    private fun startFloatingService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.toast_need_overlay, Toast.LENGTH_SHORT).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
            return
        }

        val serviceIntent = Intent(this, FloatingCharacterService::class.java).apply {
            action = FloatingCharacterService.ACTION_START
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        updateToggleButton(forceRunning = true)
    }

    private fun stopFloatingService() {
        val serviceIntent = Intent(this, FloatingCharacterService::class.java).apply {
            action = FloatingCharacterService.ACTION_STOP
        }
        startService(serviceIntent)
        updateToggleButton(forceRunning = false)
    }

    private fun updateToggleButton(forceRunning: Boolean? = null) {
        val running = forceRunning ?: CounterPrefs.isRunning(this)
        if (running) {
            binding.btnToggleOverlay.setText(R.string.btn_stop)
            binding.btnToggleOverlay.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.coral_stop)
            )
        } else {
            binding.btnToggleOverlay.setText(R.string.btn_start)
            binding.btnToggleOverlay.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.brand_apricot)
            )
        }
    }

    private fun updatePermissionUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        binding.btnOverlayPermission.isEnabled = !hasOverlay
        if (hasOverlay) {
            binding.btnOverlayPermission.setText(R.string.perm_granted)
            binding.btnOverlayPermission.setTextColor(
                ContextCompat.getColor(this, R.color.sprout_green)
            )
            binding.btnOverlayPermission.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.sprout_green_bg)
            )
        } else {
            binding.btnOverlayPermission.setText(R.string.perm_needed)
            binding.btnOverlayPermission.setTextColor(
                ContextCompat.getColor(this, R.color.brand_apricot_dark)
            )
            binding.btnOverlayPermission.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.brand_apricot_soft)
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            binding.dividerNotif.visibility = View.VISIBLE
            binding.rowNotifPermission.visibility = View.VISIBLE
            val hasNotif = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

            binding.btnNotifPermission.isEnabled = !hasNotif
            if (hasNotif) {
                binding.btnNotifPermission.setText(R.string.perm_granted)
                binding.btnNotifPermission.setTextColor(
                    ContextCompat.getColor(this, R.color.sprout_green)
                )
                binding.btnNotifPermission.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.sprout_green_bg)
                )
            } else {
                binding.btnNotifPermission.setText(R.string.perm_needed)
                binding.btnNotifPermission.setTextColor(
                    ContextCompat.getColor(this, R.color.brand_apricot_dark)
                )
                binding.btnNotifPermission.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.brand_apricot_soft)
                )
            }
        } else {
            binding.dividerNotif.visibility = View.GONE
            binding.rowNotifPermission.visibility = View.GONE
        }
    }
}
