package app.embersx.emu.tv

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * Janela no display da TV só com a imagem do jogo: o núcleo cria a swapchain Vulkan nesta
 * superfície (a troca passa por Ps2Core.setSurface, como a do celular). Não recebe foco nem toque:
 * controle e toques continuam indo para a Activity no celular.
 */
class TvPresentation(
    context: Context,
    display: Display,
    private val modeId: Int?,
    aspect: Float?,
    private val callback: SurfaceHolder.Callback,
) : Presentation(context, display) {
    private val box = AspectBox(context).apply { this.aspect = aspect }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.let { w ->
            w.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            )
            if (modeId != null) w.attributes = w.attributes.apply { preferredDisplayModeId = modeId }
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
        box.setBackgroundColor(Color.BLACK)
        val surfaceView = SurfaceView(context).apply { holder.addCallback(callback) }
        box.addView(surfaceView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        setContentView(box)
    }

    /** Formatos que o PCSX2 não faz sozinho (16:10, 3:2, 21:9): a superfície é limitada, como no celular. */
    fun setAspect(aspect: Float?) { box.aspect = aspect }

    private class AspectBox(context: Context) : FrameLayout(context) {
        var aspect: Float? = null
            set(v) { field = v; requestLayout() }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val a = aspect ?: return
            val child = getChildAt(0) ?: return
            var w = measuredWidth
            var h = (w / a).toInt()
            if (h > measuredHeight) { h = measuredHeight; w = (h * a).toInt() }
            child.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }
}
