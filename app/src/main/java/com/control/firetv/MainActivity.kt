package com.control.firetv

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.HapticFeedbackConstants
import android.view.Gravity
import android.view.View
import android.widget.*

@SuppressLint("MissingPermission")
class MainActivity : Activity() {
    private var hid: BluetoothHidDevice? = null
    private var tv: BluetoothDevice? = null
    private var pidiendo = false
    private lateinit var estado: TextView
    private val reloj = Handler(Looper.getMainLooper())
    private val adaptador by lazy { getSystemService(BluetoothManager::class.java).adapter }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        estado = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(0, 0, 0, dp(16)); text = "Sin conexión" }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(16))
        }
        raiz.addView(estado)
        raiz.addView(fila(boton("Hacer visible") { visible() }, boton("Conectar") { elegir() }))
        raiz.addView(fila(null, tecla("▲", 0x52), null))
        raiz.addView(fila(tecla("◀", 0x50), tecla("OK", 0x28), tecla("▶", 0x4F)))
        raiz.addView(fila(null, tecla("▼", 0x51), null))
        raiz.addView(fila(media("Atrás", 0x224), media("Inicio", 0x223), media("Menú", 0x40)))
        raiz.addView(fila(media("⏪", 0xB4), media("⏯", 0xCD), media("⏩", 0xB3)))
        raiz.addView(fila(media("Vol −", 0xEA), media("Silencio", 0xE2), media("Vol +", 0xE9)))
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#141A24")); addView(raiz) })
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 31) {
            val faltan = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
                .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (faltan.isNotEmpty()) {
                if (!pidiendo) { pidiendo = true; requestPermissions(faltan.toTypedArray(), 1) }
                return
            }
        }
        iniciar()
    }

    private fun iniciar() {
        val a = adaptador ?: return avisar("Este celular no tiene Bluetooth")
        if (!a.isEnabled) return avisar("Activa el Bluetooth y vuelve a la app")
        hid?.let { registrar(it); return }
        a.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(perfil: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                registrar(proxy)
            }
            override fun onServiceDisconnected(perfil: Int) { hid = null }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun registrar(h: BluetoothHidDevice) {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Control Fire TV", "Control remoto", "Control",
            BluetoothHidDevice.SUBCLASS1_KEYBOARD, DESCRIPTOR)
        h.registerApp(sdp, null, null, mainExecutor, object : BluetoothHidDevice.Callback() {
            override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    tv = device
                    avisar("Conectado a ${device.name}")
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    tv = null
                    avisar("Sin conexión")
                }
            }
        })
    }

    private fun visible() {
        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
    }

    private fun elegir() {
        val lista = adaptador?.bondedDevices?.toList().orEmpty()
        if (lista.isEmpty()) return avisar("Primero empareja el Fire TV")
        AlertDialog.Builder(this).setTitle("Elige tu Fire TV")
            .setItems(lista.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                if (hid?.connect(lista[i]) != true) avisar("No se pudo conectar")
            }.show()
    }

    private fun enviar(id: Int, pulsar: ByteArray) {
        val h = hid
        val d = tv
        if (h == null || d == null) return avisar("Conecta primero el Fire TV")
        h.sendReport(d, id, pulsar)
        reloj.postDelayed({ h.sendReport(d, id, ByteArray(pulsar.size)) }, 40)
    }

    private fun tecla(t: String, codigo: Int) =
        boton(t) { enviar(1, ByteArray(8).also { it[2] = codigo.toByte() }) }

    private fun media(t: String, uso: Int) =
        boton(t) { enviar(2, byteArrayOf(uso.toByte(), (uso shr 8).toByte())) }

    private fun boton(t: String, accion: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = if (t.length <= 2) 24f else 15f
        stateListAnimator = null
        setPadding(0, 0, 0, 0)
        val principal = t == "OK"
        setTextColor(Color.parseColor(if (principal) "#141A24" else "#FFFFFF"))
        val forma = GradientDrawable().apply {
            setColor(Color.parseColor(if (principal) "#FF9F1C" else "#2B3648"))
            cornerRadius = dp(if (principal) 36 else 18).toFloat()
        }
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#80FF9F1C")), forma, null)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            accion()
        }
    }

    private fun fila(vararg vistas: View?) = LinearLayout(this).apply {
        for (v in vistas) addView(v ?: Space(context),
            LinearLayout.LayoutParams(0, dp(72), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun avisar(t: String) { estado.text = t }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) iniciar()
        else avisar("Falta el permiso de dispositivos cercanos (actívalo en Ajustes)")
    }

    override fun onDestroy() {
        hid?.let { it.unregisterApp(); adaptador?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        super.onDestroy()
    }

    companion object {
        private val DESCRIPTOR = intArrayOf(
            // teclado (informe 1)
            0x05,0x01,0x09,0x06,0xA1,0x01,0x85,0x01,0x05,0x07,0x19,0xE0,0x29,0xE7,0x15,0x00,
            0x25,0x01,0x75,0x01,0x95,0x08,0x81,0x02,0x95,0x01,0x75,0x08,0x81,0x01,0x95,0x06,
            0x75,0x08,0x15,0x00,0x25,0x65,0x05,0x07,0x19,0x00,0x29,0x65,0x81,0x00,0xC0,
            // multimedia (informe 2)
            0x05,0x0C,0x09,0x01,0xA1,0x01,0x85,0x02,0x15,0x00,0x26,0xFF,0x03,0x19,0x00,0x2A,
            0xFF,0x03,0x75,0x10,0x95,0x01,0x81,0x00,0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
