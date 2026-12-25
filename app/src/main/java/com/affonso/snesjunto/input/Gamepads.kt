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

data class Pad(val deviceId: Int, val name: String, val model: String)

/** Controles conectados e seus mapeamentos, guardados por modelo. */
class Gamepads(context: Context) : InputManager.InputDeviceListener {
    private val manager = context.getSystemService(InputManager::class.java)
    private val prefs = context.getSharedPreferences("controles", Context.MODE_PRIVATE)
    private val _connected = MutableStateFlow<List<Pad>>(emptyList())
    val connected: StateFlow<List<Pad>> = _connected
    val mapper = GamepadMapper()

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

    fun onKey(event: KeyEvent): Boolean {
        if (event.repeatCount > 0) return GamepadMapper.DEFAULT.containsKey(event.keyCode)
        return mapper.onKey(event.deviceId, event.keyCode, event.action == KeyEvent.ACTION_DOWN)
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE) return false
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
        val wasPad = _connected.value.any { it.deviceId == deviceId }
        refresh()
        if (wasPad) onDisconnected()
    }

    private fun refresh() {
        val pads = manager.inputDeviceIds.toList().mapNotNull(manager::getInputDevice)
            .filter { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) }
            .map { Pad(it.id, it.name, "${it.vendorId}:${it.productId}:${it.name}") }
        pads.forEach { mapper.setMapping(it.deviceId, mappingFor(it)) }
        _connected.value = pads
    }
}
