package com.example.adblockdns

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        private const val REQ_VPN = 1
    }

    private lateinit var statusView: TextView
    private lateinit var statsView: TextView
    private lateinit var button: Button
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(72), dp(24), dp(24))
        }

        val title = TextView(this).apply {
            text = "AdBlock DNS"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
        }

        statusView = TextView(this).apply {
            textSize = 20f
            setPadding(0, dp(32), 0, dp(8))
        }

        statsView = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(32))
        }

        button = Button(this).apply {
            textSize = 18f
            setOnClickListener { toggle() }
        }

        val info = TextView(this).apply {
            text = "Usa AdGuard DNS (94.140.14.14) para bloquear anuncios y rastreadores. " +
                "Solo se desvian las consultas DNS; el resto de tu internet no pasa por la VPN."
            textSize = 13f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, dp(40), 0, 0)
        }

        root.addView(title)
        root.addView(statusView)
        root.addView(statsView)
        root.addView(button)
        root.addView(info)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun toggle() {
        if (AdBlockVpnService.running) {
            AdBlockVpnService.setEnabled(this, false)
            startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_STOP))
            handler.postDelayed({ refresh() }, 300)
        } else {
            val prepare = VpnService.prepare(this)
            if (prepare != null) {
                startActivityForResult(prepare, REQ_VPN)
            } else {
                startVpn()
            }
        }
    }

    private fun startVpn() {
        AdBlockVpnService.setEnabled(this, true)
        startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START))
        handler.postDelayed({ refresh() }, 300)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN && resultCode == RESULT_OK) startVpn()
    }

    private fun refresh() {
        val on = AdBlockVpnService.running
        statusView.text = if (on) "Protección ACTIVA" else "Protección apagada"
        statusView.setTextColor(if (on) Color.rgb(27, 143, 90) else Color.rgb(180, 40, 40))
        button.text = if (on) "Desactivar" else "Activar"
        statsView.text = "Consultas DNS: ${AdBlockVpnService.totalQueries.get()}\n" +
            "Bloqueadas (aprox.): ${AdBlockVpnService.blockedQueries.get()}"
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
