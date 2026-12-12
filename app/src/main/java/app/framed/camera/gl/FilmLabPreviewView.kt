package app.framed.camera.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import app.framed.camera.model.EditRecipe
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class FilmLabGLSurfaceView(context: Context) : GLSurfaceView(context) {

    private val renderer = FilmLabRenderer()

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun updateState(bitmap: Bitmap?, recipe: EditRecipe, compareOriginal: Boolean) {
        renderer.setState(bitmap, recipe, compareOriginal)
        requestRender()
    }

    private class FilmLabRenderer : Renderer {
        private var engine: FilmLabGlEngine? = null
        @Volatile private var pendingBitmap: Bitmap? = null
        @Volatile private var uploadedBitmap: Bitmap? = null
        @Volatile private var currentRecipe: EditRecipe = EditRecipe()
        @Volatile private var compareOriginal: Boolean = false
        private var viewWidth = 1
        private var viewHeight = 1

        fun setState(bitmap: Bitmap?, recipe: EditRecipe, compare: Boolean) {
            if (bitmap != null) {
                pendingBitmap = bitmap
            }
            currentRecipe = recipe
            compareOriginal = compare
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            engine?.release()
            engine = FilmLabGlEngine().also { it.init() }
            uploadedBitmap = null
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewWidth = width.coerceAtLeast(1)
            viewHeight = height.coerceAtLeast(1)
        }

        override fun onDrawFrame(gl: GL10?) {
            val eng = engine ?: return
            val bmp = pendingBitmap
            if (bmp != null && !bmp.isRecycled && bmp !== uploadedBitmap) {
                eng.uploadSourceBitmap(bmp)
                uploadedBitmap = bmp
            }
            eng.render(
                recipe = currentRecipe,
                outputWidth = viewWidth,
                outputHeight = viewHeight,
                compareOriginal = compareOriginal,
                flipOutputY = false,
            )
        }
    }
}
