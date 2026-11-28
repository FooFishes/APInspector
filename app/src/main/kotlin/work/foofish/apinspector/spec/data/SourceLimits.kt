package work.foofish.apinspector.spec.data

import okio.BufferedSource

/** 文档原文的大小上限：远大于常见的大型文档（数 MB），同时避免误选超大文件耗尽内存。 */
const val MAX_SPEC_BYTES: Long = 32L * 1024 * 1024

/** 读出全部内容；超过 [MAX_SPEC_BYTES] 时不读入内存，返回 `null`。 */
fun BufferedSource.readSpecText(): String? = if (request(MAX_SPEC_BYTES + 1)) null else readUtf8()
