# 从 Apifox 导入使用个人访问令牌，项目列表使用官方 CLI 所用的接口

从 Apifox 导入时，用户填写 Apifox 个人访问令牌（账号设置 › API 访问令牌）。应用用它列出可访问的团队与项目，再导出所选项目。导出使用开放 API 文档中的 `POST /v1/projects/{projectId}/export-openapi`（API 版本 `2024-03-28`），参数固定为全部接口、OpenAPI 3.1、JSON。开放 API 文档中没有列出团队与项目的接口，这里使用 Apifox 官方 CLI（`apifox-cli`）以同一种令牌调用的 `GET /api/v1/user-teams` 与 `GET /api/v1/user-projects`（API 版本 `2026-05-28`）。令牌在应用里只保存一份，与环境凭证一样以明文存放，并随应用内备份导出。导入的 API 文档记住项目 ID，可以刷新。

代价是列出项目依赖一个不在公开文档中的接口，Apifox 改动它时这一步会失败。导出本身走公开接口，不受影响。届时可以把"手动填写项目 ID"作为后备。

## Considered Options

- **OAuth 授权**：Apifox 不向第三方应用提供 OAuth（没有应用注册、授权地址或 scope），无法实现。
- **只让用户手动填写项目 ID**：只用公开接口，但用户要先去 Apifox 的项目设置里找 ID，不满足"从已有项目选择"的需求。
- **开放 API 中按名称精确查找的 `GET /v1/teams`、`GET /v1/teams/{teamId}/projects`**：它们是"按名称精确匹配"的查询，只见于 Apidog（Apifox 的海外版）的文档；不带名称时是否列出全部无从确认。官方 CLI 列出项目也没有用它们。
- **用 Apifox 的分享文档或 URL 导出链接**：需要用户先在 Apifox 中逐个发布或生成链接，与 URL 导入没有区别。
