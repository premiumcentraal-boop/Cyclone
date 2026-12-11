package com.cyclone.mobile.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import com.cyclone.mobile.ui.v32.CycloneSignatureCard
import com.cyclone.mobile.ui.v32.taskVisualState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.DeviceState
import com.cyclone.mobile.runtime.background.TaskFollowUpAction
import com.cyclone.mobile.runtime.background.TaskPhase
import com.cyclone.mobile.runtime.background.TaskPresentationProjector
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.runtime.background.WorkspaceTasks
import com.cyclone.mobile.ui.v32.CycloneCollapsedAskPill
import com.cyclone.mobile.ui.v32.CycloneTaskStatusPill
import com.cyclone.mobile.ui.v32.CycloneTaskVisualState

/**
 * The host app stays visually primary while Cyclone works.
 *
 * Background work is one compact, tappable status ribbon. Tapping it expands the normal Ask
 * Cyclone surface with full task controls. Human handoff keeps one explicit continuation button.
 * Terminal results never render here; BackgroundGlassPolicy hands those to notification/history.
 */
@Composable
fun BackgroundTaskGlass(task: WorkspaceTaskUi, onAsk: () -> Unit) {
    val outsideCyclone = DeviceState.currentPackage != "com.cyclone.mobile"
    // Both looks light their rims from the phone's tilt, as the run's own overlay does.
    com.cyclone.mobile.ui.overlay.glass.FollowPhoneLight()
    // With Glass chosen, a run the overlay shows while it is otherwise idle wears the same Glass working card as the
    // run's own overlay and the app (it used to swap to this older ribbon, so the look flipped mid-run). A handover
    // or other owner step keeps the ribbon below with its explicit buttons.
    val glassRoute = if (com.cyclone.mobile.ui.overlay.water.waterSelected()) SideRoutes.from(task, null) else null
    if (glassRoute != null) {
        var folded by androidx.compose.runtime.remember(task.taskId) { androidx.compose.runtime.mutableStateOf(false) }
        Box(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = OverlayChromeContract.COMPOSER_BOTTOM_GAP_DP.dp),
        ) {
            ActiveSideCard(task, glassRoute, folded, { folded = !folded }, overlay = true,
                current = { com.cyclone.mobile.owner.OwnerMomentsRuntime.current() == null })
        }
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = OverlayChromeContract.COMPOSER_BOTTOM_GAP_DP.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (outsideCyclone && task.phase == TaskPhase.HUMAN) {
            HumanTakeoverRibbon(task)
        } else if (task.working) {
            // Classic keeps the Alpha 5 working card on screen while the run works; its collapse button folds it into
            // the ribbon, and a tap on the ribbon opens the card again.
            var folded by androidx.compose.runtime.remember(task.taskId) { androidx.compose.runtime.mutableStateOf(false) }
            if (folded) BackgroundTaskRibbon(task) { folded = false }
            else Box(Modifier.padding(horizontal = 4.dp)) { OverlayWorkCard(task) { folded = true } }
        } else {
            BackgroundTaskRibbon(task, onAsk)
        }
    }
}

@Composable
private fun BackgroundTaskRibbon(task: WorkspaceTaskUi, onAsk: () -> Unit) {
    val snapshot = TaskPresentationProjector.project(task)
    val taskLabel = snapshot.currentMilestone ?: snapshot.title
    CycloneSignatureCard(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onAsk)
            .semantics { contentDescription = "View progress: $taskLabel" },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    snapshot.destinationChain ?: "Cyclone",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    taskLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CycloneTaskStatusPill(task.taskVisualState())
        }
    }
}

@Composable
private fun HumanTakeoverRibbon(task: WorkspaceTaskUi) {
    val context = LocalContext.current
    val snapshot = TaskPresentationProjector.project(task)
    // Alpha.134: Lite snaps to the new size (one resize); Full eases it.
    CycloneSignatureCard(modifier = Modifier.fillMaxWidth().then(if (OverlayLite.active) Modifier else Modifier.animateContentSize())) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Cyclone", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    CycloneTaskStatusPill(CycloneTaskVisualState.ACTION_NEEDED)
                }
                Text(
                    snapshot.supportingCopy ?: "Finish in ${task.app}, then continue Cyclone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (TaskFollowUpAction.AUTOFILL in snapshot.followUps) {
                Button(
                    onClick = { WorkspaceTasks.command(context, task, "autofill") },
                    modifier = Modifier.heightIn(min = 44.dp).semantics {
                        contentDescription = "Autofill sign-in for ${task.app}"
                    },
                    shape = RoundedCornerShape(15.dp),
                ) { Text("Autofill") }
            }
            Button(
                onClick = { WorkspaceTasks.command(context, task, "resume") },
                enabled = TaskFollowUpAction.CONTINUE in snapshot.followUps,
                modifier = Modifier.heightIn(min = 44.dp).semantics {
                    contentDescription = "I'm done, continue with Cyclone"
                },
                shape = RoundedCornerShape(15.dp),
            ) { Text("I'm Done") }
        }
    }
}
