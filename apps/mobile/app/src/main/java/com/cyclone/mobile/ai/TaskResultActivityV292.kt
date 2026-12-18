package com.cyclone.mobile.ai

import com.cyclone.mobile.ui.CycloneIcons
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cyclone.mobile.ui.v32.CycloneBackRow
import com.cyclone.mobile.ui.v32.CycloneGlassSurface
import com.cyclone.mobile.ui.v32.CycloneLiquidTextAction
import com.cyclone.mobile.ui.v32.CycloneSpacing
import com.cyclone.mobile.ui.v32.cyclonePageInsets
import com.cyclone.mobile.ui.v32.ask.AskGlass
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TaskResultNotifierV292 {
    private const val CHANNEL_ID = "cyclone_ai_task_results_v292"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Cyclone AI task results",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Final results and decision timelines for Cyclone phone tasks"
                },
            )
        }
    }

    fun notify(context: Context, sessionId: String, ok: Boolean, result: String, consolidation: String?) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, TaskResultActivityV292::class.java)
            .putExtra(TaskResultActivityV292.EXTRA_SESSION_ID, sessionId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = consolidation?.takeIf(String::isNotBlank)?.take(180)
            ?: TracePrivacy.clean(result).take(180).ifBlank { if (ok) "Task completed." else "Task failed." }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(if (ok) "Cyclone task completed" else "Cyclone task failed")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n\nTap to inspect the decision and evidence timeline."))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        manager.notify(sessionId.hashCode(), notification)
    }
}

class TaskResultActivityV292 : ComponentActivity() {
    companion object {
        const val EXTRA_SESSION_ID = "cycloneAiTraceSessionId"
        const val EXTRA_EXPORT = "cycloneAiTraceExport"
    }

    private var exportSessionId: String? = null
    private val createDiagnosticDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val sessionId = exportSessionId
        exportSessionId = null
        if (uri == null || sessionId == null) return@registerForActivityResult
        val result = AgentRunDiagnosticV39.writeToUriDetailed(this, sessionId, uri)
        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AgentTraceRuntime.initialize(this)
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val exportImmediately = intent.getBooleanExtra(EXTRA_EXPORT, false)
        setContent {
            com.cyclone.mobile.ui.v32.CycloneV5StandaloneCanvas {
                TaskResultScreenV292(
                    sessionId = sessionId,
                    onClose = { finish() },
                    onDownload = { filename ->
                        exportSessionId = sessionId
                        createDiagnosticDocument.launch(filename)
                    },
                )
            }
        }

        if (exportImmediately && sessionId.isNotBlank()) {
            val session = AgentTraceRuntime.store.session(sessionId)
            exportSessionId = sessionId
            createDiagnosticDocument.launch(
                session?.let(AgentRunDiagnosticV39::suggestedFilename) ?: "Cyclone-run.txt",
            )
        }
    }
}

@Composable
private fun TaskResultScreenV292(sessionId: String, onClose: () -> Unit, onDownload: (String) -> Unit) {
    val session = AgentTraceRuntime.store.session(sessionId)
    val events = if (session == null) emptyList() else AgentTraceRuntime.store.events(session.id)
    TaskResultContentV292(sessionId, session, events, onClose, onDownload)
}

