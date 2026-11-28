package work.foofish.apinspector.spec.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import okio.BufferedSource
import okio.buffer
import okio.source
import work.foofish.apinspector.apifox.ApifoxResult
import work.foofish.apinspector.apifox.ApifoxService
import work.foofish.apinspector.core.coroutines.IoDispatcher
import work.foofish.apinspector.settings.SettingsRepository
import work.foofish.apinspector.spec.ImportFailure
import work.foofish.apinspector.spec.ImportSource
import work.foofish.apinspector.spec.SpecOrigin
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 读取导入来源的原文。 */
@Singleton
class SpecSourceReader
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val client: OkHttpClient,
        private val apifox: ApifoxService,
        private val settings: SettingsRepository,
        @IoDispatcher private val io: CoroutineDispatcher,
    ) {
        sealed interface Result {
            data class Read(
                val text: String,
                val origin: SpecOrigin,
                /** 来源给出的标题，优先于文档的 `info.title`。 */
                val title: String? = null,
            ) : Result

            data class Failed(
                val failure: ImportFailure,
            ) : Result
        }

        suspend fun read(source: ImportSource): Result =
            when (source) {
                is ImportSource.Text -> Result.Read(source.text, SpecOrigin.Pasted)
                is ImportSource.Url -> fetch(source.url.trim())
                is ImportSource.File -> open(source.uri)
                is ImportSource.Apifox -> export(source)
            }

        private suspend fun export(source: ImportSource.Apifox): Result {
            val token = settings.current().apifoxAccessToken ?: return Result.Failed(ImportFailure.ApifoxTokenMissing)
            return when (val result = apifox.exportOpenApi(token, source.projectId)) {
                is ApifoxResult.Failed -> Result.Failed(result.failure)
                is ApifoxResult.Success -> Result.Read(result.value, SpecOrigin.Apifox(source.projectId), title = source.projectName)
            }
        }

        private suspend fun fetch(url: String): Result {
            val httpUrl = url.toHttpUrlOrNull() ?: return Result.Failed(ImportFailure.InvalidUrl)
            val request =
                Request
                    .Builder()
                    .url(httpUrl)
                    .header(ACCEPT_HEADER, ACCEPTED_TYPES)
                    .build()
            return try {
                client.newCall(request).executeAsync().use { response ->
                    if (!response.isSuccessful) {
                        Result.Failed(ImportFailure.HttpStatus(response.code))
                    } else {
                        withContext(io) { response.body.source().readLimited(SpecOrigin.Url(url)) }
                    }
                }
            } catch (e: IOException) {
                Result.Failed(e.toFailure())
            }
        }

        private suspend fun open(uri: Uri): Result =
            withContext(io) {
                try {
                    // 内容提供方崩溃时返回 null。
                    val stream =
                        context.contentResolver.openInputStream(uri)
                            ?: return@withContext Result.Failed(ImportFailure.Unreadable(uri.toString()))
                    stream.source().buffer().use { it.readLimited(SpecOrigin.File(displayName(uri))) }
                } catch (e: IOException) {
                    Result.Failed(e.toFailure())
                }
            }

        private fun displayName(uri: Uri): String? =
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                cursor.takeIf { it.moveToFirst() }?.getString(0)
            }

        /** 超过 [MAX_SPEC_BYTES] 的内容不读入内存。 */
        private fun BufferedSource.readLimited(origin: SpecOrigin): Result =
            readSpecText()?.let { Result.Read(it, origin) } ?: Result.Failed(ImportFailure.TooLarge(MAX_SPEC_BYTES))

        private fun IOException.toFailure(): ImportFailure = ImportFailure.Unreadable(message ?: javaClass.simpleName)

        private companion object {
            const val ACCEPT_HEADER = "Accept"
            const val ACCEPTED_TYPES = "application/json, application/yaml, application/x-yaml, text/yaml, */*;q=0.8"
        }
    }
