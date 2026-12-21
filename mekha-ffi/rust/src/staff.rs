//! People at the till and their PINs. The store keeps who they are; the platform keeps each PIN's
//! hash under `pin.<staff id>`. Every change to staff needs an active owner's PIN.

use std::collections::HashMap;

use mekha_core::model::{self, StaffId};
use mekha_core::pin::{PinCheck, check_pin, hash_pin};
use mekha_core::store::Store;

use crate::shop::pin_key;
use crate::{MekhaError, Role, Shop};

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct StaffMember {
    pub id: String,
    pub name: String,
    pub role: Role,
    /// Off: cannot unlock the till. Old bills still show the name.
    pub active: bool,
    /// False for the first cashier until someone gives them a PIN, and for staff restored from
    /// another device, whose PINs stayed there.
    pub has_pin: bool,
}

/// An owner proving who they are before a change to staff.
#[derive(uniffi::Record, Clone, Debug)]
pub struct OwnerKey {
    pub staff_id: String,
    pub pin: String,
}

impl From<model::Role> for Role {
    fn from(r: model::Role) -> Self {
        match r {
            model::Role::Owner => Role::Owner,
            model::Role::Cashier => Role::Cashier,
        }
    }
}

fn invalid(reason: &str) -> MekhaError {
    MekhaError::Invalid { reason: reason.into() }
}

fn hashed(pin: &str) -> Result<String, MekhaError> {
    hash_pin(pin).map_err(|e| MekhaError::Invalid { reason: e.to_string() })
}

/// Staff id to name, for showing who took or voided a bill. An id with no row shows as itself.
pub(crate) fn staff_names(store: &Store) -> Result<HashMap<String, String>, MekhaError> {
    Ok(store.staff()?.into_iter().map(|s| (s.id.0, s.name)).collect())
}

pub(crate) fn name_of(names: &HashMap<String, String>, id: &StaffId) -> String {
    names.get(id.as_str()).cloned().unwrap_or_else(|| id.0.clone())
}

impl Shop {
    fn member(&self, staff: model::Staff) -> StaffMember {
        StaffMember {
            has_pin: self.secrets.get(pin_key(staff.id.as_str())).is_some(),
            id: staff.id.0,
            name: staff.name,
            role: staff.role.into(),
            active: staff.active,
        }
    }

    fn require_owner(&self, owner: &OwnerKey) -> Result<(), MekhaError> {
        let is_owner = self.store.lock().unwrap().staff_member(&StaffId(owner.staff_id.clone()))?.is_some_and(|s| s.role == model::Role::Owner);
        if is_owner && self.unlock(owner.staff_id.clone(), owner.pin.clone()) { Ok(()) } else { Err(invalid("PIN เจ้าของร้านไม่ถูกต้อง")) }
    }

    /// True when `pin` is any active owner's. For a cashier's void, where an owner steps in.
    pub(crate) fn any_owner_pin(&self, pin: &str) -> Result<bool, MekhaError> {
        let owners: Vec<String> =
            self.store.lock().unwrap().staff()?.into_iter().filter(|s| s.active && s.role == model::Role::Owner).map(|s| s.id.0).collect();
        Ok(owners.into_iter().any(|id| self.unlock(id, pin.to_string())))
    }

    /// Removes every staff PIN, before the store forgets who the staff were.
    pub(crate) fn forget_pins(&self) -> Result<(), MekhaError> {
        for s in self.store.lock().unwrap().staff()? {
            self.secrets.remove(pin_key(s.id.as_str()));
        }
        Ok(())
    }
}

#[uniffi::export]
impl Shop {
    /// Everyone, active or not, owners first. The lock screen shows those active with a PIN.
    pub fn staff(&self) -> Result<Vec<StaffMember>, MekhaError> {
        let staff = self.store.lock().unwrap().staff()?;
        Ok(staff.into_iter().map(|s| self.member(s)).collect())
    }

    /// No active owner has a PIN, so nobody could open settings: the app asks for one first.
    pub fn needs_first_owner(&self) -> Result<bool, MekhaError> {
        Ok(!self.staff()?.iter().any(|s| s.active && s.role == Role::Owner && s.has_pin))
    }

    /// Gives the first active owner a PIN. Refused once any active owner has one.
    pub fn set_first_owner_pin(&self, pin: String) -> Result<StaffMember, MekhaError> {
        if !self.needs_first_owner()? {
            return Err(invalid("มี PIN เจ้าของร้านแล้ว"));
        }
        let owner = self.staff()?.into_iter().find(|s| s.active && s.role == Role::Owner).ok_or_else(|| invalid("ไม่มีเจ้าของร้าน"))?;
        self.secrets.put(pin_key(&owner.id), hashed(&pin)?);
        Ok(StaffMember { has_pin: true, ..owner })
    }

