package com.cyclone.mobile.infrastructure.v31

import android.content.Context
import com.cyclone.mobile.ai.AgentTraceRuntime
import com.cyclone.mobile.ai.OpenRouterModelPresets
import com.cyclone.mobile.applearner.AppLearnerRuntime
import com.cyclone.mobile.applearner.PageAwarenessRuntime
import com.cyclone.mobile.automation.AutomationRuntime
import com.cyclone.mobile.brain.AdaptiveBrainRuntime
import com.cyclone.mobile.brain.BrainChatRuntime
import com.cyclone.mobile.brain.CycloneBrainRuntime
import com.cyclone.mobile.guided.RoutineTeachingRuntime
import com.cyclone.mobile.runtime.safe.SafeStartupGate
import com.cyclone.mobile.skills.SkillRuntime
import com.mobilerun.portal.diagnostics.CycloneProcessDiagnostics

/**
 * The stores and the policy an action needs. Opening Cyclone runs this, and so does the first action of a paired PC after
 * Android restarted the process (an update, a reboot, low memory): the link comes back by itself, and without this the PC
 * could look but every action was refused until the owner opened Cyclone. It grants nothing: the same policy judges each action.
 */
object CycloneProductStart {
    /** Every step is safe to repeat. Throws while a restore choice is still open. */
    @Synchronized
    fun run(context: Context) {
        check(!SafeStartupGate.blocked) { "Safe recovery must finish before the regular runtime opens" }
        val app = context.applicationContext
        AutomationRuntime.initialize(app)
        AppLearnerRuntime.initialize(app)
        SkillRuntime.initialize(app)
        PageAwarenessRuntime.initialize(app)
        AgentTraceRuntime.initialize(app)
        CycloneBrainRuntime.initialize(app)
        AdaptiveBrainRuntime.initialize(app)
        BrainChatRuntime.initialize(app)
        RoutineTeachingRuntime.initialize(app)
        migrateModelDefault(app)
        migrateCanonicalLearning(app)

        val v31 = CycloneV31Runtime.initialize(app)
        CycloneV31ProductIntegration.install(app, v31)
        CycloneV31ProductIntegration.finalizeStartupWhenReady(v31)
    }

    /** For the PC's way in. When it fails, nothing is bound and actions stay refused. */
    fun ensure(context: Context) {
        runCatching { run(context) }.onFailure { failure ->
            runCatching { CycloneProcessDiagnostics.recordNonFatal(context.applicationContext, "gateway.runtime.initialize", failure) }
        }
    }

    private fun migrateModelDefault(app: Context) {
        val prefs = app.getSharedPreferences("cyclone_ai", Context.MODE_PRIVATE)
        if (prefs.getBoolean("model_default_migrated", false)) return
        val selected = prefs.getString("openrouter_model", null)
        if (selected.isNullOrBlank()) prefs.edit().putString("openrouter_model", OpenRouterModelPresets.DEFAULT.id).apply()
        prefs.edit().putBoolean("model_default_migrated", true).apply()
    }

    /** Keep one canonical post-mission consolidator and disable the old optional duplicate worker. */
    private fun migrateCanonicalLearning(app: Context) {
        val prefs = app.getSharedPreferences("cyclone_ai", Context.MODE_PRIVATE)
        if (prefs.getBoolean("v292_learning_migrated", false)) return
        prefs.edit()
            .putBoolean("cloud_brain_refinement", false)
            .putBoolean("v292_learning_migrated", true)
            .apply()
    }
}
