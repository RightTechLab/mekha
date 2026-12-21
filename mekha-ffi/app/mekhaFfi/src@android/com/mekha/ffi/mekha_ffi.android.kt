

@file:Suppress("RemoveRedundantBackticks")

package com.mekha.ffi

// Common helper code.
//
// Ideally this would live in a separate .kt file where it can be unittested etc
// in isolation, and perhaps even published as a re-useable package.
//
// However, it's important that the details of how this helper code works (e.g. the
// way that different builtin types are passed across the FFI) exactly match what's
// expected by the Rust code on the other side of the interface. In practice right
// now that means coming from the exact some version of `uniffi` that was used to
// compile the Rust component. The easiest way to ensure this is to bundle the Kotlin
// helpers directly inline like we're doing here.

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import android.os.Build
import androidx.annotation.RequiresApi


internal typealias Pointer = com.sun.jna.Pointer
internal val NullPointer: Pointer? = com.sun.jna.Pointer.NULL
internal fun Pointer.toLong(): Long = Pointer.nativeValue(this)
internal fun kotlin.Long.toPointer() = com.sun.jna.Pointer(this)


@kotlin.jvm.JvmInline
public value class ByteBuffer(private val inner: java.nio.ByteBuffer) {
    init {
        inner.order(java.nio.ByteOrder.BIG_ENDIAN)
    }

    public fun internal(): java.nio.ByteBuffer = inner

    public fun limit(): Int = inner.limit()

    public fun position(): Int = inner.position()

    public fun hasRemaining(): Boolean = inner.hasRemaining()

    public fun get(): Byte = inner.get()

    public fun get(bytesToRead: Int): ByteArray = ByteArray(bytesToRead).apply(inner::get)

    public fun getShort(): Short = inner.getShort()

    public fun getInt(): Int = inner.getInt()

    public fun getLong(): Long = inner.getLong()

    public fun getFloat(): Float = inner.getFloat()

    public fun getDouble(): Double = inner.getDouble()

    public fun put(value: Byte) {
        inner.put(value)
    }

    public fun put(src: ByteArray) {
        inner.put(src)
    }

    public fun putShort(value: Short) {
        inner.putShort(value)
    }

    public fun putInt(value: Int) {
        inner.putInt(value)
    }

    public fun putLong(value: Long) {
        inner.putLong(value)
    }

    public fun putFloat(value: Float) {
        inner.putFloat(value)
    }

    public fun putDouble(value: Double) {
        inner.putDouble(value)
    }
}
public fun RustBuffer.setValue(array: RustBufferByValue) {
    this.data = array.data
    this.len = array.len
    this.capacity = array.capacity
}

internal object RustBufferHelper {
    internal fun allocValue(size: ULong = 0UL): RustBufferByValue = uniffiRustCall { status ->
        // Note: need to convert the size to a `Long` value to make this work with JVM.
        UniffiLib.ffi_mekha_ffi_rustbuffer_alloc(size.toLong(), status)
    }.also {
        if(it.data == null) {
            throw RuntimeException("RustBuffer.alloc() returned null data pointer (size=${size})")
        }
    }

    internal fun free(buf: RustBufferByValue) = uniffiRustCall { status ->
        UniffiLib.ffi_mekha_ffi_rustbuffer_free(buf, status)
    }
}

@Structure.FieldOrder("capacity", "len", "data")
public open class RustBufferStruct(
    // Note: `capacity` and `len` are actually `ULong` values, but JVM only supports signed values.
    // When dealing with these fields, make sure to call `toULong()`.
    @JvmField public var capacity: Long,
    @JvmField public var len: Long,
    @JvmField public var data: Pointer?,
) : Structure() {
    public constructor(): this(0.toLong(), 0.toLong(), null)

    public class ByValue(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByValue {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }

    /**
     * The equivalent of the `*mut RustBuffer` type.
     * Required for callbacks taking in an out pointer.
     *
     * Size is the sum of all values in the struct.
     */
    public class ByReference(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByReference {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }
}

public typealias RustBuffer = RustBufferStruct
public typealias RustBufferByValue = RustBufferStruct.ByValue

internal fun RustBuffer.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

internal fun RustBufferByValue.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

// This is a helper for safely passing byte references into the rust code.
// It's not actually used at the moment, because there aren't many things that you
// can take a direct pointer to in the JVM, and if we're going to copy something
// then we might as well copy it into a `RustBuffer`. But it's here for API
// completeness.

@Structure.FieldOrder("len", "data")
internal open class ForeignBytesStruct : Structure() {
    @JvmField var len: Int = 0
    @JvmField var data: Pointer? = null

    internal class ByValue : ForeignBytes(), Structure.ByValue
}
internal typealias ForeignBytes = ForeignBytesStruct
internal typealias ForeignBytesByValue = ForeignBytesStruct.ByValue

public interface FfiConverter<KotlinType, FfiType> {
    // Convert an FFI type to a Kotlin type
    public fun lift(value: FfiType): KotlinType

    // Convert an Kotlin type to an FFI type
    public fun lower(value: KotlinType): FfiType

    // Read a Kotlin type from a `ByteBuffer`
    public fun read(buf: ByteBuffer): KotlinType

    // Calculate bytes to allocate when creating a `RustBuffer`
    //
    // This must return at least as many bytes as the write() function will
    // write. It can return more bytes than needed, for example when writing
    // Strings we can't know the exact bytes needed until we the UTF-8
    // encoding, so we pessimistically allocate the largest size possible (3
    // bytes per codepoint).  Allocating extra bytes is not really a big deal
    // because the `RustBuffer` is short-lived.
    public fun allocationSize(value: KotlinType): ULong

    // Write a Kotlin type to a `ByteBuffer`
    public fun write(value: KotlinType, buf: ByteBuffer)

    // Lower a value into a `RustBuffer`
    //
    // This method lowers a value into a `RustBuffer` rather than the normal
    // FfiType.  It's used by the callback interface code.  Callback interface
    // returns are always serialized into a `RustBuffer` regardless of their
    // normal FFI type.
    public fun lowerIntoRustBuffer(value: KotlinType): RustBufferByValue {
        val rbuf = RustBufferHelper.allocValue(allocationSize(value))
        val bbuf = rbuf.asByteBuffer()!!
        write(value, bbuf)
        return RustBufferByValue(
            capacity = rbuf.capacity,
            len = bbuf.position().toLong(),
            data = rbuf.data,
        )
    }

    // Lift a value from a `RustBuffer`.
    //
    // This here mostly because of the symmetry with `lowerIntoRustBuffer()`.
    // It's currently only used by the `FfiConverterRustBuffer` class below.
    public fun liftFromRustBuffer(rbuf: RustBufferByValue): KotlinType {
        val byteBuf = rbuf.asByteBuffer()!!
        try {
           val item = read(byteBuf)
           if (byteBuf.hasRemaining()) {
               throw RuntimeException("junk remaining in buffer after lifting, something is very wrong!!")
           }
           return item
        } finally {
            RustBufferHelper.free(rbuf)
        }
    }
}

// FfiConverter that uses `RustBuffer` as the FfiType
public interface FfiConverterRustBuffer<KotlinType>: FfiConverter<KotlinType, RustBufferByValue> {
    override fun lift(value: RustBufferByValue): KotlinType = liftFromRustBuffer(value)
    override fun lower(value: KotlinType): RustBufferByValue = lowerIntoRustBuffer(value)
}

internal const val UNIFFI_CALL_SUCCESS = 0.toByte()
internal const val UNIFFI_CALL_ERROR = 1.toByte()
internal const val UNIFFI_CALL_UNEXPECTED_ERROR = 2.toByte()

// Default Implementations
internal fun UniffiRustCallStatus.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatus.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatus.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

internal fun UniffiRustCallStatusByValue.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatusByValue.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatusByValue.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

// Each top-level error class has a companion object that can lift the error from the call status's rust buffer
public interface UniffiRustCallStatusErrorHandler<E> {
    public fun lift(errorBuf: RustBufferByValue): E
}

// Helpers for calling Rust
// In practice we usually need to be synchronized to call this safely, so it doesn't
// synchronize itself

// Call a rust function that returns a Result<>.  Pass in the Error class companion that corresponds to the Err
internal inline fun <U, E: kotlin.Exception> uniffiRustCallWithError(errorHandler: UniffiRustCallStatusErrorHandler<E>, crossinline callback: (UniffiRustCallStatus) -> U): U {
    return UniffiRustCallStatusHelper.withReference() { status ->
        val returnValue = callback(status)
        uniffiCheckCallStatus(errorHandler, status)
        returnValue
    }
}

// Check `status` and throw an error if the call wasn't successful
internal fun<E: kotlin.Exception> uniffiCheckCallStatus(errorHandler: UniffiRustCallStatusErrorHandler<E>, status: UniffiRustCallStatus) {
    if (status.isSuccess()) {
        return
    } else if (status.isError()) {
        throw errorHandler.lift(status.errorBuf)
    } else if (status.isPanic()) {
        // when the rust code sees a panic, it tries to construct a rustbuffer
        // with the message.  but if that code panics, then it just sends back
        // an empty buffer.
        if (status.errorBuf.len > 0) {
            throw InternalException(FfiConverterString.lift(status.errorBuf))
        } else {
            throw InternalException("Rust panic")
        }
    } else {
        throw InternalException("Unknown rust call status: $status.code")
    }
}

// UniffiRustCallStatusErrorHandler implementation for times when we don't expect a CALL_ERROR
public object UniffiNullRustCallStatusErrorHandler: UniffiRustCallStatusErrorHandler<InternalException> {
    override fun lift(errorBuf: RustBufferByValue): InternalException {
        RustBufferHelper.free(errorBuf)
        return InternalException("Unexpected CALL_ERROR")
    }
}

// Call a rust function that returns a plain value
internal inline fun <U> uniffiRustCall(crossinline callback: (UniffiRustCallStatus) -> U): U {
    return uniffiRustCallWithError(UniffiNullRustCallStatusErrorHandler, callback)
}

internal inline fun<T> uniffiTraitInterfaceCall(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
        callStatus.errorBuf = FfiConverterString.lower(e.toString())
    }
}

internal inline fun<T, reified E: Throwable> uniffiTraitInterfaceCallWithError(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
    lowerError: (E) -> RustBufferByValue
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        if (e is E) {
            callStatus.code = UNIFFI_CALL_ERROR
            callStatus.errorBuf = lowerError(e)
        } else {
            callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
            callStatus.errorBuf = FfiConverterString.lower(e.toString())
        }
    }
}

