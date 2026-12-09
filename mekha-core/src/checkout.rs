//! The rules of an open bill, without I/O: how much each payment may be for, and when the bill
//! is settled. `store::checkout` loads a `Bill` from SQLite, asks it, then writes the answer.
//! The states and events are in docs/checkout-states.md.

use std::collections::BTreeSet;
use std::num::NonZeroU32;

use crate::money::Satang;
use crate::pricing::CartLine;
use crate::split;

/// How the bill is divided between payments. It can change only while no payment is active.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SplitPlan {
    /// One payment for whatever is left. Several payments can still add up to the bill.
    Whole,
    /// `people` even parts; earlier people carry the leftover satang.
    Equal { people: NonZeroU32 },
    /// Each payment covers chosen units of the cart, priced by `split::by_units`.
    ByUnits,
}

/// What one payment is for. It has to match the bill's plan.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PayTarget {
    Remaining,
    /// Zero-based.
    Person(u32),
    /// Zero-based unit indices, in cart line order, `quantity` units per line.
    Units(Vec<u32>),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReservationState {
    Pending,
    Completed,
}

/// A payment that holds part of the bill: pending or completed.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Reservation {
    pub payment_id: String,
    pub state: ReservationState,
    pub amount: Satang,
    pub target: PayTarget,
}

/// Why a checkout command was refused. Nothing was written.
#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum Rejection {
    #[error("the bill is not a cart any more")]
    NotDraft,
    #[error("the bill is not open for payment")]
    NotOpen,
    #[error("the cart is empty")]
    EmptyCart,
    #[error("no such line in this cart")]
    UnknownLine,
    #[error("payments are already active, so the split cannot change and the cart is locked")]
    PaymentsActive,
    #[error("this payment target does not fit the bill's split plan")]
    WrongTarget,
    #[error("that part of the bill is already being paid")]
    AlreadyReserved,
    #[error("nothing is left to pay for that target")]
    NothingToPay,
    #[error("the table already has a bill that is not fully paid")]
    TableBusy,
    #[error("only a bill that is open or paid can be voided")]
    NotVoidable,
    #[error("a void needs a reason")]
    ReasonRequired,
    #[error("the payment is not pending")]
    NotPending,
    #[error("no such payment")]
    UnknownPayment,
    #[error("this menu is not on sale")]
    NotOnSale,
    #[error("choose {0}")]
    MissingChoice(String),
    #[error("choose only one {0}")]
    TooManyChoices(String),
    #[error("that option is not one of this menu's")]
    UnknownOption,
    #[error("a non-empty cart already exists for this table")]
    DraftExists,
    #[error("the bill amount changed while preparing payment")]
    AmountChanged,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Bill {
    pub total: Satang,
    pub plan: SplitPlan,
    /// The price of each unit after discount, service charge and VAT; sums to `total`.
    pub unit_prices: Vec<Satang>,
    pub reservations: Vec<Reservation>,
}

impl Bill {
    pub fn new(total: Satang, lines: &[CartLine], plan: SplitPlan, reservations: Vec<Reservation>) -> Bill {
        Bill { total, plan, unit_prices: split::by_units(total, lines), reservations }
    }

    pub fn person_amounts(&self) -> Vec<Satang> {
        match self.plan {
            SplitPlan::Equal { people } => split::equal(self.total, people),
            _ => vec![],
        }
    }

    pub fn reserved(&self) -> Satang {
        self.reservations.iter().map(|r| r.amount).sum()
    }

    pub fn completed(&self) -> Satang {
        self.reservations.iter().filter(|r| r.state == ReservationState::Completed).map(|r| r.amount).sum()
    }

    pub fn remaining(&self) -> Satang {
        self.total.saturating_sub(self.reserved())
    }

    pub fn has_pending(&self) -> bool {
        self.reservations.iter().any(|r| r.state == ReservationState::Pending)
    }

    /// Paid in full: completed payments equal the total to the satang and none is pending.
    pub fn is_settled(&self) -> bool {
        self.completed() == self.total && !self.has_pending()
    }

    pub fn person_reserved(&self, person: u32) -> Option<&Reservation> {
        self.reservations.iter().find(|r| r.target == PayTarget::Person(person))
    }

    pub fn reserved_units(&self) -> BTreeSet<u32> {
        self.reservations
            .iter()
            .flat_map(|r| match &r.target {
                PayTarget::Units(us) => us.clone(),
                _ => vec![],
            })
            .collect()
    }

