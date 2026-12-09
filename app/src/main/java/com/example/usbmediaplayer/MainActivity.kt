package com.example.usbmediaplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.Manifest
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.media.MediaPlayer
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import android.view.View.MeasureSpec
import androidx.documentfile.provider.DocumentFile
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private data class CopyStats(val videos:Int=0,val images:Int=0) { val total:Int get()=videos+images }
private data class UsbUpdateCandidate(val apkFile:File,val versionName:String,val versionCode:Long)
private data class CopyPlan(val totalBytes:Long,val totalFiles:Int,val hasUnknownSizes:Boolean)
private class CopyProgressState(val plan:CopyPlan,val sessionId:Int) {
 var copiedBytes=0L
 var copiedFiles=0
 var lastUiUpdateAt=0L
}

private class CropVideoView(context:Context):VideoView(context) {
 private var sourceWidth=0
 private var sourceHeight=0
 private var scaleMode=1
 fun setSourceVideoSize(width:Int,height:Int) {
  sourceWidth=width
  sourceHeight=height
  requestLayout()
 }
 fun setScaleMode(mode:Int) {
  scaleMode=mode.coerceIn(0,2)
  requestLayout()
 }
 override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
  val boxW=MeasureSpec.getSize(widthMeasureSpec)
  val boxH=MeasureSpec.getSize(heightMeasureSpec)
  if(sourceWidth>0 && sourceHeight>0 && boxW>0 && boxH>0) {
   if(scaleMode==2) {
    setMeasuredDimension(boxW,boxH)
    return
   }
   val scale=if(scaleMode==0)
    minOf(boxW.toFloat()/sourceWidth,boxH.toFloat()/sourceHeight)
   else maxOf(boxW.toFloat()/sourceWidth,boxH.toFloat()/sourceHeight)
   setMeasuredDimension((sourceWidth*scale).toInt(),(sourceHeight*scale).toInt())
  } else {
   setMeasuredDimension(boxW,boxH)
  }
 }
}

private class LandscapeBackdropView(context:Context):View(context) {
 private val sky=Paint(Paint.ANTI_ALIAS_FLAG)
 private val mountain=Paint(Paint.ANTI_ALIAS_FLAG)
 private val lake=Paint(Paint.ANTI_ALIAS_FLAG)
 private val glow=Paint(Paint.ANTI_ALIAS_FLAG)
 override fun onDraw(canvas:Canvas) {
  super.onDraw(canvas)
  val w=width.toFloat(); val h=height.toFloat()
  if(w<=0f || h<=0f) return
  sky.shader=android.graphics.LinearGradient(0f,0f,0f,h,Color.rgb(0,65,220),Color.rgb(111,80,225),Shader.TileMode.CLAMP)
  canvas.drawRect(0f,0f,w,h,sky); sky.shader=null
  glow.color=Color.argb(100,255,125,205)
  canvas.drawOval(w*.58f,h*.08f,w*1.08f,h*.62f,glow)
  val ridge=Path().apply { moveTo(0f,h*.58f); lineTo(w*.10f,h*.43f); lineTo(w*.17f,h*.49f); lineTo(w*.29f,h*.28f); lineTo(w*.39f,h*.48f); lineTo(w*.51f,h*.55f); lineTo(w*.65f,h*.39f); lineTo(w*.74f,h*.49f); lineTo(w*.91f,h*.32f); lineTo(w,h*.43f); lineTo(w,h*.72f); lineTo(0f,h*.72f); close() }
  mountain.shader=android.graphics.LinearGradient(0f,h*.28f,0f,h*.74f,Color.rgb(220,231,255),Color.rgb(0,35,125),Shader.TileMode.CLAMP)
  canvas.drawPath(ridge,mountain); mountain.shader=null
  val snow=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(210,232,255); style=Paint.Style.STROKE; strokeWidth=dp(2).toFloat() }
  val peaks=Path().apply { moveTo(w*.22f,h*.40f); lineTo(w*.29f,h*.28f); lineTo(w*.34f,h*.40f); moveTo(w*.84f,h*.42f); lineTo(w*.91f,h*.32f); lineTo(w*.96f,h*.43f) }
  canvas.drawPath(peaks,snow)
  val horizon=h*.63f
  lake.shader=android.graphics.LinearGradient(0f,horizon,0f,h,Color.rgb(0,105,235),Color.rgb(23,32,160),Shader.TileMode.CLAMP)
  canvas.drawRect(0f,horizon,w,h,lake); lake.shader=null
  val reflection=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.argb(70,255,180,245); strokeWidth=dp(2).toFloat() }
  for(i in 0..10) {
   val y=horizon+dp(5+i*5).toFloat()
   canvas.drawLine(w*.08f,y,w*.40f,y,reflection)
   canvas.drawLine(w*.62f,y,w*.94f,y,reflection)
  }
 }
 private fun dp(v:Int)=(v*resources.displayMetrics.density+0.5f).toInt()
}


private class SettingsIconView(context:Context,private val kind:String,private val tint:Int):View(context) {
 private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
  color=tint; style=Paint.Style.STROKE; strokeWidth=3.2f
  strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND
 }
 private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=tint; style=Paint.Style.FILL }
 override fun onDraw(canvas:Canvas) {
  super.onDraw(canvas)
  val side=minOf(width,height).toFloat()
  if(side<=0f) return
  val save=canvas.save()
  canvas.translate((width-side)/2f,(height-side)/2f)
  canvas.scale(side/48f,side/48f)
  when(kind) {
   "content" -> {
    canvas.drawRoundRect(8f,7f,40f,41f,5f,5f,paint)
    canvas.drawLine(14f,16f,26f,16f,paint)
    canvas.drawLine(14f,24f,34f,24f,paint)
    canvas.drawLine(14f,32f,24f,32f,paint)
    canvas.drawPath(Path().apply { moveTo(30f,29f); lineTo(39f,34f); lineTo(30f,39f); close() },fill)
   }
   "video" -> {
    canvas.drawRoundRect(6f,10f,42f,38f,4f,4f,paint)
    canvas.drawLine(13f,10f,13f,38f,paint); canvas.drawLine(35f,10f,35f,38f,paint)
    for(y in 15..33 step 6) { canvas.drawLine(7f,y.toFloat(),12f,y.toFloat(),paint); canvas.drawLine(36f,y.toFloat(),41f,y.toFloat(),paint) }
    canvas.drawPath(Path().apply { moveTo(21f,17f); lineTo(31f,24f); lineTo(21f,31f); close() },fill)
   }
   "image" -> {
    canvas.drawRoundRect(5f,8f,43f,40f,4f,4f,paint)
    canvas.drawCircle(32f,17f,4f,paint)
    canvas.drawPath(Path().apply { moveTo(9f,35f); lineTo(19f,23f); lineTo(25f,30f); lineTo(31f,24f); lineTo(40f,35f) },paint)
   }
   "repeat" -> {
    val r=android.graphics.RectF(9f,10f,39f,38f)
    canvas.drawArc(r,205f,145f,false,paint); canvas.drawArc(r,25f,145f,false,paint)
    canvas.drawPath(Path().apply { moveTo(8f,8f); lineTo(8f,18f); lineTo(17f,16f); close() },fill)
    canvas.drawPath(Path().apply { moveTo(40f,40f); lineTo(40f,30f); lineTo(31f,32f); close() },fill)
   }
   "volume" -> {
    canvas.drawPath(Path().apply { moveTo(7f,19f); lineTo(15f,19f); lineTo(25f,11f); lineTo(25f,37f); lineTo(15f,29f); lineTo(7f,29f); close() },fill)
    canvas.drawArc(android.graphics.RectF(20f,13f,37f,35f),-58f,116f,false,paint)
    canvas.drawArc(android.graphics.RectF(17f,7f,44f,41f),-58f,116f,false,paint)
   }
   "power" -> {
    canvas.drawArc(android.graphics.RectF(9f,10f,39f,40f),-48f,276f,false,paint)
    canvas.drawLine(24f,5f,24f,25f,paint)
   }
   "display" -> {
    canvas.drawRoundRect(5f,8f,43f,40f,4f,4f,paint)
    canvas.drawRoundRect(10f,13f,38f,35f,2f,2f,paint)
    canvas.drawLine(17f,44f,31f,44f,paint)
    canvas.drawLine(24f,40f,24f,44f,paint)
   }
   "brightness" -> {
    canvas.drawCircle(24f,24f,8f,paint)
    for(angle in 0..7) {
     val rad=Math.toRadians((angle*45).toDouble())
     val x1=24f+(kotlin.math.cos(rad)*14.0).toFloat()
     val y1=24f+(kotlin.math.sin(rad)*14.0).toFloat()
     val x2=24f+(kotlin.math.cos(rad)*20.0).toFloat()
     val y2=24f+(kotlin.math.sin(rad)*20.0).toFloat()
     canvas.drawLine(x1,y1,x2,y2,paint)
    }
   }
   "calendar" -> {
    canvas.drawRoundRect(6f,9f,42f,41f,4f,4f,paint)
    canvas.drawLine(6f,18f,42f,18f,paint)
    canvas.drawLine(16f,5f,16f,13f,paint)
    canvas.drawLine(32f,5f,32f,13f,paint)
    canvas.drawLine(17f,25f,17f,25f,paint)
    canvas.drawLine(25f,25f,25f,25f,paint)
    canvas.drawLine(33f,25f,33f,25f,paint)
    canvas.drawLine(17f,33f,17f,33f,paint)
    canvas.drawLine(25f,33f,25f,33f,paint)
   }
   "version" -> {
    canvas.drawCircle(24f,24f,17f,paint)
    val versionPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
     color=tint
     style=Paint.Style.FILL
     textSize=21f
     textAlign=Paint.Align.CENTER
     typeface=Typeface.DEFAULT_BOLD
    }
    canvas.drawText("V",24f,31f,versionPaint)
   }
  }
  canvas.restoreToCount(save)
 }
}

