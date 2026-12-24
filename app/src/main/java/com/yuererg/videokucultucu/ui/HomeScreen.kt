package com.yuererg.videokucultucu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.Tab
import com.yuererg.videokucultucu.core.Job

@Composable
fun HomeScreen(
    model: AppViewModel, libraryState: LazyListState, historyState: LazyListState,
    jobs: List<Job>, partial: Boolean, onAskFull: () -> Unit,
) {
    BackHandler(model.tab == Tab.HISTORY) { model.tab = Tab.LIBRARY }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (model.tab) {
                Tab.LIBRARY -> LibraryScreen(model, libraryState, partial, onAskFull)
                Tab.HISTORY -> HistoryScreen(model, historyState)
            }
            JobsBar(jobs, Modifier.align(Alignment.BottomCenter), model::openJobs)
        }
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Tab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = model.tab == tab,
                    onClick = { model.tab = tab },
                    icon = {
                        Icon(
                            painterResource(if (tab == Tab.LIBRARY) R.drawable.ic_library else R.drawable.ic_compress),
                            null, Modifier.size(24.dp),
                        )
                    },
                    label = { Text(tab.title, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}
