use std::num::NonZeroU32;

use mekha_core::money::{Rate, Satang};
use mekha_core::{pricing, split};

#[derive(uniffi::Record)]
pub struct CartLine {
    pub unit_price_satang: i64,
    pub quantity: u32,
    pub option_deltas_satang: Vec<i64>,
}

#[derive(uniffi::Enum)]
pub enum Discount {
    PercentBp { bp: u32 },
    FixedSatang { satang: i64 },
}

#[derive(uniffi::Record)]
pub struct PricingSettings {
    pub service_charge_bp: u32,
    pub vat_bp: u32,
    pub vat_included: bool,
}

#[derive(uniffi::Record)]
pub struct Quote {
    pub subtotal_satang: i64,
    pub discount_satang: i64,
    pub service_charge_satang: i64,
    pub vat_satang: i64,
    pub total_satang: i64,
}

fn core_lines(lines: &[CartLine]) -> Vec<pricing::CartLine> {
    lines
        .iter()
        .map(|l| pricing::CartLine {
            unit_price: Satang(l.unit_price_satang),
            quantity: l.quantity,
            option_deltas: l.option_deltas_satang.iter().copied().map(Satang).collect(),
        })
        .collect()
}

#[uniffi::export]
pub fn quote(lines: Vec<CartLine>, discount: Option<Discount>, settings: PricingSettings) -> Quote {
    let discount = discount.map(|d| match d {
        Discount::PercentBp { bp } => pricing::Discount::Percent(Rate(bp)),
        Discount::FixedSatang { satang } => pricing::Discount::Fixed(Satang(satang)),
    });
    let vat = Rate(settings.vat_bp);
    let q = pricing::quote(
        &core_lines(&lines),
        discount,
        pricing::PricingSettings {
            service_charge: Rate(settings.service_charge_bp),
            vat: if settings.vat_included { pricing::Vat::Included(vat) } else { pricing::Vat::Excluded(vat) },
        },
    );
    Quote {
        subtotal_satang: q.subtotal.0,
        discount_satang: q.discount.0,
        service_charge_satang: q.service_charge.0,
        vat_satang: q.vat.0,
        total_satang: q.total.0,
    }
}

/// Even split; earlier people pay the leftover satang. Zero people gives an empty list.
#[uniffi::export]
pub fn split_equal(total_satang: i64, people: u32) -> Vec<i64> {
    NonZeroU32::new(people)
        .map(|n| split::equal(Satang(total_satang), n).into_iter().map(|s| s.0).collect())
        .unwrap_or_default()
}

/// The price of each single unit after the bill's adjustments, in line order.
#[uniffi::export]
pub fn split_by_units(total_satang: i64, lines: Vec<CartLine>) -> Vec<i64> {
    split::by_units(Satang(total_satang), &core_lines(&lines)).into_iter().map(|s| s.0).collect()
}
