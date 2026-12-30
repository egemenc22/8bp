package com.example.poolaimassist

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    private var exportName:String?=null
    private lateinit var clipStatus:TextView
    private lateinit var exportButton:Button
    private fun refreshClips(){
        val files=noBackupFilesDir.listFiles()?.filter{it.name.startsWith("ready-LineExtender-") && it.extension=="mp4"}.orEmpty()
        clipStatus.text=getSharedPreferences("clips",MODE_PRIVATE).getString("result","")
        exportButton.visibility=if(files.isEmpty())android.view.View.GONE else android.view.View.VISIBLE
        exportButton.text="Video kurtar ("+files.size+")"
    }

    private val exporter=registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")){ uri->
        val name=exportName
        if(uri!=null && name!=null){
            val src=java.io.File(noBackupFilesDir,name)
            exportButton.isEnabled=false
            Thread{
                val result=runCatching {
                    check(src.length()>0)
                    checkNotNull(contentResolver.openOutputStream(uri)).use{ out->
                        src.inputStream().use{ check(it.copyTo(out)==src.length()) }
                    }
                    src.delete()
                    "Video kaydedildi"
                }.getOrElse{"Kopya saklandı • "+it.javaClass.simpleName}
                getSharedPreferences("clips",MODE_PRIVATE).edit().putString("result",result).apply()
                runOnUiThread { exportButton.isEnabled=true;refreshClips() }
            }.start()
        }
    }

    override fun onSaveInstanceState(outState:Bundle){
        outState.putString("exportName",exportName)
        super.onSaveInstanceState(outState)
    }
    override fun onResume(){
        super.onResume()
        refreshClips()
    }

    private lateinit var statusText: TextView

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val intent = Intent(this, OverlayService::class.java).apply {
                putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            statusText.text = "Çizgi açık. Oyuna geçebilirsin."
        } else {
            statusText.text = "Ekran paylaşımı izni verilmedi."
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* no-op either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 20)
        }

        statusText = TextView(this).apply {
            textSize = 16f
            text = "Üstte gösterme iznini ver, Başlat’a bas ve tüm ekranı paylaş. Start/Stop kutusunu sürükleyebilirsin. REC tüm ekranı çizgilerle birlikte sessiz kaydeder. Kırmızı sayaca basınca video kaydedilir, çizgiler açık kalır. Tamamen kapatmak için bildirimi veya bu ekranı kullan."
        }
        root.addView(statusText)

        val overlayPermBtn = Button(this).apply {
            text = "Üstte gösterme izni"
            setOnClickListener { requestOverlayPermission() }
        }
        root.addView(overlayPermBtn)

        val startBtn = Button(this).apply {
            text = "Başlat"
            setOnClickListener { startFlow() }
        }
        root.addView(startBtn)

        val stopBtn = Button(this).apply {
            text = "Durdur"
            setOnClickListener { stopService(Intent(this@MainActivity, OverlayService::class.java)); statusText.text="Durduruldu." }
        }
        root.addView(stopBtn)

        exportName=savedInstanceState?.getString("exportName")
        clipStatus=TextView(this).apply { setPadding(0,16,0,12) }
        root.addView(clipStatus)
        exportButton=Button(this).apply {
            setOnClickListener {
                val clip=noBackupFilesDir.listFiles()?.filter { it.name.startsWith("ready-LineExtender-") && it.extension=="mp4" }
                    ?.maxByOrNull{it.lastModified()} ?: return@setOnClickListener
                exportName=clip.name
                exporter.launch(clip.name.removePrefix("ready-"))
            }
        }
        root.addView(exportButton)
        setContentView(android.widget.ScrollView(this).apply{addView(root)})

        if(savedInstanceState==null && intent.getBooleanExtra("resumeGuide",false)){
            intent.removeExtra("resumeGuide")
            startFlow()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            statusText.text = "Üstte gösterme izni açık."
        }
    }

    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            statusText.text = "Önce üstte gösterme iznini ver."
            return
        }
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }
}


