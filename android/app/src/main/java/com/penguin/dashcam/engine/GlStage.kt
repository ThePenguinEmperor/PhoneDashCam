package com.penguin.dashcam.engine

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.util.Log
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Takes camera frames and draws them, with the text overlay, to the screen and to the video encoder.
 * Every call must run on the thread of the handler given to the constructor.
 */
class GlStage(handler: Handler, private val cameraSize: Size, private val sensorOrientation: Int, onFrame: () -> Unit) {

    /** A surface to draw on, and how far the picture is turned for it. */
    private class Output(val surface: EGLSurface, val rotation: Int)

    private val tag = "GlStage"
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: android.opengl.EGLContext
    private val idleSurface: EGLSurface
    private val cameraProgram: Int
    private val overlayProgram: Int
    private val cameraTexture: Int
    private val overlayTexture: Int
    private val textureMatrix = FloatArray(16)
    private val turnMatrix = FloatArray(16)
    private val fullQuad = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val cameraCoords = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    private val overlayCoords = floats(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
    private var overlaySize: Size? = null
    private var preview: Output? = null
    private var encoder: Output? = null
    private var grabSurface: EGLSurface? = null
    private var grabSize = Size(0, 0)

    /** Receives the camera's frames. */
    val cameraTarget: SurfaceTexture

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        config = chooseConfig()
        val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
        val idleAttributes = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        idleSurface = EGL14.eglCreatePbufferSurface(display, config, idleAttributes, 0)
        check(makeCurrent(idleSurface)) { "eglMakeCurrent failed" }
        cameraProgram = buildProgram(CAMERA_SHADER)
        overlayProgram = buildProgram(OVERLAY_SHADER)
        cameraTexture = createTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        overlayTexture = createTexture(GLES20.GL_TEXTURE_2D)
        cameraTarget = SurfaceTexture(cameraTexture)
        cameraTarget.setDefaultBufferSize(cameraSize.width, cameraSize.height)
        cameraTarget.setOnFrameAvailableListener({ onFrame() }, handler)
    }

    // region outputs
    /** Shows the picture on [surface], or stops showing it when null. */
    fun setPreview(surface: Surface?, rotation: Int) {
        preview = replace(preview, surface, rotation)
        if (preview != null) EGL14.eglSwapInterval(display, 0)
    }

    /** Sends the picture to the video encoder, or stops when null. */
    fun setEncoder(surface: Surface?, rotation: Int) {
        encoder = replace(encoder, surface, rotation)
    }

    /** Returns the upright picture size for a device turned by [rotation] degrees. */
    fun pictureSize(rotation: Int): Size {
        val isTurned = (sensorOrientation + rotation) % 180 != 0
        return if (isTurned) Size(cameraSize.height, cameraSize.width) else cameraSize
    }

