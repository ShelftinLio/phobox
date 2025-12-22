package com.brycewg.pinme.ui.layouts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import org.json.JSONArray
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.getSystemService
import com.brycewg.pinme.db.DatabaseProvider
import com.brycewg.pinme.db.ExtractEntity
import com.brycewg.pinme.extract.ExtractWorkflow
import com.brycewg.pinme.ui.components.DailyDigestHeader
import com.brycewg.pinme.ui.components.DigestHistorySheet
import com.brycewg.pinme.ui.components.EditRecordDialog
import com.brycewg.pinme.ui.components.LocalAddRecordActions
import com.brycewg.pinme.ui.components.ManualAddDialog
import com.brycewg.pinme.ui.components.QuickCaptureSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

private const val PAGE_SIZE = 10

@Composable
fun MemoScreen(onItemClick: (ExtractEntity) -> Unit) {
    val context = LocalContext.current
    val dao = DatabaseProvider.dao()
    val scope = rememberCoroutineScope()
    val actions = LocalAddRecordActions.current

    // FAB 和对话框状态
    var showQuickCaptureSheet by remember { mutableStateOf(false) }
    var showDigestHistorySheet by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ExtractEntity?>(null) }
    
    // 搜索状态
    var searchQuery by remember { mutableStateOf("") }

    // 每日简报状态
    val today = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val dailyDigest by dao.getTodayDailyDigestFlow(today).collectAsState(initial = null)

    // 分页状态
    val extracts = remember { mutableStateListOf<ExtractEntity>() }
    var totalCount by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var currentPage by remember { mutableIntStateOf(0) }

    val hasMore by remember {
        derivedStateOf { extracts.size < totalCount }
    }

    // 加载更多数据的函数
    val loadMore: suspend () -> Unit = {
        if (!isLoading && hasMore) {
            isLoading = true
            val newItems = dao.getExtractsWithOffset(PAGE_SIZE, currentPage * PAGE_SIZE)
            if (newItems.isNotEmpty()) {
                extracts.addAll(newItems)
                currentPage++
            }
            isLoading = false
        }
    }

    // 刷新数据的函数（重新加载第一页）
    val refresh: suspend () -> Unit = {
        isLoading = true
        totalCount = dao.getExtractCount()
        val newItems = dao.getExtractsWithOffset(PAGE_SIZE, 0)
        extracts.clear()
        extracts.addAll(newItems)
        currentPage = 1
        isLoading = false
    }

    // 初始加载
    LaunchedEffect(Unit) {
        refresh()
    }

    // 监听数据库变化以刷新列表
    LaunchedEffect(Unit) {
        dao.getLatestExtractsFlow(1).collectLatest {
            refresh()
        }
    }

    val listState = rememberLazyListState()

    // 监听滚动到底部
    LaunchedEffect(listState) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisibleItem >= totalItems - 2 && totalItems > 0
        }
            .distinctUntilChanged()
            .collectLatest { shouldLoadMore ->
                if (shouldLoadMore && hasMore && !isLoading) {
                    loadMore()
                }
            }
    }
    
    // 过滤列表：只显示 category="memo" 且 source != "daily_digest"
    val filteredExtracts by remember(searchQuery) {
        derivedStateOf {
            val baseList = extracts.filter { 
                it.category.equals("memo", ignoreCase = true) && 
                it.source != "daily_digest" // 过滤掉日报，避免混在流中
            }
            if (searchQuery.isBlank()) {
                baseList
            } else {
                baseList.filter {
                    it.title.contains(searchQuery, ignoreCase = true) ||
                    it.content.contains(searchQuery, ignoreCase = true)
                }
            }
        }
    }

    // 动态流体背景 (更偏向暖色调，区分于 Card 页面)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFFFF1EB),
                        Color(0xFFACE0F9)
                    )
                )
            )
    ) {
        // 背景光晕
        Box(
            modifier = Modifier
                .size(300.dp)
                .offset((-50).dp, (-50).dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFF9A9E).copy(alpha = 0.3f), Color.Transparent)
                    ),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(250.dp)
                .align(Alignment.BottomEnd)
                .offset(50.dp, 50.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFECFEF).copy(alpha = 0.3f), Color.Transparent)
                    ),
                    shape = CircleShape
                )
        )

        Column(modifier = Modifier.fillMaxSize()) {
            // 搜索栏区域
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索闪记内容...", color = Color.Black.copy(alpha = 0.5f)) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.Black.copy(alpha = 0.5f)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.White.copy(alpha = 0.4f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.4f),
                            disabledContainerColor = Color.White.copy(alpha = 0.3f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = Color.Black,
                            unfocusedTextColor = Color.Black,
                        ),
                        singleLine = true
                    )
            }

            // 列表内容
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp) // 增加间距
            ) {
                // 顶部：每日简报 Header (仅在第一页且无搜索时显示)
                if (currentPage <= 1 && searchQuery.isBlank()) {
                    item {
                        DailyDigestHeader(
                            digest = dailyDigest,
                            onGenerate = {
                                scope.launch {
                                    Toast.makeText(context, "正在生成每日简报...", Toast.LENGTH_SHORT).show()
                                    try {
                                        withContext(Dispatchers.IO) {
                                            ExtractWorkflow(context).generateDailySummary()
                                        }
                                        Toast.makeText(context, "每日简报已生成", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, e.message ?: "生成失败", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onClick = {
                                dailyDigest?.let { onItemClick(it) }
                            },
                            onRefresh = {
                                scope.launch {
                                    Toast.makeText(context, "正在重新生成简报...", Toast.LENGTH_SHORT).show()
                                    try {
                                        withContext(Dispatchers.IO) {
                                            ExtractWorkflow(context).generateDailySummary()
                                        }
                                        Toast.makeText(context, "每日简报已更新", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, e.message ?: "更新失败", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onHistory = {
                                showDigestHistorySheet = true
                            }
                        )
                    }
                }

                if (filteredExtracts.isEmpty() && !isLoading) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = Color.White.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(32.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("暂无闪记", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("截图文章、视频或图片，AI 将自动归类至此", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(filteredExtracts.toList(), key = { it.id }) { item ->
                        MemoCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            onEdit = { editingItem = item },
                            onDelete = {
                                scope.launch {
                                    dao.deleteExtractById(item.id)
                                }
                                Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    // 加载更多指示器
                    if (hasMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }

                // 底部留出 FAB 的空间
                item {
                    Box(modifier = Modifier.padding(bottom = 80.dp))
                }
            }
        }

        // 悬浮操作按钮 (Quick Capture)
        FloatingActionButton(
            onClick = { showQuickCaptureSheet = true },
            containerColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "添加闪记")
        }
    }

    // 历史简报面板
    if (showDigestHistorySheet) {
        DigestHistorySheet(
            onDismiss = { showDigestHistorySheet = false },
            onItemClick = onItemClick
        )
    }

    // 快速捕获面板
    if (showQuickCaptureSheet) {
        QuickCaptureSheet(
            onDismiss = { showQuickCaptureSheet = false },
            onSend = { content ->
                actions?.onQuickMemo?.invoke(content)
            },
            onCamera = {
                showQuickCaptureSheet = false
                actions?.onTakePhoto?.invoke()
            },
            onGallery = {
                showQuickCaptureSheet = false
                actions?.onPickImage?.invoke()
            }
        )
    }

    // 编辑对话框
    editingItem?.let { item ->
        EditRecordDialog(
            item = item,
            onDismiss = { editingItem = null },
            onConfirm = { title, content, emoji ->
                scope.launch {
                    dao.updateExtract(item.id, title, content, emoji)
                }
                Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                editingItem = null
            }
        )
    }
}

private enum class MemoCardSwipeState {
    Closed,
    Open
}

@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
private fun MemoCard(item: ExtractEntity, onClick: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val time = DateFormat.format("MM-dd HH:mm", item.createdAtMillis).toString()
    val shape = RoundedCornerShape(24.dp) // 更圆润
    
    // 解析标签
    val tags = remember(item.tags) {
        try {
            if (item.tags.isNullOrBlank()) emptyList()
            else {
                val jsonArray = JSONArray(item.tags)
                List(jsonArray.length()) { jsonArray.getString(it) }
            }
        } catch (e: Exception) {
            emptyList<String>()
        }
    }
    
    // 侧滑删除状态
    val density = LocalDensity.current
    val revealWidthPx = with(density) { 80.dp.toPx() } // 增加一点宽度
    val swipeState = remember {
        androidx.compose.foundation.gestures.AnchoredDraggableState<MemoCardSwipeState>(
            initialValue = MemoCardSwipeState.Closed,
            anchors = DraggableAnchors {
                MemoCardSwipeState.Closed at 0f
                MemoCardSwipeState.Open at revealWidthPx
            },
            positionalThreshold = { distance: Float -> distance * 0.5f },
            velocityThreshold = { with(density) { 100.dp.toPx() } },
            snapAnimationSpec = androidx.compose.animation.core.spring(),
            decayAnimationSpec = androidx.compose.animation.core.exponentialDecay()
        )
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        // 背景删除按钮区域
        // 使用 alpha 避免在卡片关闭时透过半透明卡片看到红色背景
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { 
                    val offset = if (swipeState.offset.isNaN()) 0f else swipeState.offset
                    alpha = (offset / revealWidthPx).coerceIn(0f, 1f)
                }
                .clip(shape)
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(start = 16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        // 卡片主体
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .offset { 
                    val offset = if (swipeState.offset.isNaN()) 0f else swipeState.offset
                    IntOffset(offset.roundToInt(), 0) 
                }
                .anchoredDraggable(state = swipeState, orientation = Orientation.Horizontal),
            shape = shape,
            color = Color.White, // 纯白不透明
            shadowElevation = 4.dp // 适中阴影
        ) {
            Column(
                modifier = Modifier.padding(20.dp)
            ) {
                // 顶部：Emoji + 标题 + 时间
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // 左侧 Emoji 头像
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                color = Color(0xFFF7F8FA), // 极淡灰色背景
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.emoji ?: "📝",
                            fontSize = 24.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Text(
                        text = item.shortTitle ?: item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                
                // 标签展示
                if (tags.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        tags.take(3).forEach { tag ->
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
                
                // 隐藏内容预览，保持界面整洁
                /*
                Spacer(modifier = Modifier.height(12.dp))

                // 内容：支持更多行数显示
                Text(
                    text = item.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 24.sp,
                    maxLines = 4, // 限制显示的行数，避免太长
                    overflow = TextOverflow.Ellipsis
                )
                */
                
                Spacer(modifier = Modifier.height(8.dp))

                // 底部操作栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End, // 按钮靠右对齐
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 使用 IconButton 替代 TextButton 减小占用空间，避免重叠
                    IconButton(
                        onClick = { copyToClipboard(context, item.content) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService<ClipboardManager>() ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("PinMe", text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}
