package cl.elboomlicanray.tvlauncher.data.helper

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.InputDevice
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class RemoteDeviceBattery(
    val id: String,
    val name: String,
    val percent: Int?,
    val isCharging: Boolean = false,
    val source: String = ""
)

data class RemoteBatteryStatus(
    val devices: List<RemoteDeviceBattery> = emptyList(),
    val primaryPercent: Int? = null,
    val primaryName: String = "",
    val isLowBattery: Boolean = false,
    val missingBluetoothPermission: Boolean = false
)

/**
 * Monitor de nivel de batería de controles remotos y mandos Bluetooth conectados en Android TV.
 * Combina 3 fuentes reales según versión y hardware:
 * 1. `InputDevice.getBatteryState()` (Android 12+ / API 31+): no requiere permiso Bluetooth adicional.
 * 2. `BluetoothDevice` HID/vinculados (`getBatteryLevel()` + broadcast `BATTERY_LEVEL_CHANGED`).
 * 3. Servicio GATT BLE Battery (`0x180F` / `0x2A19`) para controles BLE modernos que no exponen getBatteryLevel().
 */
object RemoteBatteryMonitor {

    private const val TAG = "RemoteBatteryMonitor"
    private const val ACTION_BT_BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

    private val BATTERY_SERVICE_UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val BATTERY_LEVEL_CHAR_UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    private val cachedLevelsByKey = ConcurrentHashMap<String, Int>()
    private val gattAttemptTimestamp = ConcurrentHashMap<String, Long>()
    private val gattUpdateSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun isRelevantInputController(device: InputDevice): Boolean {
        if (device.isVirtual) return false
        val sources = device.sources
        val hasNavOrController =
            (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
                (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD ||
                (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (!hasNavOrController) return false
        val nameLower = device.name.orEmpty().lowercase()
        val looksInternal = nameLower.contains("gpio") ||
            nameLower.contains("pwrkey") ||
            nameLower.contains("cec") ||
            nameLower.contains("virtual")
        return device.isExternal || !looksInternal
    }

    @SuppressLint("MissingPermission")
    fun readConnectedRemotes(context: Context): RemoteBatteryStatus {
        val resultMap = LinkedHashMap<String, RemoteDeviceBattery>()
        var missingBtPerm = false

        // 1. InputDevice.getBatteryState() en Android 12+ (API 31+)
        try {
            val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            if (inputManager != null) {
                for (id in inputManager.inputDeviceIds) {
                    val dev = inputManager.getInputDevice(id) ?: continue
                    if (!isRelevantInputController(dev)) continue
                    val devName = dev.name?.trim().orEmpty().ifBlank { "Control Remoto" }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val bState = dev.batteryState
                        if (bState.isPresent && bState.capacity in 0f..1f) {
                            val pct = (bState.capacity * 100f).roundToInt().coerceIn(0, 100)
                            val charging = bState.status == android.hardware.BatteryState.STATUS_CHARGING
                            resultMap[devName.lowercase()] = RemoteDeviceBattery(
                                id = "input_$id",
                                name = devName,
                                percent = pct,
                                isCharging = charging,
                                source = "InputDevice"
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Error leyendo InputDevice battery: ${t.message}")
        }

        // 2. BluetoothDevice vinculados + conectados
        if (!hasBluetoothPermission(context)) {
            missingBtPerm = true
        } else {
            try {
                val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter? = btManager?.adapter
                val gattConnectedAddresses = try {
                    btManager?.getConnectedDevices(BluetoothProfile.GATT)?.map { it.address }?.toSet() ?: emptySet()
                } catch (_: Throwable) {
                    emptySet()
                }

                val bonded = adapter?.bondedDevices.orEmpty()
                for (bt in bonded) {
                    val isConnected = isBluetoothDeviceConnected(bt) || gattConnectedAddresses.contains(bt.address)
                    if (!isConnected) continue

                    val name = bt.name?.trim().orEmpty().ifBlank { "Control Bluetooth" }
                    val key = name.lowercase()
                    val existing = resultMap[key]

                    // 2a. Reflection getBatteryLevel() o cache de broadcast
                    var pct = readBluetoothBatteryReflection(bt)
                        ?: cachedLevelsByKey[bt.address]
                        ?: existing?.percent

                    // 2b. Si BLE conectado no devolvió batería aún, intentar lectura GATT 0x180F una vez cada 60s
                    if (pct == null &&
                        (bt.type == BluetoothDevice.DEVICE_TYPE_LE || bt.type == BluetoothDevice.DEVICE_TYPE_DUAL)
                    ) {
                        val lastTry = gattAttemptTimestamp[bt.address] ?: 0L
                        if (System.currentTimeMillis() - lastTry > 60_000L) {
                            gattAttemptTimestamp[bt.address] = System.currentTimeMillis()
                            queryBleGattBattery(context, bt)
                        }
                    }

                    resultMap[key] = RemoteDeviceBattery(
                        id = bt.address,
                        name = name,
                        percent = pct,
                        isCharging = existing?.isCharging ?: false,
                        source = if (pct != null) "Bluetooth" else "Conectado"
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Error leyendo batería Bluetooth: ${t.message}")
            }
        }

        val devices = resultMap.values.sortedWith(
            compareBy<RemoteDeviceBattery> { it.percent == null }
                .thenBy { it.percent ?: 101 }
        )
        val primary = devices.firstOrNull { it.percent != null } ?: devices.firstOrNull()
        val pct = primary?.percent

        return RemoteBatteryStatus(
            devices = devices,
            primaryPercent = pct,
            primaryName = primary?.name.orEmpty(),
            isLowBattery = pct != null && pct <= 20,
            missingBluetoothPermission = missingBtPerm && pct == null
        )
    }

    private fun isBluetoothDeviceConnected(device: BluetoothDevice): Boolean {
        return try {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun readBluetoothBatteryReflection(device: BluetoothDevice): Int? {
        return try {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val level = (method.invoke(device) as? Int) ?: -1
            if (level in 0..100) level else null
        } catch (_: Throwable) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun queryBleGattBattery(context: Context, device: BluetoothDevice) {
        try {
            device.connectGatt(context.applicationContext, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        try {
                            gatt.discoverServices()
                        } catch (_: Throwable) {
                            closeSafely(gatt)
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        closeSafely(gatt)
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        closeSafely(gatt)
                        return
                    }
                    val charac = gatt.getService(BATTERY_SERVICE_UUID)?.getCharacteristic(BATTERY_LEVEL_CHAR_UUID)
                    if (charac != null) {
                        @Suppress("DEPRECATION")
                        if (!gatt.readCharacteristic(charac)) {
                            closeSafely(gatt)
                        }
                    } else {
                        closeSafely(gatt)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int
                ) {
                    if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == BATTERY_LEVEL_CHAR_UUID) {
                        @Suppress("DEPRECATION")
                        val bytes = characteristic.value
                        if (bytes != null && bytes.isNotEmpty()) {
                            val pct = (bytes[0].toInt() and 0xFF).coerceIn(0, 100)
                            cachedLevelsByKey[device.address] = pct
                            gattUpdateSignals.tryEmit(Unit)
                        }
                    }
                    closeSafely(gatt)
                }

                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int
                ) {
                    if (status == BluetoothGatt.GATT_SUCCESS &&
                        characteristic.uuid == BATTERY_LEVEL_CHAR_UUID &&
                        value.isNotEmpty()
                    ) {
                        val pct = (value[0].toInt() and 0xFF).coerceIn(0, 100)
                        cachedLevelsByKey[device.address] = pct
                        gattUpdateSignals.tryEmit(Unit)
                    }
                    closeSafely(gatt)
                }

                private fun closeSafely(gatt: BluetoothGatt) {
                    try { gatt.disconnect() } catch (_: Throwable) {}
                    try { gatt.close() } catch (_: Throwable) {}
                }
            })
        } catch (_: Throwable) {}
    }

    fun observeRemoteBattery(context: Context): Flow<RemoteBatteryStatus> = callbackFlow {
        val appContext = context.applicationContext
        trySend(readConnectedRemotes(appContext))

        val handler = Handler(Looper.getMainLooper())
        val inputManager = appContext.getSystemService(Context.INPUT_SERVICE) as? InputManager

        val inputListener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                trySend(readConnectedRemotes(appContext))
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                trySend(readConnectedRemotes(appContext))
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                trySend(readConnectedRemotes(appContext))
            }
        }
        try {
            inputManager?.registerInputDeviceListener(inputListener, handler)
        } catch (_: Throwable) {}

        val btReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                if (intent.action == ACTION_BT_BATTERY_CHANGED && dev != null) {
                    val lvl = intent.getIntExtra(EXTRA_BT_BATTERY_LEVEL, -1)
                    if (lvl in 0..100) {
                        cachedLevelsByKey[dev.address] = lvl
                    }
                }
                trySend(readConnectedRemotes(appContext))
            }
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_BT_BATTERY_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(btReceiver, filter)
            }
        } catch (_: Throwable) {}

        val gattCollector = launch {
            gattUpdateSignals.collect {
                trySend(readConnectedRemotes(appContext))
            }
        }

        val poller = launch {
            while (isActive) {
                delay(30_000L)
                trySend(readConnectedRemotes(appContext))
            }
        }

        awaitClose {
            gattCollector.cancel()
            poller.cancel()
            try { inputManager?.unregisterInputDeviceListener(inputListener) } catch (_: Throwable) {}
            try { appContext.unregisterReceiver(btReceiver) } catch (_: Throwable) {}
        }
    }
}
