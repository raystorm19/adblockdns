package com.example.adblockdns

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/**
 * Arranca la proteccion al encender el telefono (o tras actualizar la app),
 * siempre que el usuario la hubiera dejado activada y el permiso de VPN ya este concedido.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (!AdBlockVpnService.isEnabled(context)) return
                // Si devuelve algo, falta el permiso de VPN: no se puede arrancar sin pantalla
                if (VpnService.prepare(context) != null) return
                context.startService(
                    Intent(context, AdBlockVpnService::class.java)
                        .setAction(AdBlockVpnService.ACTION_START)
                )
            }
        }
    }
}
