//! The till's cart (designs T02 to T04): one per table, or one for the counter.

use mekha_core::checkout::Rejection;
use mekha_core::money::Satang;
use mekha_core::store::Store;

use crate::{MekhaError, MenuItem, Shop};

/// What the cashier is told when the core refuses a command.
pub fn rejection_text(r: &Rejection) -> String {
    match r {
        Rejection::NotDraft => "บิลนี้เริ่มชำระแล้ว แก้ตะกร้าไม่ได้".into(),
        Rejection::NotOpen => "บิลนี้ไม่ได้อยู่ระหว่างชำระ".into(),
        Rejection::EmptyCart => "ตะกร้ายังว่าง".into(),
        Rejection::UnknownLine => "ไม่พบรายการนี้ในตะกร้า".into(),
        Rejection::PaymentsActive => "มีการจ่ายเงินในบิลนี้แล้ว เปลี่ยนไม่ได้".into(),
        Rejection::WrongTarget => "การจ่ายนี้ไม่ตรงกับวิธีแบ่งบิล".into(),
        Rejection::AlreadyReserved => "ส่วนนี้มีคนจ่ายหรือกำลังจ่ายอยู่แล้ว".into(),
        Rejection::NothingToPay => "ไม่มียอดเหลือให้จ่าย".into(),
        Rejection::TableBusy => "โต๊ะนี้มีบิลที่ยังจ่ายไม่ครบ เปิดบิลนั้นต่อก่อน".into(),
        Rejection::NotVoidable => "ยกเลิกได้เฉพาะบิลที่เริ่มชำระหรือจ่ายแล้ว และยังไม่ถูกยกเลิก".into(),
        Rejection::ReasonRequired => "ใส่เหตุผลที่ยกเลิกก่อน".into(),
        Rejection::NotPending => "รายการนี้ไม่ได้รอชำระแล้ว".into(),
        Rejection::UnknownPayment => "ไม่พบรายการจ่ายนี้".into(),
        Rejection::NotOnSale => "เมนูนี้ปิดขายอยู่".into(),
        Rejection::MissingChoice(group) => format!("เลือก{group}ก่อน"),
        Rejection::TooManyChoices(group) => format!("{group} เลือกได้ข้อเดียว"),
        Rejection::UnknownOption => "ตัวเลือกนี้ไม่ใช่ของเมนูนี้".into(),
        Rejection::DraftExists => "มีรายการค้างอยู่ในตะกร้าของโต๊ะนี้แล้ว".into(),
        Rejection::AmountChanged => "ยอดบิลเปลี่ยนระหว่างรอสร้าง QR กรุณาลองใหม่".into(),
    }
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct ChosenOption {
    pub name: String,
    pub price_delta_satang: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct CartLineView {
    pub id: String,
    /// `None` for an amount typed on the keypad.
    pub menu_id: Option<String>,
    pub name: String,
    pub quantity: u32,
    /// Price of one, options included.
    pub unit_satang: i64,
    pub total_satang: i64,
    pub options: Vec<ChosenOption>,
    pub note: Option<String>,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct CartView {
    pub order_id: String,
    pub table_id: Option<String>,
    pub lines: Vec<CartLineView>,
    pub subtotal_satang: i64,
    pub units: u32,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct TableView {
    pub id: String,
    pub name: String,
    /// The bill this table is paying, until it is paid in full.
    pub open_order_id: Option<String>,
    /// True when the table has items waiting in its draft cart.
    pub has_draft: bool,
}

pub(crate) fn view(store: &Store, order_id: &str) -> Result<CartView, MekhaError> {
    let order = store.order(order_id)?.ok_or_else(|| MekhaError::Invalid { reason: "ไม่พบบิล".into() })?;
    let lines: Vec<CartLineView> = order
        .items
        .into_iter()
        .map(|i| CartLineView {
            unit_satang: i.item_total.0 / i.quantity.max(1) as i64,
            id: i.id,
            menu_id: i.menu_id,
            name: i.menu_name,
            quantity: i.quantity,
            total_satang: i.item_total.0,
            options: i.selected_options.into_iter().map(|o| ChosenOption { name: o.item_name, price_delta_satang: Satang::from_baht(o.price_delta).0 }).collect(),
            note: i.note,
        })
        .collect();
    Ok(CartView {
        order_id: order.id,
        table_id: order.table_id,
        subtotal_satang: lines.iter().map(|l| l.total_satang).sum(),
        units: lines.iter().map(|l| l.quantity).sum(),
        lines,
    })
}

#[uniffi::export]
impl Shop {
    /// What the till offers.
    pub fn menus_on_sale(&self) -> Result<Vec<MenuItem>, MekhaError> {
        Ok(self.store.lock().unwrap().menus_on_sale()?.into_iter().map(MenuItem::from).collect())
    }

    pub fn tables(&self) -> Result<Vec<TableView>, MekhaError> {
        let store = self.store.lock().unwrap();
        let drafts = store.tables_with_draft_items()?;
        Ok(store
            .active_tables()?
            .into_iter()
            .map(|t| TableView {
                has_draft: drafts.contains(&t.id),
                open_order_id: t.current_order_id.filter(|_| t.status != mekha_core::model::TableStatus::Available),
                id: t.id,
                name: t.name,
            })
            .collect())
    }

    /// The cart of a table, or of the counter when `table_id` is null. Made on first use.
    pub fn cart(&self, table_id: Option<String>) -> Result<CartView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        let id = store.draft_for(table_id.as_deref())?;
        view(&store, &id)
    }

    pub fn add_menu_to_cart(&self, order_id: String, menu_id: String, option_ids: Vec<String>, quantity: u32, note: Option<String>) -> Result<CartView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.add_menu_line(&order_id, &menu_id, &option_ids, quantity, note.as_deref())?;
        view(&store, &order_id)
    }

    pub fn add_amount_to_cart(&self, order_id: String, amount_satang: i64, note: Option<String>) -> Result<CartView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.add_custom_line(&order_id, Satang(amount_satang), note.as_deref())?;
        view(&store, &order_id)
    }

    /// Zero removes the line.
    pub fn set_cart_quantity(&self, order_id: String, line_id: String, quantity: u32) -> Result<CartView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.set_quantity(&order_id, &line_id, quantity)?;
        view(&store, &order_id)
    }
}
