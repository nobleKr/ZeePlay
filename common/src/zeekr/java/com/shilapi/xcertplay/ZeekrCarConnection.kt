package com.shilapi.xcertplay

import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import java.lang.reflect.Proxy

// From yehn00/ZeePlay (ZeekrVehicleTelemetryPipeline.kt): the connection to `android.car.Car` by reflection.

private const val CAR_WAIT_TIMEOUT_MS = 1_500L
internal const val SENSOR_RATE_NORMAL = 3

/** Result of 3-tier reflective `android.car.Car.createCar(...)` lookup. */
internal data class CreatedCar(val car: Any, val needsConnect: Boolean)

/**
 * 3-tier `android.car.Car` creation:
 * 1. `createCar(Context, Handler, long, CarServiceLifecycleListener)` with `null, 1500L`
 * 2. `createCar(Context)`
 * 3. `createCar(Context, ServiceConnection)`
 */
internal fun createCarThreeTier(
    context: Context,
    connection: ServiceConnection,
    onLifecycleChanged: (car: Any, ready: Boolean) -> Unit,
): CreatedCar? {
    val carCls = Class.forName("android.car.Car")
    try {
        val listenerCls = Class.forName("android.car.Car\$CarServiceLifecycleListener")
        val create4 = carCls.getMethod(
            "createCar",
            Context::class.java,
            Handler::class.java,
            Long::class.javaPrimitiveType,
            listenerCls,
        )
        val proxy = Proxy.newProxyInstance(listenerCls.classLoader, arrayOf(listenerCls)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.firstOrNull()
                "toString" -> "ZeekrCarLifecycleListener"
                "onLifecycleChanged" -> {
                    val carObj = args?.getOrNull(0)
                    val ready = args?.getOrNull(1) as? Boolean ?: false
                    if (carObj != null) onLifecycleChanged(carObj, ready)
                    null
                }
                else -> null
            }
        }
        val car = create4.invoke(null, context, null, CAR_WAIT_TIMEOUT_MS, proxy)
        if (car != null) return CreatedCar(car, needsConnect = false)
    } catch (_: Throwable) {
        // Fall through to 1-arg / 2-arg createCar.
    }
    try {
        val car = carCls.getMethod("createCar", Context::class.java).invoke(null, context)
        if (car != null) return CreatedCar(car, needsConnect = false)
    } catch (_: Throwable) {
        // Fall through to legacy 2-arg createCar.
    }
    val car = carCls.getMethod("createCar", Context::class.java, ServiceConnection::class.java)
        .invoke(null, context, connection) ?: return null
    return CreatedCar(car, needsConnect = true)
}

internal fun isCarConnected(car: Any): Boolean = try {
    car.javaClass.getMethod("isConnected").invoke(car) == true
} catch (_: Throwable) {
    false
}

internal fun connectCarIfNeeded(created: CreatedCar): Boolean {
    if (isCarConnected(created.car)) return true
    if (created.needsConnect) {
        try {
            created.car.javaClass.getMethod("connect").invoke(created.car)
        } catch (_: NoSuchMethodException) {
            // Firmware without explicit connect().
        }
    }
    return isCarConnected(created.car)
}

internal fun registerSensorListeners(
    manager: Any,
    supportedIds: Set<Int>,
    candidateIds: Collection<Int>,
    rate: Int = SENSOR_RATE_NORMAL,
): Pair<Any?, Set<Int>> {
    val listenerType = try {
        Class.forName("android.car.hardware.CarSensorManager\$OnSensorChangedListener")
    } catch (_: Throwable) {
        return null to emptySet()
    }
    val observer = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "ZeekrReadOnlyVehicleObserver"
            else -> null
        }
    }
    val register = manager.javaClass.methods.firstOrNull { m ->
        m.name == "registerListener" && m.parameterTypes.size == 3 &&
            m.parameterTypes[0].isInstance(observer) &&
            m.parameterTypes[1] == Int::class.javaPrimitiveType &&
            m.parameterTypes[2] == Int::class.javaPrimitiveType
    } ?: return null to emptySet()
    val registered = LinkedHashSet<Int>()
    for (id in candidateIds) {
        if (id !in supportedIds) continue
        val accepted = runCatching { register.invoke(manager, observer, id, rate) == true }.getOrDefault(false)
        if (accepted) registered += id
    }
    return observer to registered
}

/**
 * Prefers two-arg `unregisterListener(listener, sensorId)` per registered sensor ID and falls
 * back to one-arg `unregisterListener(listener)` only when the two-arg overload is absent.
 * Returns `true` when the two-arg overload was selected.
 */
internal fun unregisterSensorListener(
    manager: Any,
    listener: Any,
    registeredIds: Collection<Int>,
): Boolean {
    val twoArg = manager.javaClass.methods.firstOrNull { m ->
        m.name == "unregisterListener" && m.parameterTypes.size == 2 &&
            m.parameterTypes[0].isInstance(listener) &&
            m.parameterTypes[1] == Int::class.javaPrimitiveType
    }
    if (twoArg != null) {
        for (id in registeredIds) {
            runCatching { twoArg.invoke(manager, listener, id) }
        }
        return true
    }
    val oneArg = manager.javaClass.methods.firstOrNull { m ->
        m.name == "unregisterListener" && m.parameterTypes.size == 1 &&
            m.parameterTypes[0].isInstance(listener)
    }
    if (oneArg != null) {
        runCatching { oneArg.invoke(manager, listener) }
    }
    return false
}
