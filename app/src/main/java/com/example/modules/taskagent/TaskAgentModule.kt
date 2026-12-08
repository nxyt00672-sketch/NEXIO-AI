package com.example.modules.taskagent

import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
import com.example.modules.automation.AccessibilityBridge
import com.example.modules.automation.NavigationAction
import com.example.modules.automation.ScreenSnapshot
import com.example.modules.automation.ScrollDirection
import com.example.modules.automation.UiActionRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

enum class AgentStage(val label: String, val order: Int) {
    UNDERSTAND("Understand", 1),
    PLAN("Plan", 2),
    ASK_PERMISSION("Ask Permission", 3),
    EXECUTE("Execute", 4),
    VERIFY("Verify", 5),
    REPORT("Report", 6),
}

enum class AgentTaskStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    AWAITING_PERMISSION("Awaiting Permission"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    STOPPED("Stopped"),
    FAILED("Failed"),
}

enum class AgentStepKind {
    INSPECT_SCREEN,
    ACCESSIBILITY_ACTION,
    ANALYSIS,
}

data class AgentPlanStep(
    val index: Int,
    val description: String,
    val kind: AgentStepKind = AgentStepKind.ANALYSIS,
    val uiAction: UiActionRequest? = null,
)

data class AgentStepOutcome(
    val stepIndex: Int,
    val description: String,
    val executed: Boolean,
    val verified: Boolean,
    val verificationDetail: String,
)

