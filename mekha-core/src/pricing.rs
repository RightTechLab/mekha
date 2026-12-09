//! How a cart becomes the amount a customer pays. Every step rounds to the satang, in this order:
//! subtotal, discount, service charge on the discounted amount, then VAT on that.

use crate::money::{Rate, Satang};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CartLine {
    pub unit_price: Satang,
    pub quantity: u32,
    /// The price deltas of the selected options, per unit.
    pub option_deltas: Vec<Satang>,
}

impl CartLine {
    pub fn unit_total(&self) -> Satang {
        let sum = self.unit_price + self.option_deltas.iter().copied().sum();
        sum.max(Satang::ZERO)
    }

    pub fn line_total(&self) -> Satang {
        Satang(self.unit_total().0 * self.quantity as i64)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Discount {
    Percent(Rate),
    Fixed(Satang),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Vat {
    /// Prices already contain VAT; the VAT line is the part of the total that is tax.
    Included(Rate),
    /// VAT is added on top of the prices.
    Excluded(Rate),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct PricingSettings {
    pub service_charge: Rate,
    pub vat: Vat,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Quote {
    pub subtotal: Satang,
    pub discount: Satang,
    pub service_charge: Satang,
    pub vat: Satang,
    /// What the customer pays.
    pub total: Satang,
}

pub fn quote(lines: &[CartLine], discount: Option<Discount>, settings: PricingSettings) -> Quote {
    let subtotal: Satang = lines.iter().map(CartLine::line_total).sum::<Satang>().max(Satang::ZERO);
    let discount = match discount {
        None => Satang::ZERO,
        Some(Discount::Percent(rate)) => subtotal.times(rate),
        Some(Discount::Fixed(amount)) => amount,
    }
    .clamp(Satang::ZERO, subtotal);
    let after_discount = subtotal - discount;
    let service_charge = after_discount.times(settings.service_charge);
    let gross = after_discount + service_charge;
    let (vat, total) = match settings.vat {
        Vat::Included(rate) => (gross - gross.net_of(rate), gross),
        Vat::Excluded(rate) => {
            let vat = gross.times(rate);
            (vat, gross + vat)
        }
    };
    Quote { subtotal, discount, service_charge, vat, total }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(baht: i64, quantity: u32) -> CartLine {
        CartLine { unit_price: Satang(baht * 100), quantity, option_deltas: vec![] }
    }

    #[test]
    fn design_t07_bill() {
        let lines = [line(85, 2), line(75, 1), line(90, 1), line(55, 1)];
        let q = quote(
            &lines,
            Some(Discount::Fixed(Satang(2_000))),
            PricingSettings { service_charge: Rate(500), vat: Vat::Included(Rate(700)) },
        );
        assert_eq!(
            q,
            Quote {
                subtotal: Satang(39_000),
                discount: Satang(2_000),
                service_charge: Satang(1_850),
                vat: Satang(2_542),
                total: Satang(38_850),
            }
        );
    }

    #[test]
    fn discount_never_exceeds_subtotal() {
        let q = quote(
            &[line(50, 1)],
            Some(Discount::Fixed(Satang(9_000))),
            PricingSettings { service_charge: Rate::ZERO, vat: Vat::Excluded(Rate(700)) },
        );
        assert_eq!((q.discount, q.total), (Satang(5_000), Satang::ZERO));
    }

    #[test]
    fn options_count_per_unit() {
        let l = CartLine { unit_price: Satang(7_000), quantity: 2, option_deltas: vec![Satang(1_500), Satang(500)] };
        assert_eq!(l.line_total(), Satang(18_000));
    }

    #[test]
    fn negative_option_delta_clamps_unit_total_to_zero() {
        let l = CartLine { unit_price: Satang(1_000), quantity: 1, option_deltas: vec![Satang(-2_000)] };
        assert_eq!(l.unit_total(), Satang::ZERO);
        let q = quote(
            &[l],
            Some(Discount::Fixed(Satang(100))),
            PricingSettings { service_charge: Rate::ZERO, vat: Vat::Included(Rate(700)) },
        );
        assert_eq!((q.subtotal, q.discount, q.total), (Satang::ZERO, Satang::ZERO, Satang::ZERO));
    }
}
