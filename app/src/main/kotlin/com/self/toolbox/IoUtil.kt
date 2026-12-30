package com.self.toolbox

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.serialization.json.Json

internal val wire = Json { encodeDefaults = true; ignoreUnknownKeys = true }

internal fun File.atomic(text: String) {
    parentFile!!.mkdirs()
    val tmp = File(parentFile, "$name.${UUID.randomUUID()}")
    try {
        tmp.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        tmp.delete()
    }
}
