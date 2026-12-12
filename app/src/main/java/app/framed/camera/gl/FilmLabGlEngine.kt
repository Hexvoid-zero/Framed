package app.framed.camera.gl

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import app.framed.camera.model.ColorWheelGrade
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.HslChannel
import app.framed.camera.presets.FilmLookCatalog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-pass OpenGL ES 3.0 GPU engine using GL_RGBA16F half-float linear framebuffers
 * (with automatic GL_RGBA8 fallback on devices without half-float FBO renderability).
 */
class FilmLabGlEngine {

    private var pass1Prog = 0
    private var pass2Prog = 0
    private var pass3Prog = 0
    private var pass4Prog = 0

    private var quadVao = 0
    private var quadVbo = 0

    private var sourceTex = 0
    private var lutTex = 0
    private var curveTex = 0

    private var sourceWidth = 0
    private var sourceHeight = 0
    private var loadedLutId: String? = null

    // Offscreen FBOs: 0 = full linear Pass1, 1 = blur ping, 2 = blur pong
    private val fbos = IntArray(3)
    private val fboTex = IntArray(3)
    private var fboFullW = 0
    private var fboFullH = 0
    private var fboBlurW = 0
    private var fboBlurH = 0
    private var useHalfFloat = true

    private var initialized = false

    fun init() {
        if (initialized) return
        pass1Prog = linkProgram(FilmLabShaders.FULLSCREEN_VERT, FilmLabShaders.PASS1_COLOR_FRAG)
        pass2Prog = linkProgram(FilmLabShaders.FULLSCREEN_VERT, FilmLabShaders.PASS2_BRIGHT_EXTRACT_FRAG)
        pass3Prog = linkProgram(FilmLabShaders.FULLSCREEN_VERT, FilmLabShaders.PASS3_GAUSSIAN_BLUR_FRAG)
        pass4Prog = linkProgram(FilmLabShaders.FULLSCREEN_VERT, FilmLabShaders.PASS4_FINAL_COMPOSITE_FRAG)

        // Fullscreen quad: pos (x,y) + uv (u,v)
        val quad = floatArrayOf(
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f,
        )
        val fb: FloatBuffer = ByteBuffer.allocateDirect(quad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(quad)
        fb.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVao = vaos[0]
        quadVbo = vbos[0]

        GLES30.glBindVertexArray(quadVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindVertexArray(0)

        val texs = IntArray(3)
        GLES30.glGenTextures(3, texs, 0)
        sourceTex = texs[0]
        lutTex = texs[1]
        curveTex = texs[2]

        configureLinearTexture(sourceTex)
        configureLinearTexture(lutTex)
        configureLinearTexture(curveTex)

        GLES30.glGenFramebuffers(3, fbos, 0)
        GLES30.glGenTextures(3, fboTex, 0)
        for (t in fboTex) configureLinearTexture(t)

        initialized = true
    }

    fun uploadSourceBitmap(bitmap: Bitmap) {
        if (!initialized) init()
        sourceWidth = bitmap.width
        sourceHeight = bitmap.height
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    fun render(
        recipe: EditRecipe,
        outputWidth: Int,
        outputHeight: Int,
        compareOriginal: Boolean = false,
        flipOutputY: Boolean = false,
        fullWidth: Int = outputWidth,
        fullHeight: Int = outputHeight,
        tileLeft: Int = 0,
        tileTop: Int = 0,
        sourceMap: FloatArray? = null,
    ) {
        if (!initialized || sourceWidth <= 0 || sourceHeight <= 0) return
        if (outputWidth <= 0 || outputHeight <= 0) return

        ensureLutUploaded(recipe.filmLookId)
        uploadCurvesTexture(recipe)

        // Fit inside output surface while maintaining source aspect ratio (or fill when exporting)
        val renderW = outputWidth.coerceAtLeast(1)
        val renderH = outputHeight.coerceAtLeast(1)
        ensureFramebuffers(renderW, renderH)

        // ── PASS 1: Linear Base + 3D LUT + Curves + HSL + Color Wheels -> fbos[0] ──
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[0])
        GLES30.glViewport(0, 0, fboFullW, fboFullH)
        GLES30.glUseProgram(pass1Prog)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass1Prog, "uSourceTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass1Prog, "uLutTex"), 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, curveTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass1Prog, "uCurveTex"), 2)

        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(pass1Prog, "uSourceMap"), 1, false,
            sourceMap ?: floatArrayOf(1f,0f,0f, 0f,1f,0f, 0f,0f,1f), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass1Prog, "uEnlarge"), if (sourceMap == null) 0 else 1)
        bindPass1Uniforms(recipe, compareOriginal)
        // sourceTex has Android top-down row order (v=0 is top), so flipV=true stores fboTex[0] upright in GL space
        drawQuad(flipV = true)

        // ── PASS 2 & 3: Highlight Extract + Separable Gaussian Blur (only if Halation or Glow > 0) ──
        val needBloom = !compareOriginal && (recipe.effects.halation > 0.005f || recipe.effects.glow > 0.005f)
        if (needBloom) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[1])
            GLES30.glViewport(0, 0, fboBlurW, fboBlurH)
            GLES30.glUseProgram(pass2Prog)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[0])
            GLES30.glUniform1i(GLES30.glGetUniformLocation(pass2Prog, "uLinearTex"), 0)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pass2Prog, "uHalation"), recipe.effects.halation)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(pass2Prog, "uGlow"), recipe.effects.glow)
            drawQuad(flipV = false)

            // Two separable H+V blur passes for broad organic optical halation
            val strides = floatArrayOf(1.25f, 2.6f)
            GLES30.glUseProgram(pass3Prog)
            val texLoc = GLES30.glGetUniformLocation(pass3Prog, "uTex")
            val stepLoc = GLES30.glGetUniformLocation(pass3Prog, "uTexelStep")
            GLES30.glUniform1i(texLoc, 0)

            for (stride in strides) {
                // Horizontal: fboTex[1] -> fbos[2]
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[2])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[1])
                GLES30.glUniform2f(stepLoc, stride / fboBlurW, 0f)
                drawQuad(flipV = false)

                // Vertical: fboTex[2] -> fbos[1]
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[1])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[2])
                GLES30.glUniform2f(stepLoc, 0f, stride / fboBlurH)
                drawQuad(flipV = false)
            }
        }

        // ── PASS 4: Composite Halation, Glow, Motion, Leaks, Scratches, Dust, Grain, Fade, Vignette ──
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, renderW, renderH)
        GLES30.glClearColor(0.043f, 0.043f, 0.051f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glUseProgram(pass4Prog)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[0])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass4Prog, "uLinearTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[1])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass4Prog, "uBlurTex"), 1)

        GLES30.glUniform2f(GLES30.glGetUniformLocation(pass4Prog, "uResolution"), fullWidth.toFloat(), fullHeight.toFloat())
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(pass4Prog, "uTile"),
            tileLeft.toFloat() / fullWidth, (fullHeight - tileTop - renderH).toFloat() / fullHeight,
            renderW.toFloat() / fullWidth, renderH.toFloat() / fullHeight,
        )
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pass4Prog, "uCompareOriginal"), if (compareOriginal) 1 else 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uHalation"), recipe.effects.halation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uGlow"), recipe.effects.glow)
        with(recipe.effects) {
            GLES30.glUniform4f(GLES30.glGetUniformLocation(pass4Prog, "uPrint"), bypass, sepia, prism, spotlight)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(pass4Prog, "uAtmosphere"), mist, edgeLight)
        }
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uMotion"), recipe.effects.motion)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uLightLeaks"), recipe.effects.lightLeaks)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uLightLeakSeed"), recipe.effects.lightLeakSeed)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uScratches"), recipe.effects.scratches)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uDust"), recipe.effects.dust)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uGrainAmount"), recipe.effects.grainAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uGrainSize"), recipe.effects.grainSize)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uFade"), recipe.light.fade)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pass4Prog, "uVignette"), recipe.effects.vignette)

        // Screen display uses identity (flipV=false); offscreen glReadPixels uses flipV=true so row 0 = top
        drawQuad(flipV = flipOutputY)
    }

    fun release() {
        if (!initialized) return
        GLES30.glDeleteProgram(pass1Prog)
        GLES30.glDeleteProgram(pass2Prog)
        GLES30.glDeleteProgram(pass3Prog)
        GLES30.glDeleteProgram(pass4Prog)
        GLES30.glDeleteFramebuffers(3, fbos, 0)
        GLES30.glDeleteTextures(3, fboTex, 0)
        GLES30.glDeleteTextures(3, intArrayOf(sourceTex, lutTex, curveTex), 0)
        GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
        initialized = false
        loadedLutId = null
    }

    private fun bindPass1Uniforms(recipe: EditRecipe, compareOriginal: Boolean) {
        val p = pass1Prog
        val l = recipe.light
        val c = recipe.color

        GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uCompareOriginal"), if (compareOriginal) 1 else 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uLookIntensity"), recipe.lookIntensity)

        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uDetail"), l.sharpen, l.denoise, l.colorNoise, l.texture)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uPresence"), l.clarity, l.dehaze, l.midtones, l.rolloff)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uExposure"), l.exposure)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uContrast"), l.contrast)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uHighlights"), l.highlights)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uShadows"), l.shadows)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uWhites"), l.whites)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uBlacks"), l.blacks)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uTemperature"), l.temperature)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uTint"), l.tint)

        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uRedCal"), c.redPrimaryHue, c.redPrimarySat)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uGreenCal"), c.greenPrimaryHue, c.greenPrimarySat)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uBlueCal"), c.bluePrimaryHue, c.bluePrimarySat)

        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uSaturation"), c.saturation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uVibrance"), c.vibrance)

        val hues = FloatArray(8)
        val sats = FloatArray(8)
        val lums = FloatArray(8)
        HslChannel.entries.forEachIndexed { i, ch ->
            val adj = c.hslFor(ch)
            hues[i] = adj.hue
            sats[i] = adj.saturation
            lums[i] = adj.luminance
        }
        GLES30.glUniform1fv(GLES30.glGetUniformLocation(p, "uHslHue"), 8, hues, 0)
        GLES30.glUniform1fv(GLES30.glGetUniformLocation(p, "uHslSat"), 8, sats, 0)
        GLES30.glUniform1fv(GLES30.glGetUniformLocation(p, "uHslLum"), 8, lums, 0)

        val sw = wheelToTintVec4(c.shadowsWheel)
        val mw = wheelToTintVec4(c.midtonesWheel)
        val hw = wheelToTintVec4(c.highlightsWheel)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uShadowWheel"), sw[0], sw[1], sw[2], sw[3])
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uMidtoneWheel"), mw[0], mw[1], mw[2], mw[3])
        GLES30.glUniform4f(GLES30.glGetUniformLocation(p, "uHighlightWheel"), hw[0], hw[1], hw[2], hw[3])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uWheelBalance"), c.wheelBalance)
    }

    private fun wheelToTintVec4(w: ColorWheelGrade): FloatArray {
        val rad = Math.toRadians(w.hueDeg.toDouble())
        val r = (cos(rad) * 0.5 + 0.5).toFloat()
        val g = (cos(rad - 2.0943951) * 0.5 + 0.5).toFloat()
        val b = (cos(rad + 2.0943951) * 0.5 + 0.5).toFloat()
        val avg = (r + g + b) / 3f
        return floatArrayOf(
            (r - avg) * w.saturation,
            (g - avg) * w.saturation,
            (b - avg) * w.saturation,
            w.luminance,
        )
    }

    private fun ensureLutUploaded(presetId: String) {
        if (loadedLutId == presetId) return
        val bytes = FilmLookCatalog.getPackedLutRgba(presetId)
        val buf = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        buf.position(0)
        val size = FilmLookCatalog.LUT_SIZE
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA,
            size * size,
            size,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        loadedLutId = presetId
    }

    private fun uploadCurvesTexture(recipe: EditRecipe) {
        val rLut = recipe.color.redCurve.toLut256()
        val gLut = recipe.color.greenCurve.toLut256()
        val bLut = recipe.color.blueCurve.toLut256()
        val mLut = recipe.color.masterCurve.toLut256()

        val buf = ByteBuffer.allocateDirect(256 * 4)
        for (i in 0 until 256) {
            buf.put((rLut[i] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put((gLut[i] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put((bLut[i] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put((mLut[i] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
        }
        buf.position(0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, curveTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA,
            256,
            1,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun ensureFramebuffers(w: Int, h: Int) {
        if (w == fboFullW && h == fboFullH) return
        fboFullW = w
        fboFullH = h
        fboBlurW = (w / 4).coerceAtLeast(64)
        fboBlurH = (h / 4).coerceAtLeast(64)

        val internalFmt = if (useHalfFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8
        val dataType = if (useHalfFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE

        if (!allocateFbo(0, w, h, internalFmt, dataType) && useHalfFloat) {
            // Fallback cleanly on GPUs without EXT_color_buffer_half_float
            useHalfFloat = false
            allocateFbo(0, w, h, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE)
        }
        val finalFmt = if (useHalfFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8
        val finalType = if (useHalfFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE
        allocateFbo(1, fboBlurW, fboBlurH, finalFmt, finalType)
        allocateFbo(2, fboBlurW, fboBlurH, finalFmt, finalType)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun allocateFbo(index: Int, w: Int, h: Int, internalFmt: Int, type: Int): Boolean {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[index])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            internalFmt,
            w,
            h,
            0,
            GLES30.GL_RGBA,
            type,
            null,
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[index])
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            fboTex[index],
            0,
        )
        return GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
    }

    private fun drawQuad(flipV: Boolean = false) {
        val quad = if (flipV) {
            floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f,
            )
        } else {
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f,
            )
        }
        uploadQuad(quad)
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun uploadQuad(quad: FloatArray) {
        val fb = ByteBuffer.allocateDirect(quad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(quad)
        fb.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, quad.size * 4, fb)
    }

    private fun configureLinearTexture(texId: Int) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(prog)
            GLES30.glDeleteProgram(prog)
            throw RuntimeException("GL program link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw RuntimeException("GL shader compile failed: $log")
        }
        return shader
    }
}
