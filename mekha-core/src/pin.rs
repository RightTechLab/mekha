//! Six-digit PINs. Stored as Argon2id hashes; the Expo app's `sha256(pin + "mekha_salt")` hex is
//! still accepted once so a moved-over PIN keeps working, and is replaced with Argon2 on that login.

use argon2::password_hash::generate_salt;
use argon2::{Argon2, PasswordHasher, PasswordVerifier};
use bitcoin::hashes::{Hash, sha256};

pub const PIN_LENGTH: usize = 6;

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
#[error("a PIN is exactly {PIN_LENGTH} digits")]
pub struct BadPin;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PinCheck {
    Wrong,
    /// Right. `rehash` is the Argon2 hash to store in place of a legacy one.
    Right { rehash: Option<String> },
}

fn valid(pin: &str) -> Result<(), BadPin> {
    if pin.len() == PIN_LENGTH && pin.bytes().all(|b| b.is_ascii_digit()) { Ok(()) } else { Err(BadPin) }
}

/// The text to store for `pin`: an Argon2id PHC string with a fresh salt.
pub fn hash_pin(pin: &str) -> Result<String, BadPin> {
    valid(pin)?;
    let hash = Argon2::default().hash_password_with_salt(pin.as_bytes(), &generate_salt()).expect("argon2 with default params");
    Ok(hash.to_string())
}

pub fn check_pin(pin: &str, stored: &str) -> PinCheck {
    if valid(pin).is_err() {
        return PinCheck::Wrong;
    }
    if stored.starts_with("$argon2") {
        return match Argon2::default().verify_password(pin.as_bytes(), stored) {
            Ok(()) => PinCheck::Right { rehash: None },
            Err(_) => PinCheck::Wrong,
        };
    }
    let legacy = sha256::Hash::hash(format!("{pin}mekha_salt").as_bytes()).to_string();
    if legacy.eq_ignore_ascii_case(stored.trim()) {
        PinCheck::Right { rehash: hash_pin(pin).ok() }
    } else {
        PinCheck::Wrong
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn argon2_round_trip_with_fresh_salts() {
        let a = hash_pin("123456").unwrap();
        assert!(a.starts_with("$argon2id$"));
        assert_ne!(a, hash_pin("123456").unwrap(), "a new salt each time");
        assert_eq!(check_pin("123456", &a), PinCheck::Right { rehash: None });
        assert_eq!(check_pin("123457", &a), PinCheck::Wrong);
    }

    #[test]
    fn a_legacy_hash_works_once_and_asks_for_argon2() {
        // SHA-256 hex of "123456mekha_salt", as the old app stored it (checked with Python's hashlib).
        let legacy = "1f4385995729ddbf3b261e2e0dca0ccedfa622afba41358995ea994a57af0ee2";
        let PinCheck::Right { rehash: Some(new) } = check_pin("123456", legacy) else { panic!("legacy PIN refused") };
        assert_eq!(check_pin("123456", &new), PinCheck::Right { rehash: None });
        assert_eq!(check_pin("654321", legacy), PinCheck::Wrong);
    }

    #[test]
    fn only_six_digits() {
        for bad in ["12345", "1234567", "12345a", "", "١٢٣٤٥٦"] {
            assert_eq!(hash_pin(bad), Err(BadPin), "{bad}");
        }
    }
}
