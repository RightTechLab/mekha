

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
 * Implemented on the platform side with the Keychain or the Keystore.
 */
public interface SecretStore {
    
    public fun `put`(`key`: kotlin.String, `value`: kotlin.String)
    
    public fun `get`(`key`: kotlin.String): kotlin.String?
    
    public fun `remove`(`key`: kotlin.String)
    
    public companion object
}


/**
 * Implemented on the platform side with the Keychain or the Keystore.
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
    
    public override fun `remove`(`key`: kotlin.String)
    

    
    public companion object
}




/**
 * The shop's data on this device: one SQLite file, plus secrets kept by the platform.
 */
public interface ShopInterface {
    
    @Throws(MekhaException::class)
    public fun `addAmountToCart`(`orderId`: kotlin.String, `amountSatang`: kotlin.Long, `note`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public fun `addMenuToCart`(`orderId`: kotlin.String, `menuId`: kotlin.String, `optionIds`: List<kotlin.String>, `quantity`: kotlin.UInt, `note`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public fun `addStaff`(`owner`: OwnerKey, `name`: kotlin.String, `role`: Role, `pin`: kotlin.String): StaffMember
    
    /**
     * Takes over the old app's data, once, on a shop that has no owner PIN yet. Returns `None` when
     * there was nothing to do. If it stops part way, the next launch runs it again from the start.
     */
    @Throws(MekhaException::class)
    public fun `adoptOldApp`(`old`: OldApp): Adopted?
    
    @Throws(MekhaException::class)
    public fun `archiveMenu`(`menuId`: kotlin.String)
    
    @Throws(MekhaException::class)
    public fun `audit`(`orderId`: kotlin.String): List<AuditView>
    
    /**
     * Backs up into `dir` unless it already has a backup from today. Returns the new file, if any.
     */
    @Throws(MekhaException::class)
    public fun `autoBackup`(`dir`: kotlin.String): kotlin.String?
    
    /**
     * Back to editing the cart. Refused once a payment is pending or completed.
     */
    @Throws(MekhaException::class)
    public fun `backToCart`(`orderId`: kotlin.String)
    
    /**
     * Copies the whole shop into `dir` and returns the file. Keeps the newest seven.
     */
    @Throws(MekhaException::class)
    public fun `backupNow`(`dir`: kotlin.String): kotlin.String
    
    /**
     * The backups in `dir`, newest first.
     */
    public fun `backups`(`dir`: kotlin.String): List<BackupFile>
    
    @Throws(MekhaException::class)
    public fun `bill`(`orderId`: kotlin.String): BillView
    
    @Throws(MekhaException::class)
    public fun `cancelPayment`(`paymentId`: kotlin.String): BillView
    
    /**
     * The cart of a table, or of the counter when `table_id` is null. Made on first use.
     */
    @Throws(MekhaException::class)
    public fun `cart`(`tableId`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public fun `categories`(): List<Category>
    
    /**
     * The cashier saw the money arrive. Confirming twice changes nothing.
     */
    @Throws(MekhaException::class)
    public fun `confirmPayment`(`paymentId`: kotlin.String): BillView
    
    /**
     * `methods` empty means every method, and `cashier` none means everyone's sales.
     */
    @Throws(MekhaException::class)
    public fun `dashboard`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): Dashboard
    
    @Throws(MekhaException::class)
    public fun `deleteCategory`(`categoryId`: kotlin.String)
    
    @Throws(MekhaException::class)
    public fun `exportMenuJson`(`withTables`: kotlin.Boolean, `exportedAt`: kotlin.String): kotlin.String
    
    /**
     * Payments of a period, newest first. `methods` empty means every method, and `cashier` none
     * means everyone's. Voided and cancelled payments are left out unless `include_voided`.
     */
    @Throws(MekhaException::class)
    public fun `history`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?, `includeVoided`: kotlin.Boolean): History
    
    @Throws(MekhaException::class)
    public fun `importMenuJson`(`json`: kotlin.String): ImportReport
    
    /**
     * Completed Lightning payments of the period, as CSV.
     */
    @Throws(MekhaException::class)
    public fun `lightningReportCsv`(`period`: Period): kotlin.String
    
    /**
     * The same report as an HTML page to print or turn into a PDF.
     */
    @Throws(MekhaException::class)
    public fun `lightningReportHtml`(`period`: Period): kotlin.String
    
    @Throws(MekhaException::class)
    public fun `menuOptions`(`menuId`: kotlin.String): List<OptionGroup>
    
    /**
     * Every menu not deleted, on sale or not.
     */
    @Throws(MekhaException::class)
    public fun `menus`(): List<MenuItem>
    
    /**
     * What the till offers.
     */
    @Throws(MekhaException::class)
    public fun `menusOnSale`(): List<MenuItem>
    
    /**
     * No active owner has a PIN, so nobody could open settings: the app asks for one first.
     */
    @Throws(MekhaException::class)
    public fun `needsFirstOwner`(): kotlin.Boolean
    
    /**
     * Bills started at the till and not yet paid in full, oldest first.
     */
    @Throws(MekhaException::class)
    public fun `openBills`(): List<BillView>
    
    /**
     * Asks the shop's Lightning Address for an invoice for `target` and records it as a pending
     * payment. Blocks on the network (rate, LNURL) for up to about 30 seconds: call it off the
     * main thread.
     */
    @Throws(MekhaException::class)
    public fun `openLightning`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * A pending PromptPay payment with its QR payload, for the cashier to confirm after reading
     * the customer's slip.
     */
    @Throws(MekhaException::class)
    public fun `openPromptpay`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * Cash in hand: recorded as received at once.
     */
    @Throws(MekhaException::class)
    public fun `payCash`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * The receipt of one payment, with the whole bill, as an HTML page.
     */
    @Throws(MekhaException::class)
    public fun `receiptHtml`(`paymentId`: kotlin.String): kotlin.String
    
    @Throws(MekhaException::class)
    public fun `renameStaff`(`owner`: OwnerKey, `staffId`: kotlin.String, `name`: kotlin.String)
    
    @Throws(MekhaException::class)
    public fun `reorderCategories`(`ids`: List<kotlin.String>)
    
    /**
     * For someone who forgot their PIN, or who has none yet.
     */
    @Throws(MekhaException::class)
    public fun `resetStaffPin`(`owner`: OwnerKey, `staffId`: kotlin.String, `pin`: kotlin.String)
    
    /**
     * Replaces the shop with the backup at `path`, after backing up what is here now into
     * `backup_dir`. A file that is not a Mekha backup changes nothing. Old backups are pruned
     * only afterwards, since `path` may be one of them.
     */
    @Throws(MekhaException::class)
    public fun `restore`(`path`: kotlin.String, `backupDir`: kotlin.String)
    
    @Throws(MekhaException::class)
    public fun `saveCategory`(`category`: Category)
    
    /**
     * Saves a menu and replaces its option groups.
     */
    @Throws(MekhaException::class)
    public fun `saveMenu`(`menu`: MenuItem, `groups`: List<OptionGroup>)
    
    /**
     * Saves every setting at once, after checking the PromptPay ID and Lightning Address.
     */
    @Throws(MekhaException::class)
    public fun `saveSettings`(`s`: ShopSettings)
    
    @Throws(MekhaException::class)
    public fun `setAvailable`(`menuId`: kotlin.String, `available`: kotlin.Boolean)
    
    /**
     * Changes the discount of an open bill that has no payments yet, and prices it again.
     */
    @Throws(MekhaException::class)
    public fun `setBillDiscount`(`orderId`: kotlin.String, `discount`: DiscountInput?): BillView
    
    /**
     * Zero removes the line.
     */
    @Throws(MekhaException::class)
    public fun `setCartQuantity`(`orderId`: kotlin.String, `lineId`: kotlin.String, `quantity`: kotlin.UInt): CartView
    
    /**
     * Gives the first active owner a PIN. Refused once any active owner has one.
     */
    @Throws(MekhaException::class)
    public fun `setFirstOwnerPin`(`pin`: kotlin.String): StaffMember
    
    /**
     * Replaces the photo only if the stored value still equals `expected`.
     */
    @Throws(MekhaException::class)
    public fun `setMenuPhotoIf`(`menuId`: kotlin.String, `expected`: kotlin.String?, `photo`: kotlin.String?): kotlin.Boolean
    
    @Throws(MekhaException::class)
    public fun `setSplit`(`orderId`: kotlin.String, `split`: Plan): BillView
    
    /**
     * Turning someone off keeps their PIN, so turning them back on needs no new one.
     */
    @Throws(MekhaException::class)
    public fun `setStaffActive`(`owner`: OwnerKey, `staffId`: kotlin.String, `active`: kotlin.Boolean)
    
    @Throws(MekhaException::class)
    public fun `setTheme`(`theme`: ThemeMode)
    
    @Throws(MekhaException::class)
    public fun `settings`(): ShopSettings
    
    /**
     * Everyone, active or not, owners first. The lock screen shows those active with a PIN.
     */
    @Throws(MekhaException::class)
    public fun `staff`(): List<StaffMember>
    
    /**
     * Freezes the cart's prices with today's settings and opens it for payment.
     */
    @Throws(MekhaException::class)
    public fun `startCheckout`(`orderId`: kotlin.String): BillView
    
    @Throws(MekhaException::class)
    public fun `tables`(): List<TableView>
    
    @Throws(MekhaException::class)
    public fun `theme`(): ThemeMode
    
    /**
     * Every payment of the period, of the given methods (all when empty) and cashier (everyone's
     * when none), as CSV for Excel.
     */
    @Throws(MekhaException::class)
    public fun `transactionsCsv`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): kotlin.String
    
