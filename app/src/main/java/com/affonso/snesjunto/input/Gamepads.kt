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

/** [ignored]: desligado nas configurações por não ser um controle (ex.: leitor de digital que o Android anuncia como gamepad). */
data class Pad(val deviceId: Int, val name: String, val model: String, val ignored: Boolean = false)

/** Controles conectados e seus mapeamentos, guardados por modelo. */
class Gamepads(context: Context) : InputManager.InputDeviceListener {
    private val manager = context.getSystemService(InputManager::class.java)
    private val prefs = context.getSharedPreferences("controles", Context.MODE_PRIVATE)
    private val _connected = MutableStateFlow<List<Pad>>(emptyList())
    val connected: StateFlow<List<Pad>> = _connected
    private val use = PadUse()
    private val _inUse = MutableStateFlow(false)

    /** Se a pessoa está jogando com um controle; senão, os botões ficam na tela. */
    val inUse: StateFlow<Boolean> = _inUse
    private val _alwaysTouch = MutableStateFlow(prefs.getBoolean(ALWAYS_TOUCH, false))

    /** Mostra os botões na tela mesmo com um controle em uso. */
    val alwaysTouch: StateFlow<Boolean> = _alwaysTouch
    val mapper = GamepadMapper()
    private val triggers = Triggers()

    /** L2/R2 apertados ou soltos. Se a pessoa usou a tecla para um botão do SNES, vale o botão. */
    var onShortcut: (TriggerEvent) -> Unit = {}

    /** Chamado quando o controle em uso some; o jogo solo usa isso para pausar. */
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

    /** Liga ou desliga um controle nas configurações. */
    fun setIgnored(pad: Pad, ignored: Boolean) {
        prefs.edit().putBoolean(IGNORED + pad.model, ignored).apply()
        refresh()
        if (ignored) _connected.value.filter { it.model == pad.model }.forEach { drop(it.deviceId) }
    }

    fun setAlwaysTouch(on: Boolean) {
        prefs.edit().putBoolean(ALWAYS_TOUCH, on).apply()
        _alwaysTouch.value = on
    }

    private fun isIgnored(deviceId: Int) = _connected.value.any { it.deviceId == deviceId && it.ignored }

    /** A pessoa tocou na tela durante o jogo: os botões voltam. */
    fun onScreenTouch() { use.onTouch(); _inUse.value = false }

    private fun used(deviceId: Int) {
        if (_connected.value.any { it.deviceId == deviceId && !it.ignored }) { use.onInput(deviceId); _inUse.value = true }
    }

    /** Esquece um controle que saiu; devolve se era o que estava em uso. */
    private fun drop(deviceId: Int): Boolean {
        mapper.onDeviceRemoved(deviceId)
        triggers.clear()
        return use.onGone(deviceId).also { _inUse.value = use.inUse }
    }

    /** Acompanha L2/R2 também com o jogo pausado, para não perder quando são soltos. */
    fun trackKey(event: KeyEvent) {
        if (isIgnored(event.deviceId)) return
        if (event.repeatCount == 0) fire(event.deviceId, triggers.onKey(event.deviceId, event.keyCode, event.action == KeyEvent.ACTION_DOWN))
    }

    fun trackMotion(event: MotionEvent) {
        if (isIgnored(event.deviceId)) return
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE) return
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
        if (event.repeatCount > 0 || isIgnored(event.deviceId)) return GamepadMapper.DEFAULT.containsKey(event.keyCode)
        val down = event.action == KeyEvent.ACTION_DOWN
        return mapper.onKey(event.deviceId, event.keyCode, down).also { if (it && down) used(event.deviceId) }
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE) return false
        if (isIgnored(event.deviceId)) return true
        val moved = mapper.onAxis(
            event.deviceId, event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y),
            event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y),
        )
        if (moved) used(event.deviceId)
        return true
    }

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) {
        val wasInUse = drop(deviceId)
        refresh()
        if (wasInUse) onDisconnected()
    }

    private fun refresh() {
        val pads = manager.inputDeviceIds.toList().mapNotNull(manager::getInputDevice)
            .filter { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) }
            .map {
                val model = "${it.vendorId}:${it.productId}:${it.name}"
                Pad(it.id, it.name, model, prefs.getBoolean(IGNORED + model, isFingerprintReader(it.name)))
            }
        pads.forEach { mapper.setMapping(it.deviceId, mappingFor(it)) }
        _connected.value = pads
    }

    private companion object {
        const val IGNORED = "ignorar:"
        const val ALWAYS_TOUCH = "sempre_tela"
    }
}
