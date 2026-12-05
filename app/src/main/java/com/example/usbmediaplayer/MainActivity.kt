package com.example.usbmediaplayer
import android.app.Activity
import android.content.Intent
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
 private val next=Runnable { advance() }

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
  savedUri()?.let { copyUsb(it) } ?: run { info.text="请插入U盘并授权目录"; buttons.visibility=View.VISIBLE }
 }
 private fun savedUri()=getSharedPreferences("usb",0).getString("tree",null)?.let { Uri.parse(it) }
 private fun chooseUsb() {
  val i=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
  startActivityForResult(i,picker)
 }
 @Deprecated("Compatibility with API 23")
 override fun onActivityResult(r:Int,c:Int,d:Intent?) {
  super.onActivityResult(r,c,d)
  if(r==picker && c==RESULT_OK) d?.data?.let { u->
   val f=d.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
   try { contentResolver.takePersistableUriPermission(u,f) } catch (_:Exception) {}
   getSharedPreferences("usb",0).edit().putString("tree",u.toString()).apply()
   copyUsb(u)
  }
 }
 private fun copyUsb(uri:Uri) {
  info.text="正在复制U盘全部文件…"; buttons.visibility=View.VISIBLE
  worker.execute {
   try {
    val root=DocumentFile.fromTreeUri(this,uri) ?: error("U盘不可访问，请重新授权")
    val dest=File(filesDir,"USB内容").apply { mkdirs() }
    val n=copyTree(root,dest)
    runOnUiThread { info.text="复制完成，本次复制 $n 个文件"; scanAndPlay() }
   } catch(e:Exception) { runOnUiThread { info.text="复制失败："+(e.message ?: "请重新授权U盘") } }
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
  base.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("mp4","m4v","3gp","webm","mkv","avi","mov","jpg","jpeg","png","bmp","gif","webp") }.sortedBy { it.path.lowercase() }.forEach { items.add(it) }
  if(items.isEmpty()) { info.text="文件已复制，但没有可播放的图片或视频"; buttons.visibility=View.VISIBLE }
  else { info.text="找到 "+items.size+" 个媒体文件"; buttons.visibility=View.GONE; index=0; play() }
 }
 private fun play() {
  if(items.isEmpty()) return
  handler.removeCallbacks(next)
  val f=items[index%items.size]; val ext=f.extension.lowercase()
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