    /**
     * True when `pin` is this active person's PIN. A PIN carried over from the old app is upgraded
     * to Argon2 on its first use.
     */
    public fun `unlock`(`staffId`: kotlin.String, `pin`: kotlin.String): kotlin.Boolean
    
    /**
     * Voids a whole bill as `by`. A cashier needs an owner's PIN; an owner does not.
     */
    @Throws(MekhaException::class)
    public fun `voidBill`(`orderId`: kotlin.String, `reason`: kotlin.String, `by`: kotlin.String, `ownerPin`: kotlin.String?)
    
    /**
     * Waits up to `wait_ms` for the payment, then reports. A payment seen by the watch is recorded
     * as completed with its preimage. After an app restart there is no watch, and the cashier
     * confirms by hand.
     */
    @Throws(MekhaException::class)
    public fun `watchLightning`(`paymentId`: kotlin.String, `waitMs`: kotlin.UInt): LightningStatus
    
    /**
     * Deletes menus, bills, tables, settings, staff and every PIN, after an owner's PIN and a
     * backup into `backup_dir`. The app then starts over at creating the owner PIN.
     */
    @Throws(MekhaException::class)
    public fun `wipeAll`(`owner`: OwnerKey, `backupDir`: kotlin.String)
    
    public companion object
}


