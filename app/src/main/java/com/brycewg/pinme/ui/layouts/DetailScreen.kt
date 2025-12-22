package com.brycewg.pinme.ui.layouts

import android.graphics.BitmapFactory
import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import org.json.JSONArray
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.pinme.db.ExtractEntity
import java.io.File

import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import com.brycewg.pinme.db.DatabaseProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.NonCancellable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

import androidx.compose.runtime.collectAsState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(item: ExtractEntity, onBack: () -> Unit) {
    val context = LocalContext.current
    val dao = DatabaseProvider.dao()
    
    // 监听数据库中最新的 item 状态
    val latestItem by dao.getExtractByIdFlow(item.id).collectAsState(initial = item)
    
    // 如果数据库里删除了（latestItem 为 null），则直接返回
    if (latestItem == null) {
        onBack()
        return
    }
    
    // 使用 latestItem 而不是 item
    val currentItem = latestItem!!
    
    // 日记内容状态 (如果是 Daily Digest)
    // 如果 content 是空的或者包含引导语，则初始为空，方便用户输入
    // 每次 currentItem 变化时（例如数据库更新），我们需要同步更新 UI 状态吗？
    // 如果是用户自己正在输入（isFocused），我们不应该用数据库的值覆盖输入框（会导致光标跳变或内容冲突）
    // 只有当非编辑状态时，才同步
    
    val initialContent = if (currentItem.content == "点击此处记录今天的心情...") "" else currentItem.content
    var journalContent by remember { mutableStateOf(initialContent) }
    var isDirty by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) } // 新增：保存中状态
    
    // 焦点状态，用于控制 placeholder 的显示
    var isFocused by remember { mutableStateOf(false) }
    
    // 当数据库更新时（例如保存成功后），同步更新本地状态，确保一致性
    // 但必须小心不要覆盖用户的正在输入
    // 这里的逻辑是：如果 currentItem.content 变了，且跟本地 journalContent 不一致，且当前不是脏状态（未保存修改），则更新
    LaunchedEffect(currentItem.content) {
        val dbContent = if (currentItem.content == "点击此处记录今天的心情...") "" else currentItem.content
        if (!isDirty && journalContent != dbContent) {
            journalContent = dbContent
        }
    }

    // 真正的保存函数
    suspend fun performSave() {
        if (!isDirty) return
        isSaving = true
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                val contentToSave = if (journalContent.isBlank()) "点击此处记录今天的心情..." else journalContent
                // 使用 UPDATE 而不是 INSERT，避免主键冲突导致保存失败
                dao.updateExtractContent(currentItem.id, contentToSave)
            } catch (e: Exception) {
                e.printStackTrace()
                // 实际应该通知用户保存失败，这里简化处理
            }
        }
        isDirty = false
        isSaving = false
    }

    // 自动保存逻辑
    LaunchedEffect(journalContent) {
        val contentToSave = if (journalContent.isBlank()) "点击此处记录今天的心情..." else journalContent
        if (contentToSave != currentItem.content) {
            isDirty = true
            isSaving = true // 立即显示保存中
            // 延迟保存 (防抖)
            kotlinx.coroutines.delay(1000)
            performSave()
        }
    }

    val scope = rememberCoroutineScope()

    // 拦截返回键，强制保存
    BackHandler(enabled = isDirty) {
        scope.launch {
            performSave() // 内部已经使用了 NonCancellable
            onBack()
        }
    }

    // 解析标签
    val tags = remember(currentItem.tags) {
        try {
            if (currentItem.tags.isNullOrBlank()) emptyList()
            else {
                val jsonArray = JSONArray(currentItem.tags)
                List(jsonArray.length()) { jsonArray.getString(it) }
            }
        } catch (e: Exception) {
            emptyList<String>()
        }
    }
    
    val scrollState = rememberScrollState()
    val time = DateFormat.format("yyyy-MM-dd HH:mm", currentItem.createdAtMillis).toString()
    val isDailyDigest = currentItem.source == "daily_digest"

    // 加载本地图片
    val bitmap = remember(currentItem.imagePath) {
        currentItem.imagePath?.let { path ->
            val file = File(path)
            if (file.exists()) {
                BitmapFactory.decodeFile(file.absolutePath)
            } else null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = {
                    IconButton(onClick = {
                        if (isDirty) {
                            scope.launch {
                                performSave()
                                onBack()
                            }
                        } else {
                            onBack()
                        }
                    }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.Black)
                    }
                },
                actions = {
                    // 状态指示器
                    if (isSaving || isDirty) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 16.dp)
                        ) {
                            Text(
                                text = if (isSaving) "保存中..." else "未保存",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            if (isSaving) {
                                Icon(Icons.Rounded.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else if (journalContent != initialContent) { // 只有修改过才显示"已保存"
                        // 注意：这里 initialContent 是进入时的内容，如果保存过，journalContent 跟 currentItem.content 一致
                        // 我们用 isDirty == false 来判断是否已保存
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 16.dp)
                        ) {
                            Text(
                                text = "已保存",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.Gray
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = Color.Transparent
    ) { padding ->
        // 背景
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFF5F7FA),
                            Color(0xFFC3CFE2)
                        )
                    )
                )
        ) {
            // 背景光晕
            Box(
                modifier = Modifier
                    .size(300.dp)
                    .offset(100.dp, (-50).dp)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF667EEA).copy(alpha = 0.2f), Color.Transparent)
                        ),
                        shape = CircleShape
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
            ) {
                if (isDailyDigest) {
                    // === 日报双轨模式 ===
                    
                    // 1. AI 观察 (摘要)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White.copy(alpha = 0.9f),
                        shadowElevation = 2.dp
                    ) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(Color(0xFFF0F2F5), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✨", fontSize = 24.sp)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "灵感回响",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = time,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.Gray
                                    )
                                }
                            }
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // 显示 AI 摘要
                            Text(
                                text = currentItem.summary ?: "暂无摘要",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.Black.copy(alpha = 0.7f),
                                lineHeight = 24.sp
                            )
                            
                            // 标签
                            if (tags.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(16.dp))
                                FlowRow(
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    tags.forEach { tag ->
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0xFFF0F2F5),
                                            modifier = Modifier.height(24.dp),
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 8.dp)
                                            ) {
                                                Text(
                                                    text = "#$tag",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.Gray
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    
                    // 2. 我的随笔 (日记)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 32.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White,
                        shadowElevation = 4.dp
                    ) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✍️", fontSize = 24.sp)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "心流时刻",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            Box {
                                if (journalContent.isEmpty() && !isFocused) {
                                    Text(
                                        "今天过得怎么样？\n在这里写下那些 AI 无法捕捉的感受...",
                                        color = Color.Gray.copy(alpha = 0.5f),
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            lineHeight = 28.sp
                                        )
                                    )
                                }
                                
                                OutlinedTextField(
                                    value = journalContent,
                                    onValueChange = { journalContent = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(300.dp)
                                        .onFocusChanged { isFocused = it.isFocused },
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent
                                    ),
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        lineHeight = 28.sp
                                    )
                                )
                            }
                        }
                    }

                } else {
                    // === 普通详情模式 (原逻辑) ===
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White, // 纯白不透明
                        shadowElevation = 4.dp // 适中阴影
                    ) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // Emoji 背景
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .background(
                                            color = Color(0xFFF7F8FA), // 极淡灰色背景
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = currentItem.emoji ?: "📝", fontSize = 28.sp)
                                }
                                
                                Spacer(modifier = Modifier.width(16.dp))
                                
                                Column {
                                    Text(
                                        text = currentItem.title,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.Black.copy(alpha = 0.9f)
                                    )
                                }
                            }
                            
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(text = time, style = MaterialTheme.typography.labelMedium, color = Color.Gray)
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // 优先显示详细摘要，如果没有则显示原内容
                            val displayContent = if (!currentItem.summary.isNullOrBlank()) currentItem.summary else currentItem.content
                            
                            Text(
                                text = displayContent,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.Black.copy(alpha = 0.8f),
                                lineHeight = 28.sp
                            )
    
                            if (tags.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(16.dp))
                                FlowRow(
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    tags.forEach { tag ->
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0xFFF0F2F5),
                                            modifier = Modifier.height(24.dp),
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 8.dp)
                                            ) {
                                                Text(
                                                    text = "#$tag",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.Gray
                                                )
                                            }
                                        }
                                    }
                                }
                            }
    
                            // 链接（如果有）
                            if (!currentItem.url.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(16.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = currentItem.url,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
    
                    // 截图展示
                    if (bitmap != null) {
                        Text(
                            text = "原图快照",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            color = Color.Black.copy(alpha = 0.6f)
                        )
                        
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 32.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White, // 纯白不透明
                            shadowElevation = 4.dp
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "Screenshot",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)),
                                contentScale = ContentScale.FillWidth
                            )
                        }
                    }
                }
            }
        }
    }
}
