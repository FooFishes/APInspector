package work.foofish.apinspector.apifox.data

import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import work.foofish.apinspector.apifox.ApifoxProject
import work.foofish.apinspector.apifox.ApifoxResult
import work.foofish.apinspector.apifox.ApifoxService
import work.foofish.apinspector.apifox.ApifoxTeam
import work.foofish.apinspector.core.coroutines.IoDispatcher
import work.foofish.apinspector.spec.ImportFailure
import work.foofish.apinspector.spec.data.MAX_SPEC_BYTES
import work.foofish.apinspector.spec.data.readSpecText
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基于 OkHttp 的 Apifox 开放 API 客户端。
 *
 * 导出接口见 Apifox 开放 API 文档（`POST /v1/projects/{projectId}/export-openapi`，API 版本 `2024-03-28`）。
 * 开放 API 文档中没有列出团队与项目的接口，这里使用 Apifox 官方 CLI 以同一种个人访问令牌调用的
 * `GET /api/v1/user-teams` 与 `GET /api/v1/user-projects`（API 版本 `2026-05-28`），见 ADR-0004。
 */
@Singleton
class ApifoxClient
    @Inject
    constructor(
        private val client: OkHttpClient,
        @IoDispatcher private val io: CoroutineDispatcher,
    ) : ApifoxService {
        override suspend fun teams(token: String): ApifoxResult<List<ApifoxTeam>> =
            coroutineScope {
                val teams = async { list(token, USER_TEAMS_PATH, TeamDto.serializer()) }
                val projects = async { list(token, USER_PROJECTS_PATH, ProjectDto.serializer()) }
                val teamList =
                    when (val result = teams.await()) {
                        is ApifoxResult.Failed -> return@coroutineScope result
                        is ApifoxResult.Success -> result.value
                    }
                when (val result = projects.await()) {
                    is ApifoxResult.Failed -> result
                    is ApifoxResult.Success -> ApifoxResult.Success(groupByTeam(teamList, result.value))
                }
            }

        override suspend fun exportOpenApi(
            token: String,
            projectId: Long,
        ): ApifoxResult<String> {
            val body = json.encodeToString(ExportRequest.serializer(), ExportRequest()).toRequestBody(JSON_MEDIA_TYPE)
            val request =
                request(token, url(EXPORT_PATH_PREFIX, projectId.toString(), EXPORT_PATH_SUFFIX), EXPORT_API_VERSION)
                    .post(body)
                    .build()
            return execute(request) { response ->
                val text = response.body.source().readSpecText() ?: return@execute TOO_LARGE
                // 部分错误以 2xx 状态返回统一的错误结构；OpenAPI 文档不会以 success 字段开头，借此避免为大文档多解析一遍。
                val error = if (text.trimStart().startsWith(ENVELOPE_PREFIX)) errorIn(text, response.code) else null
                error?.let { ApifoxResult.Failed(it) } ?: ApifoxResult.Success(text)
            }
        }

        private suspend fun <T> list(
            token: String,
            path: String,
            item: KSerializer<T>,
        ): ApifoxResult<List<T>> {
            val request = request(token, url(path), LISTING_API_VERSION).get().build()
            return execute(request) { response ->
                val text = response.body.source().readSpecText() ?: return@execute TOO_LARGE
                try {
                    val envelope = json.decodeFromString(Envelope.serializer(ListSerializer(item)), text)
                    envelope.data?.takeIf { envelope.success }?.let { ApifoxResult.Success(it) }
                        ?: ApifoxResult.Failed(envelope.toFailure(response.code))
                } catch (e: SerializationException) {
                    ApifoxResult.Failed(ImportFailure.Unreadable(e.message ?: e.javaClass.simpleName))
                }
            }
        }

        /** 非 2xx 响应统一转成失败；[onSuccess] 在 IO 调度器上读取 2xx 响应。 */
        private suspend fun <T> execute(
            request: Request,
            onSuccess: (Response) -> ApifoxResult<T>,
        ): ApifoxResult<T> =
            try {
                client.newCall(request).executeAsync().use { response ->
                    withContext(io) {
                        if (response.isSuccessful) {
                            onSuccess(response)
                        } else {
                            val text =
                                response.body
                                    .source()
                                    .readSpecText()
                                    .orEmpty()
                            ApifoxResult.Failed(errorIn(text, response.code) ?: statusFailure(response.code))
                        }
                    }
                }
            } catch (e: IOException) {
                ApifoxResult.Failed(ImportFailure.Unreadable(e.message ?: e.javaClass.simpleName))
            }

        /** 解析 Apifox 的错误结构；不是错误结构时返回 `null`。 */
        private fun errorIn(
            text: String,
            status: Int,
        ): ImportFailure? =
            try {
                json.decodeFromString(Envelope.serializer(JsonElement.serializer()), text).takeUnless { it.success }?.toFailure(status)
            } catch (_: SerializationException) {
                // 不是 JSON 或不是错误结构（例如网关返回的 HTML 错误页），由调用方按状态码处理。
                null
            }

        private fun Envelope<*>.toFailure(status: Int): ImportFailure {
            val code = errorCode
            return when {
                code == null -> statusFailure(status)
                code.startsWith(UNAUTHORIZED_CODE_PREFIX) -> ImportFailure.ApifoxTokenRejected
                code == NO_MAINTAINER_PRIVILEGE_CODE -> ImportFailure.ApifoxExportForbidden
                else -> ImportFailure.ApifoxRejected(code, errorMessage.orEmpty())
            }
        }

        private fun statusFailure(status: Int): ImportFailure =
            if (status == HTTP_UNAUTHORIZED) ImportFailure.ApifoxTokenRejected else ImportFailure.HttpStatus(status)

        private fun request(
            token: String,
            url: HttpUrl,
            apiVersion: String,
        ): Request.Builder =
            Request
                .Builder()
                .url(url)
                .header(AUTHORIZATION_HEADER, BEARER_PREFIX + token.trim())
                .header(API_VERSION_HEADER, apiVersion)

        private fun url(vararg segments: String): HttpUrl =
            BASE_URL
                .newBuilder()
                .apply { segments.forEach { addPathSegments(it) } }
                .addQueryParameter(LOCALE_PARAMETER, LOCALE)
                .build()

        private companion object {
            val TOO_LARGE = ApifoxResult.Failed(ImportFailure.TooLarge(MAX_SPEC_BYTES))
            val BASE_URL: HttpUrl = "https://api.apifox.com".toHttpUrl()
            const val USER_TEAMS_PATH = "api/v1/user-teams"
            const val USER_PROJECTS_PATH = "api/v1/user-projects"
            const val EXPORT_PATH_PREFIX = "v1/projects"
            const val EXPORT_PATH_SUFFIX = "export-openapi"

            /** 导出接口在开放 API 文档中声明的版本。 */
            const val EXPORT_API_VERSION = "2024-03-28"

            /** 官方 CLI 列出团队与项目时使用的版本。 */
            const val LISTING_API_VERSION = "2026-05-28"

            const val AUTHORIZATION_HEADER = "Authorization"
            const val BEARER_PREFIX = "Bearer "
            const val API_VERSION_HEADER = "X-Apifox-Api-Version"
            const val LOCALE_PARAMETER = "locale"

            /** 界面只有中文（PRD 1），Apifox 的错误说明也取中文。 */
            const val LOCALE = "zh-CN"

            const val ENVELOPE_PREFIX = "{\"success\""

            /** Apifox 的错误码以 HTTP 状态码开头，例如 `401000`。 */
            const val UNAUTHORIZED_CODE_PREFIX = "401"
            const val HTTP_UNAUTHORIZED = 401

            /** 导出需要项目的编辑者或管理员权限，只读成员得到这个错误码。 */
            const val NO_MAINTAINER_PRIVILEGE_CODE = "403012"

            val JSON_MEDIA_TYPE = "application/json".toMediaType()

            val json =
                Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                }
        }
    }

