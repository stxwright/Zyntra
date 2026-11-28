package com.example.automation

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.example.BuildConfig
import com.example.NoteCraftApplication
import com.example.core.automation.AutomationJson
import com.example.core.automation.AutomationResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString

/**
 * Debug-only bridge for an external emulator/LLM controller.
 *
 * It deliberately uses Android's existing Binder/ContentProvider mechanism instead of adding
 * an HTTP server or another networking stack. Example:
 *
 * adb shell content call --uri content://com.aistudio.notecraft.k7m4x2.automation \
 *   --method rpc --arg '{"version":1,"requestId":"r1","method":"inspect"}'
 *
 * The returned Bundle contains `path`, pointing at the full JSON response in the app's
 * external files directory. This avoids Binder transaction-size limits for screenshots and
 * large element lists.
 */
class ZyntraAutomationProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (!BuildConfig.DEBUG) {
            return errorBundle("Automation RPC is only available in debug builds")
        }
        if (method != "rpc" && method != "automation") {
            return errorBundle("Unsupported method '$method'; use --method rpc")
        }
        val app = context?.applicationContext as? NoteCraftApplication
            ?: return errorBundle("NoteCraftApplication is not available")
        val payload = arg?.takeIf { it.isNotBlank() }
            ?: extras?.getString("request")?.takeIf { it.isNotBlank() }
            ?: return errorBundle("Missing JSON request in --arg")

        val response: AutomationResponse = runBlocking { app.automation.handleJson(payload) }
        return try {
            val file = app.automation.writeResponseFile(response)
            val encoded = AutomationJson.encodeToString(response)
            Bundle().apply {
                putBoolean("ok", response.ok)
                putString("path", file.absolutePath)
                putString("summary", response.summary.take(500))
                putLong("revision", response.revision ?: -1L)
                putString("screen", response.screen)
                // Keep the inline copy bounded; callers should prefer `path`.
                if (encoded.length <= 120_000) putString("json", encoded)
            }
        } catch (error: Exception) {
            errorBundle("Could not serialize response: ${error.message}")
        }
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean("ok", false)
        putString("error", message)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = "application/json"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
