package com.self.toolbox.pluginapi

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

class CloudIssue(val hint: String) : Exception()

interface CloudFiles {
    fun protect(name: String, bytes: ByteArray) {}
    fun recover(name: String): ByteArray? = null
    fun names(): Set<String>
    fun read(name: String): ByteArray
    fun put(name: String, bytes: ByteArray)
    fun checkActive()
}

/** Only portable projections cross this boundary. Implementations run on Dispatchers.IO. */
data class CloudDetail(val path: List<String>, val key: String, val title: String, val content: String)

/** Part of a Drive revision, never part of the user-editable business projection. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DotCloudReceipt(
    val requestId: String,
    val action: String,
    val status: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val ideaId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val code: String? = null,
)
data class DotBatch(val data: JsonObject, val receipts: List<DotCloudReceipt>)

interface CloudScope {
    fun details(data: JsonObject): List<CloudDetail> = emptyList()
    val id: String
    val title: String
    fun snapshot(): JsonObject
    fun describe(data: JsonObject): String
    fun showHistoryDetail(): Boolean = true
    fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?): JsonObject
    fun dotEnabled(): Boolean = false
    /** Exports to refresh when enabling Dot. The adapter still controls which files this grant permits. */
    val dotDetailKeys: Set<String> get() = emptySet()
    /** Purely transform the merged projection. Only return receipts for previously unseen requests. */
    fun receiveDot(data: JsonObject, text: String, known: Set<String>): DotBatch = DotBatch(data, emptyList())
    fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject
    fun afterSync() {}
}

interface CloudOwner { val cloud: CloudAccess }
interface CloudAccess {
    fun owner(id: String): String? = null
    fun active(scope: String): Boolean
    fun edited(vararg scopes: String)
    /** Lightweight change checks for an active portable session, with no extra authorization. */
    fun watchFocus(active: Boolean) {}
    fun checkFocus() {}
    fun lastSync(scope: String): Long = 0
    fun pending(scope: String): Boolean = false
    suspend fun sync()
}

fun cloudHash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
