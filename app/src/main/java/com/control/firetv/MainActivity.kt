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
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo

@SuppressLint("MissingPermission")
class MainActivity : Activity() {
    private var hid: BluetoothHidDevice? = null
    private var tv: BluetoothDevice? = null
    private var pidiendo = false
    private lateinit var estado: TextView
    @Volatile private var wifi: ControlWifi? = null
    private var par: Emparejamiento? = null
    private var enPantalla = false
    private lateinit var pantalla: ScrollView
    private var inicioX = 0f
    private var inicioY = 0f
    private val red = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val datos by lazy { getPreferences(MODE_PRIVATE) }
    private val reloj = Handler(Looper.getMainLooper())
    private val adaptador by lazy { getSystemService(BluetoothManager::class.java).adapter }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        construir("Sin conexión")
    }

    // Fondo, botones y texto de cada tema.
    private val colores: IntArray
        get() = TEMAS[datos.getInt("tema", 0) % TEMAS.size].map { Color.parseColor(it) }.toIntArray()

    private fun construir(mensaje: String) {
        estado = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER; setTextColor(colores[2]); setPadding(0, 0, 0, dp(16)); text = mensaje }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(16))
        }
        val tema = boton("Cambiar tema") {
            datos.edit().putInt("tema", (datos.getInt("tema", 0) + 1) % TEMAS.size).apply()
            construir(estado.text.toString())
        }.apply { textSize = 12f; minHeight = 0; minimumHeight = 0; setPadding(dp(12), 0, dp(12), 0) }
        raiz.addView(tema, LinearLayout.LayoutParams(-2, dp(36)).apply { gravity = Gravity.END })
        raiz.addView(estado)
        raiz.addView(fila(boton("Hacer visible") { visible() }, boton("Conectar") { elegir() }))
        raiz.addView(fila(boton("Wifi (Android TV)") { pedirIp() }, boton("Encender (wifi)") { porWifi(26) }))
        raiz.addView(fila(null, tecla("▲", 0x52), null))
        raiz.addView(fila(tecla("◀", 0x50), tecla("OK", 0x28), tecla("▶", 0x4F)))
        raiz.addView(fila(null, tecla("▼", 0x51), null))
        raiz.addView(fila(media("Atrás", 0x224), media("Inicio", 0x223), media("Menú", 0x40)))
        raiz.addView(fila(media("⏪", 0xB4), media("⏯", 0xCD), media("⏩", 0xB3)))
        raiz.addView(fila(media("Vol −", 0xEA), media("Silencio", 0xE2), media("Vol +", 0xE9)))
        raiz.addView(fila(boton("Panel táctil ↓") { panelTactil() }, boton("⌨ Teclado ↑") { teclado() }))
        pantalla = ScrollView(this).apply { setBackgroundColor(colores[0]); addView(raiz) }
        setContentView(pantalla)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) { inicioX = e.x; inicioY = e.y }
        if (e.action == MotionEvent.ACTION_UP) {
            val subida = inicioY - e.y
            if (subida > dp(120) && subida > 2 * Math.abs(e.x - inicioX) && !pantalla.canScrollVertically(1)) {
                e.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(e)
                teclado()
                return true
            }
        }
        if (e.action == MotionEvent.ACTION_UP) {
            val bajada = e.y - inicioY
            if (bajada > dp(120) && bajada > 2 * Math.abs(e.x - inicioX) && !pantalla.canScrollVertically(-1)) {
                e.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(e)
                panelTactil()
                return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun panelTactil() {
        val dialogo = android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar)
        var x = 0f
        var y = 0f
        var movido = false
        var ultimo = 0L
        val zona = TextView(this).apply {
            text = "Desliza para moverte\nToca para OK"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(colores[2])
            background = GradientDrawable().apply {
                setColor(colores[1])
                cornerRadius = dp(24).toFloat()
            }
        }
        zona.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; movido = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - x
                    val dy = e.y - y
                    if (maxOf(Math.abs(dx), Math.abs(dy)) > dp(45) && e.eventTime - ultimo > 90) {
                        flecha(if (Math.abs(dx) > Math.abs(dy)) { if (dx > 0) 0x4F else 0x50 }
                            else { if (dy > 0) 0x51 else 0x52 }, v)
                        x = e.x; y = e.y; movido = true; ultimo = e.eventTime
                    }
                }
                MotionEvent.ACTION_UP -> if (!movido) flecha(0x28, v)
            }
            true
        }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colores[0])
            setPadding(dp(16), dp(32), dp(16), dp(16))
        }
        raiz.addView(zona, LinearLayout.LayoutParams(-1, 0, 1f))
        raiz.addView(fila(media("Atrás", 0x224), media("Inicio", 0x223), boton("Cerrar") { dialogo.dismiss() }))
        dialogo.setContentView(raiz)
        dialogo.show()
    }

    private fun flecha(codigo: Int, v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        enviar(1, ByteArray(8).also { it[2] = codigo.toByte() })
    }

    private fun limpiar(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
        .filter { it in 'a'..'z' || it in '0'..'9' || it in " .,-" }

    private fun teclado() {
        var enviado = ""
        val campo = EditText(this).apply {
            hint = "Escribe lo que quieres buscar"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        campo.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                val nuevo = limpiar(s.toString())
                val igual = enviado.commonPrefixWith(nuevo).length
                repeat(enviado.length - igual) { escribir('\b') }
                nuevo.substring(igual).forEach { escribir(it) }
                enviado = nuevo
            }
        })
        val dialogo = AlertDialog.Builder(this).setTitle("Teclado").setView(campo)
            .setPositiveButton("Buscar") { _, _ -> escribir('\n') }
            .setNegativeButton("Cerrar", null).create()
        campo.setOnEditorActionListener { _, _, _ -> escribir('\n'); dialogo.dismiss(); true }
        dialogo.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialogo.show()
        campo.requestFocus()
    }

    // Envía un carácter, en orden, por wifi o Bluetooth.
    private fun escribir(c: Char) {
        if (datos.getBoolean("usarWifi", false)) {
            porWifi(when (c) {
                in 'a'..'z' -> 29 + (c - 'a')
                in '0'..'9' -> 7 + (c - '0')
                ' ' -> 62
                '.' -> 56
                ',' -> 55
                '-' -> 69
                '\b' -> 67
                else -> 66
            })
            enRed { Thread.sleep(30) }
            return
        }
        val h = hid
        val d = tv
        if (h == null || d == null) return avisar("Conecta primero la TV")
        val codigo = when (c) {
            in 'a'..'z' -> 0x04 + (c - 'a')
            in '1'..'9' -> 0x1E + (c - '1')
            '0' -> 0x27
            ' ' -> 0x2C
            '.' -> 0x37
            ',' -> 0x36
            '-' -> 0x2D
            '\b' -> 0x2A
            else -> 0x28
        }
        red.execute {
            h.sendReport(d, 1, ByteArray(8).also { it[2] = codigo.toByte() })
            Thread.sleep(20)
            h.sendReport(d, 1, ByteArray(8))
            Thread.sleep(20)
        }
    }

    override fun onResume() {
        super.onResume()
        enPantalla = true
        val ip = datos.getString("ip", null)
        if (wifi == null && ip != null && datos.getBoolean("usarWifi", false)) conectarWifi(ip)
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
            "Control TV", "Control remoto", "Control",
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
        if (lista.isEmpty()) return avisar("Primero empareja la TV")
        AlertDialog.Builder(this).setTitle("Elige tu TV")
            .setItems(lista.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                wifi?.cerrar()
                wifi = null
                datos.edit().putBoolean("usarWifi", false).apply()
                if (hid?.connect(lista[i]) != true) avisar("No se pudo conectar")
            }.show()
    }

    private fun enviar(id: Int, pulsar: ByteArray) {
        if (datos.getBoolean("usarWifi", false)) {
            val uso = if (id == 1) pulsar[2].toInt() else
                (pulsar[0].toInt() and 255) or ((pulsar[1].toInt() and 255) shl 8)
            TECLAS_WIFI[uso]?.let { porWifi(it) }
            return
        }
        val h = hid
        val d = tv
        if (h == null || d == null) return avisar("Conecta primero la TV")
        h.sendReport(d, id, pulsar)
        reloj.postDelayed({ h.sendReport(d, id, ByteArray(pulsar.size)) }, 40)
    }

    private fun enRed(accion: () -> Unit) = red.execute {
        try { accion() } catch (e: Exception) { runOnUiThread { avisar("Error: ${e.message}") } }
    }

    private fun pedirIp() {
        val campo = EditText(this).apply {
            hint = "Ejemplo: 192.168.1.20"
            setText(datos.getString("ip", ""))
        }
        AlertDialog.Builder(this).setTitle("IP de la TV").setView(campo)
            .setPositiveButton("Emparejar") { _, _ -> emparejar(campo.text.toString().trim()) }
            .setNeutralButton("Conectar") { _, _ -> conectarWifi(campo.text.toString().trim()) }
            .show()
    }

    private fun emparejar(ip: String) {
        avisar("Buscando la TV…")
        enRed {
            val e = Emparejamiento(ip)
            e.iniciar()
            par = e
            runOnUiThread { pedirCodigo(ip) }
        }
    }

    private fun pedirCodigo(ip: String) {
        val campo = EditText(this)
        AlertDialog.Builder(this).setTitle("Código que muestra la TV").setView(campo)
            .setCancelable(false)
            .setPositiveButton("Aceptar") { _, _ ->
                val codigo = campo.text.toString().trim()
                enRed {
                    val h = par!!.terminar(codigo)
                    datos.edit().putString("tv_$ip", h).apply()
                    runOnUiThread { conectarWifi(ip) }
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun conectarWifi(ip: String) {
        if (datos.getString("tv_$ip", null) == null) return avisar("Primero toca Emparejar")
        datos.edit().putString("ip", ip).putBoolean("usarWifi", true).apply()
        avisar("Conectando…")
        enRed { abrir(ip) }
    }

    // Se llama solo desde el hilo de red.
    private fun abrir(ip: String): ControlWifi {
        wifi?.cerrar()
        wifi = null
        val nuevo = ControlWifi(ip, datos.getString("tv_$ip", "")!!) { cerrado, motivo ->
            runOnUiThread {
                if (wifi === cerrado) {
                    wifi = null
                    avisar("Reconectando… ($motivo)")
                    reloj.postDelayed({
                        if (enPantalla && wifi == null && datos.getBoolean("usarWifi", false)) conectarWifi(ip)
                    }, 1500)
                }
            }
        }
        wifi = nuevo
        runOnUiThread { avisar("Conectado por wifi a $ip") }
        return nuevo
    }

    private fun porWifi(codigo: Int) {
        val ip = datos.getString("ip", null) ?: return avisar("Conecta primero por wifi")
        enRed {
            try { (wifi ?: abrir(ip)).tecla(codigo) }
            catch (e: java.io.IOException) { abrir(ip).tecla(codigo) }
        }
    }

    override fun onPause() {
        enPantalla = false
        super.onPause()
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
        setTextColor(if (principal) Color.parseColor("#141A24") else colores[2])
        val forma = GradientDrawable().apply {
            setColor(if (principal) Color.parseColor("#FF9F1C") else colores[1])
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
        wifi?.cerrar()
        super.onDestroy()
    }

    companion object {
        private val TEMAS = listOf(
            listOf("#141A24", "#2B3648", "#FFFFFF"),  // oscuro
            listOf("#F2F4F7", "#D8DEE9", "#141A24"),  // claro
            listOf("#000000", "#14361F", "#7CFF9B"))  // negro y verde
        private val TECLAS_WIFI = mapOf(
            0x52 to 19, 0x51 to 20, 0x50 to 21, 0x4F to 22, 0x28 to 23,
            0x224 to 4, 0x223 to 3, 0x40 to 82, 0xB4 to 89, 0xCD to 85, 0xB3 to 90,
            0xEA to 25, 0xE2 to 164, 0xE9 to 24)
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