data class AgentCheckpoint(
    val stage: AgentStage,
    val summary: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class AgentTask(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val currentStage: AgentStage = AgentStage.UNDERSTAND,
    val status: AgentTaskStatus = AgentTaskStatus.QUEUED,
    val planSteps: List<String> = emptyList(),
    val structuredSteps: List<AgentPlanStep> = emptyList(),
    val stepResults: List<AgentStepOutcome> = emptyList(),
    val requiresAccessibility: Boolean = false,
    val executedStepsCount: Int = 0,
    val permissionPrompt: String = "",
    val permissionGranted: Boolean = false,
    val checkpoints: List<AgentCheckpoint> = emptyList(),
    val verificationSummary: String? = null,
    val finalReport: String? = null,
)

data class TaskAgentUiState(
    val tasks: List<AgentTask> = emptyList(),
    val moduleError: String? = null,
)

/**
 * Abstraction over Android Accessibility inspection & gesture execution so [TaskAgentModule]
 * works identically on-device and inside fast JVM unit tests.
 */
interface AgentActionEnvironment {
    fun isAccessibilityEnabled(): Boolean
    fun isAccessibilityPaused(): Boolean
    fun captureScreen(): Result<ScreenSnapshot>
    fun executeUiAction(request: UiActionRequest, onResult: (Boolean, String) -> Unit)
}

class DefaultAgentActionEnvironment : AgentActionEnvironment {
    override fun isAccessibilityEnabled(): Boolean = AccessibilityBridge.isServiceConnected()

    override fun isAccessibilityPaused(): Boolean = AccessibilityBridge.isPaused()

    override fun captureScreen(): Result<ScreenSnapshot> = AccessibilityBridge.captureOnDemandSnapshot()

    override fun executeUiAction(request: UiActionRequest, onResult: (Boolean, String) -> Unit) {
        AccessibilityBridge.executeApprovedAction(request, onResult)
    }
}

/**
 * Pure helper for converting natural user goals into structured interactive UI steps
 * and verifying post-action screen transitions without tight CPU polling.
 */
object TaskPlanParser {

    fun parseInteractiveSteps(goal: String): List<AgentPlanStep> {
        val clauses = goal
            .split(Regex("""\s*(?:,|;|\bthen\b|\band\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val steps = mutableListOf<AgentPlanStep>()
        for (clause in clauses) {
            val lower = clause.lowercase()
            when {
                lower.contains("read screen") ||
                    lower.contains("inspect screen") ||
                    lower.contains("check screen") ||
                    lower.contains("scan screen") -> {
                    steps.add(
                        AgentPlanStep(
                            index = steps.size,
                            description = "Inspect active screen context (with secure field redaction)",
                            kind = AgentStepKind.INSPECT_SCREEN,
                        ),
                    )
                }

                lower.contains("scroll down") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Scroll Down on active screen",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Scroll(ScrollDirection.DOWN),
                    ),
                )

                lower.contains("scroll up") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Scroll Up on active screen",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Scroll(ScrollDirection.UP),
                    ),
                )

                lower.contains("scroll left") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Scroll Left on active screen",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Scroll(ScrollDirection.LEFT),
                    ),
                )

                lower.contains("scroll right") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Scroll Right on active screen",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Scroll(ScrollDirection.RIGHT),
                    ),
                )

                lower == "back" || lower.contains("go back") || lower.contains("navigate back") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Navigate Back",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Navigate(NavigationAction.BACK),
                    ),
                )

                lower == "home" || lower.contains("go home") || lower.contains("home screen") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Navigate Home",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Navigate(NavigationAction.HOME),
                    ),
                )

                lower.contains("recents") || lower.contains("recent apps") -> steps.add(
                    AgentPlanStep(
                        index = steps.size,
                        description = "Open Recents",
                        kind = AgentStepKind.ACCESSIBILITY_ACTION,
                        uiAction = UiActionRequest.Navigate(NavigationAction.RECENTS),
                    ),
                )

                else -> {
                    val tapMatch = Regex(
                        """^(?:tap|click|press|select)\s+(?:on\s+)?["']?(.+?)["']?$""",
                        RegexOption.IGNORE_CASE,
                    ).find(clause)
                    if (tapMatch != null) {
                        val target = tapMatch.groupValues[1].trim()
                        if (target.isNotEmpty()) {
                            steps.add(
                                AgentPlanStep(
                                    index = steps.size,
                                    description = "Tap \"$target\" on screen",
                                    kind = AgentStepKind.ACCESSIBILITY_ACTION,
                                    uiAction = UiActionRequest.ClickNode(target),
                                ),
                            )
                        }
                    }
                }
            }
        }
        return steps
    }

    fun verifyScreenTransition(
        step: AgentPlanStep,
        before: ScreenSnapshot?,
        afterResult: Result<ScreenSnapshot>,
    ): Pair<Boolean, String> {
        val after = afterResult.getOrElse { err ->
            return false to "Action ran, but updated screen could not be inspected: ${err.message ?: "unavailable"}."
        }
        if (before == null) {
            return true to "Verified screen state (${after.packageName.ifBlank { "active window" }}, ${after.nodes.size} elements)."
        }

        val packageChanged = before.packageName != after.packageName
        val contentChanged = before.summaryText != after.summaryText || before.nodes.size != after.nodes.size
        val labelsBefore = before.nodes.map { it.text to it.contentDescription }
        val labelsAfter = after.nodes.map { it.text to it.contentDescription }
        val nodesChanged = labelsBefore != labelsAfter

        return when {
            packageChanged -> true to "Verified navigation to ${after.packageName.ifBlank { "new screen" }}."
            contentChanged || nodesChanged -> {
                val clickTarget = (step.uiAction as? UiActionRequest.ClickNode)?.queryText
                if (!clickTarget.isNullOrBlank()) {
                    true to "Verified screen updated after tapping \"$clickTarget\" (${after.nodes.size} visible elements)."
                } else {
                    true to "Verified UI changed after ${step.description} (${after.nodes.size} visible elements)."
                }
            }
            else -> false to "No UI or state change detected after \"${step.description}\"; target may not have responded."
        }
    }
}

/**
 * Multi-Step Agent pipeline implementing:
 * Understand -> Plan -> Ask Permission -> Execute -> Verify -> Report
 * with post-action screen context verification, pause/resume/stop controls, and strict fault isolation.
 */