    /// True when `pin` is this active person's PIN. A PIN carried over from the old app is upgraded
    /// to Argon2 on its first use.
    pub fn unlock(&self, staff_id: String, pin: String) -> bool {
        let active = self.store.lock().unwrap().staff_member(&StaffId(staff_id.clone())).ok().flatten().is_some_and(|s| s.active);
        if !active {
            return false;
        }
        let Some(stored) = self.secrets.get(pin_key(&staff_id)) else { return false };
        match check_pin(&pin, &stored) {
            PinCheck::Wrong => false,
            PinCheck::Right { rehash } => {
                if let Some(h) = rehash {
                    self.secrets.put(pin_key(&staff_id), h);
                }
                true
            }
        }
    }

    pub fn add_staff(&self, owner: OwnerKey, name: String, role: Role, pin: String) -> Result<StaffMember, MekhaError> {
        self.require_owner(&owner)?;
        let hash = hashed(&pin)?;
        let mut store = self.store.lock().unwrap();
        let id = store.add_staff(&name, role.into())?;
        self.secrets.put(pin_key(id.as_str()), hash);
        let added = store.staff_member(&id)?.ok_or_else(|| invalid("ไม่พบพนักงานคนนี้"))?;
        drop(store);
        Ok(self.member(added))
    }

    pub fn rename_staff(&self, owner: OwnerKey, staff_id: String, name: String) -> Result<(), MekhaError> {
        self.require_owner(&owner)?;
        self.store.lock().unwrap().rename_staff(&StaffId(staff_id), &name)?;
        Ok(())
    }

    /// For someone who forgot their PIN, or who has none yet.
    pub fn reset_staff_pin(&self, owner: OwnerKey, staff_id: String, pin: String) -> Result<(), MekhaError> {
        self.require_owner(&owner)?;
        if self.store.lock().unwrap().staff_member(&StaffId(staff_id.clone()))?.is_none() {
            return Err(invalid("ไม่พบพนักงานคนนี้"));
        }
        self.secrets.put(pin_key(&staff_id), hashed(&pin)?);
        Ok(())
    }

    /// Turning someone off keeps their PIN, so turning them back on needs no new one.
    pub fn set_staff_active(&self, owner: OwnerKey, staff_id: String, active: bool) -> Result<(), MekhaError> {
        self.require_owner(&owner)?;
        self.store.lock().unwrap().set_staff_active(&StaffId(staff_id), active)?;
        Ok(())
    }

    /// Anyone can change their own PIN by giving the current one.
    pub fn change_own_pin(&self, staff_id: String, current: String, new_pin: String) -> Result<(), MekhaError> {
        if !self.unlock(staff_id.clone(), current) {
            return Err(invalid("PIN เดิมไม่ถูกต้อง"));
        }
        self.secrets.put(pin_key(&staff_id), hashed(&new_pin)?);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex};

    use super::*;
    use crate::history::Period;
    use crate::{MenuItem, SecretStore, Target};

    #[derive(Default)]
    struct Secrets(Mutex<HashMap<String, String>>);

    impl SecretStore for Secrets {
        fn put(&self, key: String, value: String) {
            self.0.lock().unwrap().insert(key, value);
        }
        fn get(&self, key: String) -> Option<String> {
            self.0.lock().unwrap().get(&key).cloned()
        }
        fn remove(&self, key: String) {
            self.0.lock().unwrap().remove(&key);
        }
    }