/**
 * The shop's data on this device: one SQLite file, plus secrets kept by the platform.
 */
public expect open class Shop: Disposable, ShopInterface {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    @Throws(MekhaException::class)
    public override fun `addAmountToCart`(`orderId`: kotlin.String, `amountSatang`: kotlin.Long, `note`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public override fun `addMenuToCart`(`orderId`: kotlin.String, `menuId`: kotlin.String, `optionIds`: List<kotlin.String>, `quantity`: kotlin.UInt, `note`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public override fun `addStaff`(`owner`: OwnerKey, `name`: kotlin.String, `role`: Role, `pin`: kotlin.String): StaffMember
    
    /**
     * Takes over the old app's data, once, on a shop that has no owner PIN yet. Returns `None` when
     * there was nothing to do. If it stops part way, the next launch runs it again from the start.
     */
    @Throws(MekhaException::class)
    public override fun `adoptOldApp`(`old`: OldApp): Adopted?
    
    @Throws(MekhaException::class)
    public override fun `archiveMenu`(`menuId`: kotlin.String)
    
    @Throws(MekhaException::class)
    public override fun `audit`(`orderId`: kotlin.String): List<AuditView>
    
    /**
     * Backs up into `dir` unless it already has a backup from today. Returns the new file, if any.
     */
    @Throws(MekhaException::class)
    public override fun `autoBackup`(`dir`: kotlin.String): kotlin.String?
    
    /**
     * Back to editing the cart. Refused once a payment is pending or completed.
     */
    @Throws(MekhaException::class)
    public override fun `backToCart`(`orderId`: kotlin.String)
    
    /**
     * Copies the whole shop into `dir` and returns the file. Keeps the newest seven.
     */
    @Throws(MekhaException::class)
    public override fun `backupNow`(`dir`: kotlin.String): kotlin.String
    
    /**
     * The backups in `dir`, newest first.
     */
    public override fun `backups`(`dir`: kotlin.String): List<BackupFile>
    
    @Throws(MekhaException::class)
    public override fun `bill`(`orderId`: kotlin.String): BillView
    
    @Throws(MekhaException::class)
    public override fun `cancelPayment`(`paymentId`: kotlin.String): BillView
    
    /**
     * The cart of a table, or of the counter when `table_id` is null. Made on first use.
     */
    @Throws(MekhaException::class)
    public override fun `cart`(`tableId`: kotlin.String?): CartView
    
    @Throws(MekhaException::class)
    public override fun `categories`(): List<Category>
    
    /**
     * The cashier saw the money arrive. Confirming twice changes nothing.
     */
    @Throws(MekhaException::class)
    public override fun `confirmPayment`(`paymentId`: kotlin.String): BillView
    
    /**
     * `methods` empty means every method, and `cashier` none means everyone's sales.
     */
    @Throws(MekhaException::class)
    public override fun `dashboard`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): Dashboard
    
    @Throws(MekhaException::class)
    public override fun `deleteCategory`(`categoryId`: kotlin.String)
    
    @Throws(MekhaException::class)
    public override fun `exportMenuJson`(`withTables`: kotlin.Boolean, `exportedAt`: kotlin.String): kotlin.String
    
    /**
     * Payments of a period, newest first. `methods` empty means every method, and `cashier` none
     * means everyone's. Voided and cancelled payments are left out unless `include_voided`.
     */
    @Throws(MekhaException::class)
    public override fun `history`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?, `includeVoided`: kotlin.Boolean): History
    
    @Throws(MekhaException::class)
    public override fun `importMenuJson`(`json`: kotlin.String): ImportReport
    
    /**
     * Completed Lightning payments of the period, as CSV.
     */
    @Throws(MekhaException::class)
    public override fun `lightningReportCsv`(`period`: Period): kotlin.String
    
    /**
     * The same report as an HTML page to print or turn into a PDF.
     */
    @Throws(MekhaException::class)
    public override fun `lightningReportHtml`(`period`: Period): kotlin.String
    
    @Throws(MekhaException::class)
    public override fun `menuOptions`(`menuId`: kotlin.String): List<OptionGroup>
    
    /**
     * Every menu not deleted, on sale or not.
     */
    @Throws(MekhaException::class)
    public override fun `menus`(): List<MenuItem>
    
    /**
     * What the till offers.
     */
    @Throws(MekhaException::class)
    public override fun `menusOnSale`(): List<MenuItem>
    
    /**
     * No active owner has a PIN, so nobody could open settings: the app asks for one first.
     */
    @Throws(MekhaException::class)
    public override fun `needsFirstOwner`(): kotlin.Boolean
    
    /**
     * Bills started at the till and not yet paid in full, oldest first.
     */
    @Throws(MekhaException::class)
    public override fun `openBills`(): List<BillView>
    
    /**
     * Asks the shop's Lightning Address for an invoice for `target` and records it as a pending
     * payment. Blocks on the network (rate, LNURL) for up to about 30 seconds: call it off the
     * main thread.
     */
    @Throws(MekhaException::class)
    public override fun `openLightning`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * A pending PromptPay payment with its QR payload, for the cashier to confirm after reading
     * the customer's slip.
     */
    @Throws(MekhaException::class)
    public override fun `openPromptpay`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * Cash in hand: recorded as received at once.
     */
    @Throws(MekhaException::class)
    public override fun `payCash`(`orderId`: kotlin.String, `target`: Target, `cashier`: kotlin.String): BillView
    
    /**
     * The receipt of one payment, with the whole bill, as an HTML page.
     */
    @Throws(MekhaException::class)
    public override fun `receiptHtml`(`paymentId`: kotlin.String): kotlin.String
    
    @Throws(MekhaException::class)
    public override fun `renameStaff`(`owner`: OwnerKey, `staffId`: kotlin.String, `name`: kotlin.String)
    
    @Throws(MekhaException::class)
    public override fun `reorderCategories`(`ids`: List<kotlin.String>)
    
    /**
     * For someone who forgot their PIN, or who has none yet.
     */
    @Throws(MekhaException::class)
    public override fun `resetStaffPin`(`owner`: OwnerKey, `staffId`: kotlin.String, `pin`: kotlin.String)
    
    /**
     * Replaces the shop with the backup at `path`, after backing up what is here now into
     * `backup_dir`. A file that is not a Mekha backup changes nothing. Old backups are pruned
     * only afterwards, since `path` may be one of them.
     */
    @Throws(MekhaException::class)
    public override fun `restore`(`path`: kotlin.String, `backupDir`: kotlin.String)
    
    @Throws(MekhaException::class)
    public override fun `saveCategory`(`category`: Category)
    
    /**
     * Saves a menu and replaces its option groups.
     */
    @Throws(MekhaException::class)
    public override fun `saveMenu`(`menu`: MenuItem, `groups`: List<OptionGroup>)
    
    /**
     * Saves every setting at once, after checking the PromptPay ID and Lightning Address.
     */
    @Throws(MekhaException::class)
    public override fun `saveSettings`(`s`: ShopSettings)
    
    @Throws(MekhaException::class)
    public override fun `setAvailable`(`menuId`: kotlin.String, `available`: kotlin.Boolean)
    
    /**
     * Changes the discount of an open bill that has no payments yet, and prices it again.
     */
    @Throws(MekhaException::class)
    public override fun `setBillDiscount`(`orderId`: kotlin.String, `discount`: DiscountInput?): BillView
    
    /**
     * Zero removes the line.
     */
    @Throws(MekhaException::class)
    public override fun `setCartQuantity`(`orderId`: kotlin.String, `lineId`: kotlin.String, `quantity`: kotlin.UInt): CartView
    
    /**
     * Gives the first active owner a PIN. Refused once any active owner has one.
     */
    @Throws(MekhaException::class)
    public override fun `setFirstOwnerPin`(`pin`: kotlin.String): StaffMember
    
    /**
     * Replaces the photo only if the stored value still equals `expected`.
     */
    @Throws(MekhaException::class)
    public override fun `setMenuPhotoIf`(`menuId`: kotlin.String, `expected`: kotlin.String?, `photo`: kotlin.String?): kotlin.Boolean
    
    @Throws(MekhaException::class)
    public override fun `setSplit`(`orderId`: kotlin.String, `split`: Plan): BillView
    
    /**
     * Turning someone off keeps their PIN, so turning them back on needs no new one.
     */
    @Throws(MekhaException::class)
    public override fun `setStaffActive`(`owner`: OwnerKey, `staffId`: kotlin.String, `active`: kotlin.Boolean)
    
    @Throws(MekhaException::class)
    public override fun `setTheme`(`theme`: ThemeMode)
    
    @Throws(MekhaException::class)
    public override fun `settings`(): ShopSettings
    
    /**
     * Everyone, active or not, owners first. The lock screen shows those active with a PIN.
     */
    @Throws(MekhaException::class)
    public override fun `staff`(): List<StaffMember>
    
    /**
     * Freezes the cart's prices with today's settings and opens it for payment.
     */
    @Throws(MekhaException::class)
    public override fun `startCheckout`(`orderId`: kotlin.String): BillView
    
    @Throws(MekhaException::class)
    public override fun `tables`(): List<TableView>
    
    @Throws(MekhaException::class)
    public override fun `theme`(): ThemeMode
    
    /**
     * Every payment of the period, of the given methods (all when empty) and cashier (everyone's
     * when none), as CSV for Excel.
     */
    @Throws(MekhaException::class)
    public override fun `transactionsCsv`(`period`: Period, `methods`: List<kotlin.String>, `cashier`: kotlin.String?): kotlin.String
    
    /**
     * True when `pin` is this active person's PIN. A PIN carried over from the old app is upgraded
     * to Argon2 on its first use.
     */
    public override fun `unlock`(`staffId`: kotlin.String, `pin`: kotlin.String): kotlin.Boolean
    
    /**
     * Voids a whole bill as `by`. A cashier needs an owner's PIN; an owner does not.
     */
    @Throws(MekhaException::class)
    public override fun `voidBill`(`orderId`: kotlin.String, `reason`: kotlin.String, `by`: kotlin.String, `ownerPin`: kotlin.String?)
    
    /**
     * Waits up to `wait_ms` for the payment, then reports. A payment seen by the watch is recorded
     * as completed with its preimage. After an app restart there is no watch, and the cashier
     * confirms by hand.
     */
    @Throws(MekhaException::class)
    public override fun `watchLightning`(`paymentId`: kotlin.String, `waitMs`: kotlin.UInt): LightningStatus
    
    /**
     * Deletes menus, bills, tables, settings, staff and every PIN, after an owner's PIN and a
     * backup into `backup_dir`. The app then starts over at creating the owner PIN.
     */
    @Throws(MekhaException::class)
    public override fun `wipeAll`(`owner`: OwnerKey, `backupDir`: kotlin.String)
    

    public companion object {
        
        /**
         * Opens (creating and migrating as needed) the database at `path`.
         */
        @Throws(MekhaException::class)
        public fun `open`(`path`: kotlin.String, `secrets`: SecretStore): Shop
        
    }
    
}




