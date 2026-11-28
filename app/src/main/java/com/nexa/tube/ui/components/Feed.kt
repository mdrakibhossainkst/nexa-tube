package com.nexa.tube.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nexa.tube.util.tr
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 1.0.5 infinite scroll: calls [onLoadMore] whenever the last visible row is within [threshold]
 * rows of the end of the list — also again after new rows arrived while still near the end.
 */
@Composable
fun LoadMoreOnScroll(state: LazyListState, threshold: Int = 6, onLoadMore: () -> Unit) {
    val callback by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state) {
        snapshotFlow {
            val info = state.layoutInfo
            val total = info.totalItemsCount
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            Pair(total > 0 && last >= total - 1 - threshold, total)
        }.distinctUntilChanged().collect { (near, _) -> if (near) callback() }
    }
}

/** Bottom row of an endless feed: a small spinner while loading, or a retry row after an error. */
@Composable
fun FeedFooter(loading: Boolean, error: String?, onRetry: () -> Unit) {
    when {
        loading -> Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.primary)
        }
        error != null -> Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRetry) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
        }
        else -> Spacer(Modifier.height(8.dp))
    }
}
