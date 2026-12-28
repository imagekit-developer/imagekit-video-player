package io.imagekit.videoanalyticsdemo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceListScreen(settings: DemoSettings, onPlay: (VideoSource) -> Unit, onSettings: () -> Unit, onOpenLog: () -> Unit) {
    var customUrl by remember { mutableStateOf("") }
    Column {
        TopAppBar(
            title = { Text("IK Analytics Demo") },
            actions = {
                TextButton(onClick = onOpenLog) { Text("Log") }
                TextButton(onClick = onSettings) { Text("Settings") }
            },
        )
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Integration", Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (integration in Integration.entries) {
                    FilterChip(
                        selected = settings.integration == integration,
                        onClick = {
                            settings.integration = integration
                            settings.save()
                        },
                        label = { Text(integration.label) },
                    )
                }
            }
            for (source in VideoSource.presets) {
                ListItem(
                    headlineContent = { Text(source.title) },
                    supportingContent = { Text(source.subtitle) },
                    modifier = Modifier.clickable { onPlay(source) },
                )
                HorizontalDivider()
            }
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(customUrl, { customUrl = it }, Modifier.weight(1f), label = { Text("Custom URL") }, singleLine = true)
                val custom = VideoSource.custom(customUrl)
                TextButton(onClick = { custom?.let(onPlay) }, enabled = custom != null) { Text("Play") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: DemoSettings, onBack: () -> Unit) {
    Column {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                TextButton(onClick = {
                    settings.save()
                    onBack()
                }) { Text("Done") }
            },
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Changes apply to the next video opened.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(settings.imagekitId, { settings.imagekitId = it }, Modifier.fillMaxWidth(), label = { Text("ImageKit id") })
            Text("Ingest", style = MaterialTheme.typography.titleSmall)
            for (environment in IngestEnvironment.entries) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { settings.ingestEnvironment = environment }) {
                    RadioButton(settings.ingestEnvironment == environment, { settings.ingestEnvironment = environment })
                    Text(environment.label)
                }
            }
            if (settings.ingestEnvironment == IngestEnvironment.CUSTOM) {
                OutlinedTextField(
                    settings.customIngestUrl,
                    { settings.customIngestUrl = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Custom ingest URL") },
                )
            }
            Text("Sends to ${settings.ingestUrl ?: "production (SDK default)"}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(settings.userId, { settings.userId = it }, Modifier.fillMaxWidth(), label = { Text("User id") })
            Text("Custom dimensions (kept only if the slot is registered in the dashboard)", style = MaterialTheme.typography.titleSmall)
            settings.customDimensions.forEachIndexed { i, value ->
                OutlinedTextField(
                    value,
                    { new -> settings.customDimensions = settings.customDimensions.toMutableList().also { it[i] = new } },
                    Modifier.fillMaxWidth(),
                    label = { Text("cd_${i + 1}") },
                    singleLine = true,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Debug logging (every event and beacon)", Modifier.weight(1f))
                Switch(settings.debug, { settings.debug = it })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventLogScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Event log") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            actions = { TextButton(onClick = EventLog::clear) { Text("Clear") } },
        )
        EventLogList(Modifier.weight(1f))
    }
}

/** Newest at the bottom, followed as lines arrive. Tap a line for its full text (an event's fields). */
@Composable
fun EventLogList(modifier: Modifier = Modifier) {
    val lines = EventLog.lines
    val state = rememberLazyListState()
    var shown by remember { mutableStateOf<LogLine?>(null) }
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) state.scrollToItem(lines.size - 1)
    }
    LazyColumn(modifier.fillMaxWidth(), state = state) {
        items(lines) { line ->
            Text(
                "${line.time.substringAfter(' ').ifEmpty { line.time }}  ${line.summary}",
                color = if (line.level == 'W' || line.level == 'E') Color(0xFFB3261E) else Color.Unspecified,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().clickable { shown = line }.padding(horizontal = 12.dp, vertical = 3.dp),
            )
        }
    }
    shown?.let { line ->
        AlertDialog(
            onDismissRequest = { shown = null },
            confirmButton = { Button(onClick = { shown = null }) { Text("Close") } },
            title = { Text(line.summary.substringBefore(':')) },
            text = {
                Text(
                    line.message,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
        )
    }
}
