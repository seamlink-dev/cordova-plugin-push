package com.adobe.phonegap.push

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import org.json.JSONException
import org.json.JSONObject

/**
 * Background Action Button Handler
 */
@Suppress("HardCodedStringLiteral")
@SuppressLint("LongLogTag", "LogConditional")
class BackgroundActionButtonHandler : BroadcastReceiver() {
  companion object {
    private const val TAG: String = "${PushPlugin.PREFIX_TAG} (BackgroundActionButtonHandler)"
  }

  /**
   * @param context
   * @param intent
   */
  override fun onReceive(context: Context, intent: Intent) {
    val notId = intent.getIntExtra(PushConstants.NOT_ID, 0)
    Log.d(TAG, "Not ID: $notId")

    val notificationManager =
      context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    notificationManager.cancel(FCMService.getAppName(context), notId)

    intent.extras?.let { extras ->
      Log.d(TAG, "Intent Extras: $extras")
      extras.getBundle(PushConstants.PUSH_BUNDLE)?.apply {
        putBoolean(PushConstants.FOREGROUND, false)
        putBoolean(PushConstants.COLDSTART, false)
        putString(
          PushConstants.ACTION_CALLBACK,
          extras.getString(PushConstants.CALLBACK)
        )

        RemoteInput.getResultsFromIntent(intent)?.let { remoteInputResults ->
          val results = remoteInputResults.getCharSequence(PushConstants.INLINE_REPLY).toString()
          Log.d(TAG, "Inline Reply: $results")

          putString(PushConstants.INLINE_REPLY, results)
        }
      }

      val nativeActionJson = extras.getString(PushConstants.NATIVE_ACTION)
      val notifyJs = nativeActionJson?.let {
        try {
          JSONObject(it).optString(PushConstants.NATIVE_ACTION_NOTIFY_JS, "always")
        } catch (e: JSONException) {
          "always"
        }
      } ?: "always"

      if (nativeActionJson != null) {
        Log.d(TAG, "nativeAction present, enqueuing native execution")
        NativeActionWorker.enqueue(context, nativeActionJson, extras)
      }

      // "onFailure"/"never" defer (or skip) the JS notification to NativeActionWorker, once the
      // native HTTP call's outcome is known. Absent nativeAction (or "always") preserves today's
      // behavior of always notifying JS immediately.
      if (notifyJs == "always") {
        PushPlugin.sendExtras(extras)
      }
    }
  }
}