    fn shop(name: &str) -> Arc<Shop> {
        let path = std::env::temp_dir().join(format!("mekha-ffi-staff-{name}-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap()
    }

    fn owner(pin: &str) -> OwnerKey {
        OwnerKey { staff_id: "owner".into(), pin: pin.into() }
    }

    #[test]
    fn the_first_owner_pin_is_set_once_and_then_owners_manage_staff() {
        let shop = shop("manage");
        assert!(shop.needs_first_owner().unwrap());
        let first = shop.set_first_owner_pin("123456".into()).unwrap();
        assert_eq!((first.id.as_str(), first.name.as_str(), first.has_pin), ("owner", "เจ้าของร้าน", true));
        assert!(shop.set_first_owner_pin("999999".into()).is_err(), "only once");
        assert!(shop.unlock("owner".into(), "123456".into()));

        assert!(shop.add_staff(owner("000000"), "น้องมด".into(), Role::Cashier, "111111".into()).is_err(), "a wrong owner PIN changes nothing");
        assert!(shop.add_staff(owner("123456"), "น้องมด".into(), Role::Cashier, "12".into()).is_err(), "PINs are six digits");
        assert_eq!(shop.staff().unwrap().len(), 2, "a refused PIN adds no one");
        let mod_ = shop.add_staff(owner("123456"), "น้องมด".into(), Role::Cashier, "111111".into()).unwrap();
        let bee = shop.add_staff(owner("123456"), "น้องบี".into(), Role::Cashier, "111111".into()).unwrap();
        assert!(shop.unlock(mod_.id.clone(), "111111".into()) && shop.unlock(bee.id.clone(), "111111".into()), "two people may share a PIN");
        assert!(!shop.unlock(bee.id.clone(), "123456".into()), "each checks only their own PIN");
        let as_cashier = OwnerKey { staff_id: mod_.id.clone(), pin: "111111".into() };
        assert!(shop.rename_staff(as_cashier, bee.id.clone(), "x".into()).is_err(), "a cashier cannot manage staff");

        let first_cashier = shop.staff().unwrap().into_iter().find(|s| s.id == "cashier").unwrap();
        assert!(first_cashier.active && !first_cashier.has_pin, "the first cashier has no PIN until given one");

        shop.set_staff_active(owner("123456"), bee.id.clone(), false).unwrap();
        assert!(!shop.unlock(bee.id.clone(), "111111".into()), "turned off cannot unlock");
        shop.set_staff_active(owner("123456"), bee.id.clone(), true).unwrap();
        assert!(shop.unlock(bee.id.clone(), "111111".into()), "turned back on with the same PIN");

        shop.reset_staff_pin(owner("123456"), bee.id.clone(), "222222".into()).unwrap();
        assert!(!shop.unlock(bee.id.clone(), "111111".into()) && shop.unlock(bee.id.clone(), "222222".into()));
        assert!(shop.change_own_pin(bee.id.clone(), "111111".into(), "333333".into()).is_err(), "needs the current PIN");
        shop.change_own_pin(bee.id.clone(), "222222".into(), "333333".into()).unwrap();
        assert!(shop.unlock(bee.id, "333333".into()));
        assert!(shop.set_staff_active(owner("123456"), "owner".into(), false).is_err(), "the last owner stays on");
    }

    #[test]
    fn the_person_who_takes_the_money_owns_the_payment_and_the_one_who_voids_owns_the_void() {
        let shop = shop("who");
        shop.set_first_owner_pin("123456".into()).unwrap();
        let a = shop.add_staff(owner("123456"), "น้องมด".into(), Role::Cashier, "111111".into()).unwrap();
        let b = shop.add_staff(owner("123456"), "น้องบี".into(), Role::Cashier, "222222".into()).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 5_000, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();

        let order = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(order.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(order.clone()).unwrap();
        let bill = shop.pay_cash(order.clone(), Target::Remaining, b.id.clone()).unwrap();

        let all = shop.history(Period::Today, vec![], None, true).unwrap();
        assert_eq!(all.rows[0].cashier.as_deref(), Some("น้องบี"), "A opened the bill, B took the money");
        assert_eq!(shop.history(Period::Today, vec![], Some(b.id.clone()), true).unwrap().rows.len(), 1);
        assert!(shop.history(Period::Today, vec![], Some(a.id.clone()), true).unwrap().rows.is_empty());
        assert_eq!(shop.dashboard(Period::Today, vec![], Some(b.id.clone())).unwrap().now.net_satang, 5_000);
        assert_eq!(shop.dashboard(Period::Today, vec![], Some(a.id.clone())).unwrap().now.net_satang, 0);
        let receipt = shop.receipt_html(bill.payments[0].id.clone()).unwrap();
        assert!(receipt.contains("พนักงาน น้องบี"), "the receipt names who took the money");

        assert!(shop.void_bill(order.clone(), "กดผิด".into(), a.id.clone(), Some("111111".into())).is_err(), "a cashier's own PIN does not approve a void");
        shop.void_bill(order.clone(), "กดผิด".into(), a.id.clone(), Some("123456".into())).unwrap();
        assert_eq!(shop.audit(order).unwrap()[0].by.as_deref(), Some("น้องมด"), "the void is A's, approved by an owner");

        shop.rename_staff(owner("123456"), b.id, "บีบี".into()).unwrap();
        assert_eq!(shop.history(Period::Today, vec![], None, true).unwrap().rows[0].cashier.as_deref(), Some("บีบี"), "old bills show the current name");
    }
}
