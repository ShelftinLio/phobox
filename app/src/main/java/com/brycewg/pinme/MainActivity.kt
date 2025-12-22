package com.brycewg.pinme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateOf
import com.brycewg.pinme.ui.layouts.DetailScreen
import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.brycewg.pinme.capture.AccessibilityCaptureService
import com.brycewg.pinme.db.DatabaseProvider
import com.brycewg.pinme.db.ExtractEntity
import com.brycewg.pinme.extract.ExtractWorkflow
import com.brycewg.pinme.notification.UnifiedNotificationManager
import com.brycewg.pinme.qrcode.QrCodeDetector
import com.brycewg.pinme.ui.components.AddRecordActions
import com.brycewg.pinme.ui.components.LocalAddRecordActions
import com.brycewg.pinme.ui.layouts.AppSettings
import com.brycewg.pinme.ui.layouts.ExtractHome
import com.brycewg.pinme.ui.layouts.MemoScreen
import com.brycewg.pinme.ui.theme.StarScheduleTheme
import com.brycewg.pinme.widget.PinMeWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    // 相机拍照临时文件 URI
    private var pendingCameraUri: Uri? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // 无论用户是否授权，都继续运行应用
        // 用户可以稍后在设置中手动授权
    }

    // 图库选择器
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { processImageUri(it, "gallery") }
    }

    // 相机拍摄器
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            pendingCameraUri?.let { processImageUri(it, "camera") }
        }
        pendingCameraUri = null
    }

    // 相机权限请求
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            Toast.makeText(this, "需要相机权限才能拍照", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DatabaseProvider.init(this)
        enableEdgeToEdge()

        // App 进程重启后，桌面小组件可能回到 initialLayout（“加载中...”），这里主动触发一次刷新
        lifecycleScope.launch(Dispatchers.IO) {
            PinMeWidget.updateWidgetContent(applicationContext)
        }

        // 请求通知权限 (Android 13+)
        requestNotificationPermissionIfNeeded()

        // 检查无障碍截图模式是否需要引导用户开启无障碍服务
        checkAccessibilityServiceIfNeeded()

        setContent {
            val addRecordActions = remember {
                AddRecordActions(
                    onManualAdd = { title, content, emoji ->
                        saveManualRecord(title, content, emoji)
                    },
                    onPickImage = {
                        launchImagePicker()
                    },
                    onTakePhoto = {
                        requestCameraPermissionAndLaunch()
                    },
                    onQuickMemo = { content ->
                        saveQuickMemo(content)
                    }
                )
            }

            StarScheduleTheme {
                CompositionLocalProvider(LocalAddRecordActions provides addRecordActions) {
                    AppRoot()
                }
            }
        }
    }

    // 启动图库选择器
    private fun launchImagePicker() {
        pickImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    // 请求相机权限并启动相机
    private fun requestCameraPermissionAndLaunch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 启动相机
    private fun launchCamera() {
        val photoFile = File(cacheDir, "photos").apply { mkdirs() }
            .let { File(it, "capture_${System.currentTimeMillis()}.jpg") }

        pendingCameraUri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )

        takePictureLauncher.launch(pendingCameraUri!!)
    }

    // 处理选中的图片 URI
    private fun processImageUri(uri: Uri, source: String) {
        lifecycleScope.launch {
            Toast.makeText(this@MainActivity, "正在识别图片...", Toast.LENGTH_SHORT).show()

            try {
                val bitmap = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    } ?: throw IllegalStateException("无法读取图片")
                }

                // 并行执行二维码检测和 LLM 识别
                val (qrResult, extract) = coroutineScope {
                    val qrDeferred = async { QrCodeDetector.detect(bitmap) }
                    val extractDeferred = async {
                        ExtractWorkflow(this@MainActivity).processScreenshot(bitmap)
                    }
                    qrDeferred.await() to extractDeferred.await()
                }

                // 如果检测到二维码，保存到数据库
                if (qrResult != null) {
                    val qrBase64 = withContext(Dispatchers.IO) {
                        qrResult.croppedBitmap.toJpegBase64()
                    }
                    DatabaseProvider.dao().updateExtractQrCode(extract.id, qrBase64)
                }

                // 获取市场类型配置用于通知
                val marketItem = withContext(Dispatchers.IO) {
                    DatabaseProvider.dao().getEnabledMarketItems()
                        .find { it.title == extract.title }
                }

                // 显示通知
                val notificationManager = UnifiedNotificationManager(this@MainActivity)
                notificationManager.showExtractNotification(
                    title = extract.title,
                    content = extract.content,
                    capsuleColor = marketItem?.capsuleColor,
                    emoji = extract.emoji ?: marketItem?.emoji,
                    qrBitmap = qrResult?.croppedBitmap,
                    extractId = extract.id
                )

                // 更新小组件
                PinMeWidget.updateWidgetContent(this@MainActivity)

                val qrInfo = if (qrResult != null) " [含二维码]" else ""
                Toast.makeText(
                    this@MainActivity,
                    "${extract.title}: ${extract.content}$qrInfo",
                    Toast.LENGTH_SHORT
                ).show()

                bitmap.recycle()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "识别失败：${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // 保存手动添加的记录
    private fun saveManualRecord(title: String, content: String, emoji: String?) {
        lifecycleScope.launch {
            try {
                val entity = ExtractEntity(
                    title = title,
                    content = content,
                    emoji = emoji,
                    source = "manual",
                    rawModelOutput = "",
                    createdAtMillis = System.currentTimeMillis()
                )
                val id = withContext(Dispatchers.IO) {
                    DatabaseProvider.dao().insertExtract(entity)
                }

                // 获取市场类型配置用于通知
                val marketItem = withContext(Dispatchers.IO) {
                    DatabaseProvider.dao().getEnabledMarketItems()
                        .find { it.title == title }
                }

                // 显示通知
                val notificationManager = UnifiedNotificationManager(this@MainActivity)
                val timeText = android.text.format.DateFormat.format("HH:mm", entity.createdAtMillis).toString()
                notificationManager.showExtractNotification(
                    title = title,
                    content = content,
                    timeText = timeText,
                    capsuleColor = marketItem?.capsuleColor,
                    emoji = emoji ?: marketItem?.emoji,
                    extractId = id
                )

                // 更新小组件
                PinMeWidget.updateWidgetContent(this@MainActivity)

                val isLive = notificationManager.isLiveCapsuleCustomizationAvailable()
                val toastText = if (isLive) "已添加并挂到实况通知" else "已添加并发送通知"
                Toast.makeText(this@MainActivity, toastText, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "添加失败：${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // 保存速记
    private fun saveQuickMemo(content: String) {
        lifecycleScope.launch {
            Toast.makeText(this@MainActivity, "正在保存速记...", Toast.LENGTH_SHORT).show()
            try {
                // 1. 尝试 AI 提取信息
                val parsed = withContext(Dispatchers.IO) {
                    try {
                        ExtractWorkflow(this@MainActivity).extractFromText(content)
                    } catch (e: Exception) {
                        e.printStackTrace()
                        null
                    }
                }

                // 2. 准备数据
                // 如果 AI 提取了标题则使用，否则使用内容前 15 个字
                val title = parsed?.title?.takeIf { it != "识别结果" } ?: run {
                    val preview = content.trim().replace("\n", " ").take(15)
                    if (content.length > 15) "$preview..." else preview
                }
                
                // 强制设为 memo 类型
                val entity = ExtractEntity(
                    title = title,
                    content = content,
                    emoji = parsed?.emoji ?: "📝",
                    category = "memo",
                    shortTitle = parsed?.shortTitle,
                    summary = parsed?.summary,
                    tags = parsed?.tags?.let { org.json.JSONArray(it).toString() },
                    source = "quick_memo",
                    rawModelOutput = "",
                    createdAtMillis = System.currentTimeMillis()
                )

                // 3. 保存
                withContext(Dispatchers.IO) {
                    DatabaseProvider.dao().insertExtract(entity)
                }
                
                Toast.makeText(this@MainActivity, "速记已保存", Toast.LENGTH_SHORT).show()
                PinMeWidget.updateWidgetContent(this@MainActivity)

            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "保存失败：${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(permission)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 检查并应用隐藏多任务卡片设置
        applyExcludeFromRecentsIfNeeded()
    }

    private fun checkAccessibilityServiceIfNeeded() {
        lifecycleScope.launch {
            val (useRootCapture, useAccessibilityCapture) = withContext(Dispatchers.IO) {
                val dao = DatabaseProvider.dao()
                val rootEnabled = dao.getPreference(Constants.PREF_USE_ROOT_CAPTURE)?.toBoolean() ?: false
                val accessibility = dao.getPreference(Constants.PREF_USE_ACCESSIBILITY_CAPTURE)?.toBoolean() ?: false
                rootEnabled to accessibility
            }

            // 如果开启了无障碍截图模式，但无障碍服务未启用，则跳转到设置页面
            if (!useRootCapture &&
                useAccessibilityCapture &&
                !AccessibilityCaptureService.isServiceEnabled(this@MainActivity)
            ) {
                AccessibilityCaptureService.openAccessibilitySettings(this@MainActivity)
            }
        }
    }

    private fun applyExcludeFromRecentsIfNeeded() {
        lifecycleScope.launch {
            val excludeFromRecents = withContext(Dispatchers.IO) {
                DatabaseProvider.dao().getPreference(Constants.PREF_EXCLUDE_FROM_RECENTS) == "true"
            }

            if (excludeFromRecents) {
                val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                activityManager.appTasks.firstOrNull()?.setExcludeFromRecents(true)
            }
        }
    }

    /**
     * 将 Bitmap 转换为 JPEG 格式的 Base64 字符串
     */
    private fun Bitmap.toJpegBase64(): String {
        val stream = java.io.ByteArrayOutputStream()
        compress(Bitmap.CompressFormat.JPEG, 85, stream)
        val bytes = stream.toByteArray()
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AppRoot() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var detailItem by remember { mutableStateOf<ExtractEntity?>(null) }
    
    // 详情页切换动画
    AnimatedContent(
        targetState = detailItem,
        transitionSpec = {
            if (targetState != null) {
                // 打开详情页：淡入 + 放大 + 展开 (Slow Unfold)
                (fadeIn(animationSpec = tween(300)) + 
                 scaleIn(initialScale = 0.95f, animationSpec = tween(300)) +
                 expandVertically(expandFrom = Alignment.CenterVertically, animationSpec = tween(300)))
                    .togetherWith(fadeOut(animationSpec = tween(300)))
            } else {
                // 关闭详情页：淡出 + 缩小 + 收缩
                fadeIn(animationSpec = tween(300))
                    .togetherWith(
                        fadeOut(animationSpec = tween(300)) + 
                        scaleOut(targetScale = 0.95f, animationSpec = tween(300)) +
                        shrinkVertically(shrinkTowards = Alignment.CenterVertically, animationSpec = tween(300))
                    )
            }
        },
        label = "DetailAnimation"
    ) { item ->
        if (item != null) {
            DetailScreen(
                item = item,
                onBack = { detailItem = null }
            )
        } else {
            Scaffold(
                bottomBar = {
                    NavigationBar(
                        containerColor = Color.White.copy(alpha = 0.8f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        tonalElevation = 8.dp
                    ) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Icon(Icons.Rounded.Favorite, contentDescription = null) },
                            label = { Text("收藏") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Rounded.EditNote, contentDescription = null) },
                            label = { Text("闪记") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Rounded.AccountCircle, contentDescription = null) },
                            label = { Text("我的") }
                        )
                    }
                }
            ) { padding ->
                Box(modifier = Modifier.padding(padding)) {
                    when (selectedTab) {
                        0 -> ExtractHome(onItemClick = { detailItem = it })
                        1 -> MemoScreen(onItemClick = { detailItem = it })
                        else -> AppSettings()
                    }
                }
            }
        }
    }
}