/**
 * Which pieces came over. What did not has to be entered again.
 */

public data class Adopted (
    var `database`: kotlin.Boolean, 
    var `ownerPin`: kotlin.Boolean, 
    var `cashierPin`: kotlin.Boolean, 
    var `promptpayId`: kotlin.Boolean, 
    var `lightningAddress`: kotlin.Boolean
) {
    public companion object
}




public data class AuditView (
    var `action`: kotlin.String, 
    /**
     * The name of who did it.
     */
    var `by`: kotlin.String?, 
    var `reason`: kotlin.String?, 
    /**
     * Bangkok `YYYY-MM-DD HH:MM`.
     */
    var `at`: kotlin.String
) {
    public companion object
}




public data class BackupFile (
    var `path`: kotlin.String, 
    /**
     * Bangkok `YYYY-MM-DD HH:MM`.
     */
    var `at`: kotlin.String
) {
    public companion object
}




public data class Bar (
    /**
     * `YYYY-MM-DD` for a day, `HH` for an hour.
     */
    var `key`: kotlin.String, 
    var `satang`: kotlin.Long, 
    /**
     * Today's bar, or this hour's.
     */
    var `current`: kotlin.Boolean
) {
    public companion object
}




public data class BestSeller (
    var `name`: kotlin.String, 
    var `quantity`: kotlin.UInt, 
    var `revenueSatang`: kotlin.Long
) {
    public companion object
}




