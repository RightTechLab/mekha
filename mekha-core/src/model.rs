//! The records the store reads and writes. Text columns with a fixed vocabulary become enums here,
//! and an unknown value is an error at the store boundary rather than a string passed around.

use serde::{Deserialize, Serialize};

use crate::money::Satang;

macro_rules! text_enum {
    ($name:ident { $($variant:ident = $text:literal),+ $(,)? }) => {
        #[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
        pub enum $name { $($variant),+ }

        impl $name {
            pub fn as_str(self) -> &'static str {
                match self { $(Self::$variant => $text),+ }
            }

            pub fn parse(text: &str) -> Option<Self> {
                match text { $($text => Some(Self::$variant),)+ _ => None }
            }
        }
    };
}

text_enum!(PaymentMethod { Cash = "cash", PromptPay = "promptpay", Lightning = "lightning" });
text_enum!(TransactionStatus {
    Pending = "pending",
    Completed = "completed",
    Expired = "expired",
    Cancelled = "cancelled",
    Voided = "voided",
});
text_enum!(OrderStatus { Draft = "draft", Open = "open", Held = "held", Paid = "paid", Voided = "voided" });
text_enum!(TableStatus { Available = "available", Occupied = "occupied", Reserved = "reserved" });
text_enum!(Role { Owner = "owner", Cashier = "cashier" });

/// A person at the till. The old app knew only two people, by role, so their ids are `owner` and
/// `cashier`, and the role names it wrote into old bills already point at them.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct StaffId(pub String);

impl StaffId {
    pub fn owner() -> Self {
        StaffId("owner".into())
    }

    pub fn cashier() -> Self {
        StaffId("cashier".into())
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Staff {
    pub id: StaffId,
    pub name: String,
    pub role: Role,
    /// Off: cannot unlock the till. Never deleted, because old bills still name them.
    pub active: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Menu {
    pub id: String,
    pub name: String,
    pub price: Satang,
    /// The category's name. Menus refer to categories by name, as the old app did.
    pub category: Option<String>,
    pub image_path: Option<String>,
    /// On sale. Off hides it from the till but keeps it in the menu manager.
    pub available: bool,
    pub sort_order: i64,
    pub created_at: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OptionGroup {
    pub id: String,
    pub menu_id: String,
    pub name: String,
    pub required: bool,
    pub multiple: bool,
    pub items: Vec<OptionItem>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OptionItem {
    pub id: String,
    pub group_id: String,
    pub name: String,
    pub price_delta: Satang,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Category {
    pub id: String,
    pub name: String,
    pub color: Option<String>,
    pub sort_order: i64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Table {
    pub id: String,
    pub name: String,
    pub sort_order: i64,
    pub status: TableStatus,
    pub current_order_id: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Order {
    pub id: String,
    pub status: OrderStatus,
    pub table_id: Option<String>,
    pub note: Option<String>,
    pub created_at: String,
    pub updated_at: String,
    pub items: Vec<OrderItem>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OrderItem {
    pub id: String,
    /// `None` for an amount typed on the keypad rather than picked from the menu.
    pub menu_id: Option<String>,
    pub menu_name: String,
    pub unit_price: Satang,
    pub quantity: u32,
    pub selected_options: Vec<SelectedOption>,
    pub item_total: Satang,
    pub note: Option<String>,
}

/// One chosen option, stored as JSON in `order_items.selected_options` (the old app's camelCase shape).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SelectedOption {
    pub group_id: String,
    pub group_name: String,
    pub item_id: String,
    pub item_name: String,
    /// Baht, as the old app wrote it.
    pub price_delta: f64,
}

impl Eq for SelectedOption {}

#[derive(Clone, Debug, PartialEq)]
pub struct Transaction {
    pub id: String,
    pub order_id: Option<String>,
    pub method: PaymentMethod,
    pub amount: Satang,
    pub amount_sat: Option<i64>,
    pub btc_rate_thb: Option<f64>,
    pub discount: Satang,
    pub service_charge: Satang,
    pub vat: Satang,
    pub vat_included: bool,
    pub serial_number: Option<i64>,
    pub status: TransactionStatus,
    pub lightning_invoice: Option<String>,
    pub lightning_verify_url: Option<String>,
    pub lightning_preimage: Option<String>,
    pub promptpay_ref: Option<String>,
    /// Who took the payment.
    pub cashier: Option<StaffId>,
    pub void_reason: Option<String>,
    pub created_at: String,
}