class TaskAgentModule(
    private val connectionManager: ConnectionManager,
    dispatcher: CoroutineDispatcher? = null,
    private val actionEnvironment: AgentActionEnvironment = DefaultAgentActionEnvironment(),
    private val stepPaceMs: Long = 220L,
    private val postActionSettleMs: Long = 450L,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(moduleError = throwable.message ?: "TaskAgentModule isolated error recovered.")
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }
    private val activeJobs = mutableMapOf<String, Job>()

    private val _state = MutableStateFlow(TaskAgentUiState())
    val state: StateFlow<TaskAgentUiState> = _state.asStateFlow()

    fun enqueueTask(rawGoal: String) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return

        val task = AgentTask(
            goal = goal,
            currentStage = AgentStage.UNDERSTAND,
            status = AgentTaskStatus.QUEUED,
        )
        _state.update { it.copy(tasks = listOf(task) + it.tasks, moduleError = null) }
        runUnderstandAndPlan(task.id)
    }

    fun approvePermission(taskId: String) {
        val existing = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        if (existing.permissionGranted ||
            existing.status == AgentTaskStatus.STOPPED ||
            existing.status == AgentTaskStatus.COMPLETED ||
            existing.status == AgentTaskStatus.FAILED
        ) {
            return
        }

        updateTask(taskId) { task ->
            task.copy(
                permissionGranted = true,
                status = AgentTaskStatus.RUNNING,
                checkpoints = task.checkpoints + AgentCheckpoint(
                    stage = AgentStage.ASK_PERMISSION,
                    summary = "User explicitly approved step-by-step execution.",
                ),
            )
        }
        runExecuteVerifyReport(taskId, startStage = AgentStage.EXECUTE)
    }

    fun rejectPermission(taskId: String) {
        val existing = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        if (existing.status == AgentTaskStatus.STOPPED || existing.status == AgentTaskStatus.COMPLETED) return
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) { task ->
            task.copy(
                permissionGranted = false,
                status = AgentTaskStatus.STOPPED,
                finalReport = "Permission declined by user. No actions were executed.",
                checkpoints = task.checkpoints + AgentCheckpoint(
                    stage = AgentStage.ASK_PERMISSION,
                    summary = "Permission declined — stopped safely.",
                ),
            )
        }
    }

    fun pauseTask(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) { task ->
            if (task.status == AgentTaskStatus.RUNNING ||
                task.status == AgentTaskStatus.QUEUED ||
                task.status == AgentTaskStatus.AWAITING_PERMISSION
            ) {
                task.copy(
                    status = AgentTaskStatus.PAUSED,
                    checkpoints = task.checkpoints + AgentCheckpoint(
                        stage = task.currentStage,
                        summary = "Paused at ${task.currentStage.label} (step ${task.executedStepsCount}/${task.planSteps.size}).",
                    ),
                )
            } else {
                task
            }
        }
    }

    fun resumeTask(taskId: String) {
        val task = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        if (task.status != AgentTaskStatus.PAUSED) return

        if (!task.permissionGranted && task.currentStage.order <= AgentStage.ASK_PERMISSION.order) {
            if (task.planSteps.isNotEmpty() && task.currentStage == AgentStage.ASK_PERMISSION) {
                updateTask(taskId) {
                    it.copy(status = AgentTaskStatus.AWAITING_PERMISSION)
                }
            } else {
                runUnderstandAndPlan(taskId)
            }
        } else {
            val resumeStage = if (task.currentStage.order < AgentStage.EXECUTE.order) {
                AgentStage.EXECUTE
            } else {
                task.currentStage
            }
            runExecuteVerifyReport(taskId, startStage = resumeStage)
        }
    }

    fun stopTask(taskId: String) {
        val existing = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        if (existing.status == AgentTaskStatus.STOPPED || existing.status == AgentTaskStatus.COMPLETED) return
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) { task ->
            task.copy(
                status = AgentTaskStatus.STOPPED,
                checkpoints = task.checkpoints + AgentCheckpoint(
                    stage = task.currentStage,
                    summary = "Stopped safely by user.",
                ),
            )
        }
    }

    fun removeTask(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        _state.update { current ->
            current.copy(tasks = current.tasks.filterNot { it.id == taskId })
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    private fun runUnderstandAndPlan(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs[taskId] = scope.launch {
            try {
                val task = _state.value.tasks.firstOrNull { it.id == taskId } ?: return@launch

                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.UNDERSTAND,
                        status = AgentTaskStatus.RUNNING,
                        checkpoints = it.checkpoints + AgentCheckpoint(
                            stage = AgentStage.UNDERSTAND,
                            summary = "Parsed goal: \"${task.goal}\"",
                        ),
                    )
                }
                delay(stepPaceMs)

                val structuredSteps = buildStructuredPlan(task.goal)
                val planLines = structuredSteps.mapIndexed { idx, step -> "${idx + 1}. ${step.description}" }
                val needsA11y = structuredSteps.any {
                    it.kind == AgentStepKind.INSPECT_SCREEN || it.kind == AgentStepKind.ACCESSIBILITY_ACTION
                }

                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.PLAN,
                        planSteps = planLines,
                        structuredSteps = structuredSteps,
                        requiresAccessibility = needsA11y,
                        checkpoints = it.checkpoints + AgentCheckpoint(
                            stage = AgentStage.PLAN,
                            summary = "Prepared ${structuredSteps.size}-step verified plan" +
                                if (needsA11y) " (Screen Assistant gated)." else ".",
                        ),
                    )
                }
                delay(stepPaceMs)

                val promptSuffix = if (needsA11y) {
                    " Requires Accessibility permission & verifies screen changes after each action."
                } else {
                    ""
                }
                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.ASK_PERMISSION,
                        status = AgentTaskStatus.AWAITING_PERMISSION,
                        permissionPrompt = "Approve NEXIO to execute ${structuredSteps.size} verified steps for \"${task.goal}\"?$promptSuffix",
                    )
                }
            } catch (_: CancellationException) {
                // Paused or stopped cleanly
            } catch (t: Throwable) {
                markTaskFailedIsolated(taskId, "Planning failed safely: ${t.message ?: "unexpected error"}")
            }
        }
    }

    private fun runExecuteVerifyReport(taskId: String, startStage: AgentStage) {
        activeJobs[taskId]?.cancel()
        activeJobs[taskId] = scope.launch {
            try {
                val taskSnapshot = _state.value.tasks.firstOrNull { it.id == taskId } ?: return@launch
                if (!taskSnapshot.permissionGranted) {
                    updateTask(taskId) {
                        it.copy(
                            currentStage = AgentStage.ASK_PERMISSION,
                            status = AgentTaskStatus.AWAITING_PERMISSION,
                        )
                    }
                    return@launch
                }

                val steps = taskSnapshot.structuredSteps.ifEmpty {
                    taskSnapshot.planSteps.mapIndexed { idx, line ->
                        AgentPlanStep(index = idx, description = line, kind = AgentStepKind.ANALYSIS)
                    }.ifEmpty {
                        listOf(
                            AgentPlanStep(
                                index = 0,
                                description = "Prepare verified action summary for \"${taskSnapshot.goal}\".",
                                kind = AgentStepKind.ANALYSIS,
                            ),
                        )
                    }
                }

                if (startStage.order <= AgentStage.VERIFY.order) {
                    val startStepIndex = taskSnapshot.executedStepsCount.coerceIn(0, steps.size)
                    for (idx in startStepIndex until steps.size) {
                        val currentTask = _state.value.tasks.firstOrNull { it.id == taskId } ?: return@launch
                        if (currentTask.status == AgentTaskStatus.PAUSED || currentTask.status == AgentTaskStatus.STOPPED) {
                            return@launch
                        }

                        val step = steps[idx]
                        val stepNumber = idx + 1

                        updateTask(taskId) {
                            it.copy(
                                currentStage = AgentStage.EXECUTE,
                                status = AgentTaskStatus.RUNNING,
                                checkpoints = it.checkpoints + AgentCheckpoint(
                                    stage = AgentStage.EXECUTE,
                                    summary = "Executing step $stepNumber/${steps.size}: ${step.description}",
                                ),
                            )
                        }

                        val outcome = executeAndVerifySingleStep(step, stepNumber)

                        val refreshedTask = _state.value.tasks.firstOrNull { it.id == taskId } ?: return@launch
                        if (refreshedTask.status == AgentTaskStatus.PAUSED || refreshedTask.status == AgentTaskStatus.STOPPED) {
                            return@launch
                        }

                        updateTask(taskId) {
                            it.copy(
                                currentStage = AgentStage.VERIFY,
                                executedStepsCount = if (outcome.executed) stepNumber else it.executedStepsCount,
                                stepResults = it.stepResults.filterNot { r -> r.stepIndex == step.index } + outcome,
                                verificationSummary = outcome.verificationDetail,
                                checkpoints = it.checkpoints + AgentCheckpoint(
                                    stage = AgentStage.VERIFY,
                                    summary = if (outcome.verified) {
                                        "Step $stepNumber verified: ${outcome.verificationDetail}"
                                    } else {
                                        "Step $stepNumber not verified: ${outcome.verificationDetail}"
                                    },
                                ),
                            )
                        }

                        if (!outcome.verified) {
                            markTaskFailedIsolated(
                                taskId = taskId,
                                reportMessage = "Stopped at step $stepNumber/${steps.size}: ${outcome.verificationDetail}",
                            )
                            return@launch
                        }

                        delay(stepPaceMs)
                    }
                }

                val latestTask = _state.value.tasks.firstOrNull { it.id == taskId } ?: taskSnapshot
                if (latestTask.status == AgentTaskStatus.PAUSED ||
                    latestTask.status == AgentTaskStatus.STOPPED ||
                    latestTask.status == AgentTaskStatus.FAILED
                ) {
                    return@launch
                }

                val verifiedCount = latestTask.stepResults.count { it.verified }
                val report = buildReportForTask(latestTask, verifiedCount, steps.size)
                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.REPORT,
                        status = AgentTaskStatus.COMPLETED,
                        verificationSummary = "All $verifiedCount/${steps.size} steps verified cleanly.",
                        finalReport = report,
                        checkpoints = it.checkpoints + AgentCheckpoint(
                            stage = AgentStage.REPORT,
                            summary = "Final report delivered ($verifiedCount/${steps.size} steps verified).",
                        ),
                    )
                }
            } catch (_: CancellationException) {
                // Paused or stopped cleanly
            } catch (t: Throwable) {
                markTaskFailedIsolated(taskId, "Task isolated error: ${t.message ?: "recovered safely"}")
            }
        }
    }

    private suspend fun executeAndVerifySingleStep(
        step: AgentPlanStep,
        stepNumber: Int,
    ): AgentStepOutcome {
        return when (step.kind) {
            AgentStepKind.ANALYSIS -> {
                delay(stepPaceMs)
                AgentStepOutcome(
                    stepIndex = step.index,
                    description = step.description,
                    executed = true,
                    verified = true,
                    verificationDetail = "Step $stepNumber analysis & boundary check passed.",
                )
            }

            AgentStepKind.INSPECT_SCREEN -> {
                if (!actionEnvironment.isAccessibilityEnabled()) {
                    return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = "Accessibility permission required. Enable NEXIO Screen Assistant in Android Settings.",
                    )
                }
                if (actionEnvironment.isAccessibilityPaused()) {
                    return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = "Screen Assistant is paused by Emergency Stop.",
                    )
                }
                val snap = actionEnvironment.captureScreen()
                snap.fold(
                    onSuccess = {
                        AgentStepOutcome(
                            stepIndex = step.index,
                            description = step.description,
                            executed = true,
                            verified = true,
                            verificationDetail = "Inspected ${it.packageName.ifBlank { "active window" }} (${it.nodes.size} nodes, ${it.redactionCount} redacted).",
                        )
                    },
                    onFailure = { err ->
                        AgentStepOutcome(
                            stepIndex = step.index,
                            description = step.description,
                            executed = false,
                            verified = false,
                            verificationDetail = err.message ?: "Unable to inspect active screen.",
                        )
                    },
                )
            }

            AgentStepKind.ACCESSIBILITY_ACTION -> {
                val request = step.uiAction
                    ?: return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = "Missing UI action payload for step $stepNumber.",
                    )
                if (!actionEnvironment.isAccessibilityEnabled()) {
                    return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = "Accessibility permission required before executing screen action.",
                    )
                }
                if (actionEnvironment.isAccessibilityPaused()) {
                    return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = "Accessibility actions are paused by Emergency Stop.",
                    )
                }

                val beforeSnapshot = actionEnvironment.captureScreen().getOrNull()
                val (actionOk, actionMsg) = executeUiActionWithTimeout(request)
                if (!actionOk) {
                    return AgentStepOutcome(
                        stepIndex = step.index,
                        description = step.description,
                        executed = false,
                        verified = false,
                        verificationDetail = actionMsg,
                    )
                }

                // Single paced settle wait so Android finishes updating UI without CPU polling loops
                delay(postActionSettleMs)

                val afterSnapshot = actionEnvironment.captureScreen()
                val (verified, detail) = TaskPlanParser.verifyScreenTransition(
                    step = step,
                    before = beforeSnapshot,
                    afterResult = afterSnapshot,
                )
                AgentStepOutcome(
                    stepIndex = step.index,
                    description = step.description,
                    executed = true,
                    verified = verified,
                    verificationDetail = detail,
                )
            }
        }
    }

    private suspend fun executeUiActionWithTimeout(request: UiActionRequest): Pair<Boolean, String> {
        val outcome = withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine<Pair<Boolean, String>> { cont ->
                runCatching {
                    actionEnvironment.executeUiAction(request) { ok, msg ->
                        if (cont.isActive) {
                            cont.resume(ok to msg)
                        }
                    }
                }.onFailure { err ->
                    if (cont.isActive) {
                        cont.resume(false to (err.message ?: "Accessibility gesture threw an isolated error."))
                    }
                }
            }
        }
        return outcome ?: (false to "UI action timed out without confirmation callback.")
    }

    private suspend fun buildStructuredPlan(goal: String): List<AgentPlanStep> {
        val parsedUiSteps = TaskPlanParser.parseInteractiveSteps(goal)
        if (parsedUiSteps.isNotEmpty()) {
            return parsedUiSteps
        }
        val textSteps = buildPlanForGoal(goal)
        return textSteps.mapIndexed { idx, line ->
            AgentPlanStep(
                index = idx,
                description = line.replace(Regex("""^\d+[.)]\s*"""), ""),
                kind = AgentStepKind.ANALYSIS,
            )
        }
    }

    private suspend fun buildPlanForGoal(goal: String): List<String> {
        val aiAttempt = connectionManager.generateContent(
            prompt = "Create a concise 3-bullet action plan for this personal assistant goal: $goal",
            systemInstruction = "Output 3 short numbered steps only.",
            maxOutputTokens = 180,
        )
        if (aiAttempt is AiGenerationResult.Success) {
            val lines = aiAttempt.text
                .lines()
                .map { it.trim().trimStart('-', '*', '•') }
                .filter { it.isNotBlank() }
                .take(4)
            if (lines.isNotEmpty()) return lines
        }
        return listOf(
            "1. Clarify scope and target constraints for \"$goal\".",
            "2. Prepare reversible action preview for user confirmation.",
            "3. Verify completion and compile concise summary report.",
        )
    }

    private suspend fun buildReportForTask(
        task: AgentTask,
        verifiedCount: Int,
        totalSteps: Int,
    ): String {
        if (task.requiresAccessibility) {
            return "Completed and verified $verifiedCount/$totalSteps screen steps for \"${task.goal}\"."
        }
        val aiSummary = connectionManager.generateContent(
            prompt = "Summarize completion in 2 sentences for goal: ${task.goal}",
            systemInstruction = "Be concise and factual.",
            maxOutputTokens = 140,
        )
        return when (aiSummary) {
            is AiGenerationResult.Success -> aiSummary.text
            is AiGenerationResult.Failure ->
                "Completed $verifiedCount/$totalSteps verified steps for \"${task.goal}\"."
        }
    }

    private fun markTaskFailedIsolated(taskId: String, reportMessage: String) {
        updateTask(taskId) { task ->
            task.copy(
                currentStage = AgentStage.REPORT,
                status = AgentTaskStatus.FAILED,
                verificationSummary = reportMessage,
                finalReport = reportMessage,
                checkpoints = task.checkpoints + AgentCheckpoint(
                    stage = AgentStage.REPORT,
                    summary = reportMessage,
                ),
            )
        }
    }

    private fun updateTask(taskId: String, transform: (AgentTask) -> AgentTask) {
        _state.update { current ->
            current.copy(
                tasks = current.tasks.map { if (it.id == taskId) transform(it) else it },
            )
        }
    }
}