public data class BillView (
    var `orderId`: kotlin.String, 
    /**
     * "draft", "open" or "paid".
     */
    var `status`: kotlin.String, 
    var `tableName`: kotlin.String?, 
    var `lines`: List<CartLineView>, 
    var `discount`: DiscountInput?, 
    var `subtotalSatang`: kotlin.Long, 
    var `discountSatang`: kotlin.Long, 
    var `serviceChargeSatang`: kotlin.Long, 
    var `vatSatang`: kotlin.Long, 
    var `totalSatang`: kotlin.Long, 
    var `vatIncluded`: kotlin.Boolean, 
    var `plan`: Plan, 
    /**
     * One amount per person under an equal split.
     */
    var `personAmounts`: List<kotlin.Long>, 
    /**
     * One price per unit, in cart order, for a split by items.
     */
    var `unitPrices`: List<kotlin.Long>, 
    /**
     * Every payment of the bill, oldest first, including cancelled and expired ones.
     */
    var `payments`: List<PaymentView>, 
    var `completedSatang`: kotlin.Long, 
    /**
     * What is not yet held by a pending or completed payment.
     */
    var `remainingSatang`: kotlin.Long
) {
    public companion object
}




public data class CartLineView (
    var `id`: kotlin.String, 
    /**
     * `None` for an amount typed on the keypad.
     */
    var `menuId`: kotlin.String?, 
    var `name`: kotlin.String, 
    var `quantity`: kotlin.UInt, 
    /**
     * Price of one, options included.
     */
    var `unitSatang`: kotlin.Long, 
    var `totalSatang`: kotlin.Long, 
    var `options`: List<ChosenOption>, 
    var `note`: kotlin.String?
) {
    public companion object
}