class MainActivity: Activity() {
 private val picker=42
 private val usbUpdateSourcePermissionRequest=3101
 private val usbUpdateInstallRequest=3102
 private var usbUpdateDialogShowing=false
 private var pendingUsbUpdateApk:File?=null
 private var pendingUsbRootAfterUpdate:File?=null
 private val worker=Executors.newSingleThreadExecutor()
 private val detectionWorker=Executors.newSingleThreadExecutor()
 private val imageWorker=Executors.newSingleThreadExecutor()
 private val thumbnailWorker=Executors.newSingleThreadExecutor()
 private val detectionBusy=AtomicBoolean(false)
 private val copyCancellationRequested=AtomicBoolean(false)
 private var exitInProgress=false
 @Volatile private var copying=false
 @Volatile private var playbackGeneration=0
 @Volatile private var thumbnailGeneration=0
 @Volatile private var copyGeneration=0
 private var copyProgressDialog:Dialog?=null
 private var copyProgressBar:ProgressBar?=null
 private var copyProgressFile:TextView?=null
 private var copyProgressDetail:TextView?=null
 private var copyProgressPercent:TextView?=null
 private var copyProgressCancelButton:TextView?=null
 private val handler=Handler()
 private lateinit var image:ImageView
 private lateinit var swipeNeighborImage:ImageView
 private lateinit var video:CropVideoView
 private lateinit var info:TextView
 private lateinit var count:TextView
 private lateinit var videoCountLabel:TextView
 private lateinit var imageCountLabel:TextView
 private var lastCopyStats=CopyStats()
 private lateinit var buttons:LinearLayout
 private lateinit var categoryButtons:LinearLayout
 private val homeActionTiles=mutableListOf<LinearLayout>()
 private var focusedHomeActionTile:View?=null
 private var hoveredHomeActionTile:View?=null
 private var primaryHomeActionTile:View?=null
 private lateinit var statusDot:TextView
 private lateinit var storageInfoLabel:TextView
 private lateinit var headerPanel:LinearLayout
 private lateinit var statusPanel:LinearLayout
 private lateinit var stagePanel:FrameLayout
 private lateinit var hiddenMenuHotspot:View
 private lateinit var videoControls:LinearLayout
 private lateinit var videoControlProgress:SeekBar
 private lateinit var videoControlPlay:Button
 private val hideVideoControls=Runnable {
  if(::videoControls.isInitialized &&
   ((::video.isInitialized && video.visibility==View.VISIBLE) || (::image.isInitialized && image.visibility==View.VISIBLE))) {
   videoControls.visibility=View.GONE
  }
 }
 private lateinit var usbEventOverlay:TextView
 private var usbEventGeneration=0
 private val hideUsbEventOverlay=Runnable {
  if(::usbEventOverlay.isInitialized) {
   val generation=usbEventGeneration
   usbEventOverlay.animate().cancel()
   usbEventOverlay.animate()
    .alpha(0f)
    .setDuration(700L)
    .withEndAction {
     if(::usbEventOverlay.isInitialized && generation==usbEventGeneration) {
      usbEventOverlay.visibility=View.GONE
      usbEventOverlay.alpha=1f
     }
    }
    .start()
  }
 }
 private lateinit var idlePanel:LinearLayout
 private lateinit var calendarPanel:LinearLayout
 private lateinit var calendarMonthLabel:TextView
 private lateinit var calendarTodayLabel:TextView
 private lateinit var calendarClockLabel:TextView
 private val calendarDayCells=mutableListOf<TextView>()
 private val calendarWeekdayCells=mutableListOf<TextView>()
 private lateinit var currentMediaLabel:TextView
 private lateinit var mediaDetailLabel:TextView
 private lateinit var progressLabel:TextView
 private lateinit var playbackProgress:SeekBar
 private var draggingProgress=false
 private var imagePaused=false
 private var playlistRound=0
 private var currentImageBitmap:Bitmap?=null
 private var swipePreviousBitmap:Bitmap?=null
 private var swipeNextBitmap:Bitmap?=null
 private var swipePreviousIndex=-1
 private var swipeNextIndex=-1
 @Volatile private var swipePreviewToken=0
 private var imageSwipeActive=false
 private var imageSwipeDragging=false
 private var imageSwipeDirection=0
 private var imageSwipeDeltaX=0f
 private var imageSwipeDownX=0f
 private var imageSwipeDownY=0f
 private var imageSwipeDownAt=0L
 private var imageSwipeGeneration=0
 private var scheduledImageAdvance:Runnable?=null
 private var consecutivePlaybackErrors=0
 private lateinit var rootPanel:LinearLayout
 private val items=mutableListOf<File>()
 private val activeItems=mutableListOf<File>()
 private var index=0
 private var pickerOpen=false
 private var receiverRegistered=false
 private var lastUsbPath:String?=null
 private var initialUsbCheckPending=true
 private var usbAttachReceiverRegistered=false
 private var usbAttachDetectionPending=false
 private var usbAttachRetryCount=0
 private val usbAttachRetry=object:Runnable {
  override fun run() {
   if(!usbAttachDetectionPending || isFinishing || isDestroyed) return
   if(copying) {
    usbAttachDetectionPending=false
    return
   }
   if(usbAttachRetryCount>=6) {
    usbAttachDetectionPending=false
    if(lastUsbPath==null) setStatus("等待插入U盘",false)
    return
   }
   usbAttachRetryCount++
   detectUsbByMountedPathAsync()
   handler.postDelayed(this,1200)
  }
 }
 private lateinit var clockTimeView:TextView
 private lateinit var clockDateView:TextView
 private lateinit var clockWeekdayView:TextView
 private var activeSettingsWindow:android.view.Window?=null
 private lateinit var homeCalendarButton:TextView
 private lateinit var calendarLunarLabel:TextView
 private lateinit var calendarFooterLabel:TextView
 private val calendarDayDates=mutableListOf<java.util.Calendar?>()
 private var calendarDisplayedMonth=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai")).apply {
  set(java.util.Calendar.DAY_OF_MONTH,1)
  set(java.util.Calendar.HOUR_OF_DAY,0)
  set(java.util.Calendar.MINUTE,0)
  set(java.util.Calendar.SECOND,0)
  set(java.util.Calendar.MILLISECOND,0)
 }
 private var calendarSelectedDate=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
 private val clockUpdater=object:Runnable {
  override fun run() {
   if(::clockTimeView.isInitialized) {
    val prefs=getSharedPreferences("player",0)
    val now=java.util.Date()
    val timePattern=if(prefs.getBoolean("calendarTimeFormat24",true)) "HH:mm" else "hh:mm a"
    val datePattern=if(prefs.getInt("calendarDateFormat",0)==1) "yyyy-MM-dd" else "yyyy年MM月dd日"
    clockTimeView.text=java.text.SimpleDateFormat(timePattern,java.util.Locale.getDefault()).format(now)
    clockDateView.text=java.text.SimpleDateFormat(datePattern,java.util.Locale.CHINA).format(now)
    clockWeekdayView.text=java.text.SimpleDateFormat("EEEE",java.util.Locale.CHINA).format(now)
   }
   updateCalendarDisplay()
   handler.postDelayed(this,30000)
  }
 }
 private val blue=Color.rgb(16,43,76)
 private val blueLight=Color.rgb(25,79,132)
 private val orange=Color.rgb(54,151,226)
 private val usbAttachReceiver=object:BroadcastReceiver() {
  override fun onReceive(context:Context?,intent:Intent?) {
   when(intent?.action) {
    android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
     setStatus("检测到USB设备，正在识别U盘…",true)
     scheduleUsbEventMessage(true)
     requestUsbDetectionWithRetry()
    }
    android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED -> {
     clearUsbConnectionSession()
    }
   }
  }
 }
 private val mediaReceiver=object: BroadcastReceiver() {
  override fun onReceive(context:Context?, intent:Intent?) {
   try {
    when(intent?.action) {
     Intent.ACTION_MEDIA_MOUNTED -> {
      setStatus("检测到U盘，正在识别…", true)
      scheduleUsbEventMessage(true)
      requestUsbDetectionWithRetry()
     }
     Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED -> {
      clearUsbConnectionSession()
     }
     // MEDIA_UNMOUNTED may be part of a mount transition on some Android 6
     // vendor ROMs. Do not clear the inserted-drive session on this alone.
     Intent.ACTION_MEDIA_UNMOUNTED -> {
      android.util.Log.i("UsbPlayer","Volume unmounted transition; USB session retained")
     }
    }
   } catch(e:Exception) {
    android.util.Log.e("UsbPlayer","USB broadcast handling failed",e)
    setStatus("U盘事件处理失败，请点击重新扫描",false)
   }
  }
 }

 private fun applyImmersiveMode() {
  // Keep the main Activity's established Android 6 fullscreen behavior unchanged.
  window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
  @Suppress("DEPRECATION")
  window.decorView.systemUiVisibility=(
   View.SYSTEM_UI_FLAG_FULLSCREEN or
   View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
   View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
  )
 }

 private fun applySettingsDialogImmersiveMode(targetWindow:android.view.Window) {
  // The settings screen is hosted in a dedicated fullscreen Dialog window.
  // Apply immersive flags to that window, not only to the Activity underneath.
  targetWindow.addFlags(
   WindowManager.LayoutParams.FLAG_FULLSCREEN or
   WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
  )
  @Suppress("DEPRECATION")
  targetWindow.decorView.systemUiVisibility=(
   View.SYSTEM_UI_FLAG_FULLSCREEN or
   View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
   View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
   View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
   View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
   View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
  )
 }

 override fun onResume() {
  super.onResume()
  applyImmersiveMode()
 }

 override fun onWindowFocusChanged(hasFocus:Boolean) {
  super.onWindowFocusChanged(hasFocus)
  if(hasFocus) applyImmersiveMode()
 }

 private fun isPlaybackVisible():Boolean {
  return (::video.isInitialized && video.visibility==View.VISIBLE) ||
   (::image.isInitialized && image.visibility==View.VISIBLE) ||
   (::calendarPanel.isInitialized && calendarPanel.visibility==View.VISIBLE)
 }

 private fun handleHomeConfirm():Boolean {
  val focused=currentFocus
  if(focused!=null && focused.isShown && focused.isFocusable && focused.performClick()) return true
  if(::categoryButtons.isInitialized && categoryButtons.childCount>0) {
   val first=categoryButtons.getChildAt(0)
   first.requestFocus()
   return first.performClick()
  }
  return false
 }

 override fun dispatchKeyEvent(event:android.view.KeyEvent):Boolean {
  val key=event.keyCode
  // R106's 20050030_pwm.kl maps Linux KEY_REPLY (232) to Android DPAD_CENTER.
  val centerKey=key==android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
   key==android.view.KeyEvent.KEYCODE_ENTER ||
   key==android.view.KeyEvent.KEYCODE_NUMPAD_ENTER ||
   key==android.view.KeyEvent.KEYCODE_BUTTON_A
  val muteKey=key==android.view.KeyEvent.KEYCODE_VOLUME_MUTE
  val playback=isPlaybackVisible()

  if(event.action==android.view.KeyEvent.ACTION_DOWN &&
   (key==android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_UP ||
    key==android.view.KeyEvent.KEYCODE_DPAD_DOWN ||
    centerKey || muteKey || key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
   android.util.Log.i("UsbPlayer","Remote key received: keyCode=$key scanCode=${event.scanCode} device=${event.device?.name}")
  }

  val chineseCalendarVisible=playback && ::calendarPanel.isInitialized && calendarPanel.visibility==View.VISIBLE
  if(chineseCalendarVisible) {
   val directionKey=key==android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_UP ||
    key==android.view.KeyEvent.KEYCODE_DPAD_DOWN
   if(event.action==android.view.KeyEvent.ACTION_DOWN && centerKey) {
    currentFocus?.performClick()
    return true
   }
   if(directionKey) return super.dispatchKeyEvent(event)
  }

  if(event.action==android.view.KeyEvent.ACTION_UP) {
   if(key==android.view.KeyEvent.KEYCODE_CALL) return true
   if(muteKey || centerKey || key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
    (key==android.view.KeyEvent.KEYCODE_MENU && !playback)) return true
   if(playback) {
    if(key==android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
     key==android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
     key==android.view.KeyEvent.KEYCODE_DPAD_UP ||
     key==android.view.KeyEvent.KEYCODE_DPAD_DOWN ||
     key==android.view.KeyEvent.KEYCODE_MEDIA_PLAY ||
     key==android.view.KeyEvent.KEYCODE_MEDIA_PAUSE) return true
   }
  }

  if(event.action==android.view.KeyEvent.ACTION_DOWN) {
   // The R106 table's otherwise-unassigned 0xF5 key falls back to CALL; keep it from opening a dialer.
   if(key==android.view.KeyEvent.KEYCODE_CALL) return true
   if(muteKey) {
    if(event.repeatCount==0) toggleMuteFromRemote()
    return true
   }
   if(key==android.view.KeyEvent.KEYCODE_MENU && !playback) {
    if(event.repeatCount==0) showPlaybackSettings()
    return true
   }
   if(!playback && (
    key==android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
    key==android.view.KeyEvent.KEYCODE_DPAD_UP ||
    key==android.view.KeyEvent.KEYCODE_DPAD_DOWN
   )) {
    if(handleHomeDirectionalKey(key)) return true
   }
   if(playback) {
    when(key) {
     android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
       if(event.repeatCount==0) { previous(); showVideoControls() }
      return true
     }
     android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
       if(event.repeatCount==0) { advance(); showVideoControls() }
      return true
     }
     android.view.KeyEvent.KEYCODE_DPAD_UP -> {
      if(event.repeatCount==0) {
       showVideoControls()
       videoControlPlay.requestFocus()
      }
      return true
     }
     android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
      if(event.repeatCount==0) {
       showVideoControls()
       videoControlPlay.requestFocus()
      }
      return true
     }
     android.view.KeyEvent.KEYCODE_DPAD_CENTER,
     android.view.KeyEvent.KEYCODE_ENTER,
     android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
     android.view.KeyEvent.KEYCODE_BUTTON_A,
     android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
      if(event.repeatCount==0) { togglePlayback(); showVideoControls() }
      return true
     }
     android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> {
      if(event.repeatCount==0) {
       val shouldStart=(video.visibility==View.VISIBLE && !video.isPlaying) ||
        (image.visibility==View.VISIBLE && imagePaused)
       if(shouldStart) togglePlayback()
       showVideoControls()
      }
      return true
     }
     android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {
      if(event.repeatCount==0) {
       val shouldPause=(video.visibility==View.VISIBLE && video.isPlaying) ||
        (image.visibility==View.VISIBLE && !imagePaused)
       if(shouldPause) togglePlayback()
       showVideoControls()
      }
      return true
     }
    }
   } else if(centerKey) {
    if(event.repeatCount==0) return handleHomeConfirm()
    return true
   }
  }
  return super.dispatchKeyEvent(event)
 }

 override fun onBackPressed() {
  if(isPlaybackVisible()) returnToMainMenu() else showExitConfirmation()
 }

 override fun onNewIntent(intent:Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  if(intent.getBooleanExtra(StartupReceiver.EXTRA_USB_MOUNTED,false)) {
   scheduleUsbEventMessage(true)
   // StartupReceiver uses SINGLE_TOP when the player is already open.
   // A new intent must therefore trigger the USB/APK scan explicitly.
   requestUsbDetectionWithRetry()
  }
 }

 private fun requestUsbDetectionWithRetry() {
  if(isFinishing || isDestroyed) return
  usbAttachDetectionPending=true
  usbAttachRetryCount=0
  handler.removeCallbacks(usbAttachRetry)
  handler.postDelayed(usbAttachRetry,250L)
 }

 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  applyImmersiveMode()
  try {
   // Keep the receiver enabled for USB mount broadcasts; boot startup is gated by
   // the saved preference and Android 9+ check inside StartupReceiver.
   packageManager.setComponentEnabledSetting(
    android.content.ComponentName(this,StartupReceiver::class.java),
    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
    PackageManager.DONT_KILL_APP
   )
  } catch(e:Exception) {
   android.util.Log.w("UsbPlayer","Unable to enable USB/startup receiver",e)
  }
  lastUsbPath=getSharedPreferences("usb",0).getString("lastCopiedUsbPath",null)
  buildChineseUi()
  if(intent?.getBooleanExtra(StartupReceiver.EXTRA_USB_MOUNTED,false)==true) scheduleUsbEventMessage(true)
  showStartupSplash()
  applySavedAudioSettings()
  applyImmersiveMode()
  if(android.os.Build.VERSION.SDK_INT>=23) {
   val missing=mutableListOf<String>()
   if(checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.READ_EXTERNAL_STORAGE)
   if(checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
   if(missing.isNotEmpty()) requestPermissions(missing.toTypedArray(),77)
  }
  setStatus("等待插入U盘",false)
  // Restore the last successful local copy before checking whether the USB drive is still attached.
  restoreCachedMediaOnStartup()
 }


 private fun showStartupSplash() {
  try {
   val decor=window.decorView as? android.view.ViewGroup ?: return
   var dismissed=false
   var splash:android.webkit.WebView?=null
   val dismissSplash:()->Unit = {
    val view=splash
    if(!dismissed && view!=null) {
     dismissed=true
     view.animate().alpha(0f).setDuration(260L).withEndAction {
      (view.parent as? android.view.ViewGroup)?.removeView(view)
      view.stopLoading()
      view.destroy()
      splash=null
     }.start()
    }
   }
   val webView=android.webkit.WebView(this).apply {
    setBackgroundColor(Color.WHITE)
    isVerticalScrollBarEnabled=false
    isHorizontalScrollBarEnabled=false
    overScrollMode=View.OVER_SCROLL_NEVER
    settings.javaScriptEnabled=false
    settings.allowFileAccess=true
    webViewClient=object:android.webkit.WebViewClient() {
     override fun onPageFinished(view:android.webkit.WebView?,url:String?) {
      // onPageFinished is delivered on the main thread after onCreate's
      // synchronous initialization work has returned to the event loop.
      handler.post { dismissSplash() }
     }
     override fun onReceivedError(
      view:android.webkit.WebView?,
      request:android.webkit.WebResourceRequest?,
      error:android.webkit.WebResourceError?
     ) {
      if(request?.isForMainFrame==true) handler.post { dismissSplash() }
     }
    }
    loadUrl("file:///android_asset/startup_splash.svg")
   }
   splash=webView
   decor.addView(webView,android.view.ViewGroup.LayoutParams(-1,-1))
   webView.bringToFront()
   // Safety fallback only; normal dismissal is tied to successful local page loading.\n   handler.postDelayed({ dismissSplash() },10000L)
  } catch(e:Exception) {
   android.util.Log.e("UsbPlayer","Startup splash could not be loaded",e)
  }
 }

 private fun showExitConfirmation() {
  val dialog=AlertDialog.Builder(this).create()
  val card=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_HORIZONTAL
   setPadding(dp(28),dp(24),dp(28),dp(24))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(246,250,253,255),Color.argb(238,218,238,255))).apply {
     cornerRadius=dp(24).toFloat()
     setStroke(dp(2),Color.argb(238,255,255,255))
    }
   elevation=dp(10).toFloat()
  }
  val heading=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
  }
  val powerIcon=SettingsIconView(this,"power",Color.WHITE).apply {
   contentDescription="退出播放器"
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(48,181,255),Color.rgb(16,111,226))).apply {
     shape=GradientDrawable.OVAL
     setStroke(dp(2),Color.argb(235,255,255,255))
    }
  }
  heading.addView(powerIcon,LinearLayout.LayoutParams(dp(64),dp(64)).apply { marginEnd=dp(18) })
  val titleColumn=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_VERTICAL
  }
  titleColumn.addView(TextView(this).apply {
   text="退出播放器"
   textSize=25f
   setTextColor(Color.rgb(13,48,105))
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   includeFontPadding=false
  })
  titleColumn.addView(TextView(this).apply {
   text="U盘多媒体播放器"
   textSize=15f
   setTextColor(Color.rgb(70,105,151))
   setPadding(0,dp(7),0,0)
  })
  heading.addView(titleColumn,LinearLayout.LayoutParams(0,-2,1f))
  card.addView(heading,LinearLayout.LayoutParams(-1,dp(70)))
  val message=TextView(this).apply {
   text="确定退出播放器吗？"
   textSize=19f
   setTextColor(Color.rgb(24,59,105))
   gravity=Gravity.CENTER
   setPadding(dp(8),dp(24),dp(8),dp(22))
  }
  card.addView(message,LinearLayout.LayoutParams(-1,-2))
  val divider=View(this).apply {
   setBackgroundColor(Color.argb(95,83,139,197))
  }
  card.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
  val buttons=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER
   setPadding(0,dp(22),0,0)
  }
  fun exitActionButton(text:String,primary:Boolean):TextView {
   return TextView(this).apply {
    this.text=text
    textSize=19f
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    setTextColor(if(primary) Color.WHITE else Color.rgb(17,57,111))
    gravity=Gravity.CENTER
    isClickable=true
    isFocusable=true
    background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
     if(primary) intArrayOf(Color.rgb(34,158,255),Color.rgb(25,91,218))
     else intArrayOf(Color.argb(242,255,255,255),Color.argb(225,221,239,255))).apply {
      cornerRadius=dp(14).toFloat()
      setStroke(dp(1),if(primary) Color.argb(245,255,255,255) else Color.rgb(166,207,244))
     }
    elevation=dp(3).toFloat()
    installRemoteFocus(this)
   }
  }
  val cancel=exitActionButton("取消",false).apply {
   setOnClickListener { dialog.dismiss() }
  }
  val confirm=exitActionButton("退出",true).apply {
   setOnClickListener {
    if(exitInProgress) return@setOnClickListener
    exitInProgress=true
    isEnabled=false
    dialog.dismiss()
    finish()
   }
  }
  buttons.addView(cancel,LinearLayout.LayoutParams(0,dp(58),1f).apply { marginEnd=dp(10) })
  buttons.addView(confirm,LinearLayout.LayoutParams(0,dp(58),1f).apply { marginStart=dp(10) })
  card.addView(buttons,LinearLayout.LayoutParams(-1,dp(80)))
  dialog.setView(card)
  dialog.setOnShowListener {
   dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
   dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
   dialog.window?.setDimAmount(0.18f)
   val width=(resources.displayMetrics.widthPixels-dp(64)).coerceAtMost(dp(560))
   dialog.window?.setLayout(width,WindowManager.LayoutParams.WRAP_CONTENT)
  }
  dialog.show()
  dialog.window?.decorView?.post { if(dialog.isShowing) cancel.requestFocus() }
 }

 private fun dp(v:Int)= (v*resources.displayMetrics.density+0.5f).toInt()
 private fun installRemoteFocus(view:View) {
  if(!view.isFocusable) return
  val focusOutline=GradientDrawable().apply {
   setColor(Color.argb(18,0,160,255))
   cornerRadius=dp(18).toFloat()
   setStroke(dp(2),Color.rgb(58,174,255))
  }
  view.setOnFocusChangeListener { target,hasFocus ->
   target.foreground=if(hasFocus) focusOutline else null
   target.animate().cancel()
   target.animate()
    .scaleX(if(hasFocus) 1.018f else 1f)
    .scaleY(if(hasFocus) 1.018f else 1f)
    .setDuration(120L)
    .start()
   target.elevation=dp(if(hasFocus) 9 else 5).toFloat()
   target.alpha=if(hasFocus) 1f else 0.96f
  }
 }
 private fun refreshHomeActionTileStates() {
  if(homeActionTiles.isEmpty()) return
  val active=hoveredHomeActionTile ?: focusedHomeActionTile ?: primaryHomeActionTile
  homeActionTiles.forEach { tile ->
   val selected=tile===active
   tile.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    if(selected) intArrayOf(Color.rgb(0,142,255),Color.rgb(0,78,220))
    else intArrayOf(Color.argb(228,252,254,255),Color.argb(205,220,238,255))).apply {
     cornerRadius=dp(22).toFloat()
     setStroke(dp(if(selected) 2 else 1),
      if(selected) Color.WHITE else Color.argb(225,255,255,255))
   }
   val tint=if(selected) Color.WHITE else Color.rgb(12,48,112)
   (tile.getChildAt(0) as? android.widget.ImageView)?.imageTintList=
    android.content.res.ColorStateList.valueOf(tint)
   (tile.getChildAt(1) as? TextView)?.setTextColor(tint)
   tile.elevation=dp(if(selected) 9 else 4).toFloat()
   tile.alpha=1f
  }
 }
 private fun focusHomeStart() {
  if(!::categoryButtons.isInitialized) return
  handler.post {
   if(!isFinishing && categoryButtons.visibility==View.VISIBLE && categoryButtons.childCount>0) {
    categoryButtons.getChildAt(0).requestFocus()
   }
  }
 }
 private fun handleHomeDirectionalKey(key:Int):Boolean {
  if(!::categoryButtons.isInitialized || !::buttons.isInitialized) return false
  val focused=currentFocus
  val topIndex=(0 until categoryButtons.childCount).firstOrNull {
   categoryButtons.getChildAt(it)===focused
  }
  val bottomIndex=(0 until buttons.childCount).firstOrNull {
   buttons.getChildAt(it)===focused
  }
  if(topIndex==null && bottomIndex==null) return false
  var row=if(topIndex!=null) 0 else 1
  var column=topIndex ?: bottomIndex ?: 0
  when(key) {
   android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
    column=(column-1).coerceAtLeast(0)
   }
   android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
    val last=if(row==0) categoryButtons.childCount-1 else buttons.childCount-1
    column=(column+1).coerceAtMost(last)
   }
   android.view.KeyEvent.KEYCODE_DPAD_UP -> {
    if(row==1) {
     row=0
     column=column.coerceAtMost(categoryButtons.childCount-1)
    }
   }
   android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
    if(row==0) {
     row=1
     column=column.coerceAtMost(buttons.childCount-1)
    }
   }
   else -> return false
  }
  val target=if(row==0) categoryButtons.getChildAt(column) else buttons.getChildAt(column)
  target?.requestFocus()
  return true
 }
 private fun rounded(color:Int, radius:Int=12):GradientDrawable=GradientDrawable().apply {
  setColor(color); cornerRadius=dp(radius).toFloat()
 }
 private fun label(text:String,size:Float,color:Int,bold:Boolean=false)=TextView(this).apply {
  this.text=text; textSize=size; setTextColor(color); gravity=Gravity.CENTER_VERTICAL
  if(bold) setTypeface(Typeface.DEFAULT,Typeface.BOLD)
 }
 private fun makeButton(text:String,color:Int,action:()->Unit)=Button(this).apply {
  this.text=text; textSize=16f; setTextColor(Color.WHITE); isAllCaps=false
  background=rounded(color,10); setPadding(dp(10),dp(7),dp(10),dp(7))
  setOnClickListener { action() }
 }
 private fun makeModernTile(title:String,subtitle:String,color:Int,action:()->Unit):LinearLayout {
  val symbol=when(title) {
   "视频播放" -> "▶"
   "图片浏览" -> "▧"
   "播放设置" -> "⚙"
   "重新扫描U盘" -> "↻"
   "退出程序" -> "⏻"
   else -> "•"
  }
  val tile=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(238,34,67,108),Color.argb(220,15,36,65))).apply {
     cornerRadius=dp(18).toFloat()
     setStroke(dp(1),Color.argb(145,150,200,245))
   }
   isClickable=true
   isFocusable=true
   setPadding(dp(12),dp(8),dp(12),dp(8))
   elevation=dp(3).toFloat()
  }
  tile.addView(TextView(this).apply {
   text=symbol
   textSize=29f
   setTextColor(Color.rgb(220,240,255))
   gravity=Gravity.CENTER
  },LinearLayout.LayoutParams(-1,0,1.15f))
  tile.addView(TextView(this).apply {
   text=title
   textSize=17f
   setTextColor(Color.WHITE)
   gravity=Gravity.CENTER
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
  })
  tile.addView(TextView(this).apply {
   text=subtitle
   textSize=11f
   setTextColor(Color.rgb(174,205,235))
   gravity=Gravity.CENTER
  })
  tile.setOnClickListener { action() }
  installRemoteFocus(tile)
  return tile
 }
 private fun buildChineseUi() {
  val navy=Color.rgb(9,43,116)
  val deep=Color.rgb(9,52,139)
  val white=Color.WHITE
  fun glass(bg:Int,stroke:Int=Color.argb(190,255,255,255),radius:Int=18)=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(bg,Color.argb(225,210,231,255))).apply { cornerRadius=dp(radius).toFloat(); setStroke(dp(1),stroke) }
  homeActionTiles.clear()
  focusedHomeActionTile=null
  hoveredHomeActionTile=null
  primaryHomeActionTile=null
  fun actionTile(title:String,icon:String,primary:Boolean,action:()->Unit):LinearLayout {
   val tile=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER
    background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
     intArrayOf(Color.argb(228,252,254,255),Color.argb(205,220,238,255))).apply {
      cornerRadius=dp(22).toFloat()
      setStroke(dp(1),Color.argb(225,255,255,255))
     }
    setPadding(dp(10),dp(8),dp(10),dp(8))
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    elevation=dp(5).toFloat()
   }
   val fg=Color.rgb(10,35,91)
   val iconRes=when(icon) {
    "play" -> R.drawable.ic_play
    "images" -> R.drawable.ic_images
    "settings" -> R.drawable.ic_settings
    "refresh" -> R.drawable.ic_refresh
    "logout" -> R.drawable.ic_logout
    else -> R.drawable.ic_play
   }
   val iconView=android.widget.ImageView(this).apply {
    setImageResource(iconRes)
    imageTintList=android.content.res.ColorStateList.valueOf(fg)
    scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
    contentDescription=title
   }
   tile.addView(iconView,LinearLayout.LayoutParams(dp(38),dp(38)).apply { marginEnd=dp(12) })
   val titleView=TextView(this).apply {
    text=title
    textSize=20f
    setTextColor(fg)
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    gravity=Gravity.CENTER_VERTICAL
   }
   tile.addView(titleView)
   homeActionTiles.add(tile)
   if(primary) primaryHomeActionTile=tile
   tile.setOnFocusChangeListener { target,hasFocus ->
    if(hasFocus) focusedHomeActionTile=target
    else if(focusedHomeActionTile===target) focusedHomeActionTile=null
    refreshHomeActionTileStates()
   }
   tile.setOnHoverListener { target,event ->
    when(event.action) {
     android.view.MotionEvent.ACTION_HOVER_ENTER -> hoveredHomeActionTile=target
     android.view.MotionEvent.ACTION_HOVER_EXIT -> if(hoveredHomeActionTile===target) hoveredHomeActionTile=null
    }
    refreshHomeActionTileStates()
    false
   }
   tile.setOnClickListener {
    tile.requestFocus()
    action()
   }
   refreshHomeActionTileStates()
   return tile
  }
  rootPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   // Resolution-independent light tech wallpaper; keep the home layout and controls unchanged.
   background=HomeTechBackgroundDrawable()
   setPadding(dp(14),dp(8),dp(14),dp(8))
  }
  headerPanel=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(dp(12),dp(3),dp(12),dp(3))
   background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
    intArrayOf(Color.argb(238,255,255,255),Color.argb(218,228,242,255))).apply {
     cornerRadius=dp(22).toFloat()
     setStroke(dp(1),Color.argb(235,255,255,255))
   }
   elevation=dp(5).toFloat()
  }
  val logo=TextView(this).apply {
   text="▶"; textSize=36f; gravity=Gravity.CENTER; setTextColor(white)
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(0,225,255),Color.rgb(0,70,220))).apply { cornerRadius=dp(18).toFloat(); setStroke(dp(3),Color.rgb(100,235,255)) }
  }
  headerPanel.addView(logo,LinearLayout.LayoutParams(dp(76),dp(66)).apply { marginEnd=dp(20) })
  val heading=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL }
  heading.addView(label("U盘多媒体播放器",29f,navy,true))
  heading.addView(label("高清本地播放 · U盘自动更新",14f,Color.rgb(54,94,151)))
  headerPanel.addView(heading,LinearLayout.LayoutParams(0,-1,1f))
  val clock=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
    intArrayOf(Color.argb(236,255,255,255),Color.argb(218,221,239,255))).apply {
     cornerRadius=dp(32).toFloat()
     setStroke(dp(1),Color.argb(235,255,255,255))
    }
   elevation=dp(4).toFloat()
   setPadding(dp(14),dp(5),dp(14),dp(5))
  }
  clockTimeView=label("",34f,navy,true).apply { gravity=Gravity.CENTER; includeFontPadding=false }
  val clockDivider=View(this).apply { setBackgroundColor(Color.argb(210,255,255,255)) }
  val dateColumn=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL }
  clockDateView=label("",16f,navy,true).apply { gravity=Gravity.CENTER_VERTICAL; includeFontPadding=false }
  clockWeekdayView=label("",15f,Color.rgb(49,91,148),true).apply { gravity=Gravity.CENTER_VERTICAL; includeFontPadding=false }
  dateColumn.addView(clockDateView)
  dateColumn.addView(clockWeekdayView)
  clock.addView(clockTimeView,LinearLayout.LayoutParams(dp(105),-1))
  clock.addView(clockDivider,LinearLayout.LayoutParams(dp(1),dp(34)).apply { leftMargin=dp(8); rightMargin=dp(10) })
  clock.addView(dateColumn,LinearLayout.LayoutParams(dp(146),-1))
  headerPanel.addView(clock,LinearLayout.LayoutParams(dp(310),dp(62)))
  rootPanel.addView(headerPanel,LinearLayout.LayoutParams(-1,dp(78)))

  statusPanel=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
    intArrayOf(Color.argb(242,255,255,255),Color.argb(222,222,239,255))).apply {
     cornerRadius=dp(17).toFloat()
     setStroke(dp(1),Color.argb(235,255,255,255))
    }
   elevation=dp(4).toFloat()
   setPadding(dp(18),dp(6),dp(18),dp(6))
  }
  statusPanel.addView(android.widget.ImageView(this).apply {
   setImageResource(R.drawable.ic_usb)
   imageTintList=android.content.res.ColorStateList.valueOf(Color.rgb(0,105,220))
   scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
  },LinearLayout.LayoutParams(dp(24),dp(24)).apply { marginEnd=dp(9) })
  statusDot=label("●",16f,Color.rgb(0,255,115),true)
  statusPanel.addView(statusDot)
  info=label("U盘未连接",19f,navy,true)
  statusPanel.addView(info,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(9) })
  storageInfoLabel=label("本机存储 -- · 剩余 --",15f,navy,true).apply {
   maxLines=1
   ellipsize=android.text.TextUtils.TruncateAt.END
  }
  statusPanel.addView(storageInfoLabel,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(16) })
  updateDeviceStorageInfo()
  val mediaCounts=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
  val videoCountGroup=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
  videoCountGroup.addView(android.widget.ImageView(this).apply {
   setImageResource(R.drawable.ic_play)
   imageTintList=android.content.res.ColorStateList.valueOf(navy)
   scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
  },LinearLayout.LayoutParams(dp(20),dp(20)).apply { marginEnd=dp(5) })
  videoCountLabel=label("视频 0 个",17f,navy,true)
  videoCountGroup.addView(videoCountLabel)
  mediaCounts.addView(videoCountGroup,LinearLayout.LayoutParams(-2,-1).apply { marginEnd=dp(22) })
  val imageCountGroup=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
  imageCountGroup.addView(android.widget.ImageView(this).apply {
   setImageResource(R.drawable.ic_images)
   imageTintList=android.content.res.ColorStateList.valueOf(navy)
   scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
  },LinearLayout.LayoutParams(dp(20),dp(20)).apply { marginEnd=dp(5) })
  imageCountLabel=label("图片 0 张",17f,navy,true)
  imageCountGroup.addView(imageCountLabel)
  mediaCounts.addView(imageCountGroup)
  count=label("",1f,white)
  count.visibility=View.GONE
  statusPanel.addView(mediaCounts)


  stagePanel=FrameLayout(this).apply {
   // The unused home center stays fully transparent so the wallpaper shows through.
   background=ColorDrawable(Color.TRANSPARENT)
   foreground=null
   minimumHeight=dp(190)
   clipToOutline=false
  }
  image=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP; visibility=View.GONE }
  swipeNeighborImage=ImageView(this).apply {
   scaleType=image.scaleType
   visibility=View.GONE
   isClickable=false
   isFocusable=false
   contentDescription="图片滑动预览"
  }
  video=CropVideoView(this).apply {
   // Keep the original SurfaceView renderer and default to the existing fill-screen crop behavior.
   visibility=View.GONE
  }
  applyDisplayScaleMode(getSharedPreferences("player",0).getInt("displayScaleMode",1))
  // Empty transparent placeholder: keep the home layout spacing without
  // displaying the planned future-feature icon, title, or explanatory text.
  idlePanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   background=ColorDrawable(Color.TRANSPARENT)
   setPadding(0,0,0,0)
  }
  stagePanel.addView(video,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
  // Keep the incoming photo below the current photo so both move together during a swipe.
  stagePanel.addView(swipeNeighborImage,FrameLayout.LayoutParams(-1,-1))
  stagePanel.addView(image,FrameLayout.LayoutParams(-1,-1))
  stagePanel.addView(idlePanel,FrameLayout.LayoutParams(-1,-1))

  calendarPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   setPadding(dp(14),dp(12),dp(14),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(231,244,255),Color.rgb(218,235,251),Color.rgb(235,244,255)))
   visibility=View.GONE
  }
  val displayMetrics=resources.displayMetrics
  val calendarCardWidth=(displayMetrics.widthPixels-dp(48)).coerceAtMost(dp(1060)).coerceAtLeast(dp(240))
  val calendarCardHeight=(displayMetrics.heightPixels-dp(44)).coerceAtMost(dp(740)).coerceAtLeast(dp(360))
  val dayCircleSize=((calendarCardHeight-dp(230))/6).coerceIn(dp(36),dp(56))
  val calendarCard=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   setPadding(dp(20),dp(12),dp(20),dp(10))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(255,255,255),Color.rgb(249,252,255))).apply {
     cornerRadius=dp(20).toFloat()
     setStroke(dp(1),Color.rgb(220,232,245))
    }
   elevation=dp(9).toFloat()
  }

  val selectedDateHeader=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
  }
  val selectedDateTextColumn=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_VERTICAL
  }
  calendarTodayLabel=label("",21f,Color.rgb(36,42,52),true).apply {
   includeFontPadding=false
  }
  calendarLunarLabel=label("",16f,Color.rgb(105,112,124),false).apply {
   includeFontPadding=false
  }
  selectedDateTextColumn.addView(calendarTodayLabel,LinearLayout.LayoutParams(-1,dp(34)))
  selectedDateTextColumn.addView(calendarLunarLabel,LinearLayout.LayoutParams(-1,dp(26)))
  selectedDateHeader.addView(selectedDateTextColumn,LinearLayout.LayoutParams(0,-1,1f))
  calendarClockLabel=label("⌄",25f,Color.rgb(90,100,115),false).apply {
   gravity=Gravity.CENTER
   background=GradientDrawable().apply {
    setColor(Color.rgb(249,251,254))
    cornerRadius=dp(10).toFloat()
    setStroke(dp(1),Color.rgb(225,231,238))
   }
   isClickable=true
   isFocusable=true
   isFocusableInTouchMode=true
  }
  selectedDateHeader.addView(calendarClockLabel,LinearLayout.LayoutParams(dp(42),dp(38)))
  calendarCard.addView(selectedDateHeader,LinearLayout.LayoutParams(-1,dp(64)))
  calendarCard.addView(View(this).apply { setBackgroundColor(Color.rgb(232,235,239)) },
   LinearLayout.LayoutParams(-1,dp(1)))

  val monthHeader=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(0,dp(7),0,dp(4))
  }
  calendarMonthLabel=label("",24f,Color.rgb(38,43,52),true).apply {
   includeFontPadding=false
  }
  monthHeader.addView(calendarMonthLabel,LinearLayout.LayoutParams(0,dp(48),1f))
  fun calendarArrowButton(title:String,description:String,action:()->Unit)=label(title,22f,Color.rgb(105,111,121),true).apply {
   gravity=Gravity.CENTER
   background=GradientDrawable().apply {
    setColor(Color.rgb(250,251,253))
    cornerRadius=dp(9).toFloat()
   }
   isClickable=true
   isFocusable=true
   isFocusableInTouchMode=true
   contentDescription=description
   setOnClickListener { action() }
   setOnFocusChangeListener { target,hasFocus ->
    target.background=GradientDrawable().apply {
     setColor(if(hasFocus) Color.rgb(230,242,255) else Color.rgb(250,251,253))
     cornerRadius=dp(9).toFloat()
     if(hasFocus) setStroke(dp(2),Color.rgb(35,135,235))
    }
   }
  }
  val previousMonthButton=calendarArrowButton("‹","上一个月") { shiftCalendarMonth(-1) }
  val nextMonthButton=calendarArrowButton("›","下一个月") { shiftCalendarMonth(1) }
  monthHeader.addView(previousMonthButton,LinearLayout.LayoutParams(dp(42),dp(38)).apply { marginEnd=dp(8) })
  monthHeader.addView(nextMonthButton,LinearLayout.LayoutParams(dp(42),dp(38)))
  calendarCard.addView(monthHeader,LinearLayout.LayoutParams(-1,dp(52)))

  val weekdayGrid=GridLayout(this).apply {
   columnCount=7
   rowCount=1
   useDefaultMargins=false
  }
  listOf("一","二","三","四","五","六","日").forEachIndexed { index,day ->
   val dayLabel=label(day,15f,Color.rgb(70,76,86),true).apply {
    gravity=Gravity.CENTER
    includeFontPadding=false
   }
   calendarWeekdayCells.add(dayLabel)
   weekdayGrid.addView(dayLabel,GridLayout.LayoutParams(
    GridLayout.spec(0),GridLayout.spec(index,1f)
   ).apply {
    width=0
    height=dp(36)
    setMargins(dp(2),0,dp(2),0)
   })
  }
  calendarCard.addView(weekdayGrid,LinearLayout.LayoutParams(-1,dp(38)))

  val calendarGrid=GridLayout(this).apply {
   columnCount=7
   rowCount=6
   useDefaultMargins=false
  }
  calendarDayCells.clear()
  calendarDayDates.clear()
  repeat(42) { calendarDayDates.add(null) }
  repeat(42) { index ->
   val cellFrame=FrameLayout(this)
   val cell=label("",17f,Color.rgb(35,43,55),false).apply {
    gravity=Gravity.CENTER
    includeFontPadding=false
    setLineSpacing(-dp(2).toFloat(),1f)
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    contentDescription="日历日期"
    setOnFocusChangeListener { target,hasFocus ->
     target.foreground=if(hasFocus) GradientDrawable().apply {
      shape=GradientDrawable.OVAL
      setColor(Color.TRANSPARENT)
      setStroke(dp(2),Color.rgb(75,157,238))
     } else null
     target.elevation=dp(if(hasFocus) 4 else 0).toFloat()
    }
    setOnClickListener {
     val chosen=calendarDayDates.getOrNull(index) ?: return@setOnClickListener
     calendarSelectedDate=chosen.clone() as java.util.Calendar
     if(chosen.get(java.util.Calendar.MONTH)!=calendarDisplayedMonth.get(java.util.Calendar.MONTH) ||
      chosen.get(java.util.Calendar.YEAR)!=calendarDisplayedMonth.get(java.util.Calendar.YEAR)) {
      calendarDisplayedMonth=(chosen.clone() as java.util.Calendar).apply {
       set(java.util.Calendar.DAY_OF_MONTH,1)
      }
     }
     updateCalendarDisplay()
    }
   }
   calendarDayCells.add(cell)
   cellFrame.addView(cell,FrameLayout.LayoutParams(dayCircleSize,dayCircleSize,Gravity.CENTER))
   calendarGrid.addView(cellFrame,GridLayout.LayoutParams(
    GridLayout.spec(index/7,1f),GridLayout.spec(index%7,1f)
   ).apply {
    width=0
    height=0
    setMargins(dp(2),dp(1),dp(2),dp(1))
   })
  }
  calendarCard.addView(calendarGrid,LinearLayout.LayoutParams(-1,0,1f))

  val calendarFooter=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(0,dp(5),0,0)
  }
  calendarFooterLabel=label("",13f,Color.rgb(90,102,118),false).apply {
   includeFontPadding=false
   maxLines=2
   ellipsize=android.text.TextUtils.TruncateAt.END
  }
  calendarFooter.addView(calendarFooterLabel,LinearLayout.LayoutParams(0,dp(42),1f))
  fun calendarFooterButton(title:String,action:()->Unit)=label(title,14f,Color.rgb(38,91,151),true).apply {
   gravity=Gravity.CENTER
   background=GradientDrawable().apply {
    setColor(Color.rgb(244,248,253))
    cornerRadius=dp(9).toFloat()
    setStroke(dp(1),Color.rgb(224,233,243))
   }
   isClickable=true
   isFocusable=true
   isFocusableInTouchMode=true
   setOnClickListener { action() }
   setOnFocusChangeListener { target,hasFocus ->
    target.background=GradientDrawable().apply {
     setColor(if(hasFocus) Color.rgb(225,240,255) else Color.rgb(244,248,253))
     cornerRadius=dp(9).toFloat()
     setStroke(dp(if(hasFocus) 2 else 1),if(hasFocus) Color.rgb(45,137,225) else Color.rgb(224,233,243))
    }
   }
  }
  fun resetCalendarToToday() {
   val today=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
   calendarSelectedDate=today.clone() as java.util.Calendar
   calendarDisplayedMonth=(today.clone() as java.util.Calendar).apply {
    set(java.util.Calendar.DAY_OF_MONTH,1)
    set(java.util.Calendar.HOUR_OF_DAY,0)
    set(java.util.Calendar.MINUTE,0)
    set(java.util.Calendar.SECOND,0)
    set(java.util.Calendar.MILLISECOND,0)
   }
   updateCalendarDisplay()
  }
  val todayButton=calendarFooterButton("今天") { resetCalendarToToday() }
  val backButton=calendarFooterButton("返回") { returnToMainMenu() }
  calendarFooter.addView(todayButton,LinearLayout.LayoutParams(dp(66),dp(38)).apply { marginEnd=dp(8) })
  calendarFooter.addView(backButton,LinearLayout.LayoutParams(dp(66),dp(38)))
  calendarCard.addView(calendarFooter,LinearLayout.LayoutParams(-1,dp(48)))
  calendarClockLabel.setOnClickListener { resetCalendarToToday() }

  calendarPanel.addView(calendarCard,LinearLayout.LayoutParams(calendarCardWidth,calendarCardHeight).apply {
   gravity=Gravity.CENTER
  })
  stagePanel.addView(calendarPanel,FrameLayout.LayoutParams(-1,-1))

  videoControls=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(20),dp(10),dp(20),dp(10))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(238,255,255,255),Color.argb(218,222,239,255))).apply {
     cornerRadius=dp(18).toFloat()
     setStroke(dp(1),Color.argb(245,255,255,255))
   }
   elevation=dp(8).toFloat()
   visibility=View.GONE
   isClickable=true
  }
  videoControlProgress=SeekBar(this).apply {
   max=1000
   isFocusable=false
   progressTintList=android.content.res.ColorStateList.valueOf(Color.rgb(0,112,245))
   thumbTintList=android.content.res.ColorStateList.valueOf(Color.rgb(255,255,255))
  }
  videoControlProgress.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
   override fun onStartTrackingTouch(seekBar:SeekBar?) { draggingProgress=true }
   override fun onStopTrackingTouch(seekBar:SeekBar?) { draggingProgress=false; try { if(video.duration>0) video.seekTo(video.duration*videoControlProgress.progress/1000) } catch (_:Exception) {}; showVideoControls() }
   override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean) {}
  })
  videoControls.addView(videoControlProgress,LinearLayout.LayoutParams(-1,dp(30)))
  val vc=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
  fun vbtn(t:String,fn:()->Unit)=Button(this).apply {
   text=t
   textSize=16f
   isAllCaps=false
   minWidth=0
   minimumWidth=0
   minHeight=0
   minimumHeight=0
   setPadding(dp(8),0,dp(8),0)
   gravity=Gravity.CENTER
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   val primary=(t=="暂停" || t=="播放")
   setTextColor(if(primary) Color.WHITE else Color.rgb(16,54,117))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    if(primary) intArrayOf(Color.rgb(0,142,255),Color.rgb(0,78,220))
    else intArrayOf(Color.argb(240,255,255,255),Color.argb(220,222,239,255))).apply {
     cornerRadius=dp(13).toFloat()
     setStroke(dp(1),Color.argb(235,255,255,255))
    }
   installRemoteFocus(this)
   setOnClickListener { fn(); showVideoControls() }
  }
  vc.addView(vbtn("上一项"){previous()},LinearLayout.LayoutParams(0,dp(46),1f).apply { marginEnd=dp(7) })
  videoControlPlay=vbtn("暂停"){togglePlayback(); updatePlaybackControlLabel()}
  vc.addView(videoControlPlay,LinearLayout.LayoutParams(0,dp(46),1f).apply { marginStart=dp(7); marginEnd=dp(7) })
  vc.addView(vbtn("下一项"){advance()},LinearLayout.LayoutParams(0,dp(46),1f).apply { marginStart=dp(7) })
  videoControls.addView(vc)
  video.setOnTouchListener(createPlaybackTouchListener(false))
  image.setOnTouchListener(createPlaybackTouchListener(true))
  stagePanel.addView(videoControls,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
  hiddenMenuHotspot=View(this).apply { alpha=0.01f; isClickable=true; contentDescription="返回主菜单"; visibility=View.GONE; setOnClickListener { returnToMainMenu() } }
  stagePanel.addView(hiddenMenuHotspot,FrameLayout.LayoutParams(dp(90),dp(70),Gravity.BOTTOM or Gravity.RIGHT))
  usbEventOverlay=TextView(this).apply {
   text="U盘已插入"
   textSize=27f
   setTextColor(Color.WHITE)
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   gravity=Gravity.CENTER
   includeFontPadding=false
   setPadding(dp(34),dp(20),dp(34),dp(20))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(24,154,112),Color.rgb(0,105,190))).apply {
     cornerRadius=dp(22).toFloat()
     setStroke(dp(2),Color.argb(235,255,255,255))
    }
   elevation=dp(18).toFloat()
   visibility=View.GONE
   isClickable=false
  }
  stagePanel.addView(usbEventOverlay,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))

  rootPanel.addView(stagePanel,LinearLayout.LayoutParams(-1,0,1f).apply { bottomMargin=dp(10) })
  categoryButtons=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER; setPadding(0,dp(3),0,dp(5)) }
  categoryButtons.addView(actionTile("视频播放","play",true){startCategory("video")},LinearLayout.LayoutParams(0,dp(78),1f).apply { marginEnd=dp(4) })
  categoryButtons.addView(actionTile("图片浏览","images",false){startCategory("image")},LinearLayout.LayoutParams(0,dp(78),1f).apply { marginStart=dp(4); marginEnd=dp(4) })
  categoryButtons.addView(actionTile("播放设置","settings",false){showPlaybackSettings()},LinearLayout.LayoutParams(0,dp(78),1f).apply { marginStart=dp(4) })
  rootPanel.addView(categoryButtons,LinearLayout.LayoutParams(-1,dp(86)))
  buttons=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER; setPadding(0,dp(2),0,dp(2)) }
  buttons.addView(actionTile("U盘扫描","refresh",false) {
   val mounted=findMountedUsbRoot()
   if(mounted!=null) scheduleUsbCopy(mounted) else savedUri()?.let { scheduleUsbCopy(it) } ?: setStatus("请重新插入U盘",false)
  },LinearLayout.LayoutParams(0,dp(62),1f).apply { marginStart=dp(100); marginEnd=dp(7) })
  homeCalendarButton=label("中国日历",14f,Color.rgb(0,91,190),true).apply {
   gravity=Gravity.CENTER
   includeFontPadding=false
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(248,255,255,255),Color.argb(230,216,237,255))).apply {
     cornerRadius=dp(12).toFloat()
     setStroke(dp(1),Color.rgb(105,171,232))
    }
   isClickable=true
   isFocusable=true
   isFocusableInTouchMode=true
   contentDescription="打开中国日历"
   setOnFocusChangeListener { target,hasFocus ->
    target.foreground=if(hasFocus) GradientDrawable().apply {
     setColor(Color.argb(18,0,125,235))
     cornerRadius=dp(12).toFloat()
     setStroke(dp(2),Color.rgb(35,139,242))
    } else null
    target.elevation=dp(if(hasFocus) 6 else 2).toFloat()
   }
   setOnClickListener { startCategory("calendar") }
  }
  buttons.addView(homeCalendarButton,LinearLayout.LayoutParams(dp(88),dp(62)).apply {
   marginStart=dp(7)
   marginEnd=dp(7)
  })
  buttons.addView(actionTile("退出程序","logout",false) {
   showExitConfirmation()
  },LinearLayout.LayoutParams(0,dp(62),1f).apply { marginStart=dp(7); marginEnd=dp(100) })
  rootPanel.addView(buttons,LinearLayout.LayoutParams(-1,dp(66)))
  rootPanel.addView(statusPanel,LinearLayout.LayoutParams(-1,dp(58)).apply {
   topMargin=dp(6)
   bottomMargin=dp(2)
  })
  setContentView(rootPanel)
  applyDisplayBrightness(getSharedPreferences("player",0).getInt("displayBrightnessPercent",-1))
  focusHomeStart()
  handler.removeCallbacks(progressUpdater)
  handler.post(progressUpdater)
  handler.removeCallbacks(clockUpdater)
  handler.post(clockUpdater)
 }
 private fun applyDisplayScaleMode(mode:Int) {
  val safeMode=mode.coerceIn(0,2)
  if(::image.isInitialized) {
   image.scaleType=when(safeMode) {
    0 -> ImageView.ScaleType.FIT_CENTER
    2 -> ImageView.ScaleType.FIT_XY
    else -> ImageView.ScaleType.CENTER_CROP
   }
  }
  if(::swipeNeighborImage.isInitialized && ::image.isInitialized) swipeNeighborImage.scaleType=image.scaleType
  if(::video.isInitialized) video.setScaleMode(safeMode)
 }

 private fun applyDisplayBrightness(percent:Int) {
  val brightness=if(percent<0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
   else percent.coerceIn(1,100)/100f
  fun apply(target:android.view.Window?) {
   if(target==null) return
   try {
    val attributes=target.attributes
    attributes.screenBrightness=brightness
    target.attributes=attributes
   } catch(e:Exception) {
    android.util.Log.w("UsbPlayer","Unable to apply app display brightness to window",e)
   }
  }
  apply(window)
  if(activeSettingsWindow!==window) apply(activeSettingsWindow)
 }

 private fun shiftCalendarMonth(delta:Int) {
  val nextMonth=calendarDisplayedMonth.clone() as java.util.Calendar
  nextMonth.add(java.util.Calendar.MONTH,delta)
  val wantedDay=calendarSelectedDate.get(java.util.Calendar.DAY_OF_MONTH)
  nextMonth.set(java.util.Calendar.DAY_OF_MONTH,wantedDay.coerceAtMost(nextMonth.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)))
  calendarDisplayedMonth=nextMonth
  calendarSelectedDate=nextMonth.clone() as java.util.Calendar
  updateCalendarDisplay()
 }


 private fun updateCalendarDisplay() {
  if(!::calendarMonthLabel.isInitialized || calendarDayCells.isEmpty()) return
  // The renderer updates dates by index; keep the backing list sized to all 42 cells
  // before the first clock refresh runs during app startup.
  if(calendarDayDates.size!=calendarDayCells.size) {
   calendarDayDates.clear()
   repeat(calendarDayCells.size) { calendarDayDates.add(null) }
  }
  val prefs=getSharedPreferences("player",0)
  val chinaTimeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")
  val now=java.util.Calendar.getInstance(chinaTimeZone)
  val selected=calendarSelectedDate.clone() as java.util.Calendar
  val selectedYear=selected.get(java.util.Calendar.YEAR)
  val selectedMonth=selected.get(java.util.Calendar.MONTH)+1
  val selectedDay=selected.get(java.util.Calendar.DAY_OF_MONTH)
  val selectedSolar=com.nlf.calendar.Solar(selectedYear,selectedMonth,selectedDay)
  val selectedLunar=selectedSolar.lunar
  val datePattern=if(prefs.getInt("calendarDateFormat",0)==1) "yyyy-MM-dd，EEEE" else "M月d日，EEEE"
  val dateFormatter=java.text.SimpleDateFormat(datePattern,java.util.Locale.CHINA).apply {
   timeZone=chinaTimeZone
  }
  val monthFormatter=java.text.SimpleDateFormat("yyyy年M月",java.util.Locale.CHINA).apply {
   timeZone=chinaTimeZone
  }
  calendarMonthLabel.text=monthFormatter.format(calendarDisplayedMonth.time)
  calendarTodayLabel.text=dateFormatter.format(selected.time)
  calendarLunarLabel.text=selectedLunar.monthInChinese+"月"+selectedLunar.dayInChinese
  calendarClockLabel.text="⌄"

  val selectedEvents=mutableListOf<String>()
  val selectedHoliday=com.nlf.calendar.util.HolidayUtil.getHoliday(selectedYear,selectedMonth,selectedDay)
  if(selectedHoliday!=null) selectedEvents.add(
   selectedHoliday.name+(if(selectedHoliday.isWork()) "（调休上班）" else "（放假）")
  )
  if(selectedLunar.jieQi.isNotEmpty()) selectedEvents.add(selectedLunar.jieQi)
  selectedEvents.addAll(selectedLunar.festivals)
  selectedEvents.addAll(selectedSolar.festivals)
  selectedEvents.addAll(selectedLunar.otherFestivals)
  val selectedEventText=selectedEvents.distinct().joinToString(" · ")
  calendarFooterLabel.text=if(selectedEventText.isNotEmpty()) "节气 / 节日："+selectedEventText else "中国农历 · 二十四节气 · 传统节日"

  val weekStart=if(prefs.getInt("calendarWeekStart",java.util.Calendar.MONDAY)==java.util.Calendar.SUNDAY)
   java.util.Calendar.SUNDAY else java.util.Calendar.MONDAY
  val weekdayNames=if(weekStart==java.util.Calendar.MONDAY)
   listOf("一","二","三","四","五","六","日") else listOf("日","一","二","三","四","五","六")
  calendarWeekdayCells.forEachIndexed { index,cell ->
   if(index<weekdayNames.size) cell.text=weekdayNames[index]
  }

  val month=calendarDisplayedMonth.clone() as java.util.Calendar
  month.set(java.util.Calendar.DAY_OF_MONTH,1)
  month.set(java.util.Calendar.HOUR_OF_DAY,0)
  month.set(java.util.Calendar.MINUTE,0)
  month.set(java.util.Calendar.SECOND,0)
  month.set(java.util.Calendar.MILLISECOND,0)
  val offset=(month.get(java.util.Calendar.DAY_OF_WEEK)-weekStart+7)%7
  val gridStart=month.clone() as java.util.Calendar
  gridStart.add(java.util.Calendar.DAY_OF_MONTH,-offset)
  val todayYear=now.get(java.util.Calendar.YEAR)
  val todayMonth=now.get(java.util.Calendar.MONTH)
  val todayDay=now.get(java.util.Calendar.DAY_OF_MONTH)

  for(index in calendarDayCells.indices) {
   val cell=calendarDayCells[index]
   val cellDate=gridStart.clone() as java.util.Calendar
   cellDate.add(java.util.Calendar.DAY_OF_MONTH,index)
   calendarDayDates[index]=cellDate
   val cellYear=cellDate.get(java.util.Calendar.YEAR)
   val cellMonth=cellDate.get(java.util.Calendar.MONTH)+1
   val day=cellDate.get(java.util.Calendar.DAY_OF_MONTH)
   val isCurrentMonth=cellYear==calendarDisplayedMonth.get(java.util.Calendar.YEAR) &&
    cellDate.get(java.util.Calendar.MONTH)==calendarDisplayedMonth.get(java.util.Calendar.MONTH)
   val cellSolar=com.nlf.calendar.Solar(cellYear,cellMonth,day)
   val cellLunar=cellSolar.lunar
   val events=mutableListOf<String>()
   if(cellLunar.jieQi.isNotEmpty()) events.add(cellLunar.jieQi)
   events.addAll(cellLunar.festivals)
   events.addAll(cellSolar.festivals)
   events.addAll(cellLunar.otherFestivals)
   val cellHoliday=com.nlf.calendar.util.HolidayUtil.getHoliday(cellYear,cellMonth,day)
   val eventText=cellHoliday?.let {
    if(it.isWork()) "调休上班" else it.name
   } ?: events.distinct().firstOrNull().orEmpty()
   val lowerText=if(eventText.isNotEmpty()) eventText.take(5) else cellLunar.dayInChinese
   val dayText=day.toString()
   val display=android.text.SpannableString(dayText+"\n"+lowerText)
   val lowerStart=dayText.length+1
   display.setSpan(android.text.style.RelativeSizeSpan(1.0f),0,dayText.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
   if(lowerStart<display.length) {
    display.setSpan(android.text.style.RelativeSizeSpan(0.58f),lowerStart,display.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val lunarColor=when {
     selectedYear==cellYear && selectedMonth==cellMonth && selectedDay==day -> Color.WHITE
     !isCurrentMonth -> Color.rgb(165,171,180)
     eventText.isNotEmpty() -> Color.rgb(0,118,155)
     else -> Color.rgb(116,124,137)
    }
    display.setSpan(android.text.style.ForegroundColorSpan(lunarColor),lowerStart,display.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
   }
   cell.text=display
   cell.contentDescription="公历"+cellYear+"年"+cellMonth+"月"+day+"日，农历"+cellLunar.monthInChinese+"月"+cellLunar.dayInChinese+(if(eventText.isNotEmpty()) "，"+eventText else "")
   val isToday=cellYear==todayYear && cellDate.get(java.util.Calendar.MONTH)==todayMonth && day==todayDay
   val isSelected=selectedYear==cellYear && selectedMonth==cellMonth && selectedDay==day
   cell.background=when {
    isSelected -> GradientDrawable().apply {
     shape=GradientDrawable.OVAL
     setColor(Color.rgb(0,113,218))
     setStroke(dp(1),Color.rgb(0,113,218))
    }
    isToday -> GradientDrawable().apply {
     shape=GradientDrawable.OVAL
     setColor(Color.TRANSPARENT)
     setStroke(dp(2),Color.rgb(52,142,224))
    }
    else -> null
   }
   cell.setTextColor(when {
    isSelected -> Color.WHITE
    !isCurrentMonth -> Color.rgb(165,171,180)
    else -> Color.rgb(35,43,55)
   })
   cell.alpha=if(isCurrentMonth) 1f else 0.58f
  }
 }

 private fun showCalendarMode() {
  if(!::calendarPanel.isInitialized) return
  val today=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
  calendarSelectedDate=today.clone() as java.util.Calendar
  calendarDisplayedMonth=(today.clone() as java.util.Calendar).apply {
   set(java.util.Calendar.DAY_OF_MONTH,1)
   set(java.util.Calendar.HOUR_OF_DAY,0)
   set(java.util.Calendar.MINUTE,0)
   set(java.util.Calendar.SECOND,0)
   set(java.util.Calendar.MILLISECOND,0)
  }
  getSharedPreferences("player",0).edit().putInt("mode",3).apply()
  playbackGeneration++
  cancelScheduledImageAdvance()
  imagePaused=false
  try { video.stopPlayback() } catch (_:Exception) {}
  video.visibility=View.GONE
  image.visibility=View.GONE
  clearCurrentImage()
  activeItems.clear()
  calendarPanel.visibility=View.VISIBLE
  updateCalendarDisplay()
  setPlaybackMode(true)
  val selectedIndex=calendarDayDates.indexOfFirst { date ->
   date!=null &&
    date.get(java.util.Calendar.YEAR)==calendarSelectedDate.get(java.util.Calendar.YEAR) &&
    date.get(java.util.Calendar.MONTH)==calendarSelectedDate.get(java.util.Calendar.MONTH) &&
    date.get(java.util.Calendar.DAY_OF_MONTH)==calendarSelectedDate.get(java.util.Calendar.DAY_OF_MONTH)
  }
  if(selectedIndex>=0) handler.post { calendarDayCells.getOrNull(selectedIndex)?.requestFocus() }
  setStatus("中国日历显示模式",true)
 }

 private fun showCurrentMediaInfo() {
  // These optional detail labels are not part of the current home layout.
  // Never let a missing optional view crash the USB-copy -> playback flow.
  if(!::currentMediaLabel.isInitialized || !::mediaDetailLabel.isInitialized) return
  val f=activeItems.getOrNull(index)
  if(f==null) {
   currentMediaLabel.text="当前没有播放媒体"
   mediaDetailLabel.text="请插入U盘或选择媒体内容"
   return
  }
  val ext=f.extension.toUpperCase()
  currentMediaLabel.text="正在播放："+f.name
  mediaDetailLabel.text="文件类型："+ext+"\n文件名称："+f.name+"\n媒体位置：设备本地"
 }
 private fun showMediaPlaylist() {
  if(items.isEmpty()) { setStatus("播放列表为空，请先插入U盘",false); return }
  var dialog:Dialog?=null
  val root=FrameLayout(this).apply { setBackgroundColor(Color.TRANSPARENT) }
  val panel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(16),dp(12),dp(16),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(248,255,255,255),Color.argb(235,226,241,255))).apply {
     cornerRadius=dp(24).toFloat()
     setStroke(dp(2),Color.argb(240,255,255,255))
    }
   elevation=dp(9).toFloat()
  }
  root.addView(panel,FrameLayout.LayoutParams(-1,-1).apply {
   gravity=Gravity.CENTER
   setMargins(dp(18),dp(14),dp(18),dp(14))
  })
  val header=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(dp(5),0,dp(4),dp(5))
  }
  val titleColumn=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_VERTICAL
  }
  titleColumn.addView(TextView(this).apply {
   text="播放列表"
   textSize=25f
   setTextColor(Color.rgb(12,48,112))
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
  })
  titleColumn.addView(TextView(this).apply {
   text="共 "+items.size+" 项 · 选择条目即可播放"
   textSize=13f
   setTextColor(Color.rgb(75,107,157))
  })
  header.addView(titleColumn,LinearLayout.LayoutParams(0,-1,1f))
  val close=TextView(this).apply {
   text="×"
   textSize=30f
   setTextColor(Color.rgb(12,48,112))
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   gravity=Gravity.CENTER
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(235,255,255,255),Color.argb(215,220,238,255))).apply {
     cornerRadius=dp(14).toFloat()
     setStroke(dp(1),Color.WHITE)
    }
   isClickable=true
   isFocusable=true
   contentDescription="关闭播放列表"
   installRemoteFocus(this)
  }
  header.addView(close,LinearLayout.LayoutParams(dp(54),dp(48)))
  panel.addView(header,LinearLayout.LayoutParams(-1,dp(62)))

  val scroll=ScrollView(this).apply { isVerticalScrollBarEnabled=false }
  val rows=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(3),dp(5),dp(3),dp(5))
  }
  for((i,file) in items.withIndex()) {
   val isCurrent=activeItems.getOrNull(index)===file
   val row=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
    setPadding(dp(14),dp(5),dp(14),dp(5))
    background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
     if(isCurrent) intArrayOf(Color.rgb(0,142,255),Color.rgb(0,78,220))
     else intArrayOf(Color.argb(242,255,255,255),Color.argb(220,222,239,255))).apply {
      cornerRadius=dp(14).toFloat()
      setStroke(dp(1),Color.argb(235,255,255,255))
     }
    isClickable=true
    isFocusable=true
    elevation=dp(if(isCurrent) 5 else 2).toFloat()
   }
   row.addView(TextView(this).apply {
    text=(i+1).toString().padStart(2,'0')
    textSize=16f
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    setTextColor(if(isCurrent) Color.WHITE else Color.rgb(54,94,151))
    gravity=Gravity.CENTER
   },LinearLayout.LayoutParams(dp(48),dp(44)))
   val fileInfo=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    gravity=Gravity.CENTER_VERTICAL
   }
   fileInfo.addView(TextView(this).apply {
    text=file.name
    textSize=16f
    setTextColor(if(isCurrent) Color.WHITE else Color.rgb(12,48,112))
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    maxLines=1
    ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
   })
   val ext=file.extension.toUpperCase(java.util.Locale.ROOT)
   fileInfo.addView(TextView(this).apply {
    text=if(ext in setOf("JPG","JPEG","PNG","BMP","GIF","WEBP")) "图片 · $ext" else "视频 · $ext"
    textSize=12f
    setTextColor(if(isCurrent) Color.rgb(235,247,255) else Color.rgb(83,112,159))
   })
   row.addView(fileInfo,LinearLayout.LayoutParams(0,-1,1f))
   if(isCurrent) row.addView(TextView(this).apply {
    text="正在播放"
    textSize=12f
    setTextColor(Color.WHITE)
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    gravity=Gravity.CENTER
   },LinearLayout.LayoutParams(-2,dp(36)))
   installRemoteFocus(row)
   row.setOnClickListener {
    dialog?.dismiss()
    activeItems.clear()
    activeItems.addAll(items)
    index=i
    play()
   }
   rows.addView(row,LinearLayout.LayoutParams(-1,dp(62)).apply {
    bottomMargin=dp(5)
   })
  }
  scroll.addView(rows)
  panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  panel.addView(TextView(this).apply {
   text="选择视频或图片后立即切换播放"
   textSize=13f
   setTextColor(Color.rgb(67,99,151))
   gravity=Gravity.CENTER
   setPadding(0,dp(7),0,0)
  },LinearLayout.LayoutParams(-1,dp(28)))

  dialog=Dialog(this,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
  dialog?.setContentView(root,FrameLayout.LayoutParams(-1,-1))
  close.setOnClickListener { dialog?.dismiss() }
  dialog?.window?.apply {
   setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
   addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
    WindowManager.LayoutParams.FLAG_DIM_BEHIND)
   setDimAmount(0.14f)
   setGravity(Gravity.CENTER)
  }
  dialog?.show()
  dialog?.window?.setLayout(
   (resources.displayMetrics.widthPixels-dp(36)).coerceAtMost(dp(1080)),
   (resources.displayMetrics.heightPixels-dp(28)).coerceAtMost(dp(720))
  )
  dialog?.window?.decorView?.systemUiVisibility=
   View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
   View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
  dialog?.window?.decorView?.post { if(dialog?.isShowing==true) close.requestFocus() }
 }
 private fun decodeThumbnail(file:File,targetWidth:Int,targetHeight:Int):Bitmap? {
  val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
  BitmapFactory.decodeFile(file.absolutePath,bounds)
  if(bounds.outWidth<=0 || bounds.outHeight<=0) return null
  var sample=1
  while(bounds.outWidth/sample>targetWidth || bounds.outHeight/sample>targetHeight) {
   sample*=2
   if(sample>=512) break
  }
  val options=BitmapFactory.Options().apply {
   inJustDecodeBounds=false
   inSampleSize=sample
   inPreferredConfig=Bitmap.Config.RGB_565
  }
  return BitmapFactory.decodeFile(file.absolutePath,options)
 }

 private fun showImageThumbnails() {
  val pics=items.filter { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("jpg","jpeg","png","bmp","gif","webp") }
  if(pics.isEmpty()) { setStatus("当前没有图片可预览",false); return }
  val request=++thumbnailGeneration
  val thumbViews=mutableListOf<ImageView>()
  val loadedBitmaps=mutableListOf<Bitmap>()
  var dialog:Dialog?=null

  val root=FrameLayout(this).apply {
   setBackgroundColor(Color.TRANSPARENT)
   clipChildren=false
   clipToPadding=false
  }
  val panel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(16),dp(12),dp(16),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(248,255,255,255),Color.argb(239,226,241,255))).apply {
     cornerRadius=dp(24).toFloat()
     setStroke(dp(2),Color.argb(238,255,255,255))
   }
   elevation=dp(9).toFloat()
  }
  root.addView(panel,FrameLayout.LayoutParams(-1,-1).apply {
   gravity=Gravity.CENTER
   setMargins(dp(18),dp(14),dp(18),dp(14))
  })

  val header=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(dp(6),0,dp(4),dp(4))
  }
  val titleColumn=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_VERTICAL
  }
  titleColumn.addView(TextView(this).apply {
   text="图片浏览"
   textSize=25f
   setTextColor(Color.rgb(12,48,112))
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
  })
  titleColumn.addView(TextView(this).apply {
   text="共 "+pics.size+" 张图片 · 选择缩略图即可开始播放"
   textSize=13f
   setTextColor(Color.rgb(75,107,157))
  })
  header.addView(titleColumn,LinearLayout.LayoutParams(0,-1,1f))
  val close=TextView(this).apply {
   text="×"
   textSize=30f
   setTextColor(Color.rgb(12,48,112))
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   gravity=Gravity.CENTER
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(235,255,255,255),Color.argb(215,220,238,255))).apply {
     cornerRadius=dp(14).toFloat()
     setStroke(dp(1),Color.WHITE)
   }
   isClickable=true
   isFocusable=true
   contentDescription="关闭图片浏览"
   installRemoteFocus(this)
  }
  header.addView(close,LinearLayout.LayoutParams(dp(54),dp(48)))
  panel.addView(header,LinearLayout.LayoutParams(-1,dp(62)))

  val screenWidthDp=(resources.displayMetrics.widthPixels/resources.displayMetrics.density).toInt()
  val columns=if(screenWidthDp>=760) 4 else 3
  val cellWidth=((screenWidthDp-136)/columns).coerceIn(150,250)
  val thumbHeight=(cellWidth*0.58f).toInt().coerceAtLeast(88)
  val cellHeight=thumbHeight+54
  val scroll=ScrollView(this).apply {
   isFillViewport=false
   isVerticalScrollBarEnabled=false
  }
  val grid=GridLayout(this).apply {
   columnCount=columns
   setPadding(dp(5),dp(7),dp(5),dp(7))
  }
  for((i,file) in pics.withIndex()) {
   val cell=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    gravity=Gravity.CENTER
    setPadding(dp(7),dp(7),dp(7),dp(6))
    background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
     intArrayOf(Color.argb(244,255,255,255),Color.argb(222,228,242,255))).apply {
      cornerRadius=dp(15).toFloat()
      setStroke(dp(1),Color.argb(225,255,255,255))
     }
    isClickable=true
    isFocusable=true
    elevation=dp(3).toFloat()
   }
   val thumb=ImageView(this).apply {
    scaleType=ImageView.ScaleType.CENTER_CROP
    setBackgroundColor(Color.rgb(226,239,252))
    contentDescription=file.name
   }
   thumbViews.add(thumb)
   cell.addView(thumb,LinearLayout.LayoutParams(dp(cellWidth-14),dp(thumbHeight)))
   cell.addView(TextView(this).apply {
    text=file.name
    textSize=13f
    setTextColor(Color.rgb(20,52,108))
    maxLines=2
    ellipsize=android.text.TextUtils.TruncateAt.END
    gravity=Gravity.CENTER
    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   },LinearLayout.LayoutParams(dp(cellWidth-12),dp(44)))
   installRemoteFocus(cell)
   cell.setOnClickListener {
    dialog?.dismiss()
    activeItems.clear()
    activeItems.addAll(pics)
    index=i
    play()
   }
   grid.addView(cell,GridLayout.LayoutParams().apply {
    width=dp(cellWidth)
    height=dp(cellHeight)
    setMargins(dp(5),dp(5),dp(5),dp(5))
   })
  }
  scroll.addView(grid)
  panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))

  panel.addView(TextView(this).apply {
   text="点击任意图片开始全屏播放"
   textSize=13f
   setTextColor(Color.rgb(67,99,151))
   gravity=Gravity.CENTER
   setPadding(0,dp(7),0,0)
  },LinearLayout.LayoutParams(-1,dp(28)))

  dialog=Dialog(this,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
  dialog?.setContentView(root,FrameLayout.LayoutParams(-1,-1))
  dialog?.setOnDismissListener {
   thumbnailGeneration++
   thumbViews.forEach { it.setImageDrawable(null) }
   loadedBitmaps.forEach { if(!it.isRecycled) try { it.recycle() } catch(_:Exception) {} }
   loadedBitmaps.clear()
  }
  close.setOnClickListener { dialog?.dismiss() }
  dialog?.window?.apply {
   setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
   addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
    WindowManager.LayoutParams.FLAG_DIM_BEHIND)
   setDimAmount(0.14f)
   setGravity(Gravity.CENTER)
  }
  dialog?.show()
  dialog?.window?.setLayout(
   (resources.displayMetrics.widthPixels-dp(36)).coerceAtMost(dp(1160)),
   (resources.displayMetrics.heightPixels-dp(28)).coerceAtMost(dp(720))
  )
  dialog?.window?.decorView?.systemUiVisibility=
   View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
   View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
  dialog?.window?.decorView?.post { if(dialog?.isShowing==true) close.requestFocus() }

  for((i,file) in pics.withIndex()) {
   val thumb=thumbViews[i]
   try {
    thumbnailWorker.execute {
     if(request!=thumbnailGeneration || Thread.currentThread().isInterrupted) return@execute
     val bitmap=try { decodeThumbnail(file,dp(cellWidth-20),dp(thumbHeight)) } catch(e:OutOfMemoryError) {
      android.util.Log.w("UsbPlayer","Thumbnail decode skipped after memory pressure: "+file.name,e)
      null
     } catch(e:Exception) {
      android.util.Log.w("UsbPlayer","Thumbnail decode failed: "+file.name,e)
      null
     }
     handler.post {
      if(bitmap==null) return@post
      if(request==thumbnailGeneration && dialog?.isShowing==true && !isFinishing && !isDestroyed) {
       thumb.setImageBitmap(bitmap)
       loadedBitmaps.add(bitmap)
      } else if(!bitmap.isRecycled) {
       bitmap.recycle()
      }
     }
    }
   } catch(e:java.util.concurrent.RejectedExecutionException) {
    android.util.Log.w("UsbPlayer","Thumbnail worker is shutting down",e)
    break
   }
  }
 }
 private fun cancelScheduledImageAdvance() {
  scheduledImageAdvance?.let { handler.removeCallbacks(it) }
  scheduledImageAdvance=null
 }

 private fun getImageDurationMs():Long {
  return getSharedPreferences("player",0).getLong("imageDurationMs",10000L).coerceIn(1000L,86400000L)
 }

 private fun scheduleImageAdvance(generation:Int) {
  cancelScheduledImageAdvance()
  val task=Runnable {
   scheduledImageAdvance=null
   if(generation==playbackGeneration && image.visibility==View.VISIBLE && !imagePaused) {
    android.util.Log.i("UsbPlayer","Image duration completed; advance playlist")
    advance(generation,false)
   }
  }
  scheduledImageAdvance=task
  handler.postDelayed(task,getImageDurationMs())
 }

 private fun clearSwipePreviews(keep:Bitmap?=currentImageBitmap) {
  swipePreviewToken++
  imageSwipeActive=false
  imageSwipeDragging=false
  imageSwipeDirection=0
  imageSwipeDeltaX=0f
  if(::swipeNeighborImage.isInitialized) {
   swipeNeighborImage.animate().cancel()
   swipeNeighborImage.setImageDrawable(null)
   swipeNeighborImage.tag=null
   swipeNeighborImage.visibility=View.GONE
   swipeNeighborImage.translationX=0f
  }
  val candidates=mutableListOf<Bitmap>()
  swipePreviousBitmap?.let { if(it!==keep && candidates.none { found -> found===it }) candidates.add(it) }
  swipeNextBitmap?.let { if(it!==keep && candidates.none { found -> found===it }) candidates.add(it) }
  swipePreviousBitmap=null
  swipeNextBitmap=null
  swipePreviousIndex=-1
  swipeNextIndex=-1
  candidates.forEach { bitmap ->
   if(!bitmap.isRecycled) try { bitmap.recycle() } catch(_:Exception) {}
  }
 }

 private fun isSwipeImageFile(file:File):Boolean {
  return file.extension.toLowerCase(java.util.Locale.ROOT) in setOf("jpg","jpeg","png","bmp","gif","webp")
 }

 private fun decodeSwipePreviewImage(file:File,generation:Int,token:Int):Bitmap? {
  if(generation!=playbackGeneration || token!=swipePreviewToken || isFinishing || isDestroyed) return null
  val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
  BitmapFactory.decodeFile(file.absolutePath,bounds)
  if(bounds.outWidth<=0 || bounds.outHeight<=0) return null
  val targetW=resources.displayMetrics.widthPixels.coerceAtLeast(640)
  val targetH=resources.displayMetrics.heightPixels.coerceAtLeast(400)
  var sample=1
  while(bounds.outWidth/sample>targetW || bounds.outHeight/sample>targetH) sample*=2
  while(sample<=512) {
   if(generation!=playbackGeneration || token!=swipePreviewToken || isFinishing || isDestroyed) return null
   try {
    return BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply {
     inJustDecodeBounds=false
     inSampleSize=sample
     inPreferredConfig=Bitmap.Config.ARGB_8888
    })
   } catch(e:OutOfMemoryError) {
    android.util.Log.w("UsbPlayer","Swipe preview decode ran out of memory; reducing preview resolution: "+file.name,e)
    sample*=2
   } catch(e:Exception) {
    android.util.Log.w("UsbPlayer","Swipe preview decode failed: "+file.name,e)
    return null
   }
  }
  return null
 }

 private fun preloadImageSwipeNeighbors(generation:Int) {
  if(generation!=playbackGeneration || image.visibility!=View.VISIBLE || activeItems.size<2) return
  val previousIndex=(index-1+activeItems.size)%activeItems.size
  val nextIndex=(index+1)%activeItems.size
  val previousFile=activeItems.getOrNull(previousIndex)?.takeIf { isSwipeImageFile(it) }
  val nextFile=activeItems.getOrNull(nextIndex)?.takeIf { isSwipeImageFile(it) }
  swipePreviousIndex=previousIndex
  swipeNextIndex=nextIndex
  swipePreviousBitmap=null
  swipeNextBitmap=null
  val targets=linkedMapOf<String,File>()
  previousFile?.let { targets[it.absolutePath]=it }
  nextFile?.let { targets[it.absolutePath]=it }
  if(targets.isEmpty()) return
  val token=++swipePreviewToken
  try {
   imageWorker.execute {
    val decoded=linkedMapOf<String,Bitmap?>()
    for((filePath,file) in targets) {
     if(generation!=playbackGeneration || token!=swipePreviewToken) break
     decoded[filePath]=decodeSwipePreviewImage(file,generation,token)
    }
    handler.post {
     if(generation!=playbackGeneration || token!=swipePreviewToken || isFinishing || isDestroyed) {
      val stale=mutableListOf<Bitmap>()
      decoded.values.filterNotNull().forEach { bitmap ->
       if(stale.none { it===bitmap }) stale.add(bitmap)
      }
      stale.forEach { if(!it.isRecycled) try { it.recycle() } catch(_:Exception) {} }
      return@post
     }
     swipePreviousBitmap=previousFile?.let { decoded[it.absolutePath] }
     swipeNextBitmap=nextFile?.let { decoded[it.absolutePath] }
     if(imageSwipeActive && imageSwipeDragging && imageSwipeGeneration==generation) {
      updateImageSwipeVisual(imageSwipeDeltaX)
     }
    }
   }
  } catch(e:java.util.concurrent.RejectedExecutionException) {
   android.util.Log.w("UsbPlayer","Swipe preview worker is shutting down",e)
  }
 }

 private fun updateImageSwipeVisual(deltaX:Float) {
  if(!imageSwipeActive || !imageSwipeDragging || !::swipeNeighborImage.isInitialized) return
  val direction=if(deltaX<0f) 1 else -1
  imageSwipeDirection=direction
  val preview=if(direction>0) swipeNextBitmap else swipePreviousBitmap
  val expectedIndex=if(direction>0) swipeNextIndex else swipePreviousIndex
  if(preview==null || preview.isRecycled || expectedIndex<0) {
   image.translationX=0f
   swipeNeighborImage.visibility=View.GONE
   return
  }
  if(swipeNeighborImage.tag!==preview) {
   swipeNeighborImage.setImageBitmap(preview)
   swipeNeighborImage.tag=preview
  }
  val width=(stagePanel.width.takeIf { it>0 } ?: image.width).toFloat().coerceAtLeast(1f)
  val clamped=deltaX.coerceIn(-width,width)
  image.translationX=clamped
  swipeNeighborImage.translationX=(if(direction>0) width else -width)+clamped
  swipeNeighborImage.visibility=View.VISIBLE
 }

 private fun resetImageSwipe(animate:Boolean,resumeTimer:Boolean=true) {
  val generation=playbackGeneration
  val wasDragging=imageSwipeDragging
  val direction=imageSwipeDirection
  imageSwipeActive=false
  imageSwipeDragging=false
  imageSwipeDirection=0
  imageSwipeDeltaX=0f
  if(animate && wasDragging) {
   val width=(stagePanel.width.takeIf { it>0 } ?: image.width).toFloat()
   image.animate().cancel()
   swipeNeighborImage.animate().cancel()
   image.animate().translationX(0f).setDuration(150L).withEndAction {
    if(generation==playbackGeneration) {
     swipeNeighborImage.setImageDrawable(null)
     swipeNeighborImage.tag=null
     swipeNeighborImage.visibility=View.GONE
     swipeNeighborImage.translationX=0f
     if(resumeTimer && !imagePaused && image.visibility==View.VISIBLE) scheduleImageAdvance(generation)
    }
   }.start()
   val neighborStart=if(direction>0) width else -width
   swipeNeighborImage.animate().translationX(neighborStart).setDuration(150L).start()
  } else {
   image.animate().cancel()
   image.translationX=0f
   swipeNeighborImage.animate().cancel()
   swipeNeighborImage.setImageDrawable(null)
   swipeNeighborImage.tag=null
   swipeNeighborImage.visibility=View.GONE
   swipeNeighborImage.translationX=0f
   if(resumeTimer && !imagePaused && image.visibility==View.VISIBLE) scheduleImageAdvance(generation)
  }
 }

 private fun completeImageSwipe(direction:Int,generation:Int):Boolean {
  if(generation!=playbackGeneration || activeItems.size<2) return false
  val targetIndex=if(direction>0) (index+1)%activeItems.size else (index-1+activeItems.size)%activeItems.size
  val preview=if(direction>0) swipeNextBitmap else swipePreviousBitmap
  val cachedIndex=if(direction>0) swipeNextIndex else swipePreviousIndex
  if(targetIndex==index || cachedIndex!=targetIndex || preview==null || preview.isRecycled ||
   !isSwipeImageFile(activeItems[targetIndex])) return false
  val width=(stagePanel.width.takeIf { it>0 } ?: image.width).toFloat().coerceAtLeast(1f)
  val exitX=if(direction>0) -width else width
  image.animate().cancel()
  swipeNeighborImage.animate().cancel()
  swipeNeighborImage.animate().translationX(0f).setDuration(190L).start()
  image.animate().translationX(exitX).setDuration(190L).withEndAction {
   if(generation!=playbackGeneration) return@withEndAction
   val incoming=if(direction>0) swipeNextBitmap else swipePreviousBitmap
   if(incoming==null || incoming.isRecycled) {
    resetImageSwipe(false)
    return@withEndAction
   }
   val old=currentImageBitmap
   index=targetIndex
   currentImageBitmap=incoming
   image.setImageBitmap(incoming)
   image.translationX=0f
   if(old!=null && old!==incoming && !old.isRecycled) {
    try { old.recycle() } catch(_:Exception) {}
   }
   clearSwipePreviews(incoming)
   showCurrentMediaInfo()
   // Re-decode the selected photo at the normal playback quality while keeping
   // this preview visible, so the transition remains smooth without extra RAM.
   play()
   showVideoControls()
  }.start()
  return true
 }

 private fun clearCurrentImage() {
  if(::image.isInitialized) {
   image.animate().cancel()
   image.translationX=0f
   image.setImageDrawable(null)
  }
  clearSwipePreviews(null)
  val old=currentImageBitmap
  currentImageBitmap=null
  if(old!=null && !old.isRecycled) {
   try { old.recycle() } catch(_:Exception) {}
  }
 }

 private fun decodeAdImage(file:File,generation:Int):Bitmap? {
  if(generation!=playbackGeneration || isFinishing || isDestroyed) return null
  val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
  BitmapFactory.decodeFile(file.absolutePath,bounds)
  if(bounds.outWidth<=0 || bounds.outHeight<=0) return null
  if(generation!=playbackGeneration || isFinishing || isDestroyed) return null

  // Decode to at most about 1.5x the panel size. The previous sampling loop
  // selected one step too little, which could use several times more RAM on 4K/8K photos.
  val targetW=(resources.displayMetrics.widthPixels*1.5f).toInt().coerceAtLeast(640)
  val targetH=(resources.displayMetrics.heightPixels*1.5f).toInt().coerceAtLeast(400)
  var sample=1
  while(bounds.outWidth/sample>targetW || bounds.outHeight/sample>targetH) sample*=2

  while(sample<=512) {
   if(generation!=playbackGeneration || isFinishing || isDestroyed) return null
   try {
    val options=BitmapFactory.Options().apply {
     inJustDecodeBounds=false
     inSampleSize=sample
     inPreferredConfig=Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath,options)
   } catch(e:OutOfMemoryError) {
    android.util.Log.w("UsbPlayer","Large image decode ran out of memory; retrying at lower resolution: "+file.name,e)
    sample*=2
   }
  }
  return null
 }

 private fun showAdImage(file:File,generation:Int) {
  if(file.extension.equals("gif",true)) {
   try {
    val old=currentImageBitmap
    image.setImageURI(Uri.fromFile(file))
    if(image.drawable==null) throw IllegalArgumentException("Android could not decode this GIF image")
    currentImageBitmap=null
    if(old!=null && !old.isRecycled) {
     try { old.recycle() } catch(_:Exception) {}
    }
    consecutivePlaybackErrors=0
    updatePlaybackControlLabel()
    scheduleImageAdvance(generation)
    preloadImageSwipeNeighbors(generation)
   } catch(t:Throwable) {
    android.util.Log.e("UsbPlayer","GIF display failed: ${file.name}",t)
    scheduleMediaPlaybackFailure(file,"图片","GIF 图片无法解码",generation)
   }
   return
  }
  imageWorker.execute {
   var decoded:Bitmap?=null
   var failure:Throwable?=null
   try {
    if(generation==playbackGeneration && !isFinishing && !isDestroyed) decoded=decodeAdImage(file,generation)
   } catch(t:Throwable) { failure=t }
   handler.post {
    if(generation!=playbackGeneration || isFinishing || isDestroyed) {
     if(decoded!=null && !decoded!!.isRecycled) decoded!!.recycle()
     return@post
    }
    if(decoded==null) {
     android.util.Log.e("UsbPlayer","Image decode failed: ${file.name}",failure)
     scheduleMediaPlaybackFailure(file,"图片","图片格式不支持或文件已损坏",generation)
     return@post
    }
    val old=currentImageBitmap
    currentImageBitmap=decoded
    image.setImageBitmap(decoded)
    if(old!=null && old!==decoded && !old.isRecycled) {
     try { old.recycle() } catch(_:Exception) {}
    }
    consecutivePlaybackErrors=0
    updatePlaybackControlLabel()
    android.util.Log.i("UsbPlayer","Image displayed: ${file.name}, bitmap=${decoded!!.width}x${decoded!!.height}")
    scheduleImageAdvance(generation)
    preloadImageSwipeNeighbors(generation)
   }
  }
 }

 private fun previous() {
  if(activeItems.isNotEmpty()) {
   consecutivePlaybackErrors=0
   index=(index-1+activeItems.size)%activeItems.size
   play()
  }
 }
 private fun togglePlayback() {
  if(::calendarPanel.isInitialized && calendarPanel.visibility==View.VISIBLE) return
  try {
   if(video.visibility==View.VISIBLE) {
    if(video.isPlaying) video.pause() else video.start()
   } else if(image.visibility==View.VISIBLE) {
    if(imagePaused) { imagePaused=false; scheduleImageAdvance(playbackGeneration) }
    else { cancelScheduledImageAdvance(); imagePaused=true }
   } else if(items.isNotEmpty()) {
    val selected=getSharedPreferences("player",0).getInt("mode",0)
    startCategory(when(selected) { 1 -> "video"; 2 -> "image"; 3 -> "calendar"; else -> "all" })
   } else setStatus("请先插入U盘",false)
  } catch(e:Exception) {
   setStatus("播放控制暂不可用",false)
  }
  updatePlaybackControlLabel()
 }
 private val progressUpdater=object:Runnable {
  override fun run() {
   if(::video.isInitialized && video.visibility==View.VISIBLE) {
    try {
     val duration=video.duration
     val position=video.currentPosition
     if(duration>0) {
      val progress=(position*1000/duration).coerceIn(0,1000)
      if(!draggingProgress) {
       if(::playbackProgress.isInitialized) playbackProgress.progress=progress
       if(::videoControlProgress.isInitialized) videoControlProgress.progress=progress
      }
      if(::progressLabel.isInitialized) {
       progressLabel.text="播放进度  "+formatTime(position)+" / "+formatTime(duration)
      }
     }
    } catch(e:Exception) {
     android.util.Log.w("UsbPlayer","Playback progress update skipped",e)
    }
   }
   handler.postDelayed(this,1000)
  }
 }
 private fun formatTime(ms:Int):String {
  val seconds=(ms.coerceAtLeast(0)/1000)
  return String.format("%02d:%02d",seconds/60,seconds%60)
 }

 private fun clearUsbConnectionSession() {
  usbAttachDetectionPending=false
  handler.removeCallbacks(usbAttachRetry)
  lastUsbPath=null
  updateDeviceStorageInfo()
  getSharedPreferences("usb",0).edit().remove("lastCopiedUsbPath").apply()
  if(!copying) setStatus("U盘已移除，等待重新插入",false)
  scheduleUsbEventMessage(false)
 }

 private fun scheduleUsbEventMessage(inserted:Boolean) {
  usbEventGeneration++
  handler.removeCallbacks(hideUsbEventOverlay)
  if(!::usbEventOverlay.isInitialized) return
  usbEventOverlay.animate().cancel()
  usbEventOverlay.alpha=1f
  usbEventOverlay.text=if(inserted) "U盘已插入" else "U盘已拔出"
  usbEventOverlay.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
   if(inserted) intArrayOf(Color.rgb(24,154,112),Color.rgb(0,105,190))
   else intArrayOf(Color.rgb(72,112,158),Color.rgb(31,65,115))).apply {
    cornerRadius=dp(22).toFloat()
    setStroke(dp(2),Color.argb(235,255,255,255))
   }
  usbEventOverlay.visibility=View.VISIBLE
  // Stay fully visible for 3 seconds, then fade away smoothly.
  handler.postDelayed(hideUsbEventOverlay,3000L)
 }

 private fun updateMediaCounts(videos:Int,images:Int) {
  if(::videoCountLabel.isInitialized) videoCountLabel.text="视频 "+videos+" 个"
  if(::imageCountLabel.isInitialized) imageCountLabel.text="图片 "+images+" 张"
 }

 private fun setStorageInfoText(message:String) {
  runOnUiThread {
   if(::storageInfoLabel.isInitialized) storageInfoLabel.text=message
  }
 }

 private fun updateDeviceStorageInfo() {
  try {
   // /data is the Android device's internal user-data partition, never the USB drive.
   val internalStorage=Environment.getDataDirectory()
   val total=internalStorage.totalSpace.coerceAtLeast(0L)
   val usable=internalStorage.usableSpace.coerceAtLeast(0L)
   val available=if(usable>0L) usable else internalStorage.freeSpace.coerceAtLeast(0L)
   if(total<=0L) {
    setStorageInfoText("本机存储读取失败")
    return
   }
   setStorageInfoText("本机存储 "+formatBytes(total)+" · 剩余 "+formatBytes(available.coerceAtMost(total)))
  } catch(e:Exception) {
   android.util.Log.w("UsbPlayer","Unable to read device internal storage capacity",e)
   setStorageInfoText("本机存储读取失败")
  }
 }

 private fun setStatus(message:String,active:Boolean) {
  runOnUiThread {
   info.text=message
   val text=message.lowercase(java.util.Locale.getDefault())
   val stateColor=when {
    text.contains("失败") || text.contains("异常") || text.contains("无法") ||
      text.contains("请先插入") || text.contains("尚未授权") || text.contains("没有找到") ||
      text.contains("播放列表为空") || text.contains("读取失败") -> Color.rgb(255,92,92)
    text.contains("复制完成") || text.contains("拷贝完成") || text.contains("已返回主菜单") ||
      text.contains("开始自动播放") -> Color.rgb(91,210,130)
    text.contains("正在拷贝") || text.contains("正在复制") || text.contains("正在整理") ||
      text.contains("覆盖复制") || text.contains("复制文件") -> Color.rgb(190,115,255)
    text.contains("正在检查") || text.contains("检查视频") || text.contains("检测到u盘") ||
      text.contains("u盘检测") || text.contains("正在扫描") -> Color.rgb(255,190,65)
    text.contains("已插入") || text.contains("已检测到u盘") || text.contains("u盘已连接") -> Color.rgb(55,215,245)
    text.contains("已移除") || text.contains("未连接") || text.contains("请重新插入") -> Color.rgb(180,190,205)
    else -> if(active) Color.rgb(255,190,65) else Color.rgb(180,190,205)
   }
   statusDot.setTextColor(stateColor)
  }
 }
 override fun onStart() {
  super.onStart()
  // Register listeners first, then do one startup check. USB scans are event-driven.
  if(!receiverRegistered) {
   val f=IntentFilter().apply {
    addAction(Intent.ACTION_MEDIA_MOUNTED)
    addAction(Intent.ACTION_MEDIA_EJECT)
    addAction(Intent.ACTION_MEDIA_REMOVED)
    addAction(Intent.ACTION_MEDIA_UNMOUNTED)
    addDataScheme("file")
   }
   try { registerReceiver(mediaReceiver,f); receiverRegistered=true }
   catch(e:Exception) { android.util.Log.e("UsbPlayer","Unable to register media receiver",e) }
  }
  if(!usbAttachReceiverRegistered) {
   try {
    registerReceiver(usbAttachReceiver,IntentFilter().apply {
     addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED)
     addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED)
    })
    usbAttachReceiverRegistered=true
   } catch(e:Exception) { android.util.Log.w("UsbPlayer","USB attach receiver unavailable",e) }
  }
  requestUsbDetectionWithRetry()
 }
 override fun onStop() {
  usbAttachDetectionPending=false
  handler.removeCallbacks(usbAttachRetry)
  if(receiverRegistered) { try { unregisterReceiver(mediaReceiver) } catch (_:Exception) {}; receiverRegistered=false }
  if(usbAttachReceiverRegistered) { try { unregisterReceiver(usbAttachReceiver) } catch (_:Exception) {}; usbAttachReceiverRegistered=false }
  super.onStop()
 }
 private fun detectUsbByMountedPathAsync() {
  if(copying || !detectionBusy.compareAndSet(false,true)) return
  try {
   detectionWorker.execute {
    try {
     val root=findMountedUsbRoot()
     val path=if(root==null) null else try { root.canonicalPath } catch (_:Exception) { root.absolutePath }
     val updateApkPresent=root?.let { File(it,"USB-Media-Player.apk").isFile } ?: false
     val updateCandidate=if(root!=null) findUsbUpdateCandidate(root) else null
     runOnUiThread {
      detectionBusy.set(false)
      if(isFinishing || isDestroyed || copying) return@runOnUiThread
      if(root==null || path==null) {
       // Only the first launch-time check may clear a stale saved path
       // (for example, the drive was unplugged while the app was closed).
       // Later transient lookup misses must never unlock a connected session
       // or cause the just-copied drive to be copied again.
       if(initialUsbCheckPending) {
        initialUsbCheckPending=false
        if(lastUsbPath!=null) {
         lastUsbPath=null
         getSharedPreferences("usb",0).edit().remove("lastCopiedUsbPath").apply()
        }
       }
       if(lastUsbPath==null && !copying) {
        if(items.isNotEmpty()) setStatus("已恢复本地资料，等待U盘",false)
        else setStatus("等待插入U盘",false)
       }
       return@runOnUiThread
      }
      initialUsbCheckPending=false
      usbAttachDetectionPending=false
      handler.removeCallbacks(usbAttachRetry)
      updateDeviceStorageInfo()
      if(updateCandidate!=null) {
       showUsbUpdateDialog(updateCandidate,root)
      } else {
       if(updateApkPresent) {
        val current=getInstalledVersionName()
        Toast.makeText(this,"检测到U盘根目录升级文件，但它不是高于当前版本 V$current 且签名匹配的安装包。请放入更高版本的正式APK。",Toast.LENGTH_LONG).show()
        android.util.Log.w("UsbPlayer","USB update APK present but not eligible; installed=$current")
       }
       if(path!=lastUsbPath) scheduleUsbCopy(root)
      }
      // Same path means this USB insertion has already been processed.
      // Keep the current status and never start another automatic copy.
     }
    } catch(e:Exception) {
     android.util.Log.e("UsbPlayer","USB detection worker failed",e)
     detectionBusy.set(false)
     runOnUiThread { if(!isFinishing) setStatus("U盘检测异常，请点击重新扫描",false) }
    }
   }
  } catch(e:Exception) {
   detectionBusy.set(false)
   android.util.Log.e("UsbPlayer","Unable to start USB detection",e)
   setStatus("无法启动U盘检测，请重新打开程序",false)
  }
 }

 private fun findMountedUsbRoot():File? {
  val candidates=linkedMapOf<String,File>()
  // Android 6 exposes removable volumes through getExternalFilesDirs().
  try {
   val dirs=getExternalFilesDirs(null)
   if(dirs!=null) for(dir in dirs) {
    if(dir==null) continue
    var root:File?=dir
    repeat(4) { root=root?.parentFile }
    if(root!=null) candidates[root!!.absolutePath]=root!!
   }
  } catch (_:Exception) {}

  // Common Rockchip/legacy Android mount locations.
  try {
   val storage=File("/storage")
   storage.listFiles()?.forEach { f ->
    if(f.isDirectory && f.name!="emulated" && f.name!="self") candidates[f.absolutePath]=f
   }
  } catch (_:Exception) {}
  val extra=listOf(
   "/mnt/usb_storage","/mnt/udisk","/mnt/usb","/mnt/media_rw",
   "/mnt/extsd","/mnt/external_sd","/mnt/sdcard1","/mnt/sdcard2",
   "/storage/sdcard1","/storage/extSdCard","/storage/external_SD"
  )
  for(p in extra) {
   val f=File(p)
   if(f.isDirectory) {
    if(p=="/mnt/media_rw") f.listFiles()?.forEach { if(it.isDirectory) candidates[it.absolutePath]=it }
    else candidates[f.absolutePath]=f
   }
  }
  // Some Rockchip ROMs mount removable media at legacy paths listed in /proc/mounts.
  try {
   File("/proc/mounts").forEachLine { line ->
    val parts=line.split(" ")
    if(parts.size>2) {
     val mount=parts[1].replace("\\040"," ")
     val fs=parts[2].lowercase()
     if((mount.startsWith("/storage/") || mount.startsWith("/mnt/media_rw/") ||
         mount.startsWith("/mnt/usb") || mount.startsWith("/mnt/udisk")) &&
         fs in setOf("vfat","exfat","ntfs","fuse","fuseblk")) {
      val f=File(mount)
      if(f.isDirectory) candidates[f.absolutePath]=f
     }
    }
   }
  } catch (_:Exception) {}

  var firstMountedRoot:File?=null
  var preferredUsbRoot:File?=null
  for(root in candidates.values) {
   try {
    val path=root.canonicalPath
    if(path=="/storage/emulated" || path=="/storage/self" || path=="/mnt/media_rw") continue
    if(!root.exists() || !root.isDirectory || !root.canRead()) continue
    val mountedBySystem=try { Environment.getExternalStorageState(root)==Environment.MEDIA_MOUNTED } catch (_:Exception) { false }
    val legacyMount=path.startsWith("/mnt/media_rw/") || path.startsWith("/mnt/usb") || path.startsWith("/mnt/udisk")
    val removable=try { android.os.Build.VERSION.SDK_INT<21 || Environment.isExternalStorageRemovable(root) } catch (_:Exception) { false }
    if(!legacyMount && (!mountedBySystem || !removable)) continue
    // Prefer the removable volume that actually contains the update package.
    if(File(root,"USB-Media-Player.apk").isFile) return root
    val lowerPath=path.toLowerCase(java.util.Locale.ROOT)
    val looksLikeUsb=lowerPath.contains("usb") || lowerPath.contains("udisk")
    if(looksLikeUsb && preferredUsbRoot==null) preferredUsbRoot=root
    if(firstMountedRoot==null) firstMountedRoot=root
   } catch (_:Exception) {}
  }
  return preferredUsbRoot ?: firstMountedRoot
 }

 private fun findUsbUpdateCandidate(root:File):UsbUpdateCandidate? {
  val apk=File(root,"USB-Media-Player.apk")
  if(!apk.isFile || !apk.canRead() || apk.length()<=0L) return null
  if(apk.length()>200L*1024L*1024L) {
   android.util.Log.w("UsbPlayer","USB update APK is larger than the 200 MB safety limit")
   return null
  }
  return try {
   val flags=if(android.os.Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
   val candidate=packageManager.getPackageArchiveInfo(apk.absolutePath,flags) ?: return null
   if(candidate.packageName!=packageName) {
    android.util.Log.w("UsbPlayer","USB update package name does not match this player")
    return null
   }
   val installed=packageManager.getPackageInfo(packageName,flags)
   val candidateCode=if(android.os.Build.VERSION.SDK_INT>=28) candidate.longVersionCode else candidate.versionCode.toLong()
   val installedCode=if(android.os.Build.VERSION.SDK_INT>=28) installed.longVersionCode else installed.versionCode.toLong()
   if(candidateCode<=installedCode) return null
   val candidateSigners=usbUpdateSignerIds(candidate)
   val installedSigners=usbUpdateSignerIds(installed)
   if(candidateSigners.isEmpty() || installedSigners.isEmpty() || candidateSigners!=installedSigners) {
    android.util.Log.w("UsbPlayer","USB update signing certificate does not match the installed player")
    return null
   }
   UsbUpdateCandidate(apk,candidate.versionName ?: "未知",candidateCode)
  } catch(e:Exception) {
   android.util.Log.w("UsbPlayer","Unable to inspect USB update APK",e)
   null
  }
 }

 private fun usbUpdateSignerIds(info:android.content.pm.PackageInfo):List<String> {
  val signatures=if(android.os.Build.VERSION.SDK_INT>=28) {
   info.signingInfo?.apkContentsSigners?.toList() ?: emptyList()
  } else {
   @Suppress("DEPRECATION")
   info.signatures?.toList() ?: emptyList()
  }
  return signatures.map { it.toCharsString() }.sorted()
 }

 private fun showUsbUpdateDialog(candidate:UsbUpdateCandidate,root:File) {
  if(usbUpdateDialogShowing || isFinishing || isDestroyed) return
  usbUpdateDialogShowing=true
  val message="当前版本：${getInstalledVersionName()}\n发现新版本：V${candidate.versionName}\n\n升级包已通过包名、版本号和签名检查。是否现在升级？"
  val dialog=AlertDialog.Builder(this)
   .setTitle("发现播放器新版本")
   .setMessage(message)
   .setPositiveButton("确认升级") { _,_ ->
    usbUpdateDialogShowing=false
    prepareUsbUpdateInstall(candidate,root)
   }
   .setNegativeButton("稍后升级") { _,_ ->
    usbUpdateDialogShowing=false
    continueUsbMediaCopy(root)
   }
   .setCancelable(false)
   .create()
  dialog.show()
 }

 private fun continueUsbMediaCopy(root:File) {
  if(isFinishing || isDestroyed || !root.exists()) return
  val path=try { root.canonicalPath } catch (_:Exception) { root.absolutePath }
  if(path!=lastUsbPath && !copying) scheduleUsbCopy(root)
 }

 private fun continueUsbMediaCopyAfterUpdate() {
  val root=pendingUsbRootAfterUpdate
  pendingUsbRootAfterUpdate=null
  pendingUsbUpdateApk=null
  if(root!=null) continueUsbMediaCopy(root)
 }

 private fun prepareUsbUpdateInstall(candidate:UsbUpdateCandidate,root:File) {
  pendingUsbRootAfterUpdate=root
  setStatus("正在准备播放器升级…",true)
  worker.execute {
   try {
    if(!candidate.apkFile.isFile || !candidate.apkFile.canRead()) error("升级U盘已移除或文件不可读取")
    val sourceSize=candidate.apkFile.length()
    if(sourceSize<=0L || sourceSize>200L*1024L*1024L) error("升级文件大小异常")
    val updateRoot=File(cacheDir,"usb_updates")
    if(!updateRoot.exists() && !updateRoot.mkdirs()) error("无法创建升级缓存目录")
    val cached=File(updateRoot,"USB-Media-Player.apk")
    candidate.apkFile.inputStream().use { input ->
     FileOutputStream(cached).use { output -> input.copyTo(output) }
    }
    if(cached.length()!=sourceSize) error("升级文件复制不完整")
    val verified=findUsbUpdateCandidate(updateRoot)
    if(verified==null || verified.versionCode!=candidate.versionCode) error("升级文件复核失败")
    runOnUiThread {
     if(isFinishing || isDestroyed) return@runOnUiThread
     pendingUsbUpdateApk=cached
     if(android.os.Build.VERSION.SDK_INT>=26 && !packageManager.canRequestPackageInstalls()) {
      AlertDialog.Builder(this)
       .setTitle("需要允许安装应用")
       .setMessage("安卓系统需要允许本播放器安装来自U盘的更新。请在下一页开启“允许安装未知应用”，然后返回继续。")
       .setPositiveButton("去开启") { _,_ ->
        try {
         val settingsIntent=Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName"))
         startActivityForResult(settingsIntent,usbUpdateSourcePermissionRequest)
        } catch(e:Exception) {
         android.util.Log.e("UsbPlayer","Unable to open install-source settings",e)
         Toast.makeText(this,"无法打开安装权限设置",Toast.LENGTH_LONG).show()
         continueUsbMediaCopyAfterUpdate()
        }
       }
       .setNegativeButton("取消") { _,_ -> continueUsbMediaCopyAfterUpdate() }
       .setCancelable(false)
       .show()
     } else {
      launchUsbUpdateInstaller(cached)
     }
    }
   } catch(e:Exception) {
    android.util.Log.e("UsbPlayer","Unable to prepare USB update APK",e)
    runOnUiThread {
     if(!isFinishing && !isDestroyed) {
      Toast.makeText(this,"升级准备失败："+(e.message ?: "未知错误"),Toast.LENGTH_LONG).show()
      continueUsbMediaCopyAfterUpdate()
     }
    }
   }
  }
 }

 private fun launchUsbUpdateInstaller(cached:File) {
  if(!cached.isFile || !cached.canRead()) {
   Toast.makeText(this,"升级缓存文件不存在，请重新插入U盘",Toast.LENGTH_LONG).show()
   continueUsbMediaCopyAfterUpdate()
   return
  }
  try {
   val uri=FileProvider.getUriForFile(this,"$packageName.fileprovider",cached)
   val installIntent=Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
    setData(uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    putExtra(Intent.EXTRA_RETURN_RESULT,true)
   }
   startActivityForResult(installIntent,usbUpdateInstallRequest)
  } catch(e:Exception) {
   android.util.Log.e("UsbPlayer","Unable to launch Android package installer",e)
   Toast.makeText(this,"无法打开系统安装程序："+(e.message ?: "未知错误"),Toast.LENGTH_LONG).show()
   continueUsbMediaCopyAfterUpdate()
  }
 }

 private fun scheduleUsbCopy(root:File) {
  val mountedPath=try { root.canonicalPath } catch (_:Exception) { root.absolutePath }
  usbAttachDetectionPending=false
  handler.removeCallbacks(usbAttachRetry)
  if(copying) return
  lastUsbPath=mountedPath
  updateDeviceStorageInfo()
  android.util.Log.i("UsbPlayer","USB mounted; starting media copy immediately: $mountedPath")
  setStatus("已检测到U盘，正在立即读取媒体文件…",true)
  copyUsbPath(root)
 }

 private fun scheduleUsbCopy(uri:Uri) {
  if(copying) return
  val mountedRoot=findMountedUsbRoot()
  if(mountedRoot!=null) updateDeviceStorageInfo()
  else updateDeviceStorageInfo()
  android.util.Log.i("UsbPlayer","USB tree permission ready; starting media copy immediately: $uri")
  setStatus("U盘已授权，正在立即读取媒体文件…",true)
  copyUsbNow(uri)
 }

 private fun showCopyProgressDialog() {
  if(isFinishing || isDestroyed) return
  dismissCopyProgressDialog()
  val panel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(26),dp(22),dp(26),dp(18))
   background=GradientDrawable().apply {
    setColor(Color.rgb(239,246,255))
    cornerRadius=dp(20).toFloat()
    setStroke(dp(2),Color.rgb(104,166,245))
   }
  }
  val title=TextView(this).apply {
   text="正在复制U盘资料"
   textSize=23f
   setTextColor(Color.rgb(20,48,96))
   typeface=Typeface.DEFAULT_BOLD
   gravity=Gravity.CENTER_VERTICAL
  }
  val progressFile=TextView(this).apply {
   text="正在统计U盘媒体文件…"
   textSize=16f
   setTextColor(Color.rgb(35,58,92))
   maxLines=2
   ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
   setPadding(0,dp(15),0,dp(10))
  }
  copyProgressFile=progressFile
  val progressBar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
   max=100
   progress=0
   isIndeterminate=true
   progressTintList=android.content.res.ColorStateList.valueOf(Color.rgb(0,105,235))
   indeterminateTintList=android.content.res.ColorStateList.valueOf(Color.rgb(0,105,235))
  }
  copyProgressBar=progressBar
  val progressDetail=TextView(this).apply {
   text="正在检查文件数量和设备剩余空间"
   textSize=14f
   setTextColor(Color.rgb(76,98,132))
   setPadding(0,dp(9),0,dp(5))
  }
  copyProgressDetail=progressDetail
  val footer=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
  }
  val progressPercent=TextView(this).apply {
   text="准备中"
   textSize=17f
   setTextColor(Color.rgb(0,82,190))
   typeface=Typeface.DEFAULT_BOLD
  }
  copyProgressPercent=progressPercent
  val cancelButton=TextView(this).apply {
   text="取消复制"
   textSize=16f
   gravity=Gravity.CENTER
   setTextColor(Color.rgb(30,62,110))
   background=GradientDrawable().apply {
    setColor(Color.rgb(255,255,255))
    cornerRadius=dp(10).toFloat()
    setStroke(dp(1),Color.rgb(170,194,226))
   }
   setPadding(dp(20),dp(9),dp(20),dp(9))
   isClickable=true
   isFocusable=true
   setOnClickListener {
    copyCancellationRequested.set(true)
    isEnabled=false
    text="正在安全取消…"
    setTextColor(Color.rgb(110,125,145))
    progressFile.text="正在停止复制，保留上一次完整资料…"
   }
  }
  copyProgressCancelButton=cancelButton
  footer.addView(progressPercent,LinearLayout.LayoutParams(0,-2,1f))
  footer.addView(cancelButton)
  panel.addView(title,LinearLayout.LayoutParams(-1,-2))
  panel.addView(progressFile,LinearLayout.LayoutParams(-1,-2))
  panel.addView(progressBar,LinearLayout.LayoutParams(-1,dp(14)))
  panel.addView(progressDetail,LinearLayout.LayoutParams(-1,-2))
  panel.addView(footer,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })

  val dialog=Dialog(this)
  dialog.setContentView(panel)
  dialog.setCancelable(false)
  dialog.setCanceledOnTouchOutside(false)
  copyProgressDialog=dialog
  dialog.show()
  dialog.window?.apply {
   setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
   addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
   setDimAmount(0.24f)
   setGravity(Gravity.CENTER)
   val width=(resources.displayMetrics.widthPixels-dp(56)).coerceAtLeast(dp(280)).coerceAtMost(dp(760))
   setLayout(width,WindowManager.LayoutParams.WRAP_CONTENT)
  }
 }

 private fun dismissCopyProgressDialog() {
  val dialog=copyProgressDialog
  copyProgressDialog=null
  copyProgressBar=null
  copyProgressFile=null
  copyProgressDetail=null
  copyProgressPercent=null
  copyProgressCancelButton=null
  try { if(dialog?.isShowing==true) dialog.dismiss() } catch(e:Exception) {
   android.util.Log.w("UsbPlayer","Unable to dismiss copy progress dialog",e)
  }
 }

 private fun checkCopyActive() {
  if(copyCancellationRequested.get() || Thread.currentThread().isInterrupted) {
   throw java.util.concurrent.CancellationException("复制已取消")
  }
 }

 private fun formatBytes(bytes:Long):String {
  if(bytes<1024L) return bytes.toString()+" B"
  val kb=bytes/1024.0
  if(kb<1024.0) return String.format(java.util.Locale.getDefault(),"%.1f KB",kb)
  val mb=kb/1024.0
  if(mb<1024.0) return String.format(java.util.Locale.getDefault(),"%.1f MB",mb)
  return String.format(java.util.Locale.getDefault(),"%.2f GB",mb/1024.0)
 }

 private fun inspectFileTree(source:File):CopyPlan {
  val root=source.canonicalFile
  if(!root.exists() || !root.isDirectory || !root.canRead()) error("U盘根目录不可读取")
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  val rootPath=root.canonicalPath
  val children=root.listFiles() ?: error("无法读取U盘根目录")
  val visited=HashSet<String>()
  var totalBytes=0L
  var totalFiles=0
  var unknownSizes=false
  // Root-only policy: inspect files directly inside the selected USB root.
  // Never descend into child directories or follow links outside the root.
  for(child in children) {
   checkCopyActive()
   val file=try { child.canonicalFile } catch(_:Exception) { continue }
   if(file.parentFile?.canonicalPath!=rootPath || !file.isFile || !visited.add(file.path)) continue
   if(file.extension.toLowerCase(java.util.Locale.ROOT) !in mediaExt) continue
   totalFiles++
   val length=file.length()
   if(length>0L) totalBytes=if(Long.MAX_VALUE-totalBytes<length) Long.MAX_VALUE else totalBytes+length
   else unknownSizes=true
  }
  return CopyPlan(totalBytes,totalFiles,unknownSizes)
 }

 private fun inspectDocumentTree(source:DocumentFile):CopyPlan {
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  var totalBytes=0L
  var totalFiles=0
  var unknownSizes=false
  // SAF-selected directory is treated as the USB root; child folders are ignored.
  for(file in source.listFiles()) {
   checkCopyActive()
   if(file.isDirectory || !file.isFile) continue
   val name=file.name ?: continue
   val ext=name.substringAfterLast('.', "").toLowerCase(java.util.Locale.ROOT)
   if(ext !in mediaExt) continue
   totalFiles++
   val length=file.length()
   if(length>0L) totalBytes=if(Long.MAX_VALUE-totalBytes<length) Long.MAX_VALUE else totalBytes+length
   else unknownSizes=true
  }
  return CopyPlan(totalBytes,totalFiles,unknownSizes)
 }
 private fun ensureStorageSpace(plan:CopyPlan):Long {
  if(plan.totalFiles<=0) error("U盘中没有找到可复制的视频或图片")
  val available=filesDir.usableSpace.coerceAtLeast(0L)
  val reserve=if(plan.hasUnknownSizes) 128L*1024L*1024L else maxOf(32L*1024L*1024L,plan.totalBytes/10L)
  val required=if(Long.MAX_VALUE-plan.totalBytes<reserve) Long.MAX_VALUE else plan.totalBytes+reserve
  if(available<required) {
   error("设备剩余空间不足：预计至少需要 "+formatBytes(required)+"，当前可用 "+formatBytes(available))
  }
  return available
 }

 private fun updateCopyPlan(state:CopyProgressState,availableBytes:Long) {
  val plan=state.plan
  val knownText=if(plan.hasUnknownSizes) "已知文件大小 "+formatBytes(plan.totalBytes)+"（部分文件大小无法预估）" else "预计总量 "+formatBytes(plan.totalBytes)
  runOnUiThread {
   if(state.sessionId!=copyGeneration || isFinishing || isDestroyed || copyProgressDialog?.isShowing!=true) return@runOnUiThread
   copyProgressBar?.isIndeterminate=false
   copyProgressBar?.progress=0
   copyProgressPercent?.text="0%"
   copyProgressFile?.text="准备复制 "+plan.totalFiles+" 个媒体文件"
   copyProgressDetail?.text="可用空间 "+formatBytes(availableBytes)+" · "+knownText
  }
 }

 private fun publishCopyProgress(state:CopyProgressState,currentFile:String,force:Boolean=false) {
  val now=System.currentTimeMillis()
  if(!force && now-state.lastUiUpdateAt<250L) return
  state.lastUiUpdateAt=now
  val plan=state.plan
  val percent=if(!plan.hasUnknownSizes && plan.totalBytes>0L) {
   (state.copiedBytes.toDouble()/plan.totalBytes.toDouble()*100.0).toInt().coerceIn(0,99)
  } else {
   (state.copiedFiles.toDouble()/plan.totalFiles.coerceAtLeast(1).toDouble()*100.0).toInt().coerceIn(0,99)
  }
  val copiedBytes=state.copiedBytes
  val copiedFiles=state.copiedFiles
  val detail=if(!plan.hasUnknownSizes && plan.totalBytes>0L) {
   copiedFiles.toString()+"/"+plan.totalFiles+" 个文件 · "+formatBytes(copiedBytes)+" / "+formatBytes(plan.totalBytes)
  } else {
   copiedFiles.toString()+"/"+plan.totalFiles+" 个文件 · 文件大小无法完整预估"
  }
  runOnUiThread {
   if(state.sessionId!=copyGeneration || isFinishing || isDestroyed || copyProgressDialog?.isShowing!=true) return@runOnUiThread
   copyProgressBar?.isIndeterminate=false
   copyProgressBar?.progress=percent
   copyProgressPercent?.text=percent.toString()+"%"
   copyProgressFile?.text="当前文件："+currentFile
   copyProgressDetail?.text=detail
  }
 }

 private fun copyStreamWithProgress(input:java.io.InputStream,output:java.io.OutputStream,relativePath:String,state:CopyProgressState) {
  publishCopyProgress(state,relativePath,state.copiedFiles==0)
  val buffer=ByteArray(64*1024)
  while(true) {
   checkCopyActive()
   val read=input.read(buffer)
   if(read<0) break
   output.write(buffer,0,read)
   state.copiedBytes+=read.toLong()
   publishCopyProgress(state,relativePath,false)
  }
  state.copiedFiles++
  publishCopyProgress(state,relativePath,false)
 }

 private fun copyUsbPath(root:File) {
  if(copying || isFinishing || isDestroyed) return
  copying=true
  copyCancellationRequested.set(false)
  copyGeneration++
  val session=copyGeneration
  showCopyProgressDialog()
  setStatus("检测到U盘，正在统计媒体文件并检查设备空间…",true)
  buttons.visibility=View.VISIBLE
  try {
   worker.execute {
    try {
     val canonicalRoot=root.canonicalFile
     val plan=inspectFileTree(canonicalRoot)
     val available=ensureStorageSpace(plan)
     val progress=CopyProgressState(plan,session)
     updateCopyPlan(progress,available)
     val dest=File(filesDir,"USB内容")
     val stats=replaceWithFreshCopy(dest) { staging -> copyFileTree(canonicalRoot,staging,canonicalRoot,progress) }
     runOnUiThread {
      if(isFinishing || isDestroyed || session!=copyGeneration) return@runOnUiThread
      copying=false
      dismissCopyProgressDialog()
      getSharedPreferences("usb",0).edit().putString("lastCopiedUsbPath",canonicalRoot.canonicalPath).apply()
      lastUsbPath=canonicalRoot.canonicalPath
      lastCopyStats=stats
      updateMediaCounts(stats.videos,stats.images)
      setStatus("U盘复制完成，正在整理媒体文件",false)
      scanAndPlay()
     }
    } catch(e:Exception) {
     val cancelled=copyCancellationRequested.get() || e is java.util.concurrent.CancellationException || Thread.currentThread().isInterrupted
     runOnUiThread {
      if(isFinishing || isDestroyed || session!=copyGeneration) return@runOnUiThread
      copying=false
      dismissCopyProgressDialog()
      lastUsbPath=null
      getSharedPreferences("usb",0).edit().remove("lastCopiedUsbPath").apply()
      setStatus(if(cancelled) "复制已取消，原有资料已保留" else "U盘读取失败："+(e.message ?: "请检查存储空间和权限"),false)
      buttons.visibility=View.VISIBLE
     }
    }
   }
  } catch(e:java.util.concurrent.RejectedExecutionException) {
   copying=false
   dismissCopyProgressDialog()
   setStatus("复制任务无法启动，请重新扫描U盘",false)
  }
 }

 private fun replaceWithFreshCopy(dest:File, copier:(File)->CopyStats):CopyStats {
  val staging=File(filesDir,"USB内容_新副本")
  val backup=File(filesDir,"USB内容_旧副本")

  // Recover the previous good copy if the app was interrupted between the two directory renames.
  if(!dest.exists() && backup.exists() && !backup.renameTo(dest)) {
   error("上次资料备份恢复失败，已停止覆盖")
  }
  if(staging.exists()) deleteRecursively(staging)
  if(backup.exists()) deleteRecursively(backup)
  if(!staging.mkdirs() && !staging.isDirectory) error("无法创建临时复制目录")

  try {
   val copied=copier(staging)
   checkCopyActive()
   val stagedStats=countMediaFiles(staging)
   // Never replace a valid previous copy with an empty or incomplete USB scan.
   if(copied.total==0 || stagedStats.total==0) {
    error("U盘中没有找到可复制的视频或图片，已保留上次资料")
   }
   if(stagedStats!=copied) {
    error("复制文件数量校验失败，已保留上次资料")
   }

   checkCopyActive()
   if(dest.exists() && !dest.renameTo(backup)) error("无法备份设备旧资料")
   if(!staging.renameTo(dest)) {
    if(backup.exists()) backup.renameTo(dest)
    error("无法切换到本次U盘资料")
   }

   val installedStats=countMediaFiles(dest)
   if(installedStats!=copied) {
    val failed=File(filesDir,"USB内容_校验失败")
    if(failed.exists()) deleteRecursively(failed)
    if(!dest.renameTo(failed)) error("新资料校验失败，旧资料备份仍保留")
    if(backup.exists() && !backup.renameTo(dest)) {
     error("新资料校验失败，无法恢复旧资料；旧资料备份仍保留")
    }
    deleteRecursively(failed)
    error("新资料校验失败，已恢复上次资料")
   }

   // The new copy is verified. Failure to remove an obsolete backup must not invalidate it.
   try { if(backup.exists()) deleteRecursively(backup) }
   catch(e:Exception) { android.util.Log.w("UsbPlayer","Verified copy installed; old backup cleanup deferred",e) }
   android.util.Log.i("UsbPlayer","Verified USB copy: videos=${copied.videos}, images=${copied.images}, path=${dest.absolutePath}")
   return copied
  } catch(e:Exception) {
   if(staging.exists()) {
    try { deleteRecursively(staging) }
    catch(cleanup:Exception) { android.util.Log.w("UsbPlayer","Unable to clean incomplete staging folder",cleanup) }
   }
   if(!dest.exists() && backup.exists()) backup.renameTo(dest)
   throw e
  }
 }
 private fun deleteRecursively(file:File) {
  if(file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
  if(file.exists() && !file.delete()) error("无法清理旧文件："+file.name)
 }
 private fun copyFileTree(source:File,target:File,usbRoot:File,progress:CopyProgressState):CopyStats {
  if(!source.isDirectory) error("U盘根目录不可读取")
  if(!target.exists() && !target.mkdirs()) error("无法创建媒体目录")
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  val videoExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov")
  val root=usbRoot.canonicalFile
  val rootPath=root.canonicalPath
  val children=root.listFiles() ?: error("无法读取U盘根目录")
  val visited=HashSet<String>()
  var videos=0
  var images=0
  // Copy only supported media files located directly in the USB root.
  for(child in children) {
   checkCopyActive()
   val canonical=try { child.canonicalFile } catch(_:Exception) { continue }
   if(canonical.parentFile?.canonicalPath!=rootPath || !canonical.isFile || !visited.add(canonical.path)) continue
   val ext=canonical.extension.toLowerCase(java.util.Locale.ROOT)
   if(ext !in mediaExt) continue
   val relative=canonical.name
   val out=File(target,relative)
   canonical.inputStream().buffered().use { input ->
    FileOutputStream(out).buffered().use { output -> copyStreamWithProgress(input,output,relative,progress) }
   }
   if(canonical.lastModified()>0) out.setLastModified(canonical.lastModified())
   if(ext in videoExt) videos++ else images++
  }
  return CopyStats(videos,images)
 }

 private fun savedUri()=getSharedPreferences("usb",0).getString("tree",null)?.let { Uri.parse(it) }
 private fun chooseUsb() {
  if(pickerOpen) return
  pickerOpen=true
  val i=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
  try { startActivityForResult(i,picker) } catch(e:Exception) { pickerOpen=false; setStatus("无法打开授权窗口，请重试",false) }
 }
 @Deprecated("Compatibility with API 23")
 override fun onActivityResult(r:Int,c:Int,d:Intent?) {
  super.onActivityResult(r,c,d)
  if(r==usbUpdateSourcePermissionRequest) {
   val cached=pendingUsbUpdateApk
   if(android.os.Build.VERSION.SDK_INT>=26 && packageManager.canRequestPackageInstalls() && cached!=null) {
    launchUsbUpdateInstaller(cached)
   } else {
    Toast.makeText(this,"尚未允许安装应用，已取消升级",Toast.LENGTH_LONG).show()
    continueUsbMediaCopyAfterUpdate()
   }
   return
  }
  if(r==usbUpdateInstallRequest) {
   val root=pendingUsbRootAfterUpdate
   pendingUsbUpdateApk=null
   pendingUsbRootAfterUpdate=null
   if(c==RESULT_OK) {
    Toast.makeText(this,"播放器升级完成",Toast.LENGTH_LONG).show()
    val launch=packageManager.getLaunchIntentForPackage(packageName)
    if(launch!=null) {
     launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
     try { startActivity(launch) } catch(e:Exception) { android.util.Log.w("UsbPlayer","Unable to relaunch after update",e) }
    }
   } else {
    Toast.makeText(this,"升级未完成，可稍后重新升级",Toast.LENGTH_LONG).show()
    if(root!=null) continueUsbMediaCopy(root)
   }
   return
  }
  if(r==picker) {
   pickerOpen=false
   if(c==RESULT_OK) d?.data?.let { u->
    val f=d.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    try { contentResolver.takePersistableUriPermission(u,f) } catch (_:Exception) {}
    getSharedPreferences("usb",0).edit().putString("tree",u.toString()).apply()
    scheduleUsbCopy(u)
   } else setStatus("尚未授权，请重新选择U盘根目录",false)
  }
 }
 private fun copyUsbNow(uri:Uri) {
  if(copying || isFinishing || isDestroyed) return
  copying=true
  copyCancellationRequested.set(false)
  copyGeneration++
  val session=copyGeneration
  showCopyProgressDialog()
  setStatus("正在统计U盘媒体文件并检查设备空间…",true)
  buttons.visibility=View.VISIBLE
  try {
   worker.execute {
    try {
     val root=DocumentFile.fromTreeUri(this,uri) ?: error("U盘不可访问，请重新授权")
     if(!root.canRead()) error("没有U盘读取权限，请重新授权")
     val plan=inspectDocumentTree(root)
     val available=ensureStorageSpace(plan)
     val progress=CopyProgressState(plan,session)
     updateCopyPlan(progress,available)
     val dest=File(filesDir,"USB内容")
     val stats=replaceWithFreshCopy(dest) { staging -> copyTree(root,staging,progress) }
     runOnUiThread {
      if(isFinishing || isDestroyed || session!=copyGeneration) return@runOnUiThread
      copying=false
      dismissCopyProgressDialog()
      lastCopyStats=stats
      updateMediaCounts(stats.videos,stats.images)
      setStatus("复制完成：视频 "+stats.videos+" 个，图片 "+stats.images+" 张",false)
      scanAndPlay()
     }
    } catch(e:Exception) {
     val cancelled=copyCancellationRequested.get() || e is java.util.concurrent.CancellationException || Thread.currentThread().isInterrupted
     runOnUiThread {
      if(isFinishing || isDestroyed || session!=copyGeneration) return@runOnUiThread
      copying=false
      dismissCopyProgressDialog()
      setStatus(if(cancelled) "复制已取消，原有资料已保留" else "读取失败："+(e.message ?: "请检查存储空间或U盘权限"),false)
      buttons.visibility=View.VISIBLE
     }
    }
   }
  } catch(e:java.util.concurrent.RejectedExecutionException) {
   copying=false
   dismissCopyProgressDialog()
   setStatus("复制任务无法启动，请重新扫描U盘",false)
  }
 }

 private fun copyTree(src:DocumentFile,dst:File,progress:CopyProgressState):CopyStats {
  var videos=0
  var images=0
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  val videoExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov")
  if(!dst.exists() && !dst.mkdirs()) error("无法创建媒体目录")

  // SAF-selected directory is the USB root. Ignore all child directories.
  for(f in src.listFiles()) {
   checkCopyActive()
   if(f.isDirectory || !f.isFile) continue
   val safeName=(f.name ?: "未命名文件").replace("/","_").replace("\\","_")
   val ext=safeName.substringAfterLast('.', "").toLowerCase(java.util.Locale.ROOT)
   if(ext !in mediaExt) continue
   val out=File(dst,safeName)
   val input=contentResolver.openInputStream(f.uri) ?: error("无法读取媒体文件："+safeName)
   input.use { stream ->
    FileOutputStream(out).buffered().use { output -> copyStreamWithProgress(stream,output,safeName,progress) }
   }
   if(f.lastModified()>0) out.setLastModified(f.lastModified())
   if(ext in videoExt) videos++ else images++
  }
  return CopyStats(videos,images)
 }

 private fun updatePlaybackControlLabel() {
  if(!::videoControlPlay.isInitialized) return
  val playing=when {
   ::video.isInitialized && video.visibility==View.VISIBLE -> try { video.isPlaying } catch(_:Exception) { false }
   ::image.isInitialized && image.visibility==View.VISIBLE -> !imagePaused
   else -> false
  }
  videoControlPlay.text=if(playing) "暂停" else "播放"
 }

 private fun createPlaybackTouchListener(forImage:Boolean):View.OnTouchListener {
  if(!forImage) {
   var downX=0f
   var downY=0f
   return View.OnTouchListener { _,event ->
    when(event.actionMasked) {
     android.view.MotionEvent.ACTION_DOWN -> {
      downX=event.x
      downY=event.y
      true
     }
     android.view.MotionEvent.ACTION_MOVE -> true
     android.view.MotionEvent.ACTION_UP -> {
      val dx=event.x-downX
      val dy=event.y-downY
      val horizontal=kotlin.math.abs(dx)>dp(72) && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.25f
      val moved=kotlin.math.abs(dx)>dp(18) || kotlin.math.abs(dy)>dp(18)
      if(horizontal) {
       if(dx<0f) advance() else previous()
       showVideoControls()
      } else if(!moved) {
       showVideoControls()
      }
      true
     }
     android.view.MotionEvent.ACTION_CANCEL -> true
     else -> true
    }
   }
  }
  return View.OnTouchListener { _,event ->
   when(event.actionMasked) {
    android.view.MotionEvent.ACTION_DOWN -> {
     imageSwipeActive=true
     imageSwipeDragging=false
     imageSwipeDirection=0
     imageSwipeDeltaX=0f
     imageSwipeDownX=event.rawX
     imageSwipeDownY=event.rawY
     imageSwipeDownAt=event.eventTime
     imageSwipeGeneration=playbackGeneration
     cancelScheduledImageAdvance()
     image.animate().cancel()
     image.translationX=0f
     swipeNeighborImage.animate().cancel()
     swipeNeighborImage.visibility=View.GONE
     swipeNeighborImage.translationX=0f
     true
    }
    android.view.MotionEvent.ACTION_MOVE -> {
     if(!imageSwipeActive || imageSwipeGeneration!=playbackGeneration) return@OnTouchListener true
     val dx=event.rawX-imageSwipeDownX
     val dy=event.rawY-imageSwipeDownY
     if(kotlin.math.abs(dx)>dp(12) && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.15f) {
      imageSwipeDragging=true
      imageSwipeDeltaX=dx
      updateImageSwipeVisual(dx)
     }
     true
    }
    android.view.MotionEvent.ACTION_UP -> {
     if(!imageSwipeActive || imageSwipeGeneration!=playbackGeneration) {
      resetImageSwipe(false)
      showVideoControls()
      return@OnTouchListener true
     }
     val dx=event.rawX-imageSwipeDownX
     val dy=event.rawY-imageSwipeDownY
     val elapsed=(event.eventTime-imageSwipeDownAt).coerceAtLeast(1L)
     val distance=kotlin.math.abs(dx)
     val width=(stagePanel.width.takeIf { it>0 } ?: image.width).toFloat().coerceAtLeast(1f)
     val minimumDistance=maxOf(dp(76).toFloat(),width*0.18f)
     val velocity=distance*1000f/elapsed.toFloat()
     val quickSwipe=distance>dp(34) && velocity>850f
     val horizontal=kotlin.math.abs(dx)>dp(18) && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.15f
     val direction=if(dx<0f) 1 else -1
     val shouldChange=horizontal && (distance>=minimumDistance || quickSwipe)
     if(shouldChange) {
      imageSwipeDragging=true
      imageSwipeDeltaX=dx
      imageSwipeDirection=direction
      updateImageSwipeVisual(dx)
      val generation=imageSwipeGeneration
      imageSwipeActive=false
      if(!completeImageSwipe(direction,generation)) {
       // If the adjacent item is not an image (mixed playback), keep the existing
       // playlist behavior rather than showing an empty preview.
       resetImageSwipe(false,resumeTimer=false)
       if(direction>0) advance() else previous()
       showVideoControls()
      } else {
       imageSwipeDragging=false
       imageSwipeDirection=0
       showVideoControls()
      }
     } else {
      val wasTap=!imageSwipeDragging && distance<dp(18) && kotlin.math.abs(dy)<dp(18)
      resetImageSwipe(imageSwipeDragging)
      showVideoControls()
      if(wasTap && !imagePaused) scheduleImageAdvance(playbackGeneration)
     }
     true
    }
    android.view.MotionEvent.ACTION_CANCEL,
    android.view.MotionEvent.ACTION_POINTER_DOWN -> {
     resetImageSwipe(imageSwipeDragging)
     true
    }
    else -> true
   }
  }
 }

 private fun showVideoControls() {
  if(!::videoControls.isInitialized ||
   ((video.visibility!=View.VISIBLE) && (image.visibility!=View.VISIBLE)) ||
   (::calendarPanel.isInitialized && calendarPanel.visibility==View.VISIBLE)) return
  videoControlProgress.visibility=if(video.visibility==View.VISIBLE) View.VISIBLE else View.GONE
  updatePlaybackControlLabel()
  videoControls.visibility=View.VISIBLE
  handler.removeCallbacks(hideVideoControls)
  handler.postDelayed(hideVideoControls,4000)
 }
 private fun setPlaybackMode(playing:Boolean) {
  if(playing) {
   hiddenMenuHotspot.visibility=View.VISIBLE
   videoControls.visibility=View.GONE
   videoControlPlay.text="暂停"
   idlePanel.visibility=View.GONE
   headerPanel.visibility=View.GONE
   statusPanel.visibility=View.GONE
   buttons.visibility=View.GONE
   categoryButtons.visibility=View.GONE
   rootPanel.setPadding(0,0,0,0)
   rootPanel.clipToPadding=false
   stagePanel.setBackgroundColor(Color.BLACK)
   stagePanel.foreground=null
   stagePanel.clipToOutline=false
   // Use the entire Activity content area instead of the weighted home slot.
   val lp=stagePanel.layoutParams as LinearLayout.LayoutParams
   lp.width=LinearLayout.LayoutParams.MATCH_PARENT
   lp.height=LinearLayout.LayoutParams.MATCH_PARENT
   lp.weight=0f
   lp.setMargins(0,0,0,0)
   stagePanel.layoutParams=lp
  } else {
   if(::calendarPanel.isInitialized) calendarPanel.visibility=View.GONE
   hiddenMenuHotspot.visibility=View.GONE
   handler.removeCallbacks(hideVideoControls)
   videoControls.visibility=View.GONE
   idlePanel.visibility=View.VISIBLE
   headerPanel.visibility=View.VISIBLE
   statusPanel.visibility=View.VISIBLE
   buttons.visibility=View.VISIBLE
   categoryButtons.visibility=View.VISIBLE
   rootPanel.setPadding(dp(12),dp(10),dp(12),dp(10))
   // Returning to the menu must not paint a dark fill over the wallpaper.
   // Restore the home center as a completely transparent area.
   stagePanel.background=ColorDrawable(Color.TRANSPARENT)
   stagePanel.foreground=null
   stagePanel.clipToOutline=false
   val lp=stagePanel.layoutParams as LinearLayout.LayoutParams
   lp.width=LinearLayout.LayoutParams.MATCH_PARENT
   lp.height=0
   lp.weight=1f
   lp.setMargins(0,0,0,dp(10))
   stagePanel.layoutParams=lp
   rootPanel.clipToPadding=true
  }
  applyImmersiveMode()
  rootPanel.requestLayout()
  stagePanel.requestLayout()
 }

 private fun returnToMainMenu() {
  playbackGeneration++
  if(::calendarPanel.isInitialized) calendarPanel.visibility=View.GONE
  cancelScheduledImageAdvance()
  handler.removeCallbacks(hideVideoControls)
  try { video.stopPlayback() } catch (_:Exception) {}
  video.visibility=View.GONE
  image.visibility=View.GONE
  clearCurrentImage()
  activeItems.clear()
  imagePaused=false
  setPlaybackMode(false)
  setStatus("已返回主菜单",false)
  focusHomeStart()
 }

 private fun countMediaFiles(root:File):CopyStats {
  val videoExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov")
  val imageExt=setOf("jpg","jpeg","png","bmp","gif","webp")
  var videos=0
  var images=0
  // Count only root-level files so stale nested folders from older versions
  // cannot be treated as part of the current USB media library.
  if(root.exists() && root.isDirectory) {
   root.listFiles()?.filter { it.isFile }?.forEach { file ->
    when(file.extension.toLowerCase(java.util.Locale.ROOT)) {
     in videoExt -> videos++
     in imageExt -> images++
    }
   }
  }
  return CopyStats(videos,images)
 }

 private fun restoreCachedMediaOnStartup() {
  val base=File(filesDir,"USB内容")
  val cached=countMediaFiles(base)
  if(cached.total==0) {
   updateMediaCounts(0,0)
   android.util.Log.i("UsbPlayer","No cached local media to restore")
   val startupMode=getSharedPreferences("player",0).getInt("startupPlaybackMode",getSharedPreferences("player",0).getInt("mode",0)).coerceIn(0,3)
   if(startupMode==3) showCalendarMode()
   return
  }
  android.util.Log.i("UsbPlayer","Restoring cached media after app restart: videos=${cached.videos}, images=${cached.images}, path=${base.absolutePath}")
  scanAndPlay()
 }

 private fun scanAndPlay() {
  playbackGeneration++
  cancelScheduledImageAdvance()
  imagePaused=false
  clearCurrentImage()
  items.clear()
  activeItems.clear()
  val base=File(filesDir,"USB内容")
  val mediaExtensions=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  if(base.exists() && base.isDirectory) {
   // Only use files copied from the root of the selected USB volume.
   // Do not recursively include any old or manually created subfolder content.
   base.listFiles()
    ?.filter { it.isFile && it.extension.toLowerCase(java.util.Locale.ROOT) in mediaExtensions }
    ?.sortedBy { it.name.toLowerCase(java.util.Locale.ROOT) }
    ?.forEach { items.add(it) }
  }
  val videoCount=items.count { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("mp4","m4v","3gp","webm","mkv","avi","mov") }
  val imageCount=items.size-videoCount
  updateMediaCounts(videoCount,imageCount)
  val prefs=getSharedPreferences("player",0)
  val selectedMode=prefs.getInt("startupPlaybackMode",prefs.getInt("mode",0)).coerceIn(0,3)
  prefs.edit().putInt("mode",selectedMode).apply()
  if(selectedMode==3) {
   showCalendarMode()
   return
  }
  val selectedItems=when(selectedMode) {
   1 -> items.filter { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("mp4","m4v","3gp","webm","mkv","avi","mov") }
   2 -> items.filter { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("jpg","jpeg","png","bmp","gif","webp") }
   else -> items
  }
  activeItems.clear()
  activeItems.addAll(selectedItems)
  if(selectedMode==1 && getSharedPreferences("player",0).getInt("videoPlaybackMode",1)==2) activeItems.shuffle()
  if(activeItems.isEmpty()) {
   playbackGeneration++
   cancelScheduledImageAdvance()
   try { video.stopPlayback() } catch (_:Exception) {}
   video.visibility=View.GONE
   image.visibility=View.GONE
   clearCurrentImage()
   showCurrentMediaInfo()
   setPlaybackMode(false)
   setStatus(when(selectedMode) {
    1 -> "没有找到视频文件，请检查播放设置"
    2 -> "没有找到图片文件，请检查播放设置"
    else -> "文件已复制，但没有找到可播放的图片或视频"
   },false)
   buttons.visibility=View.VISIBLE
  } else {
   setPlaybackMode(true)
   setStatus("复制完成，开始自动播放",true)
   index=0
   consecutivePlaybackErrors=0
   play()
  }
 }

 private fun getInstalledVersionName():String {
  return try {
   @Suppress("DEPRECATION")
   packageManager.getPackageInfo(packageName,0).versionName ?: "未知"
  } catch(e:Exception) {
   android.util.Log.w("UsbPlayer","Unable to read app version",e)
   "未知"
  }
 }

 private fun toggleMuteFromRemote() {
  val prefs=getSharedPreferences("player",0)
  val audio=getSystemService(Context.AUDIO_SERVICE) as AudioManager
  val maxVolume=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
  val volume=prefs.getInt("musicVolume",audio.getStreamVolume(AudioManager.STREAM_MUSIC)).coerceIn(0,maxVolume)
  val muted=!prefs.getBoolean("muted",false)
  prefs.edit().putInt("musicVolume",volume).putBoolean("muted",muted).apply()
  applyAudioSettings(volume,muted)
  Toast.makeText(this,if(muted) "已静音" else "已取消静音",Toast.LENGTH_SHORT).show()
 }

 private fun applyAudioSettings(volume:Int,muted:Boolean) {
  try {
   val audio=getSystemService(Context.AUDIO_SERVICE) as AudioManager
   val max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
   audio.setStreamVolume(AudioManager.STREAM_MUSIC,if(muted) 0 else volume.coerceIn(0,max),0)
  } catch(e:Exception) {
   android.util.Log.e("UsbPlayer","Unable to apply audio settings",e)
  }
 }

 private fun applySavedAudioSettings() {
  val prefs=getSharedPreferences("player",0)
  if(!prefs.contains("musicVolume")) return
  try {
   val audio=getSystemService(Context.AUDIO_SERVICE) as AudioManager
   val max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
   applyAudioSettings(prefs.getInt("musicVolume",max).coerceIn(0,max),prefs.getBoolean("muted",false))
  } catch(e:Exception) {
   android.util.Log.e("UsbPlayer","Unable to restore saved audio settings",e)
  }
 }

 private fun showVersionHistory() {
  val history=try {
   assets.open("version_history.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
  } catch(e:Exception) {
   android.util.Log.e("UsbPlayer","Version history could not be loaded",e)
   "更新记录暂时无法读取。"
  }
  val versionText=TextView(this).apply {
   text="当前安装版本：V"+getInstalledVersionName()+"\n\n"+history
   textSize=16f
   setTextColor(Color.rgb(25,43,76))
   setPadding(dp(18),dp(12),dp(18),dp(12))
   setLineSpacing(dp(4).toFloat(),1.0f)
   setTextIsSelectable(true)
  }
  val scroll=ScrollView(this).apply {
   isFillViewport=true
   layoutParams=android.view.ViewGroup.LayoutParams(-1,dp(360))
   addView(versionText,android.view.ViewGroup.LayoutParams(-1,-2))
  }
  AlertDialog.Builder(this)
   .setTitle("版本信息与更新记录")
   .setView(scroll)
   .setPositiveButton("关闭",null)
   .show()
 }

 private fun showPlaybackSettings() {
  val prefs=getSharedPreferences("player",0)
  val audio=getSystemService(Context.AUDIO_SERVICE) as AudioManager
  val maxVolume=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
  val savedVolume=prefs.getInt("musicVolume",audio.getStreamVolume(AudioManager.STREAM_MUSIC)).coerceIn(0,maxVolume)
  val savedMuted=prefs.getBoolean("muted",false)
  val currentStartupMode=prefs.getInt("startupPlaybackMode",prefs.getInt("mode",0)).coerceIn(0,3)
  val currentVideoMode=prefs.getInt("videoPlaybackMode",1).coerceIn(0,2)
  val currentImageDuration=prefs.getLong("imageDurationMs",10000L).coerceIn(1000L,86400000L)
  val bootSupported=android.os.Build.VERSION.SDK_INT>=android.os.Build.VERSION_CODES.P
  val bootEnabled=bootSupported && prefs.getBoolean("bootAutoStart",false)
  val currentDisplayScaleMode=prefs.getInt("displayScaleMode",1).coerceIn(0,2)
  val currentBrightnessPercent=prefs.getInt("displayBrightnessPercent",-1).let { if(it<0) -1 else it.coerceIn(1,100) }
  val currentCalendarWeekStart=prefs.getInt("calendarWeekStart",java.util.Calendar.MONDAY)
  val currentCalendarTimeFormat24=prefs.getBoolean("calendarTimeFormat24",true)
  val currentCalendarDateFormat=prefs.getInt("calendarDateFormat",0).coerceIn(0,1)

  val navy=Color.rgb(12,48,112)
  val mutedNavy=Color.rgb(70,101,151)
  val blue=Color.rgb(0,112,235)
  fun roundedBackground(selected:Boolean,radius:Int=12):GradientDrawable {
   return GradientDrawable(GradientDrawable.Orientation.TL_BR,
    if(selected) intArrayOf(Color.rgb(0,142,255),Color.rgb(0,78,220))
    else intArrayOf(Color.argb(244,255,255,255),Color.argb(224,224,239,255))).apply {
     cornerRadius=dp(radius).toFloat()
     setStroke(dp(1),if(selected) Color.WHITE else Color.argb(225,255,255,255))
   }
  }
  fun glassCard():GradientDrawable=GradientDrawable(GradientDrawable.Orientation.TL_BR,
   intArrayOf(Color.argb(246,255,255,255),Color.argb(224,225,239,255))).apply {
   cornerRadius=dp(16).toFloat()
   setStroke(dp(1),Color.argb(235,255,255,255))
  }
  fun textView(text:String,size:Float,color:Int,bold:Boolean=false):TextView=TextView(this).apply {
   this.text=text
   textSize=size
   setTextColor(color)
   gravity=Gravity.CENTER_VERTICAL
   if(bold) setTypeface(Typeface.DEFAULT,Typeface.BOLD)
  }

  val root=FrameLayout(this).apply {
   setBackgroundColor(Color.TRANSPARENT)
   clipChildren=false
   clipToPadding=false
  }
  val panel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(16),dp(12),dp(16),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(250,255,255,255),Color.argb(239,226,241,255))).apply {
     cornerRadius=dp(24).toFloat()
     setStroke(dp(2),Color.argb(245,255,255,255))
   }
   elevation=dp(8).toFloat()
  }
  root.addView(panel,FrameLayout.LayoutParams(-1,-1).apply {
   gravity=Gravity.CENTER
   setMargins(dp(14),dp(10),dp(14),dp(10))
  })

  val header=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER_VERTICAL
   setPadding(dp(4),0,dp(4),dp(3))
  }
  val back=textView("‹",34f,navy,true).apply {
   gravity=Gravity.CENTER
   background=roundedBackground(false,12)
   isClickable=true
   isFocusable=true
  }
  header.addView(back,LinearLayout.LayoutParams(dp(58),dp(50)))
  val headingColumn=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
  }
  headingColumn.addView(textView("设置中心",27f,navy,true).apply { gravity=Gravity.CENTER })
  headingColumn.addView(textView("分类管理 · 遥控器友好 · 浅色高清界面",12f,mutedNavy).apply { gravity=Gravity.CENTER })
  header.addView(headingColumn,LinearLayout.LayoutParams(0,dp(50),1f))
  val versionBadge=textView("V"+getInstalledVersionName(),16f,navy,true).apply {
   gravity=Gravity.CENTER
   background=roundedBackground(false,12)
   isClickable=true
   isFocusable=true
   contentDescription="当前版本 V"+getInstalledVersionName()+"，点击查看更新记录"
   setOnClickListener { showVersionHistory() }
  }
  installRemoteFocus(versionBadge)
  header.addView(versionBadge,LinearLayout.LayoutParams(dp(116),dp(50)))
  panel.addView(header,LinearLayout.LayoutParams(-1,dp(58)))

  val body=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.FILL
  }
  val navigation=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   clipChildren=false
   clipToPadding=false
   setPadding(dp(10),dp(12),dp(10),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(228,239,248,255),Color.argb(212,215,234,255))).apply {
     cornerRadius=dp(18).toFloat()
     setStroke(dp(1),Color.argb(220,255,255,255))
   }
  }
  navigation.addView(textView("设置分类",16f,mutedNavy,true).apply {
   setPadding(dp(8),0,0,dp(8))
  },LinearLayout.LayoutParams(-1,dp(34)))
  val navButtons=mutableListOf<Pair<String,TextView>>()
  val contentFrame=FrameLayout(this).apply {
   background=glassCard()
   clipToPadding=false
  }
  body.addView(navigation,LinearLayout.LayoutParams(dp(188),-1).apply { marginEnd=dp(12) })
  body.addView(contentFrame,LinearLayout.LayoutParams(0,-1,1f))
  panel.addView(body,LinearLayout.LayoutParams(-1,0,1f).apply {
   topMargin=dp(8)
   bottomMargin=dp(8)
  })

  val pages=linkedMapOf<String,ScrollView>()
  fun createPage(key:String,title:String,description:String):LinearLayout {
   val scroll=ScrollView(this).apply {
    isFillViewport=true
    isVerticalScrollBarEnabled=false
    clipToPadding=false
   }
   val page=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    setPadding(dp(22),dp(18),dp(22),dp(18))
   }
   page.addView(textView(title,25f,navy,true),LinearLayout.LayoutParams(-1,dp(38)))
   page.addView(textView(description,14f,mutedNavy),LinearLayout.LayoutParams(-1,dp(30)))
   scroll.addView(page,android.view.ViewGroup.LayoutParams(-1,-2))
   contentFrame.addView(scroll,FrameLayout.LayoutParams(-1,-1))
   pages[key]=scroll
   return page
  }
  fun addSettingRow(rows:LinearLayout,title:String,symbol:String,height:Int,build:(LinearLayout)->Unit) {
   val card=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
    setPadding(dp(14),dp(4),dp(14),dp(4))
    background=glassCard()
   }
   val left=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
   }
   left.addView(SettingsIconView(this,symbol,navy),LinearLayout.LayoutParams(dp(44),-1))
   left.addView(textView(title,18f,navy,true),LinearLayout.LayoutParams(0,-1,1f))
   card.addView(left,LinearLayout.LayoutParams(dp(205),-1))
   card.addView(View(this).apply { setBackgroundColor(Color.argb(115,45,90,180)) },
    LinearLayout.LayoutParams(dp(1),dp(48)).apply { marginStart=dp(7); marginEnd=dp(14) })
   val right=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    gravity=Gravity.CENTER_VERTICAL
   }
   card.addView(right,LinearLayout.LayoutParams(0,-1,1f))
   build(right)
   rows.addView(card,LinearLayout.LayoutParams(-1,dp(height)).apply {
    bottomMargin=dp(9)
   })
  }
  fun makeChoiceGroup(options:List<Pair<String,Long>>,initial:Long,onSelect:(Long)->Unit):Pair<LinearLayout,(Long)->Unit> {
   val group=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
   }
   val buttons=mutableListOf<Pair<Long,TextView>>()
   fun applyChoice(value:Long) {
    buttons.forEach { item ->
     val selected=item.first==value
     val label=options.firstOrNull { it.second==item.first }?.first ?: ""
     item.second.background=roundedBackground(selected,12)
     item.second.setTextColor(if(selected) Color.WHITE else navy)
     item.second.setTypeface(Typeface.DEFAULT,Typeface.BOLD)
     item.second.text=if(selected) "✓  "+label else label
    }
    onSelect(value)
   }
   options.forEachIndexed { index,option ->
    val button=textView(option.first,16f,navy,true).apply {
     gravity=Gravity.CENTER
     background=roundedBackground(false,12)
     isClickable=true
     isFocusable=true
     isFocusableInTouchMode=true
     setPadding(dp(4),0,dp(4),0)
    }
    buttons.add(option.second to button)
    group.addView(button,LinearLayout.LayoutParams(0,dp(46),1f).apply {
     if(index>0) marginStart=dp(8)
    })
    installRemoteFocus(button)
    button.setOnClickListener { applyChoice(option.second) }
   }
   val selector:(Long)->Unit={value -> applyChoice(value)}
   selector(initial)
   return Pair(group,selector)
  }

  var selectedStartupMode=currentStartupMode.toLong()
  var selectedVideoMode=currentVideoMode.toLong()
  var selectedDurationMs=if(listOf(5000L,10000L,15000L,30000L,60000L,300000L,600000L,900000L).contains(currentImageDuration)) currentImageDuration else -1L
  var customMinutes=((currentImageDuration+59999L)/60000L).toInt().coerceIn(1,60)
  var selectedDisplayScaleMode=currentDisplayScaleMode.toLong()
  var selectedBrightnessPercent=currentBrightnessPercent
  var selectedCalendarWeekStart=if(currentCalendarWeekStart==java.util.Calendar.MONDAY) java.util.Calendar.MONDAY.toLong() else java.util.Calendar.SUNDAY.toLong()
  var selectedCalendarTimeFormat24=currentCalendarTimeFormat24
  var selectedCalendarDateFormat=currentCalendarDateFormat.toLong()
  val playbackPage=createPage("playback","播放设置","管理视频循环方式、音量和静音")
  val videoChoices=makeChoiceGroup(listOf("单个循环" to 0L,"顺序循环" to 1L,"随机循环" to 2L),selectedVideoMode) {
   selectedVideoMode=it
  }
  addSettingRow(playbackPage,"视频播放模式","repeat",68) {
   it.addView(videoChoices.first,LinearLayout.LayoutParams(-1,dp(46)))
  }

  val volumePercent=if(maxVolume>0) (savedVolume*100/maxVolume).coerceIn(0,100) else 70
  val volumeLabel=textView(volumePercent.toString()+"%",17f,navy,true).apply { gravity=Gravity.CENTER }
  val volumeSeek=SeekBar(this).apply {
   isFocusable=true
   isFocusableInTouchMode=true
   max=100
   progress=volumePercent
   progressTintList=android.content.res.ColorStateList.valueOf(blue)
   thumbTintList=android.content.res.ColorStateList.valueOf(Color.WHITE)
  }
  installRemoteFocus(volumeSeek)
  volumeSeek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
   override fun onStartTrackingTouch(seekBar:SeekBar?) {}
   override fun onStopTrackingTouch(seekBar:SeekBar?) {}
   override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean) {
    volumeLabel.text=progress.toString()+"%"
   }
  })
  val muteSwitch=Switch(this).apply {
   isFocusable=true
   isFocusableInTouchMode=true
   text="静音"
   textSize=15f
   setTextColor(navy)
   isChecked=savedMuted
  }
  installRemoteFocus(muteSwitch)
  addSettingRow(playbackPage,"音量设置","volume",66) { right ->
   val line=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
   line.addView(SettingsIconView(this,"volume",navy),LinearLayout.LayoutParams(dp(42),dp(46)))
   line.addView(volumeSeek,LinearLayout.LayoutParams(0,dp(46),1f))
   line.addView(volumeLabel,LinearLayout.LayoutParams(dp(62),dp(46)))
   line.addView(View(this).apply { setBackgroundColor(Color.argb(115,45,90,180)) },
    LinearLayout.LayoutParams(dp(1),dp(38)).apply { marginStart=dp(6); marginEnd=dp(8) })
   line.addView(muteSwitch,LinearLayout.LayoutParams(dp(112),dp(46)))
   right.addView(line,LinearLayout.LayoutParams(-1,dp(46)))
  }

  val imagePage=createPage("image","图片设置","设置图片自动轮播的时间间隔")
  val presetDurations=listOf(
   "5秒" to 5000L,"10秒" to 10000L,"15秒" to 15000L,
   "30秒" to 30000L,"60秒 / 1分钟" to 60000L,
   "5分钟" to 300000L,"10分钟" to 600000L,"15分钟" to 900000L
  )
  val durationGrid=GridLayout(this).apply {
   columnCount=3
   rowCount=3
  }
  val durationButtons=mutableListOf<Pair<Long,TextView>>()
  fun applyDurationChoice(value:Long) {
   selectedDurationMs=value
   durationButtons.forEach { item ->
    val selected=item.first==value
    val label=presetDurations.firstOrNull { it.second==item.first }?.first ?: ""
    item.second.background=roundedBackground(selected,10)
    item.second.setTextColor(if(selected) Color.WHITE else navy)
    item.second.text=if(selected) "✓  "+label else label
   }
  }
  presetDurations.forEachIndexed { index,option ->
   val button=textView(option.first,15f,navy,true).apply {
    gravity=Gravity.CENTER
    background=roundedBackground(false,10)
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    setPadding(dp(3),0,dp(3),0)
   }
   durationButtons.add(option.second to button)
   durationGrid.addView(button,GridLayout.LayoutParams(
    GridLayout.spec(index/3,1f),GridLayout.spec(index%3,1f)
   ).apply {
    width=0
    height=dp(38)
    setMargins(dp(4),dp(3),dp(4),dp(3))
   })
   installRemoteFocus(button)
   button.setOnClickListener { applyDurationChoice(option.second) }
  }
  applyDurationChoice(selectedDurationMs)
  val durationChoices=Pair(durationGrid,{value:Long -> applyDurationChoice(value)})
  val minuteTens=textView((customMinutes/10).toString(),17f,navy,true).apply {
   gravity=Gravity.CENTER
   textSize=19f
   background=roundedBackground(false,7)
  }
  val minuteOnes=textView((customMinutes%10).toString(),17f,navy,true).apply {
   gravity=Gravity.CENTER
   background=roundedBackground(false,7)
  }
  fun updateCustomMinuteDisplay() {
   minuteTens.text=(customMinutes/10).toString()
   minuteOnes.text=(customMinutes%10).toString()
  }
  fun minuteAdjustButton(symbol:String,change:Int)=textView(symbol,25f,navy,true).apply {
   gravity=Gravity.CENTER
   background=roundedBackground(false,8)
   isClickable=true
   isFocusable=true
   isFocusableInTouchMode=true
   contentDescription=if(change<0) "减少一分钟" else "增加一分钟"
   installRemoteFocus(this)
   setOnClickListener {
    customMinutes=(customMinutes+change).coerceIn(1,60)
    updateCustomMinuteDisplay()
    selectedDurationMs=-1L
    durationChoices.second(-1L)
   }
  }
  val minuteMinus=minuteAdjustButton("−",-1)
  val minutePlus=minuteAdjustButton("+",1)
  addSettingRow(imagePage,"图片播放间隔","image",184) { right ->
   right.addView(durationChoices.first,LinearLayout.LayoutParams(-1,dp(132)))
   val customLine=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
    setPadding(0,dp(3),0,0)
   }
   customLine.addView(textView("自定义时间：",15f,navy,true),LinearLayout.LayoutParams(dp(112),dp(36)))
   customLine.addView(minuteMinus,LinearLayout.LayoutParams(dp(40),dp(36)).apply { marginEnd=dp(6) })
   val digits=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER
    addView(minuteTens,LinearLayout.LayoutParams(dp(28),dp(36)))
    addView(View(this@MainActivity).apply { setBackgroundColor(Color.TRANSPARENT) },LinearLayout.LayoutParams(dp(5),dp(1)))
    addView(minuteOnes,LinearLayout.LayoutParams(dp(28),dp(36)))
   }
   customLine.addView(digits,LinearLayout.LayoutParams(dp(61),dp(36)))
   customLine.addView(minutePlus,LinearLayout.LayoutParams(dp(40),dp(36)).apply { marginStart=dp(6); marginEnd=dp(8) })
   customLine.addView(textView("分钟（1–60）",14f,mutedNavy),LinearLayout.LayoutParams(dp(118),dp(36)))
   right.addView(customLine,LinearLayout.LayoutParams(-1,dp(42)))
  }

  val systemPage=createPage("system","系统设置","选择开机播放内容并管理设备启动行为")
  val startupModeButtons=mutableListOf<Pair<Long,TextView>>()
  val startupModeGrid=GridLayout(this).apply {
   columnCount=2
   rowCount=2
  }
  fun applyStartupMode(value:Long) {
   startupModeButtons.forEach { item ->
    val selected=item.first==value
    val optionLabel=when(item.first) {
     2L -> "图片播放"
     1L -> "视频播放"
     3L -> "日历显示"
     else -> "图片＋视频混播"
    }
    item.second.background=roundedBackground(selected,12)
    item.second.setTextColor(if(selected) Color.WHITE else navy)
    item.second.text=if(selected) "✓  "+optionLabel else optionLabel
   }
   selectedStartupMode=value
  }
  listOf("图片播放" to 2L,"视频播放" to 1L,"日历显示" to 3L,"图片＋视频混播" to 0L).forEachIndexed { index,option ->
   val button=textView(option.first,16f,navy,true).apply {
    gravity=Gravity.CENTER
    background=roundedBackground(false,12)
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    setPadding(dp(5),0,dp(5),0)
   }
   startupModeButtons.add(option.second to button)
   startupModeGrid.addView(button,GridLayout.LayoutParams(
    GridLayout.spec(index/2,1f),GridLayout.spec(index%2,1f)
   ).apply {
    width=0
    height=dp(48)
    setMargins(dp(4),dp(4),dp(4),dp(4))
   })
   installRemoteFocus(button)
   button.setOnClickListener { applyStartupMode(option.second) }
  }
  applyStartupMode(selectedStartupMode)
  addSettingRow(systemPage,"开机播放模式","content",124) { right ->
   right.addView(startupModeGrid,LinearLayout.LayoutParams(-1,dp(112)))
  }
  val bootSwitch=Switch(this).apply {
   isFocusable=true
   isFocusableInTouchMode=true
   isEnabled=bootSupported
   alpha=if(bootSupported) 1f else 0.55f
   isChecked=bootEnabled
   text=""
   textSize=16f
   setTextColor(navy)
  }
  installRemoteFocus(bootSwitch)
  addSettingRow(systemPage,"设备启动","power",78) { right ->
   val line=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
   val descriptions=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL }
   descriptions.addView(textView("开机自动启动播放器",17f,navy,true))
   descriptions.addView(textView(
    if(bootSupported) "设备重启后自动恢复上次播放设置" else "当前 Android 版本不支持此选项（需 Android 9 及以上）",
    13f,mutedNavy
   ))
   line.addView(descriptions,LinearLayout.LayoutParams(0,-1,1f))
   line.addView(bootSwitch,LinearLayout.LayoutParams(dp(72),dp(46)))
   right.addView(line,LinearLayout.LayoutParams(-1,dp(48)))
  }
  val systemInfo=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(16),dp(12),dp(16),dp(12))
   background=glassCard()
  }
  systemInfo.addView(textView("设备信息",17f,navy,true),LinearLayout.LayoutParams(-1,dp(28)))
  systemInfo.addView(textView("Android "+android.os.Build.VERSION.RELEASE+"  ·  API "+android.os.Build.VERSION.SDK_INT,14f,mutedNavy),LinearLayout.LayoutParams(-1,dp(28)))
  systemInfo.addView(textView("播放器版本 V"+getInstalledVersionName(),14f,mutedNavy),LinearLayout.LayoutParams(-1,dp(28)))
  systemPage.addView(systemInfo,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })

  fun addReservedPage(page:LinearLayout,icon:String,title:String,description:String) {
   val card=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    gravity=Gravity.CENTER
    setPadding(dp(24),dp(30),dp(24),dp(30))
    background=glassCard()
   }
   card.addView(textView(icon,42f,blue,true).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,dp(62)))
   card.addView(textView(title,21f,navy,true).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,dp(42)))
   card.addView(textView(description,15f,mutedNavy).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,dp(58)))
   page.addView(card,LinearLayout.LayoutParams(-1,dp(210)).apply { topMargin=dp(12) })
  }
  val displayPage=createPage("display","显示设置","调整视频和图片画面比例，以及播放器窗口亮度")
  val displayScaleChoices=makeChoiceGroup(
   listOf("完整显示" to 0L,"填充屏幕" to 1L,"拉伸铺满" to 2L),
   selectedDisplayScaleMode
  ) { selectedDisplayScaleMode=it }
  addSettingRow(displayPage,"画面显示方式","display",68) { right ->
   right.addView(displayScaleChoices.first,LinearLayout.LayoutParams(-1,dp(46)))
  }
  val brightnessFollowSwitch=Switch(this).apply {
   text="跟随系统"
   textSize=15f
   setTextColor(navy)
   isFocusable=true
   isFocusableInTouchMode=true
   isChecked=selectedBrightnessPercent<0
  }
  val brightnessSeek=SeekBar(this).apply {
   max=100
   progress=if(selectedBrightnessPercent<0) 75 else selectedBrightnessPercent.coerceIn(1,100)
   isEnabled=selectedBrightnessPercent>=0
   isFocusable=true
   isFocusableInTouchMode=true
   progressTintList=android.content.res.ColorStateList.valueOf(blue)
   thumbTintList=android.content.res.ColorStateList.valueOf(Color.WHITE)
  }
  val brightnessLabel=textView(
   if(selectedBrightnessPercent<0) "系统" else selectedBrightnessPercent.toString()+"%",
   15f,navy,true
  ).apply { gravity=Gravity.CENTER }
  fun updateBrightnessControls() {
   val follows=brightnessFollowSwitch.isChecked
   brightnessSeek.isEnabled=!follows
   brightnessLabel.text=if(follows) "系统" else brightnessSeek.progress.coerceIn(10,100).toString()+"%"
  }
  installRemoteFocus(brightnessFollowSwitch)
  installRemoteFocus(brightnessSeek)
  brightnessFollowSwitch.setOnCheckedChangeListener { _,checked ->
   if(checked) {
    selectedBrightnessPercent=-1
    applyDisplayBrightness(-1)
   } else {
    if(selectedBrightnessPercent<0) selectedBrightnessPercent=brightnessSeek.progress.coerceIn(1,100)
    applyDisplayBrightness(selectedBrightnessPercent)
   }
   updateBrightnessControls()
  }
  brightnessSeek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
   override fun onStartTrackingTouch(seekBar:SeekBar?) {}
   override fun onStopTrackingTouch(seekBar:SeekBar?) {}
   override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean) {
    val safeProgress=progress.coerceIn(1,100)
    if(fromUser && safeProgress!=progress) brightnessSeek.progress=safeProgress
    if(!brightnessFollowSwitch.isChecked) {
     selectedBrightnessPercent=safeProgress
     applyDisplayBrightness(safeProgress)
    }
    updateBrightnessControls()
   }
  })
  addSettingRow(displayPage,"亮度来源","brightness",62) { right ->
   right.addView(brightnessFollowSwitch,LinearLayout.LayoutParams(-1,dp(44)))
  }
  addSettingRow(displayPage,"自定义亮度","brightness",68) { right ->
   val line=LinearLayout(this).apply {
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER_VERTICAL
   }
   line.addView(brightnessSeek,LinearLayout.LayoutParams(0,dp(46),1f))
   line.addView(brightnessLabel,LinearLayout.LayoutParams(dp(62),dp(46)))
   right.addView(line,LinearLayout.LayoutParams(-1,dp(46)))
  }
  displayPage.addView(textView("拖动滑块即可实时预览亮度；保存后自动记住。仅调整播放器窗口，不修改系统亮度。",13f,mutedNavy),
   LinearLayout.LayoutParams(-1,dp(42)))

  val calendarPage=createPage("calendar","日历设置","调整日历星期排列、日期格式和时间显示方式")
  val weekStartChoices=makeChoiceGroup(
   listOf("周日开始" to java.util.Calendar.SUNDAY.toLong(),"周一开始" to java.util.Calendar.MONDAY.toLong()),
   selectedCalendarWeekStart
  ) { selectedCalendarWeekStart=it }
  addSettingRow(calendarPage,"每周起始日","calendar",68) { right ->
   right.addView(weekStartChoices.first,LinearLayout.LayoutParams(-1,dp(46)))
  }
  val calendarTimeChoices=makeChoiceGroup(
   listOf("24小时制" to 24L,"12小时制" to 12L),
   if(selectedCalendarTimeFormat24) 24L else 12L
  ) { selectedCalendarTimeFormat24=it==24L }
  addSettingRow(calendarPage,"时间显示","calendar",68) { right ->
   right.addView(calendarTimeChoices.first,LinearLayout.LayoutParams(-1,dp(46)))
  }
  val calendarDateChoices=makeChoiceGroup(
   listOf("中文日期" to 0L,"年-月-日" to 1L),
   selectedCalendarDateFormat
  ) { selectedCalendarDateFormat=it }
  addSettingRow(calendarPage,"日期格式","calendar",68) { right ->
   right.addView(calendarDateChoices.first,LinearLayout.LayoutParams(-1,dp(46)))
  }

  var activeCategoryKey="playback"
  fun activatePage(key:String) {
   activeCategoryKey=key
   pages.forEach { entry -> entry.value.visibility=if(entry.key==key) View.VISIBLE else View.GONE }
   navButtons.forEach { entry ->
    val selected=entry.first==key
    entry.second.background=roundedBackground(selected,14)
    entry.second.setTextColor(if(selected) Color.WHITE else navy)
    entry.second.elevation=dp(if(selected) 4 else 1).toFloat()
    entry.second.alpha=1f
   }
  }
  fun firstFocusableIn(rootView:View):View? {
   if(rootView is android.view.ViewGroup) {
    for(index in 0 until rootView.childCount) {
     val candidate=firstFocusableIn(rootView.getChildAt(index))
     if(candidate!=null) return candidate
    }
   }
   return if(rootView.isFocusable && rootView.isEnabled && rootView.visibility==View.VISIBLE) rootView else null
  }
  val categories=listOf(
   Triple("image","图片设置","▧"),
   Triple("system","系统设置","⚙"),
   Triple("playback","播放设置","▶"),
   Triple("display","显示设置","▣"),
   Triple("calendar","日历设置","▦")
  )
  categories.forEach { category ->
   val button=textView(category.third+"   "+category.second,18f,navy,true).apply {
    gravity=Gravity.CENTER_VERTICAL
    setPadding(dp(14),0,dp(8),0)
    background=roundedBackground(false,13)
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    elevation=dp(1).toFloat()
   }
   button.setOnFocusChangeListener { target,hasFocus ->
    target.elevation=dp(if(hasFocus || category.first==activeCategoryKey) 4 else 1).toFloat()
   }
   navButtons.add(category.first to button)
   navigation.addView(button,LinearLayout.LayoutParams(-1,dp(58)).apply { bottomMargin=dp(7) })
   button.setOnClickListener { activatePage(category.first) }
  }
  activatePage("playback")

  val footer=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL
   gravity=Gravity.CENTER
   setPadding(dp(4),dp(3),dp(4),0)
  }
  fun footerButton(title:String,primary:Boolean,action:()->Unit):TextView {
   return textView(title,18f,if(primary) Color.WHITE else navy,true).apply {
    gravity=Gravity.CENTER
    background=roundedBackground(primary,14)
    isClickable=true
    isFocusable=true
    isFocusableInTouchMode=true
    installRemoteFocus(this)
    setOnClickListener { action() }
   }
  }
  var dialog:Dialog?=null
  var brightnessCommitted=false
  val saveButton=footerButton("保存设置",true) {
   brightnessCommitted=true
   val durationMs=if(selectedDurationMs==-1L) customMinutes.toLong()*60000L else selectedDurationMs
   val volume=(volumeSeek.progress*maxVolume/100f).toInt().coerceIn(0,maxVolume)
   val muted=muteSwitch.isChecked
   val autoStart=bootSupported && bootSwitch.isChecked
   prefs.edit().putInt("startupPlaybackMode",selectedStartupMode.toInt())
    .putInt("mode",selectedStartupMode.toInt())
    .putInt("videoPlaybackMode",selectedVideoMode.toInt())
    .putLong("imageDurationMs",durationMs)
    .putInt("musicVolume",volume)
    .putBoolean("muted",muted)
    .putBoolean("bootAutoStart",autoStart)
    .putInt("displayScaleMode",selectedDisplayScaleMode.toInt())
    .putInt("displayBrightnessPercent",if(brightnessFollowSwitch.isChecked) -1 else selectedBrightnessPercent.coerceIn(10,100))
    .putInt("calendarWeekStart",selectedCalendarWeekStart.toInt())
    .putBoolean("calendarTimeFormat24",selectedCalendarTimeFormat24)
    .putInt("calendarDateFormat",selectedCalendarDateFormat.toInt()).apply()
   applyAudioSettings(volume,muted)
   applyDisplayScaleMode(selectedDisplayScaleMode.toInt())
   applyDisplayBrightness(if(brightnessFollowSwitch.isChecked) -1 else selectedBrightnessPercent.coerceIn(10,100))
   handler.removeCallbacks(clockUpdater)
   handler.post(clockUpdater)
   updateCalendarDisplay()
   try {
    val component=android.content.ComponentName(this,StartupReceiver::class.java)
    packageManager.setComponentEnabledSetting(component,
     PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
     PackageManager.DONT_KILL_APP)
   } catch(e:Exception) {
    android.util.Log.e("UsbPlayer","Unable to update startup setting",e)
   }
   dialog?.dismiss()
   if(items.isNotEmpty() || selectedStartupMode.toInt()==3) {
    startCategory(when(selectedStartupMode.toInt()) { 1 -> "video"; 2 -> "image"; 3 -> "calendar"; else -> "all" })
   } else setStatus("设置已保存，等待媒体资料",false)
  }
  val resetButton=footerButton("恢复默认",false) {
   applyStartupMode(0L)
   videoChoices.second(1L)
   customMinutes=1
   updateCustomMinuteDisplay()
   durationChoices.second(10000L)
   volumeSeek.progress=70
   muteSwitch.isChecked=false
   bootSwitch.isChecked=false
   displayScaleChoices.second(1L)
   selectedBrightnessPercent=-1
   brightnessFollowSwitch.isChecked=true
   brightnessSeek.progress=75
   applyDisplayBrightness(-1)
   updateBrightnessControls()
   weekStartChoices.second(java.util.Calendar.MONDAY.toLong())
   calendarTimeChoices.second(24L)
   calendarDateChoices.second(0L)
   Toast.makeText(this,"已恢复默认值，点击保存设置生效",Toast.LENGTH_SHORT).show()
  }
  val cancelButton=footerButton("取消",false) { dialog?.dismiss() }
  footer.addView(saveButton,LinearLayout.LayoutParams(0,dp(58),1.15f).apply { marginEnd=dp(9) })
  footer.addView(resetButton,LinearLayout.LayoutParams(0,dp(58),1f).apply { marginStart=dp(5); marginEnd=dp(5) })
  footer.addView(cancelButton,LinearLayout.LayoutParams(0,dp(58),1f).apply { marginStart=dp(9) })
  panel.addView(footer,LinearLayout.LayoutParams(-1,dp(66)))

  val settingsDialog=Dialog(this,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
  dialog=settingsDialog
  settingsDialog.setContentView(root,FrameLayout.LayoutParams(
   WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT
  ))
  back.isFocusable=true
  installRemoteFocus(back)
  back.setOnClickListener { settingsDialog.dismiss() }

  settingsDialog.window?.apply {
   setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
   addFlags(
    WindowManager.LayoutParams.FLAG_FULLSCREEN or
    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
    WindowManager.LayoutParams.FLAG_DIM_BEHIND
   )
   setDimAmount(0.10f)
   setGravity(Gravity.CENTER)
   setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
  }
  settingsDialog.setOnShowListener {
   val settingsWindow=settingsDialog.window
   if(settingsWindow!=null) {
    activeSettingsWindow=settingsWindow
    applyDisplayBrightness(if(brightnessFollowSwitch.isChecked) -1 else brightnessSeek.progress.coerceIn(1,100))
    settingsWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    settingsWindow.setGravity(Gravity.CENTER)
    settingsWindow.setDimAmount(0.10f)
    applySettingsDialogImmersiveMode(settingsWindow)
    settingsWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
    settingsWindow.decorView.setOnSystemUiVisibilityChangeListener { visibility ->
     val required=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
     if((visibility and required)!=required && settingsDialog.isShowing) {
      settingsWindow.decorView.post {
       if(settingsDialog.isShowing) applySettingsDialogImmersiveMode(settingsWindow)
      }
     }
    }
    settingsWindow.decorView.post {
     if(settingsDialog.isShowing) {
      applySettingsDialogImmersiveMode(settingsWindow)
      settingsWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
      root.layoutParams=FrameLayout.LayoutParams(
       WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT
      )
      root.requestLayout()
      panel.requestLayout()
     }
    }
   }
  }
  settingsDialog.setOnDismissListener {
   activeSettingsWindow=null
   if(!brightnessCommitted) applyDisplayBrightness(currentBrightnessPercent)
   applyImmersiveMode()
  }
  settingsDialog.setOnKeyListener { _,keyCode,event ->
   if(keyCode==android.view.KeyEvent.KEYCODE_BACK || keyCode==android.view.KeyEvent.KEYCODE_ESCAPE) {
    if(event.action==android.view.KeyEvent.ACTION_DOWN) settingsDialog.dismiss()
    true
   } else if(event.action!=android.view.KeyEvent.ACTION_DOWN) {
    false
   } else {
    val focused=settingsDialog.window?.decorView?.findFocus()
    val navIndex=navButtons.indexOfFirst { it.second===focused }
    when(keyCode) {
     android.view.KeyEvent.KEYCODE_DPAD_UP -> {
      if(navIndex>=0) {
       navButtons[(navIndex-1).coerceAtLeast(0)].second.requestFocus()
       true
      } else false
     }
     android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
      if(navIndex>=0) {
       navButtons[(navIndex+1).coerceAtMost(navButtons.lastIndex)].second.requestFocus()
       true
      } else false
     }
     android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
      if(navIndex>=0) {
       pages[activeCategoryKey]?.let { firstFocusableIn(it) }?.requestFocus()
       true
      } else false
     }
     android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
      if(navIndex>=0) {
       true
      } else if(focused is SeekBar) {
       false
      } else if(pages[activeCategoryKey]?.hasFocus()==true) {
       navButtons.firstOrNull { it.first==activeCategoryKey }?.second?.requestFocus()
       true
      } else false
     }
     android.view.KeyEvent.KEYCODE_DPAD_CENTER,
     android.view.KeyEvent.KEYCODE_ENTER,
     android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
     android.view.KeyEvent.KEYCODE_BUTTON_A -> {
      if(navIndex>=0) {
       navButtons[navIndex].second.performClick()
       true
      } else false
     }
     else -> false
    }
   }
  }
  settingsDialog.show()
  settingsDialog.window?.decorView?.post {
   if(settingsDialog.isShowing) {
    (navButtons.firstOrNull { it.first=="playback" }?.second ?: back).requestFocus()
   }
  }
 }

 private fun startCategory(category:String) {
  val mode=when(category) { "video" -> 1; "image" -> 2; "calendar" -> 3; else -> 0 }
  getSharedPreferences("player",0).edit().putInt("mode",mode).apply()
  activeItems.clear()
  if(category=="calendar") {
   showCalendarMode()
   return
  }
  calendarPanel.visibility=View.GONE
  when(category) {
   "video" -> activeItems.addAll(items.filter { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("mp4","m4v","3gp","webm","mkv","avi","mov") })
   "image" -> activeItems.addAll(items.filter { it.extension.toLowerCase(java.util.Locale.ROOT) in setOf("jpg","jpeg","png","bmp","gif","webp") })
   else -> activeItems.addAll(items)
  }
  if(category=="video" && getSharedPreferences("player",0).getInt("videoPlaybackMode",1)==2) activeItems.shuffle()
  if(activeItems.isEmpty()) {
   playbackGeneration++
   cancelScheduledImageAdvance()
   imagePaused=false
   try { video.stopPlayback() } catch (_:Exception) {}
   video.visibility=View.GONE
   image.visibility=View.GONE
   clearCurrentImage()
   setPlaybackMode(false)
   setStatus(if(category=="video") "没有找到视频文件" else if(category=="image") "没有找到图片文件" else "没有可播放文件",false)
   return
  }
  index=0
  consecutivePlaybackErrors=0
  setStatus(if(category=="video") "视频循环播放" else if(category=="image") "图片循环浏览" else "视频和图片混合循环播放",true)
  play()
 }

 private fun play() {
  if(activeItems.isEmpty()) return
  if(::calendarPanel.isInitialized) calendarPanel.visibility=View.GONE
  playbackGeneration++
  val generation=playbackGeneration
  cancelScheduledImageAdvance()
  clearSwipePreviews(currentImageBitmap)
  if(::image.isInitialized) image.translationX=0f
  imagePaused=false
  showCurrentMediaInfo()
  setPlaybackMode(true)
  val f=activeItems[index.coerceIn(0,activeItems.lastIndex)]
  val ext=f.extension.toLowerCase(java.util.Locale.ROOT)
  val imageExtensions=setOf("jpg","jpeg","png","bmp","gif","webp")
  if(ext in imageExtensions) {
   try { video.stopPlayback() } catch (_:Exception) {}
   video.visibility=View.GONE
   image.visibility=View.VISIBLE
   // Keep the previous photo visible while the next image is decoded in the background.
   // The decoded bitmap replaces it atomically in showAdImage(), preventing a black flash.
   showAdImage(f,generation)
  } else {
   image.visibility=View.GONE
   clearCurrentImage()
   video.visibility=View.VISIBLE
   video.setOnCompletionListener {
    if(generation==playbackGeneration) advance(generation,false)
   }
   video.setOnInfoListener { _,what,extra ->
    if(generation==playbackGeneration) {
     when(what) {
      MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START ->
       android.util.Log.i("UsbPlayer","VIDEO_RENDERING_START: ${f.name}")
      MediaPlayer.MEDIA_INFO_VIDEO_TRACK_LAGGING ->
       android.util.Log.w("UsbPlayer","VIDEO_TRACK_LAGGING: ${f.name}")
      else -> android.util.Log.d("UsbPlayer","Video info: ${f.name}, what=$what extra=$extra")
     }
    }
    false
   }
   video.setOnErrorListener { _,what,extra ->
    if(generation==playbackGeneration) {
     val unsupported=what==MediaPlayer.MEDIA_ERROR_UNSUPPORTED || what==MediaPlayer.MEDIA_ERROR_MALFORMED
     val hint=if(unsupported) "视频格式或编码不受支持" else "视频解码或读取失败"
     android.util.Log.e("UsbPlayer","Video playback error: ${f.name}, what=$what extra=$extra, hint=$hint")
     scheduleMediaPlaybackFailure(f,"视频",hint+"（错误码 $what/$extra）",generation)
    }
    true
   }
   video.setOnPreparedListener { mp ->
    if(generation==playbackGeneration) {
     mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
     val prefs=getSharedPreferences("player",0)
     mp.isLooping=(prefs.getInt("mode",0)==1 && prefs.getInt("videoPlaybackMode",1)==0)
     consecutivePlaybackErrors=0
     // Restore V1.170's source-size measurement before starting the SurfaceView.
     (video as? CropVideoView)?.setSourceVideoSize(mp.videoWidth,mp.videoHeight)
     video.start()
     updatePlaybackControlLabel()
     applyImmersiveMode()
    }
   }
   try {
    video.setVideoPath(f.absolutePath)
   } catch(e:Exception) {
    android.util.Log.e("UsbPlayer","Unable to open video: ${f.name}",e)
    scheduleMediaPlaybackFailure(f,"视频","视频文件无法打开，可能格式不支持或文件已损坏",generation)
   }
  }
 }
 private fun scheduleMediaPlaybackFailure(file:File,mediaType:String,reason:String,generation:Int) {
  val message=mediaType+"暂不支持或无法播放："+reason+"；3秒后自动跳过「"+file.name+"」"
  android.util.Log.w("UsbPlayer",message)
  setStatus(message,false)
  runOnUiThread {
   if(generation!=playbackGeneration || isFinishing || isDestroyed) return@runOnUiThread
   val detail=TextView(this).apply {
    text="文件名称：\\n"+file.name+"\\n\\n所在目录：\\n"+(file.parentFile?.absolutePath ?: "U盘根目录")+"\\n\\n失败原因：\\n"+reason+"\\n\\n3秒后自动跳过"
    textSize=19f
    setTextColor(Color.rgb(35,48,66))
    setPadding(dp(22),dp(14),dp(22),dp(18))
    setTextIsSelectable(true)
   }
   val dialog=android.app.AlertDialog.Builder(this)
    .setTitle(mediaType+"无法播放")
    .setView(detail)
    .setCancelable(false)
    .create()
   dialog.show()
   dialog.window?.setLayout(
    (resources.displayMetrics.widthPixels-dp(64)).coerceAtMost(dp(760)),
    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
   )
   handler.postDelayed({
    if(dialog.isShowing) dialog.dismiss()
    // Skip only if this failed item is still current.
    if(generation==playbackGeneration && activeItems.isNotEmpty()) {
     advance(generation,true)
    }
   },3000L)
  }
 }

 private fun advance(expectedGeneration:Int?=null,failed:Boolean=false) {
  if(activeItems.isEmpty()) return
  if(expectedGeneration!=null && expectedGeneration!=playbackGeneration) return
  if(failed) {
   consecutivePlaybackErrors++
   if(consecutivePlaybackErrors>=activeItems.size) {
    cancelScheduledImageAdvance()
    setStatus("播放列表中的视频/图片均无法正常解码，可能存在不支持的格式、编码或损坏文件；5秒后重新尝试",false)
    val generation=playbackGeneration
    handler.postDelayed({
     if(generation==playbackGeneration && activeItems.isNotEmpty()) {
      consecutivePlaybackErrors=0
      index=0
      play()
     }
    },5000)
    return
   }
  } else {
   consecutivePlaybackErrors=0
  }
  val previousIndex=index
  if(index+1>=activeItems.size) {
   playlistRound++
   val prefs=getSharedPreferences("player",0)
   val randomVideoMode=prefs.getInt("mode",0)==1 && prefs.getInt("videoPlaybackMode",1)==2
   val lastFile=activeItems.getOrNull(index)
   if(randomVideoMode && activeItems.size>1) {
    activeItems.shuffle()
    if(activeItems.firstOrNull()==lastFile) {
     val swap=activeItems[0]
     activeItems[0]=activeItems[1]
     activeItems[1]=swap
    }
   }
   index=0
   android.util.Log.i("UsbPlayer","Playlist round completed: round=$playlistRound, items=${activeItems.size}")
  } else {
   index++
  }
  android.util.Log.i("UsbPlayer","Advance playlist: ${previousIndex+1}/${activeItems.size} -> ${index+1}/${activeItems.size}")
  play()
 }
 override fun onDestroy() {
  // Invalidate pending playback callbacks before releasing the player.
  playbackGeneration++
  usbAttachDetectionPending=false
  handler.removeCallbacksAndMessages(null)
  cancelScheduledImageAdvance()

  // Stop/release VideoView once, from the Activity teardown path only.
  if(::video.isInitialized) {
   try {
    video.setOnCompletionListener(null)
    video.setOnErrorListener(null)
    video.setOnPreparedListener(null)
    video.stopPlayback()
   } catch(e:Exception) {
    android.util.Log.w("UsbPlayer","VideoView cleanup during exit",e)
   }
  }
  clearCurrentImage()
  copyCancellationRequested.set(true)
  copyGeneration++
  copying=false
  dismissCopyProgressDialog()
  imageWorker.shutdownNow()
  thumbnailWorker.shutdownNow()
  worker.shutdownNow()
  detectionWorker.shutdownNow()
  super.onDestroy()
 }
}