/** The Activity resolves the exact requested record; this screen never chooses a substitute run. */
@Composable
internal fun TaskResultContentV292(
    sessionId: String,
    session: AiTraceSession?,
    events: List<AiTraceEvent>,
    onClose: () -> Unit,
    onDownload: (String) -> Unit,
) {
    val visible = events.filter { it.kind != "MODEL" && it.kind != "OBSERVE" }
    val learning = visible.lastOrNull { it.kind == "LEARNING" || it.kind.startsWith("LEARNING_") }
    val lastCheck = visible.lastOrNull {
        it.kind == "VERIFICATION" && it.ok != null && it.displayText.isNotBlank()
    }
    var evidenceExpanded by rememberSaveable(sessionId) { mutableStateOf(false) }
    var diagnosticsExpanded by rememberSaveable(sessionId) { mutableStateOf(false) }
    Scaffold(containerColor = Color.Transparent) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = cyclonePageInsets(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "navigation") { CycloneBackRow("Back", onClose) }
            item(key = "title") { com.cyclone.mobile.ui.v32.CycloneV5PageHeading("Task result") }
            item(key = "result") { V4TraceOutcomeHeader(session) }
            if (session != null) {
                item(key = "evidence") {
                    TaskResultPanel {
                        ResultSectionTitle("Evidence")
                        if (visible.isEmpty()) {
                            ResultCaption("No timeline entries are available for this run.")
                        } else {
                            if (lastCheck != null) {
                                ResultCaption(if (lastCheck.ok == true) "Last check passed" else "Last check didn’t pass")
                                Text(lastCheck.displayText, style = MaterialTheme.typography.bodyMedium)
                            }
                            ResultDisclosure("Activity timeline", evidenceExpanded) {
                                evidenceExpanded = !evidenceExpanded
                            }
                        }
                    }
                }
                if (evidenceExpanded) {
                    items(visible, key = { "event:${it.id}" }) { event ->
                        TraceEventCardV292(event, session.status)
                    }
                }
                if (learning != null) {
                    item(key = "learning") {
                        TaskResultPanel {
                            Row(horizontalArrangement = Arrangement.spacedBy(CycloneSpacing.Small), verticalAlignment = Alignment.CenterVertically) {
                                Icon(CycloneIcons.Memory, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                ResultSectionTitle("Learning record", Modifier.weight(1f))
                            }
                            Text(learning.displayText, style = MaterialTheme.typography.bodyMedium)
                            learning.detail?.takeIf(String::isNotBlank)?.let { ResultCaption(it) }
                        }
                    }
                }
                item(key = "diagnostics") {
                    TaskResultPanel {
                        ResultSectionTitle("Run diagnostics")
                        ResultDisclosure("Diagnostic details", diagnosticsExpanded) {
                            diagnosticsExpanded = !diagnosticsExpanded
                        }
                        if (diagnosticsExpanded) {
                            val metrics = AgentRunDiagnosticV39.metrics(events)
                            val liveTurns = maxOf(
                                session.decisions,
                                events.count { it.kind == "PLAN" && it.code == "model.page_decision" },
                            )
                            ResultCaption(
                                listOf("$liveTurns turns", "${metrics.toolCalls} tools", "${metrics.failures} failures", "${metrics.recoveries} recovery events").joinToString(" · "),
                            )
                            ResultCaption("The log shows observed screens, decisions, requested tools, Android results, checks and recovery. It excludes private reasoning and secrets.")
                        }
                        CycloneLiquidTextAction(
                            label = "Download diagnostic log",
                            onClick = { onDownload(AgentRunDiagnosticV39.suggestedFilename(session)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultSectionTitle(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ResultCaption(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ResultDisclosure(label: String, expanded: Boolean, onClick: () -> Unit) {
    TextButton(
        modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        onClick = onClick,
    ) {
        Text(if (expanded) "Hide ${label.lowercase(Locale.ROOT)}" else "Show ${label.lowercase(Locale.ROOT)}")
    }
}

@Composable
private fun TaskResultPanel(content: @Composable () -> Unit) {
    CycloneGlassSurface(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(CycloneSpacing.Content),
            verticalArrangement = Arrangement.spacedBy(CycloneSpacing.Small),
        ) { content() }
    }
}

/** Consumer result presentation, separate from the detailed diagnostic timeline and export. */
@Composable
internal fun V4TraceOutcomeHeader(session: AiTraceSession?) {
    val kind = V4TraceOutcomeCopy.kind(session?.status)
    val tint = when (kind) {
        V4TraceOutcomeKind.COMPLETE -> AskGlass.Done
        V4TraceOutcomeKind.ACTIVE -> MaterialTheme.colorScheme.primary
        V4TraceOutcomeKind.FAILED -> AskGlass.Problem
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    TaskResultPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CycloneSpacing.Small)) {
            when (kind) {
                V4TraceOutcomeKind.COMPLETE -> Icon(CycloneIcons.CheckCircle, null, modifier = Modifier.size(22.dp), tint = tint)
                V4TraceOutcomeKind.ACTIVE -> Icon(CycloneIcons.AutoAwesome, null, modifier = Modifier.size(22.dp), tint = tint)
                V4TraceOutcomeKind.FAILED -> Icon(CycloneIcons.Error, null, modifier = Modifier.size(22.dp), tint = tint)
                else -> Unit
            }
            Text(
                V4TraceOutcomeCopy.title(session?.status),
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        val recordedResult = session?.result?.takeIf(String::isNotBlank)
        if (recordedResult != null) Text(recordedResult, style = MaterialTheme.typography.bodyLarge)
        V4TraceOutcomeCopy.context(session?.status, recordedResult != null)?.let { ResultCaption(it) }
        session?.goal?.takeIf(String::isNotBlank)?.let { ResultCaption("Requested task: $it") }
        session?.endedAt?.let { ResultCaption("Ended ${formatTraceTime(it)}") }
    }
}

@Composable
private fun TraceEventCardV292(event: AiTraceEvent, sessionStatus: String) {
    val indicator = when (event.ok) {
        true -> AskGlass.Done
        false -> AskGlass.Problem
        null -> MaterialTheme.colorScheme.primary
    }
    val title = when (event.kind) {
        "PAGE" -> "UI understood"
        "BRAIN" -> "Brain recall"
        "MODEL_CONTEXT" -> "Model saw"
        "MODEL_DECISION", "DECISION" -> "Model decision"
        "TOOL_REQUESTED", "ACTION_REQUESTED" -> "Tool requested"
        "TOOL_RESULT", "ANDROID_EXECUTION" -> "Tool result"
        "REPLAY" -> "Learned route"
        "RESULT", "VERIFICATION" -> V4TraceOutcomeCopy.eventHeading(event.kind, event.ok, sessionStatus)
        "RECOVERY", "RECOVERY_SELECTED" -> "Recovery"
        "FREE_MODE_ENTER" -> "Free mode"
        "FREE_MODE_EXIT" -> "Structured mode"
        "VISION", "VISION_ESCALATION" -> "Visual check"
        "BOUNDARY", "GATE" -> "Approval check"
        "GATE_SUSPEND" -> "Waiting for you"
        "GATE_RESUME" -> "Resumed"
        "LEARNING", "LEARNING_ACCEPTED", "LEARNING_REJECTED" -> "Learning"
        "DONE" -> "Completed"
        "STOPPED" -> V4TraceOutcomeCopy.eventHeading(event.kind, event.ok, sessionStatus)
        else -> event.kind.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    }
    CycloneGlassSurface(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(CycloneSpacing.Content), horizontalArrangement = Arrangement.spacedBy(CycloneSpacing.Small), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 6.dp).size(7.dp).background(indicator, CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CycloneSpacing.Small)) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(formatTraceClock(event.timestampMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(event.displayText, style = MaterialTheme.typography.bodyMedium)
                event.code?.takeIf { it.isNotBlank() && event.ok == false }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                event.detail?.takeIf { it.isNotBlank() && event.kind in DETAIL_KINDS }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val DETAIL_KINDS = setOf(
    "MODEL_CONTEXT", "MODEL_DECISION", "TOOL_REQUESTED", "ACTION_REQUESTED", "TOOL_RESULT", "ANDROID_EXECUTION", "VERIFICATION",
    "RECOVERY", "RECOVERY_SELECTED", "FREE_MODE_ENTER", "FREE_MODE_EXIT", "BOUNDARY", "GATE", "GATE_SUSPEND", "LEARNING", "LEARNING_ACCEPTED",
    "LEARNING_REJECTED", "RESULT",
)

private fun formatTraceTime(time: Long) = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date(time))
private fun formatTraceClock(time: Long) = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(time))
