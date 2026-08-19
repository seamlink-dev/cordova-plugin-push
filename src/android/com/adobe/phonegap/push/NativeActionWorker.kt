package com.adobe.phonegap.push

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Fires a background action button's configured HTTP request directly from native code —
 * no Cordova JS bridge/WebView required — authenticated by a short-lived, scoped, single-use
 * token delivered in the push payload itself (see docs/PAYLOAD.md, "Native-Only Background
 * Actions"). Intended for idempotent, low-stakes actions only (e.g. "mark as read").
 */
@Suppress("HardCodedStringLiteral")
class NativeActionWorker(context: Context, params: WorkerParameters) :
  CoroutineWorker(context, params) {
  companion object {
    private const val TAG: String = "${PushPlugin.PREFIX_TAG} (NativeActionWorker)"

    private const val KEY_URL = "url"
    private const val KEY_METHOD = "method"
    private const val KEY_TOKEN = "token"
    private const val KEY_TOKEN_HEADER = "tokenHeader"
    private const val KEY_NOTIFY_JS = "notifyJs"
    private const val KEY_EXTRAS_ID = "extrasId"

    /**
     * Parses [nativeActionJson] (the action's `nativeAction` object) and enqueues a WorkManager
     * job to perform the HTTP call. [extras] is the bundle that would otherwise be handed to
     * [PushPlugin.sendExtras] immediately; when notifyJs=="onFailure" it's stashed so it can be
     * resent (with the outcome attached) only if the request fails.
     */
    fun enqueue(context: Context, nativeActionJson: String, extras: Bundle) {
      val config = try {
        JSONObject(nativeActionJson)
      } catch (e: JSONException) {
        Log.e(TAG, "Invalid nativeAction JSON, skipping native execution")
        return
      }

      val url = config.optString(PushConstants.NATIVE_ACTION_URL, "")
      if (url.isEmpty()) {
        Log.e(TAG, "nativeAction missing url, skipping native execution")
        return
      }

      val notifyJs = config.optString(PushConstants.NATIVE_ACTION_NOTIFY_JS, "always")

      val dataBuilder = Data.Builder()
        .putString(KEY_URL, url)
        .putString(KEY_METHOD, config.optString(PushConstants.NATIVE_ACTION_METHOD, "POST"))
        .putString(KEY_TOKEN, config.optString(PushConstants.NATIVE_ACTION_TOKEN, ""))
        .putString(
          KEY_TOKEN_HEADER,
          config.optString(PushConstants.NATIVE_ACTION_TOKEN_HEADER, "Authorization")
        )
        .putString(KEY_NOTIFY_JS, notifyJs)

      if (notifyJs == "onFailure") {
        val extrasId = UUID.randomUUID().toString()
        PushPlugin.stashPendingNativeActionExtras(extrasId, extras)
        dataBuilder.putString(KEY_EXTRAS_ID, extrasId)
      }

      val request = OneTimeWorkRequestBuilder<NativeActionWorker>()
        .setInputData(dataBuilder.build())
        .build()

      WorkManager.getInstance(context).enqueue(request)
    }
  }

  override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
    val url = inputData.getString(KEY_URL)
    if (url.isNullOrEmpty()) {
      Log.e(TAG, "Missing url in native action work, skipping")
      return@withContext Result.failure()
    }

    var statusCode = -1
    var success = false

    try {
      val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = inputData.getString(KEY_METHOD)?.takeIf { it.isNotEmpty() } ?: "POST"
        connectTimeout = 15000
        readTimeout = 15000

        val token = inputData.getString(KEY_TOKEN)
        val tokenHeader =
          inputData.getString(KEY_TOKEN_HEADER)?.takeIf { it.isNotEmpty() } ?: "Authorization"
        if (!token.isNullOrEmpty()) {
          setRequestProperty(tokenHeader, token)
        }
      }

      statusCode = connection.responseCode
      success = statusCode in 200..299
      connection.disconnect()
    } catch (e: Exception) {
      Log.e(TAG, "Native action request to $url failed: ${e.message}")
    }

    if (!success && inputData.getString(KEY_NOTIFY_JS) == "onFailure") {
      inputData.getString(KEY_EXTRAS_ID)?.let { extrasId ->
        PushPlugin.takePendingNativeActionExtras(extrasId)?.let { extras ->
          extras.putString(
            PushConstants.NATIVE_EXECUTION_RESULT,
            "failure"
          )
          extras.putInt(PushConstants.NATIVE_EXECUTION_STATUS_CODE, statusCode)
          PushPlugin.sendExtras(extras)
        }
      }
    }

    if (success) Result.success() else Result.failure()
  }
}
