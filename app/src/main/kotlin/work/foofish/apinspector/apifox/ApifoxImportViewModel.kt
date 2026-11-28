package work.foofish.apinspector.apifox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import work.foofish.apinspector.settings.SettingsRepository
import work.foofish.apinspector.spec.ImportFailure
import javax.inject.Inject

data class ApifoxImportUiState(
    val step: ApifoxStep,
    /** 按项目名称过滤的关键词。 */
    val query: String,
)

/** 从 Apifox 导入的步骤：先有可用的访问令牌，再从它能访问的项目中选择一个。 */
sealed interface ApifoxStep {
    /** 正在读取已保存的令牌。 */
    data object Starting : ApifoxStep

    /**
     * 需要填写访问令牌。
     *
     * @property verifying 正在用填写的令牌列出项目。
     * @property failure 上一次填写或已保存的令牌失败的原因。
     */
    data class TokenRequired(
        val verifying: Boolean,
        val failure: ImportFailure?,
    ) : ApifoxStep

    data object LoadingProjects : ApifoxStep

    /** [teams] 已按搜索词过滤；[hasProjects] 不受搜索影响，用于区分"没有项目"与"无匹配"。 */
    data class Projects(
        val teams: ImmutableList<ApifoxTeam>,
        val hasProjects: Boolean,
    ) : ApifoxStep

    /** 已保存的令牌有效，但列出项目失败（例如网络错误），可以重试。 */
    data class Failed(
        val failure: ImportFailure,
    ) : ApifoxStep
}

@HiltViewModel
class ApifoxImportViewModel
    @Inject
    constructor(
        private val settings: SettingsRepository,
        private val service: ApifoxService,
    ) : ViewModel() {
        private val step = MutableStateFlow<Step>(Step.Starting)
        private val query = MutableStateFlow("")
        private var loading: Job? = null

        val uiState: StateFlow<ApifoxImportUiState> =
            combine(step, query) { step, query -> ApifoxImportUiState(step.toUiStep(query), query) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ApifoxImportUiState(ApifoxStep.Starting, ""))

        init {
            reload()
        }

        /** 用已保存的令牌重新列出项目；没有令牌时要求填写。 */
        fun reload() {
            launchLoading {
                val token = settings.current().apifoxAccessToken
                if (token == null) {
                    step.value = Step.TokenRequired(verifying = false, failure = null)
                    return@launchLoading
                }
                step.value = Step.LoadingProjects
                when (val result = service.teams(token)) {
                    is ApifoxResult.Success -> {
                        step.value = Step.Loaded(result.value)
                    }

                    is ApifoxResult.Failed -> {
                        if (result.failure == ImportFailure.ApifoxTokenRejected) {
                            // 失效的令牌留着没有用：清除后要求重新填写，刷新时也会给出明确的提示。
                            settings.update { it.copy(apifoxAccessToken = null) }
                            step.value = Step.TokenRequired(verifying = false, failure = result.failure)
                        } else {
                            step.value = Step.Failed(result.failure)
                        }
                    }
                }
            }
        }

        /** 用 [token] 列出项目，成功后才保存它。 */
        fun submitToken(token: String) {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return
            launchLoading {
                step.value = Step.TokenRequired(verifying = true, failure = null)
                when (val result = service.teams(trimmed)) {
                    is ApifoxResult.Success -> {
                        settings.update { it.copy(apifoxAccessToken = trimmed) }
                        step.value = Step.Loaded(result.value)
                    }

                    is ApifoxResult.Failed -> {
                        step.value = Step.TokenRequired(verifying = false, failure = result.failure)
                    }
                }
            }
        }

        /** 移除已保存的令牌，改填其他令牌。 */
        fun changeToken() {
            launchLoading {
                settings.update { it.copy(apifoxAccessToken = null) }
                query.value = ""
                step.value = Step.TokenRequired(verifying = false, failure = null)
            }
        }

        fun onQueryChange(query: String) {
            this.query.value = query
        }

        /** 新的加载取代进行中的加载，避免旧结果覆盖新结果。 */
        private fun launchLoading(block: suspend () -> Unit) {
            loading?.cancel()
            loading = viewModelScope.launch { block() }
        }

        /** 内部步骤保存未过滤的项目，过滤在合成界面状态时进行。 */
        private sealed interface Step {
            data object Starting : Step

            data class TokenRequired(
                val verifying: Boolean,
                val failure: ImportFailure?,
            ) : Step

            data object LoadingProjects : Step

            data class Loaded(
                val teams: List<ApifoxTeam>,
            ) : Step

            data class Failed(
                val failure: ImportFailure,
            ) : Step

            fun toUiStep(query: String): ApifoxStep =
                when (this) {
                    Starting -> ApifoxStep.Starting
                    is TokenRequired -> ApifoxStep.TokenRequired(verifying, failure)
                    LoadingProjects -> ApifoxStep.LoadingProjects
                    is Loaded -> ApifoxStep.Projects(teams.matching(query), hasProjects = teams.isNotEmpty())
                    is Failed -> ApifoxStep.Failed(failure)
                }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }

/** 按项目名称过滤，忽略大小写与首尾空白；没有匹配项目的团队不列出。 */
internal fun List<ApifoxTeam>.matching(query: String): ImmutableList<ApifoxTeam> {
    val keyword = query.trim()
    if (keyword.isEmpty()) return toImmutableList()
    return mapNotNull { team ->
        team.projects
            .filter { it.name.contains(keyword, ignoreCase = true) }
            .takeIf { it.isNotEmpty() }
            ?.let { team.copy(projects = it.toImmutableList()) }
    }.toImmutableList()
}
