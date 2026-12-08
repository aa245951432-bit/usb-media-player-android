package com.example.usbmediaplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StartupReceiver: BroadcastReceiver() {
 companion object {
  private const val TAG="UsbPlayerBoot"
  const val EXTRA_USB_MOUNTED="usb_mount_event"
  private const val BOOT_START_DELAY_MS=7000L
  private const val USB_MOUNT_START_DELAY_MS=250L

  private fun record(context:Context,message:String,error:Throwable?=null) {
   if(error==null) Log.i(TAG,message) else Log.e(TAG,message,error)
   try {
    synchronized(StartupReceiver::class.java) {
     val file=File(context.applicationContext.filesDir,"startup_receiver.log")
     file.appendText(SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(Date())+"  "+message+
      (error?.let { "  "+it.javaClass.simpleName+": "+(it.message ?: "") } ?: "")+"\n")
     if(file.length()>16384L) {
      val keep=file.readLines().takeLast(100)
      file.writeText(keep.joinToString("\n")+"\n")
     }
    }
   } catch(t:Throwable) {
    Log.w(TAG,"Unable to write startup diagnostic log",t)
   }
  }
 }

 override fun onReceive(context:Context,intent:Intent) {
  val action=intent.action ?: return
  val isBoot=action==Intent.ACTION_BOOT_COMPLETED ||
   action=="android.intent.action.QUICKBOOT_POWERON" ||
   action=="com.htc.intent.action.QUICKBOOT_POWERON" ||
   action=="android.intent.action.QUICKBOOT"
  val isUsbMounted=action==Intent.ACTION_MEDIA_MOUNTED
  if(!isBoot && !isUsbMounted) {
   record(context,"Ignored broadcast: $action")
   return
  }
  if(isBoot && android.os.Build.VERSION.SDK_INT<android.os.Build.VERSION_CODES.P) {
   record(context,"Boot auto-start is not enabled for Android versions below Android 9")
   return
  }

  val prefs=context.getSharedPreferences("player",Context.MODE_PRIVATE)
  if(isBoot && !prefs.getBoolean("bootAutoStart",false)) {
   record(context,"Boot auto-start is disabled in player settings")
   return
  }

  val now=System.currentTimeMillis()
  val throttleKey=if(isUsbMounted) "usbMountReceiverLastLaunchAt" else "startupReceiverLastLaunchAt"
  val throttleWindow=if(isUsbMounted) 1000L else 5000L
  val lastLaunch=prefs.getLong(throttleKey,0L)
  if(now-lastLaunch<throttleWindow) {
   record(context,"Duplicate startup trigger suppressed: $action")
   return
  }
  prefs.edit().putLong(throttleKey,now).commit()

  val launchDelayMs=if(isUsbMounted) USB_MOUNT_START_DELAY_MS else BOOT_START_DELAY_MS
  record(context,"Received startup trigger: $action; launch scheduled in ${launchDelayMs}ms")
  val pendingResult=goAsync()
  Handler(Looper.getMainLooper()).postDelayed({
   try {
    val launchIntent=Intent(context,MainActivity::class.java).apply {
     addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
     putExtra(EXTRA_USB_MOUNTED,isUsbMounted)
    }
    context.startActivity(launchIntent)
    record(context,"MainActivity startActivity() completed for: $action")
   } catch(t:Throwable) {
    prefs.edit().remove(throttleKey).commit()
    record(context,"MainActivity launch failed for: $action",t)
   } finally {
    pendingResult.finish()
   }
  },launchDelayMs)
 }
}
