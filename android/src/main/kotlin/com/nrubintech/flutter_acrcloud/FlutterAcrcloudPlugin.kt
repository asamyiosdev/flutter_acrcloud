package com.nrubintech.flutter_acrcloud

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.NonNull
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.acrcloud.rec.ACRCloudClient
import com.acrcloud.rec.ACRCloudConfig
import com.acrcloud.rec.ACRCloudResult
import com.acrcloud.rec.IACRCloudListener

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.flutter.plugin.common.PluginRegistry

/** FlutterAcrcloudPlugin */
class FlutterAcrcloudPlugin: FlutterPlugin, MethodCallHandler, PluginRegistry.RequestPermissionsResultListener, ActivityAware {
  /// The MethodChannel that will the communication between Flutter and native Android
  ///
  /// This local reference serves to register the plugin with the Flutter Engine and unregister it
  /// when the Flutter Engine is detached from the Activity
  private lateinit var channel : MethodChannel

  override fun onAttachedToEngine(@NonNull flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    context = flutterPluginBinding.applicationContext

    channel = MethodChannel(flutterPluginBinding.binaryMessenger, "flutter_acrcloud")
    channel.setMethodCallHandler(this)
  }

  private lateinit var context: Context
  private var currentActivity: Activity? = null

  private lateinit var config: ACRCloudConfig
  private lateinit var client: ACRCloudClient
  private var isClientInitialized = false

  private var onPermissionGrant: (() -> Unit)? = null

  private var isPermissionGranted = false
  private var isListening = false

  override fun onMethodCall(@NonNull call: MethodCall, @NonNull result: Result) {
    if (call.method == "setUp") {
      if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
              == PackageManager.PERMISSION_GRANTED) {
        setUp(call, result)
      }

      else {
        onPermissionGrant = { setUp(call, result) }
        ActivityCompat.requestPermissions(currentActivity!!, arrayOf(Manifest.permission.RECORD_AUDIO), 29)
      }
    }

    else if (call.method == "listen") {
      if (isListening) {
        result.error("ALREADY_LISTENING", "Already listening", null)
        return
      }

      ensureClientInitialized()
      isListening = true
      client.startRecognize()
      result.success(true)
    }

    else if (call.method == "cancel") {
      stopListeningSafely()
      result.success(true)
    }

    else {
      result.notImplemented()
    }
  }

  private fun setUp(@NonNull call: MethodCall, @NonNull result: Result) {
    config = ACRCloudConfig()

    config.acrcloudListener = ACRListener()
    config.context = context

    config.accessKey = call.argument("accessKey")
    config.accessSecret = call.argument("accessSecret")
    config.host = call.argument("host")

    config.recorderConfig.rate = 8000
    config.recorderConfig.channels = 1
    config.recorderConfig.isVolumeCallback = true
    config.protocol = ACRCloudConfig.NetworkProtocol.HTTPS

    client = ACRCloudClient()
    client.initWithConfig(config)
    isClientInitialized = true

    result.success(true)
  }

  override fun onDetachedFromEngine(@NonNull binding: FlutterPlugin.FlutterPluginBinding) {
    stopListeningSafely()
    channel.setMethodCallHandler(null)
  }

  private inner class ACRListener : IACRCloudListener {
    override fun onResult(result: ACRCloudResult?) {
      stopListeningSafely()
      channel.invokeMethod("result", result?.result)
    }

    override fun onVolumeChanged(volume: Double) {
      channel.invokeMethod("volume", volume)
    }
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray): Boolean {
    if (requestCode == 29) {
      isPermissionGranted = grantResults.isNotEmpty() && grantResults.first() == PackageManager.PERMISSION_GRANTED
      if (isPermissionGranted) {
        onPermissionGrant?.invoke()
      }

      return true
    }

    return false
  }

  override fun onDetachedFromActivity() {
    stopListeningSafely()
    currentActivity = null
  }

  override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
    currentActivity = binding.activity
    binding.addRequestPermissionsResultListener(this)
  }

  override fun onAttachedToActivity(binding: ActivityPluginBinding) {
    currentActivity = binding.activity
    binding.addRequestPermissionsResultListener(this)
  }

  override fun onDetachedFromActivityForConfigChanges() {
    stopListeningSafely()
    currentActivity = null
  }

  private fun stopListeningSafely() {
    try {
      if (::client.isInitialized && isClientInitialized) {
        client.stopRecordToRecognize()
        runIfExists(client, "release")
        runIfExists(client, "destroy")
        isClientInitialized = false
      }
    } catch (_: Exception) {
      // Best-effort cleanup to release microphone resources.
    } finally {
      isListening = false
    }
  }

  private fun ensureClientInitialized() {
    if (::client.isInitialized && isClientInitialized) return
    if (!::config.isInitialized) return

    client = ACRCloudClient()
    client.initWithConfig(config)
    isClientInitialized = true
  }

  private fun runIfExists(target: Any, methodName: String) {
    try {
      val method = target.javaClass.methods.firstOrNull {
        it.name == methodName && it.parameterCount == 0
      }
      method?.invoke(target)
    } catch (_: Exception) {
      // Ignore method availability differences across ACR SDK versions.
    }
  }
}
