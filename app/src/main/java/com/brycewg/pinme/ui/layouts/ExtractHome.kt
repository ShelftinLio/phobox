package com.brycewg.pinme.ui.layouts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateFormat
import android.util.Base64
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import com.brycewg.pinme.notification.UnifiedNotificationManager
import com.brycewg.pinme.ui.components.EditRecordDialog
import com.brycewg.pinme.ui.components.ExpandableFAB
import com.brycewg.pinme.ui.components.LocalAddRecordActions
import com.brycewg.pinme.ui.components.ManualAddDialog
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PAGE_SIZE = 10 // Increase page size for better scrolling

@Composable
fun ExtractHome(onItemClick: (ExtractEntity) -> Unit) {
    val context = LocalContext.current
    val dao = DatabaseProvider.dao()
    val scope = rememberCoroutineScope()
    val actions = LocalAddRecordActions.current

    // FAB 和对话框状态
    var fabExpanded by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ExtractEntity?>(null) }
    
    // 搜索状态
    var searchQuery by remember { mutableStateOf("") }

    val marketItems by dao.getAllMarketItemsFlow().collectAsState(initial = emptyList())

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
                // 如果有搜索词，这里其实应该在 DB 层做搜索，为了简单演示，先加载后过滤（实际生产应改为 DB 搜索）
                // 考虑到用户体验，这里暂时只做简单的内存过滤展示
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
            // 数据库有变化时刷新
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
    
    // 过滤列表：只显示 category="card"
    val filteredExtracts by remember(searchQuery) {
        derivedStateOf {
            val baseList = extracts.filter { it.category.equals("card", ignoreCase = true) }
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

    // 动态流体背景 (冷色调：蓝紫)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFF5F7FA), // 极浅蓝灰
                        Color(0xFFC3CFE2)  // 浅蓝灰
                    )
                )
            )
    ) {
        // 背景光晕 - 增强色彩
        Box(
            modifier = Modifier
                .size(350.dp)
                .offset((-80).dp, (-80).dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF667EEA).copy(alpha = 0.25f), Color.Transparent) // 皇家蓝
                    ),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(300.dp)
                .align(Alignment.BottomEnd)
                .offset(80.dp, 80.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF764BA2).copy(alpha = 0.25f), Color.Transparent) // 紫色
                    ),
                    shape = CircleShape
                )
        )
        // 中间补充一个光晕
        Box(
            modifier = Modifier
                .size(200.dp)
                .align(Alignment.CenterStart)
                .offset((-50).dp, 100.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF43E97B).copy(alpha = 0.15f), Color.Transparent) // 青色
                    ),
                    shape = CircleShape
                )
        )

        Column(modifier = Modifier.fillMaxSize()) {
            // 搜索栏区域 - 增强玻璃感
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索收藏内容...", color = Color.Black.copy(alpha = 0.4f)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.Black.copy(alpha = 0.4f)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White.copy(alpha = 0.4f), // 更透明
                        unfocusedContainerColor = Color.White.copy(alpha = 0.4f),
                        disabledContainerColor = Color.White.copy(alpha = 0.2f),
                        focusedIndicatorColor = Color.White.copy(alpha = 0.5f), // 白色边框
                        unfocusedIndicatorColor = Color.White.copy(alpha = 0.3f),
                        focusedTextColor = Color.Black.copy(alpha = 0.8f),
                        unfocusedTextColor = Color.Black.copy(alpha = 0.8f),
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
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (extracts.isEmpty() && !isLoading) {
                    item {
                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(32.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("暂无收藏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("点击右下角按钮添加新内容", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(filteredExtracts.toList(), key = { it.id }) { item ->
                        // 根据 title 匹配市场类型
                        val matchedMarketItem = marketItems.find { it.title == item.title }
                        // 优先使用 LLM 生成的 emoji，回退到类型预设的 emoji
                        val emoji = item.emoji ?: matchedMarketItem?.emoji
                        ExtractCard(
                            item = item,
                            emoji = emoji,
                            capsuleColor = matchedMarketItem?.capsuleColor,
                            onClick = { onItemClick(item) },
                            onEdit = { editingItem = item },
                            onDelete = {
                                // 如果删除的记录正在显示为通知则取消
                                UnifiedNotificationManager(context).cancelExtractNotificationIfExists(item.id)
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
                                } else {
                                    // 自动加载，或者保留按钮以防自动加载失败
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

        // 悬浮操作按钮
        ExpandableFAB(
            expanded = fabExpanded,
            onExpandChange = { fabExpanded = it },
            onManualClick = {
                fabExpanded = false
                showManualDialog = true
            },
            onImageClick = {
                fabExpanded = false
                actions?.onPickImage?.invoke()
            },
            onCameraClick = {
                fabExpanded = false
                actions?.onTakePhoto?.invoke()
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        )
    }

    // 手动添加对话框
    if (showManualDialog) {
        ManualAddDialog(
            onDismiss = { showManualDialog = false },
            onConfirm = { title, content, emoji ->
                actions?.onManualAdd?.invoke(title, content, emoji)
                showManualDialog = false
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

private enum class ExtractCardSwipeState {
    Closed,
    Open
}

@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
private fun ExtractCard(
    item: ExtractEntity,
    emoji: String?,
    capsuleColor: String?,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val time = DateFormat.format("MM-dd HH:mm", item.createdAtMillis).toString()
    val pinTimeText = DateFormat.format("HH:mm", item.createdAtMillis).toString()
    val shape = RoundedCornerShape(20.dp) // 更圆润的角
    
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
        androidx.compose.foundation.gestures.AnchoredDraggableState<ExtractCardSwipeState>(
            initialValue = ExtractCardSwipeState.Closed,
            anchors = DraggableAnchors {
                ExtractCardSwipeState.Closed at 0f
                ExtractCardSwipeState.Open at revealWidthPx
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

        // 卡片主体 - 纯色极简风格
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
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.Top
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
                        text = emoji ?: "📄",
                        fontSize = 24.sp
                    )
                }

                Spacer(modifier = Modifier.width(16.dp))

                // 右侧内容
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.shortTitle ?: item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }

                    // 标签展示
                    if (tags.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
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
                    Text(
                        text = item.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    */
                    
                    // 操作按钮行
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        IconButton(
                            onClick = { copyToClipboard(context, item.content) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "复制",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "编辑",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(
                            onClick = {
                                val notificationManager = UnifiedNotificationManager(context)
                                val isLive = notificationManager.isLiveCapsuleCustomizationAvailable()
                                // 解码二维码图片（如果有）
                                val qrBitmap = item.qrCodeBase64?.let { base64 ->
                                    try {
                                        val bytes = Base64.decode(base64, Base64.NO_WRAP)
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    } catch (e: Exception) {
                                        null
                                    }
                                }
                                notificationManager.showExtractNotification(
                                    title = item.title,
                                    content = item.content,
                                    timeText = pinTimeText,
                                    capsuleColor = capsuleColor,
                                    emoji = emoji,
                                    qrBitmap = qrBitmap,
                                    extractId = item.id
                                )
                                val toastText = if (isLive) "已挂到实况通知" else "已发送通知"
                                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Pin",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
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