@Structure.FieldOrder("code", "errorBuf")
internal open class UniffiRustCallStatusStruct(
    @JvmField public var code: Byte,
    @JvmField public var errorBuf: RustBufferByValue,
) : Structure() {
    internal constructor(): this(0.toByte(), RustBufferByValue())

    internal class ByValue(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByValue {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
    internal class ByReference(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByReference {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
}

internal typealias UniffiRustCallStatus = UniffiRustCallStatusStruct.ByReference
internal typealias UniffiRustCallStatusByValue = UniffiRustCallStatusStruct.ByValue

internal object UniffiRustCallStatusHelper {
    internal fun allocValue() = UniffiRustCallStatusByValue()
    internal fun <U> withReference(block: (UniffiRustCallStatus) -> U): U {
        val status = UniffiRustCallStatus()
        return block(status)
    }
}

internal class UniffiHandleMap<T: Any> {
    private val map = java.util.concurrent.ConcurrentHashMap<Long, T>()
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    internal val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    internal fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        map[handle] = obj
        return handle
    }

    // Get an object from the handle map
    internal fun get(handle: Long): T {
        return map[handle] ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    internal fun remove(handle: Long): T {
        return map.remove(handle) ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }
}

internal typealias ByteByReference = com.sun.jna.ptr.ByteByReference
internal typealias DoubleByReference = com.sun.jna.ptr.DoubleByReference
internal typealias FloatByReference = com.sun.jna.ptr.FloatByReference
internal typealias IntByReference = com.sun.jna.ptr.IntByReference
internal typealias LongByReference = com.sun.jna.ptr.LongByReference
internal typealias PointerByReference = com.sun.jna.ptr.PointerByReference
internal typealias ShortByReference = com.sun.jna.ptr.ShortByReference

// Contains loading, initialization code,
// and the FFI Function declarations in a com.sun.jna.Library.

// Define FFI callback types
internal interface UniffiRustFutureContinuationCallback: com.sun.jna.Callback {
    public fun callback(`data`: Long,`pollResult`: Byte,)
}
internal interface UniffiForeignFutureFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
@Structure.FieldOrder("handle", "free")
internal open class UniffiForeignFutureStruct(
    @JvmField public var `handle`: Long,
    @JvmField public var `free`: UniffiForeignFutureFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `handle` = 0.toLong(),
        
        `free` = null,
        
    )

    internal class UniffiByValue(
        `handle`: Long,
        `free`: UniffiForeignFutureFree?,
    ): UniffiForeignFuture(`handle`,`free`,), Structure.ByValue
}

internal typealias UniffiForeignFuture = UniffiForeignFutureStruct

internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFuture) {
    `handle` = other.`handle`
    `free` = other.`free`
}
internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFutureUniffiByValue) {
    `handle` = other.`handle`
    `free` = other.`free`
}

internal typealias UniffiForeignFutureUniffiByValue = UniffiForeignFutureStruct.UniffiByValue
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU8Struct(
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU8 = UniffiForeignFutureStructU8Struct

internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU8UniffiByValue = UniffiForeignFutureStructU8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU8: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI8Struct(
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI8 = UniffiForeignFutureStructI8Struct

internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI8UniffiByValue = UniffiForeignFutureStructI8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI8: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU16 = UniffiForeignFutureStructU16Struct

internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU16UniffiByValue = UniffiForeignFutureStructU16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU16: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI16 = UniffiForeignFutureStructI16Struct

internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI16UniffiByValue = UniffiForeignFutureStructI16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI16: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU32 = UniffiForeignFutureStructU32Struct

internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU32UniffiByValue = UniffiForeignFutureStructU32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI32 = UniffiForeignFutureStructI32Struct

internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI32UniffiByValue = UniffiForeignFutureStructI32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU64 = UniffiForeignFutureStructU64Struct

internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU64UniffiByValue = UniffiForeignFutureStructU64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI64 = UniffiForeignFutureStructI64Struct

internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI64UniffiByValue = UniffiForeignFutureStructI64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF32Struct(
    @JvmField public var `returnValue`: Float,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.0f,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Float,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF32 = UniffiForeignFutureStructF32Struct

internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF32UniffiByValue = UniffiForeignFutureStructF32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF32: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF64Struct(
    @JvmField public var `returnValue`: Double,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = 0.0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Double,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF64 = UniffiForeignFutureStructF64Struct

internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF64UniffiByValue = UniffiForeignFutureStructF64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF64: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructPointerStruct(
    @JvmField public var `returnValue`: Pointer?,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = NullPointer,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Pointer?,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructPointer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructPointer = UniffiForeignFutureStructPointerStruct

internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointerUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructPointerUniffiByValue = UniffiForeignFutureStructPointerStruct.UniffiByValue
internal interface UniffiForeignFutureCompletePointer: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructPointerUniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructRustBufferStruct(
    @JvmField public var `returnValue`: RustBufferByValue,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `returnValue` = RustBufferHelper.allocValue(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: RustBufferByValue,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructRustBuffer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructRustBuffer = UniffiForeignFutureStructRustBufferStruct

internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBuffer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBufferUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructRustBufferUniffiByValue = UniffiForeignFutureStructRustBufferStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteRustBuffer: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructRustBufferUniffiByValue,)
}
@Structure.FieldOrder("callStatus")
internal open class UniffiForeignFutureStructVoidStruct(
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructVoid(`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructVoid = UniffiForeignFutureStructVoidStruct

internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoid) {
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoidUniffiByValue) {
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructVoidUniffiByValue = UniffiForeignFutureStructVoidStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteVoid: com.sun.jna.Callback {
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructVoidUniffiByValue,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod0: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`value`: RustBufferByValue,`uniffiOutReturn`: Pointer,uniffiCallStatus: UniffiRustCallStatus,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod1: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,)
}
internal interface UniffiCallbackInterfaceSecretStoreMethod2: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`key`: RustBufferByValue,`uniffiOutReturn`: Pointer,uniffiCallStatus: UniffiRustCallStatus,)
}
@Structure.FieldOrder("put", "get", "remove", "uniffiFree")
internal open class UniffiVTableCallbackInterfaceSecretStoreStruct(
    @JvmField public var `put`: UniffiCallbackInterfaceSecretStoreMethod0?,
    @JvmField public var `get`: UniffiCallbackInterfaceSecretStoreMethod1?,
    @JvmField public var `remove`: UniffiCallbackInterfaceSecretStoreMethod2?,
    @JvmField public var `uniffiFree`: UniffiCallbackInterfaceFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
        `put` = null,
        
        `get` = null,
        
        `remove` = null,
        
        `uniffiFree` = null,
        
    )

    internal class UniffiByValue(
        `put`: UniffiCallbackInterfaceSecretStoreMethod0?,
        `get`: UniffiCallbackInterfaceSecretStoreMethod1?,
        `remove`: UniffiCallbackInterfaceSecretStoreMethod2?,
        `uniffiFree`: UniffiCallbackInterfaceFree?,
    ): UniffiVTableCallbackInterfaceSecretStore(`put`,`get`,`remove`,`uniffiFree`,), Structure.ByValue
}

internal typealias UniffiVTableCallbackInterfaceSecretStore = UniffiVTableCallbackInterfaceSecretStoreStruct

internal fun UniffiVTableCallbackInterfaceSecretStore.uniffiSetValue(other: UniffiVTableCallbackInterfaceSecretStore) {
    `put` = other.`put`
    `get` = other.`get`
    `remove` = other.`remove`
    `uniffiFree` = other.`uniffiFree`
}
internal fun UniffiVTableCallbackInterfaceSecretStore.uniffiSetValue(other: UniffiVTableCallbackInterfaceSecretStoreUniffiByValue) {
    `put` = other.`put`
    `get` = other.`get`
    `remove` = other.`remove`
    `uniffiFree` = other.`uniffiFree`
}

internal typealias UniffiVTableCallbackInterfaceSecretStoreUniffiByValue = UniffiVTableCallbackInterfaceSecretStoreStruct.UniffiByValue













































































































































































































@Synchronized
private fun findLibraryName(componentName: String): String {
    val libOverride = System.getProperty("uniffi.component.$componentName.libraryOverride")
    if (libOverride != null) {
        return libOverride
    }
    return "mekha_ffi"
}

// For large crates we prevent `MethodTooLargeException` (see #2340)
// N.B. the name of the extension is very misleading, since it is 
// rather `InterfaceTooLargeException`, caused by too many methods 
// in the interface for large crates.
//
// By splitting the otherwise huge interface into two parts
// * UniffiLib 
// * IntegrityCheckingUniffiLib (this)
// we allow for ~2x as many methods in the UniffiLib interface.
// 
// The `ffi_uniffi_contract_version` method and all checksum methods are put 
// into `IntegrityCheckingUniffiLib` and these methods are called only once,
// when the library is loaded.
internal object IntegrityCheckingUniffiLib : Library {
    init {
        Native.register(IntegrityCheckingUniffiLib::class.java, findLibraryName("mekha_ffi"))
        uniffiCheckContractApiVersion()
        uniffiCheckApiChecksums()
    }

    private fun uniffiCheckContractApiVersion() {
        // Get the bindings contract version from our ComponentInterface
        val bindingsContractVersion = 29
        // Get the scaffolding contract version by calling the into the dylib
        val scaffoldingContractVersion = ffi_mekha_ffi_uniffi_contract_version()
        if (bindingsContractVersion != scaffoldingContractVersion) {
            throw RuntimeException("UniFFI contract version mismatch: try cleaning and rebuilding your project")
        }
    }
    private fun uniffiCheckApiChecksums() {
        if (uniffi_mekha_ffi_checksum_func_check_lightning_address() != 38819.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_clear_crash_report() != 6277.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_crash_issue_url() != 51276.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_install_panic_hook() != 44712.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_panic_for_test() != 1392.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_parse_baht() != 31406.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_pending_crash_report() != 17795.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_qr_code() != 22506.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_read_text_file() != 22492.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_record_crash() != 60445.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_func_write_text_file() != 50292.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_secretstore_put() != 54392.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_secretstore_get() != 5201.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_secretstore_remove() != 39171.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_add_amount_to_cart() != 57911.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_add_menu_to_cart() != 21044.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_add_staff() != 29446.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_adopt_old_app() != 15217.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_archive_menu() != 52097.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_audit() != 45793.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_auto_backup() != 19053.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_back_to_cart() != 9060.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_backup_now() != 6038.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_backups() != 28679.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_bill() != 31752.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_cancel_payment() != 37552.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_cart() != 14358.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_categories() != 37806.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_confirm_payment() != 24647.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_dashboard() != 50192.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_delete_category() != 57571.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_export_menu_json() != 28065.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_history() != 24930.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_import_menu_json() != 40220.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_lightning_report_csv() != 61877.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_lightning_report_html() != 54505.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_menu_options() != 52492.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_menus() != 61457.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_menus_on_sale() != 43787.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_needs_first_owner() != 42843.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_open_bills() != 6247.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_open_lightning() != 41702.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_open_promptpay() != 40169.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_pay_cash() != 17880.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_receipt_html() != 50437.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_rename_staff() != 50308.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_reorder_categories() != 15519.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_reset_staff_pin() != 47978.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_restore() != 61423.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_save_category() != 21402.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_save_menu() != 24449.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_save_settings() != 52258.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_available() != 48785.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_bill_discount() != 48392.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_cart_quantity() != 44554.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_first_owner_pin() != 29063.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_menu_photo_if() != 53465.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_split() != 27397.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_staff_active() != 927.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_set_theme() != 3252.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_settings() != 54894.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_staff() != 26901.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_start_checkout() != 53656.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_tables() != 63935.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_theme() != 64176.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_transactions_csv() != 44389.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_unlock() != 27366.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_void_bill() != 6939.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_watch_lightning() != 10803.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_method_shop_wipe_all() != 25266.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_mekha_ffi_checksum_constructor_shop_open() != 4944.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
    }

    // Integrity check functions only
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_check_lightning_address(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_clear_crash_report(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_crash_issue_url(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_install_panic_hook(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_panic_for_test(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_parse_baht(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_pending_crash_report(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_qr_code(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_read_text_file(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_record_crash(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_func_write_text_file(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_secretstore_put(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_secretstore_get(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_secretstore_remove(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_add_amount_to_cart(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_add_menu_to_cart(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_add_staff(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_adopt_old_app(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_archive_menu(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_audit(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_auto_backup(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_back_to_cart(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_backup_now(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_backups(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_bill(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_cancel_payment(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_cart(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_categories(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_confirm_payment(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_dashboard(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_delete_category(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_export_menu_json(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_history(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_import_menu_json(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_lightning_report_csv(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_lightning_report_html(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_menu_options(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_menus(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_menus_on_sale(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_needs_first_owner(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_open_bills(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_open_lightning(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_open_promptpay(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_pay_cash(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_receipt_html(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_rename_staff(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_reorder_categories(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_reset_staff_pin(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_restore(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_save_category(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_save_menu(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_save_settings(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_available(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_bill_discount(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_cart_quantity(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_first_owner_pin(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_menu_photo_if(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_split(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_staff_active(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_set_theme(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_settings(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_staff(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_start_checkout(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_tables(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_theme(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_transactions_csv(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_unlock(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_void_bill(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_watch_lightning(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_method_shop_wipe_all(
    ): Short
    @JvmStatic
    external fun uniffi_mekha_ffi_checksum_constructor_shop_open(
    ): Short
    @JvmStatic
    external fun ffi_mekha_ffi_uniffi_contract_version(
    ): Int
}

// A JNA Library to expose the extern-C FFI definitions.
// This is an implementation detail which will be called internally by the public API.
internal object UniffiLib : Library {

    init {
        IntegrityCheckingUniffiLib
        Native.register(UniffiLib::class.java, findLibraryName("mekha_ffi"))
        // No need to check the contract version and checksums, since 
        // we already did that with `IntegrityCheckingUniffiLib` above.
        uniffiCallbackInterfaceSecretStore.register(this)
    }
    // The Cleaner for the whole library
    internal val CLEANER: UniffiCleaner by lazy {
        UniffiCleaner.create()
    }
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_clone_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_free_secretstore(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_init_callback_vtable_secretstore(
        `vtable`: UniffiVTableCallbackInterfaceSecretStore,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_secretstore_put(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        `value`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_secretstore_get(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_secretstore_remove(
        `ptr`: Pointer?,
        `key`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_clone_shop(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_free_shop(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_constructor_shop_open(
        `path`: RustBufferByValue,
        `secrets`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_add_amount_to_cart(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `amountSatang`: Long,
        `note`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_add_menu_to_cart(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `menuId`: RustBufferByValue,
        `optionIds`: RustBufferByValue,
        `quantity`: Int,
        `note`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_add_staff(
        `ptr`: Pointer?,
        `owner`: RustBufferByValue,
        `name`: RustBufferByValue,
        `role`: RustBufferByValue,
        `pin`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_adopt_old_app(
        `ptr`: Pointer?,
        `old`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_archive_menu(
        `ptr`: Pointer?,
        `menuId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_audit(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_auto_backup(
        `ptr`: Pointer?,
        `dir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_back_to_cart(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_backup_now(
        `ptr`: Pointer?,
        `dir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_backups(
        `ptr`: Pointer?,
        `dir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_bill(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_cancel_payment(
        `ptr`: Pointer?,
        `paymentId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_cart(
        `ptr`: Pointer?,
        `tableId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_categories(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_confirm_payment(
        `ptr`: Pointer?,
        `paymentId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_dashboard(
        `ptr`: Pointer?,
        `period`: RustBufferByValue,
        `methods`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_delete_category(
        `ptr`: Pointer?,
        `categoryId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_export_menu_json(
        `ptr`: Pointer?,
        `withTables`: Byte,
        `exportedAt`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_history(
        `ptr`: Pointer?,
        `period`: RustBufferByValue,
        `methods`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        `includeVoided`: Byte,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_import_menu_json(
        `ptr`: Pointer?,
        `json`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_lightning_report_csv(
        `ptr`: Pointer?,
        `period`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_lightning_report_html(
        `ptr`: Pointer?,
        `period`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_menu_options(
        `ptr`: Pointer?,
        `menuId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_menus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_menus_on_sale(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_needs_first_owner(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_open_bills(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_open_lightning(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `target`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_open_promptpay(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `target`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_pay_cash(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `target`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_receipt_html(
        `ptr`: Pointer?,
        `paymentId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_rename_staff(
        `ptr`: Pointer?,
        `owner`: RustBufferByValue,
        `staffId`: RustBufferByValue,
        `name`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_reorder_categories(
        `ptr`: Pointer?,
        `ids`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_reset_staff_pin(
        `ptr`: Pointer?,
        `owner`: RustBufferByValue,
        `staffId`: RustBufferByValue,
        `pin`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_restore(
        `ptr`: Pointer?,
        `path`: RustBufferByValue,
        `backupDir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_save_category(
        `ptr`: Pointer?,
        `category`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_save_menu(
        `ptr`: Pointer?,
        `menu`: RustBufferByValue,
        `groups`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_save_settings(
        `ptr`: Pointer?,
        `s`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_available(
        `ptr`: Pointer?,
        `menuId`: RustBufferByValue,
        `available`: Byte,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_bill_discount(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `discount`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_cart_quantity(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `lineId`: RustBufferByValue,
        `quantity`: Int,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_first_owner_pin(
        `ptr`: Pointer?,
        `pin`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_menu_photo_if(
        `ptr`: Pointer?,
        `menuId`: RustBufferByValue,
        `expected`: RustBufferByValue,
        `photo`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_split(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `split`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_staff_active(
        `ptr`: Pointer?,
        `owner`: RustBufferByValue,
        `staffId`: RustBufferByValue,
        `active`: Byte,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_set_theme(
        `ptr`: Pointer?,
        `theme`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_settings(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_staff(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_start_checkout(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_tables(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_theme(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_transactions_csv(
        `ptr`: Pointer?,
        `period`: RustBufferByValue,
        `methods`: RustBufferByValue,
        `cashier`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_unlock(
        `ptr`: Pointer?,
        `staffId`: RustBufferByValue,
        `pin`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_void_bill(
        `ptr`: Pointer?,
        `orderId`: RustBufferByValue,
        `reason`: RustBufferByValue,
        `by`: RustBufferByValue,
        `ownerPin`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_watch_lightning(
        `ptr`: Pointer?,
        `paymentId`: RustBufferByValue,
        `waitMs`: Int,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_method_shop_wipe_all(
        `ptr`: Pointer?,
        `owner`: RustBufferByValue,
        `backupDir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_check_lightning_address(
        `address`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_clear_crash_report(
        `dir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_crash_issue_url(
        `report`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_install_panic_hook(
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_panic_for_test(
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_parse_baht(
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_pending_crash_report(
        `dir`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_qr_code(
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_read_text_file(
        `path`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_record_crash(
        `dir`: RustBufferByValue,
        `context`: RustBufferByValue,
        `trace`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_mekha_ffi_fn_func_write_text_file(
        `path`: RustBufferByValue,
        `text`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_mekha_ffi_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_mekha_ffi_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_cancel_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_free_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_mekha_ffi_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
}

public fun uniffiEnsureInitialized() {
    UniffiLib
}

// Public interface members begin here.

internal const val IDX_CALLBACK_FREE = 0
// Callback return codes
internal const val UNIFFI_CALLBACK_SUCCESS = 0
internal const val UNIFFI_CALLBACK_ERROR = 1
internal const val UNIFFI_CALLBACK_UNEXPECTED_ERROR = 2

public abstract class FfiConverterCallbackInterface<CallbackInterface: Any>: FfiConverter<CallbackInterface, Long> {
    internal val handleMap = UniffiHandleMap<CallbackInterface>()

    internal fun drop(handle: Long) {
        handleMap.remove(handle)
    }

    override fun lift(value: Long): CallbackInterface {
        return handleMap.get(value)
    }

    override fun read(buf: ByteBuffer): CallbackInterface = lift(buf.getLong())

    override fun lower(value: CallbackInterface): Long = handleMap.insert(value)

    override fun allocationSize(value: CallbackInterface): ULong = 8UL

    override fun write(value: CallbackInterface, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}
// The cleaner interface for Object finalization code to run.
// This is the entry point to any implementation that we're using.
//
// The cleaner registers disposables and returns cleanables, so now we are
// defining a `UniffiCleaner` with a `UniffiClenaer.Cleanable` to abstract the
// different implementations available at compile time.
public interface UniffiCleaner {
    public interface Cleanable {
        public fun clean()
    }

    public fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable

    public companion object
}
// The fallback Jna cleaner, which is available for both Android, and the JVM.
private class UniffiJnaCleaner : UniffiCleaner {
    private val cleaner = com.sun.jna.internal.Cleaner.getCleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        UniffiJnaCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

private class UniffiJnaCleanable(
    private val cleanable: com.sun.jna.internal.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private class UniffiCleanerAction(private val disposable: Disposable): Runnable {
    override fun run() {
        disposable.destroy()
    }
}

// The SystemCleaner, available from API Level 33.
// Some API Level 33 OSes do not support using it, so we require API Level 34.
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleaner : UniffiCleaner {
    private val cleaner = android.system.SystemCleaner.cleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        AndroidSystemCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleanable(
    private val cleanable: java.lang.ref.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        try {
            return AndroidSystemCleaner()
        } catch (_: IllegalAccessError) {
            // (For Compose preview) Fallback to UniffiJnaCleaner if AndroidSystemCleaner is
            // unavailable, even for API level 34 or higher.
        }
    }
    return UniffiJnaCleaner()
}


public object FfiConverterUInt: FfiConverter<UInt, Int> {
    override fun lift(value: Int): UInt {
        return value.toUInt()
    }

    override fun read(buf: ByteBuffer): UInt {
        return lift(buf.getInt())
    }

    override fun lower(value: UInt): Int {
        return value.toInt()
    }

    override fun allocationSize(value: UInt): ULong = 4UL

    override fun write(value: UInt, buf: ByteBuffer) {
        buf.putInt(value.toInt())
    }
}


public object FfiConverterULong: FfiConverter<ULong, Long> {
    override fun lift(value: Long): ULong {
        return value.toULong()
    }

    override fun read(buf: ByteBuffer): ULong {
        return lift(buf.getLong())
    }

    override fun lower(value: ULong): Long {
        return value.toLong()
    }

    override fun allocationSize(value: ULong): ULong = 8UL

    override fun write(value: ULong, buf: ByteBuffer) {
        buf.putLong(value.toLong())
    }
}


public object FfiConverterLong: FfiConverter<Long, Long> {
    override fun lift(value: Long): Long {
        return value
    }

    override fun read(buf: ByteBuffer): Long {
        return buf.getLong()
    }

    override fun lower(value: Long): Long {
        return value
    }

    override fun allocationSize(value: Long): ULong = 8UL

    override fun write(value: Long, buf: ByteBuffer) {
        buf.putLong(value)
    }
}


public object FfiConverterDouble: FfiConverter<Double, Double> {
    override fun lift(value: Double): Double {
        return value
    }

    override fun read(buf: ByteBuffer): Double {
        return buf.getDouble()
    }

    override fun lower(value: Double): Double {
        return value
    }

    override fun allocationSize(value: Double): ULong = 8UL

    override fun write(value: Double, buf: ByteBuffer) {
        buf.putDouble(value)
    }
}


public object FfiConverterBoolean: FfiConverter<Boolean, Byte> {
    override fun lift(value: Byte): Boolean {
        return value.toInt() != 0
    }

    override fun read(buf: ByteBuffer): Boolean {
        return lift(buf.get())
    }

    override fun lower(value: Boolean): Byte {
        return if (value) 1.toByte() else 0.toByte()
    }

    override fun allocationSize(value: Boolean): ULong = 1UL

    override fun write(value: Boolean, buf: ByteBuffer) {
        buf.put(lower(value))
    }
}


public object FfiConverterString: FfiConverter<String, RustBufferByValue> {
    // Note: we don't inherit from FfiConverterRustBuffer, because we use a
    // special encoding when lowering/lifting.  We can use `RustBuffer.len` to
    // store our length and avoid writing it out to the buffer.
    override fun lift(value: RustBufferByValue): String {
        try {
            require(value.len <= Int.MAX_VALUE) {
        val length = value.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
            val byteArr =  value.asByteBuffer()!!.get(value.len.toInt())
            return byteArr.decodeToString()
        } finally {
            RustBufferHelper.free(value)
        }
    }

    override fun read(buf: ByteBuffer): String {
        val len = buf.getInt()
        val byteArr = buf.get(len)
        return byteArr.decodeToString()
    }

    override fun lower(value: String): RustBufferByValue {
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        return RustBufferHelper.allocValue(encoded.size.toULong()).apply {
            asByteBuffer()!!.put(encoded)
        }
    }

    // We aren't sure exactly how many bytes our string will be once it's UTF-8
    // encoded.  Allocate 3 bytes per UTF-16 code unit which will always be
    // enough.
    override fun allocationSize(value: String): ULong {
        val sizeForLength = 4UL
        val sizeForString = value.length.toULong() * 3UL
        return sizeForLength + sizeForString
    }

    override fun write(value: String, buf: ByteBuffer) {
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        buf.putInt(encoded.size)
        buf.put(encoded)
    }
}



/**
 * Implemented on the platform side with the Keychain or the Keystore.
 */
public actual open class SecretStoreImpl: Disposable, SecretStore {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.uniffi_mekha_ffi_fn_free_secretstore(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_mekha_ffi_fn_clone_secretstore(pointer!!, status)
        }!!
    }

    
    public actual override fun `put`(`key`: kotlin.String, `value`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_secretstore_put(
                    it,
                    FfiConverterString.lower(`key`),
                    FfiConverterString.lower(`value`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    public actual override fun `get`(`key`: kotlin.String): kotlin.String? {
        return FfiConverterOptionalString.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_secretstore_get(
                    it,
                    FfiConverterString.lower(`key`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    public actual override fun `remove`(`key`: kotlin.String) {
        callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_secretstore_remove(
                    it,
                    FfiConverterString.lower(`key`),
                    uniffiRustCallStatus,
                )
            }
        }
    }


    
    
    public actual companion object
    
}





public object FfiConverterTypeSecretStore: FfiConverter<SecretStore, Pointer> {
    internal val handleMap = UniffiHandleMap<SecretStore>()

    override fun lower(value: SecretStore): Pointer {
        return handleMap.insert(value).toPointer()
    }

    override fun lift(value: Pointer): SecretStore {
        return SecretStoreImpl(value)
    }

    override fun read(buf: ByteBuffer): SecretStore {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: SecretStore): ULong = 8UL

    override fun write(value: SecretStore, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}


// Put the implementation in an object so we don't pollute the top-level namespace
internal object uniffiCallbackInterfaceSecretStore {
    internal object `put`: UniffiCallbackInterfaceSecretStoreMethod0 {
        override fun callback (
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `value`: RustBufferByValue,
            `uniffiOutReturn`: Pointer,
            uniffiCallStatus: UniffiRustCallStatus,
        ) {
            val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
            val makeCall = { ->
                uniffiObj.`put`(
                    FfiConverterString.lift(`key`),
                    FfiConverterString.lift(`value`),
                )
            }
            val writeReturn = { _: Unit ->
                @Suppress("UNUSED_EXPRESSION")
                uniffiOutReturn
                Unit
            }
            uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
        }
    }
    internal object `get`: UniffiCallbackInterfaceSecretStoreMethod1 {
        override fun callback (
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `uniffiOutReturn`: RustBuffer,
            uniffiCallStatus: UniffiRustCallStatus,
        ) {
            val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
            val makeCall = { ->
                uniffiObj.`get`(
                    FfiConverterString.lift(`key`),
                )
            }
            val writeReturn = { uniffiResultValue: kotlin.String? ->
                uniffiOutReturn.setValue(FfiConverterOptionalString.lower(uniffiResultValue))
            }
            uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
        }
    }
    internal object `remove`: UniffiCallbackInterfaceSecretStoreMethod2 {
        override fun callback (
            `uniffiHandle`: Long,
            `key`: RustBufferByValue,
            `uniffiOutReturn`: Pointer,
            uniffiCallStatus: UniffiRustCallStatus,
        ) {
            val uniffiObj = FfiConverterTypeSecretStore.handleMap.get(uniffiHandle)
            val makeCall = { ->
                uniffiObj.`remove`(
                    FfiConverterString.lift(`key`),
                )
            }
            val writeReturn = { _: Unit ->
                @Suppress("UNUSED_EXPRESSION")
                uniffiOutReturn
                Unit
            }
            uniffiTraitInterfaceCall(uniffiCallStatus, makeCall, writeReturn)
        }
    }
    internal object uniffiFree: UniffiCallbackInterfaceFree {
        override fun callback(handle: Long) {
            FfiConverterTypeSecretStore.handleMap.remove(handle)
        }
    }

    internal val vtable = UniffiVTableCallbackInterfaceSecretStore(
        `put`,
        `get`,
        `remove`,
        uniffiFree,
    )

    internal fun register(lib: UniffiLib) {
        lib.uniffi_mekha_ffi_fn_init_callback_vtable_secretstore(vtable)
    }
}



/**
 * The shop's data on this device: one SQLite file, plus secrets kept by the platform.
 */
public actual open class Shop: Disposable, ShopInterface {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.uniffi_mekha_ffi_fn_free_shop(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_mekha_ffi_fn_clone_shop(pointer!!, status)
        }!!
    }

    
    @Throws(MekhaException::class)
    public actual override fun `addAmountToCart`(`orderId`: kotlin.String, `amountSatang`: kotlin.Long, `note`: kotlin.String?): CartView {
        return FfiConverterTypeCartView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_add_amount_to_cart(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterLong.lower(`amountSatang`),
                    FfiConverterOptionalString.lower(`note`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `addMenuToCart`(`orderId`: kotlin.String, `menuId`: kotlin.String, `optionIds`: List<kotlin.String>, `quantity`: kotlin.UInt, `note`: kotlin.String?): CartView {
        return FfiConverterTypeCartView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_add_menu_to_cart(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterString.lower(`menuId`),
                    FfiConverterSequenceString.lower(`optionIds`),
                    FfiConverterUInt.lower(`quantity`),
                    FfiConverterOptionalString.lower(`note`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `addStaff`(`owner`: OwnerKey, `name`: kotlin.String, `role`: Role, `pin`: kotlin.String): StaffMember {
        return FfiConverterTypeStaffMember.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_add_staff(
                    it,
                    FfiConverterTypeOwnerKey.lower(`owner`),
                    FfiConverterString.lower(`name`),
                    FfiConverterTypeRole.lower(`role`),
                    FfiConverterString.lower(`pin`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Takes over the old app's data, once, on a shop that has no owner PIN yet. Returns `None` when
     * there was nothing to do. If it stops part way, the next launch runs it again from the start.
     */
    @Throws(MekhaException::class)
    public actual override fun `adoptOldApp`(`old`: OldApp): Adopted? {
        return FfiConverterOptionalTypeAdopted.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_adopt_old_app(
                    it,
                    FfiConverterTypeOldApp.lower(`old`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `archiveMenu`(`menuId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_archive_menu(
                    it,
                    FfiConverterString.lower(`menuId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `audit`(`orderId`: kotlin.String): List<AuditView> {
        return FfiConverterSequenceTypeAuditView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_audit(
                    it,
                    FfiConverterString.lower(`orderId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Backs up into `dir` unless it already has a backup from today. Returns the new file, if any.
     */
    @Throws(MekhaException::class)
    public actual override fun `autoBackup`(`dir`: kotlin.String): kotlin.String? {
        return FfiConverterOptionalString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_auto_backup(
                    it,
                    FfiConverterString.lower(`dir`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Back to editing the cart. Refused once a payment is pending or completed.
     */
    @Throws(MekhaException::class)
    public actual override fun `backToCart`(`orderId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_back_to_cart(
                    it,
                    FfiConverterString.lower(`orderId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Copies the whole shop into `dir` and returns the file. Keeps the newest seven.
     */
    @Throws(MekhaException::class)
    public actual override fun `backupNow`(`dir`: kotlin.String): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_backup_now(
                    it,
                    FfiConverterString.lower(`dir`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The backups in `dir`, newest first.
     */
    public actual override fun `backups`(`dir`: kotlin.String): List<BackupFile> {
        return FfiConverterSequenceTypeBackupFile.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_backups(
                    it,
                    FfiConverterString.lower(`dir`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `bill`(`orderId`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_bill(
                    it,
                    FfiConverterString.lower(`orderId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `cancelPayment`(`paymentId`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_cancel_payment(
                    it,
                    FfiConverterString.lower(`paymentId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The cart of a table, or of the counter when `table_id` is null. Made on first use.
     */
    @Throws(MekhaException::class)
    public actual override fun `cart`(`tableId`: kotlin.String?): CartView {
        return FfiConverterTypeCartView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_cart(
                    it,
                    FfiConverterOptionalString.lower(`tableId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `categories`(): List<Category> {
        return FfiConverterSequenceTypeCategory.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_categories(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The cashier saw the money arrive. Confirming twice changes nothing.
     */
    @Throws(MekhaException::class)
    public actual override fun `confirmPayment`(`paymentId`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_confirm_payment(
                    it,
                    FfiConverterString.lower(`paymentId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * `methods` empty means every method, and `cashier` none means everyone's sales.
     */
    @Throws(MekhaException::class)
    public actual override fun `dashboard`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): Dashboard {
        return FfiConverterTypeDashboard.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_dashboard(
                    it,
                    FfiConverterTypePeriod.lower(`period`),
                    FfiConverterSequenceString.lower(`methods`),
                    FfiConverterOptionalString.lower(`cashier`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `deleteCategory`(`categoryId`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_delete_category(
                    it,
                    FfiConverterString.lower(`categoryId`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `exportMenuJson`(`withTables`: kotlin.Boolean, `exportedAt`: kotlin.String): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_export_menu_json(
                    it,
                    FfiConverterBoolean.lower(`withTables`),
                    FfiConverterString.lower(`exportedAt`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Payments of a period, newest first. `methods` empty means every method, and `cashier` none
     * means everyone's. Voided and cancelled payments are left out unless `include_voided`.
     */
    @Throws(MekhaException::class)
    public actual override fun `history`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?, `includeVoided`: kotlin.Boolean): History {
        return FfiConverterTypeHistory.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_history(
                    it,
                    FfiConverterTypePeriod.lower(`period`),
                    FfiConverterSequenceString.lower(`methods`),
                    FfiConverterOptionalString.lower(`cashier`),
                    FfiConverterBoolean.lower(`includeVoided`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `importMenuJson`(`json`: kotlin.String): ImportReport {
        return FfiConverterTypeImportReport.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_import_menu_json(
                    it,
                    FfiConverterString.lower(`json`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Completed Lightning payments of the period, as CSV.
     */
    @Throws(MekhaException::class)
    public actual override fun `lightningReportCsv`(`period`: Period): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_lightning_report_csv(
                    it,
                    FfiConverterTypePeriod.lower(`period`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The same report as an HTML page to print or turn into a PDF.
     */
    @Throws(MekhaException::class)
    public actual override fun `lightningReportHtml`(`period`: Period): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_lightning_report_html(
                    it,
                    FfiConverterTypePeriod.lower(`period`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `menuOptions`(`menuId`: kotlin.String): List<OptionGroup> {
        return FfiConverterSequenceTypeOptionGroup.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_menu_options(
                    it,
                    FfiConverterString.lower(`menuId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Every menu not deleted, on sale or not.
     */
    @Throws(MekhaException::class)
    public actual override fun `menus`(): List<MenuItem> {
        return FfiConverterSequenceTypeMenuItem.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_menus(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * What the till offers.
     */
    @Throws(MekhaException::class)
    public actual override fun `menusOnSale`(): List<MenuItem> {
        return FfiConverterSequenceTypeMenuItem.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_menus_on_sale(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * No active owner has a PIN, so nobody could open settings: the app asks for one first.
     */
    @Throws(MekhaException::class)
    public actual override fun `needsFirstOwner`(): kotlin.Boolean {
        return FfiConverterBoolean.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_needs_first_owner(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Bills started at the till and not yet paid in full, oldest first.
     */
    @Throws(MekhaException::class)
    public actual override fun `openBills`(): List<BillView> {
        return FfiConverterSequenceTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_open_bills(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Asks the shop's Lightning Address for an invoice for `target` and records it as a pending
     * payment. Blocks on the network (rate, LNURL) for up to about 30 seconds: call it off the
     * main thread.
     */
    @Throws(MekhaException::class)
    public actual override fun `openLightning`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_open_lightning(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterTypeTarget.lower(`target`),
                    FfiConverterString.lower(`cashier`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * A pending PromptPay payment with its QR payload, for the cashier to confirm after reading
     * the customer's slip.
     */
    @Throws(MekhaException::class)
    public actual override fun `openPromptpay`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_open_promptpay(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterTypeTarget.lower(`target`),
                    FfiConverterString.lower(`cashier`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Cash in hand: recorded as received at once.
     */
    @Throws(MekhaException::class)
    public actual override fun `payCash`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_pay_cash(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterTypeTarget.lower(`target`),
                    FfiConverterString.lower(`cashier`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The receipt of one payment, with the whole bill, as an HTML page.
     */
    @Throws(MekhaException::class)
    public actual override fun `receiptHtml`(`paymentId`: kotlin.String): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_receipt_html(
                    it,
                    FfiConverterString.lower(`paymentId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `renameStaff`(`owner`: OwnerKey, `staffId`: kotlin.String, `name`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_rename_staff(
                    it,
                    FfiConverterTypeOwnerKey.lower(`owner`),
                    FfiConverterString.lower(`staffId`),
                    FfiConverterString.lower(`name`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `reorderCategories`(`ids`: List<kotlin.String>) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_reorder_categories(
                    it,
                    FfiConverterSequenceString.lower(`ids`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * For someone who forgot their PIN, or who has none yet.
     */
    @Throws(MekhaException::class)
    public actual override fun `resetStaffPin`(`owner`: OwnerKey, `staffId`: kotlin.String, `pin`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_reset_staff_pin(
                    it,
                    FfiConverterTypeOwnerKey.lower(`owner`),
                    FfiConverterString.lower(`staffId`),
                    FfiConverterString.lower(`pin`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Replaces the shop with the backup at `path`, after backing up what is here now into
     * `backup_dir`. A file that is not a Mekha backup changes nothing. Old backups are pruned
     * only afterwards, since `path` may be one of them.
     */
    @Throws(MekhaException::class)
    public actual override fun `restore`(`path`: kotlin.String, `backupDir`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_restore(
                    it,
                    FfiConverterString.lower(`path`),
                    FfiConverterString.lower(`backupDir`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `saveCategory`(`category`: Category) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_save_category(
                    it,
                    FfiConverterTypeCategory.lower(`category`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Saves a menu and replaces its option groups.
     */
    @Throws(MekhaException::class)
    public actual override fun `saveMenu`(`menu`: MenuItem, `groups`: List<OptionGroup>) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_save_menu(
                    it,
                    FfiConverterTypeMenuItem.lower(`menu`),
                    FfiConverterSequenceTypeOptionGroup.lower(`groups`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Saves every setting at once, after checking the PromptPay ID and Lightning Address.
     */
    @Throws(MekhaException::class)
    public actual override fun `saveSettings`(`s`: ShopSettings) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_save_settings(
                    it,
                    FfiConverterTypeShopSettings.lower(`s`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `setAvailable`(`menuId`: kotlin.String, `available`: kotlin.Boolean) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_available(
                    it,
                    FfiConverterString.lower(`menuId`),
                    FfiConverterBoolean.lower(`available`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Changes the discount of an open bill that has no payments yet, and prices it again.
     */
    @Throws(MekhaException::class)
    public actual override fun `setBillDiscount`(`orderId`: kotlin.String, `discount`: DiscountInput?): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_bill_discount(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterOptionalTypeDiscountInput.lower(`discount`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Zero removes the line.
     */
    @Throws(MekhaException::class)
    public actual override fun `setCartQuantity`(`orderId`: kotlin.String, `lineId`: kotlin.String, `quantity`: kotlin.UInt): CartView {
        return FfiConverterTypeCartView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_cart_quantity(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterString.lower(`lineId`),
                    FfiConverterUInt.lower(`quantity`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Gives the first active owner a PIN. Refused once any active owner has one.
     */
    @Throws(MekhaException::class)
    public actual override fun `setFirstOwnerPin`(`pin`: kotlin.String): StaffMember {
        return FfiConverterTypeStaffMember.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_first_owner_pin(
                    it,
                    FfiConverterString.lower(`pin`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Replaces the photo only if the stored value still equals `expected`.
     */
    @Throws(MekhaException::class)
    public actual override fun `setMenuPhotoIf`(`menuId`: kotlin.String, `expected`: kotlin.String?, `photo`: kotlin.String?): kotlin.Boolean {
        return FfiConverterBoolean.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_menu_photo_if(
                    it,
                    FfiConverterString.lower(`menuId`),
                    FfiConverterOptionalString.lower(`expected`),
                    FfiConverterOptionalString.lower(`photo`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `setSplit`(`orderId`: kotlin.String, `split`: Plan): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_split(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterTypePlan.lower(`split`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Turning someone off keeps their PIN, so turning them back on needs no new one.
     */
    @Throws(MekhaException::class)
    public actual override fun `setStaffActive`(`owner`: OwnerKey, `staffId`: kotlin.String, `active`: kotlin.Boolean) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_staff_active(
                    it,
                    FfiConverterTypeOwnerKey.lower(`owner`),
                    FfiConverterString.lower(`staffId`),
                    FfiConverterBoolean.lower(`active`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `setTheme`(`theme`: ThemeMode) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_set_theme(
                    it,
                    FfiConverterTypeThemeMode.lower(`theme`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    @Throws(MekhaException::class)
    public actual override fun `settings`(): ShopSettings {
        return FfiConverterTypeShopSettings.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_settings(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Everyone, active or not, owners first. The lock screen shows those active with a PIN.
     */
    @Throws(MekhaException::class)
    public actual override fun `staff`(): List<StaffMember> {
        return FfiConverterSequenceTypeStaffMember.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_staff(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Freezes the cart's prices with today's settings and opens it for payment.
     */
    @Throws(MekhaException::class)
    public actual override fun `startCheckout`(`orderId`: kotlin.String): BillView {
        return FfiConverterTypeBillView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_start_checkout(
                    it,
                    FfiConverterString.lower(`orderId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `tables`(): List<TableView> {
        return FfiConverterSequenceTypeTableView.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_tables(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(MekhaException::class)
    public actual override fun `theme`(): ThemeMode {
        return FfiConverterTypeThemeMode.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_theme(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Every payment of the period, of the given methods (all when empty) and cashier (everyone's
     * when none), as CSV for Excel.
     */
    @Throws(MekhaException::class)
    public actual override fun `transactionsCsv`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_transactions_csv(
                    it,
                    FfiConverterTypePeriod.lower(`period`),
                    FfiConverterSequenceString.lower(`methods`),
                    FfiConverterOptionalString.lower(`cashier`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * True when `pin` is this active person's PIN. A PIN carried over from the old app is upgraded
     * to Argon2 on its first use.
     */
    public actual override fun `unlock`(`staffId`: kotlin.String, `pin`: kotlin.String): kotlin.Boolean {
        return FfiConverterBoolean.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_unlock(
                    it,
                    FfiConverterString.lower(`staffId`),
                    FfiConverterString.lower(`pin`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Voids a whole bill as `by`. A cashier needs an owner's PIN; an owner does not.
     */
    @Throws(MekhaException::class)
    public actual override fun `voidBill`(`orderId`: kotlin.String, `reason`: kotlin.String, `by`: kotlin.String, `ownerPin`: kotlin.String?) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_void_bill(
                    it,
                    FfiConverterString.lower(`orderId`),
                    FfiConverterString.lower(`reason`),
                    FfiConverterString.lower(`by`),
                    FfiConverterOptionalString.lower(`ownerPin`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Waits up to `wait_ms` for the payment, then reports. A payment seen by the watch is recorded
     * as completed with its preimage. After an app restart there is no watch, and the cashier
     * confirms by hand.
     */
    @Throws(MekhaException::class)
    public actual override fun `watchLightning`(`paymentId`: kotlin.String, `waitMs`: kotlin.UInt): LightningStatus {
        return FfiConverterTypeLightningStatus.lift(callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_watch_lightning(
                    it,
                    FfiConverterString.lower(`paymentId`),
                    FfiConverterUInt.lower(`waitMs`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Deletes menus, bills, tables, settings, staff and every PIN, after an owner's PIN and a
     * backup into `backup_dir`. The app then starts over at creating the owner PIN.
     */
    @Throws(MekhaException::class)
    public actual override fun `wipeAll`(`owner`: OwnerKey, `backupDir`: kotlin.String) {
        callWithPointer {
            uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_method_shop_wipe_all(
                    it,
                    FfiConverterTypeOwnerKey.lower(`owner`),
                    FfiConverterString.lower(`backupDir`),
                    uniffiRustCallStatus,
                )
            }
        }
    }


    
    public actual companion object {
        
        /**
         * Opens (creating and migrating as needed) the database at `path`.
         */
        @Throws(MekhaException::class)
        public actual fun `open`(`path`: kotlin.String, `secrets`: SecretStore): Shop {
            return FfiConverterTypeShop.lift(uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_mekha_ffi_fn_constructor_shop_open(
                    FfiConverterString.lower(`path`),
                    FfiConverterTypeSecretStore.lower(`secrets`),
                    uniffiRustCallStatus,
                )
            }!!)
        }

        
    }
    
}





public object FfiConverterTypeShop: FfiConverter<Shop, Pointer> {

    override fun lower(value: Shop): Pointer {
        return value.uniffiClonePointer()
    }

    override fun lift(value: Pointer): Shop {
        return Shop(value)
    }

    override fun read(buf: ByteBuffer): Shop {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: Shop): ULong = 8UL

    override fun write(value: Shop, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}




public object FfiConverterTypeAdopted: FfiConverterRustBuffer<Adopted> {
    override fun read(buf: ByteBuffer): Adopted {
        return Adopted(
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Adopted): ULong = (
            FfiConverterBoolean.allocationSize(value.`database`) +
            FfiConverterBoolean.allocationSize(value.`ownerPin`) +
            FfiConverterBoolean.allocationSize(value.`cashierPin`) +
            FfiConverterBoolean.allocationSize(value.`promptpayId`) +
            FfiConverterBoolean.allocationSize(value.`lightningAddress`)
    )

    override fun write(value: Adopted, buf: ByteBuffer) {
        FfiConverterBoolean.write(value.`database`, buf)
        FfiConverterBoolean.write(value.`ownerPin`, buf)
        FfiConverterBoolean.write(value.`cashierPin`, buf)
        FfiConverterBoolean.write(value.`promptpayId`, buf)
        FfiConverterBoolean.write(value.`lightningAddress`, buf)
    }
}




public object FfiConverterTypeAuditView: FfiConverterRustBuffer<AuditView> {
    override fun read(buf: ByteBuffer): AuditView {
        return AuditView(
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: AuditView): ULong = (
            FfiConverterString.allocationSize(value.`action`) +
            FfiConverterOptionalString.allocationSize(value.`by`) +
            FfiConverterOptionalString.allocationSize(value.`reason`) +
            FfiConverterString.allocationSize(value.`at`)
    )

    override fun write(value: AuditView, buf: ByteBuffer) {
        FfiConverterString.write(value.`action`, buf)
        FfiConverterOptionalString.write(value.`by`, buf)
        FfiConverterOptionalString.write(value.`reason`, buf)
        FfiConverterString.write(value.`at`, buf)
    }
}




public object FfiConverterTypeBackupFile: FfiConverterRustBuffer<BackupFile> {
    override fun read(buf: ByteBuffer): BackupFile {
        return BackupFile(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: BackupFile): ULong = (
            FfiConverterString.allocationSize(value.`path`) +
            FfiConverterString.allocationSize(value.`at`)
    )

    override fun write(value: BackupFile, buf: ByteBuffer) {
        FfiConverterString.write(value.`path`, buf)
        FfiConverterString.write(value.`at`, buf)
    }
}




public object FfiConverterTypeBar: FfiConverterRustBuffer<Bar> {
    override fun read(buf: ByteBuffer): Bar {
        return Bar(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Bar): ULong = (
            FfiConverterString.allocationSize(value.`key`) +
            FfiConverterLong.allocationSize(value.`satang`) +
            FfiConverterBoolean.allocationSize(value.`current`)
    )

    override fun write(value: Bar, buf: ByteBuffer) {
        FfiConverterString.write(value.`key`, buf)
        FfiConverterLong.write(value.`satang`, buf)
        FfiConverterBoolean.write(value.`current`, buf)
    }
}




public object FfiConverterTypeBestSeller: FfiConverterRustBuffer<BestSeller> {
    override fun read(buf: ByteBuffer): BestSeller {
        return BestSeller(
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: BestSeller): ULong = (
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterUInt.allocationSize(value.`quantity`) +
            FfiConverterLong.allocationSize(value.`revenueSatang`)
    )

    override fun write(value: BestSeller, buf: ByteBuffer) {
        FfiConverterString.write(value.`name`, buf)
        FfiConverterUInt.write(value.`quantity`, buf)
        FfiConverterLong.write(value.`revenueSatang`, buf)
    }
}




public object FfiConverterTypeBillView: FfiConverterRustBuffer<BillView> {
    override fun read(buf: ByteBuffer): BillView {
        return BillView(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterSequenceTypeCartLineView.read(buf),
            FfiConverterOptionalTypeDiscountInput.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterTypePlan.read(buf),
            FfiConverterSequenceLong.read(buf),
            FfiConverterSequenceLong.read(buf),
            FfiConverterSequenceTypePaymentView.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: BillView): ULong = (
            FfiConverterString.allocationSize(value.`orderId`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterOptionalString.allocationSize(value.`tableName`) +
            FfiConverterSequenceTypeCartLineView.allocationSize(value.`lines`) +
            FfiConverterOptionalTypeDiscountInput.allocationSize(value.`discount`) +
            FfiConverterLong.allocationSize(value.`subtotalSatang`) +
            FfiConverterLong.allocationSize(value.`discountSatang`) +
            FfiConverterLong.allocationSize(value.`serviceChargeSatang`) +
            FfiConverterLong.allocationSize(value.`vatSatang`) +
            FfiConverterLong.allocationSize(value.`totalSatang`) +
            FfiConverterBoolean.allocationSize(value.`vatIncluded`) +
            FfiConverterTypePlan.allocationSize(value.`plan`) +
            FfiConverterSequenceLong.allocationSize(value.`personAmounts`) +
            FfiConverterSequenceLong.allocationSize(value.`unitPrices`) +
            FfiConverterSequenceTypePaymentView.allocationSize(value.`payments`) +
            FfiConverterLong.allocationSize(value.`completedSatang`) +
            FfiConverterLong.allocationSize(value.`remainingSatang`)
    )

    override fun write(value: BillView, buf: ByteBuffer) {
        FfiConverterString.write(value.`orderId`, buf)
        FfiConverterString.write(value.`status`, buf)
        FfiConverterOptionalString.write(value.`tableName`, buf)
        FfiConverterSequenceTypeCartLineView.write(value.`lines`, buf)
        FfiConverterOptionalTypeDiscountInput.write(value.`discount`, buf)
        FfiConverterLong.write(value.`subtotalSatang`, buf)
        FfiConverterLong.write(value.`discountSatang`, buf)
        FfiConverterLong.write(value.`serviceChargeSatang`, buf)
        FfiConverterLong.write(value.`vatSatang`, buf)
        FfiConverterLong.write(value.`totalSatang`, buf)
        FfiConverterBoolean.write(value.`vatIncluded`, buf)
        FfiConverterTypePlan.write(value.`plan`, buf)
        FfiConverterSequenceLong.write(value.`personAmounts`, buf)
        FfiConverterSequenceLong.write(value.`unitPrices`, buf)
        FfiConverterSequenceTypePaymentView.write(value.`payments`, buf)
        FfiConverterLong.write(value.`completedSatang`, buf)
        FfiConverterLong.write(value.`remainingSatang`, buf)
    }
}




public object FfiConverterTypeCartLineView: FfiConverterRustBuffer<CartLineView> {
    override fun read(buf: ByteBuffer): CartLineView {
        return CartLineView(
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterSequenceTypeChosenOption.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: CartLineView): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterOptionalString.allocationSize(value.`menuId`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterUInt.allocationSize(value.`quantity`) +
            FfiConverterLong.allocationSize(value.`unitSatang`) +
            FfiConverterLong.allocationSize(value.`totalSatang`) +
            FfiConverterSequenceTypeChosenOption.allocationSize(value.`options`) +
            FfiConverterOptionalString.allocationSize(value.`note`)
    )

    override fun write(value: CartLineView, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterOptionalString.write(value.`menuId`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterUInt.write(value.`quantity`, buf)
        FfiConverterLong.write(value.`unitSatang`, buf)
        FfiConverterLong.write(value.`totalSatang`, buf)
        FfiConverterSequenceTypeChosenOption.write(value.`options`, buf)
        FfiConverterOptionalString.write(value.`note`, buf)
    }
}




public object FfiConverterTypeCartView: FfiConverterRustBuffer<CartView> {
    override fun read(buf: ByteBuffer): CartView {
        return CartView(
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterSequenceTypeCartLineView.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: CartView): ULong = (
            FfiConverterString.allocationSize(value.`orderId`) +
            FfiConverterOptionalString.allocationSize(value.`tableId`) +
            FfiConverterSequenceTypeCartLineView.allocationSize(value.`lines`) +
            FfiConverterLong.allocationSize(value.`subtotalSatang`) +
            FfiConverterUInt.allocationSize(value.`units`)
    )

    override fun write(value: CartView, buf: ByteBuffer) {
        FfiConverterString.write(value.`orderId`, buf)
        FfiConverterOptionalString.write(value.`tableId`, buf)
        FfiConverterSequenceTypeCartLineView.write(value.`lines`, buf)
        FfiConverterLong.write(value.`subtotalSatang`, buf)
        FfiConverterUInt.write(value.`units`, buf)
    }
}




public object FfiConverterTypeCategory: FfiConverterRustBuffer<Category> {
    override fun read(buf: ByteBuffer): Category {
        return Category(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Category): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterOptionalString.allocationSize(value.`color`) +
            FfiConverterLong.allocationSize(value.`sortOrder`)
    )

    override fun write(value: Category, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterOptionalString.write(value.`color`, buf)
        FfiConverterLong.write(value.`sortOrder`, buf)
    }
}




public object FfiConverterTypeChosenOption: FfiConverterRustBuffer<ChosenOption> {
    override fun read(buf: ByteBuffer): ChosenOption {
        return ChosenOption(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: ChosenOption): ULong = (
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`priceDeltaSatang`)
    )

    override fun write(value: ChosenOption, buf: ByteBuffer) {
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`priceDeltaSatang`, buf)
    }
}




public object FfiConverterTypeCrashContext: FfiConverterRustBuffer<CrashContext> {
    override fun read(buf: ByteBuffer): CrashContext {
        return CrashContext(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: CrashContext): ULong = (
            FfiConverterString.allocationSize(value.`appVersion`) +
            FfiConverterString.allocationSize(value.`device`) +
            FfiConverterString.allocationSize(value.`os`) +
            FfiConverterString.allocationSize(value.`screen`)
    )

    override fun write(value: CrashContext, buf: ByteBuffer) {
        FfiConverterString.write(value.`appVersion`, buf)
        FfiConverterString.write(value.`device`, buf)
        FfiConverterString.write(value.`os`, buf)
        FfiConverterString.write(value.`screen`, buf)
    }
}




public object FfiConverterTypeDashboard: FfiConverterRustBuffer<Dashboard> {
    override fun read(buf: ByteBuffer): Dashboard {
        return Dashboard(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeTotals.read(buf),
            FfiConverterOptionalTypeTotals.read(buf),
            FfiConverterSequenceTypeMethodShare.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterSequenceTypeBar.read(buf),
            FfiConverterSequenceTypeBestSeller.read(buf),
        )
    }

    override fun allocationSize(value: Dashboard): ULong = (
            FfiConverterString.allocationSize(value.`from`) +
            FfiConverterString.allocationSize(value.`to`) +
            FfiConverterTypeTotals.allocationSize(value.`now`) +
            FfiConverterOptionalTypeTotals.allocationSize(value.`before`) +
            FfiConverterSequenceTypeMethodShare.allocationSize(value.`byMethod`) +
            FfiConverterBoolean.allocationSize(value.`hourly`) +
            FfiConverterSequenceTypeBar.allocationSize(value.`bars`) +
            FfiConverterSequenceTypeBestSeller.allocationSize(value.`top`)
    )

    override fun write(value: Dashboard, buf: ByteBuffer) {
        FfiConverterString.write(value.`from`, buf)
        FfiConverterString.write(value.`to`, buf)
        FfiConverterTypeTotals.write(value.`now`, buf)
        FfiConverterOptionalTypeTotals.write(value.`before`, buf)
        FfiConverterSequenceTypeMethodShare.write(value.`byMethod`, buf)
        FfiConverterBoolean.write(value.`hourly`, buf)
        FfiConverterSequenceTypeBar.write(value.`bars`, buf)
        FfiConverterSequenceTypeBestSeller.write(value.`top`, buf)
    }
}




public object FfiConverterTypeDiscountInput: FfiConverterRustBuffer<DiscountInput> {
    override fun read(buf: ByteBuffer): DiscountInput {
        return DiscountInput(
            FfiConverterBoolean.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: DiscountInput): ULong = (
            FfiConverterBoolean.allocationSize(value.`percent`) +
            FfiConverterLong.allocationSize(value.`value`)
    )

    override fun write(value: DiscountInput, buf: ByteBuffer) {
        FfiConverterBoolean.write(value.`percent`, buf)
        FfiConverterLong.write(value.`value`, buf)
    }
}




public object FfiConverterTypeHistory: FfiConverterRustBuffer<History> {
    override fun read(buf: ByteBuffer): History {
        return History(
            FfiConverterSequenceTypeHistoryRow.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterSequenceTypeMethodShare.read(buf),
        )
    }

    override fun allocationSize(value: History): ULong = (
            FfiConverterSequenceTypeHistoryRow.allocationSize(value.`rows`) +
            FfiConverterLong.allocationSize(value.`netSatang`) +
            FfiConverterUInt.allocationSize(value.`billCount`) +
            FfiConverterUInt.allocationSize(value.`voidCount`) +
            FfiConverterLong.allocationSize(value.`voidSatang`) +
            FfiConverterSequenceTypeMethodShare.allocationSize(value.`byMethod`)
    )

    override fun write(value: History, buf: ByteBuffer) {
        FfiConverterSequenceTypeHistoryRow.write(value.`rows`, buf)
        FfiConverterLong.write(value.`netSatang`, buf)
        FfiConverterUInt.write(value.`billCount`, buf)
        FfiConverterUInt.write(value.`voidCount`, buf)
        FfiConverterLong.write(value.`voidSatang`, buf)
        FfiConverterSequenceTypeMethodShare.write(value.`byMethod`, buf)
    }
}




public object FfiConverterTypeHistoryRow: FfiConverterRustBuffer<HistoryRow> {
    override fun read(buf: ByteBuffer): HistoryRow {
        return HistoryRow(
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterOptionalUInt.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: HistoryRow): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterOptionalString.allocationSize(value.`orderId`) +
            FfiConverterString.allocationSize(value.`date`) +
            FfiConverterString.allocationSize(value.`time`) +
            FfiConverterOptionalLong.allocationSize(value.`serial`) +
            FfiConverterString.allocationSize(value.`items`) +
            FfiConverterOptionalString.allocationSize(value.`tableName`) +
            FfiConverterString.allocationSize(value.`method`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterLong.allocationSize(value.`amountSatang`) +
            FfiConverterOptionalUInt.allocationSize(value.`person`) +
            FfiConverterOptionalLong.allocationSize(value.`amountSat`) +
            FfiConverterOptionalString.allocationSize(value.`cashier`) +
            FfiConverterOptionalString.allocationSize(value.`voidReason`) +
            FfiConverterOptionalString.allocationSize(value.`promptpayPayload`) +
            FfiConverterOptionalString.allocationSize(value.`lightningInvoice`) +
            FfiConverterOptionalString.allocationSize(value.`lightningPreimage`)
    )

    override fun write(value: HistoryRow, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterOptionalString.write(value.`orderId`, buf)
        FfiConverterString.write(value.`date`, buf)
        FfiConverterString.write(value.`time`, buf)
        FfiConverterOptionalLong.write(value.`serial`, buf)
        FfiConverterString.write(value.`items`, buf)
        FfiConverterOptionalString.write(value.`tableName`, buf)
        FfiConverterString.write(value.`method`, buf)
        FfiConverterString.write(value.`status`, buf)
        FfiConverterLong.write(value.`amountSatang`, buf)
        FfiConverterOptionalUInt.write(value.`person`, buf)
        FfiConverterOptionalLong.write(value.`amountSat`, buf)
        FfiConverterOptionalString.write(value.`cashier`, buf)
        FfiConverterOptionalString.write(value.`voidReason`, buf)
        FfiConverterOptionalString.write(value.`promptpayPayload`, buf)
        FfiConverterOptionalString.write(value.`lightningInvoice`, buf)
        FfiConverterOptionalString.write(value.`lightningPreimage`, buf)
    }
}




public object FfiConverterTypeImportReport: FfiConverterRustBuffer<ImportReport> {
    override fun read(buf: ByteBuffer): ImportReport {
        return ImportReport(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: ImportReport): ULong = (
            FfiConverterUInt.allocationSize(value.`menus`) +
            FfiConverterUInt.allocationSize(value.`skippedMenus`) +
            FfiConverterUInt.allocationSize(value.`categories`) +
            FfiConverterUInt.allocationSize(value.`optionGroups`) +
            FfiConverterUInt.allocationSize(value.`optionItems`) +
            FfiConverterUInt.allocationSize(value.`tables`)
    )

    override fun write(value: ImportReport, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`menus`, buf)
        FfiConverterUInt.write(value.`skippedMenus`, buf)
        FfiConverterUInt.write(value.`categories`, buf)
        FfiConverterUInt.write(value.`optionGroups`, buf)
        FfiConverterUInt.write(value.`optionItems`, buf)
        FfiConverterUInt.write(value.`tables`, buf)
    }
}




public object FfiConverterTypeLightningCheck: FfiConverterRustBuffer<LightningCheck> {
    override fun read(buf: ByteBuffer): LightningCheck {
        return LightningCheck(
            FfiConverterULong.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: LightningCheck): ULong = (
            FfiConverterULong.allocationSize(value.`minSats`) +
            FfiConverterULong.allocationSize(value.`maxSats`) +
            FfiConverterBoolean.allocationSize(value.`zaps`)
    )

    override fun write(value: LightningCheck, buf: ByteBuffer) {
        FfiConverterULong.write(value.`minSats`, buf)
        FfiConverterULong.write(value.`maxSats`, buf)
        FfiConverterBoolean.write(value.`zaps`, buf)
    }
}




public object FfiConverterTypeMenuItem: FfiConverterRustBuffer<MenuItem> {
    override fun read(buf: ByteBuffer): MenuItem {
        return MenuItem(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: MenuItem): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`priceSatang`) +
            FfiConverterOptionalString.allocationSize(value.`category`) +
            FfiConverterOptionalString.allocationSize(value.`imagePath`) +
            FfiConverterBoolean.allocationSize(value.`available`) +
            FfiConverterLong.allocationSize(value.`sortOrder`)
    )

    override fun write(value: MenuItem, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`priceSatang`, buf)
        FfiConverterOptionalString.write(value.`category`, buf)
        FfiConverterOptionalString.write(value.`imagePath`, buf)
        FfiConverterBoolean.write(value.`available`, buf)
        FfiConverterLong.write(value.`sortOrder`, buf)
    }
}




public object FfiConverterTypeMethodShare: FfiConverterRustBuffer<MethodShare> {
    override fun read(buf: ByteBuffer): MethodShare {
        return MethodShare(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: MethodShare): ULong = (
            FfiConverterString.allocationSize(value.`method`) +
            FfiConverterLong.allocationSize(value.`satang`)
    )

    override fun write(value: MethodShare, buf: ByteBuffer) {
        FfiConverterString.write(value.`method`, buf)
        FfiConverterLong.write(value.`satang`, buf)
    }
}




public object FfiConverterTypeOldApp: FfiConverterRustBuffer<OldApp> {
    override fun read(buf: ByteBuffer): OldApp {
        return OldApp(
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: OldApp): ULong = (
            FfiConverterOptionalString.allocationSize(value.`database`) +
            FfiConverterOptionalString.allocationSize(value.`ownerPinHash`) +
            FfiConverterOptionalString.allocationSize(value.`cashierPinHash`) +
            FfiConverterOptionalString.allocationSize(value.`promptpayId`) +
            FfiConverterOptionalString.allocationSize(value.`lightningAddress`)
    )

    override fun write(value: OldApp, buf: ByteBuffer) {
        FfiConverterOptionalString.write(value.`database`, buf)
        FfiConverterOptionalString.write(value.`ownerPinHash`, buf)
        FfiConverterOptionalString.write(value.`cashierPinHash`, buf)
        FfiConverterOptionalString.write(value.`promptpayId`, buf)
        FfiConverterOptionalString.write(value.`lightningAddress`, buf)
    }
}




public object FfiConverterTypeOptionChoice: FfiConverterRustBuffer<OptionChoice> {
    override fun read(buf: ByteBuffer): OptionChoice {
        return OptionChoice(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: OptionChoice): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterLong.allocationSize(value.`priceDeltaSatang`)
    )

    override fun write(value: OptionChoice, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterLong.write(value.`priceDeltaSatang`, buf)
    }
}




public object FfiConverterTypeOptionGroup: FfiConverterRustBuffer<OptionGroup> {
    override fun read(buf: ByteBuffer): OptionGroup {
        return OptionGroup(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterSequenceTypeOptionChoice.read(buf),
        )
    }

    override fun allocationSize(value: OptionGroup): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterBoolean.allocationSize(value.`required`) +
            FfiConverterBoolean.allocationSize(value.`multiple`) +
            FfiConverterSequenceTypeOptionChoice.allocationSize(value.`items`)
    )

    override fun write(value: OptionGroup, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterBoolean.write(value.`required`, buf)
        FfiConverterBoolean.write(value.`multiple`, buf)
        FfiConverterSequenceTypeOptionChoice.write(value.`items`, buf)
    }
}




public object FfiConverterTypeOwnerKey: FfiConverterRustBuffer<OwnerKey> {
    override fun read(buf: ByteBuffer): OwnerKey {
        return OwnerKey(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: OwnerKey): ULong = (
            FfiConverterString.allocationSize(value.`staffId`) +
            FfiConverterString.allocationSize(value.`pin`)
    )

    override fun write(value: OwnerKey, buf: ByteBuffer) {
        FfiConverterString.write(value.`staffId`, buf)
        FfiConverterString.write(value.`pin`, buf)
    }
}




public object FfiConverterTypePaymentView: FfiConverterRustBuffer<PaymentView> {
    override fun read(buf: ByteBuffer): PaymentView {
        return PaymentView(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterOptionalUInt.read(buf),
            FfiConverterSequenceUInt.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterOptionalDouble.read(buf),
            FfiConverterOptionalLong.read(buf),
        )
    }

    override fun allocationSize(value: PaymentView): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`method`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterLong.allocationSize(value.`amountSatang`) +
            FfiConverterOptionalUInt.allocationSize(value.`person`) +
            FfiConverterSequenceUInt.allocationSize(value.`units`) +
            FfiConverterOptionalLong.allocationSize(value.`serial`) +
            FfiConverterOptionalString.allocationSize(value.`promptpayPayload`) +
            FfiConverterOptionalString.allocationSize(value.`lightningInvoice`) +
            FfiConverterOptionalLong.allocationSize(value.`amountSat`) +
            FfiConverterOptionalDouble.allocationSize(value.`btcRateThb`) +
            FfiConverterOptionalLong.allocationSize(value.`expiresAt`)
    )

    override fun write(value: PaymentView, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`method`, buf)
        FfiConverterString.write(value.`status`, buf)
        FfiConverterLong.write(value.`amountSatang`, buf)
        FfiConverterOptionalUInt.write(value.`person`, buf)
        FfiConverterSequenceUInt.write(value.`units`, buf)
        FfiConverterOptionalLong.write(value.`serial`, buf)
        FfiConverterOptionalString.write(value.`promptpayPayload`, buf)
        FfiConverterOptionalString.write(value.`lightningInvoice`, buf)
        FfiConverterOptionalLong.write(value.`amountSat`, buf)
        FfiConverterOptionalDouble.write(value.`btcRateThb`, buf)
        FfiConverterOptionalLong.write(value.`expiresAt`, buf)
    }
}




public object FfiConverterTypeQrCode: FfiConverterRustBuffer<QrCode> {
    override fun read(buf: ByteBuffer): QrCode {
        return QrCode(
            FfiConverterUInt.read(buf),
            FfiConverterSequenceBoolean.read(buf),
        )
    }

    override fun allocationSize(value: QrCode): ULong = (
            FfiConverterUInt.allocationSize(value.`size`) +
            FfiConverterSequenceBoolean.allocationSize(value.`modules`)
    )

    override fun write(value: QrCode, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`size`, buf)
        FfiConverterSequenceBoolean.write(value.`modules`, buf)
    }
}




public object FfiConverterTypeShopSettings: FfiConverterRustBuffer<ShopSettings> {
    override fun read(buf: ByteBuffer): ShopSettings {
        return ShopSettings(
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: ShopSettings): ULong = (
            FfiConverterString.allocationSize(value.`shopName`) +
            FfiConverterOptionalString.allocationSize(value.`taxId`) +
            FfiConverterUInt.allocationSize(value.`vatBp`) +
            FfiConverterBoolean.allocationSize(value.`vatIncluded`) +
            FfiConverterUInt.allocationSize(value.`serviceChargeBp`) +
            FfiConverterBoolean.allocationSize(value.`tablesEnabled`) +
            FfiConverterUInt.allocationSize(value.`tableCount`) +
            FfiConverterOptionalString.allocationSize(value.`promptpayId`) +
            FfiConverterOptionalString.allocationSize(value.`lightningAddress`)
    )

    override fun write(value: ShopSettings, buf: ByteBuffer) {
        FfiConverterString.write(value.`shopName`, buf)
        FfiConverterOptionalString.write(value.`taxId`, buf)
        FfiConverterUInt.write(value.`vatBp`, buf)
        FfiConverterBoolean.write(value.`vatIncluded`, buf)
        FfiConverterUInt.write(value.`serviceChargeBp`, buf)
        FfiConverterBoolean.write(value.`tablesEnabled`, buf)
        FfiConverterUInt.write(value.`tableCount`, buf)
        FfiConverterOptionalString.write(value.`promptpayId`, buf)
        FfiConverterOptionalString.write(value.`lightningAddress`, buf)
    }
}




public object FfiConverterTypeStaffMember: FfiConverterRustBuffer<StaffMember> {
    override fun read(buf: ByteBuffer): StaffMember {
        return StaffMember(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeRole.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: StaffMember): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterTypeRole.allocationSize(value.`role`) +
            FfiConverterBoolean.allocationSize(value.`active`) +
            FfiConverterBoolean.allocationSize(value.`hasPin`)
    )

    override fun write(value: StaffMember, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterTypeRole.write(value.`role`, buf)
        FfiConverterBoolean.write(value.`active`, buf)
        FfiConverterBoolean.write(value.`hasPin`, buf)
    }
}




public object FfiConverterTypeTableView: FfiConverterRustBuffer<TableView> {
    override fun read(buf: ByteBuffer): TableView {
        return TableView(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: TableView): ULong = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterOptionalString.allocationSize(value.`openOrderId`) +
            FfiConverterBoolean.allocationSize(value.`hasDraft`)
    )

    override fun write(value: TableView, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`name`, buf)
        FfiConverterOptionalString.write(value.`openOrderId`, buf)
        FfiConverterBoolean.write(value.`hasDraft`, buf)
    }
}




public object FfiConverterTypeTotals: FfiConverterRustBuffer<Totals> {
    override fun read(buf: ByteBuffer): Totals {
        return Totals(
            FfiConverterLong.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: Totals): ULong = (
            FfiConverterLong.allocationSize(value.`netSatang`) +
            FfiConverterUInt.allocationSize(value.`billCount`) +
            FfiConverterLong.allocationSize(value.`averageSatang`)
    )

    override fun write(value: Totals, buf: ByteBuffer) {
        FfiConverterLong.write(value.`netSatang`, buf)
        FfiConverterUInt.write(value.`billCount`, buf)
        FfiConverterLong.write(value.`averageSatang`, buf)
    }
}





public object FfiConverterTypeLightningStatus : FfiConverterRustBuffer<LightningStatus>{
    override fun read(buf: ByteBuffer): LightningStatus {
        return when(buf.getInt()) {
            1 -> LightningStatus.Pending(
                FfiConverterBoolean.read(buf),
                )
            2 -> LightningStatus.Paid
            3 -> LightningStatus.Over
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: LightningStatus): ULong = when(value) {
        is LightningStatus.Pending -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterBoolean.allocationSize(value.`automatic`)
            )
        }
        is LightningStatus.Paid -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is LightningStatus.Over -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
    }

    override fun write(value: LightningStatus, buf: ByteBuffer) {
        when(value) {
            is LightningStatus.Pending -> {
                buf.putInt(1)
                FfiConverterBoolean.write(value.`automatic`, buf)
                Unit
            }
            is LightningStatus.Paid -> {
                buf.putInt(2)
                Unit
            }
            is LightningStatus.Over -> {
                buf.putInt(3)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}




public object MekhaExceptionErrorHandler : UniffiRustCallStatusErrorHandler<MekhaException> {
    override fun lift(errorBuf: RustBufferByValue): MekhaException = FfiConverterTypeMekhaError.lift(errorBuf)
}

public object FfiConverterTypeMekhaError : FfiConverterRustBuffer<MekhaException> {
    override fun read(buf: ByteBuffer): MekhaException {
        return when (buf.getInt()) {
            1 -> MekhaException.Database(
                FfiConverterString.read(buf),
                )
            2 -> MekhaException.Invalid(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: MekhaException): ULong {
        return when (value) {
            is MekhaException.Database -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is MekhaException.Invalid -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: MekhaException, buf: ByteBuffer) {
        when (value) {
            is MekhaException.Database -> {
                buf.putInt(1)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is MekhaException.Invalid -> {
                buf.putInt(2)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypePeriod : FfiConverterRustBuffer<Period>{
    override fun read(buf: ByteBuffer): Period {
        return when(buf.getInt()) {
            1 -> Period.Today
            2 -> Period.Yesterday
            3 -> Period.LastDays(
                FfiConverterUInt.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: Period): ULong = when(value) {
        is Period.Today -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is Period.Yesterday -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is Period.LastDays -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterUInt.allocationSize(value.`days`)
            )
        }
    }

    override fun write(value: Period, buf: ByteBuffer) {
        when(value) {
            is Period.Today -> {
                buf.putInt(1)
                Unit
            }
            is Period.Yesterday -> {
                buf.putInt(2)
                Unit
            }
            is Period.LastDays -> {
                buf.putInt(3)
                FfiConverterUInt.write(value.`days`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypePlan : FfiConverterRustBuffer<Plan>{
    override fun read(buf: ByteBuffer): Plan {
        return when(buf.getInt()) {
            1 -> Plan.Whole
            2 -> Plan.Equal(
                FfiConverterUInt.read(buf),
                )
            3 -> Plan.ByUnits
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: Plan): ULong = when(value) {
        is Plan.Whole -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is Plan.Equal -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterUInt.allocationSize(value.`people`)
            )
        }
        is Plan.ByUnits -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
    }

    override fun write(value: Plan, buf: ByteBuffer) {
        when(value) {
            is Plan.Whole -> {
                buf.putInt(1)
                Unit
            }
            is Plan.Equal -> {
                buf.putInt(2)
                FfiConverterUInt.write(value.`people`, buf)
                Unit
            }
            is Plan.ByUnits -> {
                buf.putInt(3)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypeRole: FfiConverterRustBuffer<Role> {
    override fun read(buf: ByteBuffer): Role = try {
        Role.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Role): ULong = 4UL

    override fun write(value: Role, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeTarget : FfiConverterRustBuffer<Target>{
    override fun read(buf: ByteBuffer): Target {
        return when(buf.getInt()) {
            1 -> Target.Remaining
            2 -> Target.Person(
                FfiConverterUInt.read(buf),
                )
            3 -> Target.Units(
                FfiConverterSequenceUInt.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: Target): ULong = when(value) {
        is Target.Remaining -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is Target.Person -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterUInt.allocationSize(value.`index`)
            )
        }
        is Target.Units -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterSequenceUInt.allocationSize(value.`indices`)
            )
        }
    }

    override fun write(value: Target, buf: ByteBuffer) {
        when(value) {
            is Target.Remaining -> {
                buf.putInt(1)
                Unit
            }
            is Target.Person -> {
                buf.putInt(2)
                FfiConverterUInt.write(value.`index`, buf)
                Unit
            }
            is Target.Units -> {
                buf.putInt(3)
                FfiConverterSequenceUInt.write(value.`indices`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





public object FfiConverterTypeThemeMode: FfiConverterRustBuffer<ThemeMode> {
    override fun read(buf: ByteBuffer): ThemeMode = try {
        ThemeMode.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ThemeMode): ULong = 4UL

    override fun write(value: ThemeMode, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




public object FfiConverterOptionalUInt: FfiConverterRustBuffer<kotlin.UInt?> {
    override fun read(buf: ByteBuffer): kotlin.UInt? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterUInt.read(buf)
    }

    override fun allocationSize(value: kotlin.UInt?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterUInt.allocationSize(value)
        }
    }

    override fun write(value: kotlin.UInt?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterUInt.write(value, buf)
        }
    }
}




public object FfiConverterOptionalLong: FfiConverterRustBuffer<kotlin.Long?> {
    override fun read(buf: ByteBuffer): kotlin.Long? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterLong.read(buf)
    }

    override fun allocationSize(value: kotlin.Long?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterLong.allocationSize(value)
        }
    }

    override fun write(value: kotlin.Long?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterLong.write(value, buf)
        }
    }
}




public object FfiConverterOptionalDouble: FfiConverterRustBuffer<kotlin.Double?> {
    override fun read(buf: ByteBuffer): kotlin.Double? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterDouble.read(buf)
    }

    override fun allocationSize(value: kotlin.Double?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterDouble.allocationSize(value)
        }
    }

    override fun write(value: kotlin.Double?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterDouble.write(value, buf)
        }
    }
}




public object FfiConverterOptionalString: FfiConverterRustBuffer<kotlin.String?> {
    override fun read(buf: ByteBuffer): kotlin.String? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterString.read(buf)
    }

    override fun allocationSize(value: kotlin.String?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterString.allocationSize(value)
        }
    }

    override fun write(value: kotlin.String?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterString.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeAdopted: FfiConverterRustBuffer<Adopted?> {
    override fun read(buf: ByteBuffer): Adopted? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeAdopted.read(buf)
    }

    override fun allocationSize(value: Adopted?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeAdopted.allocationSize(value)
        }
    }

    override fun write(value: Adopted?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeAdopted.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeDiscountInput: FfiConverterRustBuffer<DiscountInput?> {
    override fun read(buf: ByteBuffer): DiscountInput? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeDiscountInput.read(buf)
    }

    override fun allocationSize(value: DiscountInput?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeDiscountInput.allocationSize(value)
        }
    }

    override fun write(value: DiscountInput?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeDiscountInput.write(value, buf)
        }
    }
}




public object FfiConverterOptionalTypeTotals: FfiConverterRustBuffer<Totals?> {
    override fun read(buf: ByteBuffer): Totals? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeTotals.read(buf)
    }

    override fun allocationSize(value: Totals?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeTotals.allocationSize(value)
        }
    }

    override fun write(value: Totals?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeTotals.write(value, buf)
        }
    }
}




public object FfiConverterSequenceUInt: FfiConverterRustBuffer<List<kotlin.UInt>> {
    override fun read(buf: ByteBuffer): List<kotlin.UInt> {
        val len = buf.getInt()
        return List<kotlin.UInt>(len) {
            FfiConverterUInt.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.UInt>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterUInt.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.UInt>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterUInt.write(it, buf)
        }
    }
}




public object FfiConverterSequenceLong: FfiConverterRustBuffer<List<kotlin.Long>> {
    override fun read(buf: ByteBuffer): List<kotlin.Long> {
        val len = buf.getInt()
        return List<kotlin.Long>(len) {
            FfiConverterLong.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.Long>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterLong.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.Long>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterLong.write(it, buf)
        }
    }
}




public object FfiConverterSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>> {
    override fun read(buf: ByteBuffer): List<kotlin.Boolean> {
        val len = buf.getInt()
        return List<kotlin.Boolean>(len) {
            FfiConverterBoolean.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.Boolean>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterBoolean.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.Boolean>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterBoolean.write(it, buf)
        }
    }
}




public object FfiConverterSequenceString: FfiConverterRustBuffer<List<kotlin.String>> {
    override fun read(buf: ByteBuffer): List<kotlin.String> {
        val len = buf.getInt()
        return List<kotlin.String>(len) {
            FfiConverterString.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.String>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterString.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.String>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterString.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeAuditView: FfiConverterRustBuffer<List<AuditView>> {
    override fun read(buf: ByteBuffer): List<AuditView> {
        val len = buf.getInt()
        return List<AuditView>(len) {
            FfiConverterTypeAuditView.read(buf)
        }
    }

    override fun allocationSize(value: List<AuditView>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeAuditView.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<AuditView>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeAuditView.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeBackupFile: FfiConverterRustBuffer<List<BackupFile>> {
    override fun read(buf: ByteBuffer): List<BackupFile> {
        val len = buf.getInt()
        return List<BackupFile>(len) {
            FfiConverterTypeBackupFile.read(buf)
        }
    }

    override fun allocationSize(value: List<BackupFile>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeBackupFile.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<BackupFile>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeBackupFile.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeBar: FfiConverterRustBuffer<List<Bar>> {
    override fun read(buf: ByteBuffer): List<Bar> {
        val len = buf.getInt()
        return List<Bar>(len) {
            FfiConverterTypeBar.read(buf)
        }
    }

    override fun allocationSize(value: List<Bar>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeBar.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Bar>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeBar.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeBestSeller: FfiConverterRustBuffer<List<BestSeller>> {
    override fun read(buf: ByteBuffer): List<BestSeller> {
        val len = buf.getInt()
        return List<BestSeller>(len) {
            FfiConverterTypeBestSeller.read(buf)
        }
    }

    override fun allocationSize(value: List<BestSeller>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeBestSeller.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<BestSeller>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeBestSeller.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeBillView: FfiConverterRustBuffer<List<BillView>> {
    override fun read(buf: ByteBuffer): List<BillView> {
        val len = buf.getInt()
        return List<BillView>(len) {
            FfiConverterTypeBillView.read(buf)
        }
    }

    override fun allocationSize(value: List<BillView>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeBillView.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<BillView>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeBillView.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeCartLineView: FfiConverterRustBuffer<List<CartLineView>> {
    override fun read(buf: ByteBuffer): List<CartLineView> {
        val len = buf.getInt()
        return List<CartLineView>(len) {
            FfiConverterTypeCartLineView.read(buf)
        }
    }

    override fun allocationSize(value: List<CartLineView>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeCartLineView.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<CartLineView>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeCartLineView.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeCategory: FfiConverterRustBuffer<List<Category>> {
    override fun read(buf: ByteBuffer): List<Category> {
        val len = buf.getInt()
        return List<Category>(len) {
            FfiConverterTypeCategory.read(buf)
        }
    }

    override fun allocationSize(value: List<Category>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeCategory.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Category>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeCategory.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeChosenOption: FfiConverterRustBuffer<List<ChosenOption>> {
    override fun read(buf: ByteBuffer): List<ChosenOption> {
        val len = buf.getInt()
        return List<ChosenOption>(len) {
            FfiConverterTypeChosenOption.read(buf)
        }
    }

    override fun allocationSize(value: List<ChosenOption>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeChosenOption.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ChosenOption>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeChosenOption.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeHistoryRow: FfiConverterRustBuffer<List<HistoryRow>> {
    override fun read(buf: ByteBuffer): List<HistoryRow> {
        val len = buf.getInt()
        return List<HistoryRow>(len) {
            FfiConverterTypeHistoryRow.read(buf)
        }
    }

    override fun allocationSize(value: List<HistoryRow>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeHistoryRow.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<HistoryRow>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeHistoryRow.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeMenuItem: FfiConverterRustBuffer<List<MenuItem>> {
    override fun read(buf: ByteBuffer): List<MenuItem> {
        val len = buf.getInt()
        return List<MenuItem>(len) {
            FfiConverterTypeMenuItem.read(buf)
        }
    }

    override fun allocationSize(value: List<MenuItem>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeMenuItem.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<MenuItem>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeMenuItem.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeMethodShare: FfiConverterRustBuffer<List<MethodShare>> {
    override fun read(buf: ByteBuffer): List<MethodShare> {
        val len = buf.getInt()
        return List<MethodShare>(len) {
            FfiConverterTypeMethodShare.read(buf)
        }
    }

    override fun allocationSize(value: List<MethodShare>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeMethodShare.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<MethodShare>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeMethodShare.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeOptionChoice: FfiConverterRustBuffer<List<OptionChoice>> {
    override fun read(buf: ByteBuffer): List<OptionChoice> {
        val len = buf.getInt()
        return List<OptionChoice>(len) {
            FfiConverterTypeOptionChoice.read(buf)
        }
    }

    override fun allocationSize(value: List<OptionChoice>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeOptionChoice.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<OptionChoice>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeOptionChoice.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeOptionGroup: FfiConverterRustBuffer<List<OptionGroup>> {
    override fun read(buf: ByteBuffer): List<OptionGroup> {
        val len = buf.getInt()
        return List<OptionGroup>(len) {
            FfiConverterTypeOptionGroup.read(buf)
        }
    }

    override fun allocationSize(value: List<OptionGroup>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeOptionGroup.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<OptionGroup>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeOptionGroup.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypePaymentView: FfiConverterRustBuffer<List<PaymentView>> {
    override fun read(buf: ByteBuffer): List<PaymentView> {
        val len = buf.getInt()
        return List<PaymentView>(len) {
            FfiConverterTypePaymentView.read(buf)
        }
    }

    override fun allocationSize(value: List<PaymentView>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypePaymentView.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<PaymentView>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypePaymentView.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeStaffMember: FfiConverterRustBuffer<List<StaffMember>> {
    override fun read(buf: ByteBuffer): List<StaffMember> {
        val len = buf.getInt()
        return List<StaffMember>(len) {
            FfiConverterTypeStaffMember.read(buf)
        }
    }

    override fun allocationSize(value: List<StaffMember>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeStaffMember.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<StaffMember>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeStaffMember.write(it, buf)
        }
    }
}




public object FfiConverterSequenceTypeTableView: FfiConverterRustBuffer<List<TableView>> {
    override fun read(buf: ByteBuffer): List<TableView> {
        val len = buf.getInt()
        return List<TableView>(len) {
            FfiConverterTypeTableView.read(buf)
        }
    }

    override fun allocationSize(value: List<TableView>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeTableView.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<TableView>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeTableView.write(it, buf)
        }
    }
}


/**
 * Fetches what `address` accepts. Blocks on the network for up to about 15 seconds; call it off
 * the main thread.
 */
@Throws(MekhaException::class)
public actual fun `checkLightningAddress`(`address`: kotlin.String): LightningCheck {
    return FfiConverterTypeLightningCheck.lift(uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_check_lightning_address(
            FfiConverterString.lower(`address`),
            uniffiRustCallStatus,
        )
    })
}

public actual fun `clearCrashReport`(`dir`: kotlin.String) {
    uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_clear_crash_report(
            FfiConverterString.lower(`dir`),
            uniffiRustCallStatus,
        )
    }
}

/**
 * A link that opens a new GitHub issue with `report` filled in, cut short if GitHub would refuse it.
 */
public actual fun `crashIssueUrl`(`report`: kotlin.String): kotlin.String {
    return FfiConverterString.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_crash_issue_url(
            FfiConverterString.lower(`report`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * Remembers each panic's message and place for the next crash report, then runs the previous hook.
 */
public actual fun `installPanicHook`() {
    uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_install_panic_hook(
            uniffiRustCallStatus,
        )
    }
}

/**
 * Panics on purpose, so a dev build can prove the report path end to end. The app offers it only in dev builds.
 */
public actual fun `panicForTest`() {
    uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_panic_for_test(
            uniffiRustCallStatus,
        )
    }
}

/**
 * "70", "69.5", "1,290.00", "฿ 45" as satang. `None` for anything that is not a non-negative amount
 * with at most two decimals.
 */
public actual fun `parseBaht`(`text`: kotlin.String): kotlin.Long? {
    return FfiConverterOptionalLong.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_parse_baht(
            FfiConverterString.lower(`text`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * The report the last crash left behind, if the shop has not yet sent or dismissed it.
 */
public actual fun `pendingCrashReport`(`dir`: kotlin.String): kotlin.String? {
    return FfiConverterOptionalString.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_pending_crash_report(
            FfiConverterString.lower(`dir`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * The modules of a QR code for `text`, medium error correction, without the quiet zone.
 */
@Throws(MekhaException::class)
public actual fun `qrCode`(`text`: kotlin.String): QrCode {
    return FfiConverterTypeQrCode.lift(uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_qr_code(
            FfiConverterString.lower(`text`),
            uniffiRustCallStatus,
        )
    })
}

@Throws(MekhaException::class)
public actual fun `readTextFile`(`path`: kotlin.String): kotlin.String {
    return FfiConverterString.lift(uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_read_text_file(
            FfiConverterString.lower(`path`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * Called from the platform's crash hook, just before the app dies. Overwrites any earlier report.
 */
public actual fun `recordCrash`(`dir`: kotlin.String, `context`: CrashContext, `trace`: kotlin.String) {
    uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_record_crash(
            FfiConverterString.lower(`dir`),
            FfiConverterTypeCrashContext.lower(`context`),
            FfiConverterString.lower(`trace`),
            uniffiRustCallStatus,
        )
    }
}

/**
 * Writes `text` to `path`, replacing what was there, creating the folder if needed.
 */
@Throws(MekhaException::class)
public actual fun `writeTextFile`(`path`: kotlin.String, `text`: kotlin.String) {
    uniffiRustCallWithError(MekhaExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.uniffi_mekha_ffi_fn_func_write_text_file(
            FfiConverterString.lower(`path`),
            FfiConverterString.lower(`text`),
            uniffiRustCallStatus,
        )
    }
}


// Async support