// From yehn00/ZeePlay.
package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal binder operations surface implemented by [ZeekrHvacBinderClient], extracted so
 * [ZeekrClimateBridge] can be unit-tested without Android IPC.
 */
internal interface ZeekrHvacBinderOps {
    var onConnectionChanged: ((Boolean) -> Unit)?
    fun bind(): Boolean
    fun unbind()
    fun isConnected(): Boolean
    fun getFunctionValue(functionId: Int): Int?
    fun getFunctionZoneValue(functionId: Int, zone: Int): Int?
    /** 0 active, 1 not active now, 2 not available, 3 error; null without an answer. */
    fun isFunctionZoneSupported(functionId: Int, zone: Int): Int? = null
    fun setFunctionValue(functionId: Int, value: Int): Boolean
    fun setFunctionZoneValue(functionId: Int, zone: Int, value: Int): Boolean
    fun getCustomizeFunctionZoneValue(functionId: Int, zone: Int): Float?
    fun setCustomizeFunctionZoneValue(functionId: Int, zone: Int, floatValue: Float): Boolean
    fun registerWatcher(functionId: Int, listener: ZeekrHvacBinderClient.HvacChangeListener): IBinder?
    fun unregisterWatcher(watcherBinder: IBinder): Boolean
}

/**
 * Zero-dependency direct Binder client for Zeekr's exported `ZeekrHavcService`.
 *
 * Requires `<package android:name="com.zeekr.carservice" />` in the manifest `<queries>` block.
 * All synchronous IPC calls must run off the main thread.
 */
internal class ZeekrHvacBinderClient(context: Context, private val target: Target = Target.HAVC) : ZeekrHvacBinderOps {
    /** The climate's service, and the one for every function of the car; both answer the same calls. */
    enum class Target(val service: String, val serviceName: String, val module: String, val readZoneFloat: String) {
        HAVC("com.zeekr.sdk.service.ZeekrHavcService", "havc", "havc", "getCustomizeFunctionZoneValue"), // upstream spelling
        CAR_FUNCTION("com.zeekr.sdk.service.ZeekrVehicleService", "vehicle", "CarFunction", "getCustomizeFunctionZonesValue"),
    }

    private val appContext = context.applicationContext ?: context
    @Volatile private var remoteBinder: IBinder? = null
    @Volatile private var bound = false

    override var onConnectionChanged: ((Boolean) -> Unit)? = null

