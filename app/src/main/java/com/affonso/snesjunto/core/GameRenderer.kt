package com.affonso.snesjunto.core

import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Desenha o último quadro do núcleo em 4:3, centralizado. */
class GameRenderer : GLSurfaceView.Renderer {
    private val pixels = ByteBuffer.allocateDirect(SnesCore.FRAME_BYTES).order(ByteOrder.nativeOrder())
    private val quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var width = 0
    private var height = 0
    private var size = 0

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val program = glCreateProgram()
        for ((type, src) in listOf(GL_VERTEX_SHADER to VERTEX, GL_FRAGMENT_SHADER to FRAGMENT)) {
            val s = glCreateShader(type)
            glShaderSource(s, src); glCompileShader(s); glAttachShader(program, s)
        }
        glBindAttribLocation(program, 0, "pos"); glBindAttribLocation(program, 1, "uv")
        glLinkProgram(program); glUseProgram(program)
        glBindTexture(GL_TEXTURE_2D, IntArray(1).also { glGenTextures(1, it, 0) }[0])
        for (p in listOf(GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER)) glTexParameteri(GL_TEXTURE_2D, p, GL_LINEAR)
        for (p in listOf(GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T)) glTexParameteri(GL_TEXTURE_2D, p, GL_CLAMP_TO_EDGE)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 2)
        glClearColor(0f, 0f, 0f, 1f)
        size = 0
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { width = w; height = h }

    override fun onDrawFrame(gl: GL10?) {
        glClear(GL_COLOR_BUFFER_BIT)
        val fresh = SnesCore.copyFrame(pixels)
        if (fresh != 0) {
            pixels.position(0)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, fresh ushr 16, fresh and 0xFFFF, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, pixels)
            size = fresh
        }
        if (size == 0 || width == 0 || height == 0) return
        val w = minOf(width, height * 4 / 3)
        val h = minOf(height, width * 3 / 4)
        glViewport((width - w) / 2, (height - h) / 2, w, h)
        quad.clear()
        quad.put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f))
        quad.position(0); glVertexAttribPointer(0, 2, GL_FLOAT, false, 16, quad)
        quad.position(2); glVertexAttribPointer(1, 2, GL_FLOAT, false, 16, quad)
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private companion object {
        const val VERTEX = "attribute vec2 pos; attribute vec2 uv; varying vec2 v; void main(){ v = uv; gl_Position = vec4(pos, 0.0, 1.0); }"
        const val FRAGMENT = "precision mediump float; varying vec2 v; uniform sampler2D t; void main(){ gl_FragColor = texture2D(t, v); }"
    }
}
