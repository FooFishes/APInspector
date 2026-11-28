package work.foofish.apinspector.apifox

import kotlinx.collections.immutable.ImmutableList
import work.foofish.apinspector.spec.ImportFailure

/** 访问令牌可以访问的一个 Apifox 项目。 */
data class ApifoxProject(
    val id: Long,
    val name: String,
    /** 项目简介；没有时为空串。 */
    val description: String,
    /** 令牌所属账号能否导出这个项目；只读成员不能。 */
    val exportable: Boolean,
)

/** 一个团队及其中的项目；按团队分组展示。 */
data class ApifoxTeam(
    val id: Long,
    val name: String,
    val projects: ImmutableList<ApifoxProject>,
)

/** 调用 Apifox 开放 API 的结果；失败沿用导入失败的分类，以便与其他导入方式一样展示。 */
sealed interface ApifoxResult<out T> {
    data class Success<T>(
        val value: T,
    ) : ApifoxResult<T>

    data class Failed(
        val failure: ImportFailure,
    ) : ApifoxResult<Nothing>
}

/** Apifox 开放 API（以个人访问令牌鉴权，Apifox 不向第三方应用提供 OAuth）。 */
interface ApifoxService {
    /** 令牌可以访问的全部团队与项目；没有项目的团队不列出。 */
    suspend fun teams(token: String): ApifoxResult<List<ApifoxTeam>>

    /** 导出项目的默认模块、主分支中的全部接口，内容为 OpenAPI 3.1 JSON 原文。 */
    suspend fun exportOpenApi(
        token: String,
        projectId: Long,
    ): ApifoxResult<String>
}
