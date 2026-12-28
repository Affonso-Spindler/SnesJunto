package com.affonso.snesjunto.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [ignored]: a pessoa disse que o aparelho não é um controle (ex.: leitor de digital que o Android anuncia como gamepad). */
data class Pad(val deviceId: Int, val name: String, val model: String, val ignored: Boolean = false)

/** Controles conectados e seus mapeamentos, guardados por modelo. */
class Gamepads(context: Context) : InputManager.InputDeviceListener {
    private val manager = context.getSystemService(InputManager::class.java)
    private val prefs = context.getSharedPreferences("controles", Context.MODE_PRIVATE)
    private val _connected = MutableStateFlow<List<Pad>>(emptyList())
    val connected: StateFlow<List<Pad>> = _connected
    private val _detected = MutableStateFlow<List<Pad>>(emptyList())
    /** Tudo que o Android anuncia como gamepad, inclusive os ignorados. */
    val detected: StateFlow<List<Pad>> = _detected
    private val _alwaysTouch = MutableStateFlow(prefs.getBoolean(ALWAYS_TOUCH, false))
    /** Mostra o controle na tela mesmo com um controle físico conectado. */
    val alwaysTouch: StateFlow<Boolean> = _alwaysTouch
    private var ignoredIds = emptySet<Int>()
    val mapper = GamepadMapper()
    private val triggers = Triggers()

    /** L2/R2 apertados ou soltos. Se a pessoa usou a tecla para um botão do SNES, vale o botão. */
    var onShortcut: (TriggerEvent) -> Unit = {}

    /** Chamado quando um controle some; o jogo solo usa isso para pausar. */
    var onDisconnected: () -> Unit = {}

    init {
        manager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun close() = manager.unregisterInputDeviceListener(this)

    fun mappingFor(pad: Pad) = prefs.getString(pad.model, null)?.let(PadMapping::parse) ?: GamepadMapper.DEFAULT

    fun saveMapping(pad: Pad, mapping: Map<Int, Int>) {
        prefs.edit().putString(pad.model, PadMapping.format(mapping)).apply()
        refresh()
    }

    fun setIgnored(pad: Pad, ignored: Boolean) {
        prefs.edit().putBoolean(IGNORE + pad.model, ignored).apply()
        if (ignored) mapper.onDeviceRemoved(pad.deviceId)
        refresh()
    }

    fun setAlwaysTouch(on: Boolean) {
        prefs.edit().putBoolean(ALWAYS_TOUCH, on).apply()
        _alwaysTouch.value = on
    }

    /** Acompanha L2/R2 também com o jogo pausado, para não perder quando são soltos. */
    fun trackKey(event: KeyEvent) {
        if (event.repeatCount == 0 && event.deviceId !in ignoredIds) fire(event.deviceId, triggers.onKey(event.deviceId, event.keyCode, event.action == KeyEvent.ACTION_DOWN))
    }

    fun trackMotion(event: MotionEvent) {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE || event.deviceId in ignoredIds) return
        fire(event.deviceId, triggers.onAxes(
            event.deviceId,
            maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)),
            maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)),
        ))
    }

    private fun fire(deviceId: Int, events: List<TriggerEvent>) {
        if (events.isEmpty()) return
        val mapping = _connected.value.firstOrNull { it.deviceId == deviceId }?.let(::mappingFor).orEmpty()
        events.filter { it.shortcut.keyCode !in mapping }.forEach(onShortcut)
    }

    /** Solta tudo, inclusive L2/R2; usar quando o app perde os eventos. */
    fun reset() { mapper.releaseAll(); triggers.clear() }

    fun onKey(event: KeyEvent): Boolean {
        if (event.deviceId in ignoredIds) return false
        if (event.repeatCount > 0) return GamepadMapper.DEFAULT.containsKey(event.keyCode)
        return mapper.onKey(event.deviceId, event.keyCode, event.action == KeyEvent.ACTION_DOWN)
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE || event.deviceId in ignoredIds) return false
        mapper.onAxis(
            event.deviceId, event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y),
            event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y),
        )
        return true
    }

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) {
        mapper.onDeviceRemoved(deviceId)
        triggers.clear()
        val wasPad = _connected.value.any { it.deviceId == deviceId }
        refresh()
        if (wasPad) onDisconnected()
    }

    private fun refresh() {
        val pads = manager.inputDeviceIds.toList().mapNotNull(manager::getInputDevice)
            .filter { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) }
            .map { val model = "${it.vendorId}:${it.productId}:${it.name}"; Pad(it.id, it.name, model, prefs.getBoolean(IGNORE + model, isFingerprint(it.name))) }
        val usable = pads.filter { !it.ignored }
        usable.forEach { mapper.setMapping(it.deviceId, mappingFor(it)) }
        ignoredIds = pads.filter { it.ignored }.map { it.deviceId }.toSet()
        _detected.value = pads
        _connected.value = usable
    }

    companion object {
        private const val IGNORE = "ignorar:"
        private const val ALWAYS_TOUCH = "sempre_tela"

        /** Leitores de digital (uinput-goodix, uinput-fpc…) se anunciam como gamepad em alguns aparelhos, como os Xiaomi. */
        fun isFingerprint(name: String) = name.startsWith("uinput-", ignoreCase = true)
    }
}
