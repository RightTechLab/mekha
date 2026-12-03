//! PromptPay QR payloads (EMVCo merchant-presented mode), byte for byte what the npm package
//! `promptpay-qr` 0.5.0 makes, except that the amount comes from satang instead of a float and the
//! receiving ID is checked when it is set rather than silently reshaped.

use crate::money::Satang;

/// A receiving PromptPay ID, kept as its digits.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PromptPayId {
    /// A Thai mobile number, `0` followed by 9 digits.
    Phone(String),
    /// A 13-digit national ID or tax ID.
    TaxId(String),
    /// A 15-digit e-wallet ID.
    EWallet(String),
}

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
#[error("{0:?} is not a PromptPay ID: use a mobile number, a 13-digit ID or a 15-digit e-wallet ID")]
pub struct InvalidPromptPayId(pub String);

impl PromptPayId {
    /// Accepts the forms people type: `081-234-5678`, `+66 81 234 5678`, `3-1012-34567-89-0`.
    pub fn parse(text: &str) -> Result<PromptPayId, InvalidPromptPayId> {
        let digits: String = text.chars().filter(char::is_ascii_digit).collect();
        let phone = |national: &str| PromptPayId::Phone(format!("0{national}"));
        match digits.len() {
            10 if digits.starts_with('0') => Ok(phone(&digits[1..])),
            11 if digits.starts_with("66") => Ok(phone(&digits[2..])),
            13 => Ok(PromptPayId::TaxId(digits)),
            15 => Ok(PromptPayId::EWallet(digits)),
            _ => Err(InvalidPromptPayId(text.to_string())),
        }
    }

    fn tag_and_value(&self) -> (&'static str, String) {
        match self {
            PromptPayId::Phone(d) => ("01", format!("0066{}", &d[1..])),
            PromptPayId::TaxId(d) => ("02", d.clone()),
            PromptPayId::EWallet(d) => ("03", d.clone()),
        }
    }
}

/// The text to put in the QR code. With an amount the code is single-use ("dynamic"); without one
/// the payer types the amount.
pub fn payload(id: &PromptPayId, amount: Option<Satang>) -> String {
    let amount = amount.filter(|a| a.0 > 0);
    let (tag, value) = id.tag_and_value();
    let mut out = String::new();
    out += &field("00", "01");
    out += &field("01", if amount.is_some() { "12" } else { "11" });
    out += &field("29", &(field("00", "A000000677010111") + &field(tag, &value)));
    out += &field("58", "TH");
    out += &field("53", "764");
    if let Some(a) = amount {
        out += &field("54", &format!("{}.{:02}", a.0 / 100, a.0 % 100));
    }
    out += "6304";
    let crc = crc16_xmodem(out.as_bytes(), 0xFFFF);
    out + &format!("{crc:04X}")
}

fn field(id: &str, value: &str) -> String {
    format!("{id}{:02}{value}", value.len())
}

/// CRC-16/CCITT-FALSE: polynomial 0x1021, the initial value given, no reflection.
fn crc16_xmodem(data: &[u8], init: u16) -> u16 {
    data.iter().fold(init, |mut crc, &b| {
        crc ^= (b as u16) << 8;
        for _ in 0..8 {
            crc = if crc & 0x8000 != 0 { (crc << 1) ^ 0x1021 } else { crc << 1 };
        }
        crc
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn crc_check_value() {
        assert_eq!(crc16_xmodem(b"123456789", 0xFFFF), 0x29B1);
    }

    #[test]
    fn rejects_what_is_not_an_id() {
        for bad in ["", "12345", "123456789012345678", "1812345678", "ABC"] {
            assert!(PromptPayId::parse(bad).is_err(), "{bad}");
        }
    }
}
