package com.self.toolbox.pluginapi

import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

enum class ImportMode { AUTO, INCLUDE, LOCAL, DONE }
class MigrationIssue(val hint: String) : Exception()

interface Handoff {
    val owner: String
    fun sheet(key: String, name: String): String
    fun readRows(id: String): kotlinx.serialization.json.JsonArray
    fun append(id: String, row: kotlinx.serialization.json.JsonArray)
    fun photoLink(hash: String): String
}
interface CloudFiles {
    val handoff: Handoff? get() = null
    val importMode: ImportMode get() = ImportMode.AUTO
    fun archive(source: String, data: JsonObject) {}
    fun protect(name: String, bytes: ByteArray) {}
    fun recover(name: String): ByteArray? = null
    fun names(): Set<String>
    fun read(name: String): ByteArray
    fun put(name: String, bytes: ByteArray)
    fun checkActive()
}

/** Only portable projections cross this boundary. Implementations run on Dispatchers.IO. */
data class CloudDetail(val path: List<String>, val key: String, val title: String, val content: String)
interface CloudScope {
    fun receive(api: Handoff) {}
    fun attachmentDetails(data: JsonObject, files: Map<String,String>): List<CloudDetail> = emptyList()
    fun details(data: JsonObject): List<CloudDetail> = emptyList()
    val id: String
    val title: String
    val prefix: String? get() = null
    val optionalImport: Boolean get() = false
    fun selectionChanged(paused: Boolean) {}
    fun committed() {}
    fun exchange(files: CloudFiles) {}
    fun legacyAuthorized(): Boolean = false
    fun snapshot(): JsonObject
    fun describe(data: JsonObject): String
    fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?): JsonObject
    fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject
}

interface CloudOwner { val cloud: CloudAccess }
interface CloudAccess {
    fun owner(id: String): String? = null
    fun owns(scope: String): Boolean
    fun active(scope: String): Boolean
    fun edited(vararg scopes: String)
    suspend fun sync()
    suspend fun syncReader()
    suspend fun book(key: String): ByteArray
}

fun cloudHash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