/** 按团队分组，保持 Apifox 返回的顺序；没有项目的团队不列出。Apifox 的项目都属于某个团队，查不到团队的项目无法展示。 */
internal fun groupByTeam(
    teams: List<TeamDto>,
    projects: List<ProjectDto>,
): List<ApifoxTeam> {
    val byTeam = projects.groupBy { it.teamId ?: it.team?.id }
    val known = teams.mapTo(HashSet()) { it.id }
    // 项目所属的团队不在团队列表中时（例如仅被授予项目权限），用项目里附带的团队信息补上。
    val extra = projects.mapNotNull { it.team }.filter { it.id !in known && it.name != null }.distinctBy { it.id }
    return (teams.map { it.id to it.name } + extra.map { it.id to checkNotNull(it.name) })
        .mapNotNull { (id, name) ->
            byTeam[id]?.let { members ->
                ApifoxTeam(id, name, members.map(ProjectDto::toProject).toImmutableList())
            }
        }
}

@Serializable
private data class Envelope<T>(
    val success: Boolean,
    val data: T? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

@Serializable
internal data class TeamDto(
    val id: Long,
    val name: String,
)

@Serializable
internal data class ProjectDto(
    val id: Long,
    val name: String,
    val description: String? = null,
    val teamId: Long? = null,
    val team: TeamRefDto? = null,
    /** 项目角色：1 管理员、2 编辑者、3 只读成员；缺失时视为可以导出，失败时由导出接口给出原因。 */
    val roleType: Int? = null,
) {
    fun toProject(): ApifoxProject =
        ApifoxProject(id, name, description.orEmpty(), exportable = roleType == null || roleType < READ_ONLY_ROLE_TYPE)
}

/** Apifox 的只读成员角色；角色值越大权限越小。 */
private const val READ_ONLY_ROLE_TYPE = 3

@Serializable
internal data class TeamRefDto(
    val id: Long,
    val name: String? = null,
)

/** 导出请求：全部接口、OpenAPI 3.1 JSON，不带 Apifox 扩展字段；目录名写入 tag，使接口列表按 Apifox 的目录分组。 */
@Serializable
private data class ExportRequest(
    val scope: Scope = Scope(),
    val options: Options = Options(),
    val oasVersion: String = "3.1",
    val exportFormat: String = "JSON",
) {
    @Serializable
    data class Scope(
        val type: String = "ALL",
    )

    @Serializable
    data class Options(
        val includeApifoxExtensionProperties: Boolean = false,
        val addFoldersToTags: Boolean = true,
    )
}
