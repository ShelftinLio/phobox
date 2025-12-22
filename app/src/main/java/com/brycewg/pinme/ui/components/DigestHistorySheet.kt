package com.brycewg.pinme.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.pinme.db.DatabaseProvider
import com.brycewg.pinme.db.ExtractEntity

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DigestHistorySheet(
    onDismiss: () -> Unit,
    onItemClick: (ExtractEntity) -> Unit
) {
    val context = LocalContext.current
    val dao = DatabaseProvider.dao()
    val history by dao.getAllDailyDigestsFlow().collectAsState(initial = emptyList())
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Calendar state
    // Check if we are on Android O+ for java.time support
    val isOreoOrAbove = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFF7F7F7),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        if (isOreoOrAbove) {
            DigestHistoryContentOreo(history, onItemClick, onDismiss)
        } else {
            // Fallback for older devices: just the list
            DigestHistoryListOnly(history, onItemClick, onDismiss)
        }
    }
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
@Composable
fun DigestHistoryContentOreo(
    history: List<ExtractEntity>,
    onItemClick: (ExtractEntity) -> Unit,
    onDismiss: () -> Unit
) {
    // Map history to LocalDate
    val digestMap = remember(history) {
        history.associateBy { 
            Instant.ofEpochMilli(it.createdAtMillis)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
        }
    }

    var currentMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    
    // Filter history based on selected date or current month
    val displayHistory by remember(history, selectedDate, currentMonth) {
        derivedStateOf {
            if (selectedDate != null) {
                // Show only selected day's digest
                val digest = digestMap[selectedDate]
                if (digest != null) listOf(digest) else emptyList()
            } else {
                // Show all digests for the current month
                history.filter { 
                    val date = Instant.ofEpochMilli(it.createdAtMillis)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate()
                    YearMonth.from(date) == currentMonth
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .navigationBarsPadding()
    ) {
        Text(
            text = "记忆日历",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )
        
        // Calendar
        CalendarHeader(
            currentMonth = currentMonth,
            onPreviousMonth = { currentMonth = currentMonth.minusMonths(1) },
            onNextMonth = { currentMonth = currentMonth.plusMonths(1) }
        )
        
        MonthCalendar(
            currentMonth = currentMonth,
            selectedDate = selectedDate,
            digestMap = digestMap,
            onDateSelected = { date ->
                selectedDate = if (selectedDate == date) null else date
            }
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp), color = Color.LightGray.copy(alpha = 0.5f))

        // List
        if (displayHistory.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                contentAlignment = Alignment.Center
            ) {
                if (selectedDate != null) {
                    Text(
                        text = "这一天没有留下记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.Gray
                    )
                } else {
                    Text(
                        text = "本月暂无简报",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.Gray
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.heightIn(max = 300.dp) // Limit list height inside bottom sheet
            ) {
                items(displayHistory) { item ->
                    DigestHistoryItem(item = item, onClick = {
                        onItemClick(item)
                        onDismiss()
                    })
                }
            }
        }
    }
}

@Composable
fun DigestHistoryListOnly(
    history: List<ExtractEntity>,
    onItemClick: (ExtractEntity) -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .navigationBarsPadding()
    ) {
        Text(
            text = "往期简报",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )

        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无历史记录",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.Gray
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(history) { item ->
                    DigestHistoryItem(item = item, onClick = {
                        onItemClick(item)
                        onDismiss()
                    })
                }
            }
        }
    }
}

@Composable
fun DigestHistoryItem(item: ExtractEntity, onClick: () -> Unit) {
    val date = DateFormat.format("yyyy-MM-dd", item.createdAtMillis).toString()
    
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        color = Color(0xFFF0F2F5),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.emoji ?: "📅",
                    fontSize = 24.sp
                )
            }
            
            Spacer(modifier = Modifier.width(16.dp))
            
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = date,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = item.summary ?: item.content,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}