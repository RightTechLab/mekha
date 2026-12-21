#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>


typedef struct RustBuffer
{
    int64_t capacity;
    int64_t len;
    uint8_t *_Nullable data;
} RustBuffer;

typedef struct ForeignBytes
{
    int32_t len;
    const uint8_t *_Nullable data;
} ForeignBytes;

typedef struct UniffiRustCallStatus {
  int8_t code;
  RustBuffer errorBuf;
} UniffiRustCallStatus;

// Public interface members begin here.


// Contains loading, initialization code,
// and the FFI Function declarations.

typedef void (*UniffiRustFutureContinuationCallback)(int64_t, int8_t
    );

typedef void (*UniffiForeignFutureFree)(int64_t
    );

typedef void (*UniffiCallbackInterfaceFree)(int64_t
    );

typedef struct UniffiForeignFuture {
    int64_t handle;
    UniffiForeignFutureFree free;
} UniffiForeignFuture;

typedef struct UniffiForeignFutureStructU8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU8;

typedef void (*UniffiForeignFutureCompleteU8)(int64_t, UniffiForeignFutureStructU8
    );

typedef struct UniffiForeignFutureStructI8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI8;

typedef void (*UniffiForeignFutureCompleteI8)(int64_t, UniffiForeignFutureStructI8
    );

typedef struct UniffiForeignFutureStructU16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU16;

typedef void (*UniffiForeignFutureCompleteU16)(int64_t, UniffiForeignFutureStructU16
    );

typedef struct UniffiForeignFutureStructI16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI16;

typedef void (*UniffiForeignFutureCompleteI16)(int64_t, UniffiForeignFutureStructI16
    );

typedef struct UniffiForeignFutureStructU32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU32;

typedef void (*UniffiForeignFutureCompleteU32)(int64_t, UniffiForeignFutureStructU32
    );

typedef struct UniffiForeignFutureStructI32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI32;

typedef void (*UniffiForeignFutureCompleteI32)(int64_t, UniffiForeignFutureStructI32
    );

typedef struct UniffiForeignFutureStructU64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU64;

typedef void (*UniffiForeignFutureCompleteU64)(int64_t, UniffiForeignFutureStructU64
    );

typedef struct UniffiForeignFutureStructI64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI64;

typedef void (*UniffiForeignFutureCompleteI64)(int64_t, UniffiForeignFutureStructI64
    );

