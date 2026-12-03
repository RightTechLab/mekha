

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

public class InternalException(message: String) : kotlin.Exception(message)

// Public interface members begin here.


// Interface implemented by anything that can contain an object reference.
//
// Such types expose a `destroy()` method that must be called to cleanly
// dispose of the contained objects. Failure to call this method may result
// in memory leaks.
//
// The easiest way to ensure this method is called is to use the `.use`
// helper method to execute a block and destroy the object at the end.
@OptIn(ExperimentalStdlibApi::class)
public interface Disposable : AutoCloseable {
    public fun destroy()
    override fun close(): Unit = destroy()
    public companion object {
        internal fun destroy(vararg args: Any?) {
            for (arg in args) {
                when (arg) {
                    is Disposable -> arg.destroy()
                    is ArrayList<*> -> {
                        for (idx in arg.indices) {
                            val element = arg[idx]
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for (element in arg.values) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Array<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Iterable<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(kotlin.contracts.ExperimentalContracts::class)
public inline fun <T : Disposable?, R> T.use(block: (T) -> R): R {
    kotlin.contracts.contract {
        callsInPlace(block, kotlin.contracts.InvocationKind.EXACTLY_ONCE)
    }
    return try {
        block(this)
    } finally {
        try {
            // N.B. our implementation is on the nullable type `Disposable?`.
            this?.destroy()
        } catch (e: Throwable) {
            // swallow
        }
    }
}

/** Used to instantiate an interface without an actual pointer, for fakes in tests, mostly. */
public object NoPointer













/**
 * Implemented on the platform side with the Keystore or the Keychain.
 */
public interface SecretStore {
    
    public fun `put`(`key`: kotlin.String, `value`: kotlin.String)
    
    public fun `get`(`key`: kotlin.String): kotlin.String?
    
    public companion object
}


/**
 * Implemented on the platform side with the Keystore or the Keychain.
 */
public expect open class SecretStoreImpl: Disposable, SecretStore {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    public override fun `put`(`key`: kotlin.String, `value`: kotlin.String)
    
    public override fun `get`(`key`: kotlin.String): kotlin.String?
    

    
    public companion object
}





public data class CartLine (
    var `unitPriceSatang`: kotlin.Long, 
    var `quantity`: kotlin.UInt, 
    var `optionDeltasSatang`: List<kotlin.Long>
) {
    public companion object
}




public data class PricingSettings (
    var `serviceChargeBp`: kotlin.UInt, 
    var `vatBp`: kotlin.UInt, 
    var `vatIncluded`: kotlin.Boolean
) {
    public companion object
}




public data class Quote (
    var `subtotalSatang`: kotlin.Long, 
    var `discountSatang`: kotlin.Long, 
    var `serviceChargeSatang`: kotlin.Long, 
    var `vatSatang`: kotlin.Long, 
    var `totalSatang`: kotlin.Long
) {
    public companion object
}





public sealed class Discount {
    
    public data class PercentBp(
        val `bp`: kotlin.UInt,
    ) : Discount() {
    }
    
    public data class FixedSatang(
        val `satang`: kotlin.Long,
    ) : Discount() {
    }
    
}







public sealed class MekhaException: kotlin.Exception() {
    
    public class Network(
        public val `reason`: kotlin.String,
    ) : MekhaException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Database(
        public val `reason`: kotlin.String,
    ) : MekhaException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
}









/**
 * Opens (or creates) a SQLite file, appends one row, and returns the row count.
 */
@Throws(MekhaException::class)
public expect fun `dbAppendAndCount`(`path`: kotlin.String, `note`: kotlin.String): kotlin.Long

@Throws(MekhaException::class, kotlin.coroutines.cancellation.CancellationException::class)
public expect suspend fun `fetchBtcThb`(): kotlin.Double

public expect fun `quote`(`lines`: List<CartLine>, `discount`: Discount?, `settings`: PricingSettings): Quote

public expect fun `secretRoundtrip`(`store`: SecretStore, `key`: kotlin.String, `value`: kotlin.String): kotlin.String?

/**
 * The price of each single unit after the bill's adjustments, in line order.
 */
public expect fun `splitByUnits`(`totalSatang`: kotlin.Long, `lines`: List<CartLine>): List<kotlin.Long>

/**
 * Even split; earlier people pay the leftover satang. Zero people gives an empty list.
 */
public expect fun `splitEqual`(`totalSatang`: kotlin.Long, `people`: kotlin.UInt): List<kotlin.Long>

