package com.example.poolaimassist

import android.graphics.Bitmap
import android.opengl.*
import android.opengl.EGL14.*
import android.opengl.GLES20.*
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Only touched on the clip worker. Texture origin is top left for Android bitmaps. */
internal class EncoderSurface(private val input:Surface){
    private val display=eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private var context=EGL_NO_CONTEXT
    private var window=EGL_NO_SURFACE
    private val quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f));position(0) }
    private fun shader(type:Int,source:String):Int{
        val id=glCreateShader(type)
        glShaderSource(id,source);glCompileShader(id)
        val status=IntArray(1)
        glGetShaderiv(id,GL_COMPILE_STATUS,status,0)
        check(status[0]!=0){glGetShaderInfoLog(id)}
        return id
    }
    fun start(){
        check(eglInitialize(display,IntArray(2),0,IntArray(2),0))
        val configs=arrayOfNulls<EGLConfig>(1)
        val attrs=intArrayOf(EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,
            EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
            0x3142,1,EGL_NONE) // EGL_RECORDABLE_ANDROID
        check(eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0))
        val config=checkNotNull(configs[0])
        context=eglCreateContext(display,config,EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE),0)
        check(context!=EGL_NO_CONTEXT)
        window=eglCreateWindowSurface(display,config,input,intArrayOf(EGL_NONE),0)
        check(window!=EGL_NO_SURFACE && eglMakeCurrent(display,window,window,context))
        val program=glCreateProgram()
        glAttachShader(program,shader(GL_VERTEX_SHADER,
            "attribute vec2 p; varying vec2 uv; void main(){gl_Position=vec4(p,0.,1.);uv=vec2(.5+.5*p.x,.5-.5*p.y);}"))
        glAttachShader(program,shader(GL_FRAGMENT_SHADER,
            "precision mediump float; varying vec2 uv; uniform sampler2D tex; void main(){gl_FragColor=texture2D(tex,uv);}"))
        glLinkProgram(program)
        val status=IntArray(1)
        glGetProgramiv(program,GL_LINK_STATUS,status,0)
        check(status[0]!=0){glGetProgramInfoLog(program)}
        glUseProgram(program)
        val loc=glGetAttribLocation(program,"p")
        glEnableVertexAttribArray(loc)
        glVertexAttribPointer(loc,2,GL_FLOAT,false,0,quad)
        val tex=IntArray(1)
        glGenTextures(1,tex,0);glBindTexture(GL_TEXTURE_2D,tex[0])
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
    }
    fun draw(pic:Bitmap,pts:Long){
        glViewport(0,0,pic.width,pic.height)
        GLUtils.texImage2D(GL_TEXTURE_2D,0,pic,0)
        glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        check(glGetError()==GL_NO_ERROR)
        check(EGLExt.eglPresentationTimeANDROID(display,window,pts*1000))
        check(eglSwapBuffers(display,window))
    }
    fun close(){
        if(display!=EGL_NO_DISPLAY){
            eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
            if(window!=EGL_NO_SURFACE)eglDestroySurface(display,window)
            if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context)
            eglReleaseThread();eglTerminate(display)
        }
        input.release()
    }
}