typedef struct UniffiForeignFutureStructF32 {
    float returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF32;

typedef void (*UniffiForeignFutureCompleteF32)(int64_t, UniffiForeignFutureStructF32
    );

typedef struct UniffiForeignFutureStructF64 {
    double returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF64;

typedef void (*UniffiForeignFutureCompleteF64)(int64_t, UniffiForeignFutureStructF64
    );

typedef struct UniffiForeignFutureStructPointer {
    void * returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructPointer;

typedef void (*UniffiForeignFutureCompletePointer)(int64_t, UniffiForeignFutureStructPointer
    );

typedef struct UniffiForeignFutureStructRustBuffer {
    RustBuffer returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructRustBuffer;

typedef void (*UniffiForeignFutureCompleteRustBuffer)(int64_t, UniffiForeignFutureStructRustBuffer
    );

typedef struct UniffiForeignFutureStructVoid {
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructVoid;

typedef void (*UniffiForeignFutureCompleteVoid)(int64_t, UniffiForeignFutureStructVoid
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod0)(int64_t, RustBuffer, RustBuffer, void *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod1)(int64_t, RustBuffer, RustBuffer *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod2)(int64_t, RustBuffer, void *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef struct UniffiVTableCallbackInterfaceSecretStore {
    UniffiCallbackInterfaceSecretStoreMethod0 put;
    UniffiCallbackInterfaceSecretStoreMethod1 get;
    UniffiCallbackInterfaceSecretStoreMethod2 remove;
    UniffiCallbackInterfaceFree uniffiFree;
} UniffiVTableCallbackInterfaceSecretStore;

void * uniffi_mekha_ffi_fn_clone_secretstore(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_free_secretstore(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_init_callback_vtable_secretstore(UniffiVTableCallbackInterfaceSecretStore const * vtable
);
void uniffi_mekha_ffi_fn_method_secretstore_put(void * ptr, RustBuffer key, RustBuffer value, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_secretstore_get(void * ptr, RustBuffer key, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_secretstore_remove(void * ptr, RustBuffer key, UniffiRustCallStatus *_Nonnull out_status
);
void * uniffi_mekha_ffi_fn_clone_shop(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_free_shop(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void * uniffi_mekha_ffi_fn_constructor_shop_open(RustBuffer path, void * secrets, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_add_amount_to_cart(void * ptr, RustBuffer orderId, int64_t amountSatang, RustBuffer note, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_add_menu_to_cart(void * ptr, RustBuffer orderId, RustBuffer menuId, RustBuffer optionIds, int32_t quantity, RustBuffer note, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_add_staff(void * ptr, RustBuffer owner, RustBuffer name, RustBuffer role, RustBuffer pin, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_adopt_old_app(void * ptr, RustBuffer old, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_archive_menu(void * ptr, RustBuffer menuId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_audit(void * ptr, RustBuffer orderId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_auto_backup(void * ptr, RustBuffer dir, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_back_to_cart(void * ptr, RustBuffer orderId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_backup_now(void * ptr, RustBuffer dir, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_backups(void * ptr, RustBuffer dir, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_bill(void * ptr, RustBuffer orderId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_cancel_payment(void * ptr, RustBuffer paymentId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_cart(void * ptr, RustBuffer tableId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_categories(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_confirm_payment(void * ptr, RustBuffer paymentId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_dashboard(void * ptr, RustBuffer period, RustBuffer methods, RustBuffer cashier, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_delete_category(void * ptr, RustBuffer categoryId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_export_menu_json(void * ptr, int8_t withTables, RustBuffer exportedAt, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_history(void * ptr, RustBuffer period, RustBuffer methods, RustBuffer cashier, int8_t includeVoided, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_import_menu_json(void * ptr, RustBuffer json, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_lightning_report_csv(void * ptr, RustBuffer period, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_lightning_report_html(void * ptr, RustBuffer period, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_menu_options(void * ptr, RustBuffer menuId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_menus(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_menus_on_sale(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int8_t uniffi_mekha_ffi_fn_method_shop_needs_first_owner(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_open_bills(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_open_lightning(void * ptr, RustBuffer orderId, RustBuffer target, RustBuffer cashier, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_open_promptpay(void * ptr, RustBuffer orderId, RustBuffer target, RustBuffer cashier, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_pay_cash(void * ptr, RustBuffer orderId, RustBuffer target, RustBuffer cashier, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_receipt_html(void * ptr, RustBuffer paymentId, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_rename_staff(void * ptr, RustBuffer owner, RustBuffer staffId, RustBuffer name, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_reorder_categories(void * ptr, RustBuffer ids, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_reset_staff_pin(void * ptr, RustBuffer owner, RustBuffer staffId, RustBuffer pin, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_restore(void * ptr, RustBuffer path, RustBuffer backupDir, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_save_category(void * ptr, RustBuffer category, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_save_menu(void * ptr, RustBuffer menu, RustBuffer groups, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_save_settings(void * ptr, RustBuffer s, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_set_available(void * ptr, RustBuffer menuId, int8_t available, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_set_bill_discount(void * ptr, RustBuffer orderId, RustBuffer discount, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_set_cart_quantity(void * ptr, RustBuffer orderId, RustBuffer lineId, int32_t quantity, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_set_first_owner_pin(void * ptr, RustBuffer pin, UniffiRustCallStatus *_Nonnull out_status
);
int8_t uniffi_mekha_ffi_fn_method_shop_set_menu_photo_if(void * ptr, RustBuffer menuId, RustBuffer expected, RustBuffer photo, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_set_split(void * ptr, RustBuffer orderId, RustBuffer split, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_set_staff_active(void * ptr, RustBuffer owner, RustBuffer staffId, int8_t active, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_set_theme(void * ptr, RustBuffer theme, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_settings(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_staff(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_start_checkout(void * ptr, RustBuffer orderId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_tables(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_theme(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_transactions_csv(void * ptr, RustBuffer period, RustBuffer methods, RustBuffer cashier, UniffiRustCallStatus *_Nonnull out_status
);
int8_t uniffi_mekha_ffi_fn_method_shop_unlock(void * ptr, RustBuffer staffId, RustBuffer pin, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_void_bill(void * ptr, RustBuffer orderId, RustBuffer reason, RustBuffer by, RustBuffer ownerPin, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_method_shop_watch_lightning(void * ptr, RustBuffer paymentId, int32_t waitMs, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_method_shop_wipe_all(void * ptr, RustBuffer owner, RustBuffer backupDir, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_func_check_lightning_address(RustBuffer address, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_func_clear_crash_report(RustBuffer dir, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_func_crash_issue_url(RustBuffer report, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_func_install_panic_hook(UniffiRustCallStatus *_Nonnull out_status
    
);
void uniffi_mekha_ffi_fn_func_panic_for_test(UniffiRustCallStatus *_Nonnull out_status
    
);
RustBuffer uniffi_mekha_ffi_fn_func_parse_baht(RustBuffer text, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_func_pending_crash_report(RustBuffer dir, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_func_qr_code(RustBuffer text, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_mekha_ffi_fn_func_read_text_file(RustBuffer path, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_func_record_crash(RustBuffer dir, RustBuffer context, RustBuffer trace, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_mekha_ffi_fn_func_write_text_file(RustBuffer path, RustBuffer text, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_mekha_ffi_rustbuffer_alloc(int64_t size, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_mekha_ffi_rustbuffer_from_bytes(ForeignBytes bytes, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rustbuffer_free(RustBuffer buf, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_mekha_ffi_rustbuffer_reserve(RustBuffer buf, int64_t additional, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_u8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_u8(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_u8(int64_t handle
);
int8_t ffi_mekha_ffi_rust_future_complete_u8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_i8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_i8(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_i8(int64_t handle
);
int8_t ffi_mekha_ffi_rust_future_complete_i8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_u16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_u16(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_u16(int64_t handle
);
int16_t ffi_mekha_ffi_rust_future_complete_u16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_i16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_i16(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_i16(int64_t handle
);
int16_t ffi_mekha_ffi_rust_future_complete_i16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_u32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_u32(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_u32(int64_t handle
);
int32_t ffi_mekha_ffi_rust_future_complete_u32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_i32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_i32(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_i32(int64_t handle
);
int32_t ffi_mekha_ffi_rust_future_complete_i32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_u64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_u64(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_u64(int64_t handle
);
int64_t ffi_mekha_ffi_rust_future_complete_u64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_i64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_i64(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_i64(int64_t handle
);
int64_t ffi_mekha_ffi_rust_future_complete_i64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_f32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_f32(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_f32(int64_t handle
);
float ffi_mekha_ffi_rust_future_complete_f32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_f64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_f64(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_f64(int64_t handle
);
double ffi_mekha_ffi_rust_future_complete_f64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_pointer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_pointer(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_pointer(int64_t handle
);
void * ffi_mekha_ffi_rust_future_complete_pointer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_rust_buffer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_rust_buffer(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_rust_buffer(int64_t handle
);
RustBuffer ffi_mekha_ffi_rust_future_complete_rust_buffer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_mekha_ffi_rust_future_poll_void(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_mekha_ffi_rust_future_cancel_void(int64_t handle
);
void ffi_mekha_ffi_rust_future_free_void(int64_t handle
);
void ffi_mekha_ffi_rust_future_complete_void(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
int16_t uniffi_mekha_ffi_checksum_func_check_lightning_address(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_clear_crash_report(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_crash_issue_url(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_install_panic_hook(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_panic_for_test(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_parse_baht(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_pending_crash_report(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_qr_code(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_read_text_file(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_record_crash(void
    
);
int16_t uniffi_mekha_ffi_checksum_func_write_text_file(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_secretstore_put(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_secretstore_get(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_secretstore_remove(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_add_amount_to_cart(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_add_menu_to_cart(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_add_staff(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_adopt_old_app(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_archive_menu(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_audit(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_auto_backup(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_back_to_cart(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_backup_now(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_backups(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_bill(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_cancel_payment(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_cart(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_categories(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_confirm_payment(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_dashboard(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_delete_category(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_export_menu_json(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_history(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_import_menu_json(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_lightning_report_csv(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_lightning_report_html(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_menu_options(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_menus(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_menus_on_sale(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_needs_first_owner(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_open_bills(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_open_lightning(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_open_promptpay(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_pay_cash(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_receipt_html(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_rename_staff(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_reorder_categories(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_reset_staff_pin(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_restore(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_save_category(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_save_menu(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_save_settings(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_available(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_bill_discount(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_cart_quantity(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_first_owner_pin(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_menu_photo_if(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_split(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_staff_active(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_set_theme(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_settings(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_staff(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_start_checkout(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_tables(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_theme(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_transactions_csv(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_unlock(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_void_bill(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_watch_lightning(void
    
);
int16_t uniffi_mekha_ffi_checksum_method_shop_wipe_all(void
    
);
int16_t uniffi_mekha_ffi_checksum_constructor_shop_open(void
    
);
int32_t ffi_mekha_ffi_uniffi_contract_version(void
    
);