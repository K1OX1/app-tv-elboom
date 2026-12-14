package cl.elboomlicanray.tvlauncher.presentation.inputs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.media.tv.TvView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Pantalla completa nativa para visualizar una fuente HDMI / externa usando `android.media.tv.TvView`.
 * Permite volver al launcher El Boom presionando Atrás.
 */
class HdmiInputActivity : Activity() {

    companion object {
        private const val TAG = "HdmiInputActivity"
        private const val EXTRA_INPUT_ID = "extra_input_id"
        private const val EXTRA_INPUT_LABEL = "extra_input_label"

        fun launch(context: Context, inputId: String, label: String): Boolean {
            return try {
                val intent = Intent(context, HdmiInputActivity::class.java).apply {
                    putExtra(EXTRA_INPUT_ID, inputId)
                    putExtra(EXTRA_INPUT_LABEL, label)
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Error abriendo HdmiInputActivity", t)
                false
            }
        }
    }

    private var tvView: TvView? = null
    private var bannerView: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val inputId = intent.getStringExtra(EXTRA_INPUT_ID).orEmpty()
        val label = intent.getStringExtra(EXTRA_INPUT_LABEL).orEmpty().ifBlank { "HDMI" }
        if (inputId.isBlank()) {
            finish()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            keepScreenOn = true
        }

        val view = TvView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setCallback(object : TvView.TvInputCallback() {
                override fun onVideoAvailable(inputId: String?) {
                    mainHandler.post {
                        bannerView?.text = "$label · Presiona Atrás para volver a El Boom"
                        mainHandler.postDelayed({ bannerView?.visibility = View.GONE }, 2500L)
                    }
                }

                override fun onConnectionFailed(inputId: String?) {
                    mainHandler.post {
                        bannerView?.visibility = View.VISIBLE
                        bannerView?.text = "Sin señal en $label · Verifica el cable HDMI (Atrás para salir)"
                    }
                }

                override fun onVideoUnavailable(inputId: String?, reason: Int) {
                    if (reason != TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING) {
                        mainHandler.post {
                            bannerView?.visibility = View.VISIBLE
                            bannerView?.text = "$label esperando señal... (Atrás para volver)"
                        }
                    }
                }
            })
        }
        tvView = view

        val banner = TextView(this).apply {
            text = "Conectando con $label · Presiona Atrás para volver a El Boom"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(190, 5, 10, 20))
            textSize = 14f
            setPadding(28, 14, 28, 14)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = 28
            }
        }
        bannerView = banner

        root.addView(view)
        root.addView(banner)
        setContentView(root)

        try {
            val uri = TvContract.buildChannelUriForPassthroughInput(inputId)
            view.tune(inputId, uri)
        } catch (t: Throwable) {
            Log.e(TAG, "Error sintonizando $inputId", t)
            banner.text = "No se pudo abrir $label directamente desde esta app · Usa botón Input de la TV"
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
        ) {
            finish()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        try {
            tvView?.reset()
        } catch (_: Throwable) {}
        tvView = null
        super.onDestroy()
    }
}
