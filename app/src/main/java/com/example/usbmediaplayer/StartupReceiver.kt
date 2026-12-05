package com.example.usbmediaplayer
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
class StartupReceiver: BroadcastReceiver() {
 override fun onReceive(context: Context, intent: Intent) {
  if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MEDIA_MOUNTED) {
   try { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (_: Exception) {}
  }
 }
}