package com.example.poolaimassist

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*

/** Owns one encoder, never a projection or virtual display. One outstanding
 * bitmap bounds memory and prevents a slow codec backing up vision. */
internal class ClipWriter(private val context:Context,
    private val done:(ClipWriter,String)->Unit){
    private val worker=Executors.newSingleThreadExecutor()
    private var closed=false
    @Volatile private var busy=false
    private var frame:Bitmap?=null
    private var startUs=0L
    @Volatile private var lastUs=-1L
    private var codec:MediaCodec?=null
    private var mux:MediaMuxer?=null
    private var track=-1
    private var written=0
    private var rgb=IntArray(0)
    private val info=MediaCodec.BufferInfo()
    private var surface:EncoderSurface?=null
    @Volatile private var stage="Görüntü alma"
    @Volatile var lastWritten=0L
        private set
    @Volatile var recordingSince=0L
        private set
    private val file=File(context.noBackupFilesDir,"LineExtender-"+System.currentTimeMillis()+".mp4")

    @Synchronized fun offer(src:Bitmap,overlay:((Canvas)->Unit)?){
        if(closed || busy)return
        busy=true
        try {
            val now=SystemClock.elapsedRealtimeNanos()/1000
            if(startUs==0L)startUs=now
            val pic=frame?:run {
                val scale=min(1.0,1280.0/max(src.width,src.height))
                fun size(n:Int)=max(16,(n*scale/16).roundToInt()*16)
                Bitmap.createBitmap(size(src.width),size(src.height),Bitmap.Config.ARGB_8888).also{frame=it}
            }
            val canvas=Canvas(pic)
            canvas.drawBitmap(src,null,Rect(0,0,pic.width,pic.height),Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.scale(pic.width.toFloat()/src.width,pic.height.toFloat()/src.height)
            overlay?.invoke(canvas)
            worker.execute {
                try { encode(pic,now-startUs) }
                catch(e:Exception){ fail(e) }
                finally { busy=false }
            }
        }catch(e:Exception){fail(e)}
    }

    private fun release(){
        runCatching {surface?.close()};surface=null
        runCatching {codec?.stop()};runCatching {codec?.release()};codec=null
        runCatching {mux?.release()};mux=null
    }

    private fun encode(pic:Bitmap,pts:Long){
        if(codec==null){
            stage="H.264 başlatma"
            val types=listOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val encoders=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter{it.isEncoder &&
                it.supportedTypes.any{mime->mime.equals("video/avc",true)}}
            var last:Exception?=null
            for(type in types)for(device in encoders){
                try{
                    val caps=device.getCapabilitiesForType("video/avc")
                    if(type !in caps.colorFormats || !caps.videoCapabilities.isSizeSupported(pic.width,pic.height))continue
                    val c=MediaCodec.createByCodecName(device.name)
                    codec=c
                    val fmt=MediaFormat.createVideoFormat("video/avc",pic.width,pic.height).apply{
                        setInteger(MediaFormat.KEY_COLOR_FORMAT,type)
                        setInteger(MediaFormat.KEY_BIT_RATE,caps.videoCapabilities.bitrateRange.clamp(4000000))
                        setInteger(MediaFormat.KEY_FRAME_RATE,20)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                    }
                    c.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
                    if(type==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface){
                        surface=EncoderSurface(c.createInputSurface())
                        surface!!.start()
                    }else rgb=IntArray(pic.width*pic.height)
                    c.start()
                    mux=MediaMuxer(file.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    submit(c,pic,pts)
                    check(lastUs>=0){"İlk kare alınamadı"}
                    return
                }catch(e:Exception){
                    android.util.Log.w("LineExtender","Encoder "+device.name+" failed",e)
                    last=e;release();lastUs=-1L;track=-1;written=0
                }
            }
            throw last?:IllegalStateException("Uyumlu H.264 kodlayıcı yok")
        }
        submit(checkNotNull(codec),pic,pts)
    }

    private fun submit(c:MediaCodec,pic:Bitmap,pts:Long){
        val w=pic.width;val h=pic.height
        stage="Kare kodlama"
        drain(c,false)
        surface?.let{
            val timestamp=max(pts,lastUs+1)
            it.draw(pic,timestamp)
            lastUs=timestamp
            drain(c,false)
            return
        }
        val id=c.dequeueInputBuffer(50000)
        if(id<0)return
        val img=checkNotNull(c.getInputImage(id))
        val planes=img.planes
        val y=planes[0];val u=planes[1];val v=planes[2]
        val yb=y.buffer;val ub=u.buffer;val vb=v.buffer
        val ys=y.rowStride;val us=u.rowStride;val vs=v.rowStride
        val yp=y.pixelStride;val up=u.pixelStride;val vp=v.pixelStride
        pic.getPixels(rgb,0,w,0,0,w,h)
        for(j in 0 until h){
            for(i in 0 until w){
                val color=rgb[j*w+i]
                val r=color shr 16 and 255;val g=color shr 8 and 255;val b=color and 255
                yb.put(j*ys+i*yp,(((66*r+129*g+25*b+128) shr 8)+16).toByte())
                if(((i or j) and 1) == 0){
                    ub.put((j/2)*us+(i/2)*up,(((-38*r-74*g+112*b+128) shr 8)+128).toByte())
                    vb.put((j/2)*vs+(i/2)*vp,(((112*r-94*g-18*b+128) shr 8)+128).toByte())
                }
            }
        }
        lastUs=max(pts,lastUs+1)
        c.queueInputBuffer(id,0,w*h*3/2,lastUs,0)
        drain(c,false)
    }

    private fun drain(c:MediaCodec,end:Boolean){
        val deadline=SystemClock.elapsedRealtime()+3000
        while(true){
            val id=c.dequeueOutputBuffer(info,if(end)20000L else 0L)
            if(end)check(SystemClock.elapsedRealtime()<deadline){"Kodlayıcı zaman aşımı"}
            if(id==MediaCodec.INFO_TRY_AGAIN_LATER){
                if(!end)return
                check(SystemClock.elapsedRealtime()<deadline)
            }else if(id==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                track=mux!!.addTrack(c.outputFormat)
                mux!!.start()
            }else if(id>=0){
                try{
                    if(info.size>0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                        mux!!.writeSampleData(track,checkNotNull(c.getOutputBuffer(id)),info)
                        written++
                        lastWritten=SystemClock.elapsedRealtime()
                        if(recordingSince==0L)recordingSince=lastWritten
                    }
                }finally{c.releaseOutputBuffer(id,false)}
                if((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return
            }
        }
    }

    private fun save(file:File):String{
        val movies=Environment.DIRECTORY_MOVIES
        if(Build.VERSION.SDK_INT<29){
            return "Kaydı uygulamadaki Video kurtar ile dışa aktar"
        }
        val resolver=context.contentResolver
        val data=ContentValues().apply{
            put(MediaStore.Video.Media.DISPLAY_NAME,file.name.removePrefix("ready-"))
            put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH,"$movies/LineExtender")
            put(MediaStore.Video.Media.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,data))
        try{
            checkNotNull(resolver.openOutputStream(uri)).use { out->file.inputStream().use { check(it.copyTo(out)==file.length()) } }
            data.clear();data.put(MediaStore.Video.Media.IS_PENDING,0)
            check(resolver.update(uri,data,null,null)>0)
        }catch(e:Exception){resolver.delete(uri,null,null);throw e}
        file.delete()
        return "Galeriye kaydedildi • Movies/LineExtender"
    }

    @Volatile private var failure:Exception?=null
    fun timeout(){
        stage="Kayıt beklemesi"
        fail(IllegalStateException(if(lastUs<0)"Ekran görüntüsü gelmedi" else "Kodlayıcı çıktı vermedi"))
    }
    private fun fail(e:Exception){failure=e;finish()}
    @Synchronized fun finish(){
        if(closed)return
        closed=true
        worker.execute {
            var reason:Exception?=failure
            try{
                if(reason==null){
                    stage="MP4 tamamlama"
                    val c=checkNotNull(codec){"Görüntü gelmedi"}
                    drain(c,false)
                    if(surface!=null)c.signalEndOfInputStream()
                    else{
                        val id=c.dequeueInputBuffer(500000)
                        check(id>=0)
                        c.queueInputBuffer(id,0,0,lastUs+50000,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                    drain(c,true)
                }
            }catch(e:Exception){reason=e}
            try{
                if(track>=0 && written>0)mux?.stop()
            }catch(e:Exception){if(reason==null)reason=e}
            finally{release();frame?.recycle()}
            val message=try{
                check(file.length()>0 && written>0) { "Video karesi yok" }
                val reader=MediaExtractor()
                try{
                    reader.setDataSource(file.absolutePath)
                    check(reader.trackCount>0)
                    reader.selectTrack(0)
                    check(reader.sampleTime>=0)
                }finally{reader.release()}
                val ready=File(file.parentFile,"ready-"+file.name)
                check(file.renameTo(ready))
                stage="Galeriye aktarma"
                val result=save(ready)
                if(reason==null)result else "Kısmi kayıt • "+result
            }catch(e:Exception){
                val issue=reason?:e
                android.util.Log.e("LineExtender",stage,issue)
                if(written==0 || file.length()==0L)file.delete()
                if(stage=="Galeriye aktarma")"Galeriye aktarılamadı • Video kurtar'a bas"
                else "$stage: "+(issue.message?:issue.javaClass.simpleName).take(100)
            }
            context.getSharedPreferences("clips",Context.MODE_PRIVATE).edit().putString("result",message).apply()
            done(this,message)
        }
        worker.shutdown()
    }
}