    interface HvacChangeListener {
        fun onFunctionChanged(functionId: Int) {}
        fun onFunctionValueChanged(functionId: Int, zone: Int, value: Int) {}
        fun onSupportedStatusChanged(functionId: Int, zone: Int, status: Int) {}
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remoteBinder = service
            Log.i(TAG, "Connected to ZeekrHavcService")
            onConnectionChanged?.invoke(service != null)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteBinder = null
            Log.w(TAG, "ZeekrHavcService disconnected")
            onConnectionChanged?.invoke(false)
        }
    }

    /** Bind `com.zeekr.carservice/com.zeekr.sdk.service.ZeekrHavcService`. */
    override fun bind(): Boolean {
        if (bound) return true
        return try {
            val intent = Intent().setComponent(ComponentName(PKG_CAR_SERVICE, target.service))
            val ok = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            bound = ok
            if (!ok) {
                Log.w(TAG, "bindService(ZeekrHavcService) returned false; verify <queries> declares $PKG_CAR_SERVICE")
            }
            ok
        } catch (tr: Throwable) {
            Log.e(TAG, "bindService(ZeekrHavcService) failed: ${tr.message}", tr)
            false
        }
    }

    /** Unbind the service and clear the cached binder reference. */
    override fun unbind() {
        remoteBinder = null
        if (bound) {
            bound = false
            try {
                appContext.unbindService(connection)
            } catch (_: Throwable) {
            }
        }
    }

    override fun isConnected(): Boolean = remoteBinder?.isBinderAlive == true

    // ===================== 1. Support Queries =====================

    /** Returns: 0=active, 1=notactive, 2=notavailable, 3=error. */
    fun isFunctionSupported(functionId: Int): Int? {
        val data = callRaw("isFunctionSupported", Proto.encodeIntField1(functionId)) ?: return null
        return Proto.answerInt(data)
    }

    override fun isFunctionZoneSupported(functionId: Int, zone: Int): Int? {
        val param = Proto.encodeFunctionBean(functionId = functionId, zone = zone)
        val data = callRaw("isFunctionZoneSupported", param) ?: return null
        return Proto.answerInt(data)
    }

    // ===================== 2. Int / Enum Read & Write =====================

    override fun getFunctionValue(functionId: Int): Int? {
        val data = callRaw("getFunctionValue", Proto.encodeIntField1(functionId)) ?: return null
        return Proto.answerInt(data)
    }

    override fun getFunctionZoneValue(functionId: Int, zone: Int): Int? {
        val param = Proto.encodeFunctionBean(functionId = functionId, zone = zone)
        val data = callRaw("getFunctionZoneValue", param) ?: return null
        return Proto.answerInt(data)
    }

    override fun setFunctionValue(functionId: Int, value: Int): Boolean {
        val param = Proto.encodeFunctionBean(functionId = functionId, funcValue = value)
        val data = callRaw("setFunctionValue", param) ?: return false
        return Proto.decodeBoolField1(data) == true
    }

    override fun setFunctionZoneValue(functionId: Int, zone: Int, value: Int): Boolean {
        val param = Proto.encodeFunctionBean(functionId = functionId, zone = zone, funcValue = value)
        val data = callRaw("setFunctionZoneValue", param) ?: return false
        return Proto.decodeBoolField1(data) == true
    }

    // ===================== 3. Float Read & Write (Target Temperature C, etc.) =====================

    fun getCustomizeFunctionValue(functionId: Int): Float? {
        val data = callRaw("getCustomizeFunctionValue", Proto.encodeIntField1(functionId)) ?: return null
        return Proto.decodeFloatField1(data)
    }

    override fun getCustomizeFunctionZoneValue(functionId: Int, zone: Int): Float? {
        val param = Proto.encodeFunctionBean(functionId = functionId, zone = zone)
        val data = callRaw(target.readZoneFloat, param) ?: return null
        // A 0 is left out of the message: a closed window. No temperature is one.
        return if (data.isEmpty()) 0f else Proto.decodeFloatField1(data)
    }

    fun setCustomizeFunctionValue(functionId: Int, floatValue: Float): Boolean {
        val param = Proto.encodeFunctionBean(functionId = functionId, floatValue = floatValue)
        val data = callRaw("setCustomizeFunctionValue", param) ?: return false
        return Proto.decodeBoolField1(data) == true
    }

    override fun setCustomizeFunctionZoneValue(functionId: Int, zone: Int, floatValue: Float): Boolean {
        val param = Proto.encodeFunctionBean(functionId = functionId, zone = zone, floatValue = floatValue)
        val data = callRaw("setCustomizeFunctionZoneValue", param) ?: return false
        return Proto.decodeBoolField1(data) == true
    }

    // ===================== 4. Convenience Helpers =====================

    fun setDriverTempC(tempC: Float): Boolean =
        setCustomizeFunctionZoneValue(HVAC_FUNC_TEMP, ZONE_ROW_1_LEFT, tempC)

    fun getDriverTempC(): Float? =
        getCustomizeFunctionZoneValue(HVAC_FUNC_TEMP, ZONE_ROW_1_LEFT)

    fun setHvacPower(on: Boolean): Boolean =
        setFunctionZoneValue(HVAC_FUNC_POWER, ZONE_ALL, if (on) 1 else 0)

    /** Set front fan level (0=off, 1..9=fan speed levels). */
    fun setFrontFanLevel(level: Int): Boolean {
        val enumVal = when (level) {
            0 -> 0
            in 1..ZEEKR_FAN_MAX -> FAN_SPEED_LEVEL_1 + (level - 1)
            else -> return false
        }
        return setFunctionZoneValue(HVAC_FUNC_FAN_SPEED, ZONE_ROW_1_ALL, enumVal)
    }

    /** Set driver seat heating level (0=off, 1..3=low/medium/high). */
    fun setDriverSeatHeating(level: Int): Boolean {
        val enumVal = when (level) {
            0 -> 0
            in 1..ZEEKR_SEAT_HEATING_MAX -> SEAT_HEATING_LEVEL_1 + (level - 1)
            else -> return false
        }
        return setFunctionZoneValue(HVAC_FUNC_SEAT_HEATING, ZONE_ROW_1_LEFT, enumVal)
    }

    // ===================== 5. Change Watchers =====================

    /** Retain the returned [IBinder] and pass it to [unregisterWatcher] on cleanup. */
    override fun registerWatcher(functionId: Int, listener: HvacChangeListener): IBinder? {
        val watcherBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == INTERFACE_TRANSACTION) {
                    reply?.writeString(DESC_WATCHER)
                    return true
                }
                return try {
                    when (code) {
                        1 -> {
                            data.enforceInterface(DESC_WATCHER)
                            listener.onFunctionChanged(data.readInt())
                            true
                        }
                        2 -> {
                            data.enforceInterface(DESC_WATCHER)
                            listener.onFunctionValueChanged(data.readInt(), data.readInt(), data.readInt())
                            true
                        }
                        3 -> {
                            data.enforceInterface(DESC_WATCHER)
                            listener.onSupportedStatusChanged(data.readInt(), data.readInt(), data.readInt())
                            true
                        }
                        else -> super.onTransact(code, data, reply, flags)
                    }
                } catch (tr: Throwable) {
                    Log.w(TAG, "Watcher callback failed for code=$code: ${tr.message}")
                    false
                }
            }
        }
        val ret = asyncBinderCallRaw("registerFunctionValueWatcher", Proto.encodeIntField1(functionId), watcherBinder)
        return if (ret != null && Proto.decodeBoolField1(ret) == true) watcherBinder else null
    }

    override fun unregisterWatcher(watcherBinder: IBinder): Boolean {
        val ret = asyncBinderCallRaw("unregisterFunctionValueWatcher", null, watcherBinder)
        return ret != null && Proto.decodeBoolField1(ret) == true
    }

    // ===================== IZeekrSupportService Transactions =====================

    private fun callRaw(method: String, param: ByteArray?): ByteArray? =
        transactSupport(TX_CALL, method, param, null)

    private fun asyncBinderCallRaw(method: String, param: ByteArray?, cbBinder: IBinder): ByteArray? =
        transactSupport(TX_ASYNC_BINDER_CALL, method, param, cbBinder)

    private fun transactSupport(txCode: Int, method: String, param: ByteArray?, cbBinder: IBinder?): ByteArray? {
        val binder = remoteBinder ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESC_SUPPORT_SERVICE)
            // ZeekrPlatformMessage Parcelable (non-null flag 1).
            data.writeInt(1)
            data.writeString(target.serviceName) // mServiceName
            data.writeString(target.module) // mMoudleName (upstream spelling)
            data.writeString(method)   // mMethod
            data.writeByteArray(param) // mMethodParam
            data.writeByteArray(null)  // mAttachParam
            if (txCode == TX_ASYNC_BINDER_CALL) {
                data.writeStrongBinder(cbBinder)
            }
            if (!binder.transact(txCode, data, reply, 0)) return null
            reply.readException()
            payloadOf(reply)
        } catch (tr: Throwable) {
            Log.w(TAG, "ZeekrHavcService.$method failed: ${tr.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /**
     * Minimal zero-dependency Protobuf codec matching MsgSerializationUtil and FunctionBean.
     *
     * FunctionBean DEX alphabetical field numbers (ReflectiveCodec):
     * - 1 = floatValue (wire 5, fixed32)
     * - 2 = funcValue  (wire 0, varint)
     * - 3 = functionId (wire 0, varint)
     * - 4 = zone       (wire 0, varint)
     */
    internal object Proto {
        fun encodeIntField1(v: Int): ByteArray = ByteArrayOutputStream().apply {
            writeVarint(this, (1L shl 3) or 0L)
            writeVarint(this, v.toLong())
        }.toByteArray()

        fun encodeFunctionBean(
            functionId: Int,
            zone: Int = 0,
            funcValue: Int = 0,
            floatValue: Float = 0f,
        ): ByteArray = ByteArrayOutputStream().apply {
            if (floatValue != 0f) {
                writeVarint(this, (1L shl 3) or 5L)
                val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(floatValue).array()
                write(buf)
            }
            if (funcValue != 0) {
                writeVarint(this, (2L shl 3) or 0L)
                writeVarint(this, funcValue.toLong())
            }
            if (functionId != 0) {
                writeVarint(this, (3L shl 3) or 0L)
                writeVarint(this, functionId.toLong())
            }
            if (zone != 0) {
                writeVarint(this, (4L shl 3) or 0L)
                writeVarint(this, zone.toLong())
            }
        }.toByteArray()

        /** A 0 is left out of the message, which is then empty. */
        fun answerInt(bytes: ByteArray): Int? = if (bytes.isEmpty()) 0 else decodeIntField1(bytes)
        fun decodeIntField1(bytes: ByteArray): Int? = readFieldVarint(bytes, 1)?.toInt()
        fun decodeBoolField1(bytes: ByteArray): Boolean? = readFieldVarint(bytes, 1)?.let { it != 0L }

        fun decodeFloatField1(bytes: ByteArray): Float? = readFieldFloat(bytes, 1)

        fun readFieldFloat(bytes: ByteArray, targetField: Int): Float? {
            var pos = 0
            while (pos < bytes.size) {
                val (tag, next) = readVarint(bytes, pos) ?: return null
                pos = next
                val fieldNo = (tag ushr 3).toInt()
                when ((tag and 7L).toInt()) {
                    0 -> pos = readVarint(bytes, pos)?.second ?: return null
                    1 -> pos += 8
                    2 -> {
                        val (len, p2) = readVarint(bytes, pos) ?: return null
                        if (len < 0) return null
                        pos = p2 + len.toInt()
                    }
                    5 -> {
                        if (pos + 4 > bytes.size) return null
                        if (fieldNo == targetField) {
                            return ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.LITTLE_ENDIAN).float
                        }
                        pos += 4
                    }
                    else -> return null
                }
            }
            return null
        }

        fun readFieldVarint(bytes: ByteArray, targetField: Int): Long? {
            var pos = 0
            while (pos < bytes.size) {
                val (tag, next) = readVarint(bytes, pos) ?: return null
                pos = next
                val fieldNo = (tag ushr 3).toInt()
                when ((tag and 7L).toInt()) {
                    0 -> {
                        val (v, p2) = readVarint(bytes, pos) ?: return null
                        if (fieldNo == targetField) return v
                        pos = p2
                    }
                    1 -> pos += 8
                    2 -> {
                        val (len, p2) = readVarint(bytes, pos) ?: return null
                        if (len < 0) return null
                        pos = p2 + len.toInt()
                    }
                    5 -> pos += 4
                    else -> return null
                }
            }
            return null
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var rem = value
            while ((rem and -128L) != 0L) {
                out.write(((rem and 127L) or 128L).toInt())
                rem = rem ushr 7
            }
            out.write(rem.toInt())
        }

        private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
            var pos = start
            var res = 0L
            for (i in 0..9) {
                if (pos >= data.size) return null
                val b = data[pos++].toInt() and 0xFF
                res = res or ((b and 0x7F).toLong() shl (i * 7))
                if ((b and 0x80) == 0) return res to pos
            }
            return null
        }
    }

    companion object {
        private const val TAG = "ZeekrHvacBinder"

        /**
         * The answer's data, from a reply as ZeekrCarService writes it. ZeekrPlatformRetMessage: mCode, mMsg,
         * mAttachInfo and then mRetMsg as a parcelable, its class name first; ServiceRetMessage: mCode, mMsg, mData.
         * Without mAttachInfo and the name every answer was read as a failure, though the car had done as asked.
         */
        internal fun payloadOf(reply: Parcel): ByteArray? {
            if (reply.readInt() == 0) return null
            val outerCode = reply.readInt()
            reply.readString()
            reply.createByteArray()
            reply.readString() ?: return null
            val innerCode = reply.readInt()
            reply.readString()
            val payload = reply.createByteArray()
            return payload.takeIf { outerCode in OK_CODES && innerCode in OK_CODES }
        }

        private val OK_CODES = setOf(0, 200)
        private const val PKG_CAR_SERVICE = "com.zeekr.carservice"
        private const val DESC_SUPPORT_SERVICE = "com.zeekr.sdk.base.internal.IZeekrSupportService"
        private const val DESC_WATCHER = "com.zeekr.sdk.openapi.havc.IFunctionValueWatcher"
        private const val TX_CALL = 1
        private const val TX_ASYNC_BINDER_CALL = 3

        // IHvac function IDs
        const val HVAC_FUNC_POWER = 0x10010100
        const val HVAC_FUNC_AUTO = 0x10010200
        const val HVAC_FUNC_AC = 0x10010300
        const val HVAC_FUNC_AC_MAX = 0x10010400
        const val HVAC_FUNC_FAN_SPEED = 0x10020100
        /** The strength of the automatic fan, [AUTO_FAN_SPEED_LEVEL_1] and up. */
        const val HVAC_FUNC_AUTO_FAN_SETTING = 0x10020200
        const val HVAC_FUNC_CIRCULATION = 0x10030100
        /** The car has no zone for this one (AdaptService's function table); its defrost button is the next. */
        const val HVAC_FUNC_DEFROST_FRONT = 0x10040100
        const val HVAC_FUNC_DEFROST_FRONT_MAX = 0x10040200
        const val HVAC_FUNC_DEFROST_REAR = 0x10040300
        const val HVAC_FUNC_SEAT_VENTILATION = 0x10050100
        const val HVAC_FUNC_SEAT_HEATING = 0x10050200
        const val HVAC_FUNC_TEMP = 0x10060100
        const val HVAC_FUNC_TEMP_DUAL = 0x10060500
        const val HVAC_FUNC_BLOWING_MODE = 0x10070100
        const val HVAC_FUNC_STEERING_WHEEL_HEAT = 0x10090100

        // Enum base values & scale limits
        const val ZEEKR_FAN_MAX = 9
        const val ZEEKR_SEAT_HEATING_MAX = 3
        const val FAN_SPEED_LEVEL_1 = 268566785
        const val FAN_SPEED_LEVEL_AUTO = 268566794
        const val AUTO_FAN_SPEED_LEVEL_1 = 268567057
        /** AUTO_FAN_SETTING_*: how strong the fan may run on automatic. */
        const val AUTO_FAN_SILENT = 268567041
        const val AUTO_FAN_NORMAL = 268567042
        const val AUTO_FAN_HIGH = 268567043
        const val AUTO_FAN_QUIETER = 268567044
        const val AUTO_FAN_HIGHER = 268567045
        const val SEAT_HEATING_LEVEL_1 = 268763649
        const val SEAT_VENTILATION_LEVEL_1 = 268763393
        const val STEERING_WHEEL_HEAT_LEVEL_1 = 269025537
        const val BLOWING_MODE_FACE = 268894465
        const val BLOWING_MODE_LEG = 268894466
        const val BLOWING_MODE_FACE_AND_LEG = 268894467
        const val BLOWING_MODE_FRONT_WINDOW = 268894468
        const val BLOWING_MODE_FACE_AND_FRONT_WINDOW = 268894469
        const val BLOWING_MODE_LEG_AND_FRONT_WINDOW = 268894470
        const val BLOWING_MODE_ALL = 268894471
        const val BLOWING_MODE_AUTO_SWITCH = 268894472
        const val CIRCULATION_INNER = 268632321
        const val CIRCULATION_OUTSIDE = 268632322
        const val CIRCULATION_AUTO = 268632323

        // VehicleZone constants
        const val ZONE_ALL = Int.MIN_VALUE // 0x80000000
        const val ZONE_ROW_1_LEFT = 1
        const val ZONE_ROW_1_RIGHT = 4
        const val ZONE_ROW_1_ALL = 8
        const val ZONE_ROW_2_LEFT = 16
        const val ZONE_ROW_2_RIGHT = 64
        const val ZONE_ROW_2_ALL = 128
        /** A window, not a zone: for [HVAC_FUNC_DEFROST_REAR], where [ZONE_ALL] is the mirrors. */
        const val WINDOW_REAR_WINDSHIELD = 2
    }
}
