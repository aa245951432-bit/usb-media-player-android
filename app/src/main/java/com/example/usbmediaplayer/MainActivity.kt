package com.example.usbmediaplayer

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private data class CopyStats(val videos:Int=0,val images:Int=0) { val total:Int get()=videos+images }

private class CropVideoView(context:Context):VideoView(context) {
 private var sourceWidth=0
 private var sourceHeight=0
 fun setSourceVideoSize(width:Int,height:Int) {
  sourceWidth=width
  sourceHeight=height
  requestLayout()
 }
 override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
  val boxW=MeasureSpec.getSize(widthMeasureSpec)
  val boxH=MeasureSpec.getSize(heightMeasureSpec)
  if(sourceWidth>0 && sourceHeight>0 && boxW>0 && boxH>0) {
   val scale=maxOf(boxW.toFloat()/sourceWidth,boxH.toFloat()/sourceHeight)
   setMeasuredDimension((sourceWidth*scale).toInt(),(sourceHeight*scale).toInt())
  } else {
   setMeasuredDimension(boxW,boxH)
  }
 }

}

class MainActivity: Activity() {
 private val picker=42
 private val worker=Executors.newSingleThreadExecutor()
 private val detectionWorker=Executors.newSingleThreadExecutor()
 private val detectionBusy=AtomicBoolean(false)
 private val handler=Handler()
 private lateinit var image:ImageView
 private lateinit var video:VideoView
 private lateinit var info:TextView
 private lateinit var count:TextView
 private var lastCopyStats=CopyStats()
 private lateinit var buttons:LinearLayout
 private lateinit var categoryButtons:LinearLayout
 private lateinit var statusDot:TextView
 private lateinit var headerPanel:LinearLayout
 private lateinit var statusPanel:LinearLayout
 private lateinit var stagePanel:FrameLayout
 private lateinit var hiddenMenuHotspot:View
 private lateinit var videoControls:LinearLayout
 private lateinit var videoControlProgress:SeekBar
 private lateinit var videoControlPlay:Button
 private val hideVideoControls=Runnable { if(::videoControls.isInitialized && video.visibility==View.VISIBLE) videoControls.visibility=View.GONE }
 private lateinit var usbRemovedOverlay:TextView
 private val hideUsbRemoved=Runnable { if(::usbRemovedOverlay.isInitialized) usbRemovedOverlay.visibility=View.GONE }
 private lateinit var idlePanel:LinearLayout
 private lateinit var currentMediaLabel:TextView
 private lateinit var mediaDetailLabel:TextView
 private lateinit var progressLabel:TextView
 private lateinit var playbackProgress:SeekBar
 private var draggingProgress=false
 private var imagePaused=false
 private lateinit var rootPanel:LinearLayout
 private val items=mutableListOf<File>()
 private val activeItems=mutableListOf<File>()
 private var index=0
 private var pickerOpen=false
 private var receiverRegistered=false
 private var copying=false
 private var lastUsbPath:String?=null
 private var pendingUsbRoot:File?=null
 private var pendingUsbUri:Uri?=null
 private var usbCountdownSeconds=10
 private val autoCopyCountdown=object:Runnable {
  override fun run() {
   val root=pendingUsbRoot
   val uri=pendingUsbUri
   if(root==null && uri==null) return
   if(root!=null && (!root.exists() || !root.isDirectory)) {
    pendingUsbRoot=null
    pendingUsbUri=null
    setStatus("U盘已移除，自动复制已取消",false)
    return
   }
   if(usbCountdownSeconds<=1) {
    pendingUsbRoot=null
    pendingUsbUri=null
    if(root!=null) copyUsbPath(root) else copyUsbNow(uri!!)
   } else {
    usbCountdownSeconds--
    setStatus("已检测到U盘，"+usbCountdownSeconds+"秒后自动覆盖复制…",true)
    handler.postDelayed(this,1000)
   }
  }
 }
 private val usbPoll=object:Runnable { override fun run() { if(pendingUsbRoot==null && pendingUsbUri==null && !copying) detectUsbByMountedPathAsync(); handler.postDelayed(this,30000) } }
 private val next=Runnable { advance() }
 private val blue=Color.rgb(16,43,76)
 private val blueLight=Color.rgb(25,79,132)
 private val orange=Color.rgb(54,151,226)
 private val mediaReceiver=object: BroadcastReceiver() {
  override fun onReceive(context:Context?, intent:Intent?) {
   try {
    when(intent?.action) {
     Intent.ACTION_MEDIA_MOUNTED -> {
      setStatus("检测到U盘，正在检查…", true)
      handler.postDelayed({
       try { detectUsbByMountedPathAsync() }
       catch(e:Exception) { android.util.Log.e("UsbPlayer","USB mount detection failed",e); setStatus("U盘检测失败，请点击重新扫描",false) }
      },1200)
     }
     Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_UNMOUNTED -> {
      handler.removeCallbacks(autoCopyCountdown)
      pendingUsbRoot=null
      pendingUsbUri=null
      lastUsbPath=null
      getSharedPreferences("usb",0).edit().remove("lastCopiedUsbPath").apply()
      showUsbRemovedMessage()
     }
    }
   } catch(e:Exception) {
    android.util.Log.e("UsbPlayer","USB broadcast handling failed",e)
    setStatus("U盘事件处理失败，请点击重新扫描",false)
   }
  }
 }

 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  window.decorView.systemUiVisibility=(View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
  lastUsbPath=getSharedPreferences("usb",0).getString("lastCopiedUsbPath",null)
  buildChineseUi()
  if(android.os.Build.VERSION.SDK_INT>=23) {
   val missing=mutableListOf<String>()
   if(checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.READ_EXTERNAL_STORAGE)
   if(checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
   if(missing.isNotEmpty()) requestPermissions(missing.toTypedArray(),77)
  }
  setStatus("正在检查U盘…",true)
 }

 private fun dp(v:Int)= (v*resources.displayMetrics.density+0.5f).toInt()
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
  val tile=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.argb(225,34,63,101),Color.argb(210,18,39,70))).apply {
     cornerRadius=dp(16).toFloat()
     setStroke(dp(1),Color.argb(105,165,205,245))
   }
   isClickable=true
   isFocusable=true
   setPadding(dp(10),dp(8),dp(10),dp(8))
  }
  tile.addView(TextView(this).apply {
   text=title
   textSize=18f
   setTextColor(Color.WHITE)
   gravity=Gravity.CENTER
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
  })
  tile.addView(TextView(this).apply {
   text=subtitle
   textSize=11f
   setTextColor(Color.rgb(177,205,235))
   gravity=Gravity.CENTER
  })
  tile.setOnClickListener { action() }
  return tile
 }
 private fun makeF135Button(title:String,iconName:String?,color:Int,action:()->Unit):LinearLayout {
  val tile=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
   background=rounded(color,12); isClickable=true; isFocusable=true
   setPadding(dp(6),dp(8),dp(6),dp(8))
  }
  val icon=ImageView(this).apply {
   scaleType=ImageView.ScaleType.FIT_CENTER
   if(iconName!=null) {
    try {
     val encoded=assets.open("f135_"+iconName+".b64").bufferedReader().use { it.readText().trim() }
     val data=Base64.decode(encoded,Base64.DEFAULT)
     setImageBitmap(BitmapFactory.decodeByteArray(data,0,data.size))
    } catch (_:Exception) {
     setImageDrawable(null)
    }
   } else {
    setImageDrawable(null)
   }
  }
  if(iconName==null || icon.drawable==null) {
   val fallback=if(iconName=="exit") "↪" else "⚙"
   tile.addView(TextView(this).apply { text=fallback; textSize=30f; gravity=Gravity.CENTER; setTextColor(Color.WHITE) },LinearLayout.LayoutParams(dp(42),dp(42)))
  } else {
   val iconSize=dp(64)
   tile.addView(icon,LinearLayout.LayoutParams(iconSize,iconSize))
  }
  tile.addView(TextView(this).apply { text=title; textSize=15f; setTextColor(Color.WHITE); gravity=Gravity.CENTER; setTypeface(Typeface.DEFAULT,Typeface.BOLD) })
  tile.setOnClickListener { action() }
  return tile
 }

 private fun buildChineseUi() {
  rootPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(7,16,32),Color.rgb(12,29,53),Color.rgb(20,43,72)))
   setPadding(dp(12),dp(10),dp(12),dp(10))
  }
  headerPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(15,43,78),Color.rgb(23,72,119),Color.rgb(35,94,143))).apply { cornerRadius=dp(18).toFloat(); setStroke(dp(1),Color.argb(180,255,255,255)) }; setPadding(dp(18),dp(10),dp(18),dp(10))
  }
  headerPanel.addView(label("U盘多媒体播放器",24f,Color.WHITE,true))
  headerPanel.addView(label("本地播放  ·  U盘自动更新",13f,Color.rgb(205,226,244)))
  headerPanel.addView(label("MEDIA CENTER     V1.1.0",10f,Color.rgb(130,183,224),true))
  rootPanel.addView(headerPanel,LinearLayout.LayoutParams(-1,dp(68)))

  statusPanel=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(Color.rgb(27,49,76),Color.rgb(20,39,64))).apply { cornerRadius=dp(14).toFloat(); setStroke(dp(1),Color.rgb(190,211,242)) }
   setPadding(dp(12),dp(7),dp(12),dp(7))
  }
  statusDot=label("●",17f,Color.rgb(34,143,220),true)
  statusPanel.addView(statusDot)
  info=label("请插入U盘",15f,Color.rgb(235,245,255),true)
  statusPanel.addView(info,LinearLayout.LayoutParams(0,-2,1f))
  count=label("视频 0 个  图片 0 张",13f,Color.rgb(180,207,235),true)
  statusPanel.addView(count)
  rootPanel.addView(statusPanel,LinearLayout.LayoutParams(-1,dp(54)))

  stagePanel=FrameLayout(this).apply {
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(12,28,49),Color.rgb(17,43,70))).apply { cornerRadius=dp(18).toFloat(); setStroke(dp(1),Color.rgb(194,211,243)) }
  }
  image=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP; visibility=View.GONE }
  video=CropVideoView(this).apply {
   setOnCompletionListener { advance() }
   setOnErrorListener { _,_,_-> setStatus("视频无法播放，正在切换下一个文件",false); advance(); true }
  }
  idlePanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   setPadding(dp(8),dp(8),dp(8),dp(8))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(19,65,112),Color.rgb(28,91,143),Color.rgb(48,91,143))).apply { cornerRadius=dp(18).toFloat(); setStroke(dp(1),Color.argb(210,255,255,255)) }
  }
  val dashboard=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; weightSum=10f }
  val previewPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(20,75,125),Color.rgb(25,105,158),Color.rgb(37,75,125))).apply { cornerRadius=dp(16).toFloat(); setStroke(dp(1),Color.argb(220,255,255,255)) }
   setPadding(dp(10),dp(10),dp(10),dp(10))
  }
  previewPanel.addView(TextView(this).apply { text="▶"; textSize=48f; gravity=Gravity.CENTER; setTextColor(Color.WHITE) },LinearLayout.LayoutParams(-1,0,1f))
  previewPanel.addView(label("多媒体展示播放系统",20f,Color.WHITE,true).apply { gravity=Gravity.CENTER })
  previewPanel.addView(label("插入U盘后自动更新媒体内容",12f,Color.rgb(220,238,255)).apply { gravity=Gravity.CENTER })
  dashboard.addView(previewPanel,LinearLayout.LayoutParams(-1,0,5.4f).apply { setMargins(0,0,0,dp(6)) })
  val detailPanel=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.argb(235,29,53,82),Color.argb(230,19,39,65))).apply { cornerRadius=dp(16).toFloat(); setStroke(dp(1),Color.rgb(196,211,240)) }
   setPadding(dp(10),dp(8),dp(10),dp(8))
  }
  val tabRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
  tabRow.addView(makeButton("当前播放",Color.rgb(18,145,220)) { showCurrentMediaInfo() },LinearLayout.LayoutParams(0,dp(42),1f).apply { marginEnd=dp(4) })
  tabRow.addView(makeButton("播放列表",Color.rgb(38,91,166)) { showMediaPlaylist() },LinearLayout.LayoutParams(0,dp(42),1f).apply { marginEnd=dp(4) })
  tabRow.addView(makeButton("图片缩略图",Color.rgb(38,91,166)) { showImageThumbnails() },LinearLayout.LayoutParams(0,dp(42),1f))
  detailPanel.addView(tabRow)
  currentMediaLabel=label("当前没有播放媒体",16f,Color.rgb(241,247,255),true)
  detailPanel.addView(currentMediaLabel,LinearLayout.LayoutParams(-1,dp(48)))
  mediaDetailLabel=label("视频和图片将显示在这里",13f,Color.rgb(181,205,231))
  detailPanel.addView(mediaDetailLabel,LinearLayout.LayoutParams(-1,0,1f))
  progressLabel=label("播放进度  00:00 / 00:00",12f,Color.rgb(195,220,245),true)
  detailPanel.addView(progressLabel)
  playbackProgress=SeekBar(this).apply {
   max=1000
   progressTintList=android.content.res.ColorStateList.valueOf(Color.rgb(37,205,255))
   thumbTintList=android.content.res.ColorStateList.valueOf(Color.WHITE)
   setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
    override fun onStartTrackingTouch(seekBar:SeekBar?) { draggingProgress=true }
    override fun onStopTrackingTouch(seekBar:SeekBar?) {
     draggingProgress=false
     try { if(video.visibility==View.VISIBLE && video.duration>0) video.seekTo((video.duration*playbackProgress.progress)/1000) } catch (_:Exception) {}
    }
    override fun onProgressChanged(seekBar:SeekBar?,value:Int,fromUser:Boolean) {}
   })
  }
  detailPanel.addView(playbackProgress,LinearLayout.LayoutParams(-1,dp(34)))
  val controlRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
  controlRow.addView(makeButton("上一项",Color.rgb(34,100,184)) { previous() },LinearLayout.LayoutParams(0,dp(42),1f).apply { marginEnd=dp(5) })
  controlRow.addView(makeButton("暂停/继续",Color.rgb(18,145,220)) { togglePlayback() },LinearLayout.LayoutParams(0,dp(42),1f).apply { marginEnd=dp(5) })
  controlRow.addView(makeButton("下一项",Color.rgb(34,100,184)) { advance() },LinearLayout.LayoutParams(0,dp(42),1f))
  detailPanel.addView(controlRow)
  dashboard.addView(detailPanel,LinearLayout.LayoutParams(-1,0,4.6f).apply { setMargins(0,dp(6),0,0) })
  idlePanel.addView(dashboard,LinearLayout.LayoutParams(-1,-1))
  stagePanel.addView(video,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER).apply { gravity=Gravity.CENTER })
  videoControls=LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL
   setPadding(dp(18),dp(10),dp(18),dp(10))
   background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Color.argb(0,8,18,35),Color.argb(225,8,18,35))).apply { cornerRadius=dp(14).toFloat() }
   visibility=View.GONE
   isClickable=true
  }
  videoControlProgress=SeekBar(this).apply {
   max=1000
   setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
    override fun onStartTrackingTouch(seekBar:SeekBar?) { draggingProgress=true }
    override fun onStopTrackingTouch(seekBar:SeekBar?) {
     draggingProgress=false
     try { if(video.duration>0) video.seekTo(video.duration*progress/1000) } catch (_:Exception) {}
     showVideoControls()
    }
    override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean) {}
   })
  }
  videoControls.addView(videoControlProgress,LinearLayout.LayoutParams(-1,dp(32)))
  val videoControlRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
  fun controlButton(label:String,action:()->Unit)=Button(this).apply {
   text=label; textSize=14f; setTextColor(Color.WHITE)
   setBackgroundColor(Color.TRANSPARENT); setOnClickListener { action(); showVideoControls() }
  }
  videoControlRow.addView(controlButton("上一项") { previous() },LinearLayout.LayoutParams(0,dp(48),1f))
  videoControlPlay=controlButton("暂停") { togglePlayback(); videoControlPlay.text=if(video.isPlaying) "暂停" else "播放" }
  videoControlRow.addView(videoControlPlay,LinearLayout.LayoutParams(0,dp(48),1f))
  videoControlRow.addView(controlButton("下一项") { advance() },LinearLayout.LayoutParams(0,dp(48),1f))
  videoControlRow.addView(controlButton("音量 −") { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).adjustVolume(AudioManager.ADJUST_LOWER,AudioManager.FLAG_SHOW_UI) },LinearLayout.LayoutParams(0,dp(48),1f))
  videoControlRow.addView(controlButton("音量 +") { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).adjustVolume(AudioManager.ADJUST_RAISE,AudioManager.FLAG_SHOW_UI) },LinearLayout.LayoutParams(0,dp(48),1f))
  videoControls.addView(videoControlRow,LinearLayout.LayoutParams(-1,dp(48)))
  video.setOnClickListener { showVideoControls() }
  videoControls.setOnClickListener { showVideoControls() }
  stagePanel.addView(videoControls,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
  stagePanel.addView(image,FrameLayout.LayoutParams(-1,-1))
  stagePanel.addView(idlePanel,FrameLayout.LayoutParams(-1,-1))
  usbRemovedOverlay=TextView(this).apply {
   text="U盘已拔出"
   textSize=26f
   setTextColor(Color.WHITE)
   gravity=Gravity.CENTER
   setTypeface(Typeface.DEFAULT,Typeface.BOLD)
   setPadding(dp(30),dp(16),dp(30),dp(16))
   background=rounded(Color.argb(210,20,35,50),14)
   visibility=View.GONE
   isClickable=false
  }
  stagePanel.addView(usbRemovedOverlay,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
  hiddenMenuHotspot=View(this).apply {
   alpha=0.01f
   isClickable=true
   isFocusable=false
   contentDescription="返回主菜单"
   setBackgroundColor(Color.TRANSPARENT)
   visibility=View.GONE
   setOnClickListener { returnToMainMenu() }
  }
  stagePanel.addView(hiddenMenuHotspot,FrameLayout.LayoutParams(dp(110),dp(90),Gravity.BOTTOM or Gravity.RIGHT).apply {
   rightMargin=dp(12)
   bottomMargin=dp(10)
  })
  rootPanel.addView(stagePanel,LinearLayout.LayoutParams(-1,0,1f))

  buttons=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER
   setPadding(0,dp(10),0,dp(8))
  }
  buttons.addView(makeModernTile("重新扫描U盘","检测并更新媒体",orange) {
   val mounted=findMountedUsbRoot()
   if(mounted!=null) scheduleUsbCopy(mounted) else savedUri()?.let { scheduleUsbCopy(it) } ?: setStatus("请重新插入U盘",false)
  },LinearLayout.LayoutParams(dp(170),dp(76)).apply { marginEnd=dp(12) })
  buttons.addView(makeModernTile("退出程序","关闭播放器",Color.rgb(170,55,55)) {
   AlertDialog.Builder(this)
    .setTitle("退出播放器")
    .setMessage("确定要退出U盘多媒体播放器吗？")
    .setNegativeButton("取消",null)
    .setPositiveButton("退出") { _,_ ->
     handler.removeCallbacks(usbPoll)
     handler.removeCallbacks(next)
     try { video.stopPlayback() } catch (_:Exception) {}
     finishAffinity()
    }
    .show()
  },LinearLayout.LayoutParams(dp(170),dp(76)))
  categoryButtons=LinearLayout(this).apply {
   orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER
   setPadding(dp(4),dp(12),dp(4),dp(12))
  }
  categoryButtons.addView(makeModernTile("视频播放","播放本地视频",blueLight) { startCategory("video") },LinearLayout.LayoutParams(0,dp(112),1f).apply { marginEnd=dp(4) })
  categoryButtons.addView(makeModernTile("图片浏览","浏览媒体图片",blueLight) { startCategory("image") },LinearLayout.LayoutParams(0,dp(112),1f).apply { marginStart=dp(4); marginEnd=dp(4) })
  categoryButtons.addView(makeModernTile("播放设置","播放器选项",orange) { showPlaybackSettings() },LinearLayout.LayoutParams(0,dp(112),1f).apply { marginStart=dp(4) })
  rootPanel.addView(categoryButtons,LinearLayout.LayoutParams(-1,dp(132)))
  rootPanel.addView(buttons,LinearLayout.LayoutParams(-1,dp(82)))
  setContentView(rootPanel)
  handler.removeCallbacks(progressUpdater)
  handler.post(progressUpdater)
 }

 private fun showCurrentMediaInfo() {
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
  val names=items.mapIndexed { i,f -> (i+1).toString()+". "+f.name }.toTypedArray()
  AlertDialog.Builder(this).setTitle("播放列表（"+items.size+"）").setItems(names) { _,which ->
   val selected=items[which]
   activeItems.clear()
   activeItems.addAll(items)
   index=items.indexOf(selected).coerceAtLeast(0)
   play()
  }.setNegativeButton("关闭",null).show()
 }
 private fun showImageThumbnails() {
  val pics=items.filter { it.extension.toLowerCase() in setOf("jpg","jpeg","png","bmp","gif","webp") }
  if(pics.isEmpty()) { setStatus("当前没有图片可预览",false); return }
  val scroll=ScrollView(this)
  val grid=GridLayout(this).apply { columnCount=3; setPadding(dp(8),dp(8),dp(8),dp(8)) }
  for((i,file) in pics.withIndex()) {
   val cell=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(5),dp(5),dp(5),dp(5)); background=rounded(Color.rgb(232,242,255),8) }
   val thumb=ImageView(this).apply {
    scaleType=ImageView.ScaleType.CENTER_CROP
    try { setImageBitmap(BitmapFactory.decodeFile(file.absolutePath)) } catch (_:Exception) {}
   }
   cell.addView(thumb,LinearLayout.LayoutParams(dp(112),dp(76)))
   cell.addView(TextView(this).apply { text=file.name; textSize=10f; setTextColor(Color.rgb(20,45,80)); maxLines=2; gravity=Gravity.CENTER })
   cell.setOnClickListener {
    activeItems.clear(); activeItems.addAll(pics); index=i
    play()
   }
   grid.addView(cell,GridLayout.LayoutParams().apply { width=dp(122); height=dp(112); setMargins(dp(3),dp(3),dp(3),dp(3)) })
  }
  scroll.addView(grid)
  AlertDialog.Builder(this).setTitle("图片缩略图（"+pics.size+"）").setView(scroll).setNegativeButton("关闭",null).show()
 }
 private fun previous() {
  if(activeItems.isNotEmpty()) { index=(index-1+activeItems.size)%activeItems.size; play() }
 }
 private fun togglePlayback() {
  try {
   if(video.visibility==View.VISIBLE) {
    if(video.isPlaying) video.pause() else video.start()
    if(::videoControlPlay.isInitialized) videoControlPlay.text=if(video.isPlaying) "暂停" else "播放"
   } else if(image.visibility==View.VISIBLE) {
    if(imagePaused) { imagePaused=false; handler.postDelayed(next,8000) } else { handler.removeCallbacks(next); imagePaused=true }
   } else if(items.isNotEmpty()) {
    activeItems.clear(); activeItems.addAll(items); index=0; play()
   } else setStatus("请先插入U盘",false)
  } catch(e:Exception) { setStatus("播放控制暂不可用",false) }
 }
 private val progressUpdater=object:Runnable {
  override fun run() {
   if(::video.isInitialized && video.visibility==View.VISIBLE) {
    try {
     val duration=video.duration
     val position=video.currentPosition
     if(duration>0) {
      if(!draggingProgress) { playbackProgress.progress=(position*1000/duration).coerceIn(0,1000); if(::videoControlProgress.isInitialized) videoControlProgress.progress=playbackProgress.progress }
      progressLabel.text="播放进度  "+formatTime(position)+" / "+formatTime(duration)
     }
    } catch (_:Exception) {}
   }
   handler.postDelayed(this,1000)
  }
 }
 private fun formatTime(ms:Int):String {
  val seconds=(ms.coerceAtLeast(0)/1000)
  return String.format("%02d:%02d",seconds/60,seconds%60)
 }

 private fun showUsbRemovedMessage() {
  runOnUiThread {
   handler.removeCallbacks(hideUsbRemoved)
   if(::usbRemovedOverlay.isInitialized) {
    usbRemovedOverlay.text="U盘已拔出"
    usbRemovedOverlay.visibility=View.VISIBLE
    handler.postDelayed(hideUsbRemoved,2000)
   }
  }
 }

 private fun setStatus(message:String,active:Boolean) {
  runOnUiThread {
   info.text=message
   statusDot.setTextColor(if(active) orange else Color.rgb(91,190,130))
  }
 }
 override fun onStart() {
  super.onStart()
  handler.removeCallbacks(usbPoll)
  handler.post(usbPoll)
  if(!receiverRegistered) {
   val f=IntentFilter().apply {
    addAction(Intent.ACTION_MEDIA_MOUNTED); addAction(Intent.ACTION_MEDIA_EJECT)
    addAction(Intent.ACTION_MEDIA_UNMOUNTED); addDataScheme("file")
   }
   try { registerReceiver(mediaReceiver,f); receiverRegistered=true } catch (_:Exception) {}
  }
 }
 override fun onStop() {
  handler.removeCallbacks(usbPoll)
  if(receiverRegistered) { try { unregisterReceiver(mediaReceiver) } catch (_:Exception) {}; receiverRegistered=false }
  super.onStop()
 }
 private fun detectUsbByMountedPathAsync() {
  if(copying || !detectionBusy.compareAndSet(false,true)) return
  try {
   detectionWorker.execute {
    try {
     val root=findMountedUsbRoot()
     val path=if(root==null) null else try { root.canonicalPath } catch (_:Exception) { root.absolutePath }
     runOnUiThread {
      detectionBusy.set(false)
      if(isFinishing || isDestroyed || copying) return@runOnUiThread
      if(root==null || path==null) {
       handler.removeCallbacks(autoCopyCountdown)
       pendingUsbRoot=null
       pendingUsbUri=null
       if(lastUsbPath!=null) {
        lastUsbPath=null
        getSharedPreferences("usb",0).edit().remove("lastCopiedUsbPath").apply()
        showUsbRemovedMessage()
       }
       return@runOnUiThread
      }
      if(path!=lastUsbPath) {
       lastUsbPath=path
       scheduleUsbCopy(root)
      }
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
  val extra=listOf("/mnt/usb_storage","/mnt/udisk","/mnt/usb","/mnt/media_rw")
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

  for(root in candidates.values) {
   try {
    val path=root.canonicalPath
    if(path=="/storage/emulated" || path=="/storage/self" || path=="/mnt/media_rw") continue
    if(!root.exists() || !root.isDirectory || !root.canRead()) continue
    val mountedBySystem=try { Environment.getExternalStorageState(root)==Environment.MEDIA_MOUNTED } catch (_:Exception) { false }
    val legacyMount=path.startsWith("/mnt/media_rw/") || path.startsWith("/mnt/usb") || path.startsWith("/mnt/udisk")
    val removable=try { android.os.Build.VERSION.SDK_INT<21 || Environment.isExternalStorageRemovable(root) } catch (_:Exception) { false }
    if(!legacyMount && (!mountedBySystem || !removable)) continue
    return root
   } catch (_:Exception) {}
  }
  return null
 }

 private fun scheduleUsbCopy(root:File) {
  handler.removeCallbacks(autoCopyCountdown)
  pendingUsbUri=null
  pendingUsbRoot=root
  // Mark the mounted path immediately so the 5-second USB poll does not restart
  // the 10-second countdown while the same drive remains connected.
  lastUsbPath=try { root.canonicalPath } catch (_:Exception) { root.absolutePath }
  usbCountdownSeconds=10
  setStatus("已检测到U盘，10秒后自动覆盖复制…",true)
  handler.postDelayed(autoCopyCountdown,1000)
 }

 private fun scheduleUsbCopy(uri:Uri) {
  handler.removeCallbacks(autoCopyCountdown)
  pendingUsbRoot=null
  pendingUsbUri=uri
  usbCountdownSeconds=10
  setStatus("已检测到U盘，10秒后自动覆盖复制…",true)
  handler.postDelayed(autoCopyCountdown,1000)
 }

 private fun copyUsbPath(root:File) {
  if(copying) return
  copying=true
  setStatus("检测到U盘："+root.name+"，正在检查视频和图片…",true)
  buttons.visibility=View.VISIBLE
  worker.execute {
   try {
    val dest=File(filesDir,"USB内容")
    val stats=replaceWithFreshCopy(dest) { staging -> copyFileTree(root,staging,root.canonicalFile) }
    runOnUiThread {
     copying=false
     getSharedPreferences("usb",0).edit().putString("lastCopiedUsbPath",root.canonicalPath).apply()
     lastUsbPath=root.canonicalPath
     lastCopyStats=stats
     count.text="视频 "+stats.videos+" 个  图片 "+stats.images+" 张"
     setStatus("U盘复制完成，正在整理媒体文件",false)
     scanAndPlay()
    }
   } catch(e:Exception) {
    runOnUiThread {
     copying=false
     setStatus("U盘读取失败："+(e.message ?: "请检查存储权限"),false)
     buttons.visibility=View.VISIBLE
    }
   }
  }
 }

 private fun replaceWithFreshCopy(dest:File, copier:(File)->CopyStats):CopyStats {
  val staging=File(filesDir,"USB内容_新副本")
  val backup=File(filesDir,"USB内容_旧副本")
  deleteRecursively(staging)
  deleteRecursively(backup)
  if(!staging.mkdirs() && !staging.isDirectory) error("无法创建临时复制目录")
  try {
   val copied=copier(staging)
   if(dest.exists() && !dest.renameTo(backup)) error("无法备份设备旧资料")
   if(!staging.renameTo(dest)) {
    if(backup.exists()) backup.renameTo(dest)
    error("无法切换到本次U盘资料")
   }
   deleteRecursively(backup)
   return copied
  } catch(e:Exception) {
   deleteRecursively(staging)
   if(!dest.exists() && backup.exists()) backup.renameTo(dest)
   throw e
  }
 }
 private fun deleteRecursively(file:File) {
  if(file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
  if(file.exists() && !file.delete()) error("无法清理旧文件："+file.name)
 }
 private fun copyFileTree(source:File,target:File,usbRoot:File):CopyStats {
  if(!source.isDirectory) error("U盘根目录不可读取")
  if(!target.exists() && !target.mkdirs()) error("无法创建媒体目录")
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  val videoExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov")
  val children=source.listFiles() ?: error("无法列出U盘根目录，请检查访问权限")
  var videos=0
  var images=0
  for(file in children) {
   val ext=file.extension.toLowerCase()
   if(!file.isFile || ext !in mediaExt) continue
   val canonical=try { file.canonicalFile } catch (_:Exception) { continue }
   if(canonical.parentFile?.canonicalFile != usbRoot.canonicalFile) continue
   val out=File(target,file.name)
   file.inputStream().buffered().use { input -> FileOutputStream(out).buffered().use { output -> input.copyTo(output) } }
   if(file.lastModified()>0) out.setLastModified(file.lastModified())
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
  if(copying) return
  copying=true
  setStatus("正在检查U盘根目录的视频和图片…",true)
  buttons.visibility=View.VISIBLE
  worker.execute {
   try {
    val root=DocumentFile.fromTreeUri(this,uri) ?: error("U盘不可访问，请重新授权")
    if(!root.canRead()) error("没有U盘读取权限，请重新授权")
    val dest=File(filesDir,"USB内容")
    val stats=replaceWithFreshCopy(dest) { staging -> copyTree(root,staging) }
    runOnUiThread {
     copying=false
     lastCopyStats=stats
     count.text="视频 "+stats.videos+" 个  图片 "+stats.images+" 张"
     setStatus("复制完成：视频 "+stats.videos+" 个，图片 "+stats.images+" 张",false)
     scanAndPlay()
    }
   } catch(e:Exception) { runOnUiThread {
    copying=false
    setStatus("读取失败："+(e.message ?: "请重新授权U盘"),false)
    buttons.visibility=View.VISIBLE
    getSharedPreferences("usb",0).edit().remove("tree").apply()
   } }
  }
 }
 private fun copyTree(src:DocumentFile,dst:File):CopyStats {
  var videos=0
  var images=0
  val mediaExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp")
  val videoExt=setOf("mp4","m4v","3gp","webm","mkv","avi","mov")
  for(f in src.listFiles()) {
   if(f.isDirectory || !f.isFile) continue
   val name=(f.name ?: "未命名文件").replace("/","_").replace("\\","_")
   val ext=name.substringAfterLast('.', "").toLowerCase()
   if(ext !in mediaExt) continue
   val out=File(dst,name)
   val input=contentResolver.openInputStream(f.uri) ?: error("无法读取媒体文件："+name)
   input.use { stream -> FileOutputStream(out).use { stream.copyTo(it) } }
   if(f.lastModified()>0) out.setLastModified(f.lastModified())
   if(ext in videoExt) videos++ else images++
  }
  return CopyStats(videos,images)
 }

 private fun showVideoControls() {
  if(!::videoControls.isInitialized || video.visibility!=View.VISIBLE) return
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
   stagePanel.background=null
   val lp=stagePanel.layoutParams as LinearLayout.LayoutParams
   lp.height=0
   lp.weight=1f
   stagePanel.layoutParams=lp
  } else {
   hiddenMenuHotspot.visibility=View.GONE
   handler.removeCallbacks(hideVideoControls)
   videoControls.visibility=View.GONE
   idlePanel.visibility=View.VISIBLE
   headerPanel.visibility=View.VISIBLE
   statusPanel.visibility=View.VISIBLE
   buttons.visibility=View.VISIBLE
   categoryButtons.visibility=View.VISIBLE
   rootPanel.setPadding(dp(12),dp(10),dp(12),dp(10))
   stagePanel.background=rounded(Color.rgb(0,0,0),12)
  }
 }

 private fun returnToMainMenu() {
  handler.removeCallbacks(next)
  try { video.stopPlayback() } catch (_:Exception) {}
  video.visibility=View.GONE
  image.visibility=View.GONE
  image.setImageDrawable(null)
  setPlaybackMode(false)
  setStatus("已返回主菜单",false)
 }

 private fun scanAndPlay() {
  items.clear(); activeItems.clear(); val base=File(filesDir,"USB内容")
  base.listFiles()?.filter { it.isFile && it.extension.toLowerCase() in setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp") }
   ?.sortedBy { it.path.toLowerCase() }?.forEach { items.add(it) }
  val videoCount=items.count { it.extension.toLowerCase() in setOf("mp4","m4v","3gp","webm","mkv","avi","mov") }
  val imageCount=items.size-videoCount
  count.text="视频 "+videoCount+" 个  图片 "+imageCount+" 张"
  if(items.isEmpty()) {
   showCurrentMediaInfo()
   setPlaybackMode(false)
   setStatus("文件已复制，但没有找到可播放的图片或视频",false)
   buttons.visibility=View.VISIBLE
  } else {
   setPlaybackMode(true)
   setStatus("复制完成，开始自动播放",false)
   activeItems.addAll(items)
   index=0; play()
  }
 }
 private fun showPlaybackSettings() {
  val modes=arrayOf("视频和图片混合循环播放","仅播放视频","仅播放图片")
  val current=getSharedPreferences("player",0).getInt("mode",0)
  AlertDialog.Builder(this)
   .setTitle("播放设置")
   .setSingleChoiceItems(modes,current) { dialog,which ->
    getSharedPreferences("player",0).edit().putInt("mode",which).apply()
    dialog.dismiss()
    startCategory(when(which) { 1 -> "video"; 2 -> "image"; else -> "all" })
   }
   .setNegativeButton("取消",null)
   .show()
 }

 private fun startCategory(category:String) {
  activeItems.clear()
  when(category) {
   "video" -> activeItems.addAll(items.filter { it.extension.toLowerCase() in setOf("mp4","m4v","3gp","webm","mkv","avi","mov") })
   "image" -> activeItems.addAll(items.filter { it.extension.toLowerCase() in setOf("jpg","jpeg","png","bmp","gif","webp") })
   else -> activeItems.addAll(items)
  }
  if(activeItems.isEmpty()) {
   setPlaybackMode(false)
   setStatus(if(category=="video") "没有找到视频文件" else if(category=="image") "没有找到图片文件" else "没有可播放文件",false)
   return
  }
  index=0
  setStatus(if(category=="video") "视频播放" else if(category=="image") "图片浏览" else "混合循环播放",false)
  play()
 }

 private fun play() {
  if(activeItems.isEmpty()) return
  showCurrentMediaInfo()
  setPlaybackMode(true)
  handler.removeCallbacks(next)
  val f=activeItems[index%activeItems.size]; val ext=f.extension.toLowerCase()
  if(ext in setOf("jpg","jpeg","png","bmp","gif","webp")) {
   video.stopPlayback(); video.visibility=View.GONE; image.visibility=View.VISIBLE
   image.setImageURI(Uri.fromFile(f)); handler.postDelayed(next,8000)
  } else {
   image.visibility=View.GONE; video.visibility=View.VISIBLE
   video.setVideoPath(f.absolutePath); video.setOnPreparedListener { mp -> mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING); mp.isLooping=false; (video as? CropVideoView)?.setSourceVideoSize(mp.videoWidth,mp.videoHeight); mp.start() }
  }
 }
 private fun advance() { if(activeItems.isNotEmpty()) { index=(index+1)%activeItems.size; play() } }
 override fun onDestroy() {
  handler.removeCallbacks(next)
  handler.removeCallbacks(usbPoll)
  handler.removeCallbacks(autoCopyCountdown)
  pendingUsbRoot=null
  pendingUsbUri=null
  handler.removeCallbacks(progressUpdater)
  handler.removeCallbacks(hideVideoControls)
  worker.shutdown()
  detectionWorker.shutdown()
  super.onDestroy()
 }
}