public data class CartView (
    var `orderId`: kotlin.String, 
    var `tableId`: kotlin.String?, 
    var `lines`: List<CartLineView>, 
    var `subtotalSatang`: kotlin.Long, 
    var `units`: kotlin.UInt
) {
    public companion object
}




public data class Category (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `color`: kotlin.String?, 
    var `sortOrder`: kotlin.Long
) {
    public companion object
}




public data class ChosenOption (
    var `name`: kotlin.String, 
    var `priceDeltaSatang`: kotlin.Long
) {
    public companion object
}



/**
 * Facts about the build and the device. Nothing in it names the shop, its menu or its money.
 */

public data class CrashContext (
    var `appVersion`: kotlin.String, 
    var `device`: kotlin.String, 
    var `os`: kotlin.String, 
    var `screen`: kotlin.String
) {
    public companion object
}




public data class Dashboard (
    /**
     * Bangkok `YYYY-MM-DD`, both ends included.
     */
    var `from`: kotlin.String, 
    var `to`: kotlin.String, 
    var `now`: Totals, 
    /**
     * The same number of days just before. `None` for today alone, since a day still under way
     * against a whole day says nothing.
     */
    var `before`: Totals?, 
    var `byMethod`: List<MethodShare>, 
    /**
     * One bar per hour for a single day, else one per day, quiet ones included.
     */
    var `hourly`: kotlin.Boolean, 
    var `bars`: List<Bar>, 
    var `top`: List<BestSeller>
) {
    public companion object
}




public data class DiscountInput (
    /**
     * True: `value` is basis points. False: `value` is satang.
     */
    var `percent`: kotlin.Boolean, 
    var `value`: kotlin.Long
) {
    public companion object
}




public data class History (
    /**
     * Newest first.
     */
    var `rows`: List<HistoryRow>, 
    /**
     * Money received in the period and methods shown, voids excluded.
     */
    var `netSatang`: kotlin.Long, 
    /**
     * Bills with at least one payment received.
     */
    var `billCount`: kotlin.UInt, 
    var `voidCount`: kotlin.UInt, 
    var `voidSatang`: kotlin.Long, 
    /**
     * Received money per method over the whole period, whatever the method filter.
     */
    var `byMethod`: List<MethodShare>
) {
    public companion object
}




