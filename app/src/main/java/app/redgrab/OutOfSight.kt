package app.redgrab

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup

/**
 * A display of the app's own that is shown nowhere. A page put on it is drawn as on a screen, so its frames come at a
 * screen's pace (measured on the emulator, 2026-12: 55 a second, against 4 for a page that is in no window). What is
 * drawn goes to a reader that drops every picture at once: nothing of it is kept, shown or recorded.
 */
internal class OutOfSight private constructor(app: Context, w: Int, h: Int) {
    private val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
    private val display: VirtualDisplay
    private var shown: Presentation? = null

    init {
        reader.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(Looper.getMainLooper()))
        display = try {
            app.getSystemService(DisplayManager::class.java).createVirtualDisplay("redgrab-page", w, h, app.resources.displayMetrics.densityDpi, reader.surface, 0)
        } catch (e: Throwable) { reader.close(); throw e }
    }

    private fun show(app: Context, view: View) { shown = Presentation(app, display.display).also { it.setContentView(view); it.show() } }

    /** On the main thread. */
    fun close() {
        runCatching { shown?.dismiss() }
        shown = null
        runCatching { display.release() }
        runCatching { reader.close() }
    }

    companion object {
        /**
         * Puts [view] on such a display. On the main thread. Null where the phone won't have it ([refused] is told why);
         * the view is then in no window, as before, and the caller goes on without.
         */
        fun showing(app: Context, view: View, w: Int = 1080, h: Int = 1920, refused: (Throwable) -> Unit = {}): OutOfSight? {
            val out = runCatching { OutOfSight(app, w, h) }.onFailure(refused).getOrNull() ?: return null
            return runCatching { out.show(app, view); out }.getOrElse {
                refused(it)
                out.close()
                (view.parent as? ViewGroup)?.removeView(view)
                null
            }
        }
    }
}
