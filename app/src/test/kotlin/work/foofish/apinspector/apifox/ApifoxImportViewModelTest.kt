package work.foofish.apinspector.apifox

import app.cash.turbine.test
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import work.foofish.apinspector.settings.AppSettings
import work.foofish.apinspector.settings.SettingsRepository
import work.foofish.apinspector.spec.ImportFailure
import work.foofish.apinspector.testing.MainDispatcherExtension

class ApifoxImportViewModelTest {
    @JvmField
    @RegisterExtension
    val main = MainDispatcherExtension()

    private val settings =
        object : SettingsRepository {
            override val settings = MutableStateFlow(AppSettings())

            override suspend fun update(transform: (AppSettings) -> AppSettings) = settings.update(transform)
        }

    private val service = FakeApifoxService()

    // 延迟到替换 Main 调度器之后再创建，init 中的加载才会使用测试调度器。
    private val viewModel by lazy { ApifoxImportViewModel(settings, service) }

    @Test
    fun `asks for a token when none is saved`() =
        runTest {
            viewModel.uiState.test {
                assertEquals(ApifoxStep.TokenRequired(verifying = false, failure = null), expectMostRecentItem().step)
            }
        }

    @Test
    fun `lists projects with the saved token`() =
        runTest {
            settings.settings.value = AppSettings(apifoxAccessToken = TOKEN)
            service.result = ApifoxResult.Success(listOf(TEAM))
            viewModel.uiState.test {
                assertEquals(ApifoxStep.Projects(persistentListOf(TEAM), hasProjects = true), expectMostRecentItem().step)
                assertEquals(listOf(TOKEN), service.tokens)
            }
        }

    @Test
    fun `saves a submitted token only after it lists projects`() =
        runTest {
            val pending = CompletableDeferred<ApifoxResult<List<ApifoxTeam>>>()
            service.pending = pending
            viewModel.uiState.test {
                viewModel.submitToken("  $TOKEN ")
                assertEquals(ApifoxStep.TokenRequired(verifying = true, failure = null), expectMostRecentItem().step)
                assertNull(settings.settings.value.apifoxAccessToken)

                pending.complete(ApifoxResult.Success(listOf(TEAM)))
                assertEquals(ApifoxStep.Projects(persistentListOf(TEAM), hasProjects = true), expectMostRecentItem().step)
                assertEquals(TOKEN, settings.settings.value.apifoxAccessToken)
                assertEquals(listOf(TOKEN), service.tokens)
            }
        }

    @Test
    fun `a rejected submitted token is not saved`() =
        runTest {
            service.result = ApifoxResult.Failed(ImportFailure.ApifoxTokenRejected)
            viewModel.uiState.test {
                viewModel.submitToken(TOKEN)
                assertEquals(
                    ApifoxStep.TokenRequired(verifying = false, failure = ImportFailure.ApifoxTokenRejected),
                    expectMostRecentItem().step,
                )
                assertNull(settings.settings.value.apifoxAccessToken)
            }
        }

    @Test
    fun `a rejected saved token is cleared`() =
        runTest {
            settings.settings.value = AppSettings(apifoxAccessToken = TOKEN)
            service.result = ApifoxResult.Failed(ImportFailure.ApifoxTokenRejected)
            viewModel.uiState.test {
                assertEquals(
                    ApifoxStep.TokenRequired(verifying = false, failure = ImportFailure.ApifoxTokenRejected),
                    expectMostRecentItem().step,
                )
                assertNull(settings.settings.value.apifoxAccessToken)
            }
        }

    @Test
    fun `other failures keep the saved token and can be retried`() =
        runTest {
            settings.settings.value = AppSettings(apifoxAccessToken = TOKEN)
            service.result = ApifoxResult.Failed(ImportFailure.HttpStatus(HTTP_SERVER_ERROR))
            viewModel.uiState.test {
                assertEquals(ApifoxStep.Failed(ImportFailure.HttpStatus(HTTP_SERVER_ERROR)), expectMostRecentItem().step)
                assertEquals(TOKEN, settings.settings.value.apifoxAccessToken)

                service.result = ApifoxResult.Success(listOf(TEAM))
                viewModel.reload()
                assertEquals(ApifoxStep.Projects(persistentListOf(TEAM), hasProjects = true), expectMostRecentItem().step)
            }
        }

    @Test
    fun `changing the token removes the saved one`() =
        runTest {
            settings.settings.value = AppSettings(apifoxAccessToken = TOKEN)
            service.result = ApifoxResult.Success(listOf(TEAM))
            viewModel.uiState.test {
                viewModel.changeToken()
                assertEquals(ApifoxStep.TokenRequired(verifying = false, failure = null), expectMostRecentItem().step)
                assertNull(settings.settings.value.apifoxAccessToken)
            }
        }

    @Test
    fun `query filters projects by name and hides teams without matches`() =
        runTest {
            val other = ApifoxTeam(2, "Other", persistentListOf(ApifoxProject(3, "Billing", "", exportable = true)))
            settings.settings.value = AppSettings(apifoxAccessToken = TOKEN)
            service.result = ApifoxResult.Success(listOf(TEAM, other))
            viewModel.uiState.test {
                viewModel.onQueryChange("  PET ")
                val filtered = TEAM.copy(projects = persistentListOf(PETSTORE))
                assertEquals(ApifoxStep.Projects(persistentListOf(filtered), hasProjects = true), expectMostRecentItem().step)

                viewModel.onQueryChange("nothing")
                assertEquals(ApifoxStep.Projects(persistentListOf(), hasProjects = true), expectMostRecentItem().step)
            }
        }

    private class FakeApifoxService : ApifoxService {
        var result: ApifoxResult<List<ApifoxTeam>> = ApifoxResult.Success(emptyList())

        /** 设置后，下一次列出项目等待它完成。 */
        var pending: CompletableDeferred<ApifoxResult<List<ApifoxTeam>>>? = null
        val tokens = mutableListOf<String>()

        override suspend fun teams(token: String): ApifoxResult<List<ApifoxTeam>> {
            tokens += token
            return pending?.also { pending = null }?.await() ?: result
        }

        override suspend fun exportOpenApi(
            token: String,
            projectId: Long,
        ): ApifoxResult<String> = error("列出项目时不应导出")
    }

    private companion object {
        const val TOKEN = "APS-token"
        const val HTTP_SERVER_ERROR = 500
        val PETSTORE = ApifoxProject(1, "Petstore", "示例", exportable = true)
        val TEAM = ApifoxTeam(1, "Team", persistentListOf(PETSTORE, ApifoxProject(2, "Gateway", "", exportable = true)))
    }
}
