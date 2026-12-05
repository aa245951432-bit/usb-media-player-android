package com.example.usbmediaplayer
import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class MainActivity: Activity() {
 private val picker=42
 private val worker=Executors.newSingleThreadExecutor()
 private val handler=Handler()
 private lateinit var image:ImageView
 private lateinit var video:VideoView
 private lateinit var info:TextView
 private lateinit var buttons:LinearLayout
 private val items=mutableListOf<File>()
 private var index=0
 private var pickerOpen=false
 private var receiverRegistered=false
 private val next=Runnable { advance() }
 private val mediaReceiver=object: BroadcastReceiver() {
  override fun onReceive(context:Context?, intent:Intent?) {
   when(intent?.action) {
    Intent.ACTION_MEDIA_MOUNTED -> {
     info.text="检测到U盘，正在准备读取…"
     handler.postDelayed({
      val saved=savedUri()
      if(saved==null) {
       info.text="检测到U盘，请选择U盘根目录授权（首次/新U盘需要）"
       chooseUsb()
      } else copyUsb(saved)
     },1200)
    }
    Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_UNMOUNTED ->
     info.text="U盘已拔出，已复制到机器的文件仍可播放"
   }
  }
 }

 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  window.decorView.systemUiVisibility= (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
  val frame=FrameLayout(this).apply { setBackgroundColor(0xff000000.toInt()) }
  image=ImageView(this).apply { scaleType=ImageView.ScaleType.FIT_CENTER; visibility=View.GONE }
  video=VideoView(this).apply { setOnCompletionListener { advance() }; setOnErrorListener { _,_,_-> advance(); true } }
  info=TextView(this).apply { text="U盘媒体播放器"; textSize=20f; setTextColor(-1); gravity=Gravity.CENTER; setBackgroundColor(0xaa000000.toInt()) }
  buttons=LinearLayout(this).apply { gravity=Gravity.CENTER; setBackgroundColor(0xaa000000.toInt()) }
  buttons.addView(Button(this).apply { text="选择/更换U盘"; setOnClickListener { chooseUsb() } })
  buttons.addView(Button(this).apply { text="重新复制"; setOnClickListener { savedUri()?.let { copyUsb(it) } ?: chooseUsb() } })
  frame.addView(video,FrameLayout.LayoutParams(-1,-1)); frame.addView(image,FrameLayout.LayoutParams(-1,-1))
  frame.addView(info,FrameLayout.LayoutParams(-1,-2,Gravity.TOP)); frame.addView(buttons,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
  setContentView(frame)
  if(android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
   requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 77)
  }
  savedUri()?.let { copyUsb(it) } ?: run { info.text="请插入U盘；检测到后请授权U盘根目录（首次使用）"; buttons.visibility=View.VISIBLE }
 }

 override fun onStart() {
  super.onStart()
  if(!receiverRegistered) {
   val f=IntentFilter().apply {
    addAction(Intent.ACTION_MEDIA_MOUNTED)
    addAction(Intent.ACTION_MEDIA_EJECT)
    addAction(Intent.ACTION_MEDIA_UNMOUNTED)
    addDataScheme("file")
   }
   try { registerReceiver(mediaReceiver,f); receiverRegistered=true } catch (_:Exception) {}
  }
 }

 override fun onStop() {
  if(receiverRegistered) { try { unregisterReceiver(mediaReceiver) } catch (_:Exception) {}; receiverRegistered=false }
  super.onStop()
 }

 private fun savedUri()=getSharedPreferences("usb",0).getString("tree",null)?.let { Uri.parse(it) }
 private fun chooseUsb() {
  if(pickerOpen) return
  pickerOpen=true
  val i=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
  try { startActivityForResult(i,picker) } catch(e:Exception) { pickerOpen=false; info.text="无法打开U盘授权窗口，请手动点选择/更换U盘" }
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
    copyUsb(u)
   } else info.text="尚未授权U盘。请点击“选择/更换U盘”并选择U盘根目录"
  }
 }
 private fun copyUsb(uri:Uri) {
  info.text="正在复制U盘全部文件…"; buttons.visibility=View.VISIBLE
  worker.execute {
   try {
    val root=DocumentFile.fromTreeUri(this,uri) ?: error("U盘不可访问，请重新选择U盘根目录")
    if(!root.canRead()) error("没有U盘读取权限，请重新授权")
    val dest=File(filesDir,"USB内容").apply { mkdirs() }
    val n=copyTree(root,dest)
    runOnUiThread { info.text="复制完成，本次复制 $n 个文件"; scanAndPlay() }
   } catch(e:Exception) { runOnUiThread {
    info.text="读取失败："+(e.message ?: "请重新授权U盘")
    buttons.visibility=View.VISIBLE
    getSharedPreferences("usb",0).edit().remove("tree").apply()
   } }
  }
 }
 private fun copyTree(src:DocumentFile,dst:File):Int {
  var n=0
  for(f in src.listFiles()) {
   val name=(f.name ?: "unnamed").replace("/","_").replace("\\","_")
   val out=File(dst,name)
   if(f.isDirectory) { out.mkdirs(); n+=copyTree(f,out) }
   else if(f.isFile && (!out.exists() || out.length()!=f.length() || (f.lastModified()>0 && out.lastModified()<f.lastModified()))) {
    try { contentResolver.openInputStream(f.uri)?.use { input-> FileOutputStream(out).use { input.copyTo(it) } }; if(out.exists()) { if(f.lastModified()>0) out.setLastModified(f.lastModified()); n++ } } catch (_:Exception) {}
   }
  }
  return n
 }
 private fun scanAndPlay() {
  items.clear(); val base=File(filesDir,"USB内容")
  base.walkTopDown().filter { it.isFile && it.extension.toLowerCase() in setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp") }.sortedBy { it.path.toLowerCase() }.forEach { items.add(it) }
  if(items.isEmpty()) { info.text="文件已复制，但没有找到可播放的图片或视频"; buttons.visibility=View.VISIBLE }
  else { info.text="找到 "+items.size+" 个媒体文件，开始循环播放"; buttons.visibility=View.GONE; index=0; play() }
 }
 private fun play() {
  if(items.isEmpty()) return
  handler.removeCallbacks(next)
  val f=items[index%items.size]; val ext=f.extension.toLowerCase()
  if(ext in setOf("jpg","jpeg","png","bmp","gif","webp")) {
   video.stopPlayback(); video.visibility=View.GONE; image.visibility=View.VISIBLE; image.setImageURI(Uri.fromFile(f)); handler.postDelayed(next,8000)
  } else {
   image.visibility=View.GONE; video.visibility=View.VISIBLE
   video.setVideoPath(f.absolutePath); video.setOnPreparedListener { it.isLooping=false; it.start() }
  }
 }
 private fun advance() { if(items.isNotEmpty()) { index=(index+1)%items.size; play() } }
 override fun onDestroy() { handler.removeCallbacks(next); worker.shutdown(); super.onDestroy() }
}