    /** Replaces the overlay text picture; null hides it. */
    fun setOverlay(picture: Bitmap?) {
        overlaySize = null
        if (picture == null) return
        makeCurrent(idleSurface)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0)
        overlaySize = Size(picture.width, picture.height)
    }

    private fun replace(old: Output?, surface: Surface?, rotation: Int): Output? {
        makeCurrent(idleSurface)
        if (old != null) EGL14.eglDestroySurface(display, old.surface)
        if (surface == null || !surface.isValid) return null
        val created = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (created == null || created == EGL14.EGL_NO_SURFACE || !makeCurrent(created)) {
            Log.e(tag, "replace: cannot draw on surface, error " + EGL14.eglGetError())
            return null
        }
        return Output(created, rotation)
    }
    // endregion outputs

    // region drawing
    /** Takes the newest camera frame and returns its camera timestamp in nanoseconds. */
    fun takeFrame(): Long {
        makeCurrent(idleSurface)
        cameraTarget.updateTexImage()
        cameraTarget.getTransformMatrix(textureMatrix)
        return cameraTarget.timestamp
    }

    /** Draws the current frame for the encoder, stamped with its time in the video. */
    fun drawToEncoder(timeNs: Long) {
        val output = encoder ?: return
        if (!makeCurrent(output.surface)) return
        val size = pictureSize(output.rotation)
        draw(output.rotation, 0, 0, size, true)
        EGLExt.eglPresentationTimeANDROID(display, output.surface, timeNs)
        if (!EGL14.eglSwapBuffers(display, output.surface)) Log.e(tag, "encoder swap error " + EGL14.eglGetError())
    }

    /** Draws the current frame on the screen, with black bars where the shapes differ. */
    fun drawToPreview() {
        val output = preview ?: return
        if (!makeCurrent(output.surface)) return
        val screenWidth = query(output.surface, EGL14.EGL_WIDTH)
        val screenHeight = query(output.surface, EGL14.EGL_HEIGHT)
        val picture = pictureSize(output.rotation)
        val scale = minOf(screenWidth.toFloat() / picture.width, screenHeight.toFloat() / picture.height)
        val fitted = Size((picture.width * scale).toInt(), (picture.height * scale).toInt())
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        draw(output.rotation, (screenWidth - fitted.width) / 2, (screenHeight - fitted.height) / 2, fitted, true)
        EGL14.eglSwapBuffers(display, output.surface)
    }

    /** Returns a small copy of the current frame, as it looks on a device turned by [rotation]; null when it fails. */
    fun grab(longSide: Int, rotation: Int, hasOverlay: Boolean): Pixels? {
        val picture = pictureSize(rotation)
        val scale = longSide.toFloat() / maxOf(picture.width, picture.height)
        val size = Size((picture.width * scale).toInt(), (picture.height * scale).toInt())
        if (!makeCurrent(grabTarget(size))) return null
        draw(rotation, 0, 0, size, hasOverlay)
        val row = size.width * 4
        val buffer = ByteBuffer.allocateDirect(row * size.height)
        GLES20.glReadPixels(0, 0, size.width, size.height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        val rgba = ByteArray(row * size.height)
        for (y in 0 until size.height) {
            buffer.position((size.height - 1 - y) * row)
            buffer.get(rgba, y * row, row)
        }
        return Pixels(size.width, size.height, rgba)
    }

    /** Keeps one surface, large enough for every size asked for. */
    private fun grabTarget(size: Size): EGLSurface {
        val old = grabSurface
        if (old != null && size.width <= grabSize.width && size.height <= grabSize.height) return old
        makeCurrent(idleSurface)
        if (old != null) EGL14.eglDestroySurface(display, old)
        grabSize = Size(maxOf(size.width, grabSize.width), maxOf(size.height, grabSize.height))
        val attributes = intArrayOf(EGL14.EGL_WIDTH, grabSize.width, EGL14.EGL_HEIGHT, grabSize.height, EGL14.EGL_NONE)
        val created = EGL14.eglCreatePbufferSurface(display, config, attributes, 0)
        grabSurface = created
        return created
    }

    private fun draw(rotation: Int, left: Int, bottom: Int, size: Size, hasOverlay: Boolean) {
        GLES20.glViewport(left, bottom, size.width, size.height)
        Matrix.setRotateM(turnMatrix, 0, rotation.toFloat(), 0f, 0f, 1f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        drawQuad(cameraProgram, fullQuad, cameraCoords, turnMatrix, textureMatrix)
        if (hasOverlay) drawOverlay(size)
    }

    private fun drawOverlay(size: Size) {
        val text = overlaySize ?: return
        val scale = minOf(minOf(size.width, size.height) * OVERLAY_HEIGHT / text.height, size.width.toFloat() / text.width)
        val right = -1f + 2f * text.width * scale / size.width
        val top = -1f + 2f * text.height * scale / size.height
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        drawQuad(overlayProgram, floats(-1f, -1f, right, -1f, -1f, top, right, top), overlayCoords, IDENTITY, IDENTITY)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawQuad(program: Int, quad: FloatBuffer, coords: FloatBuffer, turn: FloatArray, texture: FloatArray) {
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "u_turn"), 1, false, turn, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "u_texture"), 1, false, texture, 0)
        val position = GLES20.glGetAttribLocation(program, "a_position")
        val coordinate = GLES20.glGetAttribLocation(program, "a_coordinate")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(coordinate)
        GLES20.glVertexAttribPointer(coordinate, 2, GLES20.GL_FLOAT, false, 0, coords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }
    // endregion drawing

    // region setup
    /** Frees everything. The stage cannot be used afterwards. */
    fun release() {
        cameraTarget.setOnFrameAvailableListener(null)
        setPreview(null, 0)
        setEncoder(null, 0)
        cameraTarget.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        grabSurface?.let { EGL14.eglDestroySurface(display, it) }
        EGL14.eglDestroySurface(display, idleSurface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private fun chooseConfig(): EGLConfig {
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
        )
        val found = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(display, attributes, 0, found, 0, 1, IntArray(1), 0)
        return checkNotNull(found[0]) { "no recordable EGL config" }
    }

    private fun makeCurrent(surface: EGLSurface): Boolean {
        val isCurrent = EGL14.eglMakeCurrent(display, surface, surface, context)
        if (!isCurrent) Log.e(tag, "eglMakeCurrent error " + EGL14.eglGetError())
        return isCurrent
    }

    private fun query(surface: EGLSurface, what: Int): Int {
        val value = IntArray(1)
        EGL14.eglQuerySurface(display, surface, what, value, 0)
        return value[0]
    }

    private fun createTexture(target: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(target, ids[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun buildProgram(fragmentSource: String): Int {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER))
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource))
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "shader link: " + GLES20.glGetProgramInfoLog(program) }
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun floats(vararg values: Float): FloatBuffer {
        val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(values).position(0)
        return buffer
    }
    // endregion setup

    private companion object {
        const val OVERLAY_HEIGHT = 0.045f
        val IDENTITY = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        const val VERTEX_SHADER = """
            uniform mat4 u_turn;
            uniform mat4 u_texture;
            attribute vec4 a_position;
            attribute vec4 a_coordinate;
            varying vec2 v_coordinate;
            void main() {
                gl_Position = u_turn * a_position;
                v_coordinate = (u_texture * a_coordinate).xy;
            }
        """
        const val CAMERA_SHADER = """#extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 v_coordinate;
            uniform samplerExternalOES u_sampler;
            void main() {
                gl_FragColor = texture2D(u_sampler, v_coordinate);
            }
        """
        const val OVERLAY_SHADER = """
            precision mediump float;
            varying vec2 v_coordinate;
            uniform sampler2D u_sampler;
            void main() {
                gl_FragColor = texture2D(u_sampler, v_coordinate);
            }
        """
    }
}