public data class HistoryRow (
    var `id`: kotlin.String, 
    var `orderId`: kotlin.String?, 
    /**
     * Bangkok `YYYY-MM-DD`.
     */
    var `date`: kotlin.String, 
    /**
     * Bangkok `HH:MM`.
     */
    var `time`: kotlin.String, 
    var `serial`: kotlin.Long?, 
    /**
     * The bill's items on one line, such as "ลาเต้ ×2, ครัวซองต์".
     */
    var `items`: kotlin.String, 
    var `tableName`: kotlin.String?, 
    /**
     * "cash", "promptpay" or "lightning".
     */
    var `method`: kotlin.String, 
    /**
     * "pending", "completed", "expired", "cancelled" or "voided".
     */
    var `status`: kotlin.String, 
    var `amountSatang`: kotlin.Long, 
    /**
     * Under an equal split, which person paid.
     */
    var `person`: kotlin.UInt?, 
    var `amountSat`: kotlin.Long?, 
    /**
     * The name of who took the payment.
     */
    var `cashier`: kotlin.String?, 
    var `voidReason`: kotlin.String?, 
    var `promptpayPayload`: kotlin.String?, 
    var `lightningInvoice`: kotlin.String?, 
    var `lightningPreimage`: kotlin.String?
) {
    public companion object
}




public data class ImportReport (
    var `menus`: kotlin.UInt, 
    var `skippedMenus`: kotlin.UInt, 
    var `categories`: kotlin.UInt, 
    var `optionGroups`: kotlin.UInt, 
    var `optionItems`: kotlin.UInt, 
    var `tables`: kotlin.UInt
) {
    public companion object
}



/**
 * What a Lightning Address accepts, from the live check on the settings screen.
 */

public data class LightningCheck (
    var `minSats`: kotlin.ULong, 
    var `maxSats`: kotlin.ULong, 
    /**
     * Payments can be confirmed from Nostr relays (NIP-57).
     */
    var `zaps`: kotlin.Boolean
) {
    public companion object
}




public data class MenuItem (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `priceSatang`: kotlin.Long, 
    var `category`: kotlin.String?, 
    var `imagePath`: kotlin.String?, 
    /**
     * On sale. Off hides it from the till without deleting it.
     */
    var `available`: kotlin.Boolean, 
    var `sortOrder`: kotlin.Long
) {
    public companion object
}




public data class MethodShare (
    var `method`: kotlin.String, 
    var `satang`: kotlin.Long
) {
    public companion object
}



/**
 * What the Expo app left on this device, as the platform found it. Any piece may be missing.
 */

public data class OldApp (
    /**
     * The old app's database, `<documents>/SQLite/mekha.db`, when that file exists.
     */
    var `database`: kotlin.String?, 
    /**
     * `sha256(pin + "mekha_salt")` in hex, as the old app stored it.
     */
    var `ownerPinHash`: kotlin.String?, 
    var `cashierPinHash`: kotlin.String?, 
    var `promptpayId`: kotlin.String?, 
    var `lightningAddress`: kotlin.String?
) {
    public companion object
}




public data class OptionChoice (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `priceDeltaSatang`: kotlin.Long
) {
    public companion object
}




public data class OptionGroup (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `required`: kotlin.Boolean, 
    var `multiple`: kotlin.Boolean, 
    var `items`: List<OptionChoice>
) {
    public companion object
}



/**
 * An owner proving who they are before a change to staff.
 */

public data class OwnerKey (
    var `staffId`: kotlin.String, 
    var `pin`: kotlin.String
) {
    public companion object
}




public data class PaymentView (
    var `id`: kotlin.String, 
    /**
     * "cash", "promptpay" or "lightning".
     */
    var `method`: kotlin.String, 
    /**
     * "pending", "completed", "expired", "cancelled" or "voided".
     */
    var `status`: kotlin.String, 
    var `amountSatang`: kotlin.Long, 
    var `person`: kotlin.UInt?, 
    var `units`: List<kotlin.UInt>, 
    var `serial`: kotlin.Long?, 
    var `promptpayPayload`: kotlin.String?, 
    var `lightningInvoice`: kotlin.String?, 
    var `amountSat`: kotlin.Long?, 
    var `btcRateThb`: kotlin.Double?, 
    /**
     * Unix seconds.
     */
    var `expiresAt`: kotlin.Long?
) {
    public companion object
}




public data class QrCode (
    var `size`: kotlin.UInt, 
    /**
     * Row by row, true for a dark module.
     */
    var `modules`: List<kotlin.Boolean>
) {
    public companion object
}




public data class ShopSettings (
    var `shopName`: kotlin.String, 
    var `taxId`: kotlin.String?, 
    /**
     * Zero turns VAT off.
     */
    var `vatBp`: kotlin.UInt, 
    var `vatIncluded`: kotlin.Boolean, 
    /**
     * Zero turns the service charge off.
     */
    var `serviceChargeBp`: kotlin.UInt, 
    var `tablesEnabled`: kotlin.Boolean, 
    var `tableCount`: kotlin.UInt, 
    var `promptpayId`: kotlin.String?, 
    var `lightningAddress`: kotlin.String?
) {
    public companion object
}




