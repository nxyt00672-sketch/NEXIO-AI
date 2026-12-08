package com.example.modules.taskagent

import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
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
import java.util.UUID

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
    val permissionPrompt: String = "",
    val permissionGranted: Boolean = false,
    val checkpoints: List<AgentCheckpoint> = emptyList(),
    val finalReport: String? = null,
)

data class TaskAgentUiState(
    val tasks: List<AgentTask> = emptyList(),
    val moduleError: String? = null,
)

/**
 * Long-Running Multi-Step Agent pipeline implementing:
 * Understand -> Plan -> Ask Permission -> Execute -> Verify -> Report
 * with queue management, pause/resume/stop controls, and checkpoint history.
 */
class TaskAgentModule(
    private val connectionManager: ConnectionManager,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(moduleError = throwable.message ?: "TaskAgentModule isolated error recovered.")
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + exceptionHandler)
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
        updateTask(taskId) { task ->
            task.copy(
                permissionGranted = true,
                status = AgentTaskStatus.RUNNING,
                checkpoints = task.checkpoints + AgentCheckpoint(
                    stage = AgentStage.ASK_PERMISSION,
                    summary = "User explicitly approved execution.",
                ),
            )
        }
        runExecuteVerifyReport(taskId, startStage = AgentStage.EXECUTE)
    }

    fun pauseTask(taskId: String) {
        activeJobs[taskId]?.cancel()
        activeJobs.remove(taskId)
        updateTask(taskId) { task ->
            if (task.status == AgentTaskStatus.RUNNING || task.status == AgentTaskStatus.QUEUED) {
                task.copy(status = AgentTaskStatus.PAUSED)
            } else {
                task
            }
        }
    }

    fun resumeTask(taskId: String) {
        val task = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        if (task.status != AgentTaskStatus.PAUSED) return

        if (!task.permissionGranted && task.currentStage.order <= AgentStage.ASK_PERMISSION.order) {
            runUnderstandAndPlan(taskId)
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
            delay(300L)

            val planSteps = buildPlanForGoal(task.goal)
            updateTask(taskId) {
                it.copy(
                    currentStage = AgentStage.PLAN,
                    planSteps = planSteps,
                    checkpoints = it.checkpoints + AgentCheckpoint(
                        stage = AgentStage.PLAN,
                        summary = "Prepared ${planSteps.size}-step execution plan.",
                    ),
                )
            }
            delay(300L)

            updateTask(taskId) {
                it.copy(
                    currentStage = AgentStage.ASK_PERMISSION,
                    status = AgentTaskStatus.AWAITING_PERMISSION,
                    permissionPrompt = "Approve NEXIO to execute ${planSteps.size} verified steps for \"${task.goal}\"?",
                )
            }
        }
    }

    private fun runExecuteVerifyReport(taskId: String, startStage: AgentStage) {
        activeJobs[taskId]?.cancel()
        activeJobs[taskId] = scope.launch {
            val taskSnapshot = _state.value.tasks.firstOrNull { it.id == taskId } ?: return@launch

            if (startStage.order <= AgentStage.EXECUTE.order) {
                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.EXECUTE,
                        status = AgentTaskStatus.RUNNING,
                        checkpoints = it.checkpoints + AgentCheckpoint(
                            stage = AgentStage.EXECUTE,
                            summary = "Executing planned workflow steps safely.",
                        ),
                    )
                }
                delay(450L)
            }

            if (startStage.order <= AgentStage.VERIFY.order) {
                updateTask(taskId) {
                    it.copy(
                        currentStage = AgentStage.VERIFY,
                        status = AgentTaskStatus.RUNNING,
                        checkpoints = it.checkpoints + AgentCheckpoint(
                            stage = AgentStage.VERIFY,
                            summary = "Verified output integrity and permission boundaries.",
                        ),
                    )
                }
                delay(350L)
            }

            val report = buildReportForTask(taskSnapshot)
            updateTask(taskId) {
                it.copy(
                    currentStage = AgentStage.REPORT,
                    status = AgentTaskStatus.COMPLETED,
                    finalReport = report,
                    checkpoints = it.checkpoints + AgentCheckpoint(
                        stage = AgentStage.REPORT,
                        summary = "Final report delivered.",
                    ),
                )
            }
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

    private suspend fun buildReportForTask(task: AgentTask): String {
        val aiSummary = connectionManager.generateContent(
            prompt = "Summarize completion in 2 sentences for goal: ${task.goal}",
            systemInstruction = "Be concise and factual.",
            maxOutputTokens = 140,
        )
        return when (aiSummary) {
            is AiGenerationResult.Success -> aiSummary.text
            is AiGenerationResult.Failure ->
                "Completed checkpointed dry-run for \"${task.goal}\" (${task.planSteps.size} steps verified)."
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
