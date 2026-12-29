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

/**
 * 권한 설정, 캐릭터 이미지 변경, 숫자 확인/초기화, 크기 선택, 플로팅 캐릭터 켜기/끄기를 담당하는 메인 화면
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

        setupListeners()
        syncInitialSizeSelection()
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
        // 메인 화면 미리보기 캐릭터를 눌러도 톡톡 +1 체험 가능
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

        // 캐릭터 크기 선택
        binding.toggleSize.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val sizeDp = when (checkedId) {
                R.id.btnSizeSmall -> CounterPrefs.SIZE_SMALL_DP
                R.id.btnSizeLarge -> CounterPrefs.SIZE_LARGE_DP
                else -> CounterPrefs.SIZE_MEDIUM_DP
            }
            CounterPrefs.setSizeDp(this, sizeDp)
        }
    }

    private fun refreshCharacterPreview() {
        CharacterImageHelper.loadInto(this, binding.ivPreview)
        binding.btnResetImage.visibility =
            if (CharacterImageHelper.hasCustomImage(this)) View.VISIBLE else View.GONE
    }

    private fun syncInitialSizeSelection() {
        val checkedId = when (CounterPrefs.getSizeDp(this)) {
            CounterPrefs.SIZE_SMALL_DP -> R.id.btnSizeSmall
            CounterPrefs.SIZE_LARGE_DP -> R.id.btnSizeLarge
            else -> R.id.btnSizeMedium
        }
        binding.toggleSize.check(checkedId)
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
        // 오버레이 권한 상태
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

        // 알림 권한 상태 (Android 13 이상에서만 표시)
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
