package com.brycewg.pinme.capture

import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.brycewg.pinme.Constants
import com.brycewg.pinme.db.DatabaseProvider
import kotlinx.coroutines.runBlocking

class CaptureActivity : ComponentActivity() {

    private val mediaProjectionManager: MediaProjectionManager by lazy {
        getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != RESULT_OK || data == null) {
                Toast.makeText(this, "未授予截屏权限", Toast.LENGTH_SHORT).show()
                finishAndRemoveTask()
                return@registerForActivityResult
            }

            // 启动前台服务执行截屏 (Android 14+ 要求)
            ScreenCaptureService.start(this, result.resultCode, data)
            finishAndRemoveTask()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)  // 禁用退出动画
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 检查截图模式偏好
        val (useRootCapture, useAccessibilityCapture) = runBlocking {
            if (!DatabaseProvider.isInitialized()) {
                DatabaseProvider.init(this@CaptureActivity)
            }
            val dao = DatabaseProvider.dao()
            val rootEnabled = dao.getPreference(Constants.PREF_USE_ROOT_CAPTURE) == "true"
            val accessibility = dao.getPreference(Constants.PREF_USE_ACCESSIBILITY_CAPTURE) == "true"
            rootEnabled to accessibility
        }

        // Root 截图（与无障碍互斥，优先级更高）
        if (useRootCapture) {
            if (RootCaptureService.isSuAvailable()) {
                RootCaptureService.start(this)
                finishAndRemoveTask()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
                return
            } else {
                Toast.makeText(this, "未检测到 Root，将使用传统截图方式", Toast.LENGTH_SHORT).show()
            }
        }

        // 无障碍截图
        if (!useRootCapture) {
            // 如果已开启配置且服务可用，直接使用
            if (useAccessibilityCapture && AccessibilityCaptureService.isServiceEnabled(this)) {
                AccessibilityCaptureService.requestCapture()
                finishAndRemoveTask()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
                return
            }

            // 如果没有开启 Root，也没有配置无障碍，首次/每次都弹窗提醒用户可以开启无障碍来免授权
            // 但为了避免骚扰，我们只在用户没有明确拒绝过的情况下提示，或者这里为了简单，每次走 MediaProjection 前都检查一下
            // 为了体验，我们直接判断：如果服务未开启，询问用户是否开启以跳过弹窗
            // 注意：这里需要一个标记位判断是否是用户主动取消了引导，否则会死循环。
            // 简单起见，我们检测到未开启服务时，弹出一个 Dialog 引导。
            // 但这个 Activity 是透明的，Dialog 需要妥善处理。
            
            // 策略优化：
            // 如果用户没有开启 Root 也没有开启无障碍模式（默认状态），
            // 我们弹出一个原生的 AlertDialog 提示用户。
            if (!useAccessibilityCapture && !AccessibilityCaptureService.isServiceEnabled(this)) {
                // 使用 SharedPreferences 记录用户是否选择了“不再提示”
                val prefs = getSharedPreferences("capture_guide", Context.MODE_PRIVATE)
                val dontShowAgain = prefs.getBoolean("skip_accessibility_guide", false)

                if (!dontShowAgain) {
                    AlertDialog.Builder(this)
                        .setTitle("开启静默截图？")
                        .setMessage("开启无障碍截图模式后，点击图标即可直接识别，无需每次手动确认录屏权限。")
                        .setPositiveButton("去开启") { _, _ ->
                            // 引导去设置，并自动开启开关
                            runBlocking {
                                val dao = DatabaseProvider.dao()
                                dao.setPreference(Constants.PREF_USE_ACCESSIBILITY_CAPTURE, "true")
                            }
                            AccessibilityCaptureService.openAccessibilitySettings(this)
                            finishAndRemoveTask()
                        }
                        .setNegativeButton("直接截图") { _, _ ->
                            // 继续走 MediaProjection
                            permissionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
                        }
                        .setNeutralButton("不再提示") { _, _ ->
                            prefs.edit().putBoolean("skip_accessibility_guide", true).apply()
                            permissionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
                        }
                        .setOnCancelListener {
                            finishAndRemoveTask()
                        }
                        .show()
                    return
                }
            }
        }

        // 否则使用 MediaProjection 方式
        permissionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }
}