public data class StaffMember (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    var `role`: Role, 
    /**
     * Off: cannot unlock the till. Old bills still show the name.
     */
    var `active`: kotlin.Boolean, 
    /**
     * False for the first cashier until someone gives them a PIN, and for staff restored from
     * another device, whose PINs stayed there.
     */
    var `hasPin`: kotlin.Boolean
) {
    public companion object
}




public data class TableView (
    var `id`: kotlin.String, 
    var `name`: kotlin.String, 
    /**
     * The bill this table is paying, until it is paid in full.
     */
    var `openOrderId`: kotlin.String?, 
    /**
     * True when the table has items waiting in its draft cart.
     */
    var `hasDraft`: kotlin.Boolean
) {
    public companion object
}




public data class Totals (
    var `netSatang`: kotlin.Long, 
    var `billCount`: kotlin.UInt, 
    /**
     * Net per bill, rounded down. Zero without bills.
     */
    var `averageSatang`: kotlin.Long
) {
    public companion object
}




/**
 * How a pending Lightning payment stands.
 */

public sealed class LightningStatus {
    
    /**
     * Still waiting. `automatic`: the app will see the payment by itself.
     */
    public data class Pending(
        val `automatic`: kotlin.Boolean,
    ) : LightningStatus() {
    }
    
    
    public object Paid : LightningStatus() 
    
    
    /**
     * Expired, cancelled, or no longer pending for another reason.
     */
    
    public object Over : LightningStatus() 
    
    
}







public sealed class MekhaException: kotlin.Exception() {
    
    public class Database(
        public val `reason`: kotlin.String,
    ) : MekhaException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Invalid(
        public val `reason`: kotlin.String,
    ) : MekhaException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
}





public sealed class Period {
    
    
    public object Today : Period() 
    
    
    
    public object Yesterday : Period() 
    
    
    /**
     * `days` days ending today.
     */
    public data class LastDays(
        val `days`: kotlin.UInt,
    ) : Period() {
    }
    
}







public sealed class Plan {
    
    
    public object Whole : Plan() 
    
    
    public data class Equal(
        val `people`: kotlin.UInt,
    ) : Plan() {
    }
    
    
    public object ByUnits : Plan() 
    
    
}








public enum class Role {
    
    OWNER,
    CASHIER;
    public companion object
}







public sealed class Target {
    
    
    public object Remaining : Target() 
    
    
    public data class Person(
        val `index`: kotlin.UInt,
    ) : Target() {
    }
    
    public data class Units(
        val `indices`: List<kotlin.UInt>,
    ) : Target() {
    }
    
}








public enum class ThemeMode {
    
    DARK,
    LIGHT,
    SYSTEM;
    public companion object
}

























































/**
 * Fetches what `address` accepts. Blocks on the network for up to about 15 seconds; call it off
 * the main thread.
 */
@Throws(MekhaException::class)
public expect fun `checkLightningAddress`(`address`: kotlin.String): LightningCheck

public expect fun `clearCrashReport`(`dir`: kotlin.String)

/**
 * A link that opens a new GitHub issue with `report` filled in, cut short if GitHub would refuse it.
 */
public expect fun `crashIssueUrl`(`report`: kotlin.String): kotlin.String

/**
 * Remembers each panic's message and place for the next crash report, then runs the previous hook.
 */
public expect fun `installPanicHook`()

/**
 * Panics on purpose, so a dev build can prove the report path end to end. The app offers it only in dev builds.
 */
public expect fun `panicForTest`()

/**
 * "70", "69.5", "1,290.00", "฿ 45" as satang. `None` for anything that is not a non-negative amount
 * with at most two decimals.
 */
public expect fun `parseBaht`(`text`: kotlin.String): kotlin.Long?

/**
 * The report the last crash left behind, if the shop has not yet sent or dismissed it.
 */
public expect fun `pendingCrashReport`(`dir`: kotlin.String): kotlin.String?

/**
 * The modules of a QR code for `text`, medium error correction, without the quiet zone.
 */
@Throws(MekhaException::class)
public expect fun `qrCode`(`text`: kotlin.String): QrCode

@Throws(MekhaException::class)
public expect fun `readTextFile`(`path`: kotlin.String): kotlin.String

/**
 * Called from the platform's crash hook, just before the app dies. Overwrites any earlier report.
 */
public expect fun `recordCrash`(`dir`: kotlin.String, `context`: CrashContext, `trace`: kotlin.String)

/**
 * Writes `text` to `path`, replacing what was there, creating the folder if needed.
 */
@Throws(MekhaException::class)
public expect fun `writeTextFile`(`path`: kotlin.String, `text`: kotlin.String)

