package com.example.usbmediaplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log

class StartupReceiver: BroadcastReceiver() {
 override fun onReceive(context: Context, intent: Intent) {
  val action=intent.action ?: return
  val isBoot=action==Intent.ACTION_BOOT_COMPLETED
  val isUsbMounted=action==Intent.ACTION_MEDIA_MOUNTED
  if(!isBoot && !isUsbMounted) {
   Log.d("UsbPlayer","StartupReceiver ignored action: $action")
   return
  }

  val prefs=context.getSharedPreferences("player",Context.MODE_PRIVATE)
  if(isBoot && !prefs.getBoolean("bootAutoStart",true)) {
   Log.i("UsbPlayer","Boot auto-start disabled by user setting")
   return
  }

  val now=System.currentTimeMillis()
  val lastLaunch=prefs.getLong("startupReceiverLastLaunchAt",0L)
  if(now-lastLaunch<5000L) {
   Log.i("UsbPlayer","Duplicate startup launch suppressed for action: $action")
   return
  }
  prefs.edit().putLong("startupReceiverLastLaunchAt",now).commit()

  Log.i("UsbPlayer","Received startup trigger: $action; scheduling player launch")
  val pendingResult=goAsync()
  Handler(Looper.getMainLooper()).postDelayed({
   try {
    val launchIntent=Intent(context,MainActivity::class.java).apply {
     addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    context.startActivity(launchIntent)
    Log.i("UsbPlayer","MainActivity launch requested successfully for action: $action")
   } catch(t:Throwable) {
    prefs.edit().remove("startupReceiverLastLaunchAt").commit()
    Log.e("UsbPlayer","MainActivity launch failed for action: $action",t)
   } finally {
    pendingResult.finish()
   }
  },1200L)
 }
}