    /// The amount a new payment for `target` would be, or why it cannot be made.
    pub fn amount_for(&self, target: &PayTarget) -> Result<Satang, Rejection> {
        let amount = match (self.plan, target) {
            (SplitPlan::Whole, PayTarget::Remaining) => self.remaining(),
            (SplitPlan::Equal { people }, PayTarget::Person(i)) => {
                if *i >= people.get() {
                    return Err(Rejection::WrongTarget);
                }
                if self.person_reserved(*i).is_some() {
                    return Err(Rejection::AlreadyReserved);
                }
                self.person_amounts()[*i as usize]
            }
            (SplitPlan::ByUnits, PayTarget::Units(units)) => {
                let unique: BTreeSet<u32> = units.iter().copied().collect();
                if unique.is_empty() || unique.len() != units.len() {
                    return Err(Rejection::WrongTarget);
                }
                if unique.iter().any(|&u| u as usize >= self.unit_prices.len()) {
                    return Err(Rejection::WrongTarget);
                }
                if !self.reserved_units().is_disjoint(&unique) {
                    return Err(Rejection::AlreadyReserved);
                }
                unique.iter().map(|&u| self.unit_prices[u as usize]).sum()
            }
            _ => return Err(Rejection::WrongTarget),
        };
        if amount.0 <= 0 {
            return Err(Rejection::NothingToPay);
        }
        Ok(amount)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    fn lines() -> Vec<CartLine> {
        vec![
            CartLine { unit_price: Satang(8_500), quantity: 2, option_deltas: vec![] },
            CartLine { unit_price: Satang(7_500), quantity: 1, option_deltas: vec![] },
            CartLine { unit_price: Satang(9_000), quantity: 1, option_deltas: vec![] },
            CartLine { unit_price: Satang(5_500), quantity: 1, option_deltas: vec![] },
        ]
    }

    fn reserve(bill: &mut Bill, target: PayTarget, state: ReservationState) -> Satang {
        let amount = bill.amount_for(&target).unwrap();
        let id = format!("p{}", bill.reservations.len());
        bill.reservations.push(Reservation { payment_id: id, state, amount, target });
        amount
    }

    #[test]
    fn equal_split_settles_only_when_everyone_has_completed() {
        let people = NonZeroU32::new(4).unwrap();
        let mut bill = Bill::new(Satang(38_850), &lines(), SplitPlan::Equal { people }, vec![]);
        assert_eq!(reserve(&mut bill, PayTarget::Person(0), ReservationState::Completed), Satang(9_713));
        assert_eq!(bill.amount_for(&PayTarget::Person(0)), Err(Rejection::AlreadyReserved));
        assert_eq!(bill.amount_for(&PayTarget::Person(4)), Err(Rejection::WrongTarget));
        assert_eq!(bill.amount_for(&PayTarget::Remaining), Err(Rejection::WrongTarget));
        reserve(&mut bill, PayTarget::Person(1), ReservationState::Completed);
        reserve(&mut bill, PayTarget::Person(2), ReservationState::Pending);
        reserve(&mut bill, PayTarget::Person(3), ReservationState::Completed);
        assert_eq!((bill.remaining(), bill.is_settled()), (Satang::ZERO, false));
        bill.reservations[2].state = ReservationState::Completed;
        assert!(bill.is_settled());
        assert_eq!(bill.completed(), Satang(38_850));
    }

    #[test]
    fn units_cannot_be_paid_twice() {
        let mut bill = Bill::new(Satang(38_850), &lines(), SplitPlan::ByUnits, vec![]);
        reserve(&mut bill, PayTarget::Units(vec![0, 2]), ReservationState::Pending);
        assert_eq!(bill.amount_for(&PayTarget::Units(vec![2, 3])), Err(Rejection::AlreadyReserved));
        assert_eq!(bill.amount_for(&PayTarget::Units(vec![3, 3])), Err(Rejection::WrongTarget));
        assert_eq!(bill.amount_for(&PayTarget::Units(vec![9])), Err(Rejection::WrongTarget));
        assert_eq!(bill.amount_for(&PayTarget::Units(vec![])), Err(Rejection::WrongTarget));
    }

    #[test]
    fn whole_plan_pays_what_is_left() {
        let mut bill = Bill::new(Satang(38_850), &lines(), SplitPlan::Whole, vec![]);
        reserve(&mut bill, PayTarget::Remaining, ReservationState::Completed);
        assert_eq!(bill.amount_for(&PayTarget::Remaining), Err(Rejection::NothingToPay));
        assert!(bill.is_settled());
    }

    proptest! {
        /// Whatever order units are paid in, the bill is settled exactly when every unit is paid.
        #[test]
        fn paying_every_unit_settles_exactly(order in Just((0u32..5).collect::<Vec<_>>()).prop_shuffle(), cut in 1usize..5) {
            let mut bill = Bill::new(Satang(38_850), &lines(), SplitPlan::ByUnits, vec![]);
            let (a, b) = order.split_at(cut);
            reserve(&mut bill, PayTarget::Units(a.to_vec()), ReservationState::Completed);
            prop_assert!(!bill.is_settled());
            reserve(&mut bill, PayTarget::Units(b.to_vec()), ReservationState::Completed);
            prop_assert!(bill.is_settled());
            prop_assert_eq!(bill.completed(), bill.total);
        }
    }
}
